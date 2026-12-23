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

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Writer;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.twinsoft.api.Session;
import com.twinsoft.convertigo.beans.core.UrlAuthentication;
import com.twinsoft.convertigo.beans.core.UrlMapper;
import com.twinsoft.convertigo.beans.core.UrlMappingOperation;
import com.twinsoft.convertigo.beans.rest.AbstractRestOperation;
import com.twinsoft.convertigo.engine.AttachmentManager.AttachmentDetails;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.KeyExpiredException;
import com.twinsoft.convertigo.engine.LogParameters;
import com.twinsoft.convertigo.engine.MaxCvsExceededException;
import com.twinsoft.convertigo.engine.RestApiManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.enums.HeaderName;
import com.twinsoft.convertigo.engine.enums.MimeType;
import com.twinsoft.convertigo.engine.enums.RequestAttribute;
import com.twinsoft.convertigo.engine.enums.SessionAttribute;
import com.twinsoft.convertigo.engine.requesters.HttpSessionListener;
import com.twinsoft.convertigo.engine.requesters.Requester;
import com.twinsoft.convertigo.engine.requesters.UrlMapperRequester;
import com.twinsoft.convertigo.engine.sessions.SessionStoreUnavailableException;
import com.twinsoft.convertigo.engine.util.HttpServletRequestTwsWrapper;
import com.twinsoft.convertigo.engine.util.HttpUtils;
import com.twinsoft.convertigo.engine.util.JakartaServletFileUploadSupport;
import com.twinsoft.convertigo.engine.util.Log4jHelper;
import com.twinsoft.convertigo.engine.util.Log4jHelper.mdcKeys;
import com.twinsoft.convertigo.engine.util.OpenApiUtils;
import com.twinsoft.convertigo.engine.util.RequestScopedHttpServletRequest;
import com.twinsoft.convertigo.engine.util.ServletUtils;
import com.twinsoft.convertigo.engine.util.SwaggerUtils;
import com.twinsoft.convertigo.engine.util.XMLUtils;
import com.twinsoft.tas.KeyManager;
import com.twinsoft.tas.TASException;
import org.w3c.dom.Document;

public class RestApiServlet extends GenericServlet {

	private static final long serialVersionUID = 6926586430359873778L;

	public static String buildSwaggerDefinition(String projectName, boolean isYaml) throws EngineException, JsonProcessingException {
		String requestUrl = Engine.WEBAPP_PATH + "/" + SwaggerUtils.servletMappingPath; // Oas2
		return RestApiServlet.buildSwaggerDefinition(requestUrl, projectName, isYaml);
	}
	
	public static String buildOpenApiDefinition(String projectName, boolean isYaml) throws EngineException, JsonProcessingException {
		String requestUrl = Engine.WEBAPP_PATH + "/" + OpenApiUtils.servletMappingPath; // Oas3
		return RestApiServlet.buildOpenApiDefinition(requestUrl, projectName, isYaml);
	}
	
	private static String buildSwaggerDefinition(String requestUrl, String projectName, boolean isYaml) throws EngineException, JsonProcessingException {
		String definition = null;
		
		// Build a given project definition
		if (projectName != null) {
			UrlMapper urlMapper = RestApiManager.getInstance().getUrlMapper(projectName);
			if (urlMapper != null) {
				definition = isYaml ? SwaggerUtils.getYamlDefinition(requestUrl, urlMapper): SwaggerUtils.getJsonDefinition(requestUrl, urlMapper);
			}
			else {
				Engine.logEngine.warn("Project \""+projectName+"\" does not contain any UrlMapper.");
				definition = isYaml ? SwaggerUtils.getYamlDefinition(requestUrl, projectName): SwaggerUtils.getJsonDefinition(requestUrl, projectName);
			}
		}
		// Build all project definitions
		else {
			Collection<UrlMapper> collection = RestApiManager.getInstance().getUrlMappers();
			definition = isYaml ? SwaggerUtils.getYamlDefinition(requestUrl, collection): SwaggerUtils.getJsonDefinition(requestUrl, collection);
		}
		return definition;
	}

	private static String buildOpenApiDefinition(String requestUrl, String projectName, boolean isYaml) throws EngineException, JsonProcessingException {
		String definition = null;
		
		// Build a given project definition
		if (projectName != null) {
			UrlMapper urlMapper = RestApiManager.getInstance().getUrlMapper(projectName);
			if (urlMapper != null) {
				definition = isYaml ? OpenApiUtils.getYamlDefinition(requestUrl, urlMapper): OpenApiUtils.getJsonDefinition(requestUrl, urlMapper);
			}
			else {
				Engine.logEngine.warn("Project \""+projectName+"\" does not contain any UrlMapper.");
				definition = isYaml ? OpenApiUtils.getYamlDefinition(requestUrl, projectName): OpenApiUtils.getJsonDefinition(requestUrl, projectName);
			}
		}
		// Build all project definitions
		else {
			Collection<UrlMapper> collection = RestApiManager.getInstance().getUrlMappers();
			definition = isYaml ? OpenApiUtils.getYamlDefinition(requestUrl, collection): OpenApiUtils.getJsonDefinition(requestUrl, collection);
		}
		return definition;
	}
	
	@Override
	public void destroy() {
		super.destroy();
	}

	@Override
	public void init(ServletConfig config) throws ServletException {
		super.init(config);
	}

	@Override
	protected void service(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		try (var allocation = com.twinsoft.convertigo.engine.util.AllocationTrace.beginRequest();
				var trace = com.twinsoft.convertigo.engine.util.TimingTrace.open("servlet", "RestApiServlet");
				var logContext = Log4jHelper.mdcScope()) {
			serviceWithContext(request, response);
		}
	}

	private void serviceWithContext(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		if (request.getCharacterEncoding() == null) {
			try {
				request.setCharacterEncoding("UTF-8"); // Set encoding if needed
			} catch(Exception e) {
				throw new ServletException(e);
			}
		}
		
		if (Engine.isEngineMode() && KeyManager.getCV(Session.EmulIDURLMAPPER) < 1) {
			String msg;
			if (KeyManager.has(Session.EmulIDURLMAPPER) && KeyManager.hasExpired(Session.EmulIDURLMAPPER)) {
				Engine.logEngine.error(msg = "Key expired for the URL Mapper.");
				throw new ServletException(new KeyExpiredException(msg));
			}
			Engine.logEngine.error(msg = "No key for the URL Mapper.");
			throw new ServletException(new MaxCvsExceededException(msg));
		}
		
		HttpServletRequestTwsWrapper wrapped_request = new HttpServletRequestTwsWrapper(request);
		request = wrapped_request;
		if (refuseEncodedParameters(request, response)) {
			return;
		}
		
		String method = request.getMethod();
		String uri = request.getRequestURI();
		String query = request.getQueryString();
		Engine.logEngine.debug("(RestApiServlet) Requested URI: "+ method + " " + uri);
		
		boolean isYaml = request.getParameter("YAML") != null;
		boolean isJson = request.getParameter("JSON") != null;
		
		if ("GET".equalsIgnoreCase(method) && (query == null || query.isEmpty()) && 
			(uri.endsWith("/"+ SwaggerUtils.servletMappingPath) || uri.endsWith("/"+ OpenApiUtils.servletMappingPath))) {
			isJson = true;
		}
		
        // Generate YAML/JSON definition (swagger specific)
		if ("GET".equalsIgnoreCase(method) && (isYaml || isJson)) {
    		try {
				initializeRequestSession(request, response, wrapped_request);
    			String requestUrl = HttpUtils.originalRequestURL(request);
    			
    			// force endpoint in definition
    			try {
	    			String endPointUrl = EnginePropertiesManager.getProperty(PropertyName.APPLICATION_SERVER_CONVERTIGO_ENDPOINT);
	    			if (endPointUrl != null && !endPointUrl.isEmpty()) {
	    				requestUrl = endPointUrl + (uri.indexOf("/"+ SwaggerUtils.servletMappingPath) != -1 ?
										uri.substring(uri.indexOf("/"+ SwaggerUtils.servletMappingPath)) :
											uri.substring(uri.indexOf("/"+ OpenApiUtils.servletMappingPath)));
	    				Engine.logEngine.debug("(RestApiServlet) Force requestUrl: "+ requestUrl);
	    			} else {
	    				Engine.logEngine.debug("(RestApiServlet) Set requestUrl: "+ requestUrl);
	    			}
    			} catch (Throwable t) {
    				Engine.logEngine.error("(RestApiServlet) Unable to retrieve server endpoint url: ", t);
    			}
    			
    			Engine.logEngine.debug("(RestApiServlet) Projects path: "+ new File(Engine.PROJECTS_PATH).getAbsolutePath());
    			
    			String output = uri.indexOf("/"+ SwaggerUtils.servletMappingPath) != -1 ?
    								buildSwaggerDefinition(requestUrl, request.getParameter("__project"), isYaml):
    									buildOpenApiDefinition(requestUrl, request.getParameter("__project"), isYaml);
    			response.setCharacterEncoding("UTF-8");    			
    			response.setContentType((isYaml ? MimeType.Yaml : MimeType.Json).value());
                Writer writer = response.getWriter();
                writer.write(output);

                Engine.logEngine.debug("(RestApiServlet) Definition sent :\n"+ output);
    		}
    		catch(Exception e) {
    			throw new ServletException(e);
    		}
		}
		// Handle REST request
		else {
			long t0 = System.currentTimeMillis();
			HttpSession httpSession = null;
			RequestScopedHttpServletRequest scopedRequest = null;
			try {
				Collection<UrlMapper> collection = RestApiManager.getInstance().getUrlMappers();
				
				if (collection.size() > 0) {
					if (method.equalsIgnoreCase("OPTIONS")) {
						String origin = HeaderName.Origin.getHeader(request);
						if (origin != null) {
							Set<String> methods = new HashSet<String>();
							String corsOrigin = null;
							
							for (UrlMapper urlMapper : collection) {
								String co = HttpUtils.filterCorsOrigin(urlMapper.getProject().getCorsOrigin(), origin);
								if (co != null) {
									if (corsOrigin == null || co.length() > corsOrigin.length()) {
										corsOrigin = co;
									}
									urlMapper.addMatchingMethods(wrapped_request, methods);
								}
							}
							
							HttpUtils.applyCorsHeaders(request, response, corsOrigin, String.join(", ", methods));
						}
						response.setStatus(HttpServletResponse.SC_NO_CONTENT);
						return;
					}
					
					// Found a matching operation
					UrlMappingOperation urlMappingOperation = null;
					List<UrlAuthentication> urlAuthentications = null;
					for (UrlMapper urlMapper : collection) {
						urlMappingOperation = urlMapper.getMatchingOperation(request);
						if (urlMappingOperation != null) {
							urlAuthentications = urlMapper.getAuthenticationList();
							break;
						}
					}
					
					// Handle request
					if (urlMappingOperation != null) {
						if (usesRequestScopedSession(urlMappingOperation)) {
							scopedRequest = new RequestScopedHttpServletRequest(request);
							request = scopedRequest;
						}
						httpSession = initializeRequestSession(request, response, wrapped_request);
						StringBuffer buf;
						
						// Request headers
						if (Engine.logEngine.isDebugEnabled()) {
							buf = new StringBuffer();
							buf.append("(RestApiServlet) Request headers:\n");
							Enumeration<String> headerNames = request.getHeaderNames();
							while (headerNames.hasMoreElements()) {
								String headerName = headerNames.nextElement();
								String headerValue = request.getHeader(headerName);
								buf.append(" " + headerName + "=" + com.twinsoft.convertigo.engine.util.HttpHeaderSanitizer.value(headerName, headerValue) + "\n");
							}
							Engine.logEngine.debug(buf.toString());

							Engine.logEngine.debug("(RestApiServlet) Request parameters: "+ 
													Collections.list(request.getParameterNames()));
						}
						
						Object content = null; // The response content
						
						// Check for authentication
						if (urlMappingOperation.isTargetAuthenticationContextRequired()) {
							// Case Authentications are defined for mapper
							if (urlAuthentications != null) {
								boolean authenticated = false;
								
								int len = urlAuthentications.size();
								if (len > 0) {
									for (UrlAuthentication urlAuthentication: urlAuthentications) {
										// Handle Auth request
										response.reset();
										RequestAttribute.responseHeader.set(request, new HashMap<String, String>());
										RequestAttribute.responseStatus.set(request, new HashMap<Integer, String>());
										urlAuthentication.handleAuthRequest(request, response);
										
										// Check user has been authenticated
							    		authenticated = SessionAttribute.authenticatedUser.string(request.getSession()) != null;
							    		if (authenticated) {
							    			break;
							    		}
									}
									
									// Handle User request
									if (authenticated) {
										response.reset();
										RequestAttribute.responseHeader.set(request, new HashMap<String, String>());
										RequestAttribute.responseStatus.set(request, new HashMap<Integer, String>());
						                content = urlMappingOperation.handleRequest(request, response);
									}
								}
								// HTTP authentication required
								else {
									response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
								}
							}
							// HTTP authentication required
							else {
								response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
							}
						}
						// Handle User request
						else {
			                content = urlMappingOperation.handleRequest(request, response);
						}
		                
		                // Set response status
		                ServletUtils.applyCustomStatus(request, response);
		                Engine.logEngine.debug("(RestApiServlet) Response status code: "+ response.getStatus());
						
						// terminate session to avoid max session exceeded (case new session initiated for authentication)
						if (response.getStatus() == HttpServletResponse.SC_UNAUTHORIZED) {
							if (urlMappingOperation instanceof com.twinsoft.convertigo.beans.rest.AbstractRestOperation) {
								com.twinsoft.convertigo.beans.rest.AbstractRestOperation aro = 
										(com.twinsoft.convertigo.beans.rest.AbstractRestOperation)urlMappingOperation;
								if (aro.isTerminateSession()) {
									Engine.logEngine.debug("(RestApiServlet) requireEndOfContext because of required authentication");
									request.setAttribute("convertigo.requireEndOfContext", true);
								}
							}
						}
						
						writeResponseContent(request, response, content);
						if (Engine.logEngine.isDebugEnabled()) {
			    			buf = new StringBuffer();
			    			buf.append("(RestApiServlet) Response headers:\n");
			    			Collection<String> headerNames = response.getHeaderNames();
			    			for (String headerName: headerNames) {
			    				String headerValue = response.getHeader(headerName);
								buf.append(" " + headerName + "=" + com.twinsoft.convertigo.engine.util.HttpHeaderSanitizer.value(headerName, headerValue) + "\n");
			    			}
			    			Engine.logEngine.debug(buf.toString());
						}
						
						Engine.logEngine.debug("(RestApiServlet) Request successfully handled");
					} else {
						Engine.logEngine.debug("(RestApiServlet) No matching operation for request");
						super.service(request, response);
					}
				} else {
					Engine.logEngine.debug("(RestApiServlet) No mapping defined");
					super.service(request, response);
				}
			} catch (Exception e) {
				if (!SessionStoreUnavailableException.respond(response, e)) {
					throw new ServletException(e);
				}
				// the session goes on: the end of this request does not end it
				request.removeAttribute("convertigo.requester");
				httpSession = null;
    		} finally {
				// the response is written: the files uploaded by a multipart request are no longer used
				JakartaServletFileUploadSupport.removeUploadFolder(request);
				if (scopedRequest != null) {
					request.setAttribute("convertigo.requireEndOfContext", Boolean.TRUE);
				}
    			Requester requester = (Requester) request.getAttribute("convertigo.requester");
    			if (requester != null) {
    				Engine.logEngine.debug("(RestApiServlet) processRequestEnd, onFinally");
	                processRequestEnd(request, requester);
	    			onFinally(request);
				} else if (httpSession != null) {
					Engine.logEngine.debug("(RestApiServlet) terminate session");
    				try {
    					HttpUtils.terminateSession(httpSession);
    				} catch (Exception e) {
    					Engine.logEngine.warn("(RestApiServlet) unabled to terminate session", e);
    				}
    			}
				if (scopedRequest != null) {
					try {
						scopedRequest.close();
					} catch (Exception e) {
						Engine.logEngine.warn("(RestApiServlet) unable to close request-scoped session", e);
					}
				}
    			
    			long t1 = System.currentTimeMillis();
    			Engine.theApp.pluginsManager.fireHttpServletRequestEnd(request, t0, t1);
    		}
		}
	}

	static boolean usesRequestScopedSession(UrlMappingOperation operation) {
		return operation instanceof AbstractRestOperation restOperation && restOperation.isTerminateSession();
	}

	private HttpSession initializeRequestSession(HttpServletRequest request, HttpServletResponse response,
			HttpServletRequestTwsWrapper parameterRequest) throws Exception {
		if (EnginePropertiesManager.getPropertyAsBoolean(PropertyName.XSRF_API)) {
			HttpUtils.checkXSRF(request, response);
		}
		try {
			HttpSessionListener.checkSession(request);
		} catch (TASException e) {
			HttpUtils.terminateSession(request.getSession(false));
			throw e;
		}

		var httpSession = request.getSession();
		LogParameters logParameters = new LogParameters();
		logParameters.put(mdcKeys.ContextID.toString().toLowerCase(), httpSession.getId());
		Log4jHelper.mdcSet(logParameters);
		Log4jHelper.mdcPut(mdcKeys.ClientIP, request.getRemoteAddr());

		return httpSession;
	}

	@Override
	public Requester getRequester() {
		// TODO Auto-generated method stub
		return null;
	}

	@Override
	public String getDocumentExtension() {
		// TODO Auto-generated method stub
		return null;
	}

	private boolean isCxmlResponse(HttpServletRequest request) {
		var requester = request.getAttribute("convertigo.requester");
		return requester instanceof UrlMapperRequester urlMapperRequester && urlMapperRequester.isCxmlResponse();
	}

	private void writeResponseContent(HttpServletRequest request, HttpServletResponse response, Object content) throws IOException {
		if (content == null) {
			ServletUtils.applyCustomHeaders(request, response);
			return;
		}

		var requestedContentType = getRequestedContentType(request);
		if (content instanceof AttachmentDetails attachment) {
			try (var input = attachment.getInputStream()) {
				var contentType = requestedContentType != null ? requestedContentType : attachment.getContentType();
				if (contentType != null && !contentType.isBlank()) {
					HeaderName.ContentType.setHeader(response, contentType);
				}
				HeaderName.ContentLength.setHeader(response, Long.toString(attachment.getLength()));
				HeaderName.ContentDisposition.setHeader(response, "attachment; filename=\"" + attachment.getName() + "\"");
				ServletUtils.applyCustomHeaders(request, response);
				try (OutputStream out = response.getOutputStream()) {
					input.transferTo(out);
					out.flush();
				}
			}
			return;
		}

		if (content instanceof byte[] data) {
			if (isCxmlResponse(request)) {
				prepareTextRequesterResponse(request, response);
			} else if (requestedContentType != null) {
				response.setContentType(requestedContentType);
			} else if (response.getContentType() == null) {
				response.setContentType(MimeType.OctetStream.value());
			}
			HeaderName.ContentLength.setHeader(response, "" + data.length);
			ServletUtils.applyCustomHeaders(request, response);
			try (OutputStream out = response.getOutputStream()) {
				out.write(data);
				out.flush();
			}
			return;
		}

		if (isCxmlResponse(request)) {
			prepareTextRequesterResponse(request, response);
		} else if (requestedContentType != null) {
			response.setContentType(requestedContentType);
		}

		if (content instanceof com.twinsoft.convertigo.engine.requesters.JsonResponse json) {
			ServletUtils.applyCustomHeaders(request, response);
			json.writeToResponse(response.getWriter());
			return;
		}

		var text = content instanceof Document ? XMLUtils.prettyPrintDOM((Document) content) : String.valueOf(content);
		ServletUtils.applyCustomHeaders(request, response);
		try (Writer writer = response.getWriter()) {
			writer.write(text);
			writer.flush();
		}
	}
}
