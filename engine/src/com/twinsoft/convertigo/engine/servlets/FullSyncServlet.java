/*
 * Copyright (c) 2001-2026 Convertigo SA.
 * 
 * This program  is free software; you  can redistribute it and/or
 * Modify  it  under the  terms of the  GNU  Affero General Public
 * License  as published by  the Free Software Foundation;  either
 * version  3  of  the  License,  or  (at your option)  any  later
 * version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY;  without even the implied warranty of
 * MERCHANTABILITY  or  FITNESS  FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public
 * License along with this program;
 * if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.engine.servlets;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UnsupportedEncodingException;
import java.io.Writer;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import javax.mail.BodyPart;
import javax.mail.MessagingException;
import javax.mail.internet.MimeMultipart;
import javax.mail.util.ByteArrayDataSource;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.apache.commons.io.IOUtils;
import org.apache.commons.io.output.CountingOutputStream;
import org.apache.commons.lang3.StringUtils;
import org.apache.http.Header;
import org.apache.http.HttpEntity;
import org.apache.http.HttpEntityEnclosingRequest;
import org.apache.http.NameValuePair;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpDelete;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpHead;
import org.apache.http.client.methods.HttpOptions;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.client.methods.HttpPut;
import org.apache.http.client.methods.HttpRequestBase;
import org.apache.http.client.methods.HttpTrace;
import org.apache.http.client.utils.URIBuilder;
import org.apache.http.client.utils.URLEncodedUtils;
import org.apache.http.entity.AbstractHttpEntity;
import org.apache.http.entity.BufferedHttpEntity;
import org.apache.http.entity.InputStreamEntity;
import org.apache.http.entity.StringEntity;
import org.apache.http.message.BasicNameValuePair;
import org.apache.http.util.EntityUtils;
import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONException;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.connectors.FullSyncConnector;
import com.twinsoft.convertigo.beans.couchdb.AbstractFullSyncListener;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.AuthenticationException;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.LogParameters;
import com.twinsoft.convertigo.engine.enums.CouchKey;
import com.twinsoft.convertigo.engine.enums.FullSyncAnonymousReplication;
import com.twinsoft.convertigo.engine.enums.FullSyncReplicationAccess;
import com.twinsoft.convertigo.engine.enums.HeaderName;
import com.twinsoft.convertigo.engine.enums.HttpMethodType;
import com.twinsoft.convertigo.engine.enums.MimeType;
import com.twinsoft.convertigo.engine.enums.SessionAttribute;
import com.twinsoft.convertigo.engine.providers.couchdb.CouchDbManager.FullSyncAuthentication;
import com.twinsoft.convertigo.engine.providers.couchdb.FullSyncClient;
import com.twinsoft.convertigo.engine.requesters.HttpSessionListener;
import com.twinsoft.convertigo.engine.sessions.SessionStoreUnavailableException;
import com.twinsoft.convertigo.engine.util.ContentTypeDecoder;
import com.twinsoft.convertigo.engine.util.GenericUtils;
import com.twinsoft.convertigo.engine.util.HttpUtils;
import com.twinsoft.convertigo.engine.util.HttpUtils.HttpClientInterface;
import com.twinsoft.convertigo.engine.util.Log4jHelper;
import com.twinsoft.convertigo.engine.util.Log4jHelper.mdcKeys;
import com.twinsoft.convertigo.engine.util.ServletUtils;
import com.twinsoft.convertigo.engine.util.StreamUtils;

public class FullSyncServlet extends HttpServlet {
	private static final long serialVersionUID = -5147185931965387561L;
	
	private static final Pattern replace2F = Pattern.compile("(/_design)%2[fF]");
	private static final Set<String> PUBLIC_REPLICATION_SPECIALS = Set.of(
			"_all_docs",
			"_bulk_docs",
			"_bulk_get",
			"_changes",
			"_design",
			"_ensure_full_commit",
			"_local",
			"_revs_diff"
	);
	private static final Pattern DOCUMENT_PUSH_TYPE = Pattern.compile("multipart/related; ?boundary=(\"?)[\\w-]{1,70}\\1");
	private static final Set<String> FULLSYNC_ADMIN_SERVER_READ_SPECIALS = Set.of("_all_dbs", "_uuids");
	
	transient private final static ThreadLocal<HttpClientInterface> httpClient = new ThreadLocal<HttpClientInterface>() {
		@Override
		protected HttpClientInterface initialValue() {
			return HttpUtils.makeHttpClient(false);
		}
	};

	@Override
	protected void service(final HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		StringBuffer debug = new StringBuffer();
		HttpMethodType method;
		try {
			HttpUtils.checkCV(request);
			
			String corsOrigin = HttpUtils.applyCorsHeaders(request, response);
			if (corsOrigin != null) {
				debug.append("Added CORS header for: " + corsOrigin + "\n");
			}
			
			method = HttpMethodType.valueOf(request.getMethod());
			
			if (method == HttpMethodType.OPTIONS) {
				response.setStatus(HttpServletResponse.SC_NO_CONTENT);
				return;
			}
			
			if (method != HttpMethodType.HEAD) {
				HttpSessionListener.checkSession(request);
			}
		} catch (Throwable e) {
			throw new ServletException(e);
		}
		
		HttpSession httpSession = request.getSession();
		var logContext = Log4jHelper.mdcScope();
		try {
			FullSyncClient fsClient = Engine.theApp.couchDbManager.getFullSyncClient();
			RequestParser requestParser = new RequestParser(request, fsClient.getPrefix());
			var isRootRequest = requestParser.isRootRequest();
			
			var hasWebAdminRole = Engine.authenticatedSessionManager.hasRole(httpSession, Role.WEB_ADMIN);
			var hasFullSyncConfigRole = Engine.authenticatedSessionManager.hasRole(httpSession, Role.FULLSYNC_CONFIG);
			var hasFullSyncViewRole = Engine.authenticatedSessionManager.hasRole(httpSession, Role.FULLSYNC_VIEW);
			var isFullSyncAdminSession = hasWebAdminRole || hasFullSyncConfigRole || hasFullSyncViewRole;
			var isFullSyncWriteSession = hasWebAdminRole || hasFullSyncConfigRole;
			var isUtilsRequest = false;
			String referer = request.getHeader("Referer");
			if (isFullSyncAdminSession || (referer != null &&  (referer.endsWith("/admin/fs/") || referer.endsWith("/admin/fullsync/") || referer.endsWith("/admin/_utils/") || referer.endsWith("/admin_/_utils/")))) {
				Engine.authenticatedSessionManager.checkRoles(httpSession, Role.WEB_ADMIN, Role.FULLSYNC_CONFIG, Role.FULLSYNC_VIEW);
				isUtilsRequest = !"_all_dbs".equals(requestParser.getSpecial());
			} else if (!isRootRequest) {
				Engine.theApp.couchDbManager.checkRequest(requestParser.getPath(), requestParser.getSpecial(), requestParser.getDocId());
			}
			if (isRootRequest && method != HttpMethodType.GET && method != HttpMethodType.HEAD) {
				throw new SecurityException("FullSync root endpoint restriction.");
			}
			
			synchronized (httpSession) {
				Set<HttpServletRequest> set = SessionAttribute.fullSyncRequests.get(httpSession);
				if (set == null) {
					SessionAttribute.fullSyncRequests.set(httpSession, set = new HashSet<HttpServletRequest>());
				}
				set.add(request);
			}
			
			LogParameters logParameters = new LogParameters();
			logParameters.put(mdcKeys.ContextID.toString().toLowerCase(), httpSession.getId());

			Log4jHelper.mdcSet(logParameters);
			
			Log4jHelper.mdcPut(mdcKeys.ClientIP, request.getRemoteAddr());

			if (EnginePropertiesManager.getProperty(PropertyName.NET_REVERSE_DNS).equalsIgnoreCase("true")) {
				Log4jHelper.mdcPut(mdcKeys.ClientHostName, request.getRemoteHost());
			}
			
			String dbName = requestParser.getDbName();
			
			FullSyncAuthentication fsAuth = Engine.theApp.couchDbManager.getFullSyncAuthentication(request.getSession());
			ReplicationPolicy replicationPolicy = null;
			if (!isRootRequest && !hasWebAdminRole && isFullSyncAdminSession) {
				checkFullSyncAdminRequest(requestParser, method, isFullSyncWriteSession);
			} else if (!isRootRequest && !hasWebAdminRole) {
				replicationPolicy = getPublicReplicationPolicy(requestParser, method);
			}
			if (fsAuth == null) {
				Log4jHelper.mdcPut(mdcKeys.User, "(anonymous)");
				debug.append("Anonymous user\n");
				if (!isRootRequest && !isFullSyncAdminSession && replicationPolicy.anonymousReplication() != FullSyncAnonymousReplication.allow) {
					throw new SecurityException("The '" + dbName + "' database deny pull synchronization for an anonymous session");
				}
			} else {
				Log4jHelper.mdcPut(mdcKeys.User, "'" + fsAuth.getAuthenticatedUser() + "'");
				debug.append("Authenticated user: ").append(fsAuth.getAuthenticatedUser()).append('\n')
					.append("Authenticated groups: ").append(fsAuth.getGroups()).append('\n');
			}
			
			String url = Engine.theApp.couchDbManager.getFullSyncUrl() + requestParser.getPath();
			URIBuilder builder = new URIBuilder(url);
			String query = request.getQueryString();
			if (query != null) {
				try {
					// needed for PouchDB replication
					URI uri = URI.create(url + "?" + request.getQueryString());
					query = uri.getQuery();
				} catch (Exception e) {
					debug.append("parse query failed (" + e.getMessage() +"), use as it; query=" + query + "\n");
				}
				builder.setCustomQuery(query);
			}
			
			if (replicationPolicy != null && requestParser.hasAttachment() && !checkAttachmentACL(requestParser, request, response, builder, fsAuth, debug)) {
				return;
			}
			
			String special = requestParser.getSpecial();
			
			// documents returned to a public session must pass through the ACL filter, which only reads JSON
			boolean isAclFilteredRequest = replicationPolicy != null && !requestParser.hasAttachment()
					&& ((special == null && StringUtils.isNotEmpty(requestParser.getDocId())) || "_bulk_get".equals(special));
			
			boolean isChanges = "_changes".equals(special);
			
			String version = fsClient.getServerVersion();
			boolean isCouchDB = fsClient.isCouchDB();
			
			if (isChanges && fsClient.hasMango()) {
				method = HttpMethodType.POST;
			}
			
			debug.append("dbName=" + dbName + " special=" + special + " couchdb=" + version + (requestParser.hasAttachment() ? " attachment=true" : "") + "\n");
			
			HttpRequestBase newRequest;
			
			switch (method) {
			case DELETE:
				if (isUtilsRequest) {
					Engine.authenticatedSessionManager.checkRoles(httpSession, Role.WEB_ADMIN, Role.FULLSYNC_CONFIG);
					if (requestParser.getDocId() == null && StringUtils.isNotBlank(requestParser.getDbName()) && DelegateServlet.canDelegate()) {
						JSONObject instruction = new JSONObject();
						JSONObject variables = new JSONObject();
						try {
							instruction.put("action", "deleteDatabase");
							variables.put("db", fsClient.getPrefix() + requestParser.getDbName());
							instruction.put("variables", variables);
							JSONObject deleteResponse = DelegateServlet.delegate(instruction);
							if (deleteResponse != null) {
								JSONObject meta = CouchKey._c8oMeta.JSONObject(deleteResponse);
								CouchKey._c8oMeta.remove(deleteResponse);
								response.setStatus(meta.getInt("statusCode"));
								JSONObject headers = meta.getJSONObject("headers");
								for (java.util.Iterator<?> i = headers.keys(); i.hasNext();) {
									String key = (String) i.next();
									response.addHeader(key, headers.getString(key));
								}
								response.setCharacterEncoding("UTF-8");
								try (Writer w = response.getWriter()) {
									w.write(deleteResponse.toString());
								}
								return;
							}
						} catch (Exception e) {
						}
					}
					newRequest = new HttpDelete();
				} else {
					// disabled to prevent db delete
					throw new ServletException("Invalid HTTP method");
				}
				break;
			case GET: newRequest = new HttpGet(); break;
			case HEAD: newRequest = new HttpHead(); break;
			case OPTIONS: newRequest = new HttpOptions(); break;
			case POST:
				if (isUtilsRequest && !isFullSyncAdminReadRequest(requestParser, method)) {
					Engine.authenticatedSessionManager.checkRoles(httpSession, Role.WEB_ADMIN, Role.FULLSYNC_CONFIG);
				}
				newRequest = new HttpPost();
				break;
			case PUT:
				if (isUtilsRequest) {
					Engine.authenticatedSessionManager.checkRoles(httpSession, Role.WEB_ADMIN, Role.FULLSYNC_CONFIG);
				}
				newRequest = new HttpPut(); break;
			case TRACE: newRequest = new HttpTrace(); break;
			default: throw new ServletException("Invalid HTTP method");
			}
			
			if (method.equals(HttpMethodType.POST) && "_bulk_docs".equals(special)) {
				int n = fsClient.getN(requestParser.getDbName());
				if (n > 1) {
					for (NameValuePair kv: builder.getQueryParams()) {
						if ("w".equals(kv.getName())) {
							n = 0;
							break;
						}
					}
					if (n > 1) {
						builder.addParameter("w", Integer.toString(n));
					}
				}
			}
			URI uri = builder.build();
			newRequest.setURI(uri);
			debug.append(method.name() + " URI: " + uri.toString() + "\n");
			
			String requestStringEntity = null;
			HttpEntity httpEntity = null;
			JSONObject bulkDocsRequest = null;
			boolean isCBL = false;
			boolean isCBLiOS = false;
			{
				String agent = HeaderName.UserAgent.getHeader(request);
				isCBL = agent != null && agent.startsWith("CouchbaseLite/1.");
				if (isCBL) {
					isCBLiOS = agent.contains("iOS");
					isCBL = version != null && version.compareTo("1.7") >= 0;
				}
			}
			// the CBL multipart/related _bulk_get response is filtered, other multipart responses are not
			boolean forceJsonAccept = isAclFilteredRequest && !(isCBL && "_bulk_get".equals(special));
			for (String headerName: Collections.list(request.getHeaderNames())) {
				if (!(HeaderName.TransferEncoding.is(headerName)
						|| HeaderName.ContentLength.is(headerName)
						|| HeaderName.UserAgent.is(headerName)
						|| HeaderName.Authorization.is(headerName)
						|| HeaderName.ProxyAuthorization.is(headerName)
						|| HeaderName.Expect.is(headerName)
						|| HeaderName.Connection.is(headerName)
						|| HeaderName.Host.is(headerName)
						|| HeaderName.Cookie.is(headerName)
						|| HeaderName.ContentEncoding.is(headerName)
						|| HeaderName.Origin.is(headerName)
						|| (forceJsonAccept && HeaderName.Accept.is(headerName))
						|| (isChanges && (HeaderName.IfNoneMatch.is(headerName)
								|| HeaderName.IfModifiedSince.is(headerName)
								|| HeaderName.CacheControl.is(headerName)
								|| HeaderName.AcceptEncoding.is(headerName)
								)))) {
					for (String headerValue: Collections.list(request.getHeaders(headerName))) {
						debug.append("request Header: " + headerName + "=" + headerValue + "\n");
						newRequest.addHeader(headerName, headerValue);
					}
				} else {
					debug.append("skip request Header: " + headerName + "=" + request.getHeader(headerName)+ "\n");
				}
			}
			
			if (forceJsonAccept) {
				debug.append("request Header: " + HeaderName.Accept.value() + "=" + MimeType.Json.value() + " (ACL filter)\n");
				HeaderName.Accept.addHeader(newRequest, MimeType.Json.value());
			}
			
			{
				Header authBasicHeader = fsClient.getAuthBasicHeader();
				if (authBasicHeader != null) {
					debug.append("request add BasicHeader");
					newRequest.addHeader(authBasicHeader);
				}
			}
			
			if (request.getInputStream() != null) {
				String reqContentType = request.getContentType(); 
				if (reqContentType != null && reqContentType.startsWith("multipart/related;")) {
					final MimeMultipart mp = new MimeMultipart(new ByteArrayDataSource(request.getInputStream(), reqContentType));
					int count = mp.getCount();
					debug.append("handle multipart/related: " + reqContentType + "; " + count + " parts");

					bulkDocsRequest = new JSONObject();
					JSONArray bulkDocsArray = new JSONArray();
					CouchKey.docs.put(bulkDocsRequest, bulkDocsArray);
					
					for (int i = 0; i < count; i++) {
						BodyPart part = mp.getBodyPart(i);
						ContentTypeDecoder contentType = new ContentTypeDecoder(part.getContentType());
						
						// only the first part is the document, the others are its attachments
						if (i == 0 && contentType.mimeType() == MimeType.Json) {
							String charset = contentType.getCharset("UTF-8");
							
							List<javax.mail.Header> headers = Collections.list(GenericUtils.<Enumeration<javax.mail.Header>>cast(part.getAllHeaders()));
							
							byte[] buf = IOUtils.toByteArray(part.getInputStream());
							
							String json = new String(buf, charset);
							try {
								JSONObject docRequest = new JSONObject(json);
								Engine.theApp.couchDbManager.handleDocRequest(dbName, docRequest, fsAuth);
								bulkDocsArray.put(docRequest);
								json = docRequest.toString();
							} catch (JSONException e) {
								debug.append("failed to parse [ " + e.getMessage() + "]: " + json);
							}
							
							part.setContent(buf = json.getBytes(StandardCharsets.UTF_8), part.getContentType());
							
							for (javax.mail.Header header: headers) {
									String name = header.getName();
									if (HeaderName.ContentLength.is(name)) {
										part.setHeader(name, Integer.toString(buf.length));
									} else if (!"Content-Transfer-Encoding".equalsIgnoreCase(name)) {
										part.setHeader(name, header.getValue());
									}
								}
							}
						}

					if (replicationPolicy != null && requestParser.isDocumentPush()) {
						// same checks as _bulk_docs, on the document named by the URL
						var doc = bulkDocsArray.optJSONObject(0);
						// one part for each attachment that CouchDB reads after the document
						int parts = 1;
						var attachments = doc == null ? null : doc.optJSONObject("_attachments");
						if (attachments != null) {
							for (var names = attachments.keys(); names.hasNext();) {
								var attachment = attachments.optJSONObject((String) names.next());
								if (attachment != null && Boolean.TRUE.equals(attachment.opt("follows")) && !Boolean.TRUE.equals(attachment.opt("stub"))) {
									parts++;
								}
							}
						}
						if (doc == null || parts == 1 || count != parts || !URLDecoder.decode(requestParser.getDocId(), StandardCharsets.UTF_8).equals(CouchKey._id.String(doc))) {
							throw new SecurityException("The '" + dbName + "' database refused a document that does not match its URL or its attachments");
						}
						checkBulkDocsOwnership(fsClient, dbName, bulkDocsRequest, fsAuth);
					}

					// CouchDB receives the parts read above, and nothing else, between boundaries of the engine
					final String sentType = "multipart/related; boundary=" + UUID.randomUUID();
					final MimeMultipart sent = new MimeMultipart() {{ contentType = sentType; }};
					for (int i = 0; i < count; i++) {
						sent.addBodyPart(mp.getBodyPart(i));
					}
					newRequest.removeHeaders(HeaderName.ContentType.value());
					newRequest.addHeader(HeaderName.ContentType.value(), sentType);
					final CountingOutputStream size = new CountingOutputStream(OutputStream.nullOutputStream());
					sent.writeTo(size);

					debug.append("; new size of " + size.getByteCount() + "\n");
					
					httpEntity = new AbstractHttpEntity() {
						
						@Override
						public void writeTo(OutputStream output) throws IOException {
							try {
								sent.writeTo(output);
							} catch (MessagingException e) {
								throw new IOException(e);
							}
						}
						
						@Override
						public boolean isStreaming() {
							return false;
						}
						
						@Override
						public boolean isRepeatable() {
							return true;
						}
						
						@Override
						public long getContentLength() {
							return size.getByteCount();
						}
						
						@Override
						public InputStream getContent() throws IOException, IllegalStateException {
							return null;
						}
					};
				} else {
					boolean isBinaryUtilsPut = isUtilsRequest && method == HttpMethodType.PUT;
					if (isBinaryUtilsPut) {
						if ("gzip".equals(HeaderName.ContentEncoding.getHeader(request))) {
							httpEntity = new InputStreamEntity(new GZIPInputStream(request.getInputStream()));
							debug.append("request Entity: binary stream (utils PUT, gzip decoded)\n");
						} else {
							httpEntity = new InputStreamEntity(request.getInputStream());
							debug.append("request Entity: binary stream (utils PUT)\n");
						}
					} else {
						InputStream is = null;
						try {
							if ("gzip".equals(HeaderName.ContentEncoding.getHeader(request))) {
								is = new GZIPInputStream(request.getInputStream());
							} else {
								is = request.getInputStream();
							}
							requestStringEntity = IOUtils.toString(is, "UTF-8");
							debug.append("request Entity:\n" + requestStringEntity + "\n");
						} finally {
							if (is != null) {
								is.close();
							}
						}
					}
				}
			}
			boolean isNewStringEntity = false;
			
			if (method == HttpMethodType.POST && "_bulk_docs".equals(special)) {
				try {
					bulkDocsRequest = new JSONObject(requestStringEntity);
					if (replicationPolicy != null) {
						checkBulkDocsOwnership(fsClient, dbName, bulkDocsRequest, fsAuth);
					}
					Engine.theApp.couchDbManager.handleBulkDocsRequest(dbName, bulkDocsRequest, fsAuth);
					String newEntity = bulkDocsRequest.toString();
					if (!newEntity.equals(requestStringEntity)) {
						requestStringEntity = newEntity;
						isNewStringEntity = true;
					}
				} catch (JSONException e) {
					debug.append("failed to parse [ " + e.getMessage() + "]: " + requestStringEntity);
				}
			} else if (isChanges && newRequest instanceof HttpEntityEnclosingRequest) {
				requestStringEntity = Engine.theApp.couchDbManager.handleChangesUri(dbName, newRequest, requestStringEntity, fsAuth);
				if (requestStringEntity != null) {
					debug.append("request new Entity:\n" + requestStringEntity + "\n");
				}
				uri = newRequest.getURI();
				debug.append("Changed to " + newRequest.getMethod() + " URI: " + uri + "\n");
			}
			
			if (!isChanges && newRequest instanceof HttpEntityEnclosingRequest) {
				HttpEntityEnclosingRequest entityRequest = ((HttpEntityEnclosingRequest) newRequest);
				
				if (entityRequest.getEntity() == null) {
					if (httpEntity != null) {
						// already exists
					} else if (requestStringEntity != null) {
						if (isNewStringEntity) {
						debug.append("request new Entity:\n" + requestStringEntity + "\n");
						}
						httpEntity = new StringEntity(requestStringEntity, "UTF-8");
					} else {
						httpEntity = new InputStreamEntity(request.getInputStream());
					}
					
					entityRequest.setEntity(httpEntity);
				}
			}
			
			Map<AbstractFullSyncListener, JSONArray> listeners = Engine.theApp.couchDbManager.handleBulkDocsRequest(dbName, bulkDocsRequest);
			
			long requestTime = System.currentTimeMillis();
			
			CloseableHttpResponse newResponse = null;
			try {
				newResponse = httpClient.get().execute(newRequest);
			} catch (IOException e) {
				debug.append("retry request because: " + e.getMessage());
				newResponse = httpClient.get().execute(newRequest);
			}
			
			requestTime = System.currentTimeMillis() - requestTime;
			
			int code = newResponse.getStatusLine().getStatusCode();
			debug.append("response Code: " + code + " in " + requestTime + " ms\n");
			if (code == HttpServletResponse.SC_OK && fsAuth == null && replicationPolicy != null && replicationPolicy.access() == FullSyncReplicationAccess.allow
					&& "_revs_diff".equals(special) && isCouchbaseLite(request)) {
				// Couchbase Lite does not send again a document refused with its attachments, but starts its push again after this request.
				// It is refused only if there is something to write: a session that only reads the database goes on
				newResponse.setEntity(new BufferedHttpEntity(newResponse.getEntity()));
				if (new JSONObject(EntityUtils.toString(newResponse.getEntity(), StandardCharsets.UTF_8)).length() > 0) {
					throw new EngineException("The '" + dbName + "' database refused the changes of an anonymous user");
				}
			}
			if (isCBLiOS && code == 400) {
				code = 500;
				debug.append("response changed Code to: " + code + " (for iOS CBL)\n");
			}
			response.setStatus(code);
			
			boolean isCblBulkGet = isCBL && version.compareTo("2.3.") < 0 && isCouchDB && "_bulk_get".equals(special);
			
			if (!isCblBulkGet) {
				for (Header header: newResponse.getAllHeaders()) {
					if (isCBL && HeaderName.Server.is(header)) {
						response.addHeader("Server", "Couchbase Sync Gateway/0.81");
						debug.append("response Header: Server=Couchbase Sync Gateway/0.81\n");
					} else if (!(HeaderName.TransferEncoding.is(header)
							|| HeaderName.ContentLength.is(header)
							|| HeaderName.Authenticate.is(header)
							|| HeaderName.AccessControlAllowOrigin.is(header)
							|| HeaderName.ProxyAuthenticate.is(header)
							|| (isChanges && (HeaderName.ETag.is(header)
									|| HeaderName.LastModified.is(header)
									|| HeaderName.CacheControl.is(header)
							)))) {
						response.addHeader(header.getName(), header.getValue());
						debug.append("response Header: " + header.getName() + "=" + header.getValue() + "\n");
					} else {
						debug.append("skip response Header: " + header.getName() + "=" + header.getValue() + "\n");
					}
				}
				ServletUtils.applyCustomHeaders(request, response);
			}
			
			HttpEntity responseEntity = newResponse.getEntity();
			ContentTypeDecoder contentType = new ContentTypeDecoder(responseEntity == null || responseEntity.getContentType() == null  ? "" : responseEntity.getContentType().getValue());
			debug.append("response ContentType charset=" + contentType.getCharset("n/a") + " mime=" + contentType.getMimeType() + "\n");
			
			OutputStream os = response.getOutputStream();
			
			String responseStringEntity = null;
			if (responseEntity != null) {
				//InputStream is = null;
				try (InputStream is = responseEntity.getContent()) {
					//is = responseEntity.getContent();
					
					if (code >= 200 && code < 300 &&
							!isUtilsRequest &&
							contentType.mimeType().in(MimeType.Plain, MimeType.Json) &&
							!"_design".equals(special) &&
							!requestParser.hasAttachment() && (
								(isChanges && !fsClient.hasMango()) ||
								"_bulk_get".equals(special) ||
								"_all_docs".equals(special) ||
								"_all_dbs".equals(special) ||
								StringUtils.isNotEmpty(requestParser.getDocId()) ||
								(bulkDocsRequest != null && listeners != null))) {
						String charset = contentType.getCharset("UTF-8");
						
						try (OutputStreamWriter writer = new OutputStreamWriter(os, charset); BufferedInputStream bis = new BufferedInputStream(is)) {
							if (isChanges) {
								Engine.logCouchDbManager.info("(FullSyncServlet) Entering in continuous loop:\n" + debug);
								try (BufferedReader br = new BufferedReader(new InputStreamReader(bis, charset))) {
									Engine.theApp.couchDbManager.filterChanges(httpSession.getId(), dbName, uri, fsAuth, br, writer);
								}
							} else if (bulkDocsRequest != null) {
								Engine.logCouchDbManager.info("(FullSyncServlet) Handle bulkDocsRequest:\n" + debug);
								responseStringEntity = IOUtils.toString(bis, charset);
								writer.write(responseStringEntity);
								writer.flush();
								if (listeners != null) {
									Engine.theApp.couchDbManager.handleBulkDocsResponse(request, listeners, bulkDocsRequest, responseStringEntity);
								}
							} else if (isCblBulkGet) {
								Engine.logCouchDbManager.info("(FullSyncServlet) Checking text response documents for CBL BulkGet:\n" + debug);
								Engine.theApp.couchDbManager.checkCblBulkGetResponse(special, fsAuth, bis, charset, response);
							} else {
								Engine.logCouchDbManager.info("(FullSyncServlet) Checking response documents:\n" + debug);
								Engine.theApp.couchDbManager.checkResponse(special, fsAuth, bis, charset, writer);
							}
						}
					} else if (code >= 200 && code < 300 &&
							contentType.mimeType() == MimeType.MultiPartRelated && 
							"_bulk_get".equals(special)) {
						Engine.logCouchDbManager.info("(FullSyncServlet) Checking multipart response documents for CBL BulkGet:\n" + debug);
						Engine.theApp.couchDbManager.checkCblBulkGetResponse(fsAuth, is, response);
					} else if (code >= 200 && code < 300 && isAclFilteredRequest) {
						throw new SecurityException("The '" + contentType.getMimeType() + "' response cannot be filtered by the document ACL");
					} else if (Pattern.matches(".*/bundle\\..*?\\.js", uri.getPath())) {
						StringBuilder sb = new StringBuilder();
						sb.append(IOUtils.toString(is, "UTF-8")
								.replace("json=function(e){var t", "json=function(e){e=e.replace('../../','../');var t"));
						sb.append("\n$(\"#primary-navbar\").remove();");
						byte[] b = sb.toString().getBytes("UTF-8");
						HeaderName.ContentLength.addHeader(response, Integer.toString(b.length));
						os.write(b);
					} else if (Pattern.matches(".*/bundle-.*?\\.js", uri.getPath())) {
						StringBuilder sb = new StringBuilder();
						sb.append(IOUtils.toString(is, "UTF-8")
								.replace("ajax:function(e,t){", "ajax:function(e,t){console.log('> ' + e.url);if(e.url.startsWith('/')){e.url='..'+e.url}else{e.url=e.url.replace('../..','..')}console.log('< ' + e.url);"));
//						sb.append("\n$(\"#primary-navbar\").remove();");
						byte[] b = sb.toString().getBytes("UTF-8");
						HeaderName.ContentLength.addHeader(response, Integer.toString(b.length));
						os.write(b);
					} else if (Pattern.matches(".*/styles\\..*?\\.css", uri.getPath())) {
						StringBuilder sb = new StringBuilder();
						sb.append(IOUtils.toString(is, "UTF-8"));
						sb.append("\n.closeMenu #dashboard { left: 0px; }");
						sb.append("\n.closeMenu .pusher { padding-right: 0px; }");
						sb.append("\nbutton.add-new-database-btn { display: none; }");
						sb.append("\n#notification-center-btn { display: none; }");
						sb.append("\na.fonticon-replicate { display: none; }");
						sb.append("\n.faux-header__doc-header-dropdown-itemwrapper a.faux-header__doc-header-dropdown-item[href*=\"replication\"] { display: none; }\n");
						byte[] b = sb.toString().getBytes("UTF-8");
						HeaderName.ContentLength.addHeader(response, Integer.toString(b.length));
						os.write(b);
					} else if (isRootRequest && contentType.mimeType().in(MimeType.Plain, MimeType.Json)) {
						var charset = contentType.getCharset("UTF-8");
						var content = IOUtils.toString(is, charset);
						var filteredContent = isUtilsRequest ? content : filterRootResponse(content);
						var bytes = filteredContent.getBytes(charset);
						HeaderName.ContentLength.addHeader(response, Integer.toString(bytes.length));
						debug.append("response Header: " + HeaderName.ContentLength.value() + "=" + bytes.length + "\n");
						Engine.logCouchDbManager.info("(FullSyncServlet) Filter root response:\n" + debug);
						os.write(bytes);
					} else if (requestParser.docId == null && requestParser.special == null && !fsClient.getPrefix().isEmpty()) {
						String content = IOUtils.toString(is, "UTF-8");
						content = content.replace("\"db_name\":\"" + fsClient.getPrefix(), "\"db_name\":\"");
						byte[] bytes = content.getBytes("UTF-8");
						HeaderName.ContentLength.addHeader(response, Integer.toString(bytes.length));
						debug.append("response Header: " + HeaderName.ContentLength.value() + "=" + bytes.length + "\n");
						Engine.logCouchDbManager.info("(FullSyncServlet) Remove prefix from response:\n" + debug);
						os.write(bytes);
					} else {
						String contentLength = HeaderName.ContentLength.getHeader(newResponse);
						if (contentLength != null) {
							HeaderName.ContentLength.addHeader(response, contentLength);
							debug.append("response Header: " + HeaderName.ContentLength.value() + "=" + contentLength + "\n");
						}
						Engine.logCouchDbManager.info("(FullSyncServlet) Copying response stream:\n" + debug);
						StreamUtils.copyAutoFlush(is, os);
					}
				} finally {
					newResponse.close();
				}
			}
		} catch (SessionStoreUnavailableException e) {
			// answered with 503 by the filter
			throw e;
		} catch (SecurityException e) {
			Engine.logCouchDbManager.warn("(FullSyncServlet) Failed to process request due to a security exception:\n" + e.getMessage() + "\n" + debug);
			response.setStatus(HttpServletResponse.SC_FORBIDDEN);
			HttpUtils.terminateNewSession(httpSession);
		} catch (EngineException e) {
			String message = e.getMessage();
			boolean anonymous = message != null && message.contains("anonymous user");
			if (anonymous) {
				Engine.logCouchDbManager.warn("(FullSyncServlet) Failed to process request: " + message + "\n" + debug);
			} else {
				Engine.logCouchDbManager.error("(FullSyncServlet) Failed to process request:\n" + debug, e);
			}
			// Couchbase Lite ends a continuous push on 403, but tries again after 500: the user may be logged in by then
			response.setStatus((anonymous && !isCouchbaseLite(request)) || e instanceof AuthenticationException
					? HttpServletResponse.SC_FORBIDDEN : HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
			HttpUtils.terminateNewSession(httpSession);
		} catch (Exception e) {
			if ("ClientAbortException".equals(e.getClass().getSimpleName())) {
				Engine.logCouchDbManager.info("(FullSyncServlet) Client disconnected:\n" + debug);
			} else {
				Engine.logCouchDbManager.error("(FullSyncServlet) Failed to process request:\n" + debug, e);
				response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
			}
			HttpUtils.terminateNewSession(httpSession);
		} finally {
			logContext.close();
			synchronized (httpSession) {
				Set<HttpServletRequest> set = SessionAttribute.fullSyncRequests.get(httpSession);
				if (set != null) {
					set.remove(request);
				}
			}
		}
	}

	private static boolean isCouchbaseLite(HttpServletRequest request) {
		var agent = HeaderName.UserAgent.getHeader(request);
		return agent != null && agent.startsWith("CouchbaseLite/1.");
	}

	private String filterRootResponse(String content) {
		try {
			var root = new JSONObject(content);
			var filtered = new JSONObject();
			for (var key : List.of("couchdb", "features", "uuid", "vendor", "version")) {
				if (root.has(key)) {
					filtered.put(key, root.get(key));
				}
			}
			return filtered.length() == 0 ? content : filtered.toString();
		} catch (Exception e) {
			return content;
		}
	}

	/**
	 * A public session can only update documents it is allowed to read: the current revision of
	 * each updated document must pass the document ACL, otherwise the whole request is refused.
	 */
	private void checkBulkDocsOwnership(FullSyncClient fsClient, String dbName, JSONObject bulkDocs, FullSyncAuthentication fsAuth) throws Exception {
		var docs = CouchKey.docs.JSONArray(bulkDocs);
		if (docs == null) {
			return;
		}
		var ids = new JSONArray();
		for (int i = 0; i < docs.length(); i++) {
			var doc = docs.optJSONObject(i);
			var id = doc == null ? null : doc.optString(CouchKey._id.key(), null);
			if (id != null && !id.startsWith("_design/") && !id.startsWith("_local/")) {
				ids.put(id);
			}
		}
		if (ids.length() == 0) {
			return;
		}
		var query = new HashMap<String, String>(1);
		query.put("include_docs", "true");
		var rows = CouchKey.rows.JSONArray(fsClient.postAllDocs(dbName, query, ids));
		for (int i = 0; rows != null && i < rows.length(); i++) {
			var current = rows.optJSONObject(i) == null ? null : rows.optJSONObject(i).optJSONObject("doc");
			if (current != null && !Engine.theApp.couchDbManager.checkDocumentACL(current, fsAuth)) {
				throw new SecurityException("The '" + dbName + "' database refused the update of a document the session cannot access");
			}
		}
	}

	/** Effective restrictions are combined independently, without changing any connector. */
	static record ReplicationPolicy(FullSyncReplicationAccess access, FullSyncAnonymousReplication anonymousReplication) {
		ReplicationPolicy restrict(ReplicationPolicy other) {
			var restrictedAccess = access == FullSyncReplicationAccess.deny || other.access == FullSyncReplicationAccess.deny
					? FullSyncReplicationAccess.deny
					: access == FullSyncReplicationAccess.pullOnly || other.access == FullSyncReplicationAccess.pullOnly
							? FullSyncReplicationAccess.pullOnly : FullSyncReplicationAccess.allow;
			var restrictedAnonymous = anonymousReplication == FullSyncAnonymousReplication.allow
					&& other.anonymousReplication == FullSyncAnonymousReplication.allow
							? FullSyncAnonymousReplication.allow : FullSyncAnonymousReplication.deny;
			return new ReplicationPolicy(restrictedAccess, restrictedAnonymous);
		}

		boolean allows(RequestParser requestParser, HttpMethodType method) {
			if (access == FullSyncReplicationAccess.deny || !isPublicReplicationRequest(requestParser, method)) {
				return false;
			}
			var special = requestParser.getSpecial();
			// Pull still needs POST reads and PUT/DELETE _local replication checkpoints.
			return access != FullSyncReplicationAccess.pullOnly
					|| !("_bulk_docs".equals(special) || "_ensure_full_commit".equals(special) || (special == null && method == HttpMethodType.PUT));
		}
	}

	/** Returns the combined policy of all connectors declaring this database, or null if none do. */
	private ReplicationPolicy getFullSyncReplicationPolicy(String dbName) {
		if (StringUtils.isBlank(dbName)) {
			return null;
		}
		ReplicationPolicy result = null;
		for (var projectName : Engine.theApp.databaseObjectsManager.getAllProjectNamesList()) {
			try {
				var project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(projectName);
				for (var connector : project.getConnectorsList()) {
					if (connector instanceof FullSyncConnector) {
						var fullSyncConnector = (FullSyncConnector) connector;
						if (fullSyncConnector.getDatabaseName().equals(dbName)) {
							var policy = new ReplicationPolicy(fullSyncConnector.getReplicationAccess(), fullSyncConnector.getAnonymousReplication());
							result = result == null ? policy : result.restrict(policy);
							if (result.access() == FullSyncReplicationAccess.deny) {
								return result;
							}
						}
					}
				}
			} catch (Exception e) {
				Engine.logCouchDbManager.warn("(FullSyncServlet) Failed to inspect project '" + projectName + "' for a FullSync connector", e);
			}
		}
		return result;
	}

	private void checkFullSyncAdminRequest(RequestParser requestParser, HttpMethodType method, boolean canWrite) {
		if (isFullSyncAdminReadRequest(requestParser, method) || (canWrite && isFullSyncAdminWriteRequest(requestParser, method))) {
			return;
		}
		throw new SecurityException("FullSync admin endpoint restriction.");
	}

	private boolean isFullSyncAdminReadRequest(RequestParser requestParser, HttpMethodType method) {
		var special = requestParser.getSpecial();
		if (StringUtils.isBlank(requestParser.getDbName())) {
			return FULLSYNC_ADMIN_SERVER_READ_SPECIALS.contains(special)
					&& (method == HttpMethodType.GET || method == HttpMethodType.HEAD);
		}
		if (special == null) {
			return method == HttpMethodType.GET || method == HttpMethodType.HEAD;
		}
		if ("_all_docs".equals(special) || "_bulk_get".equals(special) || "_changes".equals(special)) {
			return method == HttpMethodType.GET || method == HttpMethodType.HEAD || method == HttpMethodType.POST;
		}
		if ("_find".equals(special) || "_explain".equals(special) || "_revs_diff".equals(special)) {
			return method == HttpMethodType.POST;
		}
		if ("_index".equals(special) || "_local".equals(special)) {
			return method == HttpMethodType.GET || method == HttpMethodType.HEAD;
		}
		if ("_design".equals(special)) {
			return method == HttpMethodType.GET || method == HttpMethodType.HEAD || (method == HttpMethodType.POST && requestParser.getPath().contains("/_view/"));
		}
		return false;
	}

	private boolean isFullSyncAdminWriteRequest(RequestParser requestParser, HttpMethodType method) {
		if (StringUtils.isBlank(requestParser.getDbName())) {
			return false;
		}
		var special = requestParser.getSpecial();
		if (special == null) {
			return method == HttpMethodType.POST || method == HttpMethodType.PUT || method == HttpMethodType.DELETE;
		}
		if ("_bulk_docs".equals(special) || "_index".equals(special)) {
			return method == HttpMethodType.POST;
		}
		if ("_design".equals(special) || "_local".equals(special)) {
			return method == HttpMethodType.PUT || method == HttpMethodType.DELETE;
		}
		return "_ensure_full_commit".equals(special) && method == HttpMethodType.POST;
	}

	private ReplicationPolicy getPublicReplicationPolicy(RequestParser requestParser, HttpMethodType method) {
		var dbName = requestParser.getDbName();
		if (!isPublicReplicationRequest(requestParser, method)) {
			throw new SecurityException("FullSync public endpoint restriction.");
		}
		var policy = getFullSyncReplicationPolicy(dbName);
		if (policy == null || policy.access() == FullSyncReplicationAccess.deny) {
			throw new SecurityException(StringUtils.isBlank(dbName) ? "FullSync public endpoint restriction." : "The '" + dbName + "' database is not exposed by a FullSync connector");
		}
		if (!policy.allows(requestParser, method)) {
			throw new SecurityException("The '" + dbName + "' database only allows pull synchronization");
		}
		return policy;
	}

	/**
	 * Check the ACL of the document owning the requested attachment, and pin the request
	 * on the checked revision. Returns false if the response is already written.
	 */
	private boolean checkAttachmentACL(RequestParser requestParser, HttpServletRequest request, HttpServletResponse response, URIBuilder builder, FullSyncAuthentication fsAuth, StringBuffer debug) throws Exception {
		if (requestParser.getDocPath() == null) {
			throw new SecurityException("Attachment request without document");
		}
		var revs = new HashSet<String>();
		var params = new ArrayList<NameValuePair>();
		var query = request.getQueryString();
		if (query != null) {
			for (var param: URLEncodedUtils.parse(query, StandardCharsets.UTF_8)) {
				if ("rev".equals(param.getName())) {
					revs.add(param.getValue());
				} else {
					params.add(param);
				}
			}
		}
		if (revs.size() > 1) {
			throw new SecurityException("Attachment request for several revisions");
		}
		
		var docBuilder = new URIBuilder(Engine.theApp.couchDbManager.getFullSyncUrl() + requestParser.getDocPath());
		if (!revs.isEmpty()) {
			docBuilder.setParameter("rev", revs.iterator().next());
		}
		var docRequest = new HttpGet(docBuilder.build());
		HeaderName.Accept.addHeader(docRequest, MimeType.Json.value());
		var authBasicHeader = Engine.theApp.couchDbManager.getFullSyncClient().getAuthBasicHeader();
		if (authBasicHeader != null) {
			docRequest.addHeader(authBasicHeader);
		}
		
		long requestTime = System.currentTimeMillis();
		try (var docResponse = httpClient.get().execute(docRequest)) {
			int code = docResponse.getStatusLine().getStatusCode();
			var entity = docResponse.getEntity();
			var content = entity == null ? "" : EntityUtils.toString(entity, StandardCharsets.UTF_8);
			debug.append("attachment ACL check: GET " + docRequest.getURI() + " -> " + code + " in " + (System.currentTimeMillis() - requestTime) + " ms\n");
			if (code != HttpServletResponse.SC_OK) {
				response.setStatus(code);
				response.setContentType(MimeType.Json.value());
				response.setCharacterEncoding("UTF-8");
				try (var writer = response.getWriter()) {
					writer.write(content);
				}
				Engine.logCouchDbManager.info("(FullSyncServlet) Attachment's document not available:\n" + debug);
				return false;
			}
			var document = new JSONObject(content);
			if (!Engine.theApp.couchDbManager.checkDocumentACL(document, fsAuth)) {
				throw new SecurityException("No access to the attachments of the document '" + CouchKey._id.String(document) + "'");
			}
			params.add(new BasicNameValuePair("rev", CouchKey._rev.String(document)));
			builder.setParameters(params);
			return true;
		}
	}
	
	private static boolean isPublicReplicationRequest(RequestParser requestParser, HttpMethodType method) {
		var special = requestParser.getSpecial();
		if (special == null) {
			// Existing apps can address attachments directly through /db/docid/attachment.
			// Couchbase Lite pushes a document with large attachments alone, the others go through _bulk_docs.
			return method == HttpMethodType.GET || method == HttpMethodType.HEAD || (method == HttpMethodType.PUT && requestParser.isDocumentPush());
		}
		if (!PUBLIC_REPLICATION_SPECIALS.contains(special)) {
			return false;
		}
		if ("_bulk_docs".equals(special) || "_revs_diff".equals(special) || "_ensure_full_commit".equals(special)) {
			return method == HttpMethodType.POST;
		}
		if ("_all_docs".equals(special) || "_bulk_get".equals(special) || "_changes".equals(special)) {
			return method == HttpMethodType.GET || method == HttpMethodType.HEAD || method == HttpMethodType.POST;
		}
		if ("_design".equals(special)) {
			return !requestParser.hasAttachment() && requestParser.getDocId() != null
					&& (method == HttpMethodType.GET || method == HttpMethodType.HEAD);
		}
		if ("_local".equals(special)) {
			return !requestParser.hasAttachment() && requestParser.getDocId() != null
					&& (method == HttpMethodType.GET || method == HttpMethodType.HEAD || method == HttpMethodType.PUT || method == HttpMethodType.DELETE);
		}
		return false;
	}
	
	static class RequestParser {
		static final private Pattern pPath = Pattern.compile("^((?:/(_[^/]*))?(?:/([^/]*))?(?:/(_[^/]*))?(?:/([^/]*))?(?:/*)(.*))$");
		
		private String path;
		private String special;
		private String dbName;
		private String docId;
		private String docPath;
		private boolean attachment = false;
		private boolean documentPush = false;
		
		RequestParser(HttpServletRequest request, String prefix) throws UnsupportedEncodingException {
			String requestURI = request.getRequestURI();
			String contextPath = request.getContextPath();
			requestURI = requestURI.substring(contextPath.length());
			
			String servletPath = request.getServletPath();
			String request_path = requestURI.substring(requestURI.indexOf(servletPath) + servletPath.length());
			
			request_path = replace2F.matcher(request_path).replaceFirst("$1/");
			
			Matcher mPath = pPath.matcher(request_path);
			if (mPath.matches()) {
				path = mPath.group(1);
				special = mPath.group(2);
				checkSpecialSegment(special);
				if (special == null) {
					dbName = mPath.group(3);
					special = mPath.group(4);
					docId = mPath.group(5);
					checkSpecialSegment(special);
					checkNameSegment(dbName);
					checkNameSegment(docId);
					attachment = docId != null && !mPath.group(6).isEmpty();
					if (!dbName.isEmpty()) {
						path = path.replaceFirst("/", "/" + prefix);
						if (special == null && StringUtils.isNotEmpty(docId)) {
							docPath = "/" + prefix + dbName + "/" + docId;
							// CouchDB may decode a "+" as a space
							documentPush = path.equals(docPath) && docId.indexOf('+') == -1 && "new_edits=false".equals(request.getQueryString())
									&& request.getContentType() != null && DOCUMENT_PUSH_TYPE.matcher(request.getContentType()).matches();
						}
					}
				}
			}
		}

		/**
		 * Special endpoint names are plain ASCII: an encoded form would not be recognized by the checks
		 * below while CouchDB decodes it.
		 */
		private static void checkSpecialSegment(String segment) {
			if (segment != null && segment.indexOf('%') != -1) {
				throw new SecurityException("FullSync request path restriction.");
			}
		}

		/**
		 * A database or document segment must not become a special endpoint once decoded by CouchDB.
		 */
		private static void checkNameSegment(String segment) {
			if (segment != null && !segment.startsWith("_") && segment.indexOf('%') != -1) {
				String decoded;
				try {
					decoded = URLDecoder.decode(segment.replace("+", "%2B"), StandardCharsets.UTF_8);
				} catch (IllegalArgumentException e) {
					throw new SecurityException("FullSync request path restriction.");
				}
				if (decoded.startsWith("_")) {
					throw new SecurityException("FullSync request path restriction.");
				}
			}
		}

		public String getPath() {
			return path;
		}

		public String getSpecial() {
			return special;
		}

		public String getDbName() {
			return dbName;
		}

		public String getDocId() {
			return docId;
		}
		
		public String getDocPath() {
			return docPath;
		}

		private boolean isRootRequest() {
			return special == null && docId == null && StringUtils.isBlank(dbName);
		}
		
		/** A document sent by a replication with its attachments, its revision being already known. */
		private boolean isDocumentPush() {
			return documentPush;
		}
		
		private boolean hasAttachment() {
			return attachment;
		}
	}
}
