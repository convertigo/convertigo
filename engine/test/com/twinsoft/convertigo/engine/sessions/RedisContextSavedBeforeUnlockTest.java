/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.sessions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.apache.log4j.Level;
import org.apache.log4j.Logger;
import org.hsqldb.jdbc.JDBCDriver;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.w3c.dom.Document;

import com.twinsoft.convertigo.beans.connectors.HttpConnector;
import com.twinsoft.convertigo.beans.connectors.SqlConnector;
import com.twinsoft.convertigo.beans.core.Connector;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.RequestableObject;
import com.twinsoft.convertigo.beans.transactions.SqlTransaction;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.ContextManager;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.FilePropertyManager;
import com.twinsoft.convertigo.engine.JdbcConnectionManager;
import com.twinsoft.convertigo.engine.PluginsManager;
import com.twinsoft.convertigo.engine.requesters.GenericRequester;
import com.twinsoft.convertigo.engine.requesters.InternalRequester;
import com.twinsoft.convertigo.engine.requesters.PoolRequester;
import com.twinsoft.convertigo.engine.servlets.SessionSerializationFilter;
import com.twinsoft.convertigo.engine.translators.Translator;
import com.twinsoft.convertigo.engine.util.XMLUtils;

/**
 * With the Redis session store, a context changed by a request is in the context store when its lock is released, and
 * is not saved again after: requests run through {@link SessionSerializationFilter} and the real
 * {@link GenericRequester} and {@link ContextManager}, on session and context stores kept in memory, with a lock per
 * context shared by all the requests as the Redis lock of the instances is.
 */
public class RedisContextSavedBeforeUnlockTest {
	private static final String COOKIE = "JSESSIONID";
	private static final String PROJECT = "ContextTest";
	private static RedisSessionConfiguration configuration;

	private MemoryContextStore contexts;
	private MemorySessionStore sessions;
	private TestContextManager manager;
	private String sessionId;

	@BeforeClass public static void configure() throws Exception {
		var logger = Logger.getLogger("redis-context-before-unlock-test");
		logger.setLevel(Level.ERROR);
		Engine.logRedis = Engine.logEngine = Engine.logContext = Engine.logContextManager = Engine.logStatistics
				= Engine.logUsageMonitor = Engine.logBeans = logger;
		EnginePropertiesManager.initProperties();
		configuration = RedisSessionConfiguration.fromProperties();
		Engine.isEngineMode();
		Engine.theApp = new Engine();
	}

	@Before public void redisStores() throws Exception {
		contexts = new MemoryContextStore();
		sessions = new MemorySessionStore();
		manager = new TestContextManager(contexts);
		manager.store(contexts);
		Engine.theApp.contextManager = manager;
		use(SessionStoreMode.redis, new RedisSessionProvider(sessions, configuration));
		sessionId = "session-" + System.nanoTime();
		sessions.create(sessionId);
	}

	@After public void reset() throws Exception {
		use(null, null);
	}

	private static void use(SessionStoreMode mode, SessionProvider provider) throws Exception {
		var sessionManager = ConvertigoHttpSessionManager.getInstance();
		var storeMode = ConvertigoHttpSessionManager.class.getDeclaredField("storeMode");
		storeMode.setAccessible(true);
		storeMode.set(sessionManager, mode);
		var providerField = ConvertigoHttpSessionManager.class.getDeclaredField("provider");
		providerField.setAccessible(true);
		providerField.set(sessionManager, provider);
	}

	/** Each saved state of a context, and the order of the saves and of the lock releases. */
	private static final class MemoryContextStore implements ContextStore {
		final Map<String, Map<String, Object>> data = new ConcurrentHashMap<>();
		final List<String> events = new CopyOnWriteArrayList<>();
		final List<Integer> ttls = new CopyOnWriteArrayList<>();
		final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();
		volatile Consumer<String> beforeRead = contextId -> {};

		@Override public Context read(String contextId) {
			beforeRead.accept(contextId);
			var stored = data.get(contextId);
			if (stored == null) {
				return null;
			}
			var context = new Context(contextId);
			context.name = (String) stored.get("name");
			context.lastAccessTime = (Long) stored.get("lastAccessTime");
			context.creationTime = (Long) stored.get("creationTime");
			if (stored.get("n") != null) {
				context.set("n", stored.get("n"));
			}
			if (stored.get(Context.SQL_TRANSACTION) != null) {
				context.set(Context.SQL_TRANSACTION, stored.get(Context.SQL_TRANSACTION));
			}
			return context;
		}

		@Override public synchronized void save(Context context, int ttlSeconds) {
			var stored = new HashMap<String, Object>();
			stored.put("name", context.name);
			stored.put("lastAccessTime", context.lastAccessTime);
			stored.put("creationTime", context.creationTime);
			stored.put("n", context.get("n"));
			stored.put(Context.SQL_TRANSACTION, context.get(Context.SQL_TRANSACTION));
			data.put(context.contextID, stored);
			ttls.add(ttlSeconds);
			var lock = locks.get(context.contextID);
			events.add((lock != null && lock.isHeldByCurrentThread() ? "save " : "unlocked save ") + context.contextID + " "
					+ context.get("n"));
		}

		@Override public void delete(String contextId) {
			data.remove(contextId);
			events.add("delete " + contextId);
		}

		@Override public void deleteBySessionPrefix(String sessionIdPrefix) {}
		@Override public void shutdown() {}

		synchronized void released(String contextId) {
			var stored = data.get(contextId);
			events.add("release " + contextId + " " + (stored == null ? null : stored.get("n")));
		}

		Object stored(String contextId, String name) {
			var stored = data.get(contextId);
			return stored == null ? null : stored.get(name);
		}

		long saves() {
			return events.stream().filter(e -> e.contains("save ")).count();
		}

		List<String> unlockedSaves() {
			return events.stream().filter(e -> e.startsWith("unlocked save ")).toList();
		}

		long savesAfterTheLastRelease() {
			int last = -1;
			for (int i = 0; i < events.size(); i++) {
				if (events.get(i).startsWith("release ")) {
					last = i;
				}
			}
			return events.subList(last + 1, events.size()).stream().filter(e -> e.contains("save ")).count();
		}
	}

	/** The real context manager, with a lock per context shared by all the requests, as the Redis lock is. */
	private static final class TestContextManager extends ContextManager {
		final Map<String, ReentrantLock> locks;
		final MemoryContextStore store;
		/** By context: runs once, before its next copy is put in the cache. */
		final Map<String, Runnable> beforeNextPut = new ConcurrentHashMap<>();

		TestContextManager(MemoryContextStore store) {
			this.store = store;
			locks = store == null ? new ConcurrentHashMap<>() : store.locks;
		}

		void store(ContextStore contextStore) throws Exception {
			var contextsField = ContextManager.class.getDeclaredField("contexts");
			contextsField.setAccessible(true);
			contextsField.set(this, new ConcurrentHashMap<String, Context>() {
				@Override public Context put(String id, Context context) {
					beforePut(id);
					return super.put(id, context);
				}
				@Override public Context putIfAbsent(String id, Context context) {
					beforePut(id);
					return super.putIfAbsent(id, context);
				}
				private void beforePut(String id) {
					var runnable = beforeNextPut.remove(id);
					if (runnable != null) {
						runnable.run();
					}
				}
			});
			var storeField = ContextManager.class.getDeclaredField("contextStore");
			storeField.setAccessible(true);
			storeField.set(this, contextStore);
			// read by the removal of a context that has a connector
			var devicePools = ContextManager.class.getDeclaredField("devicePools");
			devicePools.setAccessible(true);
			devicePools.set(this, new HashMap<>());
		}

		@Override public AutoCloseable lockContext(Context context) {
			return isDetached(context) ? super.lockContext(context) : lock(context.contextID);
		}

		@Override public AutoCloseable lockContext(String contextID) {
			return lock(contextID);
		}

		private AutoCloseable lock(String contextID) {
			var lock = locks.computeIfAbsent(contextID, id -> new ReentrantLock());
			lock.lock();
			return () -> {
				if (lock.getHoldCount() == 1 && store != null) {
					store.released(contextID);
				}
				lock.unlock();
			};
		}

		@Override public AutoCloseable tryLockContext(Context context, long timeoutMillis) {
			if (isDetached(context)) {
				return super.tryLockContext(context, timeoutMillis);
			}
			var lock = locks.computeIfAbsent(context.contextID, id -> new ReentrantLock());
			return lock.tryLock() ? lock::unlock : null;
		}

		@Override public void ifNotLockedHere(String contextID, Runnable runnable) {
			var lock = locks.computeIfAbsent(contextID, id -> new ReentrantLock());
			if (!lock.isLocked() && !lock.hasQueuedThreads() && lock.tryLock()) {
				try {
					runnable.run();
				} finally {
					lock.unlock();
				}
			}
		}

		@Override public boolean isLastHoldOfContextLock(String contextID) {
			var lock = locks.get(contextID);
			return lock == null || lock.getHoldCount() <= 1;
		}
	}

	/** The session hashes, each write recorded. */
	private static final class MemorySessionStore implements SessionStore {
		final Map<String, Map<String, String>> sessions = new ConcurrentHashMap<>();

		void create(String sessionId) {
			var now = Long.toString(System.currentTimeMillis());
			var fields = new ConcurrentHashMap<String, String>();
			fields.put(SessionStoreKeys.META_CREATION, now);
			fields.put(SessionStoreKeys.META_LAST_ACCESS, now);
			fields.put(SessionStoreKeys.META_MAX_INACTIVE, "1800");
			sessions.put(sessionId, fields);
		}

		@Override public SessionStoreMeta readMeta(String sessionId) {
			var fields = sessions.get(sessionId);
			if (fields == null) {
				return null;
			}
			var attributes = new HashMap<String, String>();
			for (var name : RedisSessionStore.PREFETCHED_ATTRIBUTES) {
				attributes.put(name, fields.get(name));
			}
			var now = System.currentTimeMillis();
			return new SessionStoreMeta(now, now, Integer.parseInt(fields.get(SessionStoreKeys.META_MAX_INACTIVE)), attributes);
		}
		@Override public String readAttribute(String sessionId, String name) {
			var fields = sessions.get(sessionId);
			return fields == null ? null : fields.get(name);
		}
		@Override public Set<String> readAttributeNames(String sessionId) {
			var fields = sessions.get(sessionId);
			return fields == null ? Set.of() : new HashSet<>(fields.keySet());
		}
		@Override public void writeDelta(String sessionId, Map<String, String> hset, Set<String> hdel, long ttlMillis) {
			var fields = sessions.computeIfAbsent(sessionId, id -> new ConcurrentHashMap<>());
			fields.putAll(hset);
			hdel.forEach(fields::remove);
		}
		@Override public void delete(String sessionId) { sessions.remove(sessionId); }
		@Override public void shutdown() {}
	}

	/** What a sequence does with its context locked, before it increments n. */
	private interface WhileLocked {
		void run(IncrRequester requester) throws Exception;
	}

	/** A sequence that increments the context variable n, as a requester of the engine runs it. */
	private static class IncrRequester extends GenericRequester {
		final HttpServletRequest request;
		final String contextName;
		final boolean requestKnownBeforeTheLock;
		final WhileLocked whileLocked;

		/**
		 * @param requestKnownBeforeTheLock as the internal requests (REST operations, calls of a sequence): the context
		 * has its HTTP request before its lock is taken, the context cache of the request is used; otherwise as the
		 * servlet requests, which set it in initContext
		 */
		IncrRequester(HttpServletRequest request, String contextName, boolean requestKnownBeforeTheLock, WhileLocked whileLocked) {
			this.request = request;
			this.contextName = contextName;
			this.requestKnownBeforeTheLock = requestKnownBeforeTheLock;
			this.whileLocked = whileLocked;
			this.projectName = PROJECT;
		}

		@Override public String getName() { return "IncrRequester"; }
		@Override public Context getContext() throws Exception {
			var session = request.getSession(true);
			var context = Engine.theApp.contextManager.get(this, contextName, session.getId(), null, PROJECT, null, "Incr");
			if (requestKnownBeforeTheLock) {
				context.setRequest(request);
			}
			return context;
		}
		@Override public void initContext(Context context) throws Exception {
			context.setRequest(request);
			super.initContext(context);
		}
		@Override protected void initInternalVariables() {}
		@Override public void preGetDocument() {}
		@Override public void setStyleSheet(Document document) {}
		@Override protected Object addStatisticsAsText(String stats, Object result) { return result; }
		@Override protected Object addStatisticsAsData(Object result) { return result; }
		@Override protected Object coreProcessRequest() throws Exception {
			if (whileLocked != null) {
				whileLocked.run(this);
			}
			var n = context.get("n");
			int next = (n == null ? 0 : ((Number) n).intValue()) + 1;
			context.set("n", next);
			return next;
		}
		@Override public Translator getTranslator() {
			return new Translator() {
				public void buildInputDocument(Context context, Object input) {}
				public Object buildOutputData(Context context, Object output) { return output; }
				public String getContextName(byte[] data) { return null; }
				public String getProjectName(byte[] data) { return PROJECT; }
			};
		}
	}

	/** A transaction step of a sequence, as the engine runs it: the context gets its request once it is locked. */
	private static class StepRequester extends InternalRequester {
		final HttpServletRequest request;
		final String contextName;
		final WhileStepLocked whileLocked;

		StepRequester(HttpServletRequest request, String contextName, WhileStepLocked whileLocked) throws Exception {
			super(new HashMap<>(Map.of("__project", PROJECT, "__removeContext", "false")), request);
			this.request = request;
			this.contextName = contextName;
			this.whileLocked = whileLocked;
		}

		@Override public Context getContext() throws Exception {
			initInternalVariables();
			return Engine.theApp.contextManager.get(this, contextName, request.getSession(true).getId(), null, PROJECT, null, "Incr");
		}
		@Override public void preGetDocument() {}
		@Override public void setStyleSheet(Document document) {}
		@Override protected Object addStatisticsAsText(String stats, Object result) { return result; }
		@Override protected Object addStatisticsAsData(Object result) { return result; }
		@Override protected Object coreProcessRequest() throws Exception {
			whileLocked.run(this);
			return null;
		}
		@Override public Translator getTranslator() {
			return new IncrRequester(null, null, false, null).getTranslator();
		}
	}

	private interface WhileStepLocked {
		void run(StepRequester requester) throws Exception;
	}

	private HttpServletRequest request(Map<String, String> parameters) {
		var attributes = new ConcurrentHashMap<String, Object>();
		var cookies = new Cookie[] { new Cookie(COOKIE, sessionId) };
		return (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { HttpServletRequest.class },
				(proxy, method, args) -> switch (method.getName()) {
					case "getAttribute" -> attributes.get((String) args[0]);
					case "setAttribute" -> { if (args[1] == null) attributes.remove(args[0]); else attributes.put((String) args[0], args[1]); yield null; }
					case "removeAttribute" -> { attributes.remove((String) args[0]); yield null; }
					case "getAttributeNames" -> Collections.enumeration(new ArrayList<>(attributes.keySet()));
					case "getParameter" -> parameters.get((String) args[0]);
					case "getCookies" -> cookies;
					case "getContextPath" -> "/convertigo";
					case "getRequestURI" -> "/convertigo/projects/" + PROJECT + "/.json";
					case "hashCode" -> System.identityHashCode(proxy);
					case "equals" -> proxy == args[0];
					case "toString" -> "test request";
					default -> defaultValue(method.getReturnType());
				});
	}

	private static HttpServletResponse response() {
		var writer = new PrintWriter(new StringWriter());
		return (HttpServletResponse) Proxy.newProxyInstance(RedisContextSavedBeforeUnlockTest.class.getClassLoader(),
				new Class<?>[] { HttpServletResponse.class }, (proxy, method, args) -> switch (method.getName()) {
					case "getWriter" -> writer;
					case "getCharacterEncoding" -> "UTF-8";
					case "hashCode" -> System.identityHashCode(proxy);
					case "equals" -> proxy == args[0];
					case "toString" -> "test response";
					default -> defaultValue(method.getReturnType());
				});
	}

	private static Object defaultValue(Class<?> type) {
		if (type == boolean.class) return false;
		if (type == int.class) return 0;
		if (type == long.class) return 0L;
		return null;
	}

	/** What the servlet does after its requester (another request meanwhile, end of the context...). */
	private interface AfterRequester {
		void run(HttpServletRequest request, Context context) throws Exception;
	}

	/** One request of the named context, through the filter, as GenericServlet runs it. */
	private Context incr(String contextName, boolean requestKnownBeforeTheLock, Map<String, String> parameters,
			WhileLocked whileLocked, AfterRequester after) throws Exception {
		Context[] context = new Context[1];
		FilterChain chain = (req, resp) -> {
			req.setAttribute("response", resp);
			try {
				var requester = new IncrRequester((HttpServletRequest) req, contextName, requestKnownBeforeTheLock, whileLocked);
				requester.processRequest(req);
				context[0] = requester.context;
				if (after != null) {
					after.run((HttpServletRequest) req, requester.context);
				}
				resp.getWriter().write("ok");
				resp.getWriter().flush();
			} catch (IOException | RuntimeException e) {
				throw e;
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		};
		new SessionSerializationFilter().doFilter(request(parameters), response(), chain);
		return context[0];
	}

	private Context incr(String contextName, boolean requestKnownBeforeTheLock) throws Exception {
		return incr(contextName, requestKnownBeforeTheLock, Map.of(), null, null);
	}

	private String contextId(String contextName) {
		return sessionId + "_" + contextName;
	}

	private static final boolean[] BOTH_KINDS = { false, true };

	@Test public void aContextIsInTheStoreWhenItsLockIsReleased() throws Exception {
		for (var requestKnownBeforeTheLock : BOTH_KINDS) {
			var name = "shared-" + requestKnownBeforeTheLock;
			incr(name, requestKnownBeforeTheLock);
			incr(name, requestKnownBeforeTheLock);
			var releases = contexts.events.stream().filter(e -> e.startsWith("release " + contextId(name))).toList();
			assertEquals(List.of("release " + contextId(name) + " 1", "release " + contextId(name) + " 2"), releases);
			assertEquals(2, contexts.stored(contextId(name), "n"));
		}
	}

	@Test public void aContextIsNotSavedAgainAfterItsLockIsReleased() throws Exception {
		for (var requestKnownBeforeTheLock : BOTH_KINDS) {
			contexts.events.clear();
			var name = "once-" + requestKnownBeforeTheLock;
			incr(name, requestKnownBeforeTheLock);
			assertEquals("a single save, before the lock is released (" + contexts.events + ")", 1, contexts.saves());
			assertEquals(0, contexts.savesAfterTheLastRelease());
			assertNull("evicted at the end of the request", manager.get(contextId(name)));
		}
	}

	@Test public void aRequestThatTookTheLockMeanwhileKeepsItsChange() throws Exception {
		for (var requestKnownBeforeTheLock : BOTH_KINDS) {
			var name = "meanwhile-" + requestKnownBeforeTheLock;
			incr(name, requestKnownBeforeTheLock, Map.of(), null, (request, context) -> {
				// the lock of the context is released, the response is not sent yet: the next request runs entirely
				var next = new Thread(() -> {
					try {
						incr(name, requestKnownBeforeTheLock);
					} catch (Exception e) {
						throw new RuntimeException(e);
					}
				});
				next.start();
				next.join();
			});
			assertEquals("the end of the first request does not overwrite the second one (" + contexts.events + ")", 2,
					contexts.stored(contextId(name), "n"));
		}
	}

	@Test public void concurrentIncrementsOfAContextVariableAreAllKept() throws Exception {
		var name = "concurrent";
		var threads = new ArrayList<Thread>();
		var failures = new CopyOnWriteArrayList<Throwable>();
		for (int t = 0; t < 8; t++) {
			int index = t;
			var thread = new Thread(() -> {
				for (int i = 0; i < 25; i++) {
					try {
						incr(name, (index + i) % 2 == 0);
					} catch (Throwable e) {
						failures.add(e);
					}
				}
			});
			threads.add(thread);
			thread.start();
		}
		for (var thread : threads) {
			thread.join();
		}
		assertTrue(failures.toString(), failures.isEmpty());
		assertEquals("a context is only saved with its lock", List.of(), contexts.unlockedSaves());
		assertEquals(200, contexts.stored(contextId(name), "n"));
	}

	@Test public void aRequestEndingWhileAnotherOneUsesTheContextDoesNotSaveIt() throws Exception {
		var name = "half-way";
		var id = contextId(name);
		var inside = new CountDownLatch(1);
		var firstOver = new CountDownLatch(1);
		var failures = new CopyOnWriteArrayList<Throwable>();
		var second = new Thread(() -> {
			try {
				incr(name, false, Map.of(), requester -> {
					inside.countDown();
					firstOver.await();
				}, null);
			} catch (Throwable e) {
				failures.add(e);
			}
		});
		incr(name, true, Map.of(), null, (request, context) -> {
			// the lock is released: the second request takes it, then this one ends
			second.start();
			inside.await();
		});
		// a request on another instance reads the context meanwhile, then waits for its lock
		var other = contexts.read(id);
		other.storedAccessTime = other.lastAccessTime;
		firstOver.countDown();
		second.join();
		assertTrue(failures.toString(), failures.isEmpty());
		assertEquals(2, contexts.stored(id, "n"));
		manager.refreshContextFromStoreIfNeeded(other);
		assertEquals("the request on the other instance sees what the second one changed", 2, other.get("n"));
	}

	@Test public void theEndOfARequestKeepsWhatAnotherInstanceSavedMeanwhile() throws Exception {
		// an internal request; a servlet request that calls a sequence in its own context
		for (var internal : BOTH_KINDS) {
			var name = "other-instance-" + internal;
			var id = contextId(name);
			WhileLocked call = internal ? null
					: requester -> new IncrRequester(requester.request, name, true, null).processRequest(requester.request);
			var otherInstance = Executors.newSingleThreadExecutor();
			try {
				var held = new AutoCloseable[1];
				var failures = new CopyOnWriteArrayList<Throwable>();
				var waiting = new Thread(() -> {
					try {
						incr(name, internal);
					} catch (Throwable e) {
						failures.add(e);
					}
				});
				incr(name, internal, Map.of(), call, (request, context) -> {
					// the lock is released: another instance takes it, and a request of this one waits for it
					held[0] = otherInstance.submit(() -> manager.lockContext(id)).get();
					waiting.start();
					while (!manager.locks.get(id).hasQueuedThreads()) {
						Thread.sleep(1);
					}
					var other = contexts.read(id);
					other.set("n", 100);
					other.lastAccessTime += 5;
					otherInstance.submit(() -> contexts.save(other, 300)).get();
				});
				assertEquals("the end of the first request does not overwrite it (" + contexts.events + ")", 100,
						contexts.stored(id, "n"));
				otherInstance.submit(() -> {
					held[0].close();
					return null;
				}).get();
				waiting.join();
				assertTrue(failures.toString(), failures.isEmpty());
				assertEquals(101, contexts.stored(id, "n"));
			} finally {
				otherInstance.shutdownNow();
			}
		}
	}

	@Test public void aRequestThatWaitedForItsContextIsFoundWhileItRuns() throws Exception {
		for (var requestKnownBeforeTheLock : BOTH_KINDS) {
			var name = "queued-" + requestKnownBeforeTheLock;
			var id = contextId(name);
			var found = new CopyOnWriteArrayList<Boolean>();
			var failures = new CopyOnWriteArrayList<Throwable>();
			var queued = new Thread(() -> {
				try {
					incr(name, requestKnownBeforeTheLock, Map.of(), requester -> {
						found.add(manager.get(id) == requester.context);
						// the sequence calls another one in its own context
						requester.context.set("n", 10);
						var inner = new IncrRequester(requester.request, name, true, null);
						inner.processRequest(requester.request);
						assertSame(requester.context, inner.context);
					}, null);
				} catch (Throwable e) {
					failures.add(e);
				}
			});
			incr(name, false, Map.of(), requester -> {
				queued.start();
				while (!manager.locks.get(id).hasQueuedThread(queued)) {
					Thread.sleep(1);
				}
			}, null);
			queued.join();
			assertTrue(failures.toString(), failures.isEmpty());
			assertEquals("an abort finds the running context", List.of(true), found);
			assertEquals(12, contexts.stored(id, "n"));
			assertNull("evicted at the end of the request", manager.get(id));
		}
	}

	@Test public void aSlowReadOfAContextDoesNotHoldTheRequestsOfTheOtherContexts() throws Exception {
		incr("slow", false);
		incr("other", false);
		var reading = new CountDownLatch(1);
		var otherOver = new CountDownLatch(1);
		var inTime = new CopyOnWriteArrayList<Boolean>();
		contexts.beforeRead = contextId -> {
			if (contextId.equals(contextId("slow")) && inTime.isEmpty()) {
				reading.countDown();
				try {
					inTime.add(otherOver.await(5, TimeUnit.SECONDS));
				} catch (InterruptedException e) {
					throw new IllegalStateException(e);
				}
			}
		};
		var failures = new CopyOnWriteArrayList<Throwable>();
		var slow = new Thread(() -> {
			try {
				incr("slow", false);
			} catch (Throwable e) {
				failures.add(e);
			}
		});
		slow.start();
		reading.await();
		incr("other", false);
		// a request of the same context, run entirely between the start and the end of the read
		contexts.data.get(contextId("slow")).put("n", 10);
		contexts.data.get(contextId("slow")).put("lastAccessTime", System.currentTimeMillis() + 5);
		otherOver.countDown();
		slow.join();
		assertTrue(failures.toString(), failures.isEmpty());
		assertEquals("the other context is served during the read", List.of(true), inTime);
		assertEquals(2, contexts.stored(contextId("other"), "n"));
		assertEquals(11, contexts.stored(contextId("slow"), "n"));
	}

	/** Runs a request that waits for the lock of its context while another instance, which holds it, does something. */
	private void incrWhileAnotherInstanceHolds(String name, boolean requestKnownBeforeTheLock, Runnable meanwhile) throws Exception {
		var failures = new CopyOnWriteArrayList<Throwable>();
		var waiting = new Thread(() -> {
			try {
				incr(name, requestKnownBeforeTheLock);
			} catch (Throwable e) {
				failures.add(e);
			}
		});
		// the other instance only shares the store and the locks with this one
		try (var lock = manager.lockContext(contextId(name))) {
			waiting.start();
			while (!manager.locks.get(contextId(name)).hasQueuedThread(waiting)) {
				Thread.sleep(1);
			}
			meanwhile.run();
		}
		waiting.join();
		assertTrue(failures.toString(), failures.isEmpty());
	}

	@Test public void aContextRemovedByAnotherInstanceDoesNotComeBack() throws Exception {
		for (var requestKnownBeforeTheLock : BOTH_KINDS) {
			var name = "removed-elsewhere-" + requestKnownBeforeTheLock;
			var id = contextId(name);
			incr(name, requestKnownBeforeTheLock);
			incr(name, requestKnownBeforeTheLock);
			assertEquals(2, contexts.stored(id, "n"));
			incrWhileAnotherInstanceHolds(name, requestKnownBeforeTheLock, () -> contexts.delete(id));
			assertEquals("a new context (" + contexts.events + ")", 1, contexts.stored(id, "n"));
			assertNull(manager.get(id));

			// removed, then created again by the other instance: its new context is the one used
			incrWhileAnotherInstanceHolds(name, requestKnownBeforeTheLock, () -> {
				contexts.delete(id);
				var other = new Context(id);
				other.name = name;
				other.lastAccessTime = System.currentTimeMillis() + 5;
				other.set("n", 100);
				contexts.save(other, 300);
			});
			assertEquals(101, contexts.stored(id, "n"));
		}
	}

	@SuppressWarnings("unchecked")
	@Test public void aContextIsRemovedAfterTheEndTransactionOfItsConnector() throws Exception {
		var id = contextId("ended");
		incr("ended", false, Map.of(), requester -> {
			var connector = new HttpConnector();
			connector.setName("connector");
			connector.setEndTransactionName("End");
			var opened = Context.class.getDeclaredField("opened_connectors");
			opened.setAccessible(true);
			((Collection<Connector>) opened.get(requester.context)).add(connector);
		}, (request, context) -> {
			assertNotNull(contexts.data.get(id));
			manager.remove(context);
		});
		assertTrue("saved by the end transaction (" + contexts.events + ")", contexts.events.contains("save " + id + " 1"));
		assertNull("the context does not come back with it (" + contexts.events + ")", contexts.data.get(id));
		assertNull(manager.get(id));
	}

	@Test public void theContextsOfAPoolStayOnTheirInstance() throws Exception {
		var context = new Context(ContextManager.getPoolContextID(PROJECT, "connector", "pool", "1"));
		context.name = "1";
		context.lastAccessTime = System.currentTimeMillis();
		manager.add(context);
		for (int i = 0; i < 2; i++) {
			// as its start transaction, which leaves its connection open in the context
			var requester = new PoolRequester() {
				@Override protected Object coreProcessRequest() {
					this.context.set("n", 1);
					return null;
				}
				@Override public Translator getTranslator() {
					return new IncrRequester(null, null, false, null).getTranslator();
				}
			};
			requester.processRequest(context);
			assertSame("ready for the requests that take a context of the pool", context, manager.get(context.contextID));
		}
		assertEquals("not saved for the other instances (" + contexts.events + ")", 0, contexts.saves());
		assertTrue(ContextManager.isLocalOnlyContextId(context.contextID));
		assertFalse(ContextManager.isLocalOnlyContextId(contextId("default")));
	}

	@Test public void aContextThatExpiresDuringItsRequestIsKeptByThisRequest() throws Exception {
		for (var requestKnownBeforeTheLock : BOTH_KINDS) {
			var name = "expired-meanwhile-" + requestKnownBeforeTheLock;
			var id = contextId(name);
			incr(name, requestKnownBeforeTheLock);
			incr(name, requestKnownBeforeTheLock, Map.of(), requester -> {
				contexts.data.remove(id);
				// the sequence calls another one in its own context
				var inner = new IncrRequester(requester.request, name, true, null);
				inner.processRequest(requester.request);
				assertSame(requester.context, inner.context);
			}, null);
			assertEquals(3, contexts.stored(id, "n"));
		}
	}

	@Test public void aContextRemovedAtTheEndOfTheRequestIsNotSaved() throws Exception {
		for (var requestKnownBeforeTheLock : BOTH_KINDS) {
			contexts.events.clear();
			var name = "removed-" + requestKnownBeforeTheLock;
			incr(name, requestKnownBeforeTheLock, Map.of("__removeContext", "true"), null,
					(request, context) -> manager.remove(context, request.getSession(false)));
			assertEquals("no save for a context that the end of the request removes (" + contexts.events + ")", 0,
					contexts.saves());
			assertNull(contexts.data.get(contextId(name)));
		}
	}

	@Test public void aContextKeptWithRemoveContextFalseIsSaved() throws Exception {
		for (var requestKnownBeforeTheLock : BOTH_KINDS) {
			contexts.events.clear();
			var name = "kept-" + requestKnownBeforeTheLock;
			incr(name, requestKnownBeforeTheLock, Map.of("__removeContext", "false"), null, null);
			assertEquals(1, contexts.stored(contextId(name), "n"));
			assertEquals(0, contexts.savesAfterTheLastRelease());
		}
	}

	@Test public void theNextRequesterOfTheSameRequestReadsAContextChangedMeanwhile() throws Exception {
		// as a REST operation after its authentication sequence: two requesters of the same context in one request
		var name = "two-requesters";
		var id = contextId(name);
		incr(name, true, Map.of(), null, (request, context) -> {
			// between the two, a request on another instance changes the context
			var other = contexts.read(id);
			other.set("n", 100);
			other.lastAccessTime = context.lastAccessTime + 5;
			contexts.save(other, 300);
			var second = new IncrRequester(request, name, true, null);
			assertEquals(101, second.processRequest(request));
		});
		assertEquals(101, contexts.stored(id, "n"));
	}

	@Test public void aRequestEndingWhileAnotherOneUsesTheContextLeavesItToIt() throws Exception {
		var name = "in-use";
		var id = contextId(name);
		incr(name, true);
		var inside = new java.util.concurrent.CountDownLatch(1);
		var firstOver = new java.util.concurrent.CountDownLatch(1);
		var failures = new CopyOnWriteArrayList<Throwable>();
		var second = new Thread(() -> {
			try {
				incr(name, true, Map.of(), requester -> {
					inside.countDown();
					firstOver.await();
					// a sequence called in the same context, after the end of the other request
					new IncrRequester(requester.request, name, true, null).processRequest(requester.request);
				}, null);
			} catch (Throwable e) {
				failures.add(e);
			}
		});
		incr(name, true, Map.of(), null, (request, context) -> {
			// the lock is released: the next request takes it, then this one ends
			second.start();
			inside.await();
		});
		firstOver.countDown();
		second.join();
		assertTrue(failures.toString(), failures.isEmpty());
		assertEquals("the called sequence and its caller worked on the same context", 4, contexts.stored(id, "n"));
	}

	@Test public void aContextCreatedByARequestIsReadAgainIfAnotherOneStoredItMeanwhile() throws Exception {
		var name = "created";
		var id = contextId(name);
		// a request on another instance holds the lock of the context
		var held = manager.lockContext(id);
		var failures = new CopyOnWriteArrayList<Throwable>();
		var waiting = new Thread(() -> {
			try {
				incr(name, false);
			} catch (Throwable e) {
				failures.add(e);
			}
		});
		waiting.start();
		// this request did not find the context in the store: it created it, and waits for its lock
		var lock = manager.locks.get(id);
		while (manager.get(id) == null || !lock.hasQueuedThreads()) {
			Thread.sleep(1);
		}
		var created = manager.get(id);
		// the other request stores the context, with the millisecond of its creation here as last access time
		var other = new Context(id);
		other.name = name;
		other.creationTime = created.creationTime;
		other.lastAccessTime = created.lastAccessTime;
		other.set("n", 5);
		contexts.save(other, 300);
		held.close();
		waiting.join();
		assertTrue(failures.toString(), failures.isEmpty());
		assertEquals("the request read the stored context before it changed it", 6, contexts.stored(id, "n"));
	}

	@Test public void eachSavedStateOfAContextHasItsOwnLastAccessTime() throws Exception {
		var name = "stamp";
		var id = contextId(name);
		incr(name, false);
		// another instance whose clock is ahead saved the context last
		var other = contexts.read(id);
		long ahead = System.currentTimeMillis() + 60_000;
		other.lastAccessTime = ahead;
		contexts.save(other, 300);
		incr(name, false);
		assertTrue("a newer state never has the stamp of an older one", (Long) contexts.stored(id, "lastAccessTime") > ahead);
		assertEquals(2, contexts.stored(id, "n"));
	}

	@Test public void aContextIsStoredForTheContextTimeoutWithinTheSessionOne() throws Exception {
		var context = new Context(contextId("ttl"));
		var session = new RequestScopedHttpSession(null, sessionId);
		session.setMaxInactiveInterval(1800);
		context.contextListSession = session;
		var project = new com.twinsoft.convertigo.beans.core.Project();
		context.project = project;
		assertEquals("the context timeout of the project", project.getContextTimeout(), invokeStoreTtl(context));
		session.setMaxInactiveInterval(60);
		assertEquals("within the session timeout", 60, invokeStoreTtl(context));
		context.contextListSession = null;
		assertEquals("without session: the default of the store", -1, invokeStoreTtl(context));
		incr("ttl-request", false);
		incr("ttl-request", true);
		assertEquals("a request saves its context for the timeout of its session, its project being unknown here",
				List.of(1800, 1800), contexts.ttls);
	}

	private int invokeStoreTtl(Context context) throws Exception {
		var method = ContextManager.class.getDeclaredMethod("storeTtlSeconds", Context.class);
		method.setAccessible(true);
		return (Integer) method.invoke(manager, context);
	}

	@Test public void theLockOfAContextIsReleasedByItsFirstHolder() throws Exception {
		use(SessionStoreMode.tomcat, new LegacySessionProvider());
		var tomcat = new ContextManager();
		var contextsField = ContextManager.class.getDeclaredField("contexts");
		contextsField.setAccessible(true);
		contextsField.set(tomcat, new ConcurrentHashMap<String, Context>());
		try (var outer = tomcat.lockContext("s_held")) {
			assertTrue(tomcat.isLastHoldOfContextLock("s_held"));
			try (var inner = tomcat.lockContext("s_held")) {
				assertFalse("a nested requester of the same context does not release it", tomcat.isLastHoldOfContextLock("s_held"));
			}
			assertTrue(tomcat.isLastHoldOfContextLock("s_held"));
		}
	}

	@Test public void whatNeedsAContextWithoutRequestIsNotRunWhileOneHoldsIt() throws Exception {
		use(SessionStoreMode.tomcat, new LegacySessionProvider());
		var tomcat = new ContextManager();
		var contextsField = ContextManager.class.getDeclaredField("contexts");
		contextsField.setAccessible(true);
		contextsField.set(tomcat, new ConcurrentHashMap<String, Context>());
		var runs = new ArrayList<String>();
		try (var lock = tomcat.lockContext("s_held")) {
			tomcat.ifNotLockedHere("s_held", () -> runs.add("held"));
			tomcat.ifNotLockedHere("s_other", () -> runs.add("other"));
		}
		tomcat.ifNotLockedHere("s_held", () -> runs.add("released"));
		assertEquals(List.of("other", "released"), runs);
	}

	private static final String SQL_URL = "jdbc:hsqldb:mem:contextconnections";
	private Project sqlProject;
	private Connection observer;

	/** A project with an SQL connector, whose contexts each load their copy, and its database. */
	private void sqlProject(boolean pool, boolean keepAlive, String url) throws Exception {
		sqlProject(pool, keepAlive, url, new SqlConnector());
	}

	private void sqlProject(boolean pool, boolean keepAlive, String url, SqlConnector connector) throws Exception {
		Engine.theApp.sqlConnectionManager = new JdbcConnectionManager();
		Engine.theApp.sqlConnectionManager.init();
		Engine.theApp.filePropertyManager = new FilePropertyManager();
		sqlProject = new Project() {
			@Override public ClassLoader getProjectClassLoader() { return RedisContextSavedBeforeUnlockTest.class.getClassLoader(); }
		};
		sqlProject.setName(PROJECT);
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager() {
			@Override public Project getOriginalProjectByName(String projectName) { return sqlProject; }
		};
		connector.setName("db");
		connector.setJdbcDriverClassName("org.hsqldb.jdbcDriver");
		connector.setJdbcURL(url);
		connector.setJdbcUserName("sa");
		connector.setConnectionPool(pool);
		connector.setKeepConnectionAliveAfterTransaction(keepAlive);
		sqlProject.add(connector);
		var user = new Properties();
		user.setProperty("user", "sa");
		observer = new JDBCDriver().connect(url, user);
		sql(observer, "CREATE TABLE T (N INTEGER)");
	}

	@After public void closeSqlProject() throws Exception {
		Engine.theApp.databaseObjectsManager = null;
		if (observer != null) {
			Engine.theApp.sqlConnectionManager.removeDatabasePools(sqlProject);
			try {
				sql(observer, "SHUTDOWN");
			} catch (SQLException e) {
				// a file database, already shut down with its pool
			}
			observer = null;
		}
	}

	private static void sql(Connection connection, String sql) throws SQLException {
		try (var statement = connection.createStatement()) {
			statement.execute(sql);
		}
	}

	private int count(String table) throws SQLException {
		return count(observer, table);
	}

	private static int count(Connection connection, String table) throws SQLException {
		try (var statement = connection.createStatement(); var result = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
			result.next();
			return result.getInt(1);
		}
	}

	/** The connection of the context, as a transaction gets it: its connector comes from the project the context holds. */
	private Connection connection(IncrRequester requester) throws Exception {
		if (requester.context.project == null) {
			requester.context.project = sqlProject.clone();
		}
		var connector = (SqlConnector) requester.context.loadConnector("db");
		if (connector.isClosed()) {
			connector.open();
		}
		return connector.connection;
	}

	/** The end of a request closes its connection, or gives it back to its pool, in another thread. */
	private static void waitClosed(Connection connection) throws Exception {
		for (int i = 0; i < 1000 && !connection.isClosed(); i++) {
			Thread.sleep(10);
		}
		assertTrue("connection left open", connection.isClosed());
	}

	/** The connections given back late are waited for: only that of the observer remains, or those of the pool, idle. */
	private void assertNoConnectionInUse(boolean pool) throws Exception {
		int inUse = -1;
		for (int i = 0; i < 500 && inUse != 0; i++) {
			Thread.sleep(20);
			inUse = 0;
			if (pool) {
				var pools = JdbcConnectionManager.class.getDeclaredField("databasePools");
				pools.setAccessible(true);
				for (var source : ((Map<?, ?>) pools.get(Engine.theApp.sqlConnectionManager)).values()) {
					inUse += (Integer) source.getClass().getMethod("getNumActive").invoke(source);
				}
			} else {
				inUse = count("INFORMATION_SCHEMA.SYSTEM_SESSIONS") - 1;
			}
		}
		assertEquals("connections left open", 0, inUse);
	}

	@Test(timeout = 60000) public void theDirectRequestsOfAContextGiveTheirConnectionBack() throws Exception {
		for (var pool : BOTH_KINDS) {
			sqlProject(pool, true, SQL_URL);
			for (int i = 0; i < 20; i++) {
				incr("connections", false, Map.of(), this::connection, null);
			}
			assertNoConnectionInUse(pool);
			closeSqlProject();
		}
	}

	@Test(timeout = 60000) public void whatARequestDidNotCommitIsRolledBackAtItsEnd() throws Exception {
		sqlProject(true, true, SQL_URL);
		incr("uncommitted", false, Map.of(), requester -> {
			var connection = connection(requester);
			connection.setAutoCommit(false);
			sql(connection, "INSERT INTO T VALUES (1)");
		}, null);
		assertNoConnectionInUse(true);
		assertEquals(0, count("T"));
	}

	@Test(timeout = 60000) public void aRequestThatWaitedForTheContextKeepsItsOwnConnection() throws Exception {
		sqlProject(true, true, SQL_URL);
		var name = "waiting-sql";
		var failures = new CopyOnWriteArrayList<Throwable>();
		var firstConnection = new AtomicReference<Connection>();
		var second = new Thread(() -> {
			try {
				incr(name, false, Map.of(), requester -> {
					var connection = connection(requester);
					waitClosed(firstConnection.get());
					sql(connection, "INSERT INTO T VALUES (2)");
				}, null);
			} catch (Throwable e) {
				failures.add(e);
			}
		});
		incr(name, false, Map.of(), requester -> {
			firstConnection.set(connection(requester));
			sql(firstConnection.get(), "INSERT INTO T VALUES (1)");
			// the second request has the same context object, and waits for its lock
			second.start();
			while (!manager.locks.get(contextId(name)).hasQueuedThreads()) {
				Thread.sleep(1);
			}
		}, null);
		second.join();
		assertEquals(List.of(), failures);
		assertEquals(2, count("T"));
		assertNoConnectionInUse(true);
	}

	@Test(timeout = 60000) public void theStepsOfASequenceKeepTheirTransactionDuringADirectRequest() throws Exception {
		sqlProject(true, true, SQL_URL);
		var name = "steps";
		incr(name, true, Map.of(), requester -> {
			var connection = connection(requester);
			connection.setAutoCommit(false);
			sql(connection, "INSERT INTO T VALUES (1)");
		}, (request, context) ->
			// the next step has found its context object, and does not have its lock yet, during the direct request
			new IncrRequester(request, name, true, requester -> connection(requester).commit()) {
				@Override public Context getContext() throws Exception {
					var found = manager.get(this, name, sessionId, null, PROJECT, null, "Incr");
					var direct = new Thread(() -> {
						try {
							incr(name, false, Map.of(), requester -> connection(requester), null);
						} catch (Exception e) {
							throw new RuntimeException(e);
						}
					});
					direct.start();
					direct.join();
					found.setRequest(request);
					return found;
				}
			}.processRequest(request));
		assertEquals("the insert of the first step is committed by the second one", 1, count("T"));
	}

	@Test(timeout = 60000) public void aContextToRemoveKeepsItsConnectionForItsEndTransaction() throws Exception {
		sqlProject(true, true, SQL_URL);
		incr("to-remove", false, Map.of("__removeContext", "true"), this::connection, (request, context) -> {
			// it is taken out of its connector before the end of the request, or not at all
			assertFalse(((SqlConnector) context.getConnector()).isClosed());
			((SqlConnector) context.getConnector()).close();
		});
	}

	@Test(timeout = 60000) public void theEndOfARequestLeavesThePoolAndTheDatabaseToTheOthers() throws Exception {
		// the pool of a connector that does not keep its connections alive; a file database without pool
		for (var pool : BOTH_KINDS) {
			var directory = Files.createTempDirectory("convertigo-context-connections-");
			sqlProject(pool, false, "jdbc:hsqldb:file:" + directory.resolve("demo"));
			incr("user", false, Map.of(), requester -> {
				var connection = connection(requester);
				var pools = JdbcConnectionManager.class.getDeclaredField("databasePools");
				pools.setAccessible(true);
				var before = Map.copyOf((Map<?, ?>) pools.get(Engine.theApp.sqlConnectionManager));
				var ending = new AtomicReference<Connection>();
				incr("ending", false, Map.of(), other -> ending.set(connection(other)), null);
				waitClosed(ending.get());
				sql(connection, "INSERT INTO T VALUES (1)");
				assertEquals(before, pools.get(Engine.theApp.sqlConnectionManager));
			}, null);
			assertNoConnectionInUse(pool);
			assertEquals(1, count("T"));
			closeSqlProject();
			try (var paths = Files.walk(directory)) {
				paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
			}
		}
	}

	private static void await(CountDownLatch latch) {
		// a driver may ignore the interruption of its thread
		for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10); latch.getCount() > 0 && System.nanoTime() < end;) {
			try {
				latch.await(10, TimeUnit.MILLISECONDS);
			} catch (InterruptedException e) {
				// still in the driver
			}
		}
		assertEquals("not reached within 10 s", 0, latch.getCount());
	}

	/** Its connections prepare a statement once the barrier is lifted. */
	public static final class BarrierDriver extends JDBCDriver {
		static volatile CountDownLatch reached;
		static volatile CountDownLatch lifted;
		static volatile Thread thread;

		@Override public Connection connect(String url, Properties info) throws SQLException {
			var connection = super.connect(url, info);
			return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { Connection.class },
					(proxy, method, args) -> {
						if (method.getName().equals("prepareStatement") && ((String) args[0]).startsWith("INSERT") && lifted != null) {
							thread = Thread.currentThread();
							reached.countDown();
							await(lifted);
						}
						try {
							return method.invoke(connection, args);
						} catch (java.lang.reflect.InvocationTargetException e) {
							throw e.getCause();
						}
					});
		}
	}

	/** Its transaction is about to open its connection when its timeout expires. */
	public static final class LateConnector extends SqlConnector {
		static volatile CountDownLatch cleaned;
		/** The connection string of the next transactions, as a call made inside the engine gives it. */
		static volatile String url;

		/** The timeout of a transaction, long until then, is counted once it runs: a loaded machine may start it late. */
		static void expire(Context context) throws EngineException {
			var thread = context.requestedObject.runningThread;
			try {
				var deadline = RequestableObject.RequestableThread.class.getDeclaredField("deadlineNanos");
				deadline.setAccessible(true);
				deadline.setLong(thread, System.nanoTime() + TimeUnit.SECONDS.toNanos(1));
			} catch (ReflectiveOperationException e) {
				throw new EngineException("No deadline", e);
			}
			synchronized (thread) {
				thread.notify();
			}
		}

		@Override public void prepareForTransaction(Context context) {
			// no license in the tests
			setCallJdbcURL(url);
		}

		@Override public PreparedStatement prepareStatement(String query, SqlTransaction.SqlQueryInfos infos)
				throws SQLException, ClassNotFoundException, EngineException {
			if (cleaned != null) {
				expire(context);
				await(cleaned);
			}
			return super.prepareStatement(query, infos);
		}

		@Override public synchronized void close() {
			super.close();
			if (cleaned != null) {
				cleaned.countDown();
			}
		}
	}

	/** Called by a handler of the transaction, which opens the connection by itself once its timeout has expired. */
	public static void lateHandler(Context context) throws Exception {
		if (LateConnector.cleaned != null) {
			LateConnector.expire(context);
			await(LateConnector.cleaned);
			var connector = (SqlConnector) context.getConnector();
			connector.open();
			connector.connection.setAutoCommit(false);
			sql(connector.connection, "INSERT INTO T VALUES (2)");
			BarrierDriver.thread = Thread.currentThread();
			BarrierDriver.reached.countDown();
			await(BarrierDriver.lifted);
			connector.connection.commit();
		}
	}

	/** The SQL transaction of the project, run by the engine in its own thread. */
	private void transaction(IncrRequester requester) throws Exception {
		transaction(requester, "insert");
	}

	private void transaction(GenericRequester requester, String name) throws Exception {
		var context = requester.context;
		context.project = context.project == null ? sqlProject.clone() : context.project;
		var transaction = ((SqlConnector) context.loadConnector("db")).getTransactionByName(name);
		context.requestedObject = context.transaction = transaction;
		transaction.context = context;
		transaction.run(requester, context);
	}

	@Test(timeout = 60000) public void aTransactionStillRunningAtTheEndOfItsRequestKeepsItsConnection() throws Exception {
		Engine.theApp.pluginsManager = new PluginsManager();
		sqlProject(true, true, SQL_URL, new LateConnector());
		var connector = (SqlConnector) sqlProject.getConnectorByName("db");
		connector.setJdbcDriverClassName(BarrierDriver.class.getName());
		connector.setJdbcURL(SQL_URL);
		connector.setSystemTablesQuery("SELECT TOP 1 * FROM INFORMATION_SCHEMA.SYSTEM_TABLES");
		var insert = new SqlTransaction();
		insert.setName("insert");
		insert.setSqlQuery("INSERT INTO T VALUES (1)");
		connector.add(insert);

		incr("ended", false, Map.of(), this::transaction, null);
		assertEquals(1, count("T"));
		assertNoConnectionInUse(true);

		// its connection is not given back at the end of an asynchronous call, even once the transaction is over
		var over = incr("async-over", false, Map.of(), requester -> {
			requester.context.isAsync = true;
			transaction(requester);
		}, null);
		assertFalse(((SqlConnector) over.getConnector()).isClosed());
		((SqlConnector) over.getConnector()).close();

		// in the driver after its timeout, in its handler after its timeout, in the driver with __async=true
		for (var kind : List.of("driver", "handler", "async")) {
			boolean async = kind.equals("async");
			insert.handlers = kind.equals("handler") ? "function onTransactionStarted() { Packages." + getClass().getName()
					+ ".lateHandler(context); }" : "";
			insert.setResponseTimeout(30);
			BarrierDriver.reached = new CountDownLatch(1);
			BarrierDriver.lifted = new CountDownLatch(1);
			LateConnector.cleaned = async ? null : new CountDownLatch(1);
			var opened = new AtomicReference<Connection>();
			int rows = count("T");
			var failures = new CopyOnWriteArrayList<Throwable>();
			try {
				var ended = incr("running-" + kind, false, Map.of(), requester -> {
					requester.context.isAsync = async;
					var run = new Thread(() -> {
						try {
							transaction(requester);
						} catch (Throwable e) {
							failures.add(e);
						}
					});
					run.start();
					if (!async) {
						run.join();
					}
					await(BarrierDriver.reached);
					opened.set(((SqlConnector) requester.context.getConnector()).connection);
				}, null);
				assertEquals(failures.toString(), async ? 0 : 1, failures.size());
				assertTrue(BarrierDriver.thread.isAlive());
				assertSame("the connection of the running transaction", opened.get(), ((SqlConnector) ended.getConnector()).connection);
				assertFalse(opened.get().isClosed());
			} finally {
				BarrierDriver.lifted.countDown();
				if (BarrierDriver.thread != null) {
					BarrierDriver.thread.join(10000);
				}
				BarrierDriver.lifted = null;
				LateConnector.cleaned = null;
			}
			assertFalse(BarrierDriver.thread.isAlive());
			if (kind.equals("handler")) {
				assertEquals("what the handler committed", rows + 1, count("T"));
			}
		}
	}

	private void sqlTransaction(String name, String query, int autoCommit) throws Exception {
		var transaction = new SqlTransaction();
		transaction.setName(name);
		transaction.setSqlQuery(query);
		transaction.setAutoCommit(autoCommit);
		sqlProject.getConnectorByName("db").add(transaction);
	}

	private void manualCommitProject() throws Exception {
		Engine.theApp.pluginsManager = new PluginsManager();
		sqlProject(true, true, SQL_URL, new LateConnector());
		// a table with changes that wait for their commit can be read, as in the usual databases
		sql(observer, "SET DATABASE TRANSACTION CONTROL MVCC");
		var devicePools = ContextManager.class.getDeclaredField("devicePools");
		devicePools.setAccessible(true);
		devicePools.set(manager, new HashMap<>());
		sqlTransaction("insert", "INSERT INTO T VALUES (1)", SqlTransaction.AUTOCOMMIT_OFF);
		sqlTransaction("commit", "COMMIT", SqlTransaction.AUTOCOMMIT_OFF);
		sqlTransaction("rollback", "ROLLBACK", SqlTransaction.AUTOCOMMIT_OFF);
		sqlTransaction("commitEach", "COMMIT", SqlTransaction.AUTOCOMMIT_EACH);
		sqlTransaction("rollbackEach", "ROLLBACK", SqlTransaction.AUTOCOMMIT_EACH);
		sqlTransaction("insertEnd", "INSERT INTO T VALUES (1)", SqlTransaction.AUTOCOMMIT_END);
		sqlTransaction("insertEach", "INSERT INTO T VALUES (1)", SqlTransaction.AUTOCOMMIT_EACH);
	}

	/** One request of the context, direct or as the step of a sequence, that runs this transaction. */
	private void call(String contextName, boolean step, String transaction) throws Exception {
		incr(contextName, step, Map.of(), requester -> transaction(requester, transaction), null);
	}

	/** One request of a sequence, that runs this transaction in a named context. */
	private void step(String contextName, String transaction) throws Exception {
		step("sequence", contextName, step -> transaction(step, transaction), null);
	}

	private void step(String sequence, String contextName, WhileStepLocked whileLocked, AfterRequester after) throws Exception {
		incr(sequence, false, Map.of(), requester -> new StepRequester(requester.request, contextName, whileLocked)
				.processRequest(), after);
	}

	/** A sequence ends while the step of another one waits for their named context, then a third one comes. */
	private void sequencesInOneNamedContext(String second, String third) throws Exception {
		var name = "named-" + third;
		var id = contextId(name);
		var thirdRuns = new CountDownLatch(1);
		var secondOver = new CountDownLatch(1);
		var failures = new CopyOnWriteArrayList<Throwable>();
		var held = new AtomicReference<AutoCloseable>();
		var waiting = new Thread(() -> {
			try {
				step("second", name, step -> transaction(step, second), (request, context) -> await(thirdRuns));
			} catch (Throwable e) {
				failures.add(e);
			} finally {
				secondOver.countDown();
			}
		});
		var last = new Thread(() -> {
			try {
				step("third", name, step -> {
					thirdRuns.countDown();
					await(secondOver);
					transaction(step, third);
				}, null);
			} catch (Throwable e) {
				failures.add(e);
			}
		});
		var executor = Executors.newSingleThreadExecutor();
		try {
			step("first", name, step -> transaction(step, "insertEach"), (request, context) -> {
				held.set(executor.submit(() -> manager.lockContext(id)).get());
				queue(waiting, id);
			});
			queue(last, id);
			executor.submit(() -> {
				held.get().close();
				return null;
			}).get();
			waiting.join();
			last.join();
		} finally {
			executor.shutdownNow();
		}
		assertEquals(List.of(), failures);
		assertNoConnectionInUse(true);
	}

	/** A step reads its named context just before it is evicted; another one reads it again while the first one takes it. */
	@Test(timeout = 60000) public void theCopyReadByAWaitingSequenceDoesNotReplaceTheRunningOne() throws Exception {
		manualCommitProject();
		var name = "named-copy";
		var id = contextId(name);
		step(name, "insertEach");
		var reads = new CountDownLatch(1);
		var runs = new CountDownLatch(1);
		var failures = new CopyOnWriteArrayList<Throwable>();
		var second = new Thread(() -> {
			try {
				step("second", name, step -> transaction(step, "insertEach"), null);
			} catch (Throwable e) {
				failures.add(e);
			}
		});
		incr("first", false, Map.of(), requester -> new StepRequester(requester.request, name, step -> {
			runs.countDown();
			while (!manager.locks.get(id).hasQueuedThread(second)) {
				Thread.sleep(1);
			}
			transaction(step, "insertEach");
		}) {
			@Override public Context getContext() throws Exception {
				var context = super.getContext();
				manager.evictFromCache(context, false);
				manager.beforeNextPut.put(id, () -> {
					reads.countDown();
					try {
						await(runs);
					} catch (Exception e) {
						failures.add(e);
					}
				});
				second.start();
				await(reads);
				return context;
			}
		}.processRequest(), null);
		second.join();
		assertEquals(List.of(), failures);
		assertNoConnectionInUse(true);
		assertEquals(3, count("T"));
	}

	private void queue(Thread thread, String contextId) throws Exception {
		thread.start();
		while (!manager.locks.get(contextId).hasQueuedThread(thread)) {
			Thread.sleep(1);
		}
	}

	@Test(timeout = 60000) public void theSequencesThatWaitForANamedContextGiveBackItsConnection() throws Exception {
		manualCommitProject();
		sequencesInOneNamedContext("insertEach", "insertEach");
		assertEquals(3, count("T"));
	}

	@Test(timeout = 60000) public void aTransactionLeftOpenIsEndedByASequenceThatWaitedForItsNamedContext() throws Exception {
		manualCommitProject();
		sequencesInOneNamedContext("insert", "commit");
		assertEquals(2, count("T"));
	}

	@Test(timeout = 30000) public void theSequencesGiveBackTheConnectionsOfTheirNamedContexts() throws Exception {
		manualCommitProject();
		int max = ((SqlConnector) sqlProject.getConnectorByName("db")).getJdbcMaxConnection();
		// this one has a transaction left open: it keeps its connection, whatever the others do
		step("open", "insert");
		var connector = (SqlConnector) manager.get(contextId("open")).getConnector();
		var connection = connector.connection;
		var failures = new CopyOnWriteArrayList<Throwable>();
		var threads = new ArrayList<Thread>();
		for (int t = 0; t < 4; t++) {
			int index = t;
			var thread = new Thread(() -> {
				try {
					for (int i = 0; i < max; i++) {
						step(i % 2 == 0 ? "named" : "named-" + index + "-" + i, "insertEach");
					}
				} catch (Throwable e) {
					failures.add(e);
				}
			});
			threads.add(thread);
			thread.start();
		}
		for (var thread : threads) {
			thread.join();
		}
		assertEquals(List.of(), failures);
		assertEquals(4 * max, count("T"));
		assertSame(connector, manager.get(contextId("open")).getConnector());
		assertSame(connection, connector.connection);
		assertFalse(connection.isClosed());
		step("open", "commit");
		assertEquals(4 * max + 1, count("T"));
		assertNoConnectionInUse(true);
	}

	@Test(timeout = 30000) public void aSequenceLeavesItsNamedContextToTheRequestThatTookIt() throws Exception {
		manualCommitProject();
		var executor = Executors.newSingleThreadExecutor();
		try {
			var held = new AtomicReference<AutoCloseable>();
			var opened = new AtomicReference<Connection>();
			var context = incr("taken", true, Map.of(), requester -> opened.set(connection(requester)), (request, ended) ->
				held.set(executor.submit(() -> manager.lockContext(contextId("taken"))).get()));
			assertSame(opened.get(), ((SqlConnector) context.getConnector()).connection);
			assertFalse(opened.get().isClosed());
			executor.submit(() -> {
				held.get().close();
				return null;
			}).get();
			((SqlConnector) context.getConnector()).close();
		} finally {
			executor.shutdownNow();
		}
	}

	private String pins() {
		return String.valueOf(sessions.sessions.get(sessionId).get(InstancePins.ATTRIBUTE));
	}

	@Test(timeout = 60000) public void aTransactionLeftOpenIsEndedByTheNextRequest() throws Exception {
		manualCommitProject();
		int rows = 0;
		for (var step : BOTH_KINDS) {
			var name = "manual-" + step;
			for (var end : List.of("commit", "commitEach", "rollback", "rollbackEach")) {
				call(name, step, "insert");
				assertNotNull("kept on this instance", manager.get(contextId(name)));
				assertTrue(pins(), pins().contains("c8o:sql:" + name));
				call(name, step, "insert");
				assertEquals("not committed yet", rows, count("T"));
				call(name, step, end);
				rows += end.startsWith("commit") ? 2 : 0;
				assertEquals(end, rows, count("T"));
				assertNull("evicted as the others", manager.get(contextId(name)));
				assertFalse(pins(), pins().contains("c8o:sql:" + name));
			}
		}
		call("auto", false, "insertEach");
		call("auto", false, "insertEnd");
		assertNull(manager.get(contextId("auto")));
		assertEquals(rows + 2, count("T"));
	}

	@Test(timeout = 60000) public void theCommitOfALostTransactionFails() throws Exception {
		manualCommitProject();
		call("lost", false, "insert");
		var elsewhere = new TestContextManager(contexts);
		elsewhere.store(contexts);
		Engine.theApp.contextManager = elsewhere;
		var error = assertThrows(RuntimeException.class, () -> call("lost", false, "commit"));
		assertTrue(error.toString(), error.toString().contains("is lost: its changes are rolled back"));
		assertFalse(pins(), pins().contains("c8o:sql:lost"));
		call("lost", false, "commit");

		// the loss told to another request, or a request without SQL here: the COMMIT or the ROLLBACK is refused too, once
		int rows = 0;
		for (var end : List.of("commit", "commitEach", "rollback", "rollbackEach")) {
			for (var first : List.of("insertEach", "insertEnd")) {
				var name = "lost-" + end + first;
				Engine.theApp.contextManager = manager;
				call(name, false, "insert");
				Engine.theApp.contextManager = elsewhere;
				incr(name, false);
				assertThrows(first, RuntimeException.class, () -> call(name, false, first));
				assertFalse(pins(), pins().contains("c8o:sql:" + name));
				call(name, false, first);
				call(name, false, first);
				error = assertThrows(end, RuntimeException.class, () -> call(name, false, end));
				assertTrue(error.toString(), error.toString().contains("is lost: its changes are rolled back"));
				// once: and the first instance, back, does not commit what it had left open
				Engine.theApp.contextManager = manager;
				call(name, false, end);
				rows += 2;
				assertEquals(rows, count("T"));
			}
		}
		// new changes left open are those that the COMMIT ends
		Engine.theApp.contextManager = manager;
		call("again", false, "insert");
		Engine.theApp.contextManager = elsewhere;
		assertThrows(RuntimeException.class, () -> call("again", false, "insertEach"));
		call("again", false, "insert");
		assertTrue(pins(), pins().contains("c8o:sql:again"));
		call("again", false, "commit");
		call("lost", false, "insertEach");
		assertEquals(rows += 2, count("T"));

		// the first instance answers again: what was said to be lost must not be committed
		Engine.theApp.contextManager = manager;
		call("lost", false, "insert");
		call("lost", false, "commit");
		call("again", false, "commit");
		assertEquals(rows + 1, count("T"));
		assertNoConnectionInUse(true);
	}

	@Test(timeout = 60000) public void aRequestWithoutSqlElsewhereLeavesTheOpenTransactionToItsInstance() throws Exception {
		manualCommitProject();
		call("held", false, "insert");
		var elsewhere = new TestContextManager(contexts);
		elsewhere.store(contexts);
		var instanceId = RedisInstanceDiscovery.class.getDeclaredField("localInstanceId");
		instanceId.setAccessible(true);
		var here = instanceId.get(null);
		try {
			instanceId.set(null, "elsewhere");
			Engine.theApp.contextManager = elsewhere;
			incr("held", false);
		} finally {
			instanceId.set(null, here);
			Engine.theApp.contextManager = manager;
		}
		assertTrue(pins(), pins().contains("c8o:sql:held"));
		call("held", false, "commit");
		assertEquals(1, count("T"));
		assertFalse(pins(), pins().contains("c8o:sql:held"));
	}

	@Test(timeout = 60000) public void theRemovalOfTheContextEndsItsOpenTransaction() throws Exception {
		manualCommitProject();
		call("removed", false, "insert");
		incr("removed", false, Map.of("__removeContext", "true"), null, (request, context) -> manager.remove(context));
		assertFalse(pins(), pins().contains("c8o:sql:removed"));
		assertNoConnectionInUse(true);
		assertEquals(0, count("T"));
		call("removed", false, "commit");
		assertEquals(0, count("T"));

		// a context that nobody uses any more gives its connection back too
		call("expired", false, "insert");
		expire("expired");
		assertNull(manager.get(contextId("expired")));
		assertNoConnectionInUse(true);
		assertEquals(0, count("T"));
		// without its context, the next request of this name frees the session
		contexts.delete(contextId("expired"));
		assertTrue(pins(), pins().contains("c8o:sql:expired"));
		call("expired", false, "insertEach");
		assertFalse(pins(), pins().contains("c8o:sql:expired"));
	}

	private void expire(String contextName) throws Exception {
		manager.get(contextId(contextName)).lastAccessTime = 1;
		var vulture = ContextManager.class.getDeclaredMethod("removeExpiredContexts");
		vulture.setAccessible(true);
		vulture.invoke(manager);
	}

	@Test(timeout = 60000) public void anExpiredContextTakenByARequestKeepsItsOpenTransaction() throws Exception {
		manualCommitProject();
		call("taken", false, "insert");
		var taken = new CountDownLatch(1);
		var swept = new CountDownLatch(1);
		var executor = Executors.newSingleThreadExecutor();
		try {
			// a request that has just taken the lock of the context
			var request = executor.submit(() -> {
				try (var lock = manager.lockContext(contextId("taken"))) {
					taken.countDown();
					await(swept);
				}
				return null;
			});
			await(taken);
			expire("taken");
			swept.countDown();
			request.get(10, TimeUnit.SECONDS);
		} finally {
			swept.countDown();
			executor.shutdownNow();
		}
		call("taken", false, "commit");
		assertEquals(1, count("T"));
	}

	/** The database closes the session of a transaction left open, between two of its queries. */
	@Test(timeout = 30000) public void theCommitAfterTheLossOfTheConnectionDoesNotKeepAPartOfTheChanges() throws Exception {
		manualCommitProject();
		call("cut", false, "insert");
		assertEquals(0, count("T"));
		var connection = ((SqlConnector) manager.get(contextId("cut")).getConnector()).connection;
		// as the drivers do once the database or the network has cut the connection
		((org.apache.tomcat.dbcp.dbcp2.DelegatingConnection<?>) connection).getInnermostDelegateInternal().close();
		assertTrue(connection.isClosed());
		int failed = 0;
		for (var transaction : List.of("insert", "commit")) {
			try {
				call("cut", false, transaction);
			} catch (RuntimeException e) {
				failed++;
			}
		}
		assertTrue("rows=" + count("T") + ", requests refused=" + failed, count("T") == 0 && failed > 0);
	}

	/** Its connections can be cut by the database: the driver knows it at once, or only once it uses them. */
	public static final class CutDriver extends JDBCDriver {
		static final Set<Connection> open = ConcurrentHashMap.newKeySet();
		static final Set<Connection> cut = ConcurrentHashMap.newKeySet();
		static volatile Supplier<SQLException> errorAtUse;
		/** The next statement prepared with this query comes after a cut. */
		static volatile String cutBefore;
		/** The database refuses the next commit, and rolls it back. */
		static volatile boolean refuseCommit;

		static void cut() throws SQLException {
			// the pool may open another one meanwhile, instead of a cut one given back: it stays known, for the next cut
			for (var connection : open) {
				open.remove(connection);
				cut.add(connection);
				connection.close();
			}
		}

		@Override public Connection connect(String url, Properties info) throws SQLException {
			var connection = super.connect(url, info);
			open.add(connection);
			return proxy(Connection.class, (proxy, method, args) -> {
				if (cutBefore != null && method.getName().equals("prepareStatement") && cutBefore.equals(args[0])) {
					cutBefore = null;
					cut();
				}
				if (refuseCommit && !connection.getAutoCommit() && (method.getName().equals("commit")
						|| method.getName().equals("setAutoCommit") && args[0].equals(true))) {
					refuseCommit = false;
					connection.rollback();
					throw new SQLException("refused commit", "23000");
				}
				if (cut.contains(connection) && errorAtUse != null) {
					switch (method.getName()) {
					case "isClosed":
						return false;
					case "prepareStatement":
						// as the drivers that prepare a query with its execution
						return proxy(PreparedStatement.class, (statement, call, values) -> {
							if (call.getName().equals("execute")) {
								cut.remove(connection);
								throw errorAtUse.get();
							}
							return null;
						});
					case "setAutoCommit":
						cut.remove(connection);
						throw errorAtUse.get();
					}
				}
				try {
					return method.invoke(connection, args);
				} catch (java.lang.reflect.InvocationTargetException e) {
					throw e.getCause();
				}
			});
		}

		private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
			return type.cast(Proxy.newProxyInstance(CutDriver.class.getClassLoader(), new Class<?>[] { type }, handler));
		}
	}

	private void theCutOfTheConnectionIsOnlyAnErrorInATransactionLeftOpen() throws Exception {
		manualCommitProject();
		var connector = (SqlConnector) sqlProject.getConnectorByName("db");
		connector.setJdbcDriverClassName(CutDriver.class.getName());
		connector.setJdbcURL(SQL_URL);
		connector.setSystemTablesQuery("SELECT TOP 1 * FROM INFORMATION_SCHEMA.SYSTEM_TABLES");
		sqlTransaction("select", "SELECT * FROM T", SqlTransaction.AUTOCOMMIT_OFF);
		var errors = new ArrayList<Supplier<SQLException>>();
		errors.add(null);
		errors.add(() -> new SQLNonTransientConnectionException("cut", "08000"));
		errors.add(() -> new SQLException("cut", "08006"));
		int rows = 0;
		for (var error : errors) {
			CutDriver.errorAtUse = error;
			var kind = "cut" + errors.indexOf(error) + "-";
			// without changes that wait for a COMMIT, the next query goes on with another connection
			for (var before : List.of(List.of("insertEach"), List.of("insertEnd"), List.of("select"), List.of("insert", "commit"),
					List.of("insert", "rollback"))) {
				var name = kind + String.join("-", before);
				for (var transaction : before) {
					call("cut", false, transaction);
				}
				CutDriver.cut();
				call("cut", false, "insertEach");
				rows += before.get(0).equals("select") || before.contains("rollback") ? 1 : 2;
				assertEquals(name, rows, count("T"));
			}
			for (var next : List.of("insert", "insertEach", "insertEnd", "select")) {
				var name = kind + "open-" + next;
				call("cut", false, "insert");
				CutDriver.cut();
				assertThrows(name, EngineException.class, () -> {
					try {
						call("cut", false, next);
					} catch (RuntimeException e) {
						throw e.getCause();
					}
				});
				call("cut", false, "commit");
				assertEquals(name, rows, count("T"));
				call("cut", false, "insertEach");
				assertEquals("the context is used again", ++rows, count("T"));
			}
		}
	}

	@Test(timeout = 60000) public void theCutOfTheConnectionIsOnlyAnErrorInATransactionLeftOpenWithRedis() throws Exception {
		theCutOfTheConnectionIsOnlyAnErrorInATransactionLeftOpen();
	}

	@Test(timeout = 60000) public void theCutOfTheConnectionIsOnlyAnErrorInATransactionLeftOpenWithoutRedis() throws Exception {
		tomcatStore();
		theCutOfTheConnectionIsOnlyAnErrorInATransactionLeftOpen();
	}

	/** The database cuts the connection between two queries of a transaction that commits at its end. */
	@Test(timeout = 60000) public void theCutBetweenTwoQueriesDoesNotKeepAPartOfTheChanges() throws Exception {
		manualCommitProject();
		var connector = (SqlConnector) sqlProject.getConnectorByName("db");
		connector.setJdbcDriverClassName(CutDriver.class.getName());
		connector.setJdbcURL(SQL_URL);
		connector.setSystemTablesQuery("SELECT TOP 1 * FROM INFORMATION_SCHEMA.SYSTEM_TABLES");
		var second = "INSERT INTO T VALUES (2)";
		sqlTransaction("changes", "INSERT INTO T VALUES (1);\n" + second, SqlTransaction.AUTOCOMMIT_END);
		sqlTransaction("read", "SELECT * FROM T;\n" + second, SqlTransaction.AUTOCOMMIT_END);
		sqlTransaction("each", "INSERT INTO T VALUES (1);\n" + second, SqlTransaction.AUTOCOMMIT_EACH);
		var errors = new ArrayList<Supplier<SQLException>>();
		errors.add(null);
		errors.add(() -> new SQLNonTransientConnectionException("cut", "08000"));
		errors.add(() -> new SQLException("cut", "08006"));
		int rows = 0;
		for (var error : errors) {
			var name = "cut" + errors.indexOf(error);
			CutDriver.errorAtUse = error;
			CutDriver.cutBefore = second;
			assertThrows(name, RuntimeException.class, () -> call("between", false, "changes"));
			assertNull(name, CutDriver.cutBefore);
			assertEquals(name, rows, count("T"));
			// nothing to lose: the query goes on with another connection
			CutDriver.cutBefore = second;
			call("between", false, "read");
			assertEquals(name, ++rows, count("T"));
			CutDriver.cutBefore = second;
			call("between", false, "each");
			assertNull(name, CutDriver.cutBefore);
			assertEquals(name, rows += 2, count("T"));
			call("between", false, "changes");
			assertEquals("the context is used again", rows += 2, count("T"));
		}
	}

	/** What a request left open is committed by the next transaction of another mode, whatever its number of queries. */
	@Test(timeout = 60000) public void aTransactionLeftOpenIsCommittedByAnotherOneWithSeveralQueries() throws Exception {
		manualCommitProject();
		sqlTransaction("read", "(SELECT * FROM T)", SqlTransaction.AUTOCOMMIT_OFF);
		int id = 0, rows = 0;
		for (var mode : List.of(SqlTransaction.AUTOCOMMIT_EACH, SqlTransaction.AUTOCOMMIT_END)) {
			for (var queries : List.of("SELECT * FROM T;\nINSERT INTO T VALUES (2)", "INSERT INTO T VALUES (2);\nSELECT * FROM T",
					"INSERT INTO T VALUES (2);\nCOMMIT;\nSELECT * FROM T", "SELECT * FROM T;\nSELECT * FROM T;\nINSERT INTO T VALUES (2)")) {
				sqlTransaction("several" + ++id, queries, mode);
				var several = "several" + id;
				for (var before : List.of("insert", "read")) {
					for (var step : BOTH_KINDS) {
						var name = before + ", mode " + mode + ", " + queries + ", " + step;
						call("next", step, before);
						assertTrue(name, pins().contains("c8o:sql:next"));
						assertEquals(name, rows, count("T"));
						call("next", step, several);
						rows += before.equals("insert") ? 2 : 1;
						assertEquals(name, rows, count("T"));
						assertFalse(name, pins().contains("c8o:sql:next"));
						call("next", step, "commit");
						assertEquals(name, rows, count("T"));
					}
				}
			}
		}
		// the same with several transactions in one request, as the steps of a sequence
		for (var next : List.of("insertEach", "insertEnd")) {
			call("steps", false, "insert");
			incr("steps", false, Map.of(), requester -> {
				transaction(requester, next);
				transaction(requester, next);
				transaction(requester, "commit");
			}, null);
			assertEquals(next, rows += 3, count("T"));
		}
		assertNoConnectionInUse(true);
	}

	/** The next transaction of another mode tells the loss of what was left open, until it has really committed it. */
	@Test(timeout = 60000) public void theLossBeforeTheCommitOfATransactionLeftOpenIsTold() throws Exception {
		manualCommitProject();
		var connector = (SqlConnector) sqlProject.getConnectorByName("db");
		connector.setJdbcDriverClassName(CutDriver.class.getName());
		connector.setJdbcURL(SQL_URL);
		connector.setSystemTablesQuery("SELECT TOP 1 * FROM INFORMATION_SCHEMA.SYSTEM_TABLES");
		var second = "INSERT INTO T VALUES (2)";
		sqlTransaction("each", "SELECT * FROM T;\n" + second, SqlTransaction.AUTOCOMMIT_EACH);
		sqlTransaction("end", "SELECT * FROM T;\n" + second, SqlTransaction.AUTOCOMMIT_END);
		var errors = new ArrayList<Supplier<SQLException>>();
		errors.add(null);
		errors.add(() -> new SQLNonTransientConnectionException("cut", "08000"));
		errors.add(() -> new SQLException("cut", "08006"));
		int rows = 0;
		for (var error : errors) {
			CutDriver.errorAtUse = error;
			for (var next : List.of("each", "end")) {
				var name = next + ", cut" + errors.indexOf(error);
				// cut before the first query
				call("told", false, "insert");
				CutDriver.cut();
				assertThrows(name, RuntimeException.class, () -> call("told", false, next));
				assertEquals(name, rows, count("T"));
				// cut before the second one: only the auto-commit has already committed what was left open
				call("told", false, "insert");
				CutDriver.cutBefore = second;
				incr("told", false, Map.of(), requester -> {
					if (next.equals("each")) {
						transaction(requester, next);
						transaction(requester, "commit");
					} else {
						assertThrows(name, EngineException.class, () -> transaction(requester, next));
						var lost = assertThrows(name, EngineException.class, () -> transaction(requester, "commit"));
						assertTrue(lost.toString(), lost.toString().contains("is lost: its changes are rolled back"));
					}
				}, null);
				assertNull(name, CutDriver.cutBefore);
				assertEquals(name, rows += next.equals("each") ? 2 : 0, count("T"));
			}
		}
		// refused by the database, without a cut
		for (var next : List.of("each", "end", "insertEach", "insertEnd")) {
			call("told", false, "insert");
			CutDriver.refuseCommit = true;
			incr("told", false, Map.of(), requester -> {
				if (next.endsWith("ach")) {
					var lost = assertThrows(next, EngineException.class, () -> transaction(requester, next));
					assertTrue(lost.toString(), lost.getCause().toString().contains("its changes are rolled back"));
				} else {
					transaction(requester, next);
					var answer = XMLUtils.prettyPrintDOM(requester.context.outputDocument);
					assertTrue(answer, answer.contains("refused commit"));
				}
				assertThrows(next, EngineException.class, () -> transaction(requester, "commit"));
			}, null);
			assertFalse(next, CutDriver.refuseCommit);
			assertEquals(next, rows, count("T"));
		}
		// the instance that held it is gone
		var elsewhere = new TestContextManager(contexts);
		elsewhere.store(contexts);
		for (var next : List.of("each", "end")) {
			Engine.theApp.contextManager = manager;
			call("gone" + next, false, "insert");
			Engine.theApp.contextManager = elsewhere;
			var lost = assertThrows(next, RuntimeException.class, () -> call("gone" + next, false, next));
			assertTrue(lost.toString(), lost.toString().contains("is lost: its changes are rolled back"));
			assertEquals(next, rows, count("T"));
		}
	}

	private void theChangeOfTheConnectionStringOnlyLosesWhatWaitsForItsCommit() throws Exception {
		manualCommitProject();
		var select = "SELECT * FROM T";
		var reads = List.of(select, "(SELECT * FROM T)", "/* a */ SELECT * FROM T", "WITH A AS (SELECT * FROM T) SELECT * FROM A");
		for (var query : reads) {
			sqlTransaction("read" + reads.indexOf(query), query, SqlTransaction.AUTOCOMMIT_OFF);
		}
		sqlTransaction("severalEach", select + ";\nINSERT INTO T VALUES (2)", SqlTransaction.AUTOCOMMIT_EACH);
		sqlTransaction("severalEnd", select + ";\nINSERT INTO T VALUES (2)", SqlTransaction.AUTOCOMMIT_END);
		var user = new Properties();
		user.setProperty("user", "sa");
		var urls = List.of("jdbc:hsqldb:mem:firstuser", "jdbc:hsqldb:mem:seconduser");
		var databases = new ArrayList<Connection>();
		try {
			for (var url : urls) {
				databases.add(new JDBCDriver().connect(url, user));
				sql(databases.get(databases.size() - 1), "CREATE TABLE T (N INTEGER)");
				sql(databases.get(databases.size() - 1), "SET DATABASE TRANSACTION CONTROL MVCC");
			}
			int[] rows = new int[2];
			// nothing waits for its commit: each call goes to its own database
			var before = new ArrayList<List<String>>(List.of(List.of("insertEach"), List.of("insertEnd"), List.of("severalEach"),
					List.of("severalEnd"), List.of("insert", "commit"), List.of("insert", "rollback"), List.of("read1", "insertEach"),
					List.of("read1", "insertEnd")));
			for (var query : reads) {
				before.add(List.of("read" + reads.indexOf(query)));
			}
			for (var transactions : before) {
				for (var next : List.of("insertEach", "insertEnd", "severalEach", "severalEnd", "read0", "read1", "commit")) {
					for (int i = 0; i < 2; i++) {
						LateConnector.url = urls.get(i);
						for (var transaction : transactions) {
							call("url", false, transaction);
						}
						rows[i] += transactions.contains("rollback") || transactions.get(transactions.size() - 1).startsWith("read") ? 0 : 1;
						LateConnector.url = urls.get(1 - i);
						call("url", false, next);
						rows[1 - i] += next.startsWith("insert") || next.startsWith("several") ? 1 : 0;
						assertEquals(transactions + ", " + next, rows[0], count(databases.get(0), "T"));
						assertEquals(transactions + ", " + next, rows[1], count(databases.get(1), "T"));
					}
				}
			}
			// a change waits for its commit: its loss is told, and the next call goes to its database
			for (var transactions : List.of(List.of("insert"), List.of("insert", "read1"), List.of("read1", "insert"))) {
				for (var next : List.of("insert", "insertEach", "insertEnd", "severalEach", "severalEnd", "read0", "read1", "commit", "rollback")) {
					var name = transactions + ", " + next;
					LateConnector.url = urls.get(0);
					for (var transaction : transactions) {
						call("url", false, transaction);
					}
					// the same string changes nothing
					call("url", false, "read1");
					LateConnector.url = urls.get(1);
					var lost = assertThrows(name, RuntimeException.class, () -> call("url", false, next));
					var text = new java.io.StringWriter();
					lost.printStackTrace(new java.io.PrintWriter(text));
					assertTrue(text.toString(), text.toString().contains("left open is over: its changes are rolled back"));
					assertTrue(text.toString(), text.toString().contains("connection string"));
					assertEquals(name, rows[0], count(databases.get(0), "T"));
					assertEquals(name, rows[1], count(databases.get(1), "T"));
					call("url", false, "insertEach");
					assertEquals(name, ++rows[1], count(databases.get(1), "T"));
				}
			}
			assertEquals("the database of the connector is not used", 0, count("T"));
		} finally {
			LateConnector.url = null;
			for (var database : databases) {
				sql(database, "SHUTDOWN");
			}
		}
	}

	@Test(timeout = 60000) public void theChangeOfTheConnectionStringOnlyLosesWhatWaitsForItsCommitWithRedis() throws Exception {
		theChangeOfTheConnectionStringOnlyLosesWhatWaitsForItsCommit();
	}

	@Test(timeout = 60000) public void theChangeOfTheConnectionStringOnlyLosesWhatWaitsForItsCommitWithoutRedis() throws Exception {
		tomcatStore();
		theChangeOfTheConnectionStringOnlyLosesWhatWaitsForItsCommit();
	}

	/** One call for each transaction, with this connection string, or none. */
	private void calls(String url, String... transactions) throws Exception {
		LateConnector.url = url;
		for (var transaction : transactions) {
			call("own", false, transaction);
		}
	}

	private void aCallUsesTheDatabaseOfItsOwnConnectionString() throws Exception {
		manualCommitProject();
		var connector = (SqlConnector) sqlProject.getConnectorByName("db");
		connector.setJdbcDriverClassName(CutDriver.class.getName());
		connector.setJdbcURL(SQL_URL);
		connector.setSystemTablesQuery("SELECT TOP 1 * FROM INFORMATION_SCHEMA.SYSTEM_TABLES");
		sqlTransaction("read", "SELECT * FROM T", SqlTransaction.AUTOCOMMIT_OFF);
		var other = "jdbc:hsqldb:mem:ownstring";
		var user = new Properties();
		user.setProperty("user", "sa");
		var database = new JDBCDriver().connect(other, user);
		try {
			sql(database, "CREATE TABLE T (N INTEGER)");
			sql(database, "SET DATABASE TRANSACTION CONTROL MVCC");
			int declared = 0, others = 0;
			for (var before : List.of("insertEach", "insertEnd", "read")) {
				for (var next : List.of("insertEach", "insertEnd")) {
					// the declared string, in the same context
					calls(other, before);
					others += before.equals("read") ? 0 : 1;
					calls(SQL_URL, next, next);
					declared += 2;
					assertEquals(before + ", " + next, declared, count("T"));
					// no string, in another context, then in another one that had its connection before
					for (var context : List.of("new-" + before + next, "kept")) {
						for (var none : new String[] {null, ""}) {
							calls(other, before);
							others += before.equals("read") ? 0 : 1;
							LateConnector.url = none;
							call(context, false, next);
							assertEquals(context, ++declared, count("T"));
							assertEquals(context, others, count(database, "T"));
						}
					}
				}
			}
			// a sequence gives the string to its first call only
			for (var mode : List.of("insertEach", "insertEnd", "insert")) {
				incr("sequence", false, Map.of(), requester -> {
					for (int i = 0; i < 3; i++) {
						LateConnector.url = i == 0 ? other : null;
						transaction(requester, i == 2 ? mode.equals("insert") ? "commit" : "read" : mode);
					}
				}, null);
				others += 2;
				assertEquals(mode, declared, count("T"));
				assertEquals(mode, others, count(database, "T"));
			}
			// so do the calls that go on with what is left open
			calls(other, "insert");
			calls(null, "read", "insert", "commit");
			others += 2;
			calls(other, "insert");
			calls(null, "rollback");
			calls(SQL_URL, "insertEach");
			declared++;
			assertEquals(declared, count("T"));
			assertEquals(others, count(database, "T"));
			// another string while changes wait for their commit: their loss is told, then the next call goes to its database
			calls(other, "insert");
			var lost = assertThrows(RuntimeException.class, () -> calls(SQL_URL, "insertEach"));
			var text = new java.io.StringWriter();
			lost.printStackTrace(new java.io.PrintWriter(text));
			assertTrue(text.toString(), text.toString().contains("its changes are rolled back"));
			calls(SQL_URL, "insertEach");
			assertEquals(++declared, count("T"));
			assertEquals(others, count(database, "T"));
			// a cut before or during a query: it goes on with another connection to the same database
			CutDriver.errorAtUse = () -> new SQLNonTransientConnectionException("cut", "08000");
			for (var next : List.of("insertEach", "insertEnd", "insert")) {
				for (var url : List.of(other, SQL_URL)) {
					for (var during : List.of(false, true)) {
						calls(url, "insertEach");
						if (during) {
							CutDriver.cutBefore = "INSERT INTO T VALUES (1)";
						} else {
							CutDriver.cut();
						}
						calls(url, next);
						if (next.equals("insert")) {
							calls(url, "commit");
						}
						others += url.equals(other) ? 2 : 0;
						declared += url.equals(other) ? 0 : 2;
						assertEquals(next + ", " + url + ", " + during, declared, count("T"));
						assertEquals(next + ", " + url + ", " + during, others, count(database, "T"));
					}
				}
			}
		} finally {
			sql(database, "SHUTDOWN");
			LateConnector.url = null;
			CutDriver.errorAtUse = null;
			CutDriver.cutBefore = null;
			CutDriver.cut.clear();
			CutDriver.open.clear();
		}
	}

	@Test(timeout = 60000) public void aCallUsesTheDatabaseOfItsOwnConnectionStringWithRedis() throws Exception {
		aCallUsesTheDatabaseOfItsOwnConnectionString();
	}

	@Test(timeout = 60000) public void aCallUsesTheDatabaseOfItsOwnConnectionStringWithoutRedis() throws Exception {
		tomcatStore();
		aCallUsesTheDatabaseOfItsOwnConnectionString();
	}

	@Test public void theReadsLeaveNothingToCommit() throws Exception {
		var transaction = new SqlTransaction();
		for (var query : List.of("SELECT 1", "select * from t for update", "SELECT * INTO u FROM t", "(SELECT 1) UNION (SELECT 2)",
				" ( ( select 1))", "/* a */ SELECT 1;", "/* a */(/* b */ SELECT 1)", "/*+ hint */\nSELECT 1", "SHOW TABLES",
				"WITH a AS (SELECT 1) SELECT * FROM a", "with recursive a as (select 1) select updated, insert_date from a")) {
			assertTrue(query, transaction.new SqlQueryInfos(query, transaction, false).isRead());
		}
		for (var query : List.of("INSERT INTO t SELECT 1", "UPDATE t SET n = 1", "SET x = 1", "CREATE TABLE u (n INT)", "{call p()}", "CALL p()",
				"DO 1", "(SELECTED", "/* SELECT */ SET x = 1", "/*! SET x = 1 */ SELECT 1", "/*!50000 DROP TABLE t */", "/*! SELECT */ 1",
				"/*M! SELECT */ 1", "/* a SELECT 1", "/* a */ SELECT * INTO u FROM t", "(SELECT * FROM t FOR UPDATE)", "(SELECT 1); SET x = 1",
				"WITH a AS (INSERT INTO t VALUES (1) RETURNING n) SELECT * FROM a", "WITH a AS (SELECT 1) UPDATE t SET n = 1",
				"WITH a AS (SELECT 1) DELETE FROM t", "WITH a AS (SELECT 1) MERGE INTO t USING a", "WITH a AS (SELECT 1) SELECT * INTO u FROM a")) {
			assertFalse(query, transaction.new SqlQueryInfos(query, transaction, false).isRead());
		}
	}

	/**
	 * At the end of its transaction, a read is not a change: a lost connection is replaced without an error. Left open, only
	 * a plain SELECT is not: the connection given back would roll back what another query did, even one that tells no row.
	 */
	@Test(timeout = 60000) public void theCutAfterAReadIsNotAnErrorAtTheEndOfItsTransaction() throws Exception {
		manualCommitProject();
		var connector = (SqlConnector) sqlProject.getConnectorByName("db");
		connector.setJdbcDriverClassName(CutDriver.class.getName());
		connector.setJdbcURL(SQL_URL);
		connector.setSystemTablesQuery("SELECT TOP 1 * FROM INFORMATION_SCHEMA.SYSTEM_TABLES");
		sql(observer, "INSERT INTO T VALUES (0)");
		var last = "INSERT INTO T VALUES (2)";
		var select = "SELECT * FROM T";
		var reads = List.of(select, "/* a */ SELECT * FROM T", "(SELECT * FROM T)", "WITH A AS (SELECT * FROM T) SELECT * FROM A");
		var others = List.of("UPDATE T SET N = N", "DELETE FROM T", "INSERT INTO T SELECT N FROM T", "SET SCHEMA PUBLIC",
				"UPDATE T SET N = 5 WHERE N = -1", "DELETE FROM T WHERE N = -1", "INSERT INTO T SELECT N FROM T WHERE N = -1");
		var errors = new ArrayList<Supplier<SQLException>>();
		errors.add(null);
		errors.add(() -> new SQLNonTransientConnectionException("cut", "08000"));
		errors.add(() -> new SQLException("cut", "08006"));
		int id = 0, rows = 1;
		for (var query : Stream.concat(reads.stream(), others.stream()).toList()) {
			sqlTransaction("end" + ++id, query + ";\n" + last, SqlTransaction.AUTOCOMMIT_END);
			sqlTransaction("off" + id, query, SqlTransaction.AUTOCOMMIT_OFF);
			// a read after a change does not hide it
			sqlTransaction("then" + id, "INSERT INTO T VALUES (1);\n" + query + ";\n" + last, SqlTransaction.AUTOCOMMIT_END);
			for (var error : errors) {
				CutDriver.errorAtUse = error;
				for (var transaction : List.of("end" + id, "then" + id)) {
					var name = query + ", " + transaction + ", cut" + errors.indexOf(error);
					CutDriver.cutBefore = last;
					if (reads.contains(query) && transaction.startsWith("end")) {
						call("end", false, transaction);
						rows++;
					} else {
						assertThrows(name, RuntimeException.class, () -> call("end", false, transaction));
					}
					assertNull(name, CutDriver.cutBefore);
					assertEquals(name, rows, count("T"));
				}
				for (var before : List.of("", "insert")) {
					boolean open = !query.equals(select) || !before.isEmpty();
					var name = query + ", off " + before + ", cut" + errors.indexOf(error);
					if (!before.isEmpty()) {
						call("off", false, before);
					}
					call("off", false, "off" + id);
					// left open: kept here with its connection; else evicted, and its connection given back
					assertEquals(name, open, pins().contains("c8o:sql:off"));
					assertEquals(name, open, manager.get(contextId("off")) != null);
					if (!open) {
						assertNoConnectionInUse(true);
					}
					CutDriver.cut();
					if (open) {
						assertThrows(name, RuntimeException.class, () -> call("off", false, "insert"));
					} else {
						call("off", false, "insert");
						rows++;
					}
					call("off", false, "commit");
					assertEquals(name, rows, count("T"));
					assertFalse(name, pins().contains("c8o:sql:off"));
				}
			}
		}
	}

	/** The steps of a scheduled sequence: internal requests, whose HTTP request never went through the filter. */
	@Test(timeout = 30000) public void theScheduledSequencesGiveBackTheConnectionsOfTheirNamedContexts() throws Exception {
		manualCommitProject();
		for (int i = 0; i < 5; i++) {
			var internal = new com.twinsoft.convertigo.engine.requesters.InternalHttpServletRequest();
			new IncrRequester(internal, "scheduled", true, step -> transaction(step, "insertEach")).processRequest(new HashMap<String, Object>());
		}
		assertEquals(5, count("T"));
		assertNoConnectionInUse(true);
	}

	/**
	 * A request ends by removing its context while another one waits for it: the one that waited, here or on another
	 * instance, runs in a new context and its values are kept. The removed context still ends as any other one, once
	 * the response of its request, which may be one of its files, is sent.
	 */
	private void aRequestThatWaitedForARemovedContextKeepsItsValues(boolean redis, boolean elsewhere) throws Exception {
		for (var requestKnownBeforeTheLock : BOTH_KINDS) {
			var name = "removal-" + redis + elsewhere + requestKnownBeforeTheLock;
			var id = contextId(name);
			var here = (TestContextManager) Engine.theApp.contextManager;
			var other = here;
			if (elsewhere) {
				other = new TestContextManager(contexts);
				other.store(contexts);
			}
			var there = other;
			incr(name, requestKnownBeforeTheLock);
			var failures = new CopyOnWriteArrayList<Throwable>();
			var seen = new CopyOnWriteArrayList<Object>();
			var waited = new CountDownLatch(1);
			var waiting = new Thread(() -> {
				try {
					incr(name, false, Map.of(), requester -> seen.add(String.valueOf(requester.context.get("n"))), null);
				} catch (Throwable e) {
					failures.add(e);
				} finally {
					waited.countDown();
				}
			});
			var file = File.createTempFile("removed-context", null);
			Files.writeString(file.toPath(), "the response");
			incr(name, requestKnownBeforeTheLock, Map.of("__removeContext", "true"), requester -> {
				requester.context.set("fileToDeleteAtEndOfContext", new HashSet<>(Set.of(file)));
				Engine.theApp.contextManager = there;
				waiting.start();
				while (!here.locks.get(id).hasQueuedThread(waiting)) {
					Thread.sleep(1);
				}
			}, (request, context) -> {
				// the request that waited runs before the servlet of the first one removes the context
				waited.await();
				assertEquals("the response", Files.readString(file.toPath()));
				assertTrue(here.removeAtEndOfRequest(context, request.getSession(false)));
			});
			waiting.join();
			assertTrue(failures.toString(), failures.isEmpty());
			assertEquals("a new context", List.of("null"), seen);
			assertFalse("the files of the removed context are deleted", file.exists());
			incr(name, requestKnownBeforeTheLock, Map.of(), requester -> seen.add(requester.context.get("n")), null);
			assertEquals("the values of the request that waited are kept (" + contexts.events + ")", List.of("null", 1), seen);
			Engine.theApp.contextManager = here;
		}
	}

	@Test(timeout = 30000) public void aRequestThatWaitedForARemovedContextKeepsItsValuesWithRedis() throws Exception {
		aRequestThatWaitedForARemovedContextKeepsItsValues(true, false);
	}

	@Test(timeout = 30000) public void aRequestThatWaitedElsewhereForARemovedContextKeepsItsValues() throws Exception {
		aRequestThatWaitedForARemovedContextKeepsItsValues(true, true);
	}

	@Test(timeout = 30000) public void aRequestThatWaitedForARemovedContextKeepsItsValuesWithoutRedis() throws Exception {
		tomcatStore();
		aRequestThatWaitedForARemovedContextKeepsItsValues(false, false);
	}

	/** The stop of the engine forgets all the contexts: a request that ends later, and removes its own, keeps its response. */
	@Test public void aRequestThatRemovesItsContextEndsAfterTheStopOfTheEngine() throws Exception {
		for (var redis : new boolean[] { true, false }) {
			if (!redis) {
				tomcatStore();
			}
			var contextsField = ContextManager.class.getDeclaredField("contexts");
			contextsField.setAccessible(true);
			var ended = new AtomicReference<Context>();
			incr("stopped-" + redis, false, Map.of("__removeContext", "true"),
					requester -> contextsField.set(Engine.theApp.contextManager, null), (request, context) -> {
						Engine.theApp.contextManager.removeAtEndOfRequest(context, request.getSession(false));
						ended.set(context);
					});
			assertEquals("the request ends as usual", 1, ended.get().get("n"));
		}
	}

	/** The removed context gives back its connection and its files, even if a request already runs in the new one. */
	@Test(timeout = 30000) public void aRemovedContextEndsWhileTheNextOneRuns() throws Exception {
		sqlProject(true, true, SQL_URL);
		for (var elsewhere : new boolean[] { false, true }) {
			var name = "ended-" + elsewhere;
			var here = (TestContextManager) Engine.theApp.contextManager;
			var there = elsewhere ? new TestContextManager(contexts) : here;
			if (elsewhere) {
				there.store(contexts);
			}
			var used = new AtomicReference<Connection>();
			var file = File.createTempFile("removed-context", null);
			var running = new CountDownLatch(1);
			var over = new CountDownLatch(1);
			var next = Executors.newSingleThreadExecutor();
			try {
				incr(name, false, Map.of("__removeContext", "true"), requester -> {
					used.set(connection(requester));
					requester.context.set("fileToDeleteAtEndOfContext", new HashSet<>(Set.of(file)));
				}, (request, context) -> {
					Engine.theApp.contextManager = there;
					var second = next.submit(() -> incr(name, false, Map.of(), requester -> {
						running.countDown();
						over.await();
					}, null));
					running.await();
					assertTrue(here.removeAtEndOfRequest(context, request.getSession(false)));
					assertFalse(file.exists());
					for (int i = 0; i < 500 && !used.get().isClosed(); i++) {
						Thread.sleep(10);
					}
					assertTrue("the connection is given back", used.get().isClosed());
					over.countDown();
					assertFalse(second.get().isDestroying);
				});
				incr(name, false, Map.of(), requester -> assertEquals(1, requester.context.get("n")), null);
			} finally {
				over.countDown();
				next.shutdownNow();
				Engine.theApp.contextManager = here;
			}
		}
	}

	private TestContextManager tomcatStore() throws Exception {
		HttpSession session = new RequestScopedHttpSession(null, sessionId);
		use(SessionStoreMode.tomcat, new SessionProvider() {
			@Override public HttpSession getSession(HttpServletRequest request, boolean create) {
				return session;
			}
		});
		var tomcat = new TestContextManager(null);
		tomcat.store(null);
		Engine.theApp.contextManager = tomcat;
		return tomcat;
	}

	@Test public void theTomcatStoreKeepsItsContextsInMemory() throws Exception {
		var tomcat = tomcatStore();
		var first = incr("tomcat", false);
		var second = incr("tomcat", false);
		assertSame("the same context object for the requests of the context", first, second);
		assertEquals(2, second.get("n"));
		assertTrue("no context store in Tomcat mode", contexts.events.isEmpty());
		assertSame(second, tomcat.get(contextId("tomcat")));
	}
}
