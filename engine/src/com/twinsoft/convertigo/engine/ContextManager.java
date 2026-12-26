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

package com.twinsoft.convertigo.engine;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.SortedMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import org.apache.commons.lang3.tuple.Pair;
import org.apache.log4j.Level;
import org.redisson.api.RLock;
import org.redisson.api.RMapCache;
import org.redisson.api.RTopic;
import org.redisson.client.codec.StringCodec;

import com.twinsoft.convertigo.beans.connectors.JavelinConnector;
import com.twinsoft.convertigo.beans.connectors.SqlConnector;
import com.twinsoft.convertigo.beans.core.Connector;
import com.twinsoft.convertigo.beans.core.Pool;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.ScreenClass;
import com.twinsoft.convertigo.beans.core.Transaction;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.admin.logmanager.LogManager;
import com.twinsoft.convertigo.engine.enums.SessionAttribute;
import com.twinsoft.convertigo.engine.events.PropertyChangeEvent;
import com.twinsoft.convertigo.engine.events.PropertyChangeEventListener;
import com.twinsoft.convertigo.engine.requesters.DefaultRequester;
import com.twinsoft.convertigo.engine.requesters.HttpSessionListener;
import com.twinsoft.convertigo.engine.requesters.PoolRequester;
import com.twinsoft.convertigo.engine.requesters.Requester;
import com.twinsoft.convertigo.engine.sessions.ContextStore;
import com.twinsoft.convertigo.engine.sessions.ConvertigoHttpSessionManager;
import com.twinsoft.convertigo.engine.sessions.InstancePins;
import com.twinsoft.convertigo.engine.sessions.RedisClients;
import com.twinsoft.convertigo.engine.sessions.RedisContextStore;
import com.twinsoft.convertigo.engine.sessions.RedisHealth;
import com.twinsoft.convertigo.engine.sessions.RequestScopedHttpSession;
import com.twinsoft.convertigo.engine.sessions.SessionStoreMode;
import com.twinsoft.convertigo.engine.sessions.SessionStoreUnavailableException;
import com.twinsoft.convertigo.engine.sessions.StoreIgnore;
import com.twinsoft.convertigo.engine.util.FileUtils;
import com.twinsoft.convertigo.engine.util.GenericUtils;
import com.twinsoft.convertigo.engine.util.InstanceIdentity;
import com.twinsoft.tas.Key;
import com.twinsoft.tas.KeyManager;
import com.twinsoft.twinj.iJavelin;
import com.twinsoft.util.DevicePool;

public class ContextManager extends AbstractRunnableManager {
	private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

	private class MyPropertyChangeEventListener implements PropertyChangeEventListener{
		public void onEvent(PropertyChangeEvent event) {
			if (event.getKey() == PropertyName.POOL_MANAGER_TIMEOUT) {
				loadParameters();
			}
			// session store changes reach onSessionStoreChanged() from ConvertigoHttpSessionManager, once applied
		}
	};
	private MyPropertyChangeEventListener myPropertyChangeEventListener;

	public static final String POOL_CONTEXT_ID_PREFIX = "/";
	public static final String STUDIO_CONTEXT_PREFIX = "studio_";
	public static final String CONTEXT_TYPE_UNKNOWN		= "";
	public static final String CONTEXT_TYPE_TRANSACTION	= "C";
	public static final String CONTEXT_TYPE_SEQUENCE 	= "S";
	public static final String CONTAINER_CONTEXT_PREFIX = "Container-";
	private static final String REQUEST_CONTEXT_CACHE_ATTRIBUTE = ContextManager.class.getName() + ".requestContextCache";
	private static final String REDIS_CONTEXT_LOCK_PREFIX = "lock:context:";
	private static final String REDIS_CONTEXT_ABORT_TOPIC = "topic:context:abort";
	private static final String REDIS_CONTEXT_REMOVE_ALL_TOPIC = "topic:context:remove-all";
	private static final String REDIS_CONTEXT_INFLIGHT_KEY = "inflight:contexts";
	private static final String LOCAL_INSTANCE_ID = InstanceIdentity.getLocalInstanceId();
	/** at the stop of the Studio, the longest wait for the running requests to release their contexts */
	private static final long STUDIO_STOP_CONTEXTS_WAIT_MILLIS = 5000L;


	private Map<String, Context> contexts;
	private int currentContextNum;

	private Map<String, DevicePool> devicePools;
	private long manage_poll_timeout = -1;

	private ContextStore contextStore;

	/** Store access for SiteClipper's read-only context path. */
	public ContextStore siteClipperContextStore() {
		return contextStore;
	}

	public int siteClipperStoreTtlSeconds(Context context) {
		return storeTtlSeconds(context);
	}
	private final Object contextCreationMutex = new Object();
	private final ConcurrentHashMap<String, ContextLockEntry> contextLocks = new ConcurrentHashMap<>();
	/** Shared by the changes of the context store, exclusive for the release of the locks at the stop. */
	private final ReentrantReadWriteLock storeWrites = new ReentrantReadWriteLock();
	private boolean locksReleased;
	private static final int STOP_WAIT_SECONDS = 5;
	private transient RTopic abortTopic;
	private transient int abortTopicListenerId = -1;
	private transient RTopic removeAllTopic;
	private transient int removeAllTopicListenerId = -1;
	private transient RMapCache<String, String> inflightContexts;

	private static final class ContextLockEntry {
		final ReentrantLock lock = new ReentrantLock();
		final AtomicInteger refs = new AtomicInteger();
		/** The last lock taken in Redis for this context, and its thread. */
		volatile RLock redisLock;
		volatile long redisLockThread;

		void lockedInRedis(RLock redisLock) {
			redisLockThread = Thread.currentThread().getId();
			this.redisLock = redisLock;
		}
	}

	private record RetainedContextLock(ContextLockEntry entry, boolean firstReference) {
	}

	// Keep the reference count update atomic with the map update so one contextID
	// cannot briefly get two different lock entries under concurrent acquire/release.
	private RetainedContextLock retainContextLock(String contextID) {
		RetainedContextLock[] retained = new RetainedContextLock[1];
		contextLocks.compute(contextID, (key, entry) -> {
			if (entry == null) {
				entry = new ContextLockEntry();
			}
			boolean firstReference = entry.refs.incrementAndGet() == 1;
			retained[0] = new RetainedContextLock(entry, firstReference);
			return entry;
		});
		return retained[0];
	}

	private boolean releaseContextLock(String contextID, ContextLockEntry entry) {
		boolean[] lastReference = new boolean[1];
		contextLocks.computeIfPresent(contextID, (key, currentEntry) -> {
			if (currentEntry != entry) {
				return currentEntry;
			}
			int refs = currentEntry.refs.decrementAndGet();
			if (refs <= 0) {
				lastReference[0] = true;
				return null;
			}
			return currentEntry;
		});
		return lastReference[0];
	}

	public static boolean isContainerContextName(String name) {
		return name != null && name.startsWith(CONTAINER_CONTEXT_PREFIX);
	}

	public static boolean isContainerContextId(String contextId) {
		if (contextId == null || contextId.isBlank()) {
			return false;
		}
		int idx = contextId.indexOf('_');
		if (idx < 0 || idx + 1 >= contextId.length()) {
			return false;
		}
		return isContainerContextName(contextId.substring(idx + 1));
	}

	/** Context of a request-scoped (stateless) session: it lives in this JVM for one request only. */
	public static boolean isRequestScopedContextId(String contextId) {
		return RequestScopedHttpSession.isRequestScopedId(contextId);
	}

	/**
	 * Contexts that are never read, locked or written in the shared session store. Each instance has its own contexts of a
	 * pool, with their open connections, under the same ids as the ones of the other instances.
	 */
	public static boolean isLocalOnlyContextId(String contextId) {
		return isContainerContextId(contextId) || isRequestScopedContextId(contextId) || isPoolContextId(contextId);
	}

	private static boolean isPoolContextId(String contextId) {
		return contextId != null && contextId.startsWith(POOL_CONTEXT_ID_PREFIX);
	}

	private static boolean isSharedSessionId(String sessionID) {
		return ConvertigoHttpSessionManager.isRedisMode() && !RequestScopedHttpSession.isRequestScopedId(sessionID);
	}

	// The contexts used by a request, kept in this JVM until its end: true once the context was saved before its lock was
	// released, and not used again by the request since
	private static Map<String, Boolean> requestContextCache(HttpServletRequest request) {
		if (request == null) {
			return null;
		}
		Object value = request.getAttribute(REQUEST_CONTEXT_CACHE_ATTRIBUTE);
		if (value instanceof Map) {
			return GenericUtils.cast(value);
		}
		return null;
	}

	public static void initRequestContextCache(HttpServletRequest request) {
		if (request == null) {
			return;
		}
		if (requestContextCache(request) == null) {
			request.setAttribute(REQUEST_CONTEXT_CACHE_ATTRIBUTE, new ConcurrentHashMap<String, Boolean>());
		}
	}

	public static boolean isRequestContextCacheActive(HttpServletRequest request) {
		return requestContextCache(request) != null;
	}

	/**
	 * Registers a context whose lock the request has just taken. True if the request holds it since an earlier
	 * registration: no need to read it again from the store. False the first time, and after its lock was released
	 * (another request, here or on another instance, may have changed it meanwhile).
	 */
	public static boolean registerRequestContext(HttpServletRequest request, Context context) {
		if (request == null || context == null || isContainerContextName(context.name)
				|| isRequestScopedContextId(context.contextID)) {
			return false;
		}
		var cache = requestContextCache(request);
		if (cache == null) {
			return false;
		}
		return Boolean.FALSE.equals(cache.put(context.contextID, Boolean.FALSE));
	}

	/** The request gives up a context it registered, removed meanwhile: the next one of this id is read from the store. */
	public static void unregisterRequestContext(HttpServletRequest request, Context context) {
		var cache = requestContextCache(request);
		if (cache != null) {
			cache.remove(context.contextID);
		}
	}

	/**
	 * Redis: saves a context of the request before its lock is released, so that the next request of the context, here
	 * or on another instance, finds what this one changed. The end of the request then only evicts it.
	 */
	public void saveBeforeUnlock(HttpServletRequest request, Context context) {
		if (context == null || context.isDestroying || contextStore == null || isContainerContextName(context.name)
				|| isLocalOnlyContextId(context.contextID)) {
			return;
		}
		store(context, storeTtlSeconds(context));
		var cache = requestContextCache(request);
		if (cache != null) {
			cache.replace(context.contextID, Boolean.TRUE);
		}
	}

	/**
	 * The end of the request removes this context, once its response is sent: the request that waits for its lock, here or
	 * on another instance, runs in a new context instead of losing its values with this one.
	 */
	public void detach(Context context) {
		context.requireRemoval(true);
		context.detached = new ReentrantLock();
		var loaded = contexts;
		if (loaded != null) { // null once the engine is stopped
			loaded.remove(context.contextID, context);
		}
		deleteFromStore(context.contextID);
	}

	/** True when only the end of its last request still uses this context. */
	public boolean isDetached(Context context) {
		return context.detached != null;
	}

	/**
	 * True when the current thread holds the lock of this context once: releasing it lets another request take the
	 * context.
	 */
	public boolean isLastHoldOfContextLock(String contextID) {
		var entry = contextID == null ? null : contextLocks.get(contextID);
		return entry == null || entry.lock.getHoldCount() <= 1;
	}

	/**
	 * Redis: the context of the request that runs is the one this manager holds for its id. The previous request of the
	 * context, which this one waited for, evicted it at its end; it must be found to be aborted, and by the requests that
	 * this one runs in its own context.
	 */
	public void holdRunningContext(Context context) {
		if (contextStore != null && !isLocalOnlyContextId(context.contextID)) {
			contexts.put(context.contextID, context);
		}
	}

	public static void flushRequestContextCache(HttpServletRequest request) {
		var cache = requestContextCache(request);
		if (cache == null || cache.isEmpty()) {
			return;
		}
		try {
			var manager = Engine.theApp != null ? Engine.theApp.contextManager : null;
			if (manager == null) {
				return;
			}
			for (var entry : cache.entrySet()) {
				String contextId = entry.getKey();
				if (contextId == null || contextId.isBlank()) {
					continue;
				}
				Context ctx = manager.get(contextId);
				if (ctx == null || isContainerContextName(ctx.name) || isRequestScopedContextId(ctx.contextID)) {
					continue;
				}
				// Without its lock, a context is never saved here: what the store holds may already be newer, from the
				// request that took the lock after this one. One that this request did not save is left as it is: it is
				// to be removed, or is the copy of another request, made since this one released its own.
				if (ctx.isDestroying || !Boolean.TRUE.equals(entry.getValue())) {
					continue;
				}
				if (ctx.httpSession != null) {
					// in use by another request of the context, which evicts it: it must keep finding it meanwhile
					continue;
				}
				// another request that holds the context or waits for it takes it over, with its SQL connection
				manager.ifNotLockedHere(contextId, () -> {
					manager.releaseSqlConnections(ctx);
					manager.evictFromCache(ctx, false);
				});
			}
		} finally {
			try {
				request.removeAttribute(REQUEST_CONTEXT_CACHE_ATTRIBUTE);
			} catch (Exception ignore) {
			}
		}
	}

	/**
	 * Gives back the SQL connections of a context that the end of its request evicts: they would stay open until a garbage
	 * collection. A transaction that still runs or is left open keeps its connection.
	 */
	private void releaseSqlConnections(Context context) {
		if (context.isAsync) {
			return;
		}
		for (var connector : context.getOpenedConnectors()) {
			if (connector instanceof SqlConnector sqlConnector && !sqlConnector.isOriginal()) {
				var closer = sqlConnector.detachConnection();
				if (closer != null) {
					Engine.execute(closer::clean);
				}
			}
		}
	}

	public void init() throws EngineException {
		Engine.logContextManager.info("ContextManager initialization...");

		try {
			contexts = new ConcurrentHashMap<String, Context>();
			currentContextNum = 0;
			if (ConvertigoHttpSessionManager.isRedisMode()) {
				reconfigureRedisRuntime(SessionStoreMode.redis);
			}

			devicePools = new HashMap<String, DevicePool>();
			Engine.theApp.eventManager.addListener(myPropertyChangeEventListener = new MyPropertyChangeEventListener(), PropertyChangeEventListener.class);

			loadParameters();
		} finally {
			Engine.logContextManager.debug("End of initialization");
		}
	}

	@Override
	public void destroy() throws EngineException {
		Engine.logContextManager.info("Destroying ContextManager...");

		super.destroy();
		shutdownAbortListener();
		shutdownRemoveAllListener();
		shutdownInflightIndex();

		if (contextStore != null) {
			try {
				contextStore.shutdown();
			} catch (Exception e) {
				Engine.logContextManager.warn("Failed to shutdown context store", e);
			}
		}

		// remove all contexts
		removeContextsOfThisInstance();
		contexts = null;

		// remove all devicePools
		removeDevicePools();
		devicePools = null;

		Engine.theApp.eventManager.removeListener(myPropertyChangeEventListener, PropertyChangeEventListener.class);
	}

	private void initInflightIndex() {
		try {
			var cfg = RedisClients.getConfiguration();
			String key = cfg.getContextKeyPrefix() + REDIS_CONTEXT_INFLIGHT_KEY;
			inflightContexts = RedisClients.getClient().getMapCache(key, StringCodec.INSTANCE);
			Engine.logContextManager.info("(ContextManager) Using Redis inflight index: " + key);
		} catch (Exception e) {
			Engine.logContextManager.warn("(ContextManager) Failed to initialize inflight index", e);
		}
	}

	/**
	 * Called by ConvertigoHttpSessionManager when the effective session store changes: configuration change, or
	 * Redis reachable after a startup spent waiting for it.
	 */
	public void onSessionStoreChanged() {
		reconfigureRedisRuntime(ConvertigoHttpSessionManager.isRedisMode() ? SessionStoreMode.redis : SessionStoreMode.tomcat);
	}

	private synchronized void reconfigureRedisRuntime(SessionStoreMode targetMode) {
		shutdownAbortListener();
		shutdownRemoveAllListener();
		shutdownInflightIndex();
		if (contextStore != null) {
			try {
				contextStore.shutdown();
			} catch (Exception e) {
				Engine.logContextManager.warn("(ContextManager) Failed to shutdown previous context store", e);
			} finally {
				contextStore = null;
			}
		}
		if (targetMode != SessionStoreMode.redis) {
			return;
		}
		contextStore = new RedisContextStore(RedisClients.getConfiguration());
		RedisClients.beforeShutdown(this::releaseRedisLocks);
		Engine.logContextManager.info("(ContextManager) Using Redis context store");
		initAbortListener();
		initRemoveAllListener();
		initInflightIndex();
	}

	private void shutdownInflightIndex() {
		inflightContexts = null;
	}

	private RMapCache<String, String> inflightContexts() {
		if (inflightContexts != null) {
			return inflightContexts;
		}
		if (!ConvertigoHttpSessionManager.isRedisMode()) {
			return null;
		}
		try {
			var cfg = RedisClients.getConfiguration();
			String key = cfg.getContextKeyPrefix() + REDIS_CONTEXT_INFLIGHT_KEY;
			inflightContexts = RedisClients.getClient().getMapCache(key, StringCodec.INSTANCE);
			return inflightContexts;
		} catch (Exception e) {
			return null;
		}
	}

	private int resolveInflightTtlSeconds(Context ctx) {
		int ttl = 1800;
		int sessionTtl = 0;
		int projectTtl = 0;
		try {
			if (ctx != null && ctx.httpSession != null) {
				sessionTtl = ctx.httpSession.getMaxInactiveInterval();
			}
		} catch (Exception ignore) {
		}
		try {
			if (ctx != null) {
				if (ctx.project != null) {
					projectTtl = ctx.project.getContextTimeout();
				} else if (ctx.projectName != null && Engine.theApp != null && Engine.theApp.databaseObjectsManager != null) {
					var project = Engine.theApp.databaseObjectsManager.getProjectByName(ctx.projectName);
					if (project != null) {
						projectTtl = project.getContextTimeout();
					}
				}
			}
		} catch (Exception ignore) {
		}
		if (sessionTtl > 0) {
			ttl = Math.max(ttl, sessionTtl);
		}
		if (projectTtl > 0) {
			ttl = Math.max(ttl, projectTtl);
		}
		ttl = Math.max(ttl, 60);
		return ttl + 60;
	}

	private static java.util.Map<String, Object> buildInflightSnapshot(Context ctx, String contextID) {
		var snapshot = new java.util.HashMap<String, Object>(16);
		snapshot.put("contextID", contextID);
		if (ctx == null) {
			snapshot.put("lastAccessTime", System.currentTimeMillis());
			return snapshot;
		}
		snapshot.put("name", ctx.name);
		snapshot.put("creationTime", ctx.creationTime);
		snapshot.put("lastAccessTime", ctx.lastAccessTime);
		snapshot.put("__meta:projectName", ctx.projectName);
		snapshot.put("__meta:connectorName", ctx.connectorName);
		snapshot.put("__meta:remoteHost", ctx.remoteHost);
		snapshot.put("__meta:remoteAddr", ctx.remoteAddr);
		snapshot.put("__meta:userAgent", ctx.userAgent);
		snapshot.put("__meta:waitingRequests", Math.max(1, ctx.waitingRequests + 1));
		String requested = ctx.transactionName != null ? ctx.transactionName : ctx.sequenceName;
		snapshot.put("__meta:requested", requested);
		return snapshot;
	}

	private void markInflight(String contextID) {
		if (!ConvertigoHttpSessionManager.isRedisMode() || contextID == null || contextID.isBlank()) {
			return;
		}
		var map = inflightContexts();
		if (map == null) {
			return;
		}
		try {
			Context ctx = contexts != null ? contexts.get(contextID) : null;
			int ttlSeconds = resolveInflightTtlSeconds(ctx);
			var snapshot = buildInflightSnapshot(ctx, contextID);
			String json = JSON.writeValueAsString(snapshot);
			map.fastPut(contextID, json, ttlSeconds, TimeUnit.SECONDS);
		} catch (Exception e) {
			Engine.logContextManager.debug("(ContextManager) Failed to mark inflight context " + contextID, e);
		}
	}

	private void unmarkInflight(String contextID) {
		if (!ConvertigoHttpSessionManager.isRedisMode() || contextID == null || contextID.isBlank()) {
			return;
		}
		var map = inflightContexts();
		if (map == null) {
			return;
		}
		try {
			map.fastRemove(contextID);
		} catch (Exception e) {
			Engine.logContextManager.debug("(ContextManager) Failed to unmark inflight context " + contextID, e);
		}
	}

	private void initAbortListener() {
		try {
			var cfg = RedisClients.getConfiguration();
			String topicKey = cfg.getContextKeyPrefix() + REDIS_CONTEXT_ABORT_TOPIC;
			abortTopic = RedisClients.getClient().getTopic(topicKey, StringCodec.INSTANCE);
			abortTopicListenerId = abortTopic.addListener(String.class, (channel, contextID) -> {
				handleAbortRequest(contextID);
			});
			Engine.logContextManager.info("(ContextManager) Listening Redis context abort topic: " + topicKey);
		} catch (Exception e) {
			Engine.logContextManager.warn("(ContextManager) Failed to subscribe Redis abort topic", e);
		}
	}

	private void shutdownAbortListener() {
		try {
			if (abortTopic != null && abortTopicListenerId != -1) {
				abortTopic.removeListener(abortTopicListenerId);
			}
		} catch (Exception ignore) {
		} finally {
			abortTopic = null;
			abortTopicListenerId = -1;
		}
	}

	private void initRemoveAllListener() {
		try {
			var cfg = RedisClients.getConfiguration();
			String topicKey = cfg.getContextKeyPrefix() + REDIS_CONTEXT_REMOVE_ALL_TOPIC;
			removeAllTopic = RedisClients.getClient().getTopic(topicKey, StringCodec.INSTANCE);
			removeAllTopicListenerId = removeAllTopic.addListener(String.class, (channel, instanceId) -> {
				handleRemoveAllRequest(instanceId);
			});
			Engine.logContextManager.info("(ContextManager) Listening Redis context remove-all topic: " + topicKey);
		} catch (Exception e) {
			Engine.logContextManager.warn("(ContextManager) Failed to subscribe Redis remove-all topic", e);
		}
	}

	private void shutdownRemoveAllListener() {
		try {
			if (removeAllTopic != null && removeAllTopicListenerId != -1) {
				removeAllTopic.removeListener(removeAllTopicListenerId);
			}
		} catch (Exception ignore) {
		} finally {
			removeAllTopic = null;
			removeAllTopicListenerId = -1;
		}
	}

	private void handleAbortRequest(String contextID) {
		if (contextID == null || contextID.isBlank() || contexts == null) {
			return;
		}
		Context ctx = contexts.get(contextID);
		if (ctx == null) {
			return;
		}
		try {
			ctx.requireRemoval(true);
			ctx.abortRequestable();
			Engine.logContextManager.info("(ContextManager) Abort requested for context " + contextID);
		} catch (Exception e) {
			Engine.logContextManager.warn("(ContextManager) Failed to abort context " + contextID, e);
		}
	}

	private void handleRemoveAllRequest(String instanceId) {
		if (contexts == null) {
			return;
		}
		if (instanceId != null && instanceId.equals(LOCAL_INSTANCE_ID)) {
			return;
		}
		abortAndRemoveLocalContextsBestEffort();
	}

	public boolean requestAbort(String contextID) {
		if (contextID == null || contextID.isBlank() || contexts == null) {
			return false;
		}
		if (contexts.containsKey(contextID)) {
			handleAbortRequest(contextID);
			return true;
		}
		if (ConvertigoHttpSessionManager.isRedisMode() && !isRequestScopedContextId(contextID)) {
			try {
				if (abortTopic == null) {
					var cfg = RedisClients.getConfiguration();
					String topicKey = cfg.getContextKeyPrefix() + REDIS_CONTEXT_ABORT_TOPIC;
					abortTopic = RedisClients.getClient().getTopic(topicKey, StringCodec.INSTANCE);
				}
				abortTopic.publish(contextID);
				return true;
			} catch (Exception e) {
				Engine.logContextManager.warn("(ContextManager) Failed to publish abort for context " + contextID, e);
			}
		}
		return false;
	}

	/**
	 * The stored contexts of a session, from the index of the session; for the contexts of a pool, the live stored
	 * contexts of the pool.
	 */
	private Set<String> storedContextIds(String sessionID, String prefix) {
		var store = contextStore;
		if (store == null) {
			return Set.of();
		}
		try {
			if (sessionID.startsWith(POOL_CONTEXT_ID_PREFIX)) {
				var contextIds = new HashSet<String>();
				for (String cid : store.readLiveContextIds()) {
					if (cid != null && cid.startsWith(prefix)) {
						contextIds.add(cid);
					}
				}
				return contextIds;
			}
			return store.readSessionContextIds(sessionID);
		} catch (Exception e) {
			Engine.logContextManager.debug("(ContextManager) Failed to read the stored contexts of " + sessionID, e);
			return Set.of();
		}
	}

	public boolean requestAbortAll(String sessionID) {
		if (sessionID == null || sessionID.isBlank() || contexts == null) {
			return false;
		}
		String prefix = sessionID.startsWith(POOL_CONTEXT_ID_PREFIX) ? sessionID : sessionID + "_";
		var contextIds = new java.util.HashSet<String>();

		if (!sessionID.startsWith(POOL_CONTEXT_ID_PREFIX)) {
			contextIds.add(sessionID + "_default");
		}

		try {
			for (String cid : contexts.keySet()) {
				if (cid != null && cid.startsWith(prefix)) {
					contextIds.add(cid);
				}
			}
		} catch (Exception ignore) {
			// ignore
		}

		if (isSharedSessionId(sessionID)) {
			contextIds.addAll(storedContextIds(sessionID, prefix));
			try {
				var inflight = inflightContexts();
				if (inflight != null) {
					for (String cid : inflight.readAllKeySet()) {
						if (cid != null && cid.startsWith(prefix)) {
							contextIds.add(cid);
						}
					}
				}
			} catch (Exception ignore) {
				// ignore
			}
		}

		if (contextIds.isEmpty()) {
			return true;
		}

		boolean ok = true;
		var sorted = new java.util.ArrayList<String>(contextIds);
		java.util.Collections.sort(sorted);
		for (String cid : sorted) {
			ok = requestAbort(cid) && ok;
		}
		return ok;
	}

	public boolean requestAbortAllContexts() {
		if (!ConvertigoHttpSessionManager.isRedisMode()) {
			return false;
		}
		try {
			if (removeAllTopic == null) {
				var cfg = RedisClients.getConfiguration();
				String topicKey = cfg.getContextKeyPrefix() + REDIS_CONTEXT_REMOVE_ALL_TOPIC;
				removeAllTopic = RedisClients.getClient().getTopic(topicKey, StringCodec.INSTANCE);
			}
			removeAllTopic.publish(LOCAL_INSTANCE_ID);
			return true;
		} catch (Exception e) {
			Engine.logContextManager.warn("(ContextManager) Failed to publish remove-all contexts command", e);
			return false;
		}
	}

	public void removeAllClusterWide() {
		if (ConvertigoHttpSessionManager.isRedisMode()) {
			requestAbortAllContexts();
		}
		removeAll();
	}

	private void abortAndRemoveLocalContextsBestEffort() {
		if (contexts == null) {
			return;
		}
		var contextIds = new ArrayList<String>(contexts.keySet());
		Collections.sort(contextIds);
		for (String contextID : contextIds) {
			if (contextID == null || contextID.isBlank()) {
				continue;
			}
			handleAbortRequest(contextID);
			tryRemove(contextID, 0L);
		}
	}

	private void loadParameters() {
		try {
			manage_poll_timeout = -1;
			manage_poll_timeout = Integer.parseInt(EnginePropertiesManager.getProperty(PropertyName.POOL_MANAGER_TIMEOUT));
			manage_poll_timeout = manage_poll_timeout <=0 ? -1 : manage_poll_timeout * 1000;
		} catch (Exception e) {}
	}

	private static final AutoCloseable NOOP_LOCK = () -> {
	};

	/** Only the release ends the renewal of the lock: asked too if Redis does not answer, the lock then expires by itself. */
	private static void releaseRedisLock(RLock redisLock) {
		if (redisLock == null) {
			return;
		}
		boolean held = true;
		try {
			held = redisLock.isHeldByCurrentThread();
		} catch (Exception e) {
			Engine.logContextManager.debug("(ContextManager) Redis does not answer at the release of the lock of a context", e);
		}
		if (held) {
			redisLock.unlock();
		}
	}

	/** Every change of the context store goes through here: none is written once the locks are released for the stop. */
	private void writeStore(Consumer<ContextStore> write) {
		storeWrites.readLock().lock();
		try {
			if (!locksReleased) {
				write.accept(contextStore);
			}
		} finally {
			storeWrites.readLock().unlock();
		}
	}

	/**
	 * At the stop of the JVM: the requests still running stop with it, and nobody would release the locks of their
	 * contexts, that the next requests, on the other instances, would wait for until they expire. What these requests
	 * would still write is given up, it would replace what the next ones do.
	 */
	public void releaseRedisLocks() {
		try {
			if (!storeWrites.writeLock().tryLock(STOP_WAIT_SECONDS, TimeUnit.SECONDS)) {
				// a context is still being written: the locks will expire
				return;
			}
			try {
				locksReleased = true;
			} finally {
				storeWrites.writeLock().unlock();
			}
			long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(STOP_WAIT_SECONDS);
			for (var entry : contextLocks.values()) {
				var redisLock = entry.redisLock;
				while (redisLock != null && System.nanoTime() < end && redisLock.isHeldByThread(entry.redisLockThread)) {
					try {
						redisLock.unlockAsync(entry.redisLockThread).toCompletableFuture().get(1, TimeUnit.SECONDS);
					} catch (IllegalMonitorStateException | ExecutionException e) {
						if (!(e instanceof IllegalMonitorStateException || e.getCause() instanceof IllegalMonitorStateException)) {
							throw e;
						}
						// its request released it meanwhile
					}
				}
			}
		} catch (Exception e) {
			Engine.logContextManager.debug("(ContextManager) Failed to release the locks of the contexts, they will expire", e);
		}
	}

	public AutoCloseable lockContext(Context context) {
		if (context == null) {
			return lockContext((String) null);
		}
		var detached = context.detached;
		if (detached != null) {
			detached.lock();
			return detached::unlock;
		}
		return lockContext(context.contextID, isContainerContextName(context.name));
	}

	public AutoCloseable lockContext(String contextID) {
		if (contextID == null || contextID.isBlank()) {
			return NOOP_LOCK;
		}
		boolean isContainer = isContainerContextId(contextID);
		var existing = contexts.get(contextID);
		if (existing != null && isContainerContextName(existing.name)) {
			isContainer = true;
		}
		return lockContext(contextID, isContainer);
	}

	private AutoCloseable lockContext(String contextID, boolean containerContext) {
		if (contextID == null || contextID.isBlank()) {
			return NOOP_LOCK;
		}
		// request-scoped contexts, like container ones, only exist in this JVM for the current request, and the contexts of
		// a pool only in this JVM
		final boolean isContainer = containerContext || isRequestScopedContextId(contextID) || isPoolContextId(contextID);

		var retained = retainContextLock(contextID);
		var entry = retained.entry();
		entry.lock.lock();

		RLock redisLock = null;
		if (ConvertigoHttpSessionManager.isRedisMode() && !isContainer) {
			try {
				var cfg = RedisClients.getConfiguration();
				String lockKey = cfg.getContextKeyPrefix() + REDIS_CONTEXT_LOCK_PREFIX + contextID;
				redisLock = RedisClients.getClient().getLock(lockKey);
				redisLock.lock();
				entry.lockedInRedis(redisLock);
			} catch (Exception e) {
				if (RedisHealth.isNotAnswering(e)) {
					entry.lock.unlock();
					releaseContextLock(contextID, entry);
					throw new SessionStoreUnavailableException("Failed to acquire Redis lock for context " + contextID, e);
				}
				Engine.logContextManager.warn("(ContextManager) Failed to acquire Redis lock for context " + contextID
						+ ", continuing with local lock only", e);
			}
		}

		if (retained.firstReference() && !isContainer) {
			markInflight(contextID);
		}

		final RLock finalRedisLock = redisLock;
		return () -> {
			try {
				releaseRedisLock(finalRedisLock);
			} catch (Exception ignore) {
			} finally {
				try {
					entry.lock.unlock();
				} catch (Exception ignore) {
				}
				try {
					if (releaseContextLock(contextID, entry)) {
						if (!isContainer) {
							unmarkInflight(contextID);
						}
					}
				} catch (Exception ignore) {
				}
			}
		};
	}

	public AutoCloseable tryLockContext(Context context, long timeoutMillis) {
		if (context == null) {
			return tryLockContext((String) null, timeoutMillis);
		}
		if (context.detached != null) {
			// no other request holds it
			return lockContext(context);
		}
		return tryLockContext(context.contextID, timeoutMillis, isContainerContextName(context.name));
	}

	public AutoCloseable tryLockContext(String contextID, long timeoutMillis) {
		if (contextID == null || contextID.isBlank()) {
			return NOOP_LOCK;
		}
		boolean isContainer = isContainerContextId(contextID);
		var existing = contexts.get(contextID);
		if (existing != null && isContainerContextName(existing.name)) {
			isContainer = true;
		}
		return tryLockContext(contextID, timeoutMillis, isContainer);
	}

	private AutoCloseable tryLockContext(String contextID, long timeoutMillis, boolean containerContext) {
		if (contextID == null || contextID.isBlank()) {
			return NOOP_LOCK;
		}
		// request-scoped contexts, like container ones, only exist in this JVM for the current request, and the contexts of
		// a pool only in this JVM
		final boolean isContainer = containerContext || isRequestScopedContextId(contextID) || isPoolContextId(contextID);

		var retained = retainContextLock(contextID);
		var entry = retained.entry();

		boolean localLocked = false;
		try {
			if (timeoutMillis <= 0) {
				localLocked = entry.lock.tryLock();
			} else {
				localLocked = entry.lock.tryLock(timeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			localLocked = false;
		}
		if (!localLocked) {
			try {
				releaseContextLock(contextID, entry);
			} catch (Exception ignore) {
			}
			return null;
		}

		RLock redisLock = null;
		if (ConvertigoHttpSessionManager.isRedisMode() && !isContainer) {
			try {
				var cfg = RedisClients.getConfiguration();
				String lockKey = cfg.getContextKeyPrefix() + REDIS_CONTEXT_LOCK_PREFIX + contextID;
				redisLock = RedisClients.getClient().getLock(lockKey);
				boolean ok;
				if (timeoutMillis <= 0) {
					ok = redisLock.tryLock();
				} else {
					ok = redisLock.tryLock(timeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS);
				}
				if (!ok) {
					entry.lock.unlock();
					try {
						releaseContextLock(contextID, entry);
					} catch (Exception ignore) {
					}
					return null;
				}
				entry.lockedInRedis(redisLock);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				try {
					entry.lock.unlock();
				} catch (Exception ignore) {
				}
				try {
					releaseContextLock(contextID, entry);
				} catch (Exception ignore) {
				}
				return null;
			} catch (Exception e) {
				Engine.logContextManager.warn("(ContextManager) Failed to acquire Redis lock for context " + contextID, e);
				try {
					entry.lock.unlock();
				} catch (Exception ignore) {
				}
				try {
					releaseContextLock(contextID, entry);
				} catch (Exception ignore) {
				}
				return null;
			}
		}

		if (retained.firstReference() && !isContainer) {
			markInflight(contextID);
		}

		final RLock finalRedisLock = redisLock;
		return () -> {
			try {
				releaseRedisLock(finalRedisLock);
			} catch (Exception ignore) {
			} finally {
				try {
					entry.lock.unlock();
				} catch (Exception ignore) {
				}
				try {
					if (releaseContextLock(contextID, entry)) {
						if (!isContainer) {
							unmarkInflight(contextID);
						}
					}
				} catch (Exception ignore) {
				}
			}
		};
	}

	/**
	 * Runs this unless a request of this instance holds the lock of the context or waits for it; one that comes meanwhile
	 * waits for its end. For what the other instances do not share: Redis is not asked.
	 */
	public void ifNotLockedHere(String contextID, Runnable runnable) {
		contextLocks.compute(contextID, (id, entry) -> {
			if (entry == null) {
				runnable.run();
			}
			return entry;
		});
	}

	public void deleteFromStore(String contextID) {
		if (contextID == null || contextID.isBlank() || contextStore == null || isLocalOnlyContextId(contextID)) {
			return;
		}
		try {
			writeStore(store -> store.delete(contextID));
		} catch (Exception e) {
			Engine.logContextManager.debug("(ContextManager) Failed to delete context from store " + contextID, e);
		}
	}

	public void refreshContextFromStore(Context context) {
		if (context == null || contextStore == null || isLocalOnlyContextId(context.contextID)) {
			return;
		}
		try {
			var stored = contextStore.read(context.contextID);
			if (stored == null) {
				return;
			}
			copyStoreFields(context, stored);
			copyContextTable(context, stored);
			context.storedAccessTime = stored.lastAccessTime;
			if (!InstancePins.localInstanceId().equals(context.get(Context.SQL_TRANSACTION))) {
				// another instance has already answered that the transaction left open here is lost
				context.closeSqlTransactions();
			}
		} catch (SessionStoreUnavailableException e) {
			throw e;
		} catch (Exception e) {
			Engine.logContextManager.debug("(ContextManager) Failed to refresh context " + context.contextID, e);
		}
	}

	public void refreshContextFromStoreIfNeeded(Context context) {
		if (context == null || contextStore == null || !ConvertigoHttpSessionManager.isRedisMode()
				|| isContainerContextName(context.name) || isLocalOnlyContextId(context.contextID)) {
			return;
		}
		try {
			// the state this context was read from or saved as, if the store still holds it (never for a context
			// created here, which another request may have stored meanwhile)
			long expectedLastAccess = context.storedAccessTime;
			Long storedLastAccess = contextStore.readLastAccessTime(context.contextID);
			if (storedLastAccess != null && storedLastAccess > 0 && storedLastAccess == expectedLastAccess) {
				return;
			}
			if (storedLastAccess == null && expectedLastAccess > 0 && isLastHoldOfContextLock(context.contextID)) {
				// read from the store, then removed by another request, here or on another instance, while this one was
				// waiting for its lock: this request gets a new context, as when the context is removed on this instance
				context.isDestroying = true;
				contexts.remove(context.contextID, context);
				context.closeSqlTransactions();
				return;
			}
		} catch (Exception ignore) {
			// fallback to full refresh
		}
		refreshContextFromStore(context);
	}

	private static void copyStoreFields(Context target, Context source) {
		if (target == null || source == null) {
			return;
		}
		Class<?> type = source.getClass();
		while (type != null && type != Object.class) {
			for (Field field : type.getDeclaredFields()) {
				int mods = field.getModifiers();
				if (Modifier.isStatic(mods) || Modifier.isTransient(mods) || Modifier.isFinal(mods)) {
					continue;
				}
				if (field.isAnnotationPresent(StoreIgnore.class)) {
					continue;
				}
				try {
					field.setAccessible(true);
					field.set(target, field.get(source));
				} catch (Exception ignore) {
					// ignore copy failures
				}
			}
			type = type.getSuperclass();
		}
	}

	private static void copyContextTable(Context target, Context source) {
		if (target == null || source == null) {
			return;
		}
		try {
			for (String key : new HashSet<String>(target.keys())) {
				target.remove(key);
			}
			for (String key : source.keys()) {
				target.set(key, source.get(key));
			}
		} catch (Exception ignore) {
			// ignore table copy failures
		}
	}

	public void add(Context context) {
		contexts.put(context.contextID, context);
		int size = contexts.size();
		Engine.logContextManager.debug("Context " + context.contextID + " has been added");
		Engine.logContext.debug("[" + context.contextID + "] Context created, project: " + context.projectName);
		Engine.logContextManager.info("Current in-use contexts: " + size);
		Engine.logUsageMonitor.info("[Contexts] Current in-use contexts: " + size);
	}

	private void addDevicePool(String poolID, DevicePool devicePool) {
		synchronized(devicePools) {
			devicePools.put(poolID, devicePool);
			Engine.logContextManager.info("DevicePool for '" + poolID + "' has been added.");
		}
	}

	public String computeStudioContextName(String type, String projectName, String typeName) {
		return STUDIO_CONTEXT_PREFIX + projectName + ":"+ type +":" + typeName;
	}
	
	public Context get(Requester requester, String contextName, String contextIdPrefix, String poolName, String projectName, String connectorName, String sequenceName) throws Exception {
		Context context = null;

		// Try to find the context in pool
		if ((poolName != null) && (poolName.length() > 0)) {
			context = findPoolContext(contextName, projectName, connectorName, poolName);
			if (context != null) {
				return context;
			}
		}

		// If not found, try the legacy contexts

		// Stateless HTTP requests must not reuse the Studio editor context.
		boolean requestScoped = isRequestScopedContextId(contextIdPrefix);
		if (Engine.isStudioMode() && !requestScoped) {
			// Execution from the Studio : do nothing
			if ((contextName != null) && (contextName.startsWith(STUDIO_CONTEXT_PREFIX))) {
				Engine.logContextManager.info("Using studio given context name : " + contextName);
			}
			// Execution out of the Studio (e.g: test platform) or call step
			else {
				if ((sequenceName != null) && !(sequenceName.equals(""))) {
					contextName = computeStudioContextName(CONTEXT_TYPE_SEQUENCE, projectName, sequenceName);
				} else if(connectorName != null && !(connectorName.equals(""))) {
					contextName = computeStudioContextName(CONTEXT_TYPE_TRANSACTION, projectName, connectorName);
				} else {
					try {
						var project = Engine.objectsProvider.getProject(projectName);
						var implicitConnector = project.getImplicitConnector();
						contextName = implicitConnector == null
							? computeStudioContextName(CONTEXT_TYPE_UNKNOWN, projectName,"")
							: computeStudioContextName(CONTEXT_TYPE_TRANSACTION, projectName, implicitConnector.getName());
					} catch (EngineException ee) { // project not opened in studio
						contextName = computeStudioContextName(CONTEXT_TYPE_UNKNOWN, projectName,"");
					}
				}
				Engine.logContextManager.info("Dynamic studio context name computed: " + contextName);
			}
		}

		// Dynamic context name
		if (contextName.endsWith("*")) {
			String prefix = contextName.substring(0, contextName.length() - 1);
			String prefixID = (contextIdPrefix == null ? "" : contextIdPrefix  + "_") + prefix;
			long number = 0;
			if (contextStore != null && !isLocalOnlyContextId(prefixID)) {
				// The contexts of the other requests are in the store, here only while a request uses them: the store
				// gives the number
				do {
					number = contextStore.nextDynamicContext(prefixID);
				} while (number > 0 && get(prefixID + number) != null);
			}
			if (number > 0) {
				contextName = prefix + number;
				context = create(prefixID + number, contextName, projectName);
			} else {
				// The free name is looked for and its context added under the creation lock: concurrent requests of a
				// session asking for a dynamic context must not take the same name, and then wait for each other on the
				// lock of this context, the first one also waiting at its end for the second one to remove it.
				synchronized (contextCreationMutex) {
					do {
						number++;
						contextName = prefix + number;
					} while (get(prefixID + number) != null);
					context = get(prefixID + number, contextName, projectName);
				}
			}
			Engine.logContextManager.info("Dynamic context name computed: " + contextName);
		}
		// Studio context
		else if (!requestScoped && contextName.startsWith(STUDIO_CONTEXT_PREFIX)) {
			String contextID = contextName;
			context = get(contextID, contextName, projectName);
		}
		// Classic context
		else {
			String contextID = contextIdPrefix + "_" + contextName;
			context = get(contextID, contextName, projectName);
		}

		return context;
	}

	private Context get(String contextID, String contextName, String projectName) throws EngineException {
		Context context = get(contextID);
		if (context == null && contextStore != null && !isLocalOnlyContextId(contextID)) {
			// Read without the creation lock, which all the requests of the engine share. The state read may already be a
			// former one: the request reads it again if it changed, once it holds the lock of the context
			var stored = contextStore.read(contextID);
			synchronized (contextCreationMutex) {
				context = get(contextID);
				if (context == null && stored != null) {
					stored.storedAccessTime = stored.lastAccessTime;
					// a request that runs in this context may put its own copy back meanwhile: that one stays
					context = contexts.putIfAbsent(contextID, stored);
					if (context == null) {
						context = stored;
					}
				}
			}
		}
		if (context == null) {
			return create(contextID, contextName, projectName);
		}
		Engine.logContextManager.debug("Context \"" + contextName + "\" found.");
		return context;
	}

	private Context create(String contextID, String contextName, String projectName) throws EngineException {
		long numberOfContext = contexts.size();
		long maxNumberOfContext = EnginePropertiesManager.getPropertyAsLong(PropertyName.CONVERTIGO_MAX_CONTEXTS);
		if (numberOfContext >= maxNumberOfContext) {
			Engine.logContextManager.warn("Max number of contexts reached: " + numberOfContext + "/" + maxNumberOfContext);
			throw new MaxNumberOfContextsException("Maximum number of contexts reached, please try later");
		} else {
			Engine.logContextManager.debug("Current number of contexts: " + numberOfContext + "/" + maxNumberOfContext);
		}

		Context context = new Context(contextID);
		context.name = contextName;
		context.cacheEntry = null;
		currentContextNum++;
		context.contextNum = currentContextNum;
		long creationTime = System.currentTimeMillis();
		context.creationTime = creationTime;
		context.lastAccessTime = creationTime;
		context.projectName = projectName;

		synchronized (contextCreationMutex) {
			Context existing = contexts.get(context.contextID);
			if (existing == null) {
				Engine.logContextManager.debug("Context \"" + contextName + "\" not found; creating the execution context");
				Engine.logContextManager.debug("Setting the creation time for context " + contextID + ": " + creationTime);
				add(context);
			} else {
				Engine.logContextManager.debug("Context \"" + contextName + "\" found (prevented parallel creation).");
				context = existing;
			}
		}
		return context;
	}

	public Context getContextByName(String contextName) {
		for (Context ctx : contexts.values()) {
			if (ctx.name.equals(contextName)) {
				return ctx;
			}
		}
		return null;
	}

	public Context get(String contextID) {
		var ctx = contexts.get(contextID);
		if (ctx != null && ctx.isDestroying) {
			contexts.remove(contextID, ctx);
			return null;
		}
		return ctx;
	}

	private DevicePool getDevicePool(String poolID) {
		synchronized(devicePools) {
			return devicePools.get(poolID);
		}
	}

	public synchronized DevicePool getDevicePool(String poolID, int iStart, int iStop, int iIncr, int iDigits) {
		DevicePool devicePool = getDevicePool(poolID);
		if (devicePool == null) {
			devicePool = new DevicePool();
			devicePool.init(iStart,iStop,iIncr,iDigits);
			addDevicePool(poolID,devicePool);
		}
		return devicePool;
	}

	public List<Context> getContexts(HttpSession httpSession) {
		try {
			synchronized (httpSession) {
				return GenericUtils.cast(SessionAttribute.contexts.get(httpSession, Collections.emptyList()));
			}
		}
		catch (Exception e) {
		}
		return Collections.emptyList();
	}

	public boolean isSessionEmpty(HttpSession httpSession) {
		int size = getContexts(httpSession).size();
		String sessionID = httpSession.getId();
		if (size <= 0 && contextStore != null && !RequestScopedHttpSession.isRequestScopedId(sessionID)) {
			// The contexts of a stored session are not kept with it: the list only holds the contexts of this request
			for (String contextID : storedContextIds(sessionID, sessionID + "_")) {
				try {
					if (contextStore.readLastAccessTime(contextID) != null) {
						size++;
						break;
					}
				} catch (Exception e) {
					Engine.logContextManager.debug("(ContextManager) Failed to read the stored context " + contextID, e);
				}
			}
		}
		Engine.logContextManager.debug("(ContextManager) Contexts from the session " + sessionID + ": "+ size);
		return size <= 0;
	}

	@Deprecated
	public Enumeration<?> getAll() {
		return Collections.enumeration(contexts.values());
	}

	public Collection<String> getContextIds(){
		return contexts.keySet();
	}

	public Collection<Context> getContexts() {
		Collection<Context> res = new ArrayList<Context>(contexts.values());
		return res;
	}

	public void evictFromCache(Context context) {
		evictFromCache(context, true);
	}

	/**
	 * Redis: a context whose SQL transaction is left open at the end of its request stays on this instance with its
	 * connection, and its session is pinned here until the COMMIT, the ROLLBACK or the removal of the context.
	 */
	public void holdSqlTransaction(Context context, HttpServletRequest request, boolean kept) {
		boolean open = kept && context.hasOpenSqlTransaction();
		boolean here = InstancePins.localInstanceId().equals(context.get(Context.SQL_TRANSACTION));
		if (open && here) {
			return;
		}
		var session = request == null ? null : request.getSession(false);
		var pin = InstancePins.SQL_PIN + context.name;
		if (open) {
			context.set(Context.SQL_TRANSACTION, InstancePins.localInstanceId());
			try {
				InstancePins.pin(session, pin, null, "open SQL transaction", InstancePins.ON_LOST_RELEASE);
			} catch (SessionStoreUnavailableException e) {
				// the request is already processed: its answer does not change
				Engine.logContextManager.warn("(ContextManager) Failed to add the pin '" + pin + "'", e);
			}
		} else {
			// the pin may remain alone, when the context expired or was removed without a request
			// without its SQL connector, this copy of the context was just read: it did not end the transaction
			if (here && context.getOpenedConnectors().stream().anyMatch(SqlConnector.class::isInstance)) {
				context.remove(Context.SQL_TRANSACTION);
			}
			// the requests of the session still go to the other instance that holds the transaction
			var owner = context.get(Context.SQL_TRANSACTION);
			if (owner == null || here || owner.toString().endsWith(" is lost")) {
				try {
					InstancePins.unpin(session, pin);
				} catch (SessionStoreUnavailableException e) {
					// the request is already processed: its answer does not change, a next one removes the pin
					Engine.logContextManager.warn("(ContextManager) Failed to remove the pin '" + pin + "'", e);
				}
			}
		}
	}

	public void evictFromCache(Context context, boolean save) {
		if (context == null || isContainerContextName(context.name) || isPoolContextId(context.contextID)) {
			return;
		}
		if (isRequestScopedContextId(context.contextID)) {
			// no other request can end it
			context.closeSqlTransactions();
		}
		if (!context.hasOpenSqlTransaction()) {
			contexts.remove(context.contextID, context);
		}
		if (save && contextStore != null && !isRequestScopedContextId(context.contextID)) {
			store(context, storeTtlSeconds(context));
		}
	}

	private void store(Context context, int ttlSeconds) {
		if (context.detached != null) {
			return;
		}
		long lastAccessTime = context.lastAccessTime;
		writeStore(store -> store.save(context, ttlSeconds));
		context.storedAccessTime = lastAccessTime;
	}

	/**
	 * Time to live of a stored context: the context timeout of its project, within the timeout of its session; the
	 * default of the store without session.
	 */
	int storeTtlSeconds(Context context) {
		int sessionTtl = 0;
		var session = context.httpSession != null ? context.httpSession : context.contextListSession;
		try {
			if (session != null) {
				sessionTtl = session.getMaxInactiveInterval();
			}
		} catch (Exception e) {
			// invalidated session
		}
		if (sessionTtl <= 0) {
			return -1;
		}
		int projectTtl = 0;
		try {
			if (context.project != null) {
				projectTtl = context.project.getContextTimeout();
			} else if (context.projectName != null && Engine.theApp != null && Engine.theApp.databaseObjectsManager != null) {
				var project = Engine.theApp.databaseObjectsManager.getProjectByName(context.projectName);
				if (project != null) {
					projectTtl = project.getContextTimeout();
				}
			}
		} catch (Exception e) {
			Engine.logContextManager.debug("Failed to resolve project for context TTL, using the session one", e);
		}
		return projectTtl > 0 ? Math.min(sessionTtl, projectTtl) : sessionTtl;
	}

	public int getNumberOfContexts() {
		return contexts.size();
	}

	public void remove(String contextID) {
		if (contextID == null) {
			return;
		}
		try (var lock = lockContext(contextID)) {
			Context context = contexts.remove(contextID);
			if (context != null) {
				remove(context);
			} else if (contextStore != null && !isLocalOnlyContextId(contextID)) {
				writeStore(store -> store.delete(contextID));
			}
		} catch (Exception e) {
			Engine.logContextManager.warn("Failed to remove context " + contextID, e);
		}
	}

	public boolean tryRemove(String contextID, long timeoutMillis) {
		if (contextID == null || contextID.isBlank()) {
			return false;
		}
		try {
			AutoCloseable lock = tryLockContext(contextID, timeoutMillis);
			if (lock == null) {
				return false;
			}
			try (lock) {
				Context context = contexts.remove(contextID);
				if (context != null) {
					remove(context);
				} else if (contextStore != null && !isLocalOnlyContextId(contextID)) {
					writeStore(store -> store.delete(contextID));
				}
				return true;
			}
		} catch (Exception e) {
			Engine.logContextManager.warn("Failed to tryRemove context " + contextID, e);
			return false;
		}
	}

	public boolean tryRemoveAll(String sessionID, long timeoutMillis) {
		if (sessionID == null || sessionID.isBlank()) {
			return false;
		}
		String prefix = sessionID.startsWith(POOL_CONTEXT_ID_PREFIX) ? sessionID : sessionID + "_";
		var contextIds = new java.util.HashSet<String>();

		if (!sessionID.startsWith(POOL_CONTEXT_ID_PREFIX)) {
			contextIds.add(sessionID + "_default");
		}
		try {
			for (String cid : contexts.keySet()) {
				if (cid != null && cid.startsWith(prefix)) {
					contextIds.add(cid);
				}
			}
		} catch (Exception ignore) {
			// ignore
		}

		if (isSharedSessionId(sessionID)) {
			contextIds.addAll(storedContextIds(sessionID, prefix));
			try {
				var inflight = inflightContexts();
				if (inflight != null) {
					for (String cid : inflight.readAllKeySet()) {
						if (cid != null && cid.startsWith(prefix)) {
							contextIds.add(cid);
						}
					}
				}
			} catch (Exception ignore) {
				// ignore
			}
		}

		if (contextIds.isEmpty()) {
			return true;
		}
		var sorted = new java.util.ArrayList<String>(contextIds);
		java.util.Collections.sort(sorted);
		var locks = new java.util.ArrayList<AutoCloseable>(sorted.size());
		try {
			for (String cid : sorted) {
				AutoCloseable lock = tryLockContext(cid, timeoutMillis);
				if (lock == null) {
					return false;
				}
				locks.add(lock);
			}
			for (String cid : sorted) {
				try {
					Context context = contexts.remove(cid);
					if (context != null) {
						remove(context);
					} else if (contextStore != null && !isLocalOnlyContextId(cid)) {
						writeStore(store -> store.delete(cid));
					}
				} catch (Exception ignore) {
					// ignore
				}
			}
			return true;
		} finally {
			for (int i = locks.size() - 1; i >= 0; i--) {
				try {
					locks.get(i).close();
				} catch (Exception ignore) {
				}
			}
		}
	}

	public int tryRemoveAllBestEffort(String sessionID, long timeoutMillis) {
		if (sessionID == null || sessionID.isBlank() || contexts == null) {
			return 0;
		}
		String prefix = sessionID.startsWith(POOL_CONTEXT_ID_PREFIX) ? sessionID : sessionID + "_";
		var contextIds = new java.util.HashSet<String>();

		if (!sessionID.startsWith(POOL_CONTEXT_ID_PREFIX)) {
			contextIds.add(sessionID + "_default");
		}
		try {
			for (String cid : contexts.keySet()) {
				if (cid != null && cid.startsWith(prefix)) {
					contextIds.add(cid);
				}
			}
		} catch (Exception ignore) {
			// ignore
		}

		if (isSharedSessionId(sessionID)) {
			contextIds.addAll(storedContextIds(sessionID, prefix));
			try {
				var inflight = inflightContexts();
				if (inflight != null) {
					for (String cid : inflight.readAllKeySet()) {
						if (cid != null && cid.startsWith(prefix)) {
							contextIds.add(cid);
						}
					}
				}
			} catch (Exception ignore) {
				// ignore
			}
		}

		if (contextIds.isEmpty()) {
			return 0;
		}
		int removed = 0;
		var sorted = new java.util.ArrayList<String>(contextIds);
		java.util.Collections.sort(sorted);
		for (String cid : sorted) {
			if (tryRemove(cid, timeoutMillis)) {
				removed++;
			} else {
				requestAbort(cid);
			}
		}
		return removed;
	}

	public void remove(Context context) {
		remove(context, null);
	}

	/**
	 * Removes the context of a request at its end (__removeContext), without waiting for another request that holds
	 * it: the response of this request is complete only once this returns. The context is then marked, and removed by
	 * the request holding it at its end, or by the next request that takes it (which then gets a new context).
	 *
	 * @return false when the removal is left to the request holding the context
	 */
	public boolean removeAtEndOfRequest(Context context, HttpSession requestSession) {
		if (context == null) {
			remove(context, requestSession);
			return true;
		}
		AutoCloseable lock = tryLockContext(context, 0);
		if (lock == null) {
			context.requireRemoval(true);
			// the holder may have released the context meanwhile, before seeing the mark
			lock = tryLockContext(context, 0);
			if (lock == null) {
				Engine.logContextManager.debug("Context " + context.contextID + " is used by another request: removed at its end");
				return false;
			}
		}
		try (var held = lock) {
			remove(context, requestSession);
		} catch (Exception e) {
			Engine.logContextManager.warn("Failed to remove the context " + context.contextID, e);
		}
		return true;
	}

	public void remove(Context context, HttpSession requestSession) {
		if (context == null) {
			// Silently ignore
			Engine.logContextManager.warn("The context cannot be removed because it does not exist any more!");
			return;
		}
		try (var lock = lockContext(context)) {
			if (context.isDestroying) {
				return;
			}
			context.isDestroying = true;
			context.requireRemoval(false);

			try {
				String contextID = context.contextID;
				Engine.logContextManager.info("Removing context " + contextID);

				contexts.remove(contextID, context);
				boolean detached = context.detached != null;
				if (contextStore != null && !isLocalOnlyContextId(contextID) && !detached) {
					writeStore(store -> store.delete(contextID));
				}
				if (!detached || !contextLocks.containsKey(contextID)) {
					ContextHttpPools.release(contextID);
				}

				if ((context.requestedObject != null) && (context.requestedObject.runningThread != null)) {
					Engine.logContextManager.debug("Stopping requestable thread for context " + contextID);
					//context.requestedObject.runningThread.bContinue = false;
					context.abortRequestable();
				}

				// Trying to execute the end transaction (only in the engine mode)
				if (Engine.isEngineMode()) {
					for (Connector connector: context.getOpenedConnectors()) {
						// Execute the end transaction
						String endTransactionName = "n/a";
						try {
							endTransactionName = connector.getEndTransactionName();
							if (endTransactionName != null && !endTransactionName.equals("")) {
								Engine.logContextManager.debug("Trying to execute the end transaction: \"" + endTransactionName + "\"");
								context.connectorName = connector.getName();
								context.connector = connector;
								context.transactionName = endTransactionName;
								context.sequenceName = null;
								DefaultRequester defaultRequester = new DefaultRequester();
								// #4910 - prevent loop for destroying context renew
								context.isDestroying = false;
								context.requireRemoval(false);
								defaultRequester.processRequest(context);
								Engine.logContextManager.debug("End transaction successfull");
							}
						} catch (Throwable e) {
							Engine.logContextManager.error("Unable to execute the end transaction; " +
									"context: " + context.contextID + ", " +
									"project: " + context.projectName + ", " +
									"connector: " + context.connectorName + ", " +
									"end transaction: " + endTransactionName,
									e);
						} finally {
							context.isDestroying = true;
							// the end transaction saved the context at its end, as any request
							if (!detached) {
								deleteFromStore(contextID);
							}
						}
						// Unlocks device if any
						// WARNING: removing the device pool MUST BE DONE AFTER the end transaction!!!
						String connectorQName = connector.getQName();
						DevicePool devicePool = getDevicePool(connectorQName);
						if (devicePool != null) {
							long contextNum = (Long.valueOf(Integer.toString(context.contextNum,10))).longValue();
							Engine.logContextManager.trace("DevicePool for '"+ connectorQName +"' exist: unlocking device for context number "+ contextNum +".");
							devicePool.unlockDevice(contextNum);
						}

						Engine.logContextManager.trace("Releasing " + connector.getName() + " connector (" + connector.getClass().getName() + ") for context id " + context.contextID);
						Engine.execute(new Runnable() {
							public void run() {
								connector.release();
							}
						});
					}
				}

				context.clearConnectors();

				// Set TwsCachedXPathAPI to null
				context.cleanXpathApi();

				try {
					Set<File> files = GenericUtils.cast(context.get("fileToDeleteAtEndOfContext"));
					if (files != null) {
						for (File file: files) {
							if (file.exists()) {
								Engine.logContextManager.debug("Delete file at end of Context: " + file);
							}
							FileUtils.deleteQuietly(file);
						}
					}
				} catch (Exception e) {
				}

				if (!detached || !contextLocks.containsKey(contextID)) {
					Engine.theApp.sessionManager.removeSession(contextID);
				}
				String projectName = (String) context.projectName;

				/* Fix: #1754 - Slower transaction execution with many session */
				// HTTP session maintain its own context list in order to
				// improve context removal on session unbound process
				// See also #4198 which fix a regression
				// A Studio context is shared by every HTTP session that used it
				Collection<HttpSession> httpSessions;
				if (contextID.startsWith(STUDIO_CONTEXT_PREFIX)) {
					httpSessions = HttpSessionListener.getSessions();
				} else {
					String sessionID = context.httpSession != null ? context.httpSession.getId() :
						context.contextID.substring(0,context.contextID.indexOf("_"));
					HttpSession httpSession = HttpSessionListener.getHttpSession(sessionID);
					httpSessions = httpSession != null ? List.of(httpSession) : List.of();
				}
				// Redis requests may use a different facade from the listener's cached session.
				// The session that listed the context may be missing from the listener's sessions
				// (e.g. a session over the license limit): its list would keep the context forever.
				for (HttpSession session : new HttpSession[] {requestSession, context.contextListSession}) {
					if (session != null && httpSessions.stream().noneMatch(s -> s == session)) {
						var sessions = new ArrayList<>(httpSessions);
						sessions.add(session);
						httpSessions = sessions;
					}
				}
				context.contextListSession = null;
				for (HttpSession httpSession : httpSessions) {
					synchronized (httpSession) {
						try {
							List<Context> contextList = GenericUtils.cast(SessionAttribute.contexts.get(httpSession));
							if (contextList != null) {
								// Locked like in GenericRequester.initContext; a null left by an unlocked add would
								// otherwise fail every later removal from this list
								synchronized (contextList) {
									if (contextList.removeIf(ctx -> ctx == null || (detached ? ctx == context : contextID.equals(ctx.contextID)))) {
										Engine.logContextManager.debug("(ContextManager) context " + contextID + " has been removed from http session's context list");
									}
								}
							}
						}
						catch (Exception e) {
							// Ignore: HTTP session may have already been invalidated
						}
					}
				}

				Engine.logContextManager.debug("Context " + contextID + " has been removed");
				Engine.logContext.debug("[" + contextID + "] Context removed, project: " + projectName);
				Engine.logContextManager.info("Current in-use contexts: " + contexts.size());
				Engine.logUsageMonitor.info("[Contexts] Current in-use contexts: " + contexts.size());
			} catch (Exception e) {
				Engine.logContextManager.warn("Failed to remove the context " + context.contextID, e);
			}
		} catch (Exception e) {
			Engine.logContextManager.warn("Failed to lock context removal for " + context.contextID, e);
		}
	}

	public void removeAll(String sessionID) {
		if (sessionID == null) {
			return;
		}
		tryRemoveAllBestEffort(sessionID, 0L);
		if (contextStore != null && !RequestScopedHttpSession.isRequestScopedId(sessionID)) {
			try {
				String prefix = sessionID.startsWith(POOL_CONTEXT_ID_PREFIX) ? sessionID : sessionID + "_";
				writeStore(store -> store.deleteBySessionPrefix(prefix));
			} catch (Exception e) {
				Engine.logContextManager.debug("Failed to cleanup context store for " + sessionID, e);
			}
		}
	}

	public void removeAll(HttpSession httpSession) {
		if (httpSession == null) {
			return;
		}
		String sessionID = httpSession.getId();
		Engine.logContextManager.debug("Removing all contexts for " + sessionID + "...");
		removeAll(sessionID);
	}

	/**
	 * Removes, in the background, the Studio contexts that still use an unloaded project. Studio contexts
	 * never expire and keep every connector they opened, so each reload of the project would otherwise stay
	 * in memory until the Studio stops. A context in use is removed once its request is over.
	 */
	public void removeStudioContexts(Project project) {
		Engine.execute(() -> {
			for (Context context : contexts.values()) {
				if (!context.contextID.startsWith(STUDIO_CONTEXT_PREFIX)) {
					continue;
				}
				try (var lock = lockContext(context)) {
					if (isUsing(context, project)) {
						remove(context.contextID);
					}
				} catch (Exception e) {
					Engine.logContextManager.warn("Failed to remove the studio context " + context.contextID, e);
				}
			}
		});
	}

	private static boolean isUsing(Context context, Project project) {
		if (context.project == project
				|| (context.requestedObject != null && context.requestedObject.getProject() == project)) {
			return true;
		}
		for (Connector connector : context.getOpenedConnectors()) {
			if (connector.getProject() == project) {
				return true;
			}
		}
		return false;
	}

	public void removeAll() {
		Engine.logContextManager.debug("Removing all contexts...");
		try {
			for (String contextID : contexts.keySet()) {
				remove(contextID);
			}
		} catch (NullPointerException e) {
			// Nothing to do: the Engine object has yet been deleted
		}
		var store = contextStore;
		if (ConvertigoHttpSessionManager.isRedisMode() && store != null) {
			try {
				for (String cid : store.readLiveContextIds()) {
					if (cid == null || cid.isBlank()) {
						continue;
					}
					tryRemove(cid, 0L);
				}
			} catch (Exception e) {
				Engine.logContextManager.debug("Failed to cleanup global context store", e);
			}
		}
	}

	/**
	 * At the stop of this instance. With a shared context store, the stored contexts stay for the other instances: only
	 * the copies kept by this instance are dropped, and the contexts that only exist here are removed.
	 */
	private void removeContextsOfThisInstance() {
		if (contextStore == null) {
			if (Engine.isStudioMode()) {
				removeAllWithoutWaitingMoreThan(STUDIO_STOP_CONTEXTS_WAIT_MILLIS);
			} else {
				removeAll();
			}
			return;
		}
		try {
			for (String contextID : contexts.keySet()) {
				if (isLocalOnlyContextId(contextID) || contextID.startsWith(POOL_CONTEXT_ID_PREFIX)) {
					remove(contextID);
				} else {
					contexts.remove(contextID);
				}
			}
		} catch (NullPointerException e) {
			// Nothing to do: the Engine object has yet been deleted
		}
	}

	/**
	 * At the stop of the Studio, which stops from its user interface thread: a context held by a running request (a
	 * sequence launched from the Studio or through its MCP server) is not waited for more than the given delay. The
	 * request is aborted, and its context is left if it still holds it at the end of the delay.
	 *
	 * @return the number of contexts left to their requests
	 */
	int removeAllWithoutWaitingMoreThan(long timeoutMillis) {
		List<String> contextIds;
		try {
			contextIds = new ArrayList<String>(contexts.keySet());
		} catch (NullPointerException e) {
			// Nothing to do: the Engine object has yet been deleted
			return 0;
		}
		var held = new ArrayList<String>();
		for (String contextID : contextIds) {
			if (!tryRemove(contextID, 0L)) {
				held.add(contextID);
				Context context = contexts.get(contextID);
				if (context != null) {
					try {
						context.abortRequestable();
					} catch (Exception e) {
						Engine.logContextManager.debug("(ContextManager) Failed to abort the request of the context " + contextID, e);
					}
				}
			}
		}
		long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
		int left = 0;
		for (String contextID : held) {
			long waitMillis = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
			if (!tryRemove(contextID, waitMillis)) {
				left++;
				Engine.logContextManager.warn("(ContextManager) The context " + contextID + " is still used by a request: it is not removed at the stop of the Studio");
			}
		}
		return left;
	}

	private void removeDevicePools() {
		Engine.logContextManager.debug("Removing all devicePools...");
		try {
			for (String poolID : GenericUtils.clone(devicePools).keySet()) {
				removeDevicePool(poolID);
			}
		} catch(NullPointerException e) {
			// Nothing to do: the Engine object has yet been deleted
		}
	}

	void removeDevicePool(String poolID) {
		DevicePool devicePool = getDevicePool(poolID);
		if (devicePool != null) {
			synchronized(devicePool) {
				devicePool.clean("");
			}
		}
		synchronized(devicePools) {
			devicePools.remove(poolID);
		}
	}

	public void run() {
		Engine.logContextManager.info("Starting the vulture thread for context management");

		if (Engine.isStudioMode()) {
			Engine.logContextManager.warn("Studio context => pools won't be initialized!");
		}
		long nextGC = System.currentTimeMillis() + 600000; /* 10 min */
		long nextKeyCheck = 0;

		while (isRunning) {
			Engine.logContextManager.debug("Vulture task in progress");
			long now = System.currentTimeMillis();
			long sleepTime = now + 30000;
			try {
				Engine.theApp.usageMonitor.setUsageCounter("[Contexts] Number", contexts.size());
				int maxNbCurrentWorkerThreads = Integer.parseInt(EnginePropertiesManager.getProperty(PropertyName.DOCUMENT_THREADING_MAX_WORKER_THREADS));
				Engine.theApp.usageMonitor.setUsageCounter("[Contexts] [Worker threads] In use", com.twinsoft.convertigo.beans.core.RequestableObject.nbCurrentWorkerThreads + " (" + 100 * com.twinsoft.convertigo.beans.core.RequestableObject.nbCurrentWorkerThreads / maxNbCurrentWorkerThreads + "%)");
				Engine.theApp.usageMonitor.setUsageCounter("[Contexts] [Worker threads] Max", maxNbCurrentWorkerThreads);
				int sessionCount = ConvertigoHttpSessionManager.getInstance().countCountedSessions();
				int maxSessions = KeyManager.getMaxCV(com.twinsoft.api.Session.EmulIDSE);
				Engine.theApp.usageMonitor.setUsageCounter("[Sessions] Number", sessionCount);
				Engine.theApp.usageMonitor.setUsageCounter("[Sessions] Available", Math.max(0, maxSessions - sessionCount));
				Engine.theApp.usageMonitor.setUsageCounter("[Sessions] Max", maxSessions);

				if (now > nextKeyCheck && Engine.logEngine.isEnabledFor(Level.ERROR)) {
					nextKeyCheck = now + (1000 * 60 * 60 * 24);
					verifyKeyExpiration();
				}
				removeExpiredContexts();
				var store = contextStore;
				if (store != null) {
					store.maintain();
				}
				ConvertigoHttpSessionManager.getInstance().maintain();
				managePoolContexts();
				clearOldLogs();

				if (now > nextGC && com.twinsoft.convertigo.beans.core.RequestableObject.nbCurrentWorkerThreads < 3 && EnginePropertiesManager.getPropertyAsBoolean(PropertyName.AUTO_GC)) {
					nextGC = now + 600000;
					System.gc();
				}

				Engine.logContextManager.debug("Vulture task done");
			} catch(Throwable e) {
				Engine.logContextManager.error("An unexpected error has occured in the ContextManager vulture.", e);
			} finally {
				if ((sleepTime -= System.currentTimeMillis()) > 0) {
					try {
						Thread.sleep(sleepTime);
					} catch (InterruptedException e) {
						// Ignore
						Engine.logContextManager.debug("InterruptedException received: probably a request for stopping the vulture.");
					}
				}
			}
		}

		Engine.logContextManager.info("The vulture thread has been stopped.");
	}

	private void removeExpiredContexts() {
		Engine.logContextManager.debug("Executing vulture thread for context expiration");

		for (Map.Entry<String, Context> entry : contexts.entrySet()) {
			if (!isRunning) return;
			String contextID = entry.getKey();
			long expirationTime;
			try {
				Context context = entry.getValue();

				// Ignoring removing of pool contexts only if the pooled context has not been locked.
				// If the pooled context has been locked, it may be a zombie context and then must be
				// removed (it will be recreated after).
				if (contextID.startsWith(POOL_CONTEXT_ID_PREFIX) && !context.lockPooledContext) {
					context.lastAccessTime = Calendar.getInstance().getTime().getTime();
					continue;
				}

				if ((context.project == null && (contextStore == null || isLocalOnlyContextId(contextID))) || (context.lastAccessTime == 0))
					continue; // The context has not been completely created, so we ignore this context...
				else expirationTime = context.lastAccessTime + contextTimeout(context) * 1000;

				// Engine mode (studio contexts don't expire)
				if (Engine.isEngineMode()) {
					Engine.logContextManager.debug("Analyzing contextID " + contextID + ": expiration time = " + expirationTime);

					long rightNow = Calendar.getInstance().getTime().getTime();
					if (rightNow > expirationTime) {
						// a pool context belongs to this instance: removed as before
						if (contextStore != null && !isLocalOnlyContextId(contextID)
								&& !contextID.startsWith(POOL_CONTEXT_ID_PREFIX)) {
							evictExpiredCopy(contextID, context);
						} else {
							Engine.logContextManager.info("The context " + contextID + " has expired!");
							remove(contextID);
						}
					}
				}
			} catch(Exception e) {
				Engine.logContextManager.error("An unexpected error has occured in the ContextManager vulture while analyzing the context \"" + contextID + "\".", e);
			}
		}
	}

	/** In seconds. A copy without project: its request was refused before it ran, the default timeout of a project applies. */
	private static int contextTimeout(Context context) {
		var project = context.project;
		return project == null ? 300 : project.getContextTimeout();
	}

	/**
	 * A stored context may still be used by other instances: its copy kept in this JVM only knows the requests of this
	 * instance. Its expiry here only drops this copy, unless a request of this instance uses it; the stored context
	 * expires by its own time to live, and is deleted from the store only when it is removed.
	 */
	private void evictExpiredCopy(String contextID, Context context) {
		if (contextLocks.containsKey(contextID) || context.httpSession != null) {
			return;
		}
		// a request that takes the context meanwhile keeps it, with its open SQL transaction: next pass
		try (var lock = tryLockContext(context, 0)) {
			if (lock == null || context.lastAccessTime + contextTimeout(context) * 1000L >= System.currentTimeMillis()) {
				return;
			}
			if (contexts.remove(contextID, context)) {
				context.closeSqlTransactions();
				Engine.logContextManager.debug("The copy of the context " + contextID
						+ " kept by this instance has expired: dropped, the context store keeps the context");
			}
		} catch (Exception e) {
			Engine.logContextManager.warn("Failed to drop the expired copy of the context " + contextID, e);
		}
	}

	private int pooledContextsInUse = 0;
	private int pooledContextsLocked = 0;
	private int pooledContextsZombie = 0;
	private int pooledContextsToCreate = 0;
	private Set<Pair<Pool, Integer>> pooledContextsToCreateSet= new HashSet<Pair<Pool,Integer>>();

	private void managePoolContexts() {
		if (Engine.isStudioMode()) {
			return;
		}

		if (!Engine.isStarted) {
			Engine.logContextManager.debug("Engine is stopped => do not manage pools");
			return;
		}

		Engine.logContextManager.debug("Executing vulture thread for context pooling");

		try {
			long timeout = manage_poll_timeout;
			long now = System.currentTimeMillis();
			if (timeout != -1) {
				timeout += now;
			}

			pooledContextsToCreateSet.clear();
			Map<String, Integer> counters = new HashMap<String, Integer>();

			// Create the pooled contexts and initialize the pooled contexts
			// with the auto-start transaction
			for (String projectName : Engine.theApp.databaseObjectsManager.getAllProjectNamesList()) {
				if (!isRunning) return;

				Engine.logContextManager.trace("Analyzing project " + projectName);
				Project project = null;
				try {
					project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(projectName);
				} catch (Exception e) {
					Engine.logContextManager.warn("Unable to load project '" + projectName
							+ "'; avorting pool research for this project", e);
					continue;
				}

				if (project == null) {
					// the loading failure, if any, is already logged by the DatabaseObjectsManager
					Engine.logContextManager.debug("Project '" + projectName + "' is not loaded; skipping pool research for this project");
					continue;
				}

				Collection<Connector> vConnectors = project.getConnectorsList();
				Engine.logContextManager.trace("Connectors: " + vConnectors);

				for (Connector connector : vConnectors) {
					if (!isRunning) return;
					Engine.logContextManager.trace("Connector: " + connector);

					Collection<Pool> vPools = connector.getPoolsList();
					Engine.logContextManager.trace("Pools: " + vPools);
					String poolName;
					for (Pool pool : vPools) {
						if (!isRunning) return;
						poolName = pool.getName();
						Engine.logContextManager.trace("Pool: " + poolName);
						int pooledContexts = pool.getNumberOfContexts();
						Engine.logContextManager.debug("Pool size: " + pooledContexts);
						String poolNameWithPath = pool.getNameWithPath();

						pooledContextsInUse = 0;
						pooledContextsLocked = 0;
						pooledContextsZombie = 0;
						pooledContextsToCreate = 0;
						counters.put(poolNameWithPath, 0);

						if (pooledContexts > 0) {
							for (int i = 1 ; i <= pool.getNumberOfContexts() ; i++) {
								if (!isRunning) return;
								Project localProject = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(projectName);
								if (localProject == null) {
									// unloaded since its pools were listed
									Engine.logContextManager.debug("Project '" + projectName + "' is not loaded anymore; skipping its pool '" + poolName + "'");
									break;
								}
								Connector localConnector = localProject.getConnectorByName(connector.getName());
								Pool localPool = localConnector.getPoolByName(pool.getName());
								String servCode = localPool.getServiceCode();
								if (servCode != null && !servCode.equals("")) {
									if (localConnector instanceof JavelinConnector) {
										((JavelinConnector)localConnector).setServiceCode(servCode);
										Engine.logContextManager.trace("Connector service code overridden to : " + servCode);
									}
									// TODO add code for each specific connector to use pools serviceCode property
								}
								managePoolContext(localProject, localConnector, localPool, i);
							}

							int pooledContextsInUsePercentage = 100 * pooledContextsInUse / pooledContexts;
							int pooledContextsLockedPercentage = 100 * pooledContextsLocked / pooledContexts;

							String poolStatistics = "Pool '" + poolNameWithPath +
									"' usage: pool size: " + pooledContexts + "; in use contexts: " + pooledContextsInUse +
									" (" + pooledContextsInUsePercentage + "%); zombie contexts: " + pooledContextsZombie;;

									if (pooledContextsZombie > 0) {
										Engine.logContextManager.warn("Pool '" + poolNameWithPath + "' had zombie contexts!");
										Engine.logContextManager.warn(poolStatistics);
									}

									if (pooledContextsInUsePercentage > 80) {
										Engine.logContextManager.warn("Pool '" + poolNameWithPath  + "' is overloaded!");
										Engine.logContextManager.warn(poolStatistics);
									}

									Engine.theApp.usageMonitor.setUsageCounter("[Pool] '" + poolNameWithPath + "' size", pooledContexts);
									Engine.theApp.usageMonitor.setUsageCounter("[Pool] '" + poolNameWithPath + "' in use contexts", pooledContextsInUse + " (" + pooledContextsInUsePercentage + "%)");
									Engine.theApp.usageMonitor.setUsageCounter("[Pool] '" + poolNameWithPath + "' locked contexts", pooledContextsLocked + " (" + pooledContextsLockedPercentage + "%)");
									Engine.theApp.usageMonitor.setUsageCounter("[Pool] '" + poolNameWithPath + "' zombie contexts", pooledContextsZombie);
									Engine.theApp.usageMonitor.setUsageCounter("[Pool] '" + poolNameWithPath + "' to be created contexts", pooledContextsToCreate);
						}
					}
				}
			}

			for (Pair<Pool, Integer> pooledContextToCreate : pooledContextsToCreateSet) {
				if (!isRunning) return;
				String key = pooledContextToCreate.getKey().getNameWithPath();
				createPoolContext(pooledContextToCreate.getKey(), pooledContextToCreate.getValue());
				counters.put(key, counters.get(key)+1);
				if(timeout != -1 && (now = System.currentTimeMillis()) > timeout) break;
			}
			for (Entry<String, Integer> entry : counters.entrySet()) {
				if (!isRunning) return;
				Engine.theApp.usageMonitor.setUsageCounter("[Pool] '" + entry.getKey() + "' (re)created contexts", entry.getValue());
			}
		} catch (EngineException e) {
			Engine.logContextManager.error("An unexpected error has occured in the ContextManager vulture while managing the pool contexts.", e);
		}

		Engine.logContextManager.debug("Pools creation successfully finished");
	}

	private void managePoolContext(Project project, Connector connector, Pool pool, int contextNumber) {
		String projectName = project.getName();
		String connectorName = connector.getName();
		String poolName = pool.getName();
		String poolContextID = getPoolContextID(projectName, connectorName, poolName, "" + contextNumber);
		Engine.logContextManager.trace("Managing the context " + poolContextID);

		Context context = get(poolContextID);
		if (context != null) { // Context already created
			if (context.waitingRequests == 0) { // Context not currently used
				// Ignore locked contexts
				if (context.lockPooledContext) {
					pooledContextsLocked++;
					Engine.logContextManager.debug("Context has been locked; ignoring possible zombie state");
					return;
				}

				// Checking pool context state
				if (verifyPoolContext(context))
					return;

				Engine.logContextManager.debug("Zombie context => destroying it!");
				remove(context);
				pooledContextsZombie++;
			} else {
				Engine.logContextManager.debug("Aborting pool context analysis because the context is currently used");
				pooledContextsInUse++;
				return;
			}
		}

		// Context not yet created or removed (detected as a zombie context)
		pooledContextsToCreate++;
		pooledContextsToCreateSet.add(Pair.<Pool, Integer>of(pool, contextNumber));
	}

	private void createPoolContext(Pool pool, int contextNumber){
		try {
			if (!isRunning) return;
			Connector connector = pool.getConnector();
			Project project = connector.getProject();

			String poolContextID = getPoolContextID(project.getName(), connector.getName(), pool.getName(), "" + contextNumber);

			Engine.logContextManager.info("Creating context");
			Context context = get(poolContextID, contextNumber + "", project.getName());

			context.project = project;
			context.projectName = project.getName();
			//context.sequence = null;
			//context.sequenceName = null;
			context.setConnector(connector);
			context.pool = pool;
			context.poolContextNumber = contextNumber;
			context.transactionName = pool.getStartTransaction();
			if ((context.transactionName != null) && !context.transactionName.equals("")) {
				context.requestedObject = connector.getTransactionByName(context.transactionName);

				// For compatibility with older javelin projects, set the transaction context property
				context.transaction = (Transaction)context.requestedObject;

				Engine.logContextManager.debug("Launching the auto-start transaction \"" + context.transactionName + "\" for the context " + context.contextID);

				context.remoteAddr = "127.0.0.1";
				context.remoteHost = "localhost";
				context.userAgent = "Convertigo ContextManager pools launcher";

				try {
					if (!isRunning) return;
					PoolRequester poolRequester = new PoolRequester();
					poolRequester.processRequest(context);
				} catch (Exception e) {
					Engine.logContextManager.error("Unable to launch the context " + context.contextID, e);
				}
			}
		} catch (EngineException e) {
			Engine.logContextManager.error("An unexpected error has occured in the ContextManager vulture while creating the pool context.", e);
		}
	}

	public static String getPoolContextID(String projectName, String connectorName, String poolName, String sessionName) {
		return POOL_CONTEXT_ID_PREFIX + projectName + "/" + connectorName + "/" + poolName + "_" + sessionName;
	}

	private Context findPoolContext(String contextName, String projectName, String connectorName, String poolName) throws EngineException {
		Engine.logContextManager.debug("Trying to find a pooled context");
		Engine.logContextManager.debug("   contextName=" + contextName);
		Engine.logContextManager.debug("   projectName=" + projectName);
		Engine.logContextManager.debug("   connectorName=" + connectorName);
		Engine.logContextManager.debug("   poolName=" + poolName);

		// an unknown project or connector has no pool: the request fails on it later, as any request
		Project project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(projectName);
		if (project == null) {
			Engine.logContextManager.debug("No project '" + projectName + "'; aborting pool management");
			return null;
		}
		Connector connector;
		if (connectorName == null) {
			connector = project.getImplicitConnector();
			if (connector == null) {
				Engine.logContextManager.debug("No default connector nor single connector for project '" + projectName + "'; aborting pool management");
				return null;
			}
			connectorName = connector.getName();
		} else {
			try {
				connector = project.getConnectorByName(connectorName);
			} catch (RequestableUnavailableException e) {
				Engine.logContextManager.debug("No connector '" + connectorName + "'; aborting pool management");
				return null;
			}
		}

		// If we cannot find the pool, abort the process
		Pool pool = connector.getPoolByName(poolName);
		if (pool == null) {
			Engine.logContextManager.debug("No pool named '" + poolName + "'; aborting pool management");
			return null;
		}
		Engine.logContextManager.debug("Found pool=" + pool);
		pool.checkSymbols();

		String contextIDPrefix = ContextManager.getPoolContextID(projectName, connectorName, poolName, "");

		if (contextName != null && !contextName.equals("default") && !contextName.equals("default*")) {
			Engine.logContextManager.debug("Explicit pooled context '" + contextIDPrefix + contextName + "' has been required");
			Context context = get(contextIDPrefix + contextName);
			if (context == null) throw new EngineException("Explicit pooled context '" + contextIDPrefix + contextName + "' does not exist!");
			Engine.logContextManager.debug("context.waitingRequests=" + context.waitingRequests);
			Engine.logContextManager.debug("context.lockPooledContext=" + context.lockPooledContext);
			if (!context.lockPooledContext) throw new EngineException("Explicit pooled context '" + contextIDPrefix + contextName + "' has not been locked!");
			Engine.logContextManager.debug("The context has been previously locked and has been explicitely requested");
			return context;
		} else {
			Engine.logContextManager.debug("Searching for good candidate");
			for (Map.Entry<String, Context> entry : contexts.entrySet()) {
				Engine.logContextManager.debug("Analyzing context " + entry.getKey());
				if (entry.getKey().startsWith(contextIDPrefix)) {
					Context context = entry.getValue();

					Engine.logContextManager.debug("context.waitingRequests=" + context.waitingRequests);
					Engine.logContextManager.debug("context.lockPooledContext=" + context.lockPooledContext);

					if ((context.waitingRequests == 0) && (!context.lockPooledContext) && verifyPoolContext(context)) {
						Engine.logContextManager.debug("Good candidate for election: " + context.contextID);
						return entry.getValue();
					}
				}
			}
			throw new EngineException("No more available context on the pool " + poolName + "; please try again later.");
		}
	}

	private boolean verifyPoolContext(Context context) {
		JavelinConnector javelinConnector = (JavelinConnector) context.getConnector();

		if (javelinConnector == null) {
			return true;
		}

		// TODO: find why the javelin is null sometimes with pools
		if (javelinConnector.javelin == null) {
			return true;
		}

		Engine.logContextManager.trace("verifyPoolContext() context=" + context.contextID);
		Engine.logContextManager.trace("verifyPoolContext() connector=" + Integer.toHexString(javelinConnector.hashCode()));
		Engine.logContextManager.trace("verifyPoolContext() javelin=" + Integer.toHexString(javelinConnector.javelin.hashCode()));

		boolean isConnected = ((iJavelin) javelinConnector.javelin).isConnected();
		Engine.logContextManager.trace("verifyPoolContext() isConnected=" + isConnected);

		boolean isInExpectedScreenClass = true;
		String initialScreenClass = context.pool.getInitialScreenClass();
		String currentScreenClassName = "none";
		if (initialScreenClass.length() > 0) {
			ScreenClass currentScreenClass = javelinConnector.getCurrentScreenClass();
			currentScreenClassName = currentScreenClass.getName();
			isInExpectedScreenClass = initialScreenClass.equals(currentScreenClass.getName());
		}

		Engine.logContextManager.trace("verifyPoolContext() expected screen class: " + context.pool.getInitialScreenClass());
		Engine.logContextManager.trace("verifyPoolContext() current screen class: " + currentScreenClassName);
		Engine.logContextManager.trace("verifyPoolContext() isInExpectedScreenClass=" + isInExpectedScreenClass);

		boolean b = isConnected && isInExpectedScreenClass;
		if (!b) {
			Engine.logContextManager.warn("Zombie context detected! context: " + context.contextID);
		}
		return b;
	}

	private void clearOldLogs() {
		if (!EnginePropertiesManager.getPropertyAsBoolean(PropertyName.LOG_FILE_ENABLE)) {
			return;
		}
		SortedMap<Date, File> files = null;
		try (LogManager lm = new LogManager()) {
			lm.setDateStart(new Date(0));
			lm.setDateEnd(new Date());
			files = lm.getTimedFiles();
		} catch (Exception e) {
			System.out.println("clearOldLogs: [" + e.getClass() + "] " + e.getMessage());
		}

		if (files == null) {
			return;
		}

		int nb = EnginePropertiesManager.getPropertyAsInt(PropertyName.LOG4J_APPENDER_CEMSAPPENDER_MAXBACKUPINDEX);
		if ((nb = files.size() - nb) <= 0) {
			return;
		}

		StringBuilder sb = new StringBuilder("Purging old log files:");
		files.values().stream().limit(nb).forEachOrdered(toDelete ->
		sb.append("\n - " + toDelete + " is deleted: " + toDelete.delete())
				);
		if (!sb.isEmpty()) {
			Engine.logEngine.info(sb);
		}
	}

	private void verifyKeyExpiration() {
		try {
			Iterator<?> iter = KeyManager.keys.values().iterator();
			Key seKey = null;
			long now = System.currentTimeMillis()/(1000*3600*24);
			SimpleDateFormat formater = new SimpleDateFormat("dd/MM/yyyy");
			while (iter.hasNext()) {
				Key key = (Key) iter.next();

				if (key.emulatorID == com.twinsoft.api.Session.EmulIDSE) {
					// check (unlimited key or currentKey expiration date later than previous)
					if ((seKey == null) || (key.expiration == 0) || (key.expiration >= seKey.expiration)) {
						seKey = key;
					}
					continue; // skip overdated or overriden session key, only ONE is allowed
				}
			}

			iter = KeyManager.keys.values().iterator();
			while (iter.hasNext()) {
				Key key = (Key) iter.next();

				if (key.expiration > 0 && (key.emulatorID != com.twinsoft.api.Session.EmulIDSE || key == seKey)) {
					long nbDays = key.expiration - now;
					if (nbDays <= 28) {
						String expiDate = formater.format((long) key.expiration * 3600000 * 24);
						Engine.logEngine.error("Activation KEY [" + key.sKey + "] for '" + KeyManager.getEmulatorName(key.emulatorID) + "' will expire in " + nbDays + " days, the " + expiDate + ".\n"
								+ "Please renew licenses by sending a mail to: sales@convertigo.com\n"
								+ "Once keys are expired, Convertigo server failures can be expected.\n"
								+ "Renewal of activation key is at the responsibility of the customer.\n"
								+ "Convertigo shall not be responsible for non renewal of Keys due to late Purchase Orders.");
					}
				}
			}
		} catch (Exception e) {
			Engine.logEngine.error("Failed to check expiration of keys", e);
		}
	}
}
