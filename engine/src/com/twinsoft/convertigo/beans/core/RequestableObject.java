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

package com.twinsoft.convertigo.beans.core;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.StringTokenizer;
import java.util.Vector;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.transform.TransformerFactoryConfigurationError;

import org.mozilla.javascript.ClassCache;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.FunctionObject;
import org.mozilla.javascript.NativeJavaObject;
import org.mozilla.javascript.NativeObject;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;
import org.w3c.dom.CDATASection;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import com.twinsoft.convertigo.beans.connectors.SqlConnector;
import com.twinsoft.convertigo.beans.steps.StepException;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.ProjectClassLoader;
import com.twinsoft.convertigo.engine.ProjectLibraries;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.EngineStatistics;
import com.twinsoft.convertigo.engine.enums.Accessibility;
import com.twinsoft.convertigo.engine.requesters.Requester;
import com.twinsoft.convertigo.engine.util.FileUtils;
import com.twinsoft.convertigo.engine.util.HttpServletRequestTwsWrapper;
import com.twinsoft.convertigo.engine.util.Log4jHelper;
import com.twinsoft.convertigo.engine.util.LogWrapper;
import com.twinsoft.convertigo.engine.util.RhinoUtils;
import com.twinsoft.convertigo.engine.util.VersionUtils;
import com.twinsoft.convertigo.engine.util.XMLUtils;
import com.twinsoft.util.StringEx;

public abstract class RequestableObject extends DatabaseObject implements ISheetContainer {

	private static final long serialVersionUID = -8343815173166853025L;
	protected enum DOC_ATTR {
		connector, context, contextId, fromStub, fromcache, generated, project, screenclass, sequence, signature, transaction, type, userReference, version
	};

	public static volatile int nbCurrentWorkerThreads = 0;
	
    public static final String EVENT_REQUESTABLE_STARTED = "RequestableStarted";
    public static final String EVENT_REQUESTABLE_FINISHED = "RequestableFinished";
	public static final String EVENT_REQUESTABLE_XML_GENERATED = "RequestableXmlGenerated";
	
    public static final int SHEET_LOCATION_NONE = 0;
    public static final int SHEET_LOCATION_FROM_REQUESTABLE = 1;
    public static final int SHEET_LOCATION_FROM_LAST_DETECTED_OBJECT_OF_REQUESTABLE = 2;
    
    protected final static String fake_root = "document";
    
    private boolean addStatistics = false;
    /**
     * The requester. This object is responsible for realizing
     * the interface between the Convertigo engine and the transaction.
     */
    transient protected Requester requester = null;
    
    /**
     * The context associated to the XML producer. The XML producer is
     * responsible for updating relevantly this context.
     */
    transient public Context context = null;
    
    transient private String workerThreadCreationStatistic = null;
    
    transient public Scriptable scope = null;
    
    transient public RequestableThread runningThread;
	private static final ThreadLocal<RequestableThread> currentExecution = new ThreadLocal<>();
	
    transient protected long score = 0;
    
	public RequestableObject() {
        super();
	}

	@Override
    public RequestableObject clone() throws CloneNotSupportedException {
    	RequestableObject clonedObject = (RequestableObject) super.clone();
        clonedObject.vSheets = new ArrayList<Sheet>();
        return clonedObject;
    }
    
	public long getScore() {
		return score;
	}
	
    public String generateXsdTypes(Document document, boolean extract) throws Exception {
    	String xsdTypes = null;
    	xsdTypes = generateXsdRequestData() + generateXsdResponseData(document, extract);
    	return xsdTypes;
    }
    
    protected String getBackupWsdlTypes() throws Exception {
    	String backupWsdlTypes = null;
    	String wsdlBackupDir = getWsdlBackupDir();
        File dir = new File(wsdlBackupDir);
		if (dir.exists()) {
			File file = new File(wsdlBackupDir + "/" + getName() + ".xml");
			if (file.exists()) {
                DocumentBuilder documentBuilder = XMLUtils.getDefaultDocumentBuilder();
                Document document = documentBuilder.parse(file);
				Element fake = document.getDocumentElement();
				StringEx sx = new StringEx(XMLUtils.prettyPrintElement(fake, true, true));
				sx.replace("<"+fake_root+">","");
				sx.replace("</"+fake_root+">","");
				backupWsdlTypes = sx.toString();
			}
		}
		return backupWsdlTypes;
    }
    
    public String migrateToXsdTypes() {
    	String xsdTypes = null;
    	try {
			// Retrieve backup wsdlTypes
			String backupWsdlTypes = getBackupWsdlTypes();
			if (backupWsdlTypes != null) {
		    	StringEx sx = new StringEx(backupWsdlTypes);
		    	
		    	// Replace ccc_xxxResponse by ccc__xxxResponse (Fix ticket #252)
		    	sx.replace("_"+ getName() + "Response\"", "__" + getName() + "Response\"");

		    	// Fix missing type for sql_output element (SqlTransaction)
		    	sx.replace("<xsd:element maxOccurs=\"1\" minOccurs=\"0\" name=\"sql_output\"/>", "<xsd:element maxOccurs=\"1\" minOccurs=\"0\" name=\"sql_output\" type=\"xsd:string\"/>");
		    	
		    	// Replace xxxResponse by yyy__xxxResponseData
		    	sx.replace("\""+ getName() + "Response\"", "\"" + getXsdTypePrefix() + getName() + "ResponseData\"");
		    	sx.replace(":"+ getName() + "Response\"", ":" + getXsdTypePrefix() + getName() + "ResponseData\"");
		    	sx.replace("__"+ getName() + "Response\"", "__" + getName() + "ResponseData\"");
		    	sx.replaceAll("tns:", getProject().getName() + "_ns:");
		    	xsdTypes = generateXsdRequestData() + " " + sx.toString();
			}
    	}catch (Exception e) {
    		Engine.logBeans.error("Unable to migrate to XSD types for requestable \""+ getName() +"\"", e);
    	}
    	return xsdTypes;
    }
    
    protected String getWsdlBackupDir() throws Exception {
    	return getProject().getDirPath() + "/backup-wsdl";
    }
    
    protected String getWsdlBackupDir(Element element) throws Exception {
    	Element rootElement = element.getOwnerDocument().getDocumentElement();
    	Element projectNode = (Element) XMLUtils.findChildNode(rootElement, Node.ELEMENT_NODE);
    	NodeList properties = projectNode.getElementsByTagName("property");
		Element pName = (Element) XMLUtils.findNodeByAttributeValue(properties, "name", "name");
		String projectName = (String) XMLUtils.readObjectFromXml((Element) XMLUtils.findChildNode(pName, Node.ELEMENT_NODE));
    	return Engine.projectDir(projectName) + "/backup-wsdl";
    }
    
    protected void backupWsdlTypes(Element element) throws TransformerFactoryConfigurationError, Exception {
    	if (wsdlType.equals(""))
    		return;
    	
		StringEx sx = new StringEx(wsdlType);
		sx.replaceAll("<cdata>","<![CDATA[");
		sx.replaceAll("</cdata>","]]>");
		String sDom = "<"+fake_root+">\n" + sx.toString() + "</"+fake_root+">";
		DocumentBuilder documentBuilder = XMLUtils.getDefaultDocumentBuilder();
		Document document = documentBuilder.parse(new InputSource(new StringReader(sDom)));
		
		String wsdlBackupDir = getWsdlBackupDir(element);
        File dir = new File(wsdlBackupDir);
		if (!dir.exists())
			dir.mkdirs();

		File file = new File(wsdlBackupDir + "/" + getName() + ".xml");
        XMLUtils.saveXml(document, file);
    }
    
    public abstract String generateXsdArrayOfData() throws Exception;
    
    public abstract String generateXsdRequestData() throws Exception;
    
    protected abstract String generateXsdResponseData(Document document, boolean extract) throws Exception;
    
    public abstract String generateWsdlType(Document document) throws Exception;
    
    protected abstract String extractXsdType(Document document) throws Exception;
    
	public abstract void setStatisticsOfRequestFromCache();
	
	public abstract String getRequestString(Context context);
    
	public abstract String getXsdTypePrefix();
	
	public abstract String getXsdTypePrefix(DatabaseObject parentObject);
	
	public abstract String getXsdExtractPrefix();
	
	public abstract void abort();
	
	public void parseInputDocument(Context context) throws EngineException{
		bindExecutionContext(context);
	}

	/**
	 * Binds the context of a new execution. From now on, the execution references belong to this execution:
	 * a cancelled worker of a previous execution, still unwinding, must no longer release them when it ends.
	 */
	protected final void bindExecutionContext(Context context) {
		var previous = this.runningThread;
		if (previous != null) {
			synchronized (previous) {
				previous.clearOnCompletion = false;
			}
		}
		this.context = context;
	}

	public abstract boolean hasToRunCore();
	
    public abstract void runCore() throws EngineException;
    
	public abstract void prepareForRequestable(Context context, org.mozilla.javascript.Context javascriptContext, Scriptable scope) throws EngineException;

	/** Runtimes owning their own pooled scope can avoid the legacy scripting environment. */
	protected boolean requiresJavascriptScope() { return true; }

    
	public abstract void handleRequestableEvent(String eventType, org.mozilla.javascript.Context javascriptContext) throws EngineException;
	
	public abstract void fireRequestableEvent(String eventType);
	
    /**
     * Initializes all common things for transaction and launch
     * the execution of the core transaction.
     *
     * @param requester the calling requester.
     * @param context the associated context.
     *
     * @return the resulting DOM of the transaction.
     */
    /** the output document of the requestable, with its document root element */
    protected void createOutputDocument(Context context) throws EngineException {
        context.outputDocument = requester.createDOM(getEncodingCharSet());
        
		Element outputDocumentRootElement = context.outputDocument.createElement("document");
		context.outputDocument.appendChild(outputDocumentRootElement);
        
		outputDocumentRootElement.setAttribute("project", context.projectName);
		outputDocumentRootElement.setAttribute("sequence", context.sequenceName);
		outputDocumentRootElement.setAttribute("connector", context.connectorName);
		outputDocumentRootElement.setAttribute("transaction", context.transactionName);
		if (context.lang != null && context.lang.length() != 0) {
			outputDocumentRootElement.setAttribute("lang", context.lang);
		}
    }

    public Document run(Requester requester, Context context) throws EngineException {
		try (var timing = com.twinsoft.convertigo.engine.util.TimingTrace.open("requestable", getQName())) {
			return runMeasured(requester, context);
		}
	}

	protected Document ensureOutputDocument() throws EngineException {
		if (context.outputDocument == null) createOutputDocument(context);
		return context.outputDocument;
	}

	private Document runMeasured(Requester requester, Context context) throws EngineException {
        // The events of this execution are fired with its own context.
        bindExecutionContext(context);
        this.requester = requester;
    	fireRequestableEvent(RequestableObject.EVENT_REQUESTABLE_STARTED);
        long traceStart = com.twinsoft.convertigo.engine.util.TimingTrace.start();
        boolean inline = false;
        
        try {
            this.score = 0;
            
            context.cacheControl = this.isClientCachable() ? "true":"false";
            
            // a native sequence makes its output document only if one of its steps needs it
            // a native sequence, or a transaction called natively: no input document was made for them
            context.nativeExecution = context.inputDocument == null && context.nativeParameters != null;
            context.nativeResult = null;
            if (context.nativeExecution || context.nativeJson) {
            	context.outputDocument = null;
            } else {
            	createOutputDocument(context);
            }
			
            int maxNbCurrentWorkerThreads = Integer.parseInt(EnginePropertiesManager.getProperty(PropertyName.DOCUMENT_THREADING_MAX_WORKER_THREADS));
            
            if (nbCurrentWorkerThreads >= maxNbCurrentWorkerThreads)
            	throw new EngineException("No more available worker thread (" + maxNbCurrentWorkerThreads + ")");
            
            inline = (context.nativeExecution && isInlineNativeCall(requester))
					|| (context.nativeJson && requester instanceof com.twinsoft.convertigo.engine.requesters.NativeJsonRequester
							&& !requiresJavascriptScope() && canRunInCaller()
							&& EnginePropertiesManager.getPropertyAsBoolean(PropertyName.NATIVE_INLINE_CALLS));
            if (inline) {
            	// a native call of a native sequence: in the thread of the caller, without a requestable thread
            	Engine.logContext.debug("(RequestableObject) Inline run of the requested object '" + getName() + "' ("+context.contextID+")");
            	workerThreadCreationStatistic = context.statistics.start(EngineStatistics.WORKER_THREAD_START);
            	runningThread = new RequestableThread();
            	Thread current = Thread.currentThread();
            	ClassLoader callerLoader = current.getContextClassLoader();
            	current.setContextClassLoader(context.project.getProjectClassLoader());
            	Log4jHelper.MdcSnapshot callerLog = Log4jHelper.mdcSnapshot();
            	try {
            		runningThread.runInline();
            	} finally {
            		current.setContextClassLoader(callerLoader);
            		Log4jHelper.mdcClear();
            		callerLog.install();
            	}
            	if (runningThread.exception != null) {
            		if (runningThread.exception instanceof EngineException) {
            			throw (EngineException) runningThread.exception;
            		}
            		throw new EngineException("An unexpected error has occured while the execution of the requested object '" + getName() + "'.", runningThread.exception);
            	}
            	return context.outputDocument;
            }

            Engine.logContext.debug("(RequestableObject) Start of the thread for the requested object '" + getName() + "' ("+context.contextID+")");

            workerThreadCreationStatistic = context.statistics.start(EngineStatistics.WORKER_THREAD_START);
            
            runningThread = new RequestableThread();
            runningThread.start();
            
            try {
            	synchronized(Engine.theApp) {
            		// Check the requestable's running thread engine ID to prevent wrong
            		// modification of the worker threads counter
                	if (runningThread.engineId == Engine.startStopDate)
                		nbCurrentWorkerThreads++;
            	}

                boolean hasBeenInterrupted = false;

                do {
    	            try {
                    synchronized (runningThread) {
                        long legacyStart = System.currentTimeMillis();
                        while (runningThread.bContinue) {
                            boolean timed = getResponseTimeout() > 0 && !Engine.isStudioMode();
                            long waitMillis;
                            if (timed) {
                                runningThread.refreshStreamingDeadline();
                                waitMillis = Math.max(1, java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(
                                        runningThread.deadlineNanos() - System.nanoTime()) + 1);
                            } else {
                                // Preserve the legacy no-timeout and native Studio waiting policies.
                                waitMillis = getResponseTimeout() <= 0 ? 60_000 : 86_400_000;
                            }
                            runningThread.wait(waitMillis);
                            if (!runningThread.bContinue) continue;
                            if (timed) {
                                runningThread.refreshStreamingDeadline();
                                if (System.nanoTime() < runningThread.deadlineNanos()) continue;
                            } else {
                                if (context.rowStreamProgress > legacyStart) {
                                    legacyStart = context.rowStreamProgress;
                                    continue;
                                }
                                if (System.currentTimeMillis() - legacyStart < waitMillis) continue;
                            }
                            Engine.theApp.pluginsManager.fireRequestableTimeoutException(context, System.currentTimeMillis());
                            cleanup();
                            // Publish cancellation before waking blocking code. Thread.stop() is unsafe/unsupported.
                            runningThread.bContinue = false;
                            runningThread.interrupt();
                            Engine.logContext.error("(RequestableObject) Request for stopping the thread for the requested object '" + getName() + "' because of timeout expiration");
                            throw new TransactionTimeoutException("The requested object '" + getName() + "' has been interrupted because it did not terminate quickly enough.");
                        }
                    }
    	            } catch(InterruptedException e) {
    	                Engine.logContext.warn("(RequestableObject) InterruptedException while waiting for requested object response; retrying wait()");
    	                hasBeenInterrupted = true;
    	            }
                } while(hasBeenInterrupted && runningThread.bContinue);
            }
            finally {
            	synchronized(Engine.theApp) {
            		// Check the requestable's running thread engine ID to prevent wrong
            		// modification of the worker threads counter
                	if (runningThread.engineId == Engine.startStopDate)
                		nbCurrentWorkerThreads--;
            	}
            }

            // An exception has been thrown ?
            if (runningThread.exception != null)
                if (runningThread.exception instanceof EngineException)
                    throw (EngineException) runningThread.exception;
                else throw new EngineException("An unexpected error has occured while the execution of the requested object '" + getName() + "'.", runningThread.exception);

			if (context.outputDocument != null) context.outputDocument.getDocumentElement().setAttribute("generated", Calendar.getInstance(Locale.getDefault()).getTime().toString());
			else context.set("nativeJsonGenerated", Calendar.getInstance(Locale.getDefault()).getTime().toString());
			
            Engine.logContext.debug("(RequestableObject) End of the thread for the requested object '" + getName() + "'");
            
            /* 
             * If we have a status node , this means that we are in async mode.
             * As the outputDocument has been used to return the status, the outputdocument will be appended to the status.
             * 
             *  In this case, We have to : 
             *  1) delete JOB tags in status
             *  2) add as child node to outputDocumentRootElement the follwing sibling (the real data)
             *  3) replace status with outputDocumentRootElement.
             *
            if (context.isAsync) {
	            NodeList nl = context.outputDocument.getElementsByTagName("status");
	            if (nl.getLength() != 0) {
	            	nl.item(0).removeChild(nl.item(0).getFirstChild()); // remove "job" tag, now firstChild is the real data
	            	Node node = outputDocumentRootElement.getOwnerDocument().importNode(nl.item(0).getFirstChild(), true); 
	            	outputDocumentRootElement.appendChild(node);
	            	node = context.outputDocument.importNode(outputDocumentRootElement, true);
	            	context.outputDocument.removeChild(nl.item(0));
	            	context.outputDocument.appendChild(node);
	            }
            }
            */
        } finally {
        	com.twinsoft.convertigo.engine.util.TimingTrace.end(traceStart, inline ? "run-inline" : "run-thread", getName());
        	fireRequestableEvent(RequestableObject.EVENT_REQUESTABLE_FINISHED);
            var worker = this.runningThread;
            if (worker == null) {
                clearExecutionReferences();
            } else {
                synchronized (worker) {
                    // Only a cancelled worker still uses the references: it releases them when it ends,
                    // unless a new execution binds this requestable first.
                    if (worker.isAlive() && !worker.completed) {
                        worker.clearOnCompletion = true;
                    } else {
                        clearExecutionReferences();
                    }
                }
            }
        }
        
        return context.outputDocument;
    }
    
    private void clearExecutionReferences() {
        this.context = null;
        this.requester = null;
        this.runningThread = null;
        this.scope = null;
    }

    /*
     * Cleans up
     */
    protected void cleanup() {
    	// does nothing
    }
    
    private static final String USE_KEY_PREFIX = "__convertigo_use_";

    /** A use() result, valid for the version of the project loaded that evaluated it only. */
    private record UseResult(Project project, Object value) {}

    static public Object useInScope(org.mozilla.javascript.Context cx, Scriptable thisObj, Object[] args, Function funObj) {
    	if (args.length < 1) {
    		return null;
    	}
    	String key = (String) args[0];
    	String mapkey = USE_KEY_PREFIX + key;
    	Scriptable ctx = (Scriptable) thisObj.get("context", thisObj);
    	Project project = (Project) ((NativeJavaObject) ctx.get("project", ctx)).unwrap();
    	// a request works on a copy of the project: its results belong to the version loaded it copies
    	Project version = (Project) project.getOriginal();
	boolean debugging = cx.getDebugger() instanceof com.twinsoft.convertigo.engine.debug.JavascriptDebugSession;
	Object res = !debugging && project.get(mapkey) instanceof UseResult use && use.project() == version ? use.value() : null;
    	if (res == null) {
    		try {
			res = RhinoUtils.evalCachedJavascript(cx, thisObj, key, debugging ? project.getName() + "/use/" + org.apache.commons.codec.digest.DigestUtils.sha256Hex(key) : "use", 1, null);
			if (!debugging) project.set(mapkey, new UseResult(version, res));
    		} catch (Exception e) {
    			e.printStackTrace();
    		}
    	}
    	return res;
    }

    /**
     * Forgets the use() results of an unloaded version of a project: they keep the scope of the
     * request that evaluated them, with its context and that version of the project.
     */
    static public void clearUseCache(Project project) {
    	Project version = (Project) project.getOriginal();
    	Engine.theApp.getShareProjectMap(project).removeIf((key, value) ->
    			key.startsWith(USE_KEY_PREFIX) && value instanceof UseResult use && use.project() == version);
    }
    
    static public Object includeInScope(org.mozilla.javascript.Context cx, Scriptable thisObj, Object[] args, Function funObj) {
    	Object res = Scriptable.NOT_FOUND;
    	if (args.length < 1) {
    		return res;
    	}
    	String path = (String) args[0];
    	Context context =(Context) ((NativeJavaObject) thisObj.get("context", thisObj)).unwrap();
    	Project project = context.project;
    	
    	File js = new File(project.getDirPath(), path);
    	if (js.exists()) {
    		try {
			res = RhinoUtils.evalIncludedJavascript(cx, thisObj, js, FileUtils.readFileToString(js, "UTF-8"), cx.getDebugger() instanceof com.twinsoft.convertigo.engine.debug.JavascriptDebugSession ? project.getName() + "/" + path : path);
			} catch (IOException e) {
				Engine.logBeans.warn("Cannot include '" + js + "' because of a read failure!", e);
			}
    	} else {
    		Engine.logBeans.warn("Cannot include '" + js + "' because it doesn't exist!");
    	}
    	return res;
    }
	
	static public Object synchronize(org.mozilla.javascript.Context cx, Scriptable thisObj, Object[] args, Function funObj) {
    	if (args.length < 2) {
    		return null;
    	}
    	Object lock = ((NativeJavaObject) args[0]).unwrap();
    	Function fun = (Function) args[1];
    	Object res;
    	synchronized (lock) {
			res = fun.call(cx, thisObj, thisObj, RhinoUtils.EMPTY_ARGS);
		}
    	return res;
	}
    
    private static volatile ClassCache sharedClassCache = new ClassCache();
    // Idle runtimes must not keep project classes reflected by unrelated native requests.
    private static volatile ClassCache retainedClassCache = new ClassCache();

    /**
     * The scope of a requestable. With javascript.shared_class_cache, its Java classes are described once for all
     * the requests instead of being reflected again in each new scope (the context, the DOM, the log...).
     */
    private static volatile ScriptableObject sharedStandardScope;

    private static final ProjectLibraries.Holder sharedJavaClasses =
            new ProjectLibraries.Holder() {
        @Override public boolean inUse(ProjectClassLoader generation) { return false; }
        @Override public void release(ProjectClassLoader generation) {
            // Running requests keep their own scope; subsequent ones learn the Java members again.
            resetSharedJavaScriptCaches();
        }
    };
    static {
        ProjectLibraries.addHolder(sharedJavaClasses);
    }

    /**
     * A project reloaded, removed, or its generation released: the shared descriptions of the Java classes and their
     * sealed standard scope start again empty, so they no longer hold the classes of its former loader.
     * The requests running keep the caches they started with.
     */
    public static void resetSharedJavaScriptCaches() {
        ProjectLibraries.addHolder(sharedJavaClasses);
    	synchronized (RequestableObject.class) {
    		sharedClassCache = new ClassCache();
            retainedClassCache = new ClassCache();
    		sharedStandardScope = null;
    	}
    }

    /**
     * javascript.shared_scope: the standard objects built once, sealed, shared by the native sequences; each request
     * gets a light scope whose prototype is this one (its variables, context, log... stay its own).
     */
    private static Scriptable newSharedScope(org.mozilla.javascript.Context javascriptContext) {
    	ScriptableObject shared = sharedStandardScope;
    	if (shared == null) {
    		synchronized (RequestableObject.class) {
    			shared = sharedStandardScope;
    			if (shared == null) {
                shared = RhinoUtils.withEngineClassLoader(javascriptContext, () -> {
                    var standard = new NativeObject();
                    new org.mozilla.javascript.lc.type.impl.factory.WeakReferenceFactory().associate(standard);
                    sharedClassCache.associate(standard);
                    javascriptContext.initStandardObjects(standard, true);
                    // Resolve lazy packages while both the thread and the Rhino Context use the engine loader.
                    for (Object id : standard.getAllIds()) {
                        if (id instanceof String name) ScriptableObject.getProperty(standard, name);
                    }
                    standard.sealObject();
                    return standard;
                });
    				sharedStandardScope = shared;
    			}
    		}
    	}
    	ScriptableObject scope = new NativeObject();
    	scope.setPrototype(shared);
    	scope.setParentScope(null);
        new org.mozilla.javascript.lc.type.impl.factory.WeakReferenceFactory().associate(scope);
        RhinoUtils.bindJavaPackages(javascriptContext, scope, Thread.currentThread().getContextClassLoader());
    	return scope;
    }

    private Scriptable newScope(org.mozilla.javascript.Context javascriptContext, RequestableObject requestable) {
    	// native: a native sequence, or a requestable a native sequence calls (no input document)
    	boolean nativeRequestable = requestable.context != null && requestable.context.nativeExecution;
    	if (EnginePropertiesManager.isOnFor(PropertyName.JAVASCRIPT_SHARED_SCOPE, nativeRequestable)) {
    		return newSharedScope(javascriptContext);
    	}
    	return newScope(javascriptContext, EnginePropertiesManager.isOnFor(PropertyName.JAVASCRIPT_SHARED_CLASS_CACHE, nativeRequestable));
    }

    private static Scriptable newScope(org.mozilla.javascript.Context javascriptContext, boolean sharedClasses) {
    	if (sharedClasses) {
    		ScriptableObject newScope = new NativeObject();
    		sharedClassCache.associate(newScope);
    		return javascriptContext.initStandardObjects(newScope);
    	}
    	return javascriptContext.initStandardObjects();
    }

    /** Isolated globals for a retained runtime, sharing reflection with other retained runtimes only. */
    public static ScriptableObject newRetainedScope(org.mozilla.javascript.Context javascriptContext, boolean nativeRuntime) {
        ScriptableObject scope = new NativeObject();
        // Type factories must be associated before Rhino initializes the standard objects.
        new org.mozilla.javascript.lc.type.impl.factory.WeakReferenceFactory().associate(scope);
        if (EnginePropertiesManager.isOnFor(PropertyName.JAVASCRIPT_SHARED_CLASS_CACHE, nativeRuntime)) {
            retainedClassCache.associate(scope);
        }
        return (ScriptableObject) javascriptContext.initStandardObjects(scope);
    }

    protected void insertObjectsInScope() throws EngineException {
		// Insert the DOM into the scripting context
		Scriptable jsContext = org.mozilla.javascript.Context.toObject(context, scope);
		scope.put("context", scope, jsContext);

		// Insert the log object into the scripting context
		Scriptable jsLog = org.mozilla.javascript.Context.toObject(new LogWrapper(Engine.logUser), scope);
		scope.put("log", scope, jsLog);

		// Insert the steps vector into the scripting context
		Scriptable jsSteps = org.mozilla.javascript.Context.toObject(context.steps, scope);
		scope.put("steps", scope, jsSteps);

		// Insert the DOM into the scripting context
		// a native sequence without output document has no dom
		Scriptable jsDOM = context.outputDocument == null ? null : org.mozilla.javascript.Context.toObject(context.outputDocument, scope);
		scope.put("dom", scope, jsDOM);
		
		try {
			scope.put("use", scope, new FunctionObject("use", getClass().getMethod("useInScope", org.mozilla.javascript.Context.class, Scriptable.class, Object[].class, Function.class), scope));
		} catch (Exception e) {
			Engine.logBeans.warn("Failed to declare 'use' in the JS scope", e);
		}
		
		try {
			scope.put("include", scope, new FunctionObject("include", getClass().getMethod("includeInScope", org.mozilla.javascript.Context.class, Scriptable.class, Object[].class, Function.class), scope));
		} catch (Exception e) {
			Engine.logBeans.warn("Failed to declare 'include' in the JS scope", e);
		}
		
		try {
			scope.put("synchronized", scope, new FunctionObject("synchronized", getClass().getMethod("synchronize", org.mozilla.javascript.Context.class, Scriptable.class, Object[].class, Function.class), scope));
		} catch (Exception e) {
			Engine.logBeans.warn("Failed to declare 'include' in the JS scope", e);
		}
    }
    
    protected void removeObjectsFromScope() {
        // The caller can release its reference while a cancelled worker finishes.
        Scriptable scope = this.scope;
    	if (scope != null) {
	    	for(Object id : scope.getIds()) {
	    		scope.delete((String)id);
	    	}
    	}
    }
    
    public Requester getRequester() {
    	return requester;
    }
    
	/** Holds value of property sheetLocation. */
	private int sheetLocation = 0;
    
    /** Getter for property sheetLocation.
     * @return Value of property sheetLocation.
     */
    public int getSheetLocation() {
        return sheetLocation;
    }
    
    /** Setter for property sheetLocation.
     * @param sheetLocation New value of property sheetLocation.
     */
    public void setSheetLocation(int sheetLocation) {
        this.sheetLocation = sheetLocation;
    }
	
	/** Holds value of property billable. */
    private boolean billable = false;
    
    /** Getter for property billable.
     * @return Value of property billable.
     */
    public boolean isBillable() {
        return this.billable;
    }
    
    /** Setter for property billable.
     * @param billable New value of property billable.
     */
    public void setBillable(boolean billable) {
        this.billable = billable;
    }
    
	/** Holds value of property clientCachable. */
    private boolean clientCachable = false;

    /** Getter for property clientCachable.
     * @return Value of property clientCachable.
     */
    public boolean isClientCachable() {
        return this.clientCachable;
    }
    
    /** Setter for property clientCachable.
     * @param billable New value of property clientCachable.
     */
    public void setClientCachable(boolean clientCachable) {
        this.clientCachable = clientCachable;
    }
	
	/** Holds value of property encodingCharSet. */
	private String encodingCharSet = "UTF-8";
    
    /** Getter for property encodingCharSet.
     * @return Value of property encodingCharSet.
     */
    public String getEncodingCharSet() {
        return encodingCharSet;
    }
    
    /** Setter for property encodingCharSet.
     * @param encodingCharSet New value of property encodingCharSet.
     */
    public void setEncodingCharSet(String encodingCharSet) {
        this.encodingCharSet = encodingCharSet;
    }
	
	/** Holds value of property accessibility. */
	private Accessibility accessibility = Accessibility.Public;

    /** Getter for property accessibility.
     * @return Value of property accessibility.
     */
    public Accessibility getAccessibility() {
        return this.accessibility;
    }
    
    /** Setter for property accessibility.
     * @param accessibility New value of property accessibility.
     */
    public void setAccessibility(Accessibility accessibility) {
        this.accessibility = accessibility;
    }
    
    public boolean isPublicAccessibility() {
    	return accessibility == Accessibility.Public;
    }
	
    public boolean isPrivateAccessibility() {
    	return accessibility == Accessibility.Private;
    }
	
    public boolean isHiddenAccessibility() {
    	return accessibility == Accessibility.Hidden;
    }
	
    private boolean secureConnectionRequired = false;

	public boolean isSecureConnectionRequired() {
		return secureConnectionRequired;
	}

	public void setSecureConnectionRequired(boolean secureConnectionRequired) {
		this.secureConnectionRequired = secureConnectionRequired;
	}

	/** Holds value of property responseTimeout. */
	private long responseTimeout = 60;
    
	/** Getter for property responseTimeout.
	 * @return Value of property responseTimeout.
	 */
	public long getResponseTimeout() {
		return this.responseTimeout;
	}
    
	/** Setter for property responseTimeout.
	 * @param responseTimeout New value of property responseTimeout.
	 */
	public void setResponseTimeout(long responseTimeout) {
		this.responseTimeout = responseTimeout;
	}
    
	/** Holds value of property responseExpiryDate. */
	private String responseExpiryDate = "";
    
	/** */
	private boolean authenticatedUserAsCacheKey = false;
	
	/** Getter for property responseExpiryDate.
	 * @return Value of property responseExpiryDate.
	 */
	public String getResponseExpiryDate() {
		return this.responseExpiryDate;
	}
	/** Setter for property responseExpiryDate.
	 * @param responseExpiryDate
	 */
	public void setResponseExpiryDate(String responseExpiryDate) {
		this.responseExpiryDate = responseExpiryDate;
	}

	/**
	 * Setter which set the value of authenticatedUserAsCacheKey
	 * @param authenticatedUserAsCacheKey
	 */
	public void setAuthenticatedUserAsCacheKey(boolean authenticatedUserAsCacheKey) {
		this.authenticatedUserAsCacheKey = authenticatedUserAsCacheKey;
	}
	/**
	 * Getter which return the value of authenticatedUserAsCacheKey
	 * @return boolean
	 */
	public boolean isAuthenticatedUserAsCacheKey(){
		return authenticatedUserAsCacheKey;
	}
	/**
	 * Retrieves the transaction response date in milliseconds.
	 */
	public long getResponseExpiryDateInMillis() throws EngineException {
		if (responseExpiryDate.length() == 0) {
			return 0;
		}
		
		Calendar nowCalendar = Calendar.getInstance();
		long now = nowCalendar.getTime().getTime();
		int cY = nowCalendar.get(Calendar.YEAR);
		int cM = nowCalendar.get(Calendar.MONTH);
		int cD = nowCalendar.get(Calendar.DATE);
		int cDoW = nowCalendar.get(Calendar.DAY_OF_WEEK);

		try {		
			StringTokenizer st = new StringTokenizer(getResponseExpiryDate(), "," , false);
			String param;
			param = st.nextToken();
			
			if (param.equals("absolute")) {
				param = st.nextToken();
				return now + Long.parseLong(param) * 1000;
			}else if (param.equals("daily")) {
				param = st.nextToken();
				StringTokenizer st2 = new StringTokenizer(param, ":" , false);
				int h = Integer.parseInt(st2.nextToken());
				int m = Integer.parseInt(st2.nextToken());
				int s = Integer.parseInt(st2.nextToken());
				
				Calendar responseCalendar = Calendar.getInstance();
				Calendar refCalendarOfDay = Calendar.getInstance();
				refCalendarOfDay.setTimeInMillis(now);
				refCalendarOfDay.set(Calendar.HOUR_OF_DAY, h);
				refCalendarOfDay.set(Calendar.MINUTE, m);
				refCalendarOfDay.set(Calendar.SECOND, s);
				if(responseCalendar.getTime().after(refCalendarOfDay.getTime())) cD=cD+1;
				responseCalendar.set(cY, cM, cD, h, m, s);
				Engine.logCacheManager.info("Date of response calendar" + responseCalendar.getTime());
				return responseCalendar.getTime().getTime();
			}else if (param.equals("weekly")) {
				param = st.nextToken();
				StringTokenizer st2 = new StringTokenizer(param, ":" , false);
				int h = Integer.parseInt(st2.nextToken());
				int m = Integer.parseInt(st2.nextToken());
				int s = Integer.parseInt(st2.nextToken());

				param = st.nextToken();
				int dayOfWeek = Integer.parseInt(param);

				Calendar responseCalendar = Calendar.getInstance();
				responseCalendar.set(cY, cM, cD, h, m, s);

				if (cDoW < dayOfWeek) {
					responseCalendar.set(cY, cM, cD + (dayOfWeek - cDoW), h, m, s);
				}else if (cDoW == dayOfWeek) {
					if (nowCalendar.after(responseCalendar))
						responseCalendar.set(cY, cM, cD + 7, h, m, s);
				} else responseCalendar.set(cY, cM, cD + (dayOfWeek + 7 - cDoW), h, m, s);
				
				return responseCalendar.getTime().getTime();
			} else if (param.equals("monthly")) {
				param = st.nextToken();
				StringTokenizer st2 = new StringTokenizer(param, ":" , false);
				int h = Integer.parseInt(st2.nextToken());
				int m = Integer.parseInt(st2.nextToken());
				int s = Integer.parseInt(st2.nextToken());

				param = st.nextToken();
				int dayOfMonth = Integer.parseInt(param);
				
				Calendar responseCalendar = Calendar.getInstance();
				responseCalendar.set(cY, cM, dayOfMonth, h, m, s);

				if (nowCalendar.after(responseCalendar))
					responseCalendar.add(Calendar.MONTH, 1);
				
				return responseCalendar.getTime().getTime();
			} else if (param.equals("always")) {
				// Returns arbitraty 1 day after
				return now + 24 * 60 * 60 * 1000;
			} else throw new EngineException("Unknown type: " + param);
		} catch(NumberFormatException e) {
			throw new EngineException("Number format error.", e);
		} catch(NoSuchElementException e) {
			throw new EngineException("Missing parameter in the expiry date string.", e);
		}
	}

	/**
	 * The String containing the WSDL type definition for this requested object.
	 */
	transient public String wsdlType = "";
	
	transient protected List<Sheet> vSheets = new LinkedList<Sheet>();
    
	@Override
    public void add(DatabaseObject databaseObject) throws EngineException {
        if (databaseObject instanceof Sheet)
            addSheet((Sheet) databaseObject);
        else throw new EngineException("You cannot add to a requestable object a database object of type " + databaseObject.getClass().getName());
    }

	@Override
    public void remove(DatabaseObject databaseObject) throws EngineException {
        if (databaseObject instanceof Sheet)
            removeSheet((Sheet) databaseObject);
        else throw new EngineException("You cannot remove from a requestable object a database object of type " + databaseObject.getClass().getName());
		super.remove(databaseObject);
    }

    public void addSheet(Sheet sheet) throws EngineException {
    	checkSubLoaded();
		String newDatabaseObjectName = getChildBeanName(vSheets, sheet.getName(), sheet.bNew);
		sheet.setName(newDatabaseObjectName);
        // Check for sheet with the same browser
        String requestedBrowser = sheet.getBrowser();
        for(Sheet sh : vSheets)
            if (sh.getBrowser().equals(requestedBrowser))
                throw new EngineException("Cannot add the sheet because a sheet is already defined for the browser \"" + requestedBrowser + "\" in the requestable object \"" + getName() + "\".");
        vSheets.add(sheet);
        super.add(sheet);
    }
    
    @Deprecated
    public Vector<Sheet> getSheets(){
    	return new Vector<Sheet>(vSheets);
    }
    
    public List<Sheet> getSheetsList() {
    	checkSubLoaded();
        return vSheets;
    }
    
    public Sheet getSheet(String browser) {
    	checkSubLoaded();
    	for(Sheet sheet : vSheets)
    		if (sheet.getBrowser().equals(browser)) return sheet;
        return null;
    }
    
    public void removeSheet(Sheet sheet) {
    	checkSubLoaded();
        vSheets.remove(sheet);
    }
	
    /** native.inline_calls: a native call (__nativeCall) runs in the thread of its caller */
    private static boolean isInlineNativeCall(Requester requester) {
    	try {
    		return requester instanceof com.twinsoft.convertigo.engine.requesters.InternalRequester
    				&& ((com.twinsoft.convertigo.engine.requesters.InternalRequester) requester).isNativeCall()
    				&& EnginePropertiesManager.getPropertyAsBoolean(PropertyName.NATIVE_INLINE_CALLS);
    	} catch (Throwable t) {
    		return false;
    	}
    }

    public void createRequestableThread(){
    	runningThread = new RequestableThread();
    }

	private boolean canRunInCaller() {
		if (getResponseTimeout() <= 0) return true;
		var parent = currentExecution.get();
		// Preserve an independently shorter timeout by keeping its worker. The outer
		// waiter already bounds this call when its deadline is earlier than ours.
		return parent != null && parent.ownerIsRunning() && parent.deadlineNanos() != Long.MAX_VALUE
				&& parent.deadlineNanos() - System.nanoTime()
						<= java.util.concurrent.TimeUnit.SECONDS.toNanos(getResponseTimeout());
	}
    
    /** A lightweight child inherits the same cancellation owner and outer waiter. */
    public static final class InvocationGuard {
        private final RequestableThread owner;
        private InvocationGuard(RequestableThread owner) { this.owner = owner; }
        public boolean isRunning() {
            return owner != null && !owner.executionContext.removalRequired() && !owner.executionContext.isDestroying
                    && owner.ownerIsRunning() && System.nanoTime() < owner.deadlineNanos();
        }
		public boolean isBound() { return owner != null; }
		/** A child debugger pause uses its real owner and waiting callers, never a second deadline. */
		public com.twinsoft.convertigo.engine.debug.JavascriptDebugger.DebugSuspension pauseDebugger() { return pauseRequestable(owner); }
        public AutoCloseable onCancellation(Runnable wake) {
            return owner == null ? () -> {} : owner.onCancellation(wake);
        }
        public long deadlineNanos() { return owner == null ? Long.MAX_VALUE : owner.deadlineNanos(); }
        public boolean coversTimeout(long seconds) {
            return owner != null && (seconds <= 0 || deadlineNanos() != Long.MAX_VALUE
                    && deadlineNanos() - System.nanoTime() <= java.util.concurrent.TimeUnit.SECONDS.toNanos(seconds));
        }
    }

    public static InvocationGuard currentInvocationGuard() { return new InvocationGuard(currentExecution.get()); }

    /** A debugger pause suspends the existing budgets of this call and its waiting callers. */
    public static com.twinsoft.convertigo.engine.debug.JavascriptDebugger.DebugSuspension pauseCurrentRequestable() {
        return pauseRequestable(currentExecution.get());
    }

    private static com.twinsoft.convertigo.engine.debug.JavascriptDebugger.DebugSuspension pauseRequestable(RequestableThread worker) {
        if (worker == null) return null;
        var callers = new java.util.ArrayList<RequestableThread>();
        for (; worker != null; worker = worker.invocationParent) {
            if (worker.beginDebuggerPause()) callers.add(worker);
        }
        var closed = new java.util.concurrent.atomic.AtomicBoolean();
        return () -> {
            if (closed.compareAndSet(false, true)) for (var caller : callers) caller.endDebuggerPause();
        };
    }

    /** The business flag is published by abort before waking invocation-owned waiters. */
    protected final void notifyInvocationCancellation() {
        var worker = runningThread;
        if (worker != null) worker.notifyCancellation();
    }


    /**
     * Whether the HTTP session that runs a requestable keeps its inactivity delay instead of taking the one of
     * the front project. Only where the web Studio edits the projects (the Studio, or a server with its web
     * Studio enabled), where the session of a developer logged in to the administration also runs the
     * requestables they test: its delay is never lowered. Every other session, and every session of a server
     * without the web Studio, takes the delay of the front project.
     *
     * @param session the HTTP session that runs the requestable
     * @param projectTimeout the HTTP session timeout of the front project, in seconds
     */
    static boolean keepsHttpSessionTimeout(HttpSession session, int projectTimeout) {
        if (!Engine.isWebStudioAllowed() || !Engine.authenticatedSessionManager.isAuthenticated(session)) {
            return false;
        }
        int sessionTimeout = session.getMaxInactiveInterval();
        // zero or negative: the session never ends
        return sessionTimeout <= 0 || sessionTimeout > projectTimeout;
    }

    public class RequestableThread extends Thread {
		private final Log4jHelper.MdcSnapshot logContext = Log4jHelper.mdcSnapshot();
        // Keep the invocation's cancellation owner even while mutable cleanup fields are cleared.
        private final Context executionContext = context;
        private final String requestContextId = context.contextID;
        protected Throwable exception = null;
        protected Thread callingThread;
        // Written by the calling thread (timeout, abort), read by this thread before each step.
        public volatile boolean bContinue = true;
        /** The SQL connector whose connection was closed by the timeout of this thread. */
        public volatile Connector timedOutConnector = null;
        /** The last SQL connection opened by this thread. */
        public java.sql.Connection openedConnection = null;
		private RequestableThread inlineParent;
		private volatile long deadlineNanos = Long.MAX_VALUE;
        private volatile long debuggerPauseStarted;
        private int debuggerPauseDepth;
        private java.util.ArrayList<Runnable> cancellationWaiters;
        private long observedStreamProgress;
        private final RequestableThread invocationParent = currentExecution.get();
		private final com.twinsoft.convertigo.engine.debug.JavascriptDebugger.ParentLink debuggerParent = com.twinsoft.convertigo.engine.debug.JavascriptDebugger.captureParent();

        /** The requestable's existing deadline advances only while its worker is paused. */
        private long deadlineNanos() {
            long started = debuggerPauseStarted;
            return deadlineNanos == Long.MAX_VALUE ? Long.MAX_VALUE
                    : deadlineNanos + (started == 0 ? 0 : System.nanoTime() - started);
        }

        // Called under this worker's monitor, including before entering a debug pause.
        private void refreshStreamingDeadline() {
            if (debuggerPauseDepth != 0 || context == null || context.rowStreamProgress <= observedStreamProgress) return;
            observedStreamProgress = context.rowStreamProgress;
            if (deadlineNanos != Long.MAX_VALUE) deadlineNanos = System.nanoTime()
                    + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(
                            getResponseTimeout() * 1000L - Math.max(0, System.currentTimeMillis() - observedStreamProgress));
        }

        private synchronized boolean beginDebuggerPause() {
            // A pause never revives a deadline which expired before admission.
            if (System.nanoTime() >= deadlineNanos() || !ownerIsRunning() || executionContext.removalRequired()) return false;
            if (debuggerPauseDepth == 0) {
                // Account for the latest rows before freezing this worker's budget.
                refreshStreamingDeadline();
                debuggerPauseStarted = System.nanoTime();
            }
            debuggerPauseDepth++;
            notifyAll();
            return true;
        }

        private AutoCloseable onCancellation(Runnable wake) {
            synchronized (this) {
                if (cancellationWaiters == null) cancellationWaiters = new java.util.ArrayList<>();
                cancellationWaiters.add(wake);
            }
            if (!ownerIsRunning() || executionContext.removalRequired()) wake.run();
            var closed = new java.util.concurrent.atomic.AtomicBoolean();
            return () -> { if (closed.compareAndSet(false, true)) synchronized (this) { cancellationWaiters.remove(wake); } };
        }

        private void notifyCancellation() {
            java.util.List<Runnable> waiters;
            synchronized (this) { waiters = cancellationWaiters == null ? java.util.List.of() : java.util.List.copyOf(cancellationWaiters); }
            // Never invoke a transport listener under the requestable monitor.
            for (var wake : waiters) { try { wake.run(); } catch (RuntimeException ignored) { /* The bounded poll remains a fallback. */ } }
        }

        private synchronized void endDebuggerPause() {
            if (--debuggerPauseDepth == 0) {
                if (deadlineNanos != Long.MAX_VALUE) deadlineNanos += System.nanoTime() - debuggerPauseStarted;
                debuggerPauseStarted = 0;
            }
            notifyAll();
        }

		/** Includes cancellation of an enclosing request when this execution is inline. */
		public boolean isContinuing() {
			return bContinue && (inlineParent == null || inlineParent.ownerIsRunning());
		}

		private boolean ownerIsRunning() {
            if (completed || RequestableObject.this.runningThread != this) return false;
			return RequestableObject.this instanceof Sequence sequence ? sequence.isRunning() : isContinuing();
		}

        private long engineId;
        // Guarded by this thread's monitor: cancellation must let the worker unwind first.
        // completed: this worker no longer uses the requestable's execution references.
        private volatile boolean completed;
        // Set by a caller that returned before its cancelled worker ended, reset by a new execution.
        private boolean clearOnCompletion;
        
        public org.mozilla.javascript.Context javascriptContext = null;
        
        public RequestableThread() {
        	super();
        	callingThread = Thread.currentThread();
        	setName(callingThread.getName() + "/RequestableThread");
        	setDaemon(true);
        	setContextClassLoader(context.project.getProjectClassLoader());

        	engineId = Engine.startStopDate;
            if (!Engine.isStudioMode() && getResponseTimeout() > 0)
                deadlineNanos = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(getResponseTimeout());
        }

		@Override
        public void run() {
			try {
				logContext.install();
				runMarked();
			} finally {
				Log4jHelper.mdcClear();
				synchronized (this) {
					// A worker that failed before its final stage.
					if (!completed) releaseExecution();
				}
			}
		}

		/**
		 * Under this worker's monitor, once it no longer uses the requestable's execution references: its caller,
		 * still waiting or not returned yet, releases them; a caller that returned on cancellation left them to it.
		 */
		private void releaseExecution() {
			completed = true;
			if (clearOnCompletion && RequestableObject.this.runningThread == this) {
				clearExecutionReferences();
			}
			clearOnCompletion = false;
		}

		/** the requestable in the thread of its caller (native.inline_calls), the log context of the caller kept */
		void runInline() {
			if (context.nativeJson) inlineParent = currentExecution.get();
			runMarked();
		}

		/** the thread marked as running a native requestable or not, for the optimizations whose property is native */
		private void runMarked() {
			Boolean previous = com.twinsoft.convertigo.engine.util.NativeRunning.enter(context.nativeExecution || context.nativeJson);
			try {
				runWithMdc();
			} finally {
				com.twinsoft.convertigo.engine.util.NativeRunning.restore(previous);
			}
		}

		private void runWithMdc() {
			var previous = currentExecution.get();
			if (inlineParent != null) deadlineNanos = Math.min(deadlineNanos, inlineParent.deadlineNanos());
			currentExecution.set(this);
			try (var allocation = com.twinsoft.convertigo.engine.util.AllocationTrace.open("boundary", "worker", getQName())) {
				runWithDiagnostics();
			} finally {
				if (previous == null) currentExecution.remove(); else currentExecution.set(previous);
				inlineParent = null;
			}
		}

		private void runWithDiagnostics() {
			var timing = com.twinsoft.convertigo.engine.util.TimingTrace.open("worker", getQName());
        	context.statistics.stop(workerThreadCreationStatistic);
        	
			context.steps = new ArrayList<String>(8);
        	
			AutoCloseable javascriptDebug = null;
			// counted from the first handler to the last one: both may use the connection
			var sqlConnector = getParent() instanceof SqlConnector connector ? connector : null;
			if (sqlConnector != null) {
				sqlConnector.runningTransactions.incrementAndGet();
			}
			// kept here: the caller clears the context when it stops waiting for this thread
			var session = context.httpSession;
            try {
				// nothing more runs in a request that could not read its session
				HttpServletRequestTwsWrapper.throwIfSessionUnavailable(session);

				javascriptDebug = debuggerParent == null
						? com.twinsoft.convertigo.engine.debug.JavascriptDebugger.bind(context.httpServletRequest, getQName())
						: com.twinsoft.convertigo.engine.debug.JavascriptDebugger.bindChild(debuggerParent);
    			// Set HTTP session timeout using front project defined value
            	// - the front project is the project for which the session has been created at first request
            	// - the timeout is set before requestable execution in case of inner requestable calls
    			if (context.httpServletRequest != null) {
    				HttpServletRequest request = context.httpServletRequest;
    				if (request.getAttribute("convertigo.charset") == null) {
    					request.setAttribute("convertigo.charset", getEncodingCharSet());	
    				}
    				int maxInactiveInterval = request.getSession().getMaxInactiveInterval();
    				try {
    					Engine.logContext.debug("(RequestableObject) Http session : is new " + request.getSession().isNew());
    					Engine.logContext.debug("(RequestableObject) Http session : created at " + new Date(request.getSession().getCreationTime()));
    					Engine.logContext.debug("(RequestableObject) Http session : last accessed at " + new Date(request.getSession().getLastAccessedTime()));
    					if (request.getSession().getAttribute("convertigo.session.timeout") == null) {
    						int contextTimeout = context.project.getContextTimeout();
    						int httpSessionTimeout = context.project.getHttpSessionTimeout();
    						// Check with contextTimeout
    						if (httpSessionTimeout < contextTimeout) {
    							httpSessionTimeout = contextTimeout + 60;
    							Engine.logContext.warn("(RequestableObject) Http session : invalid timeout value for front project "+ context.projectName +"."
    									+ " Should be greater than context timeout !");
    						}
    						// Check for infinite timeout
    						if (httpSessionTimeout <= 0) {
    							httpSessionTimeout = maxInactiveInterval;
    							Engine.logContext.warn("(RequestableObject) Http session : invalid timeout value for front project "+ context.projectName +"."
    									+ " Infinite value not allowed !");
    						}
    						if (keepsHttpSessionTimeout(request.getSession(), httpSessionTimeout)) {
    							// "convertigo.session.timeout" stays unset on purpose: each run comes back here and asks again
    							Engine.logContext.debug("(RequestableObject) Http session : timeout kept to "+ maxInactiveInterval +"(s)"
    									+ " for the session of a developer, not lowered to "+ httpSessionTimeout +"(s) of front project "+ context.projectName);
    						} else {
    							request.getSession().setMaxInactiveInterval(httpSessionTimeout);
    							request.getSession().setAttribute("convertigo.session.timeout", httpSessionTimeout);
    							Engine.logContext.info("(RequestableObject) Http session : timeout set to "+ httpSessionTimeout +"(s)"
    									+ " on front project "+ context.projectName);
    						}
    					}
    				}
    				catch (Exception e) {
    					request.getSession().setAttribute("convertigo.session.timeout", maxInactiveInterval);
    					Engine.logContext.error("(RequestableObject) Unable to set HTTP session timeout. Default value will be used ("+maxInactiveInterval+"s)", e);
    				}
    			}
            	
            	// Creating scripting context
				if (requiresJavascriptScope()) {
					javascriptContext = org.mozilla.javascript.Context.enter();
					scope = newScope(javascriptContext, RequestableObject.this);
				}

        		Engine.logContext.debug("Preparing for requestable...");
            	prepareForRequestable(context, javascriptContext, scope);
            	
				if (!isContinuing())
        			return;

        		Engine.logContext.debug("Handling requestable started event...");
				handleRequestableEvent(RequestableObject.EVENT_REQUESTABLE_STARTED, javascriptContext);

            	if (hasToRunCore()) {
            		Engine.logContext.debug("runCore()");
            		runCore();
            	}

                if (!isContinuing()) {
                	return;
                }

                handleRequestableEvent(RequestableObject.EVENT_REQUESTABLE_XML_GENERATED, javascriptContext);
            } catch(Throwable e) {
            	// Try to find an exception cause thrown by a jException step
				Throwable jExceptionStepCause = e;
				while ((jExceptionStepCause = jExceptionStepCause.getCause()) != null) {
					if (jExceptionStepCause instanceof StepException) {
						break;
					}
				}	
            	if (jExceptionStepCause != null) {
            		Engine.logContext.info("An exception was thrown by a jException step: " + jExceptionStepCause.getMessage());
            	} else {
            		Engine.logContext.error("Exception thrown during requested object execution", e);
            	}
                exception = e;
            } finally {
				Engine.logContext.debug("(RequestableObject) Final stage for requested object thread");

				// the scripts catch every exception: without this, the request answers an error or a wrong value, not 503
				var unavailable = HttpServletRequestTwsWrapper.sessionFailure(session);
				if (unavailable != null) {
					exception = unavailable;
				}
				
				if (javascriptContext != null) {
					removeObjectsFromScope();
					org.mozilla.javascript.Context.exit();
					javascriptContext = null;
					scope = null;
				}
				
				if (javascriptDebug != null) {
					try { javascriptDebug.close(); } catch (Exception ignored) { /* No debugger data in logs. */ }
				}
				Engine.logContext.debug("(RequestableObject) End of requested object thread");
				if (sqlConnector != null) {
					sqlConnector.runningTransactions.decrementAndGet();
				}
				// Publish child-thread counters before waking the request's waiting thread.
				if (timing != null) timing.close();

                synchronized(this) {
                    // Before waking the caller: a repeated call must not find these references released
                    // by this worker once it has started its own execution.
                    releaseExecution();
                    // Use worker-owned state: the caller may already have cleared its fields.
                    if (bContinue) {
	    				Engine.logContext.debug("(RequestableObject) Notifying the calling thread '" + callingThread.getName() + "' because of normal request termination");
                        bContinue = false;
    					notify();
	    				Engine.logContext.debug("(RequestableObject) The calling thread has been notified!");
	            	} else {
                        Engine.logContext.warn("(RequestableObject) Requested object \"" + RequestableObject.this.getName() + "\" aborted because of session or requestable timeout on context " + requestContextId);
	    				Engine.logContext.debug("(RequestableObject) Requested object thread: nothing to notify");
	            	}
                }
            }
        }
    }

    @Override
	public void configure(Element element) throws Exception {
		super.configure(element);
		
		String version = element.getAttribute("version");
        
		if (version == null) {
			String s = XMLUtils.prettyPrintDOM(element);
			EngineException ee = new EngineException("Unable to find version number for the database object \"" + getName() + "\".\nXML data: " + s);
			throw ee;
		}

        try {
            NodeList childNodes = element.getElementsByTagName("wsdltype");
            int len = childNodes.getLength();
            if (len > 0) {
                Node childNode = childNodes.item(0);
                Node cdata = XMLUtils.findChildNode(childNode, Node.CDATA_SECTION_NODE);
                if (cdata != null) {
                    wsdlType = cdata.getNodeValue();
                    Engine.logBeans.trace("(Requestable) Requestable.configure() : wsdltype has been successfully set");
                } else {
                	Engine.logBeans.trace("(Requestable) Requestable.configure() : wsdltype is empty");
                }
            }
        } catch(Exception e) {
            throw new EngineException("Unable to configure the WSDL types of the requestable \"" + getName() + "\".", e);
        }
        
        try {
        	// Convert the publicMethod property to new semantic (accessibility)
            if (VersionUtils.compare(version, "6.1.2") < 0) {
				boolean publicMethod = (Boolean) XMLUtils.findPropertyValue(element, "publicMethod");
				if (publicMethod) {
					setAccessibility(Accessibility.Public);
				} else {
					setAccessibility(Accessibility.Hidden);
				}
				
                hasChanged = true;
                Engine.logBeans.warn("[RequestableObject] The object \"" + getName() + "\" has been updated to version 6.1.2; publicMethod=" + publicMethod + "; accessibility=" + accessibility);
            }
        } catch(Exception e) {
            throw new EngineException("Unable to migrate the accessibility for requestable \"" + getName() + "\".", e);
        }
        if (VersionUtils.compare(version, "4.6.0") < 0) {
			// Backup wsdlTypes to file
			try {
				backupWsdlTypes(element);
				if (!wsdlType.equals("")) {
					wsdlType = "";
					hasChanged = true;
					Engine.logBeans.warn("[RequestableObject] Successfully backup wsdlTypes for requestable \""+ getName() +"\" (v 4.6.0)");
				} else {
					Engine.logBeans.warn("[RequestableObject] Empty wsdlTypes for requestable \""+ getName() +"\", none backup done (v 4.6.0)");
				}
	    	} catch (Exception e) {
	    		Engine.logBeans.error("[RequestableObject] Could not backup wsdlTypes for requestable \""+ getName() +"\" (v 4.6.0)", e);
	    	}
        }
	}

	@Override
	public Element toXml(Document document) throws EngineException {
		Element element = super.toXml(document);
		
        // Storing the transaction WSDL type
        try {
            Element wsdlTypeElement = document.createElement("wsdltype");
            if (wsdlType != null) {
                CDATASection cDATASection = document.createCDATASection(wsdlType);
                wsdlTypeElement.appendChild(cDATASection);
                element.appendChild(wsdlTypeElement);
            }
        } catch(NullPointerException e) {
            // Silently ignore
        }  
        return element;
	}  
	
	@Override
	public List<DatabaseObject> getAllChildren() {	
		List<DatabaseObject> rep = super.getAllChildren();
		List<Sheet> sheets = getSheetsList();		
		
		for (Sheet sheet : sheets) {
			rep.add(sheet);
		}
		
		return rep;
	}
	
    public boolean getAddStatistics() {
		return addStatistics;
	}

	public void setAddStatistics(boolean addStatistics) {
		this.addStatistics = addStatistics;
	}

	private boolean authenticatedContextRequired = false;

	public boolean getAuthenticatedContextRequired() {
		return authenticatedContextRequired;
	}

	public void setAuthenticatedContextRequired(boolean authenticatedContextRequired) {
		this.authenticatedContextRequired = authenticatedContextRequired;
	}
		
	public void onCachedResponse() {
		
	}
	
	public String getDefaultStubFileName() {
		boolean isSequence = getParent().getName().equals(getProject().getName());
		String defaultName = (isSequence ? "" : getParentName() + ".") + getName();
		String defaultStubFileName = defaultName + "_default.xml";
		File stubsDir = new File(getProject().getDirPath() + "/stubs");
		// handle compatibility with older versions
		if (stubsDir.exists()) {
			File newDefaultStubFile = new File(stubsDir, defaultStubFileName);
			File oldDefaultStubFile = new File(stubsDir, defaultName + ".xml");
			if (oldDefaultStubFile.exists() && !newDefaultStubFile.exists()) {
				try {
					FileUtils.copyFile(oldDefaultStubFile, newDefaultStubFile);
				} catch (IOException e) {
					e.printStackTrace();
				}
			}
		}
		return defaultStubFileName;
	}
}
