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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPInputStream;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.apache.log4j.Level;
import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mozilla.javascript.Scriptable;
import org.redisson.Redisson;
import org.redisson.api.RLock;
import org.redisson.api.RMap;
import org.redisson.api.RMapCache;
import org.redisson.api.RScoredSortedSet;
import org.redisson.api.RScript;
import org.redisson.api.RSet;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisConnectionException;
import org.redisson.client.RedisException;
import org.redisson.client.RedisLoadingException;
import org.redisson.client.RedisReadonlyException;
import org.redisson.client.RedisTimeoutException;
import org.redisson.misc.CompletableFutureWrapper;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.sequences.GenericSequence;
import com.twinsoft.convertigo.beans.steps.ParallelStep;
import com.twinsoft.convertigo.beans.steps.SequenceStep;
import com.twinsoft.convertigo.beans.steps.SimpleStep;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.ContextManager;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.PluginsManager;
import com.twinsoft.convertigo.engine.enums.SessionAttribute;
import com.twinsoft.convertigo.engine.flow.rows.RowStreamCommit;
import com.twinsoft.convertigo.engine.providers.couchdb.CouchDbManager;
import com.twinsoft.convertigo.engine.providers.couchdb.FullSyncClient;
import com.twinsoft.convertigo.engine.requesters.InternalRequester;
import com.twinsoft.convertigo.engine.requesters.XmlServletRequester;
import com.twinsoft.convertigo.engine.servlets.CompressionFilter;
import com.twinsoft.convertigo.engine.servlets.FullSyncServlet;
import com.twinsoft.convertigo.engine.servlets.JsonServlet;
import com.twinsoft.convertigo.engine.servlets.ProjectInstanceForwardFilter;
import com.twinsoft.convertigo.engine.servlets.SessionSerializationFilter;
import com.twinsoft.convertigo.engine.servlets.WebServiceServlet;
import com.twinsoft.convertigo.engine.util.HttpServletRequestTwsWrapper;
import com.twinsoft.convertigo.engine.util.Log4jHelper;

/**
 * A request that needs its session or a stored context while Redis does not answer is answered with 503: the client keeps
 * its cookie, nothing is written, and the next request finds the same session and the same context once Redis is back. The
 * real stores, context manager and filter run on a Redis client kept in memory that can stop answering.
 */
public class RedisUnavailableTest {
	private static final String USER = SessionAttribute.authenticatedUser.value();
	private static RedisSessionConfiguration configuration;
	private static String method;
	private static String path;

	@Rule public final TemporaryFolder folder = new TemporaryFolder();

	private final Map<String, Map<String, String>> hashes = new ConcurrentHashMap<>();
	private final List<String> writes = new ArrayList<>();
	private boolean unlockedMeanwhile;
	private volatile boolean down;
	private volatile RedisException failure = new RedisTimeoutException("Redis does not answer");
	/** Redis goes silent for the read of one attribute, and answers what follows. */
	private boolean attributesUnreadable;
	private final Map<String, Map<Long, Integer>> locks = new ConcurrentHashMap<>();
	/** The answer has started to go to the client. */
	private static volatile boolean committed;
	/** The locks whose release was asked, answered or not. */
	private final Set<String> released = ConcurrentHashMap.newKeySet();
	private ContextManager manager;

	@BeforeClass public static void configure() throws Exception {
		var logger = Logger.getLogger("redis-unavailable-test");
		logger.setLevel(Level.OFF);
		Engine.logRedis = Engine.logBeans = Engine.logEngine = Engine.logContext = Engine.logStatistics = Engine.logContextManager = Engine.logUsageMonitor = Engine.logAdmin
				= Engine.logCouchDbManager = logger;
		EnginePropertiesManager.initProperties();
		configuration = RedisSessionConfiguration.fromProperties();
		Engine.theApp = new Engine();
	}

	@Before public void redis() throws Exception {
		method = "GET";
		path = "/projects/Test/.json";
		set(RedisClients.class, null, "configuration", configuration);
		set(RedisClients.class, null, "client", proxy(RedissonClient.class, (method, args) -> switch (method) {
			case "getMap" -> map((String) args[0]);
			case "getSet" -> answering(RSet.class, (String) args[0]);
			case "getScoredSortedSet" -> answering(RScoredSortedSet.class, (String) args[0]);
			case "getMapCache" -> answering(RMapCache.class, (String) args[0]);
			case "getLock" -> lock((String) args[0]);
			case "getScript" -> proxy(RScript.class, (eval, a) -> eval(a));
			default -> null;
		}));
		RedisHealth.success();
		committed = false;
		var sessions = ConvertigoHttpSessionManager.getInstance();
		set(ConvertigoHttpSessionManager.class, sessions, "storeMode", SessionStoreMode.redis);
		set(ConvertigoHttpSessionManager.class, sessions, "provider",
				new RedisSessionProvider(new RedisSessionStore(configuration), configuration));
		manager = new ContextManager();
		set(ContextManager.class, manager, "contexts", new ConcurrentHashMap<String, Context>());
		set(ContextManager.class, manager, "contextStore", new RedisContextStore(configuration));
		Engine.theApp.contextManager = manager;
	}

	@After public void reset() throws Exception {
		set(RedisClients.class, null, "configuration", null);
		set(RedisClients.class, null, "client", null);
		var sessions = ConvertigoHttpSessionManager.getInstance();
		set(ConvertigoHttpSessionManager.class, sessions, "storeMode", null);
		set(ConvertigoHttpSessionManager.class, sessions, "provider", null);
	}

	private static void set(Class<?> type, Object target, String name, Object value) throws Exception {
		Field field = type.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	private interface Answer {
		Object of(String method, Object[] args) throws Throwable;
	}

	@SuppressWarnings("unchecked")
	private static <T> T proxy(Class<T> type, Answer answer) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
			var result = switch (method.getName()) {
				case "hashCode" -> System.identityHashCode(proxy);
				case "equals" -> proxy == args[0];
				case "toString" -> type.getSimpleName();
				default -> answer.of(method.getName(), args);
			};
			return result != null ? result : method.getReturnType() == boolean.class ? (Object) false
					: method.getReturnType() == int.class ? (Object) 0 : method.getReturnType() == long.class ? (Object) 0L : null;
		});
	}

	private void answers() {
		if (down) {
			throw failure;
		}
	}

	private <T> T answering(Class<T> type, String name) {
		return proxy(type, (method, args) -> {
			if ("getName".equals(method)) {
				return name;
			}
			answers();
			return "isHeldByCurrentThread".equals(method) ? true : null;
		});
	}

	/** As a Redis lock: held by one thread, as many times as it asked for it. */
	private Object lock(String name) {
		var holds = locks.computeIfAbsent(name, k -> new ConcurrentHashMap<>());
		return proxy(RLock.class, (method, args) -> {
			long thread = Thread.currentThread().getId();
			Runnable take = () -> {
				if (holds.isEmpty() || holds.containsKey(thread)) {
					holds.merge(thread, 1, Integer::sum);
				}
			};
			if ("unlock".equals(method)) {
				released.add(name);
			}
			answers();
			return switch (method) {
				case "lock", "tryLock" -> {
					take.run();
					assertTrue("lock " + name + " is free or held by this thread", holds.containsKey(thread) || "tryLock".equals(method));
					yield holds.containsKey(thread);
				}
				case "unlock" -> holds.computeIfPresent(thread, (k, count) -> count > 1 ? count - 1 : null);
				case "getHoldCount" -> holds.getOrDefault(thread, 0);
				case "isHeldByCurrentThread" -> holds.containsKey(thread);
				case "isHeldByThread" -> holds.containsKey(args[0]);
				case "unlockAsync" -> {
					if (unlockedMeanwhile) {
						unlockedMeanwhile = false;
						holds.clear();
						throw new IllegalMonitorStateException("not locked by this thread");
					}
					holds.computeIfPresent((Long) args[0], (k, count) -> count > 1 ? count - 1 : null);
					yield new CompletableFutureWrapper<>((Void) null);
				}
				default -> null;
			};
		});
	}

	private Object map(String key) {
		return proxy(RMap.class, (method, args) -> {
			answers();
			var hash = hashes.getOrDefault(key, Map.of());
			return switch (method) {
				case "get" -> {
					if (attributesUnreadable) {
						throw new RedisTimeoutException("Redis does not answer");
					}
					yield hash.get(args[0]);
				}
				case "getAll" -> {
					var found = new HashMap<>(hash);
					found.keySet().retainAll((Set<?>) args[0]);
					yield found;
				}
				case "readAllMap" -> new HashMap<>(hash);
				case "readAllKeySet" -> hash.keySet();
				default -> null;
			};
		});
	}

	/** The scripts that write a session or a context start with the same arguments: ttl, set count, fields and values. */
	private Object eval(Object[] args) {
		answers();
		var key = (String) ((List<?>) args[3]).get(0);
		var values = (Object[]) args[4];
		var hash = hashes.computeIfAbsent(key, k -> new ConcurrentHashMap<>());
		for (int i = 0; i < (Integer) values[1]; i++) {
			hash.put((String) values[2 + 2 * i], (String) values[3 + 2 * i]);
		}
		writes.add(key);
		return 1L;
	}

	private static final class Response {
		int status = 200;
		final Map<String, String> headers = new HashMap<>();
		final List<String> cookies = new ArrayList<>();
		StringWriter body = new StringWriter();
		/** What is written by the stream. */
		final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

		final HttpServletResponse servlet = proxy(HttpServletResponse.class, (method, args) -> {
			switch (method) {
				case "setStatus" -> status = (Integer) args[0];
				case "setHeader" -> headers.put((String) args[0], (String) args[1]);
				case "addCookie" -> cookies.add(((Cookie) args[0]).getValue());
				case "reset" -> {
					status = 200;
					headers.clear();
					cookies.clear();
					body = new StringWriter();
					bytes.reset();
				}
				case "isCommitted" -> {
					return committed;
				}
				case "getWriter" -> {
					return new PrintWriter(body, true);
				}
				case "getHeader" -> {
					return headers.get(args[0]);
				}
				case "getHeaders" -> {
					return List.of();
				}
				case "getOutputStream" -> {
					return new ServletOutputStream() {
						@Override public void write(int b) {
							bytes.write(b);
						}
						@Override public boolean isReady() {
							return true;
						}
						@Override public void setWriteListener(WriteListener listener) {
						}
					};
				}
				default -> { }
			}
			return null;
		});

		void isUnavailable() {
			assertEquals(503, status);
			assertNotNull(headers.get("Retry-After"));
			assertTrue("the client keeps its cookie", cookies.isEmpty());
		}
	}

	private interface Servlet {
		void service(HttpServletRequest request, HttpServletResponse response) throws Exception;
	}

	/** One request through the filter, as a servlet that leaves its failures to it. */
	private static Response request(String sessionId, Servlet servlet) throws Exception {
		var attributes = new HashMap<String, Object>();
		var cookies = sessionId == null ? null : new Cookie[] { new Cookie(configuration.getCookieName(), sessionId) };
		var request = proxy(HttpServletRequest.class, (method, args) -> switch (method) {
			case "getAttribute" -> attributes.get(args[0]);
			case "setAttribute" -> attributes.put((String) args[0], args[1]);
			case "removeAttribute" -> attributes.remove(args[0]);
			case "getCookies" -> cookies;
			case "getContextPath" -> "/convertigo";
			case "getHeader" -> "Accept-Encoding".equalsIgnoreCase((String) args[0]) ? "gzip" : null;
			case "getMethod" -> RedisUnavailableTest.method;
			case "getScheme" -> "http";
			case "getServerName" -> "localhost";
			case "getServerPort" -> 18080;
			case "getRequestURI" -> "/convertigo" + path;
			case "getServletPath" -> path;
			case "getCharacterEncoding" -> "UTF-8";
			case "getParameterMap" -> Map.of();
			default -> null;
		});
		var response = new Response();
		FilterChain chain = (req, resp) -> {
			req.setAttribute("response", resp);
			try {
				servlet.service((HttpServletRequest) req, (HttpServletResponse) resp);
			} catch (RuntimeException e) {
				throw e;
			} catch (Exception e) {
				throw new jakarta.servlet.ServletException(e);
			}
		};
		new SessionSerializationFilter().doFilter(request, response.servlet, chain);
		return response;
	}

	/** Opens a session with a user, and gives its id. */
	private String login() throws Exception {
		var response = request(null, (req, resp) -> {
			req.getSession().setAttribute(USER, "someone");
			req.getSession().setAttribute("business", "value");
			resp.getWriter().write("ok");
		});
		assertEquals(200, response.status);
		writes.clear();
		return response.cookies.get(0);
	}

	private Context context(String sessionId) throws Exception {
		return manager.get(null, "default", sessionId, null, "test", null, "sequence");
	}

	private String storedContext(String sessionId) throws Exception {
		var id = sessionId + "_default";
		hashes.put(configuration.contextKey(id), new ConcurrentHashMap<>(Map.of("lastAccessTime", "1000",
				"__data:n", new ContextValueCodec().serialize("1"))));
		return id;
	}

	@Test public void aSessionThatCannotBeReadIsNotReplaced() throws Exception {
		var sessionId = login();
		down = true;
		for (var create : new boolean[] { true, false }) {
			request(sessionId, (req, resp) -> {
				req.getSession(create);
				resp.getWriter().write("not reached");
			}).isUnavailable();
		}
		down = false;
		assertTrue(writes.isEmpty());
		var response = request(sessionId, (req, resp) -> resp.getWriter().write("" + req.getSession(false).getAttribute(USER)));
		assertEquals("someone", response.body.toString());
		assertTrue(response.cookies.isEmpty());
	}

	@Test public void anAttributeThatCannotBeReadIsNotAbsent() throws Exception {
		var sessionId = login();
		request(sessionId, (req, resp) -> {
			var session = req.getSession();
			down = true;
			resp.setStatus(session.getAttribute("business") == null ? 200 : 201);
		}).isUnavailable();
		request(sessionId, (req, resp) -> {
			down = false;
			var session = req.getSession();
			down = true;
			session.getAttributeNames();
		}).isUnavailable();
		assertTrue(writes.isEmpty());
	}

	@Test public void aContextThatCannotBeReadIsNotReplaced() throws Exception {
		var sessionId = login();
		var contextId = storedContext(sessionId);
		request(sessionId, (req, resp) -> {
			req.getSession().setAttribute("changed", "by the refused request");
			down = true;
			try {
				context(sessionId);
			} finally {
				// Redis answers again before the end of the request
				down = false;
			}
		}).isUnavailable();
		assertTrue("nothing is written", writes.isEmpty());
		assertNull(manager.get(contextId));
		assertEquals("1", context(sessionId).get("n"));
	}

	@Test public void aContextThatCannotBeReadAgainIsNotUsedAsItWas() throws Exception {
		var sessionId = login();
		var contextId = storedContext(sessionId);
		var context = context(sessionId);
		hashes.get(configuration.contextKey(contextId)).putAll(Map.of("lastAccessTime", "2000",
				"__data:n", new ContextValueCodec().serialize("2")));
		down = true;
		assertThrows(SessionStoreUnavailableException.class, () -> manager.refreshContextFromStoreIfNeeded(context));
		down = false;
		manager.refreshContextFromStoreIfNeeded(context);
		assertEquals("2", context.get("n"));
	}

	@Test public void aRequestDoesNotRunWithoutTheLockOfItsContext() throws Exception {
		down = true;
		assertThrows(SessionStoreUnavailableException.class, () -> manager.lockContext("session_default"));
		down = false;
		// by another thread: the refused request holds nothing
		CompletableFuture.runAsync(() -> {
			try {
				manager.lockContext("session_default").close();
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		}).get(10, TimeUnit.SECONDS);
	}







	/** Redis goes silent for the time of the release only: its client renews the lock until the release is asked. */
	@Test public void theLockOfAContextIsNotRenewedAfterAReleaseThatRedisDidNotAnswer() throws Exception {
		var lock = manager.lockContext("session_default");
		down = true;
		lock.close();
		down = false;
		assertTrue("released, whatever Redis answers", released.contains(configuration.getContextKeyPrefix() + "lock:context:session_default"));
	}

	/** The next requests of the contexts are served at once by the other instances. */
	@Test public void theStopOfTheEngineReleasesTheLocksOfItsRunningRequests() throws Exception {
		var prefix = configuration.getContextKeyPrefix() + "lock:context:";
		var elsewhere = new ConcurrentHashMap<Long, Integer>(Map.of(-1L, 1));
		locks.put(prefix + "session_elsewhere", elsewhere);
		var locked = new CountDownLatch(2);
		var over = new CountDownLatch(1);
		var ended = new CompletableFuture<Void>();
		var running = new Thread(() -> {
			// a sequence that runs in its context, and calls another one there
			try (var lock = manager.lockContext("session_running"); var again = manager.lockContext("session_running")) {
				locked.countDown();
				over.await();
			} catch (Throwable e) {
				ended.completeExceptionally(e);
			}
			ended.complete(null);
		});
		var queued = new Thread(() -> {
			try (var lock = manager.tryLockContext("session_tried", 100)) {
				locked.countDown();
				over.await();
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
		running.start();
		queued.start();
		locked.await();
		assertEquals(Set.of(2, 1), Set.of(holds(prefix + "session_running"), holds(prefix + "session_tried")));
		manager.releaseRedisLocks();
		assertEquals(0, holds(prefix + "session_running"));
		assertEquals(0, holds(prefix + "session_tried"));
		assertEquals("the lock of a request of another instance", Map.of(-1L, 1), elsewhere);
		over.countDown();
		ended.get(10, TimeUnit.SECONDS);
		queued.join();
	}

	/** What the context store holds for the context, by the last one that wrote it. */
	private AtomicReference<String> storedState(Runnable whileSaving) throws Exception {
		var stored = new AtomicReference<>("before");
		set(ContextManager.class, manager, "contextStore", proxy(ContextStore.class, (method, args) -> {
			switch (method) {
				case "save" -> {
					whileSaving.run();
					stored.set("stopped instance");
				}
				case "delete", "deleteBySessionPrefix" -> stored.set("deleted");
				default -> { }
			}
			return null;
		}));
		return stored;
	}

	@Test(timeout = 30000) public void aContextBeingSavedAtTheStopIsNotWrittenOverTheNextRequest() throws Exception {
		var lock = configuration.getContextKeyPrefix() + "lock:context:session_saved";
		var saving = new CountDownLatch(1);
		var answered = new CountDownLatch(1);
		var stored = storedState(() -> {
			saving.countDown();
			try {
				answered.await();
			} catch (InterruptedException e) {
				throw new IllegalStateException(e);
			}
		});
		var context = new Context("session_saved");
		context.name = "saved";
		var ending = CompletableFuture.runAsync(() -> {
			try (var held = manager.lockContext(context)) {
				manager.saveBeforeUnlock(null, context);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
		saving.await();
		var stop = CompletableFuture.runAsync(manager::releaseRedisLocks);
		Thread.sleep(200);
		assertEquals("the lock is kept while the context is written", 1, holds(lock));
		answered.countDown();
		ending.get(10, TimeUnit.SECONDS);
		stop.get(10, TimeUnit.SECONDS);
		assertEquals(0, holds(lock));
		assertEquals("stopped instance", stored.get());
	}

	@Test public void aRequestThatEndsAfterTheStopChangesNothingInTheStore() throws Exception {
		var stored = storedState(() -> { });
		var context = new Context("session_late");
		context.name = "late";
		manager.add(context);
		try (var held = manager.lockContext(context)) {
			var stop = new Thread(manager::releaseRedisLocks);
			stop.start();
			stop.join();
			stored.set("next request");
			manager.saveBeforeUnlock(null, context);
			assertEquals("next request", stored.get());
			manager.detach(context);
			assertEquals("next request", stored.get());
		}
		manager.remove("session_late");
		manager.tryRemove("session_late", 0);
		assertEquals("next request", stored.get());
	}

	/** A request may give its lock back at the same time: the locks of the others are still released. */
	@Test public void aLockAlreadyReleasedDoesNotKeepTheOthers() throws Exception {
		try (var first = manager.lockContext("session_1"); var second = manager.lockContext("session_2");
				var third = manager.lockContext("session_3")) {
			unlockedMeanwhile = true;
			manager.releaseRedisLocks();
			assertEquals(0, locks.values().stream().mapToInt(Map::size).sum());
		}
	}

	private int holds(String lock) {
		return locks.get(lock).values().stream().mapToInt(Integer::intValue).sum();
	}

	private void vulture() throws Exception {
		var pass = ContextManager.class.getDeclaredMethod("removeExpiredContexts");
		pass.setAccessible(true);
		pass.invoke(manager);
	}

	/** A request that gets its context, then not the lock of this context. */
	private Context refusedBeforeItRuns(String sessionId) throws Exception {
		var refused = new Context[1];
		request(sessionId, (req, resp) -> new XmlServletRequester() {
			@Override public Context getContext() throws Exception {
				refused[0] = context(sessionId);
				down = true;
				return refused[0];
			}
		}.processRequest(req)).isUnavailable();
		down = false;
		assertNull(refused[0].project);
		assertNull("no request uses it", refused[0].httpSession);
		return refused[0];
	}

	@Test public void theContextOfARequestRefusedBeforeItRunsExpires() throws Exception {
		var sessionId = login();
		for (var stored : new boolean[] { false, true }) {
			if (stored) {
				storedContext(sessionId);
			}
			var context = refusedBeforeItRuns(sessionId);
			context.lastAccessTime = System.currentTimeMillis() - 290_000;
			vulture();
			assertSame("another request may still take it", context, manager.get(context.contextID));
			context.lastAccessTime = System.currentTimeMillis() - 301_000;
			vulture();
			assertTrue(manager.getContexts().isEmpty());
			assertTrue("nothing is written", writes.isEmpty());
		}
		assertEquals("the stored context stays", "1", context(sessionId).get("n"));
	}

	/** The next request takes the context when the vulture has already chosen to drop it. */
	@Test public void theContextTakenByTheNextRequestStaysInMemory() throws Exception {
		var release = new CountDownLatch(1);
		var next = new AtomicReference<CompletableFuture<Void>>();
		var contexts = new ConcurrentHashMap<String, Context>();
		manager = new ContextManager() {
			@Override public AutoCloseable tryLockContext(Context context, long timeoutMillis) {
				var running = new CountDownLatch(1);
				next.set(CompletableFuture.runAsync(() -> {
					try (var lock = lockContext(context)) {
						holdRunningContext(context);
						running.countDown();
						assertTrue(release.await(10, TimeUnit.SECONDS));
					} catch (Exception e) {
						throw new RuntimeException(e);
					}
				}));
				try {
					assertTrue(running.await(10, TimeUnit.SECONDS));
				} catch (InterruptedException e) {
					throw new AssertionError(e);
				}
				return super.tryLockContext(context, timeoutMillis);
			}
		};
		set(ContextManager.class, manager, "contexts", contexts);
		set(ContextManager.class, manager, "contextStore", new RedisContextStore(configuration));
		Engine.theApp.contextManager = manager;
		var context = refusedBeforeItRuns(login());
		context.lastAccessTime = System.currentTimeMillis() - 301_000;
		try {
			vulture();
			assertNotNull("the vulture met the next request", next.get());
			assertSame(context, contexts.get(context.contextID));
		} finally {
			release.countDown();
		}
		next.get().get(10, TimeUnit.SECONDS);
	}

	/** The client of Redis is closed while the last requests end: their session is not absent. */
	@Test public void aRequestInProgressWhenTheEngineStopsIsRefused() throws Exception {
		var sessionId = login();
		var client = Redisson.create(RedisClients.createConfig(configuration).setLazyInitialization(true));
		client.shutdown();
		for (var command : List.<Runnable>of(() -> client.getMap("session").get("name"), () -> client.getLock("context").lock())) {
			failure = assertThrows(RedisException.class, command::run);
			down = true;
			request(sessionId, (req, resp) -> resp.getWriter().write("" + req.getSession().getAttribute(USER))).isUnavailable();
			assertThrows(SessionStoreUnavailableException.class, () -> manager.lockContext("session_default"));
			down = false;
		}
		assertTrue(writes.isEmpty());
	}

	/** Redis gone, starting or changing role: each one is an outage. */
	@Test public void theRequestsAreRefusedWhateverTheOutage() throws Exception {
		var id = login();
		var contextId = storedContext(id);
		for (var outage : new RedisException[] { new RedisTimeoutException("no answer"), new RedisConnectionException("connection lost"),
				new RedisLoadingException("LOADING"), new RedisReadonlyException("READONLY"),
				new RedisException("Unexpected exception while processing command", new java.net.NoRouteToHostException("No route to host")),
				new RedisException("Unexpected exception while processing command", new java.net.ConnectException("Connection refused")) }) {
			failure = outage;
			down = true;
			request(id, (req, resp) -> req.getSession(false)).isUnavailable();
			assertThrows(SessionStoreUnavailableException.class, () -> new RedisContextStore(configuration).read(contextId));
			assertThrows(SessionStoreUnavailableException.class, () -> manager.lockContext(contextId));
			down = false;
		}
		assertTrue(writes.isEmpty());
	}

	/** Redis answers that it refuses the command: a 503 would last as long as the session. */
	@Test public void aCommandThatRedisRefusesIsNotAnOutage() throws Exception {
		var id = login();
		var contextId = storedContext(id);
		failure = new RedisException("ERR Error running script");
		var response = request(id, (req, resp) -> {
			var session = req.getSession();
			down = true;
			assertNull(session.getAttribute("business"));
			session.getAttributeNames();
			assertNull(new RedisContextStore(configuration).read(contextId));
			manager.lockContext(contextId).close();
			resp.getWriter().write("done");
		});
		assertEquals(200, response.status);
		assertEquals("done", response.body.toString());
		assertEquals("a session is created as before", 200, request(null, (req, resp) -> {
			req.getSession().setAttribute(USER, "someone");
			resp.getWriter().write("ok");
		}).status);
		assertEquals(200, request(id, (req, resp) -> resp.getWriter().write("" + req.getSession(false))).status);
	}

	/** A class that an update removed, a value that is not JSON: absent, as before, and the others are read. */
	@Test public void aValueThatCannotBeReadIsAbsent() throws Exception {
		var id = login();
		var contextId = storedContext(id);
		var gone = "{\"clazz\":\"com.example.Gone\",\"value\":{\"a\":1},\"format\":null}";
		hashes.get(configuration.key(id)).putAll(Map.of("gone", gone, "broken", "{not json"));
		hashes.get(configuration.contextKey(contextId)).putAll(Map.of("__data:gone", gone, "__data:broken", "{not json"));
		for (int i = 0; i < 2; i++) {
			var response = request(id, (req, resp) -> {
				var session = req.getSession(false);
				resp.getWriter().write(session.getAttribute("broken") + " " + session.getAttribute(USER) + " " + context(id).get("n"));
				session.getAttribute("gone");
			});
			assertEquals(200, response.status);
			assertEquals("null someone 1", response.body.toString());
		}
	}

	@Test public void anAnswerWithoutBodyDoesNotGiveTheCookieOfASessionThatIsNotStored() throws Exception {
		request(null, (req, resp) -> {
			req.getSession().setAttribute(USER, "someone");
			down = true;
			resp.setStatus(204);
		}).isUnavailable();
		assertTrue(hashes.isEmpty());
	}

	/** Without a serialized form: it stays on its engine, that pins the session. */
	private static Object notSerializable() {
		return new InstancePinsTest.Cyclic();
	}

	@Test public void aPinThatCannotBeReadDoesNotChangeTheAnswerOfAStoredSession() throws Exception {
		EnginePropertiesManager.setProperty(PropertyName.SESSION_REDIS_PIN_ON_SERIALIZATION_FAILURE, "true");
		try {
			for (var withBody : new boolean[] { false, true }) {
				for (var silent : new boolean[] { true, false }) {
					var id = login();
					var stored = hashes.get(configuration.key(id));
					var pins = new SessionValueCodec().serialize(InstancePins.ATTRIBUTE, "{\"job\":{\"instance\":\"another-engine\"}}");
					stored.put(InstancePins.ATTRIBUTE, pins);
					var response = request(id, (req, resp) -> {
						req.getSession().setAttribute("process", notSerializable());
						req.getSession().setAttribute("business", "changed");
						down = silent;
						attributesUnreadable = true;
						resp.setStatus(withBody ? 201 : 204);
						if (withBody) {
							resp.getWriter().write("done");
						}
					});
					down = attributesUnreadable = false;
					assertEquals(withBody ? 201 : 204, response.status);
					assertEquals(withBody ? "done" : "", response.body.toString());
					assertNull(response.headers.get("Retry-After"));
					assertEquals("the pins of the other engines stay", pins, stored.get(InstancePins.ATTRIBUTE));
					assertEquals("the other changes are saved when Redis answers", new SessionValueCodec().serialize("business",
							silent ? "value" : "changed"), stored.get("business"));
				}
			}
		} finally {
			EnginePropertiesManager.setProperty(PropertyName.SESSION_REDIS_PIN_ON_SERIALIZATION_FAILURE, "false");
		}
	}

	@Test public void aNewSessionWithAPinIsRefusedWhenItIsNotStored() throws Exception {
		EnginePropertiesManager.setProperty(PropertyName.SESSION_REDIS_PIN_ON_SERIALIZATION_FAILURE, "true");
		try {
			request(null, (req, resp) -> {
				req.getSession().setAttribute("process", notSerializable());
				down = true;
				resp.setStatus(204);
			}).isUnavailable();
			assertTrue(hashes.isEmpty());
		} finally {
			EnginePropertiesManager.setProperty(PropertyName.SESSION_REDIS_PIN_ON_SERIALIZATION_FAILURE, "false");
		}
	}

	@Test public void theCookieOfASessionThatIsNotStoredIsNotSent() throws Exception {
		request(null, (req, resp) -> {
			req.getSession().setAttribute(USER, "someone");
			down = true;
			resp.getWriter().write("not reached");
		}).isUnavailable();
		assertTrue(hashes.isEmpty());
	}

	@Test public void aRequestAlreadyProcessedIsAnsweredWhenItsSessionIsNotSaved() throws Exception {
		var sessionId = login();
		var response = request(sessionId, (req, resp) -> {
			req.getSession().setAttribute("business", "changed");
			down = true;
			resp.getWriter().write("done");
		});
		assertEquals(200, response.status);
		assertEquals("done", response.body.toString());
		assertTrue(response.cookies.isEmpty());
	}

	/** The address of a REST or SOAP request is not read by ProjectInstanceForwardFilter: the pins are first read at its end. */
	@Test public void aRequestAlreadyProcessedIsAnsweredWhenItsPinsCannotBeRead() throws Exception {
		var sessionId = login();
		path = "/api/orders";
		var response = request(sessionId, (req, resp) -> {
			req.getSession();
			var context = context(sessionId);
			down = true;
			manager.holdSqlTransaction(context, req, true);
			resp.getWriter().write("done");
		});
		assertEquals(200, response.status);
		assertEquals("done", response.body.toString());
	}

	@Test public void aRequestWithoutSessionIsAnswered() throws Exception {
		down = true;
		var response = request(null, (req, resp) -> {
			assertNull(req.getSession(false));
			resp.getWriter().write("static");
		});
		assertEquals(200, response.status);
		assertEquals("static", response.body.toString());
	}

	/** A run that streams its rows takes the writer of the response before the servlet gets its result. */
	private final class StreamingServlet extends JsonServlet {
		private static final long serialVersionUID = 1L;
		private final transient Servlet run;

		private StreamingServlet(Servlet run) {
			this.run = run;
		}

		@Override public Object processRequest(HttpServletRequest request) throws Exception {
			run.service(request, null);
			return null;
		}

		private void serve(ServletRequest request, ServletResponse response) throws IOException, ServletException {
			try {
				doRequest((HttpServletRequest) request, (HttpServletResponse) response);
			} catch (RuntimeException | IOException | ServletException e) {
				throw e;
			} catch (Exception e) {
				throw new ServletException(e);
			}
		}

		private Response answer() throws Exception {
			Engine.theApp.pluginsManager = new PluginsManager();
			return request(null, this::doRequest);
		}
	}

	private static java.io.Writer stream(HttpServletRequest request) throws Exception {
		return ((RowStreamCommit) request.getAttribute(RowStreamCommit.ATTRIBUTE)).commit(new Context("stream"));
	}

	@Test public void aStreamedAnswerIsRefusedUntilItsFirstByteIsSent() throws Exception {
		new StreamingServlet((req, resp) -> {
			req.getSession().setAttribute(USER, "someone");
			down = true;
			stream(req).write("not reached");
		}).answer().isUnavailable();
		assertTrue(hashes.isEmpty());
		down = false;
		new StreamingServlet((req, resp) -> {
			stream(req).write("[1,");
			throw new SessionStoreUnavailableException("Redis does not answer");
		}).answer().isUnavailable();
	}

	@Test public void theRefusalOfACompressedAnswerCanBeRead() throws Exception {
		Engine.theApp.pluginsManager = new PluginsManager();
		var servlet = new StreamingServlet((req, resp) -> {
			req.getSession().setAttribute(USER, "someone");
			down = true;
			stream(req).write("not reached");
		});
		var response = request(null, (req, resp) -> new CompressionFilter().doFilter(req, resp, servlet::serve));
		response.isUnavailable();
		assertEquals("gzip", response.headers.get("Content-Encoding"));
		try (var body = new GZIPInputStream(new ByteArrayInputStream(response.bytes.toByteArray()))) {
			assertEquals("Session store unavailable, retry later", new String(body.readAllBytes()));
		}
	}

	@Test public void aStreamedAnswerAlreadySentIsLeftAsItIs() throws Exception {
		var sent = new StreamingServlet((req, resp) -> {
			stream(req).write("[1,");
			committed = true;
			throw new SessionStoreUnavailableException("Redis does not answer");
		}).answer();
		assertEquals(200, sent.status);
		assertEquals("[1,", sent.body.toString());
	}

	/** The session as the steps of a sequence see it. */
	@Test public void aStepThatCannotReadAnAttributeDoesNotGoOnWithoutIt() throws Exception {
		var sessionId = login();
		request(sessionId, (req, resp) -> {
			var session = new HttpServletRequestTwsWrapper(req).getSession();
			down = true;
			resp.getWriter().write("" + session.getAttribute("business"));
		}).isUnavailable();
		request(sessionId, (req, resp) -> {
			down = false;
			var session = new HttpServletRequestTwsWrapper(req).getSession();
			down = true;
			resp.getWriter().write("" + session.getAttributeNames().hasMoreElements());
		}).isUnavailable();
		down = false;
		var response = request(sessionId, (req, resp) -> {
			var session = new HttpServletRequestTwsWrapper(req).getSession();
			session.invalidate();
			resp.getWriter().write("" + session.getAttribute("business"));
		});
		assertEquals("any other failure still gives no value", "null", response.body.toString());
	}

	/** A context whose request runs a sequence of one script, that can stop Redis itself. */
	private Context scripted(HttpServletRequest request, String script) throws Exception {
		var project = new Project() {
			@Override public ClassLoader getProjectClassLoader() {
				return RedisUnavailableTest.class.getClassLoader();
			}
		};
		project.setName("Test");
		var sequence = new GenericSequence();
		sequence.setName("Read");
		sequence.add(new SimpleStep(script));
		project.add(sequence);
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager() {
			@Override public Project getOriginalProjectByName(String name, boolean checkOpenable) {
				return project;
			}
		};
		var context = new Context("test_default");
		context.project = project;
		context.projectName = project.getName();
		context.sequenceName = sequence.getName();
		context.requestedObject = sequence;
		sequence.context = context;
		context.setRequest(request);
		context.set("outage", (Runnable) () -> attributesUnreadable = true);
		return context;
	}

	private static void run(Context context) throws Exception {
		var requester = new InternalRequester(new HashMap<>());
		requester.context = context;
		Log4jHelper.mdcInit(context);
		context.requestedObject.run(requester, context);
	}

	/** The steps only keep the text of the failure of a script, and a script can catch it: the request fails all the same. */
	@Test public void aScriptThatCannotReadTheSessionFailsTheRequest() throws Exception {
		var sessionId = login();
		for (var script : List.of("context.set('read', context.httpSession.getAttribute('business'));",
				"try { context.set('read', context.httpSession.getAttribute('business')); } catch (e) { context.set('read', 'none'); }")) {
			request(sessionId, (req, resp) -> {
				var context = scripted(new HttpServletRequestTwsWrapper(req), script);
				run(context);
				assertEquals("value", context.get("read"));
				resp.getWriter().write("ok");
			});
			request(sessionId, (req, resp) -> {
				var context = scripted(new HttpServletRequestTwsWrapper(req), "context.get('outage').run(); " + script);
				try {
					run(context);
					resp.getWriter().write("answered with " + context.get("read"));
				} finally {
					attributesUnreadable = false;
				}
			}).isUnavailable();
		}
	}

	/** The call of a sequence that cannot get its context did not run: the request that made it does not answer a success. */
	@Test public void aCallThatCannotReadItsContextFailsTheRequest() throws Exception {
		Engine.theApp.pluginsManager = new PluginsManager();
		var sessionId = login();
		for (var parallel : new boolean[] { false, true }) {
			for (var outage : new boolean[] { false, true }) {
				var response = request(sessionId, (req, resp) -> {
					var context = scripted(new HttpServletRequestTwsWrapper(req), "context.get('outage').run();");
					context.set("outage", (Runnable) () -> down = outage);
					var sequence = (GenericSequence) context.requestedObject;
					var called = new GenericSequence();
					called.setName("Called");
					context.project.add(called);
					var call = new SequenceStep() {
						private static final long serialVersionUID = 1L;
						@Override protected void prepareForRequestable(org.mozilla.javascript.Context javascriptContext, Scriptable scope) {
							request.put("__project", "Test");
							request.put("__sequence", "Called");
							request.put("__context", "named");
						}
					};
					call.setSourceSequence("Test.Called");
					call.setInternalInvoke(true);
					if (parallel) {
						var steps = new ParallelStep();
						sequence.add(steps);
						steps.add(call);
					} else {
						sequence.add(call);
					}
					var running = sequence.clone();
					running.context = context;
					context.requestedObject = running;
					try {
						run(context);
						resp.getWriter().write("ok");
					} finally {
						down = false;
					}
				});
				if (outage) {
					response.isUnavailable();
				} else {
					assertEquals("any other failure of the call (no cache manager here) is still left to the sequence", "ok",
							response.body.toString());
				}
			}
		}
	}

	/** What a sequence calls after the failure: Redis answers again, and it still does not run. */
	@Test public void nothingMoreRunsInARequestThatCouldNotReadItsSession() throws Exception {
		var sessionId = login();
		request(sessionId, (req, resp) -> {
			var request = new HttpServletRequestTwsWrapper(req);
			attributesUnreadable = true;
			assertThrows(SessionStoreUnavailableException.class, () -> request.getSession().getAttribute("business"));
			attributesUnreadable = false;
			var context = scripted(request, "context.set('ran', true);");
			try {
				run(context);
			} finally {
				assertNull(context.get("ran"));
			}
		}).isUnavailable();
	}

	@Test public void aReplicationThatLosesRedisAfterItsSessionIsOpenedIsRefused() throws Exception {
		var sessionId = login();
		method = "HEAD";
		path = "/fullsync";
		Engine.authenticatedSessionManager = new AuthenticatedSessionManager();
		request(sessionId, (req, resp) -> {
			Engine.theApp.couchDbManager = new CouchDbManager() {
				/** The first call of the replication once its session is opened, before it reads the roles. */
				@Override public FullSyncClient getFullSyncClient() {
					down = true;
					Engine.authenticatedSessionManager.hasRole(req.getSession(), Role.WEB_ADMIN);
					return null;
				}
			};
			new FullSyncServlet().service(req, resp);
		}).isUnavailable();
	}

	@Test public void aFileOfAProjectIsServedButNothingRunsWithoutThePins() throws Exception {
		var sessionId = login();
		Engine.PROJECTS_PATH = folder.getRoot().getCanonicalPath();
		folder.newFolder("Test");
		folder.newFile("Test/a file.txt");
		Servlet project = (req, resp) -> new ProjectInstanceForwardFilter().doFilter(req, resp,
				(r, served) -> served.getWriter().write("served"));
		for (var opened : new boolean[] { false, true }) {
			Servlet outage = (req, resp) -> {
				if (opened) {
					down = false;
					req.getSession();
				}
				down = true;
				project.service(req, resp);
			};
			path = "/projects/Test/a file.txt";
			var response = request(sessionId, outage);
			assertEquals(200, response.status);
			assertEquals("served", response.body.toString());
			for (var execution : new String[] { ".json", ".xml", "missing.json", ".fullsync/db" }) {
				path = "/projects/Test/" + execution;
				request(sessionId, outage).isUnavailable();
			}
		}
	}

	@Test public void aSoapRequestIsAnsweredWith503() throws Exception {
		var response = new Response();
		new WebServiceServlet().processException(null, response.servlet,
				new Exception(new SessionStoreUnavailableException("Redis does not answer")));
		response.isUnavailable();
	}
}
