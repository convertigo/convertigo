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

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UnsupportedEncodingException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Locale;
import java.util.function.Function;

import jakarta.servlet.http.HttpServletRequest;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.apache.regexp.RE;
import org.apache.regexp.REUtil;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.w3c.dom.ProcessingInstruction;
import org.xml.sax.InputSource;

import com.twinsoft.convertigo.beans.common.XMLVector;
import com.twinsoft.convertigo.beans.connectors.SqlConnector;
import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.ISheetContainer;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.RequestableObject;
import com.twinsoft.convertigo.beans.core.Sequence;
import com.twinsoft.convertigo.beans.core.Sheet;
import com.twinsoft.convertigo.beans.core.Transaction;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.ContextManager;
import com.twinsoft.convertigo.engine.ConvertigoError;
import com.twinsoft.convertigo.engine.CustomController;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EngineStatistics;
import com.twinsoft.convertigo.engine.JobManager;
import com.twinsoft.convertigo.engine.MigrationManager;
import com.twinsoft.convertigo.engine.RequestableEngineEvent;
import com.twinsoft.convertigo.engine.enums.HeaderName;
import com.twinsoft.convertigo.engine.enums.MimeType;
import com.twinsoft.convertigo.engine.enums.Parameter;
import com.twinsoft.convertigo.engine.enums.RequestAttribute;
import com.twinsoft.convertigo.engine.enums.SessionAttribute;
import com.twinsoft.convertigo.engine.sessions.ConvertigoHttpSessionManager;
import com.twinsoft.convertigo.engine.sessions.SessionStoreUnavailableException;
import com.twinsoft.convertigo.engine.util.GenericUtils;
import com.twinsoft.convertigo.engine.util.Log4jHelper;
import com.twinsoft.convertigo.engine.util.Log4jHelper.mdcKeys;
import com.twinsoft.convertigo.engine.util.XMLUtils;
import com.twinsoft.convertigo.engine.util.XSLTUtils;

public abstract class GenericRequester extends Requester {
	// Requests being processed by the requesters of a thread: 1 for the request of a client, more while it runs other
	// requests in the same thread (a sequence calling another one)
	private static final ThreadLocal<int[]> processingDepth = ThreadLocal.withInitial(() -> new int[1]);

	protected boolean newHttpSession;

	public boolean isNewHttpSession() {
		return newHttpSession;
	}

	protected RequestableObject validateRequestTarget(HttpServletRequest request, Function<String, String> parameters,
			String contextName, String sessionId) throws EngineException {
		// A status/abort request must still work if its running project's definition changes.
		String contextId = contextName.startsWith(ContextManager.STUDIO_CONTEXT_PREFIX)
				? contextName : sessionId == null ? null : sessionId + "_" + contextName;
		if (!contextName.endsWith("*") && contextId != null && JobManager.jobExists(contextId)) {
			return null;
		}
		boolean system = "true".equals(RequestAttribute.system.string(request));
		DatabaseObjectsManager manager = system ? Engine.theApp.getSystemDatabaseObjectsManager()
				: Engine.theApp.databaseObjectsManager;
		if (!system) {
			MigrationManager.waitProjectForRequest(projectName);
		}
		Project project = !system && Engine.isStudioMode() && Engine.objectsProvider != null
				? Engine.objectsProvider.getProject(projectName) : manager.getOriginalProjectByName(projectName);
		if (Engine.isStudioMode() && !system && !contextName.startsWith(ContextManager.STUDIO_CONTEXT_PREFIX)
				&& !contextName.endsWith("*") && project != null) {
			String type = sequenceName != null && !sequenceName.isEmpty()
					? ContextManager.CONTEXT_TYPE_SEQUENCE : ContextManager.CONTEXT_TYPE_TRANSACTION;
			String name = sequenceName != null && !sequenceName.isEmpty() ? sequenceName : connectorName;
			if (name == null || name.isEmpty()) {
				var connector = project.getImplicitConnector();
				name = connector == null ? "" : connector.getName();
			}
			if (JobManager.jobExists(Engine.theApp.contextManager.computeStudioContextName(type, projectName, name))) {
				return null;
			}
		}
		return RequestableTarget.validate(project, projectName, parameters);
	}
	
    public GenericRequester() {
    }

    @Override
	public void checkSecuredConnection() throws EngineException {
		// Default implementation: nothing to check
	}
	
	@Override
	public void checkAccessibility() throws EngineException {
		// Default implementation: nothing to check
	}
	
	@Override
	public void checkAuthenticatedContext() throws EngineException {
		boolean trustedStub = context.isStubRequested && (Engine.isStudioMode()
				|| (context.httpSession != null && Engine.authenticatedSessionManager.hasRole(context.httpSession,
						com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role.TEST_PLATFORM_PRIVATE)));
		
		if (context.httpSession != null) {
			Object controller = context.httpSession.getAttribute("customController");
			if (controller != null && controller instanceof CustomController) {
				if (!trustedStub) {
					((CustomController)controller).checkAuthenticatedContext(context);
				}
			}
		}
		
		if (context.getAuthenticatedUser() != null) {
			Engine.logContext.debug("The context is authenticated via the HTTP session");
		} else if (context.requestedObject.getAuthenticatedContextRequired()) {
			Engine.logContext.debug("Authenticated context required");
			RequestableInvocation.authentication(context.requestedObject, context.httpSession, trustedStub);
		} 
	}

	private String findBrowserFromUserAgent(Project project, String userAgent) {
        XMLVector<XMLVector<String>> browserDefinitions = project.getBrowserDefinitions();
        if (browserDefinitions != null) {
            int len = browserDefinitions.size();
            String keyword, browser;
            RE regexp;
            for (int i = 0 ; i < len ; i++) {
                browser = browserDefinitions.get(i).get(0);
                keyword = browserDefinitions.get(i).get(1);
                try {
                    regexp = REUtil.createRE(keyword);
                    if (regexp.match(userAgent)) {
                        return browser;
                    }
                }
                catch(Exception e) {
                    Engine.logContext.error("Unable to parse keyword regular expression for browser \"" + browser + "\"", e);
                }
            }
        }
        
        return Sheet.BROWSER_ALL;
    }
    
    @Override
    public synchronized org.w3c.dom.Document createDOM(String encodingCharSet) throws EngineException {
    	boolean bLog = !(context.requestedObject instanceof Sequence);

    	if (bLog) Engine.logContext.trace("[" + getName() + "] creating DOM");
    	Document document = XMLUtils.getDefaultDocumentBuilder().newDocument();

    	if (bLog) Engine.logContext.trace("XML class: " + document.getClass().getName());

    	ProcessingInstruction pi = document.createProcessingInstruction("xml", "version=\"1.0\" encoding=\"" + encodingCharSet + "\"");
    	document.appendChild(pi);

    	return document;
    }

    public org.w3c.dom.Document createDomWithNoXMLDeclaration(String encodingCharSet) throws EngineException, ParserConfigurationException {
        Document document = XMLUtils.getDefaultDocumentBuilder().newDocument();
        return document;
    }
    
    @Override
    public synchronized Document parseDOM(String xml) throws EngineException {
        Engine.logContext.debug("GenericRequester: parsing DOM");

        try {
            Document document = XMLUtils.getDefaultDocumentBuilder().parse(new InputSource(new StringReader(xml)));
            return document;
        }
        catch(Exception e) {
        	if (context.isCacheEnabled) context.isCacheEnabled = false;
        	throw new EngineException("Unable to parse the XML document:\n" + xml, e);
        }
    }
    
	public abstract void preGetDocument() throws Exception;

	/** Called again after project/requestable resolution; unsupported options retain the XML boundary. */
	public boolean acceptNativeJson() { return false; }

	public Object postGetNativeJson() throws Exception {
		throw new EngineException("This requester requires an XML result");
	}

	public boolean isInternal() {
		return false;
	}
	
	public Object postGetDocument(Document document) throws Exception {
		Engine.logContext.debug("postGetDocument()");

		if (!isInternal()) {
			ConvertigoError.cleanDocument(context.getXpathApi(), document);
		}
		
		if (!EnginePropertiesManager.getPropertyAsBoolean(EnginePropertiesManager.PropertyName.HIDING_ERROR_INFORMATION)) {
			var copyright = "\nGenerated by Convertigo Enterprise Mobility Server\n";
			copyright += "Requester: " + getName() + "\n";

			var comment = document.createComment(copyright);
			document.appendChild(comment);
		}
		
		NodeList attachs = document.getDocumentElement().getElementsByTagName("attachment");
		if ((attachs != null) && (attachs.getLength()>0)) {
			return document;
		}
		
		if (context.isXsltRequest) {
			if (context.absoluteSheetUrl == null) {
	            String browser = findBrowserFromUserAgent(context.project, context.userAgent);
	            Engine.logContext.debug("Browser for stylesheet: \"" + browser + "\"");
	
	            findStyleSheet(browser);
			}
            setStyleSheet(document);

			Object result = performXSLT(document);
        	return result;
		}
		else {
			return document;
		}
    }

	@Override
	public final Object processRequest(Object inputData) throws Exception {
		try (var logContext = Log4jHelper.mdcScope()) {
			return processRequestWithContext(inputData);
		}
	}

	/** Must run inside an MDC scope that also covers requester-specific cleanup. */
	protected final Object processRequestWithContext(Object inputData) throws Exception {
		try (var timing = com.twinsoft.convertigo.engine.util.TimingTrace.open("request", getName())) {
			return processMeasuredRequest(inputData);
		}
	}

	private Object processMeasuredRequest(Object inputData) throws Exception {
		// A rejected invocation must not leave a previously used requester's context attached.
		context = null;
		// Keep request-wide flags, but do not attribute setup to the calling project.
		Log4jHelper.mdcSet(null);
		if (Engine.theApp == null) throw new EngineException("Unable to process the request: the Convertigo engine is not started!");

		Object result = null;
		boolean needRetry;
		boolean addStatistics = false;
		var depth = processingDepth.get();
		boolean outermost = ++depth[0] == 1;

		try {
			do {
				needRetry = false;
				this.inputData = inputData;
				context = getContext();

				Engine.logContext.debug("[" + getName() + "] Locking the working semaphore...");

				try (var lock = Engine.theApp.contextManager.lockContext(context)) {
					if (Engine.theApp.contextManager.isDetached(context) && !(inputData instanceof Context)) {
						// removed by the request that this one waited for: runs in a new one
						needRetry = true;
						continue;
					}
					boolean isContainerContext = ContextManager.isContainerContextName(context.name)
							|| ContextManager.isLocalOnlyContextId(context.contextID);
					HttpServletRequest cacheRequest = context.httpServletRequest;
					if (cacheRequest == null && this instanceof InternalRequester internalRequester) {
						cacheRequest = internalRequester.getHttpServletRequest();
					}
					if (ConvertigoHttpSessionManager.isRedisMode() && !(inputData instanceof Context) && !isContainerContext) {
						// while this request waited, another one may have read the same context again: only the copy that the
						// manager holds is used, it has the SQL connection of the context
						var held = Engine.theApp.contextManager.get(context.contextID);
						if (held != null) {
							context = held;
						}
					}
					boolean requestCacheActive = ContextManager.isRequestContextCacheActive(cacheRequest);
					boolean cachedAlready = false;
					if (ConvertigoHttpSessionManager.isRedisMode() && requestCacheActive && !isContainerContext) {
						cachedAlready = ContextManager.registerRequestContext(cacheRequest, context);
					}
					if (ConvertigoHttpSessionManager.isRedisMode() && !(inputData instanceof Context) && !isContainerContext) {
						if (!requestCacheActive || !cachedAlready) {
							Engine.theApp.contextManager.refreshContextFromStoreIfNeeded(context);
						}
					}

					// #4910 : case of queued sequences, renew the context
					if (context.removalRequired()) {
						context.requireRemoval(false);
						Engine.theApp.contextManager.remove(context);
					}
					if (context.isDestroying) {
						ContextManager.unregisterRequestContext(cacheRequest, context);
						needRetry = true;
						continue;
					}

					context.waitingRequests++;
					Engine.logContext.debug("[" + getName() + "] Working semaphore locked (" + context.waitingRequests
							+ " requests(s) pending) [" + context.hashCode() + "]");

					boolean connectionOpened = false;
					boolean shouldEvictFromCache = false;
					boolean shouldSaveBeforeUnlock = false;
					boolean removedAtEnd = false;
					HttpServletRequest sessionRequest = null;
					try {
						if (ConvertigoHttpSessionManager.isRedisMode()) {
							// a sequence may have a connection here, between two of its steps
							connectionOpened = context.getOpenedConnectors().stream()
									.anyMatch(c -> c instanceof SqlConnector sqlConnector && sqlConnector.connection != null
											&& !sqlConnector.transactionOpen);
						}
						// Update log4j context infos
						Log4jHelper.mdcInit(context);
						long uniqueRequestID = System.currentTimeMillis() + (long) (Math.random() * 1261440000000L);
						Log4jHelper.mdcPut(mdcKeys.UID, Long.toHexString(uniqueRequestID));
						Log4jHelper.mdcPut(mdcKeys.ContextID, context.contextID);
						Log4jHelper.mdcPut(mdcKeys.Project, context.projectName);
						Log4jHelper.mdcPut(mdcKeys.ClientIP, context.remoteAddr);

						if (inputData instanceof HttpServletRequest) {
							HttpServletRequest request = (HttpServletRequest) inputData;
							String deviceUUID = request.getParameter(Parameter.DeviceUUID.getName());
							if (deviceUUID != null) {
								Log4jHelper.mdcPut(mdcKeys.UUID, deviceUUID);
								Engine.logContext.debug("[" + getName() + "] request from device UUID: '" + deviceUUID
										+ "' with user agent '" + request.getHeader(HeaderName.UserAgent.value()) + "'");
							}
						}

						Engine.logContext.trace("[" + getName() + "] start");

						context.statistics.clearLatestDurations();
						String t = context.statistics.start(EngineStatistics.REQUEST);

						try {
							if ((context.isAsync) && (JobManager.jobExists(context.contextID))) {
								Engine.logContext.debug("[" + getName()
										+ "] Context is async and job is running, do not initialize context");
							} else {
								Engine.logContext.trace("[" + getName() + "] Context is not async and no job are running");
								initContext(context);
								if (!(inputData instanceof Context)) {
									Engine.theApp.contextManager.holdRunningContext(context);
								}

								if (context.sequenceName != null)
									Log4jHelper.mdcPut(mdcKeys.Sequence, context.sequenceName);
								if (context.transactionName != null) {
									Log4jHelper.mdcPut(mdcKeys.Connector, context.connectorName);
									Log4jHelper.mdcPut(mdcKeys.Transaction, context.transactionName);
								}

								context.updateUserInLog();
							}

							result = coreProcessRequest();
							result = getTranslator().buildOutputData(context, result);
							// after a failure, nothing removes it
							removedAtEnd = Engine.isEngineMode() && !(inputData instanceof Context) && !isContainerContext
									&& !context.isAsync && willRemoveContextAtEnd();
						} finally {
							if (context != null) {
								context.statistics.stop(t);

								// Bugfix for #853 (Tomcat looses parameters without any explanation)
								// Remove the request and session references from the context
								// Moved here by #2254
								Engine.logContext.trace("Bugfix #853, #2254");
								Engine.logContext.trace("context=" + context);
								Engine.logContext.trace("Removing request and session objects from the context");
								if (context.requestedObject != null) {
									addStatistics = context.requestedObject.getAddStatistics();
								}
								if (ConvertigoHttpSessionManager.isRedisMode()) {
									boolean kept = !willRemoveContextAtEnd() && !isContainerContext;
									shouldEvictFromCache = kept && !requestCacheActive;
									shouldSaveBeforeUnlock = kept && requestCacheActive;
								}
								sessionRequest = context.httpServletRequest;
								context.clearRequest();
							}
						}
					} finally {
						context.waitingRequests--;
						Engine.logContext.debug("[" + getName() + "] Working semaphore released (" + context.waitingRequests
								+ " request(s) pending) [" + context.hashCode() + "]");
						if (ConvertigoHttpSessionManager.isRedisMode() && !isContainerContext) {
							Engine.theApp.contextManager.holdSqlTransaction(context, sessionRequest,
									shouldEvictFromCache || shouldSaveBeforeUnlock);
						}
						if (shouldEvictFromCache) {
							if (!connectionOpened && !context.isAsync && !(inputData instanceof Context)
									&& context.getConnector() instanceof SqlConnector sqlConnector && !sqlConnector.isOriginal()) {
								// the next request of the context reads it from the store, without this connector: its
								// connection would stay open until a garbage collection
								var closer = sqlConnector.detachConnection();
								if (closer != null) {
									Engine.execute(closer::clean);
								}
							}
							Engine.theApp.contextManager.evictFromCache(context);
						} else if (shouldSaveBeforeUnlock
								&& Engine.theApp.contextManager.isLastHoldOfContextLock(context.contextID)) {
							// the next request of this context, here or on another instance, waits for this lock: it must
							// find in the context store what this request changed; the end of the request only evicts it
							try {
								Engine.theApp.contextManager.saveBeforeUnlock(cacheRequest, context);
							} catch (Exception e) {
								Engine.logContext.warn("[" + getName() + "] Failed to save the context " + context.contextID, e);
							}
						}
						if (outermost && sessionRequest != null && ConvertigoHttpSessionManager.isRedisMode()) {
							// the next request of this context, here or on another instance, waits for this lock: it
							// must find in the session store what this request changed in its session
							ConvertigoHttpSessionManager.getInstance().flushRequestSession(sessionRequest);
						}
						if (removedAtEnd && Engine.theApp.contextManager.isLastHoldOfContextLock(context.contextID)) {
							ContextManager.unregisterRequestContext(cacheRequest, context);
							Engine.theApp.contextManager.detach(context);
						}
					}
				}
			} while (needRetry);
		} finally {
			depth[0]--;
			if (context != null) {
				String stats = null;

				if (Engine.logStatistics.isInfoEnabled()) {
					stats = context.statistics.printStatistics();
					Engine.logStatistics.info("Statistics:\n" + stats);
				}

				String s = EnginePropertiesManager.getProperty(EnginePropertiesManager.PropertyName.DOCUMENT_INCLUDE_STATISTICS);
				boolean bStatistics = (s.equalsIgnoreCase("true"));
				if (bStatistics){
					result = addStatisticsAsText(stats, result);
				}

				if (addStatistics) {
					// Requestable data statistics
					addStatisticsAsData(result);
				}
			}
			Engine.logContext.debug("[" + getName() + "] end of request");
		}

		return result;
	}
	
	/** True if the context of this request is removed at its end (sequence default context, __removeContext...). */
	protected boolean willRemoveContextAtEnd() {
		return context.willRemoveContext();
	}

	abstract protected Object addStatisticsAsText(String stats, Object result) throws UnsupportedEncodingException;

	abstract protected Object addStatisticsAsData(Object result);
	
    protected String poolName = null;
    protected String projectName = null;
	protected String sequenceName = null;
	protected String connectorName = null;
    
    protected abstract void initInternalVariables() throws EngineException;

    @Override
    public void initContext(Context context) throws Exception {
        Engine.logContext.trace("Initializing context");

		String previousProjectName = (String) context.projectName;
		
		context.reset();

		long lastAccessTime = Calendar.getInstance().getTime().getTime();
		if (ConvertigoHttpSessionManager.isRedisMode() && lastAccessTime <= context.lastAccessTime) {
			// The last access time tells the requests of a stored context whether it changed since they read it: each
			// state saved has its own, even within the same millisecond or behind the clock of another instance
			lastAccessTime = context.lastAccessTime + 1;
		}
		Engine.logContext.trace("(ContextManager) updating the last access time for context " + context.contextID + ": " + lastAccessTime);
		context.lastAccessTime = lastAccessTime;

		// Update project if user request requires it.
		if ((previousProjectName == null) || (!previousProjectName.equalsIgnoreCase(projectName))) {
	        Engine.logContext.debug("Project name differs from previous one; requiring new session");
			context.isNewSession = true;
			context.projectName = projectName;
			Log4jHelper.mdcPut(mdcKeys.Project, context.projectName);
		}
		
		/* Fix: #1754 - Slower transaction execution with many session */
		// HTTP session maintain its own context list in order to
		// improve context removal on session unbound process
		if (context.httpSession != null) {
			synchronized (context.httpSession) {
				try {
					ArrayList<Context> contextList = GenericUtils.cast(SessionAttribute.contexts.get(context.httpSession));
					if (contextList == null)
						contextList = new ArrayList<Context>();
						SessionAttribute.contexts.set(context.httpSession, contextList);
					// The session object can be a wrapper made for this request only (HttpServletRequestTwsWrapper),
					// so the requests of a session lock the list itself
					synchronized (contextList) {
						if (!contextList.contains(context)) {
							contextList.add(context);
							Engine.logContext.debug("(ServletRequester) context " + context.contextID + " has been added to http session's context list");
						}
					}
					context.contextListSession = context.httpSession;
				}
				catch (Exception e) {
				}
			}
		}
	}

	/**
	 * @return the error answered to the caller for the failure of its request: the failure itself, unless the
	 *         requester hides its reason from its caller
	 */
	public Throwable getCallerError(Throwable e) {
		return e;
	}

	/**
	 * Names the connector of a request that names no connector, once the context knows the project: the
	 * default connector, else the only connector of the project. A request that names a sequence never looks
	 * up a connector, and a project without default connector nor single connector leaves the connector
	 * unnamed.
	 */
	static void nameImplicitConnector(Context context) {
		if (context.sequenceName == null && context.project != null && context.project.getName().equals(context.projectName)) {
			var connector = context.project.getImplicitConnector();
			if (connector != null) {
				context.connectorName = connector.getName();
				context.isImplicitConnector = true;
			}
		}
	}

	protected void handleParameter(Context context, String parameterName, String parameterValue) {
		// This gives the required context name
		if (parameterName.equals(Parameter.Context.getName())) {
			Engine.logContext.debug("Required context: " + parameterValue);
			// This parameter is not handled here
		}
		// Parameter for removing namespaces
		else if (parameterName.equals(Parameter.RemoveNamespaces.getName())) {
			Engine.logContext.debug("Namespaces removal required");
			context.removeNamespaces = true;
		}
		// This means "Async mode"
		else if (parameterName.equals(Parameter.Async.getName())) {
			context.isAsync = (parameterValue.equalsIgnoreCase("true") || parameterValue.equalsIgnoreCase("1")) ? true : false;
			if (context.isAsync)
				Engine.logContext.debug("The transaction will be or is being processed asynchroneously.");
		}
		// This is the overridden sequence
		else if (parameterName.equals(Parameter.Sequence.getName())) {
			if ((parameterValue != null) && (!parameterValue.equals(""))) {
				if (!parameterValue.equals(context.sequenceName)) {
//					context.isNewSession = true;
					context.sequenceName = parameterValue;
					Engine.logContext.debug("The sequence is overridden to \"" + context.sequenceName + "\".");
				}
			}
		}
		// This is the overridden connector
		else if (parameterName.equals(Parameter.Connector.getName())) {
			if ((parameterValue != null) && (!parameterValue.equals(""))) {
				context.connectorName = parameterValue;
				Engine.logContext.debug("The connector is overridden to \"" + context.connectorName + "\".");
			}
		}
		// This is the overridden transaction
		else if (parameterName.equals(Parameter.Transaction.getName())) {
			if ((parameterValue != null) && (!parameterValue.equals(""))) {
				context.transactionName = parameterValue;
				Engine.logContext.debug("The transaction is overridden to \"" + context.transactionName + "\".");
			}
		}
		// This is the overridden service code
		else if (parameterName.equals(Parameter.CariocaService.getName())) {
			if ((context.tasServiceCode == null) || (!context.tasServiceCode.equalsIgnoreCase(parameterValue))) {
		        Engine.logContext.debug("Service code differs from previous one; requiring new session");
				context.isNewSession = true;
				context.tasServiceCode = parameterValue;
				Engine.logContext.debug("The service code is overidden to \"" + parameterValue + "\".");
			}
		}
		// This is the key given by a Carioca request
		else if (parameterName.equals(Parameter.CariocaSesskey.getName())) {
			if ((parameterValue != null) && (parameterValue.length() > 0)) {
				context.tasSessionKey = parameterValue;
				Engine.logContext.debug("The Carioca key is \"" + parameterValue + "\".");
				
				// given key must be verified
				context.tasSessionKeyVerified = false;
			}
		}
		// Carioca trusted request
		else if (parameterName.equals(Parameter.Carioca.getName())) {
			if ((parameterValue != null) && (parameterValue.length() > 0)) {
				context.isTrustedRequest = (parameterValue.equalsIgnoreCase("true") ? true : false);
				Engine.logContext.debug("Is Carioca trusted request: " + parameterValue);
			}
		}
		// This is the Carioca user name
		else if (parameterName.equals(Parameter.CariocaUser.getName())) {
			if ((parameterValue != null) && (parameterValue.length() > 0)) {
				context.tasUserName = parameterValue;
				Engine.logContext.debug("The Carioca user name is \"" + parameterValue + "\".");
			}
		}
		// This is the Carioca user password
		else if (parameterName.equals(Parameter.CariocaPassword.getName())) {
			if ((parameterValue != null) && (parameterValue.length() > 0)) {
				context.tasUserPassword = parameterValue;
				Engine.logContext.debug("The Carioca user password is set.");
			}
		}
		// VIC trusted request
		else if (parameterName.equals(Parameter.Vic.getName())) {
			if ((parameterValue != null) && (parameterValue.length() > 0)) {
				context.isTrustedRequest = (parameterValue.equalsIgnoreCase("true") ? true : false);
				Engine.logContext.debug("Is VIC trusted request: " + parameterValue);
			}
		}
		// This is the VIC user name
		else if (parameterName.equals(Parameter.VicUser.getName())) {
			if ((parameterValue != null) && (parameterValue.length() > 0)) {
				context.tasUserName = parameterValue;
				Engine.logContext.debug("The VIC user name is \"" + parameterValue + "\".");
				context.isRequestFromVic = true;
			}
		}
		// This is the VIC group
		else if (parameterName.equals(Parameter.VicGroup.getName())) {
			if ((parameterValue != null) && (parameterValue.length() > 0)) {
				int index = parameterValue.indexOf('@');
				if (index == -1) {
					context.tasUserGroup = parameterValue;
					context.tasVirtualServerName = "";
				}
				else {
					context.tasUserGroup = parameterValue.substring(0, index);
					context.tasVirtualServerName = parameterValue.substring(index + 1);
				}
				Engine.logContext.debug("The VIC group is \"" + context.tasUserGroup + "\".");
				Engine.logContext.debug("The VIC virtual server is \"" + context.tasVirtualServerName + "\".");
			}
			context.isRequestFromVic = true;
		}
		// This is the VIC service code
		else if (parameterName.equals(Parameter.VicServiceCode.getName())) {
			if ((parameterValue != null) && (parameterValue.length() > 0)) {
		        Engine.logContext.debug("Vic service code differs from previous one; requiring new session");
				context.isNewSession = true;
				context.tasServiceCode = parameterValue;
				Engine.logContext.debug("The VIC service code is \"" + parameterValue + "\".");
			}
			context.isRequestFromVic = true;
		}
		// This is the VIC dte address
		else if (parameterName.equals(Parameter.VicDteAddress.getName())) {
			if ((parameterValue != null) && (parameterValue.length() > 0)) {
				context.tasDteAddress = parameterValue;
				Engine.logContext.debug("The VIC dte address is \"" + parameterValue + "\".");
			}
			context.isRequestFromVic = true;
		}
		// This is the VIC comm device
		else if (parameterName.equals(Parameter.VicCommDevice.getName())) {
			if ((parameterValue != null) && (parameterValue.length() > 0)) {
				context.tasCommDevice = parameterValue;
				Engine.logContext.debug("The VIC comm device is \"" + parameterValue + "\".");
			}
			context.isRequestFromVic = true;
		}
		else if (parameterName.startsWith(Parameter.NoCache.getName())) {
			context.noCache = (parameterValue.equalsIgnoreCase("true") ? true : false);
			Engine.logContext.debug("Ignoring cache required: " + parameterValue);
		}
		else if (parameterName.startsWith(Parameter.MotherSequenceContext.getName())) {
			String motherContextID = parameterValue;
			Context parentContext = Engine.theApp.contextManager.get(motherContextID);
			if (parentContext != null) {
				if (context.httpSession == null) {
					context.httpSession = parentContext.httpSession;
				}
				if (context.httpServletRequest == null) {
					context.httpServletRequest = parentContext.httpServletRequest;
				}
				
				context.userAgent = parentContext.userAgent;
				context.remoteAddr = parentContext.remoteAddr;
				context.remoteHost = parentContext.remoteHost;

				context.parentContext = parentContext;
				Engine.logContext.debug("Setting mother sequence context: " + parameterValue);
			}
		}
		else if (parameterName.startsWith(Parameter.SequenceInheritedTransactionContext.getName())) {
			String inheritedContextName = parameterValue;
			if (inheritedContextName != null) {
				if (inheritedContextName.equals(""))
					context.remove("inheritedContext");
				else {
					context.set("inheritedContext", inheritedContextName);
					Engine.logContext.debug("Setting inherited transaction context: " + parameterValue);
				}
			}
		}
		// This is the overidden transaction
		else if (parameterName.equals(Parameter.Lang.getName())) {
			if (parameterValue != null) {
				context.lang = parameterValue;
				Engine.logContext.debug("The translation language requested is \"" + context.lang + "\".");
			}
		}
		// This is the overidden of cache lifetime
		else if (parameterName.equals(Parameter.ResponseExpiryDate.getName())) {
			if (parameterValue != null) {
				context.set(Parameter.ResponseExpiryDate.getName(), parameterValue);
			}
		}
		// This is a stub's value
		else if (parameterName.equals(Parameter.Stub.getName())) {
			if (parameterValue != null && Boolean.parseBoolean(parameterValue)) {
				context.isStubRequested = true;
			}
		}
		// This is the overidden of stub file
		else if (parameterName.equals(Parameter.StubFilename.getName())) {
			if (parameterValue != null) {
				context.set(Parameter.StubFilename.getName(), parameterValue);
			}
		}
		// This is the user reference
		else if (parameterName.equals(Parameter.UserReference.getName())) {
			if (parameterValue != null) {
				context.userReference = parameterValue;
				Engine.logContext.info("User reference = '" + parameterValue + "'");
			}
		}
		// This is the user UI id
		else if (parameterName.equals(Parameter.UIid.getName())) {
			if (parameterValue != null && context.httpSession != null) {
				context.httpSession.setAttribute(Parameter.UIid.name(), parameterValue);
				Engine.logContext.info("User UI id = '" + parameterValue + "'");
			}
		}
		// This is the Device UUID
		else if (parameterName.equals(Parameter.DeviceUUID.getName())) {
			if (parameterValue != null) {
				context.httpSession.setAttribute(Parameter.DeviceUUID.name(), parameterValue);
				Engine.logContext.info("User device UUID = '" + parameterValue + "'");
			}
		}
	}

	@Override
	public void makeInputDocument() throws Exception {
		if (isNativeSequenceRequest() || (isNativeCall() && isNativeTransactionRequest())) {
			// a native sequence reads its variables from the request itself (Sequence.parseInputDocument)
			context.inputDocument = null;
			context.nativeParameters = nativeParameters();
			return;
		}
		context.nativeParameters = null;
		context.inputDocument = createDOM("UTF-8");
    	getTranslator().buildInputDocument(context, inputData);
	}
	
	/** the output document of a native sequence that has none, with its native outputs as XML */
	public static Document nativeOutputDocument(Context context) throws Exception {
		Document doc = XMLUtils.getDefaultDocumentBuilder().newDocument();
		Element root = doc.createElement("document");
		doc.appendChild(root);
		if (context.jsonNativeOutputs != null) {
			for (com.twinsoft.convertigo.engine.util.JsonNativeOutput nativeOutput : context.jsonNativeOutputs.values()) {
				root.appendChild(nativeOutput.toElement(doc));
			}
			context.jsonNativeOutputs = null;
		}
		context.outputDocument = doc;
		return doc;
	}

	/** the parameter a native sequence adds to its internal calls: the result may be an object instead of a document */
	public static final String NATIVE_CALL = "__nativeCall";

	public boolean isNativeCall() {
		if (!(inputData instanceof java.util.Map)) {
			return false;
		}
		Object flag = ((java.util.Map<?, ?>) inputData).get(NATIVE_CALL);
		if (flag instanceof Object[]) {
			flag = ((Object[]) flag).length > 0 ? ((Object[]) flag)[0] : null;
		}
		return "true".equals(String.valueOf(flag));
	}

	/** the outputs of a native sequence as an object, by key, in the order of the answer */
	public static Object nativeResult(Context context) {
		Object text = context.nativeResult;
		context.nativeResult = null;
		if (text != null && !(context.requestedObject instanceof com.twinsoft.convertigo.beans.core.Sequence)) {
			// a transaction: the text of its answer (a sequence may share its context with the transactions it calls)
			return text;
		}
		java.util.Map<String, Object> result = new java.util.LinkedHashMap<String, Object>();
		if (context.jsonNativeOutputs != null) {
			for (com.twinsoft.convertigo.engine.util.JsonNativeOutput nativeOutput : context.jsonNativeOutputs.values()) {
				if (nativeOutput.isLegacy()) {
					result.put(nativeOutput.getKey(), nativeOutput.getValue());
				}
			}
			for (com.twinsoft.convertigo.engine.util.JsonNativeOutput nativeOutput : context.jsonNativeOutputs.values()) {
				if (!nativeOutput.isLegacy()) {
					result.put(nativeOutput.getKey(), nativeOutput.getValue());
				}
			}
			context.jsonNativeOutputs = null;
		}
		return result;
	}

	/** the requested object is a sequence marked native (Sequence.nativeExecution) */
	protected boolean isNativeSequenceRequest() {
		try {
			// the sequence of this request, not the one a reused context may keep from an earlier request
			String sequence = InternalRequester.getString(nativeParameters().get(Parameter.Sequence.getName()));
			if (sequence == null || context.projectName == null) {
				return false;
			}
			com.twinsoft.convertigo.beans.core.Project project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(context.projectName);
			return project != null && project.getSequenceByName(sequence).isNativeExecution();
		} catch (Exception e) {
			return false;
		}
	}

	/** an HTTP transaction that a native sequence can call without document: its answer is a text, without HttpInfo */
	protected boolean isNativeTransactionRequest() {
		try {
			// the parameters of this request, not the names a reused context may keep from an earlier one
			if (InternalRequester.getString(nativeParameters().get(Parameter.Sequence.getName())) != null
					|| context.projectName == null || context.transactionName == null) {
				return false;
			}
			com.twinsoft.convertigo.beans.core.Project project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(context.projectName);
			com.twinsoft.convertigo.beans.core.Connector connector = context.connectorName == null ? project.getDefaultConnector()
					: project.getConnectorByName(context.connectorName);
			com.twinsoft.convertigo.beans.core.Transaction transaction = connector.getTransactionByName(context.transactionName);
			if (transaction instanceof com.twinsoft.convertigo.beans.transactions.couchdb.AbstractCouchDbTransaction) {
				// a CouchDB transaction: its JSON as a text
				return true;
			}
			return transaction != null && transaction.getClass() == com.twinsoft.convertigo.beans.transactions.HttpTransaction.class
					&& !((com.twinsoft.convertigo.beans.transactions.HttpTransaction) transaction).getHttpInfo()
					&& !((com.twinsoft.convertigo.beans.transactions.HttpTransaction) transaction).getAllowDownloadAttachment();
		} catch (Exception e) {
			return false;
		}
	}

	/** the parameters of the request as a map: the parameters of an HTTP request, or the map of an internal request */
	@SuppressWarnings("unchecked")
	protected java.util.Map<String, Object> nativeParameters() {
		if (inputData instanceof HttpServletRequest) {
			return new java.util.LinkedHashMap<String, Object>(((HttpServletRequest) inputData).getParameterMap());
		}
		if (inputData instanceof java.util.Map) {
			return (java.util.Map<String, Object>) inputData;
		}
		return new java.util.HashMap<String, Object>();
	}

    protected Object coreProcessRequest() throws Exception {
		Object result;
		
		Document document = null;
        
        try {
        	// fire event for plugins
        	Engine.theApp.pluginsManager.fireRequesterCoreProcessRequestStart(context, inputData);
        	
            context.inputDocument = null;
            if (!acceptNativeJson()) makeInputDocument();
            if (context.transactionName != null) Engine.logContext.info("Starting transaction");
            if (context.sequenceName != null) Engine.logContext.info("Starting sequence");
            preGetDocument();
            document = getDocument();
            if (context.nativeJsonResponse != null) {
                result = postGetNativeJson();
            } else {
            if (document != null) {
            	Engine.theApp.fireDocumentGenerated(new RequestableEngineEvent(document, context.projectName, context.sequenceName, context.connectorName));
            }
            if (document != null && context.nativeExecution && isNativeCall()
            		&& context.requestedObject instanceof com.twinsoft.convertigo.beans.core.Sequence) {
            	// a native sequence whose run built a document (an XML step, an error, a call answered in XML):
            	// its JSON answer as a text, its native outputs included
            	context.nativeResult = null;
            	return JsonServletRequester.toJson(context, document).toString();
            }
            if (document == null && context.nativeExecution && isNativeCall()) {
            	// a native sequence called by a native sequence: its outputs as an object, without XML
            	return nativeResult(context);
            }
            if (document == null && context.nativeExecution && !(this instanceof JsonServletRequester)) {
            	// an answer that is not JSON for a native sequence: its outputs as XML, as before
            	document = nativeOutputDocument(context);
            }
            result = postGetDocument(document);
            }
		}
		catch(Throwable e) {
			if (SessionStoreUnavailableException.isCause(e)) {
				throw e;
			}
			context.nativeJson = false;
			context.nativeJsonResponse = null;
			if (!(e instanceof EngineException)) {
				Engine.logContext.error("An unexpected error has occured while trying to execute the transaction.", e);
			}
			
			try {
				document = Engine.theApp.getErrorDocument(getCallerError(e), this, context);
				Engine.theApp.fireDocumentGenerated(new RequestableEngineEvent(document, context.projectName, context.sequenceName, context.connectorName));
				context.isErrorDocument = true;

				if (context.isXsltRequest) {
					// Find error.xsl (custom or common)
		            String errorXsl;
		            File file;
		            String localeExtension = "";
		            if (Locale.getDefault().toString().startsWith("fr")) localeExtension = "_fr";
		    		
		        	errorXsl = context.getProjectDirectory() + "/error" + localeExtension +".xsl";
		        	context.sheetUrl = "error" + localeExtension +".xsl";
		        	
		        	file = new File(errorXsl);
		        	if (!file.exists()) {
			        	Engine.logContext.debug("File " + errorXsl + " not found");
		    	    	errorXsl = context.getProjectDirectory() + "/error.xsl";
			        	context.sheetUrl = "error.xsl";
		    	    	file = new File(errorXsl);
		    	    	if (!file.exists()) {
				        	Engine.logContext.debug("File " + errorXsl + " not found");
		    	    		errorXsl = Engine.XSL_PATH + "/error" + localeExtension +".xsl";
				        	context.sheetUrl = "error" + localeExtension +".xsl";
		    		    	file = new File(errorXsl);

		    		    	if (!file.exists()) {
					        	Engine.logContext.debug("File " + errorXsl + " not found");
		    			    	errorXsl = Engine.XSL_PATH + "/error.xsl";
					        	context.sheetUrl = "error.xsl";

			    		    	file = new File(errorXsl);

			    		    	if (!file.exists()) {
			    		    		Engine.logContext.error("File " + errorXsl + " not found");
			    		    		throw new EngineException("Unable to process the request: no error XSL file has been found!");
			    		    	}
		    		    	}
		    	    	}
		        	}
		        	context.absoluteSheetUrl = errorXsl;
		        	Engine.logContext.debug("XSL error file: " + errorXsl);
				}

				result = postGetDocument(document);
			}
			catch(Exception ee) {
				Engine.logContext.error("An unexpected error has occured while trying to execute the error XSLT.", ee);
				throw ee;
			}
		}
		finally {
        	// fire event for plugins
        	Engine.theApp.pluginsManager.fireRequesterCoreProcessRequestEnd(context, inputData);
		}
        
		return result;
    }
    
    @Override
    public Document getDocument() throws Exception {
		Document document = Engine.theApp.getDocument(this, context);		
		return document;
    }

    protected void findStyleSheet(String browser) throws EngineException {
    	// The sheet url may have been already set by error handling...
    	if (context.absoluteSheetUrl != null) return;
    	
    	// TODO: chercher la feuille de style en fonction du locale du client
        RequestableObject requestedObject = context.requestedObject;
		ISheetContainer lastDetectedObject = context.lastDetectedObject;
        InputSource inputSource = null;
        
        try {
			if ((context.cacheEntry != null) && (context.cacheEntry.sheetUrl != null)) {
				context.sheetUrl = context.cacheEntry.sheetUrl;
				context.absoluteSheetUrl = context.cacheEntry.absoluteSheetUrl;
				context.contentType = context.cacheEntry.contentType;

				if (context.sheetUrl == null) {
					// No sheet has been defined: it may be in a pure xml producer
					// without sheet context...
					return;
				}
				Engine.logContext.debug("Sheet built from the cache");
			}
			else {
				Sheet sheet = null;
				
				int sheetLocation = requestedObject.getSheetLocation();
				if (sheetLocation == Transaction.SHEET_LOCATION_FROM_LAST_DETECTED_OBJECT_OF_REQUESTABLE) {
					Engine.logContext.debug("Sheet location: from last detected screen class");
				}
				else if (sheetLocation == Transaction.SHEET_LOCATION_FROM_REQUESTABLE) {
					Engine.logContext.debug("Sheet location: from transaction");
				}
				else {
					Engine.logContext.debug("Sheet location: none");
					return;
				}

				Engine.logContext.debug("Searching specific sheet for browser '" + browser + "'...");
				switch (sheetLocation) {
					default:
					case Transaction.SHEET_LOCATION_NONE:
						break;
					case Transaction.SHEET_LOCATION_FROM_REQUESTABLE:
						Engine.logContext.debug("Searching in the transaction");
						sheet = requestedObject.getSheet(browser);
						break;
					case Transaction.SHEET_LOCATION_FROM_LAST_DETECTED_OBJECT_OF_REQUESTABLE:
						if (lastDetectedObject != null) {
							Engine.logContext.debug("Searching in the last detected screen class (" + ((DatabaseObject)lastDetectedObject).getQName() + ")");
							sheet = lastDetectedObject.getSheet(browser);
						}
						break;
				}

				if (sheet == null) {
					Engine.logContext.debug("No specific sheet has been found; searching for common sheet...");
					switch (sheetLocation) {
						default:
						case Transaction.SHEET_LOCATION_FROM_REQUESTABLE:
							Engine.logContext.debug("Searching in the transaction");
							sheet = requestedObject.getSheet(Sheet.BROWSER_ALL);
							break;
						case Transaction.SHEET_LOCATION_FROM_LAST_DETECTED_OBJECT_OF_REQUESTABLE:
							if (lastDetectedObject != null) {
								Engine.logContext.debug("Searching in the last detected screen class");
								sheet = lastDetectedObject.getSheet(Sheet.BROWSER_ALL);
							}
							break;
					}
				}

				if (sheet == null) {
					// No sheet has been defined: it may be in a pure xml producer
					// without sheet context...
					return;
				}
				else {
					Engine.logContext.debug("Storing found sheet into the execution context (__currentSheet)");
					context.sheetUrl = sheet.getUrl();
				}
				
				Engine.logContext.debug("Using XSL data from \"" + context.sheetUrl + "\"");

				// Search relatively to the Convertigo servlet application base directory
				context.absoluteSheetUrl = context.getProjectDirectory() + "/" + (context.subPath.length() > 0 ? context.subPath + "/" : "") + context.sheetUrl;
				Engine.logContext.debug("Url: " + context.absoluteSheetUrl);
				File xslFile =  new File(context.absoluteSheetUrl);
				if (!xslFile.exists()) {
					Engine.logContext.debug("The local xsl file (\"" + context.absoluteSheetUrl + "\") does not exist. Trying search in Convertigo XSL directory...");
					if (context.sheetUrl.startsWith("../../xsl/"))
						context.absoluteSheetUrl = Engine.XSL_PATH + "/" + context.sheetUrl.substring(10);
					else
						context.absoluteSheetUrl = Engine.XSL_PATH + "/" + context.sheetUrl;
					Engine.logContext.debug("Url: " + context.absoluteSheetUrl);
					xslFile =  new File(context.absoluteSheetUrl);
					if (!xslFile.exists()) {
						Engine.logContext.debug("The common xsl file (\"" + context.absoluteSheetUrl + "\") does not exist. Trying absolute search...");
						context.absoluteSheetUrl = context.sheetUrl;
						Engine.logContext.debug("Url: " + context.absoluteSheetUrl);
					}
				}

				Engine.logContext.debug("Retrieving content type from the XSL...");

				//inputSource = new InputSource(new FileInputStream(context.absoluteSheetUrl));
				inputSource = new InputSource(new File(context.absoluteSheetUrl).toURI().toASCIIString());
				
				DocumentBuilder documentBuilder = XMLUtils.getDefaultDocumentBuilder();
				documentBuilder.setEntityResolver(XMLUtils.getEntityResolver());
				
				Document document = documentBuilder.parse(inputSource);
				NodeList nodeList = document.getElementsByTagName("xsl:output");
				String contentType = MimeType.Html.value();
				if (nodeList.getLength() != 0) {
					Element element = (Element) nodeList.item(0);
					contentType = element.getAttribute("media-type");
					if (contentType.length() == 0) {
						Engine.logContext.warn("No media type is specified into the XSL style sheet \"" + context.sheetUrl + "\"; using default (\"text/html\"). You should use <xsl:output media-type=\"...\" ...> directive.");
						contentType = MimeType.Html.value();
					}
					Engine.logContext.debug("Content-type=" + contentType);
				}
				else {
					Engine.logContext.warn("No media type is specified into the XSL style sheet \"" + context.sheetUrl + "\"; using default (\"text/html\"). You should use <xsl:output media-type=\"...\" ...> directive.");
				}
            
				context.contentType = contentType;
			}

			// Updating the cache entry properties if needed
			if (context.cacheEntry != null) {
				context.cacheEntry.contentType = context.contentType;
				context.cacheEntry.sheetUrl = context.sheetUrl;
				context.cacheEntry.absoluteSheetUrl = context.absoluteSheetUrl;
				
				try {
					Engine.theApp.cacheManager.updateCacheEntry(context.cacheEntry);
					Engine.logContext.debug("Sheet stored into the cache entry; updating its XSL and content type properties...");
				}
				catch(Exception e) {
					Engine.logContext.error("(CacheManager) Unable to update the cache entry!", e);
				}
			}
        }
        catch(Exception e) {
            throw new EngineException("An unexpected error has occured while finding the sheet for the transaction \"" + requestedObject.getName() + "\".", e);
        }
        finally {
            try {
                if (inputSource != null) {
                    InputStream inputStream = inputSource.getByteStream();
                    if (inputStream != null) inputStream.close();
                }
            }
            catch(IOException e) {
                throw new EngineException("Unable to close the sheet file for the transaction \"" + requestedObject.getName() + "\".", e);
            }
        }
    }

    public abstract void setStyleSheet(Document document);

    protected Object performXSLT(Document document) throws Exception {
		String t1 = context.statistics.start(EngineStatistics.XSLT);

        try {
            Engine.logContext.debug("XSLT process is beginning");
            
        	String result = "";
        	
            Engine.logContext.debug("Sheet absolute URL: " + context.absoluteSheetUrl);
    		if (context.absoluteSheetUrl == null) throw new EngineException("You have required an XSLT process, but Convertigo has been unable to find a stylesheet for your request. Verify your project's settings.");
            
    		try {
	    		Engine.logContext.debug("XSLT engine: xalan/xslt");
	            Templates templates = XSLTUtils.getTemplates(context.projectName, context.absoluteSheetUrl);
	            Transformer transformer = templates.newTransformer();    		
	    		
	            StringWriter sw = new StringWriter();
	            transformer.transform(new DOMSource(document), new StreamResult(sw));
	            result = sw.toString();
    		} catch (Exception e) {
    			throw new EngineException("Unable to perform XSLT for "+ context.absoluteSheetUrl, e);
    		}
    		
   			Engine.logContext.trace("XSLT result:\n" + result);
    		
            return result;
        }
        finally {
            Engine.logContext.debug("XSLT process has finished");
			context.statistics.stop(t1);
        }
    }
	
	public void checkParentContext() throws EngineException {
		if (context.parentContext != null && context.parentContext.requestedObject != null)
			RequestableInvocation.parent(((Sequence) context.parentContext.requestedObject).isRunning());
	}
}
