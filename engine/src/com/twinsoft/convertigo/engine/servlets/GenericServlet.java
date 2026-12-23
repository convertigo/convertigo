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

import com.twinsoft.convertigo.engine.sessions.SessionStoreUnavailableException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import javax.xml.soap.SOAPMessage;

import org.apache.commons.fileupload.FileItem;
import org.apache.commons.fileupload.FileUploadBase.FileSizeLimitExceededException;
import org.apache.commons.fileupload.FileUploadBase.SizeLimitExceededException;
import org.apache.commons.fileupload.disk.DiskFileItemFactory;
import org.apache.commons.fileupload.servlet.ServletFileUpload;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.AttachmentManager.AttachmentDetails;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.MigrationManager;
import com.twinsoft.convertigo.engine.enums.HeaderName;
import com.twinsoft.convertigo.engine.enums.MimeType;
import com.twinsoft.convertigo.engine.enums.Parameter;
import com.twinsoft.convertigo.engine.enums.SessionAttribute;
import com.twinsoft.convertigo.engine.requesters.GenericRequester;
import com.twinsoft.convertigo.engine.requesters.Requester;
import com.twinsoft.convertigo.engine.requesters.ServletRequester;
import com.twinsoft.convertigo.engine.requesters.WebServiceServletRequester;
import com.twinsoft.convertigo.engine.json.JsonStreamedResponse;
import com.twinsoft.convertigo.engine.util.HttpServletRequestTwsWrapper;
import com.twinsoft.convertigo.engine.util.HttpUtils;
import com.twinsoft.convertigo.engine.util.JakartaServletFileUploadSupport;
import com.twinsoft.convertigo.engine.util.RequestScopedHttpServletRequest;
import com.twinsoft.convertigo.engine.util.SOAPUtils;
import com.twinsoft.convertigo.engine.util.ServletUtils;
import com.twinsoft.convertigo.engine.util.XMLUtils;
import com.twinsoft.convertigo.engine.util.XmlUseCounter;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

public abstract class GenericServlet extends HttpServlet {

	private static final long serialVersionUID = -6386155197912471410L;

	/** Content types a caller may request through the __content_type parameter. */
	private static final List<String> CALLER_CONTENT_TYPE_WHITELIST = List.of(
			MimeType.Plain.value(), MimeType.Json.value(), MimeType.OctetStream.value());

	public GenericServlet() {
	}

	private void handleStaticData(HttpServletRequest request, HttpServletResponse response) {
		var resourceUri = request.getServletPath();
		Engine.logContext.debug("Serving static resource: " + resourceUri);
		var realPath = getServletContext().getRealPath(resourceUri);
		if (realPath == null) {
			try (InputStream is = getServletContext().getResourceAsStream(resourceUri)) {
				if (is == null) {
					response.sendError(HttpServletResponse.SC_NOT_FOUND, "Static resource " + resourceUri + " not found");
					return;
				}
				// fallback stream without range when realPath is unavailable
				HttpUtils.applyCorsHeaders(request, response);
				var ct = getServletContext().getMimeType(resourceUri);
				if (ct != null) {
					response.setContentType(ct);
				}
				is.transferTo(response.getOutputStream());
				return;
			} catch (IOException e) {
				Engine.logContext.trace("Error serving static resource: " + resourceUri);
				return;
			}
		}
		var file = new File(realPath);
		var mimeType = getServletContext().getMimeType(resourceUri);
		try {
			ServletUtils.serveFile(file, request, response, mimeType);
		} catch (IOException e) {
			Engine.logContext.trace("Error serving static resource: " + resourceUri, e);
		}
	}

	private static String getServletBaseUrl(HttpServletRequest request) {
		String base = request.getScheme() + "://" + request.getServerName() + ":" + request.getServerPort();
		String requestURI = request.getRequestURI();
		int i = requestURI.lastIndexOf('/');
		return base + requestURI.substring(0, i);
	}

	@Override
	protected void doGet(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		doRequest(request, response);
	}

	@Override
	protected void doPost(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		doRequest(request, response);
	}

	@Override
	protected void doDelete(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		doRequest(request, response);
	}

	@Override
	protected void doHead(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		doRequest(request, response);
	}

	@Override
	protected void doOptions(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		String corsOrigin = HttpUtils.applyCorsHeaders(request, response);
		if (corsOrigin != null) {
			Engine.logEngine.trace("Add CORS header for OPTIONS: " + corsOrigin);
		}
		response.setStatus(HttpServletResponse.SC_NO_CONTENT);
	}

	@Override
	protected void doPut(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		doRequest(request, response);
	}

	@Override
	protected void doTrace(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		doRequest(request, response);
	}

	protected void doRequest(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		try (var attribution = com.twinsoft.convertigo.engine.util.AllocationTrace.beginRequest();
				var timing = com.twinsoft.convertigo.engine.util.TimingTrace.open("servlet", getClass().getSimpleName())) {
			doRequestWithTiming(request, response);
		}
	}

	private void doRequestWithTiming(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		request.setAttribute("response", response);
		HttpUtils.applyCorsHeaders(request, response);
		HttpServletRequestTwsWrapper wrapped_request = new HttpServletRequestTwsWrapper(request);
		request = wrapped_request;

		String baseUrl = getServletBaseUrl(request);
		boolean isProject;

		if ((isProject = baseUrl.contains("/projects/") || baseUrl.contains("/system/")) || baseUrl.contains("/webclipper/")) {
			long t0 = System.currentTimeMillis();
			com.twinsoft.convertigo.engine.requesters.JsonResponse ownedJson = null;
			// Some protocols (XSRF/MTOM) acquire a session before reaching the requester.
			request.setAttribute("convertigo.session.initiallyPresent", request.getSession(false) != null);
			try {
				prepareRequestSession(wrapped_request);
				if (EnginePropertiesManager.getPropertyAsBoolean(PropertyName.XSRF_API)) {
					HttpUtils.checkXSRF(request, response);
				}
				if (refuseEncodedParameters(request, response)) {
					return;
				}

				if (isProject && request.getMethod().equalsIgnoreCase("OPTIONS") && Engine.isStarted) {
					Project project = null;
					String projectName = request.getParameter(Parameter.Project.getName());
					if (projectName == null) {
						projectName = request.getRequestURI().replaceFirst(".*/projects/(.*?)/.*", "$1");
					}

					if (!projectName.contains("/")) {
						try {
							MigrationManager.waitProjectForRequest(projectName);
							project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(projectName);
						} catch (Exception e) { }
					}

					if (project == null) {
						response.setStatus(HttpServletResponse.SC_NOT_FOUND);
						return;
					}

					HttpUtils.applyFilterCorsHeaders(request, response, project.getCorsOrigin());

					response.setStatus(HttpServletResponse.SC_NO_CONTENT);
					return;
				}

				XmlUseCounter.Counts xmlCounts = XmlUseCounter.isEnabled() ? XmlUseCounter.begin() : null;
				long timingStart = com.twinsoft.convertigo.engine.util.TimingTrace.start();
				var stream = streamsRows() ? new StreamCommit(request, response) : null;
				if (stream != null) request.setAttribute(com.twinsoft.convertigo.engine.flow.rows.RowStreamCommit.ATTRIBUTE, stream);
				Object result = processRequest(request);
				if (result instanceof com.twinsoft.convertigo.engine.requesters.JsonResponse json) ownedJson = json;

				HttpUtils.applyCorsHeaders(request, response);

				/**
				 * Disabled since #253 : Too much HTML Connector cookies in
				 * response header make a tomcat exception
				 * http://sourceus.twinsoft.fr/ticket/253 cookies must be in xml
				 * if wanted, not in headers
				 * 
				 * Vector cookies = (Vector)
				 * request.getAttribute("convertigo.cookies"); for (int i=0;
				 * i<cookies.size(); i++) { String sCookie =
				 * (String)cookies.elementAt(i);
				 * response.addHeader("Set-Cookie", sCookie);
				 * Engine.logContext.trace("[GenericServlet] Set-Cookie: " +
				 * sCookie); }
				 */

				String requested_content_type = prepareTextRequesterResponse(request, response);

				try {

					if (stream != null && stream.committed()) {
						// the run has written the response in stream
						response.flushBuffer();
					} else if (result != null) {

						Boolean b = (Boolean) request.getAttribute("convertigo.isErrorDocument");
						if (b.booleanValue()) {
							Requester requester = getRequester();
							boolean bThrowHTTP500 = false;

							if (requester instanceof WebServiceServletRequester) {
								bThrowHTTP500 = Boolean.parseBoolean(EnginePropertiesManager
										.getProperty(EnginePropertiesManager.PropertyName.THROW_HTTP_500_SOAP_FAULT));
							}
							else if (requester instanceof ServletRequester) {
								bThrowHTTP500 = Boolean.parseBoolean(EnginePropertiesManager
										.getProperty(EnginePropertiesManager.PropertyName.THROW_HTTP_500));
							}

							if (bThrowHTTP500) {
								response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
								Engine.logEngine.debug("(GenericServlet) Requested HTTP 500 status code");
							}
						}
						else {
							applyCustomStatus(request, response);
						}

						if (result instanceof AttachmentDetails) {
							AttachmentDetails attachment = (AttachmentDetails) result;
							try (InputStream input = attachment.getInputStream()) {
								String contentType = attachment.getContentType();

								if (requested_content_type != null) {
									contentType = requested_content_type;
								}

								String name = attachment.getName();

								HeaderName.ContentType.setHeader(response, contentType);
								HeaderName.ContentLength.setHeader(response, Long.toString(attachment.getLength()));
								HeaderName.ContentDisposition.setHeader(response, "attachment; filename=\"" + name + "\"");

								applyCustomHeaders(request, response);

								try (OutputStream out = response.getOutputStream()) {
									input.transferTo(out);
									out.flush();
								}
							}
						} else if (result instanceof JsonStreamedResponse) {
							// a JSON answer written in stream: the same bytes as the byte[] of its text, without its length
							JsonStreamedResponse streamed = (JsonStreamedResponse) result;
							if (requested_content_type != null) {
								response.setContentType(requested_content_type);
							} else {
								response.setContentType(getContentType(request));
								response.setCharacterEncoding((String) request.getAttribute("convertigo.charset"));
							}
							applyCustomHeaders(request, response);
							Writer writer = new java.io.OutputStreamWriter(response.getOutputStream(), streamed.getCharset());
							streamed.writeTo(writer);
							writer.flush();
						} else if (result instanceof com.twinsoft.convertigo.engine.requesters.JsonResponse json) {
							try (json) {
								response.setContentType(requested_content_type != null ? requested_content_type : getContentType(request));
								response.setCharacterEncoding((String) request.getAttribute("convertigo.charset"));
								applyCustomHeaders(request, response);
								int status = json.prepare();
								if (status != 0) response.setStatus(status);
								json.writeToResponse(response.getWriter());
							}
						} else if (result instanceof byte[]) {
							if (requested_content_type != null) {
								response.setContentType(requested_content_type);
							} else {
								response.setContentType(getContentType(request));
								response.setCharacterEncoding((String) request.getAttribute("convertigo.charset"));
							}
							HeaderName.ContentLength.addHeader(response, "" + ((byte[]) result).length);

							applyCustomHeaders(request, response);

								try (OutputStream out = response.getOutputStream()) {
									out.write((byte[]) result);
									out.flush();
								}
							} else {
							String sResult = "";
							if (result instanceof String) {
								sResult = (String) result;
							} else if (result instanceof Document) {
								sResult = XMLUtils.prettyPrintDOM((Document) result);
							} else if (result instanceof SOAPMessage){
								sResult = SOAPUtils.toString((SOAPMessage) result, (String) request.getAttribute("convertigo.charset"));
							}

							applyCustomHeaders(request, response);

								try (Writer writer = response.getWriter()) {
									writer.write(sResult);
									writer.flush();
								}
							}
					} else {
						applyCustomHeaders(request, response);

						response.setStatus(HttpServletResponse.SC_NO_CONTENT);
					}
				} catch (IOException e) {
					// The connection has probably been reset by peer
					Engine.logContext
					.warn("[GenericServlet] The connection has probably been reset by peer (IOException): "
							+ e.getMessage());
				} finally {
					com.twinsoft.convertigo.engine.util.TimingTrace.end(timingStart, "servlet", request.getParameter("__project") + "." + request.getParameter("__sequence"));
					if (xmlCounts != null) {
						Engine.logEngine.warn("(XmlUseCounter) " + request.getParameter("__project") + "." + request.getParameter("__sequence")
								+ " " + xmlCounts);
						XmlUseCounter.end();
					}
					onFinally(request);
				}
			} catch (Exception e) {
				if (!SessionStoreUnavailableException.isCause(e)) {
					Engine.logContext.error("Unable to process the request!", e);
				}
				if (!(request.getAttribute(com.twinsoft.convertigo.engine.flow.rows.RowStreamCommit.ATTRIBUTE) instanceof StreamCommit stream && stream.committed())) {
					processException(request, response, e);
				} else {
					// a run that streams took the writer, but nothing may have been sent yet
					SessionStoreUnavailableException.respond(response, e);
				}
			}
			finally {
				if (ownedJson != null) try { ownedJson.close(); } catch (IOException ignored) { }
				// the response is written: the uploaded files are no longer used
				JakartaServletFileUploadSupport.removeUploadFolder(request);
				try {
					long t1 = System.currentTimeMillis();
					Engine.theApp.pluginsManager.fireHttpServletRequestEnd(request, t0, t1);
				} finally {
					if (wrapped_request.getRequest() instanceof RequestScopedHttpServletRequest scopedRequest) {
						scopedRequest.close();
					}
				}
			}
		} else {
			// Not a valid Convertigo invocation URL, use retrieve as static
			// resource
			handleStaticData(request, response);
			return;
		}
	}

	/** The encryption of the request parameters was removed: a request that still sends them encrypted gets a clear error. */
	static boolean refuseEncodedParameters(HttpServletRequest request, HttpServletResponse response) throws IOException {
		if (request.getParameter(Parameter.Encoded.getName()) == null) {
			return false;
		}
		String message = "The encryption of request parameters (" + Parameter.Encoded.getName() + ") is no longer supported: send the parameters in clear, over HTTPS.";
		Engine.logContext.warn("(GenericServlet) " + message + " Request: " + request.getRequestURI());
		response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
		response.setContentType("text/plain; charset=UTF-8");
		response.getWriter().print(message);
		return true;
	}

	static void prepareRequestSession(HttpServletRequestTwsWrapper request) {
		String removeSession = request.getParameter(Parameter.RemoveSession.getName());
		if (removeSession != null && !"false".equals(removeSession)
				&& !(request.getRequest() instanceof RequestScopedHttpServletRequest)
				&& request.getSession(false) == null) {
			// Keep the parameter wrapper outermost so multipart fields remain available.
			request.setRequest(new RequestScopedHttpServletRequest((HttpServletRequest) request.getRequest()));
		}
	}

	void onFinally(HttpServletRequest request) {
		// Supervision mode
		String supervision = request.getParameter(Parameter.Supervision.getName());
		if (supervision != null) {
			Engine.logContext
			.debug("[GenericServlet] Supervision mode => invalidating HTTP session in 30s.");
			removeSession(request, 30);
		}

		// Removes context and session when finished
		// Note: case of context.requireEndOfContext has been set in
		// scope
		if (request.getAttribute("convertigo.requireEndOfContext") != null) {
			HttpSession session = request.getSession(false);
			// Recheck after processing: another request may have authenticated this new session meanwhile.
			if (!Boolean.TRUE.equals(request.getAttribute("convertigo.failedNewSession"))
					|| SessionAttribute.authenticatedUser.get(session) == null) {
				removeContext(request);
				removeSession(request, 1);
			}
		}

		// Removes context when finished
		String removeContextParam = request.getParameter(Parameter.RemoveContext.getName());
		if (removeContextParam == null) {
			// case of a mother sequence (context is removed by
			// default)
			Boolean removeContextAttr = (Boolean) request
					.getAttribute("convertigo.context.removalRequired");
			if ((removeContextAttr != null) && removeContextAttr.booleanValue()) {
				removeContext(request, false);
			}
		} else {
			// other cases (remove context if exist __removeContext
			// or __removeContext=true/false)
			if (!("false".equals(removeContextParam))) {
				// the response is complete only once this returns: another request of the context removes it at its end
				removeContext(request, false);
			}
		}

		// Removes session when finished
		String removeSessionParam = request.getParameter(Parameter.RemoveSession.getName());
		if (removeSessionParam != null) {
			// __removeSession or __removeSession=true/false
			// or __removeSession=xx (where xx is a number of seconds)
			if (!("false".equals(removeSessionParam))) {
				int interval = 1;
				try {
					interval = Integer.parseInt(removeSessionParam, 10);
				}
				catch (Exception e) {}
				removeSession(request, interval);
			}
		}
	}

	private void removeContext(HttpServletRequest request) {
		removeContext(request, true);
	}

	/** @param wait false: the removal is left to another request holding the context, if any, at its end */
	private void removeContext(HttpServletRequest request, boolean wait) {
		if (Engine.isEngineMode()) {
			Context context = (Context) request.getAttribute("convertigo.context");
			if (context != null) {
				Engine.logContext.debug("[GenericServlet] End of context " + context.contextID
						+ " (" + context + ") required => removing context");
				if (wait) {
					Engine.theApp.contextManager.remove(context, request.getSession(false));
				} else {
					Engine.theApp.contextManager.removeAtEndOfRequest(context, request.getSession(false));
				}
			}
		}
		request.removeAttribute("convertigo.context");
	}

	protected void removeSession(HttpServletRequest request, int interval) {
		if (Engine.isEngineMode()) {
			Engine.logContext.debug("[GenericServlet] End of session required => try to invalidate session");
			try {
				HttpSession httpSession = request.getSession(false);
				if (httpSession == null) {
					return;
				}
				boolean isAdminSession = Engine.authenticatedSessionManager.isAuthenticated(httpSession);
				if (!isAdminSession && Engine.theApp.contextManager.isSessionEmpty(httpSession)) {
					Engine.logContext
					.debug("[GenericServlet] The owner HTTP session is empty => invalidating HTTP session in "
							+ interval + "s.");
					httpSession.setMaxInactiveInterval(interval);
				}
			} catch (Exception e) {
				Engine.logContext.debug("[GenericServlet] End of session required => failed to get the session: " + e);
			}
		}
	}

	public void processException(HttpServletRequest request, HttpServletResponse response, Exception e)
			throws ServletException {
		if (SessionStoreUnavailableException.respond(response, e)) {
			return;
		}
		boolean hide_error = EnginePropertiesManager.getProperty( PropertyName.HIDING_ERROR_INFORMATION ).equals( "true" );
		boolean bThrowHTTP500 = Boolean.parseBoolean(EnginePropertiesManager
				.getProperty(EnginePropertiesManager.PropertyName.THROW_HTTP_500));

		HttpUtils.applyCorsHeaders(request, response);
		Engine.logEngine.error("Unexpected exception", e);

		if (bThrowHTTP500) {
			if(hide_error) 
				throw new ServletException();
			else
				throw new ServletException(e);
		} else {
			try {
				HeaderName.XConvertigoException.addHeader(response, hide_error ? "" : e.getClass().getName());
				response.setContentType(MimeType.Plain.value());
					try (PrintWriter out = response.getWriter()) {
						out.println("Convertigo error:" + (hide_error ? "" : e.getMessage()));
					}
				} catch (IOException e1) {
				Engine.logEngine.error("Unexpected exception", e1);
				if (hide_error) 
					throw new ServletException();
				else
					throw new ServletException(e);
			}
		}
	}

	public Object processRequest(HttpServletRequest request) throws Exception {
		HttpServletRequestTwsWrapper twsRequest = request instanceof HttpServletRequestTwsWrapper ? (HttpServletRequestTwsWrapper) request : null;

		try {
			// Check multipart request
			if (JakartaServletFileUploadSupport.isMultipartContent(request)) {
				Engine.logContext.debug("(ServletRequester.initContext) Multipart resquest");

				// Create a factory for disk-based file items
				DiskFileItemFactory factory = new DiskFileItemFactory();

				// Set factory constraints
				factory.setSizeThreshold(1000);

				// removed with the uploaded files once the response, which can stream one of them, is written
				File temporaryFile = JakartaServletFileUploadSupport.newUploadFolder(request);
				int cptFile = 0;
				// the folder is only created to write an item: by the factory over the size threshold, or an uploaded file
				factory.setRepository(temporaryFile);
				Engine.logContext.debug("(ServletRequester.initContext) Temporary folder for upload is : " + temporaryFile.getAbsolutePath());

				// Create a new file upload handler
				ServletFileUpload upload = new ServletFileUpload(factory);

				// Set overall request size constraint
				upload.setSizeMax(EnginePropertiesManager.getPropertyAsLong(PropertyName.FILE_UPLOAD_MAX_REQUEST_SIZE));
				upload.setFileSizeMax(EnginePropertiesManager.getPropertyAsLong(PropertyName.FILE_UPLOAD_MAX_FILE_SIZE));

				// Parse the request
				List<FileItem> items = JakartaServletFileUploadSupport.parseRequest(upload, request);

				for (FileItem fileItem : items) {
					String parameterName = fileItem.getFieldName();
					String parameterValue;
					if (fileItem.isFormField()) {
						String ct = fileItem.getContentType();
						parameterValue = ct != null && ct.contains("charset=") ? fileItem.getString() : fileItem.getString(StandardCharsets.UTF_8.name());
						Engine.logContext.trace("(ServletRequester.initContext) Value for field '" + parameterName + "' : " + parameterValue);
					} else {
						String name = fileItem.getName().replaceFirst("^.*(?:\\\\|/)(.*?)$", "$1");
						if (name.length() > 0) {
							File wDir = new File(temporaryFile, "" + (++cptFile));
							wDir.mkdirs();
							File wFile = new File(wDir, name);
							fileItem.write(wFile);
							fileItem.delete();
							parameterValue = wFile.getAbsolutePath();
							Engine.logContext.debug("(ServletRequester.initContext) Temporary uploaded file for field '" + parameterName + "' : " + parameterValue);
						} else {
							Engine.logContext.debug("(ServletRequester.initContext) No temporary uploaded file for field '" + parameterName + "', empty name");
							parameterValue = "";
						}
					}

					if (twsRequest != null) {
						twsRequest.addParameter(parameterName, parameterValue);
					}
				}
			}

			if (twsRequest != null) {
				// A multipart body may carry __removeSession rather than the query string.
				prepareRequestSession(twsRequest);
			}

			Requester requester = getRequester();
			request.setAttribute("convertigo.requester", requester);

			Object result = requester.processRequest(request);

			processRequestEnd(request, requester);

			return result;
		} catch (Exception e) {
			if (SessionStoreUnavailableException.isCause(e)) {
				throw e;
			}
			request.setAttribute("convertigo.isErrorDocument", true);
			var requester = request.getAttribute("convertigo.requester") instanceof Requester current ? current : getRequester();
			requester.context = new Context("");
			requester.context.httpServletRequest = request;
			requester.inputData = request;
			Throwable callerError = requester instanceof GenericRequester generic ? generic.getCallerError(e) : e;
			var error = Engine.buildErrorDocument(callerError, requester, requester.context);
			if ((e instanceof FileSizeLimitExceededException || e instanceof SizeLimitExceededException) && request.getAttribute("response") instanceof HttpServletResponse resp) {
				resp.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
				if (requester.context.getXpathApi().selectSingleNode(error, "/document/error/code") instanceof Element elt) {
					elt.setTextContent(Integer.toString(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE));
				}
			}
			Object response = error;
			if (requester instanceof GenericRequester grec) {
				response = grec.postGetDocument(error);
			}
			return response;
		}
	}

	void processRequestEnd(HttpServletRequest request, Requester requester) {
		Context context = requester.context;

		request.setAttribute("convertigo.cookies", context.getCookieStrings());

		String trSessionId = context.getSequenceTransactionSessionId();
		if (trSessionId != null) {
			request.setAttribute("sequence.transaction.sessionid", trSessionId);
		}

		boolean isNew = true;
		HttpSession session = request.getSession(false);
		if (session != null) {
			if (SessionAttribute.isNew.has(session)) {
				isNew = false;
			} else {
				SessionAttribute.isNew.set(session, true);
			}
		}

		// An error does not authorize ending a session/context inherited from an earlier request.
		boolean failedNewSession = requester instanceof GenericRequester generic && generic.isNewHttpSession()
				&& isNew && context.isErrorDocument && SessionAttribute.authenticatedUser.get(session) == null;
		if (failedNewSession && !context.requireEndOfContext) {
			request.setAttribute("convertigo.failedNewSession", Boolean.TRUE);
		}
		if (requester.context.requireEndOfContext || failedNewSession) {
			// request.setAttribute("convertigo.requireEndOfContext",
			// requester);
			request.setAttribute("convertigo.requireEndOfContext", Boolean.TRUE);
		}

		if (request.getAttribute("convertigo.contentType") == null) { // if
			// contentType
			// set by
			// webclipper
			// servlet
			// (#320)
			request.setAttribute("convertigo.contentType", context.contentType);
		}

		request.setAttribute("convertigo.cacheControl", context.cacheControl);
		request.setAttribute("convertigo.context", context);
		request.setAttribute("convertigo.isErrorDocument", Boolean.valueOf(context.isErrorDocument));
		request.setAttribute("convertigo.context.removalRequired", Boolean.valueOf(context.removalRequired()));
		if (request.getAttribute("convertigo.charset") == null) {
			request.setAttribute("convertigo.charset", "UTF-8");
		}
	}

	public abstract Requester getRequester();

	public String getContentType(HttpServletRequest request) {
		String contentType = (String) request.getAttribute("convertigo.contentType");
		if (contentType == null)
			contentType = getDefaultContentType();
		return contentType;
	}

	public String getCacheControl(HttpServletRequest request) {
		String cacheControl = (String) request.getAttribute("convertigo.cacheControl");
		if (cacheControl == null)
			cacheControl = "false";
		return cacheControl;
	}

	public String getDefaultContentType() {
		return MimeType.Html.value();
	}

	public abstract String getDocumentExtension();

	/** @return the content type the caller asks through the __content_type parameter, or null if none or not in the whitelist */
	protected static String getRequestedContentType(HttpServletRequest request) {
		var requestedContentType = request.getParameter(Parameter.ContentType.getName());
		if (requestedContentType != null
				&& !CALLER_CONTENT_TYPE_WHITELIST.contains(requestedContentType.trim().toLowerCase(Locale.ROOT))) {
			Engine.logEngine.debug("(GenericServlet) Ignored caller Content-Type override: " + requestedContentType);
			return null;
		}
		return requestedContentType;
	}

	protected String prepareTextRequesterResponse(HttpServletRequest request, HttpServletResponse response) {
		response.addHeader("Expires", "-1");

		if (getCacheControl(request).equals("false")) {
			HeaderName.CacheControl.addHeader(response,
					"no-store, no-cache, must-revalidate, post-check=0, pre-check=0");
		}

		var trSessionId = (String) request.getAttribute("sequence.transaction.sessionid");
		if ((trSessionId != null) && (!trSessionId.equals(""))) {
			response.setHeader("Transaction-JSessionId", trSessionId);
		}

		var requestedContentType = getRequestedContentType(request);
		var contentType = getContentType(request);
		if (requestedContentType != null && !requestedContentType.equals(contentType)) {
			Engine.logEngine.debug("(GenericServlet) Override Content-Type requested to change : " + contentType + " to " + requestedContentType);
			contentType = requestedContentType;
		} else {
			requestedContentType = null;
		}

		response.setContentType(contentType);
		if (contentType.startsWith("text")) {
			var charset = (String) request.getAttribute("convertigo.charset");
			if (charset != null && charset.length() > 0) {
				response.setCharacterEncoding(charset);
			}
		}

		return requestedContentType;
	}

	/** true for a servlet whose JSON response a run may write in stream, before its end */
	protected boolean streamsRows() {
		return false;
	}

	/** The response committed from the thread of a run that streams its rows, as the JSON response of this servlet. */
	private final class StreamCommit implements com.twinsoft.convertigo.engine.flow.rows.RowStreamCommit {
		private final HttpServletRequest request;
		private final HttpServletResponse response;
		private volatile boolean committed;

		StreamCommit(HttpServletRequest request, HttpServletResponse response) {
			this.request = request;
			this.response = response;
		}

		@Override public java.io.Writer commit(Context context) throws IOException {
			// the attributes processRequestEnd sets after the run, from the context of the run
			request.setAttribute("convertigo.cacheControl", context.cacheControl);
			if (request.getAttribute("convertigo.charset") == null) {
				request.setAttribute("convertigo.charset", "UTF-8");
			}
			String trSessionId = context.getSequenceTransactionSessionId();
			if (trSessionId != null) {
				request.setAttribute("sequence.transaction.sessionid", trSessionId);
			}
			HttpUtils.applyCorsHeaders(request, response);
			String requestedContentType = prepareTextRequesterResponse(request, response);
			applyCustomStatus(request, response);
			response.setContentType(requestedContentType != null ? requestedContentType : getContentType(request));
			response.setCharacterEncoding((String) request.getAttribute("convertigo.charset"));
			applyCustomHeaders(request, response);
			committed = true;
			// a PrintWriter keeps its errors: a gone client fails the next flush of the run
			var output = response.getWriter();
			java.io.Writer writer = new java.io.Writer() {
				@Override public void write(char[] buffer, int offset, int length) { output.write(buffer, offset, length); }
				@Override public void write(String text, int offset, int length) { output.write(text, offset, length); }
				@Override public void flush() throws IOException {
					output.flush();
					if (output.checkError()) throw new IOException("JSON response connection failed");
				}
				@Override public void close() { output.close(); }
			};
			// the cache keeps the text of the answer when it ends complete
			return context.nativeJsonCache == null ? writer : new com.twinsoft.convertigo.engine.cache.NativeJsonCache.Tee(writer, context.nativeJsonCache);
		}

		@Override public boolean committed() {
			return committed;
		}
	}

	private void applyCustomHeaders(HttpServletRequest request, HttpServletResponse response) {
		ServletUtils.applyCustomHeaders(request, response);
	}
	private void applyCustomStatus(HttpServletRequest request, HttpServletResponse response) {
		ServletUtils.applyCustomStatus(request, response);
	}
}
