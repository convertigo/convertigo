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

package com.twinsoft.convertigo.engine.requesters;

import java.util.Enumeration;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import org.apache.commons.lang3.StringUtils;

import com.twinsoft.convertigo.beans.common.XMLVector;
import com.twinsoft.convertigo.beans.core.RequestableObject;
import com.twinsoft.convertigo.beans.core.TestCase;
import com.twinsoft.convertigo.beans.variables.TestCaseVariable;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.RequestableUnavailableException;
import com.twinsoft.convertigo.engine.enums.HeaderName;
import com.twinsoft.convertigo.engine.enums.Parameter;
import com.twinsoft.convertigo.engine.enums.RequestAttribute;
import com.twinsoft.convertigo.engine.enums.Visibility;
import com.twinsoft.convertigo.engine.translators.DefaultServletTranslator;
import com.twinsoft.convertigo.engine.translators.Translator;
import com.twinsoft.convertigo.engine.util.HttpUtils;
import com.twinsoft.convertigo.engine.util.Log4jHelper;
import com.twinsoft.convertigo.engine.util.Log4jHelper.mdcKeys;

public abstract class ServletRequester extends GenericRequester {
	
//	public static final String REPARSED_PARAMETERS_ATTRIBUTE = "com.twinsoft.convertigo.engine.requesters.ServletRequester.reparsedParameters";
	
    public ServletRequester() {
    }
    
    public String getName() {
        return "ServletRequester";
    }
    
    @Override
	public void checkSecuredConnection() throws EngineException {
		checkSecuredConnection(context);
	}

	public static void checkSecuredConnection(Context context) throws EngineException {
		if (context.requestedObject.isSecureConnectionRequired()) {
			if (!context.httpServletRequest.isSecure()) {
				// the caller does not learn the name of the requestable, which it may not have named
				Engine.logContext.info("Unable to execute the requestable '" + context.requestedObject.getName()
						+ "' because a secured connection is needed");
				throw new EngineException(SECURED_CONNECTION_NEEDED);
			}
		}
	}

    @Override
	public void checkAccessibility() throws EngineException {
		checkAccessibility(context.requestedObject, context.httpServletRequest);
	}

	/** the projects of the agent stack of the Assistant, which run the agents of the user of a desktop Studio */
	private static final java.util.Set<String> AGENT_STACK_PROJECTS = java.util.Set.of("lib_ConvertigoAssistant",
			"lib_ConvertigoAgentBridge", "lib_ConvertigoMCP");

	/**
	 * The Electron Studio listens on the network, as the Eclipse Studio, for the devices that test its applications;
	 * its agent stack, which runs the agents of its user on this computer with their accounts, answers to this
	 * computer only.
	 */
	public static void checkDesktopAgentCaller(RequestableObject target, HttpServletRequest request) throws EngineException {
		if (target == null || request == null || Engine.isStudioMode() || !Engine.isDesktopStudio()) {
			return;
		}
		var project = target.getProject();
		if (project == null || !AGENT_STACK_PROJECTS.contains(project.getName())) {
			return;
		}
		var address = request.getRemoteAddr();
		boolean local = false;
		try {
			local = address != null && java.net.InetAddress.getByName(address).isLoopbackAddress();
		} catch (Exception e) {
			// not an address: not this computer
		}
		if (!local) {
			// the caller gets the answer of an unknown requestable, see getCallerError
			throw new RequestableUnavailableException("Unable to execute the requestable '" + target.getName()
					+ "' of " + project.getName() + " from " + address + ": the agent stack of the Studio answers to its computer only");
		}
	}

	private void checkAccessibility(RequestableObject target, HttpServletRequest request) throws EngineException {
		checkDesktopAgentCaller(target, request);
		// By default, requesters disallow private requestables from being executed
		if (target.isPrivateAccessibility()) {
			// Only admin users can execute private requestables over HTTP, in studio mode too: the studio runs its
			// requestables through internal requesters, and its web tools (test platform, admin views) carry an
			// admin session
			if (mayExecutePrivate(request)) {
				return;
			}
			
			// the caller gets the answer of an unknown requestable, see getCallerError
			throw new RequestableUnavailableException("Unable to execute the requestable '" + target.getName()
					+ "' because it is private (check its accessibility property)");
		}
	}

	/**
	 * @return whether the caller may execute the private requestables: an administrator
	 */
	private boolean mayExecutePrivate(HttpServletRequest request) {
		HttpSession session = request == null ? null : request.getSession(false);
		return session != null && Engine.authenticatedSessionManager.hasRole(session, Role.TEST_PLATFORM_PRIVATE);
	}

	/**
	 * Gives the same plain answer to a request whose project, sequence, connector or transaction does not
	 * exist, cannot be chosen or may not be executed, when the caller may not execute private requestables:
	 * the answer does not tell which requestables exist. The server log keeps the reason, and the administrators
	 * get it.
	 */
	@Override
	public Throwable getCallerError(Throwable e) {
		RequestableUnavailableException unavailable = null;
		for (Throwable cause = e; cause != null && unavailable == null; cause = cause.getCause()) {
			if (cause instanceof RequestableUnavailableException) {
				unavailable = (RequestableUnavailableException) cause;
			}
		}
		HttpServletRequest request = inputData instanceof HttpServletRequest httpRequest
				? httpRequest : context == null ? null : context.httpServletRequest;
		if (unavailable == null || mayExecutePrivate(request)) {
			return e;
		}
		Engine.logContext.info(unavailable.getMessage());

		// the error document only tells the names the caller gave, as it gave them
		context.projectName = projectName;
		context.sequenceName = StringUtils.defaultIfEmpty(request.getParameter(Parameter.Sequence.getName()), null);
		context.connectorName = StringUtils.defaultIfEmpty(request.getParameter(Parameter.Connector.getName()), null);
		context.transactionName = StringUtils.defaultIfEmpty(request.getParameter(Parameter.Transaction.getName()), null);
		context.isImplicitConnector = false;
		context.isImplicitTransaction = false;
		context.isDefaultProjectAnswer = true;
		var error = new EngineException(NOT_EXECUTABLE);
		// The stack must not identify whether validation or execution rejected the target.
		error.setStackTrace(new StackTraceElement[0]);
		return error;
	}

	/**
	 * The error of a request whose requestable does not exist or the caller may not execute.
	 */
	static final String NOT_EXECUTABLE = "Unable to execute the requested requestable.";

	/**
	 * The error of a request whose requestable needs a secured connection the caller does not use.
	 */
	static final String SECURED_CONNECTION_NEEDED = "Unable to execute the requested requestable: a secured connection is needed.";

	private String subPath = null;

	protected void initInternalVariables() throws EngineException {
		HttpServletRequest request = (HttpServletRequest) inputData;
		String requestURI = request.getRequestURI(); 
		Engine.logContext.debug("(ServletRequester) requested URI: " + requestURI);
		
		int projectNameStartIndex = requestURI.indexOf("/system/projects/");
		if (projectNameStartIndex == -1) {
			projectNameStartIndex = requestURI.indexOf("/projects/");
			if (projectNameStartIndex == -1) {
				throw new EngineException("not a projects nor a system url");
			}
			projectNameStartIndex += 10;
		} else {
			RequestAttribute.system.set(request, true);
			projectNameStartIndex += 17;
		}
		
		int slashIndex = requestURI.indexOf("/", projectNameStartIndex);
		// Find the project name
		projectName = request.getParameter(Parameter.Project.getName());
		try {
			if (projectName == null) {
				projectName = requestURI.substring(projectNameStartIndex, slashIndex);
			}
			Engine.logContext.debug("(ServletRequester) project name: " + projectName);
		}
		catch(StringIndexOutOfBoundsException e) {
			throw new EngineException("Unable to find the project name into the provided URL (\"" + requestURI + "\").");
		}

		// Find the pool name
		int slashIndex2 = requestURI.lastIndexOf("/");
		subPath = requestURI.substring(slashIndex, slashIndex2);
		Engine.logContext.debug("(ServletRequester) sub path: " + subPath);
		try {
			poolName = requestURI.substring(slashIndex2 + 1, requestURI.lastIndexOf("."));
			Engine.logContext.debug("(ServletRequester) pool name: " + poolName);
		}
		catch(StringIndexOutOfBoundsException e) {
			// Silently ignore
		}

		// Find the sequence name
		sequenceName = request.getParameter(Parameter.Sequence.getName());
		Engine.logContext.debug("(ServletRequester) sequence name: " + sequenceName);
		
		// Find the connector name
		connectorName = request.getParameter(Parameter.Connector.getName());
		Engine.logContext.debug("(ServletRequester) connector name: " + connectorName);
	}

	public Context getContext() throws Exception {
		HttpServletRequest request = (HttpServletRequest) inputData;
		
		initInternalVariables();
		HttpSession existingSession = request.getSession(false);
		String contextName = getContextName();
		newHttpSession = existingSession == null || Boolean.FALSE.equals(request.getAttribute("convertigo.session.initiallyPresent"));
		try {
			var target = validateRequestTarget(request, this::getTargetParameter, contextName,
					existingSession == null ? null : existingSession.getId());
			if (target != null) {
				checkAccessibility(target, request);
			}
		} catch (EngineException e) {
			if (newHttpSession && existingSession != null) {
				request.setAttribute("convertigo.failedNewSession", Boolean.TRUE);
				request.setAttribute("convertigo.requireEndOfContext", Boolean.TRUE);
			}
			throw e;
		}
		
		if ("true".equals(RequestAttribute.system.string(request))) {
			return new Context("system");
		}
		
		Engine.logContext.debug("(ServletRequester) requested execution context: " + contextName);
		
		HttpSession httpSession = request.getSession();
		String sessionID = httpSession.getId();
		Engine.logContext.debug("(ServletRequester) requested execution sessionID: " + sessionID);
		
		context = Engine.theApp.contextManager.get(this, contextName, sessionID, poolName, projectName, connectorName, sequenceName);

		return context;
	}

	protected String getTargetParameter(String name) {
		return ((HttpServletRequest) inputData).getParameter(name);
	}

	public String getContextName() throws Exception {
		HttpServletRequest request = (HttpServletRequest) inputData;

		if (Engine.logContext.isTraceEnabled()) {
			Engine.logContext.trace("(Servlet requester.getContextName) Query string: " + Visibility.maskQueryValues(request.getQueryString()));
		}
		
		// Find the context name
		String contextName;
		contextName = request.getParameter(Parameter.Context.getName());
		
		if ((contextName == null) || (contextName.length() == 0)) 
			contextName = "default";
		
		else if (contextName.equals("*"))
			contextName = "default*";

		Engine.logContext.trace("(Servlet requester.getContextName) Context name: " + contextName);
		return contextName;
	}

	@Override
	public void initContext(Context context) throws Exception {
		HttpServletRequest request = (HttpServletRequest) inputData;
		context.setRequest(request);
		
		super.initContext(context);

		context.subPath = subPath;

		boolean bConnectorGivenByUser = false;
		
		if (Engine.logContext.isDebugEnabled()) {
			Engine.logContext.debug("(Servlet requester.initContext) Query string: " + Visibility.maskQueryValues(request.getQueryString()));
		}
		
		// We transform the HTTP post data into XML data.
		Enumeration<?> parameterNames = request.getParameterNames();
		
		String parameterName, parameterValue;
		String[] parameterValues = null;
		
		while (parameterNames.hasMoreElements()) {
			parameterName = (String) parameterNames.nextElement();
			
			parameterValues = request.getParameterValues(parameterName);
			
			parameterValue = parameterValues[0];
			
			handleParameter(context, parameterName, parameterValue);
			
			if (parameterName.equals(Parameter.Connector.getName())) {
				bConnectorGivenByUser = true;
			}
		}
		
		TestCase tc = TestCase.getTestCase(request, context.projectName);
		if (tc != null) {
			for (TestCaseVariable var: tc.getVariables()) {
				parameterName = var.getName();
				
				if (request.getParameter(parameterName) == null) {
					Object value = var.getValueOrNull();
					if (value == null || (var.isMultiValued() && ((XMLVector<?>) value).isEmpty())) {
						continue;
					}
					parameterValue = (String) (var.isMultiValued() ? ((XMLVector<?>) value).get(0) : value);
					
					handleParameter(context, parameterName, parameterValue);
					
					if (parameterName.equals(Parameter.Connector.getName())) {
						bConnectorGivenByUser = true;
					}
				}
			}
		}
		
		if (!bConnectorGivenByUser) {
			nameImplicitConnector(context);
		}

		Engine.logContext.debug("Context initialized!");
	}

	public Translator getTranslator() {
		return new DefaultServletTranslator();
	}

	public void preGetDocument() throws EngineException {
		HttpServletRequest request = (HttpServletRequest) inputData;
		
		HttpUtils.checkCV(request);

		String remoteAddr = request.getRemoteAddr();
		Engine.logContext.info("Remote-Addr: \"" + remoteAddr + "\"");
		context.remoteAddr = remoteAddr;
		Log4jHelper.mdcPut(mdcKeys.ClientIP, remoteAddr);

		String remoteHost = "-";
		context.remoteHost = remoteHost;
		if (EnginePropertiesManager.getProperty(PropertyName.NET_REVERSE_DNS).equalsIgnoreCase("true")) {
			remoteHost = request.getRemoteHost();
			if (remoteHost != null) {
				context.remoteHost = remoteHost;
				Log4jHelper.mdcPut(mdcKeys.ClientHostName, context.remoteHost);
				Engine.logContext.info("Remote-Host: \"" + remoteHost + "\"");
			}
		}
		
		String contextID = context.contextID;
		Engine.logContext.debug("Context ID: " + contextID);

		String requestURI = request.getRequestURI();
		Engine.logContext.debug("Request URI: " + requestURI);

		String servletPath = request.getServletPath();
		Engine.logContext.debug("Servlet path: " + servletPath);
		context.servletPath = servletPath;

		String queryString = request.getQueryString();
		if (Engine.logContext.isInfoEnabled()) {
			Engine.logContext.info("Query string: " + Visibility.maskQueryValues(queryString));
		}

		String userAgent = request.getHeader(HeaderName.UserAgent.value());
		Engine.logContext.info("User-Agent: \"" + userAgent + "\"");
		context.userAgent = userAgent;

		try {
			HttpSessionListener.checkSession(request);
		} catch (Throwable e) {
			throw new EngineException(e.getMessage(), e);
		}
	}
}
