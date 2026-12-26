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
import static org.junit.Assert.assertTrue;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import jakarta.servlet.http.HttpSession;

import org.junit.AfterClass;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;
import org.redisson.api.RMapCache;
import org.redisson.api.RedissonClient;
import org.redisson.api.options.KeysScanOptions;
import org.redisson.client.codec.StringCodec;

import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.ContextManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.enums.SessionAttribute;

/**
 * The Redis session store against a disposable Redis, opt-in: {@code -PredisSessionTestHost=host:port}. Its keys use a
 * prefix of their own, removed at the end; never run it against a production Redis.
 */
public class RedisSessionStoreLiveTest {
	private static final SessionValueCodec CODEC = new SessionValueCodec();
	private static RedisSessionConfiguration configuration;
	private static RedisSessionStore store;
	private static RedissonClient client;
	private static String prefix;

	@BeforeClass public static void connect() throws Exception {
		var target = System.getProperty("redisSessionTestHost", "");
		Assume.assumeTrue("set -PredisSessionTestHost=host:port to run against a disposable Redis", !target.isBlank());
		Engine.logRedis = org.apache.log4j.Logger.getLogger("redis-session-store-live-test");
		Engine.logEngine = Engine.logRedis;
		EnginePropertiesManager.initProperties();
		var hostPort = target.split(":");
		prefix = "c8o-store-test-" + UUID.randomUUID() + ":";
		EnginePropertiesManager.setProperty(PropertyName.SESSION_REDIS_HOST, hostPort[0]);
		EnginePropertiesManager.setProperty(PropertyName.SESSION_REDIS_PORT, hostPort.length > 1 ? hostPort[1] : "6379");
		EnginePropertiesManager.setProperty(PropertyName.SESSION_REDIS_PREFIX, prefix + "session");
		configuration = RedisSessionConfiguration.fromProperties();
		store = new RedisSessionStore(configuration);
		client = RedisClients.getClient(configuration);
	}

	@AfterClass public static void cleanup() {
		if (client != null) {
			client.getKeys().deleteByPattern(prefix + "*");
			client.shutdown();
		}
	}

	private static boolean inIndex(String index, String sessionId) {
		return client.getSet(prefix + "index:" + index, StringCodec.INSTANCE).contains(sessionId);
	}

	private static String newId() {
		return UUID.randomUUID().toString().replace("-", "").toUpperCase();
	}

	@Test public void theMetadataIsReadWithThePrefetchedAttributes() throws Exception {
		var id = newId();
		var session = RedisHttpSession.newSession(store, null, configuration, id);
		session.setAttribute(SessionAttribute.authenticatedUser.value(), "someone");
		session.setAttribute("business", "value");
		session.flush();

		var meta = store.readMeta(id);
		assertNotNull(meta);
		assertEquals(session.getCreationTime(), meta.creationTime());
		assertEquals(configuration.getDefaultTtlSeconds(), meta.maxInactiveInterval());
		assertEquals(RedisSessionStore.PREFETCHED_ATTRIBUTES, meta.attributes().keySet());
		assertEquals(CODEC.serialize(SessionAttribute.authenticatedUser.value(), "someone"),
				meta.attributes().get(SessionAttribute.authenticatedUser.value()));
		assertNull(meta.attributes().get(SessionAttribute.exception.value()));
		assertFalse(meta.attributes().containsKey("business"));

		var next = RedisHttpSession.fromMeta(store, null, configuration, id, meta);
		assertEquals("someone", next.getAttribute(SessionAttribute.authenticatedUser.value()));
		assertEquals("value", next.getAttribute("business"));

		assertNull("not stored", store.readMeta(newId()));
		client.getMap(configuration.key(id + "-nometa"), StringCodec.INSTANCE).put("business", "\"value\"");
		assertNull("stored without metadata", store.readMeta(id + "-nometa"));
	}

	@Test public void theWriteKeepsTheSessionsIndexes() throws Exception {
		var id = newId();
		client.getSet(prefix + "index:licensedSessions", StringCodec.INSTANCE).add(id);
		var session = RedisHttpSession.newSession(store, null, configuration, id);
		SessionAttribute.markCounted(session);
		session.flush();
		assertTrue(inIndex("sessions", id));
		assertTrue(inIndex("countedSessions", id));
		assertFalse("migrated from the legacy index", inIndex("licensedSessions", id));

		// the next requests mark it again, unchanged: it stays counted
		for (int i = 0; i < 2; i++) {
			var next = RedisHttpSession.fromMeta(store, null, configuration, id, store.readMeta(id));
			assertTrue(SessionAttribute.isCounted(next));
			SessionAttribute.markCounted(next);
			next.flush();
			assertTrue(inIndex("countedSessions", id));
		}

		var cleared = RedisHttpSession.fromMeta(store, null, configuration, id, store.readMeta(id));
		SessionAttribute.clearCounted(cleared);
		cleared.flush();
		assertTrue(inIndex("sessions", id));
		assertFalse(inIndex("countedSessions", id));

		var plain = RedisHttpSession.fromMeta(store, null, configuration, id, store.readMeta(id));
		client.getSet(prefix + "index:countedSessions", StringCodec.INSTANCE).add(id);
		plain.setAttribute("business", "value");
		plain.flush();
		assertTrue("an index the write does not concern is left as is", inIndex("countedSessions", id));
	}

	@Test public void anAttributeIsReplacedUnlessItChangedSinceItWasRead() throws Exception {
		var id = newId();
		assertTrue("a session that is over is not written", store.replaceAttribute(id, "pins", null, "\"one\""));
		assertNull(store.readAttribute(id, "pins"));
		RedisHttpSession.newSession(store, null, configuration, id).flush();
		assertFalse(store.replaceAttribute(id, "pins", "\"other\"", "\"one\""));
		assertTrue(store.replaceAttribute(id, "pins", null, "\"one\""));
		assertFalse(store.replaceAttribute(id, "pins", null, "\"two\""));
		assertEquals("\"one\"", store.readAttribute(id, "pins"));
		assertTrue(store.replaceAttribute(id, "pins", "\"one\"", "\"two\""));
		assertEquals("\"two\"", store.readAttribute(id, "pins"));
		assertTrue(store.replaceAttribute(id, "pins", "\"two\"", null));
		assertNull(store.readAttribute(id, "pins"));

		// requests of the session at the same time: none loses what another one wrote
		int requests = 8;
		var threads = new java.util.ArrayList<Thread>();
		for (int i = 0; i < requests; i++) {
			var letter = String.valueOf((char) ('a' + i));
			var session = RedisHttpSession.fromMeta(store, null, configuration, id, store.readMeta(id));
			threads.add(new Thread(() -> session.changeStored("letters", value -> value == null ? letter : value + letter)));
		}
		threads.forEach(Thread::start);
		for (var thread : threads) {
			thread.join();
		}
		assertEquals("abcdefgh", ((String) RedisHttpSession.fromMeta(store, null, configuration, id, store.readMeta(id))
				.getAttribute("letters")).chars().sorted().mapToObj(c -> String.valueOf((char) c))
				.collect(java.util.stream.Collectors.joining()));
	}

	@Test public void anInvalidatedSessionIsNeitherWrittenNorIndexed() throws Exception {
		var id = newId();
		var session = RedisHttpSession.newSession(store, null, configuration, id);
		SessionAttribute.markCounted(session);
		session.flush();
		var late = RedisHttpSession.fromMeta(store, null, configuration, id, store.readMeta(id));
		store.delete(id);
		assertFalse(inIndex("sessions", id));
		late.setAttribute("business", "late");
		SessionAttribute.markCounted(late);
		late.flush();
		assertNull(store.readMeta(id));
		assertFalse(client.getMap(configuration.key(id), StringCodec.INSTANCE).isExists());
		assertFalse(inIndex("sessions", id));
		assertFalse(inIndex("countedSessions", id));
	}

	private static RedisHttpSession request(String id) {
		return RedisHttpSession.fromMeta(store, null, configuration, id, store.readMeta(id));
	}

	private static long remainTimeToLive(String id) {
		return client.getMap(configuration.key(id), StringCodec.INSTANCE).remainTimeToLive();
	}

	private static String storedSessionOfSomeone() {
		var id = newId();
		var session = RedisHttpSession.newSession(store, null, configuration, id);
		session.setAttribute(SessionAttribute.authenticatedUser.value(), "someone");
		SessionAttribute.markCounted(session);
		session.flush();
		return id;
	}

	/** As HttpUtils.terminateSession, called by the Remove session step. */
	private static void end(String id) {
		var request = request(id);
		request.setMaxInactiveInterval(1);
		request.flush();
	}

	@Test public void aSessionEndedDuringAnotherRequestStaysEnded() throws Exception {
		for (var ownTimeout : new boolean[] { false, true }) {
			var id = storedSessionOfSomeone();
			var running = request(id);
			if (ownTimeout) {
				// the first requestable of a session gives it the timeout of its project
				running.setMaxInactiveInterval(600);
			}
			end(id);
			running.setAttribute("business", "late");
			SessionAttribute.markCounted(running);
			running.flush();
			assertTrue("own timeout: " + ownTimeout, remainTimeToLive(id) <= 1_000);

			var last = request(id);
			Thread.sleep(1_200);
			assertNull("own timeout: " + ownTimeout, store.readMeta(id));

			// a request that ends later does not store it again
			client.getSet(prefix + "index:countedSessions", StringCodec.INSTANCE).remove(id);
			last.setAttribute("business", "later");
			SessionAttribute.markCounted(last);
			last.flush();
			assertFalse(client.getMap(configuration.key(id), StringCodec.INSTANCE).isExists());
			assertFalse(inIndex("countedSessions", id));
		}
	}

	@Test public void theTimeoutGivenToASessionIsKeptByTheRequestsAlreadyRunning() throws Exception {
		var id = storedSessionOfSomeone();
		var running = request(id);
		var other = request(id);
		other.setMaxInactiveInterval(7200);
		other.flush();
		assertTrue(remainTimeToLive(id) > 7_100_000);
		running.flush();
		assertTrue(remainTimeToLive(id) > 7_100_000);
		assertEquals(7200, store.readMeta(id).maxInactiveInterval());

		// as stored by a request of a former version that ended after the session: without its timeout
		client.getMap(configuration.key(id), StringCodec.INSTANCE).remove(SessionStoreKeys.META_MAX_INACTIVE);
		request(id).flush();
		assertTrue(remainTimeToLive(id) <= configuration.getDefaultTtlSeconds() * 1000L);
		assertTrue(remainTimeToLive(id) > (configuration.getDefaultTtlSeconds() - 5) * 1000L);
	}

	@Test public void theExpiredSessionsLeaveTheIndexOfAllTheSessions() throws Exception {
		var index = client.<String>getSet(prefix + "index:sessions", StringCodec.INSTANCE);
		index.delete();
		var live = storedSessionOfSomeone();
		var expired = storedSessionOfSomeone();
		end(expired);
		Thread.sleep(1_200);
		var gone = new HashSet<String>();
		for (int i = 0; i < 2500; i++) {
			gone.add("gone-" + i);
		}
		index.addAll(gone);
		assertEquals(2502, index.size());

		store.maintain();
		assertEquals(Set.of(live), index.readAll());

		index.add(expired);
		store.maintain();
		assertTrue("purged from time to time only", index.contains(expired));
		assertEquals(1, store.purgeSessionsIndex());
		assertEquals(Set.of(live), index.readAll());
	}

	@Test public void theCountedSessionsCheckKeepsTheStoredOnesAndDropsTheOthers() throws Exception {
		var counted = client.getSet(prefix + "index:countedSessions", StringCodec.INSTANCE);
		counted.delete();
		var stored = new HashMap<String, Boolean>();
		for (int i = 0; i < 2500; i++) {
			var id = "count-" + i;
			boolean isStored = i % 3 != 0;
			if (isStored) {
				client.getMap(configuration.key(id), StringCodec.INSTANCE).put(SessionStoreKeys.META_LAST_ACCESS, "1");
			}
			stored.put(id, isStored);
		}
		counted.addAll(stored.keySet());
		var expected = stored.values().stream().filter(b -> b).count();
		assertEquals(expected, store.countCountedSessions());
		assertEquals(expected, counted.size());
		for (var entry : stored.entrySet()) {
			assertEquals(entry.getKey(), entry.getValue(), counted.contains(entry.getKey()));
		}
		counted.delete();
	}

	@Test public void theLastAccessTimeOfAStoredContextIsReadAlone() throws Exception {
		if (Engine.theApp == null) {
			Engine.theApp = new Engine();
		}
		var contexts = new RedisContextStore(configuration);
		var id = newId() + "_ctx";
		assertNull("a context not stored", contexts.readLastAccessTime(id));
		var context = new com.twinsoft.convertigo.engine.Context(id);
		context.name = "ctx";
		context.lastAccessTime = 1793125894586L;
		context.set("n", 41);
		contexts.save(context, 60);
		assertEquals(Long.valueOf(1793125894586L), contexts.readLastAccessTime(id));
		var read = contexts.read(id);
		assertEquals(1793125894586L, read.lastAccessTime);
		assertEquals(41, ((Number) read.get("n")).intValue());
		contexts.delete(id);
		assertNull(contexts.readLastAccessTime(id));
	}

	private static void saveContext(RedisContextStore contexts, String id, int ttlSeconds) {
		if (Engine.theApp == null) {
			Engine.theApp = new Engine();
		}
		var context = new com.twinsoft.convertigo.engine.Context(id);
		context.name = id.substring(id.indexOf('_') + 1);
		context.lastAccessTime = System.currentTimeMillis();
		contexts.save(context, ttlSeconds);
	}

	@Test public void theContextsAreIndexedBySessionAndByExpiry() throws Exception {
		var contexts = new RedisContextStore(configuration);
		var byExpiry = client.<String>getScoredSortedSet(prefix + "index:contextsByExpiry", StringCodec.INSTANCE);
		var s1 = newId();
		var s2 = newId();
		saveContext(contexts, s1 + "_a", 60);
		saveContext(contexts, s1 + "_b", 1);
		saveContext(contexts, s2 + "_c", 60);
		var s1Index = client.getSet(prefix + "index:sessionContexts:" + s1, StringCodec.INSTANCE);

		assertEquals(Set.of(s1 + "_a", s1 + "_b"), contexts.readSessionContextIds(s1));
		assertEquals(Set.of(s2 + "_c"), contexts.readSessionContextIds(s2));
		assertTrue("the index of a session lives as long as its contexts", s1Index.remainTimeToLive() > 55_000);
		assertTrue(contexts.readLiveContextIds().containsAll(Set.of(s1 + "_a", s1 + "_b", s2 + "_c")));

		Thread.sleep(1_200);
		var live = contexts.readLiveContextIds();
		assertFalse("expired", live.contains(s1 + "_b"));
		assertTrue(live.contains(s1 + "_a"));
		contexts.maintain();
		assertNull("purged by score", byExpiry.getScore(s1 + "_b"));
		assertNotNull(byExpiry.getScore(s1 + "_a"));

		// a write of the session keeps the index of its contexts as long as the session
		var session = RedisHttpSession.newSession(store, null, configuration, s1);
		session.flush();
		assertTrue(s1Index.remainTimeToLive() > (configuration.getDefaultTtlSeconds() - 5) * 1000L);

		contexts.delete(s1 + "_a");
		assertNull(byExpiry.getScore(s1 + "_a"));
		assertFalse(s1Index.contains(s1 + "_a"));
		assertFalse(client.getMap(configuration.contextKey(s1 + "_a"), StringCodec.INSTANCE).isExists());

		contexts.deleteBySessionPrefix(s2 + "_");
		assertFalse(client.getMap(configuration.contextKey(s2 + "_c"), StringCodec.INSTANCE).isExists());
		assertNull(byExpiry.getScore(s2 + "_c"));
		assertFalse(client.getSet(prefix + "index:sessionContexts:" + s2, StringCodec.INSTANCE).isExists());
		assertFalse("never indexed again", client.getSet(prefix + "index:contexts", StringCodec.INSTANCE).isExists());
	}

	@Test public void theExpiredContextsLeaveTheIndexOfTheirSession() throws Exception {
		var contexts = new RedisContextStore(configuration);
		var sessionId = newId();
		for (int i = 0; i < 1100; i++) {
			saveContext(contexts, sessionId + "_expired" + i, 1);
		}
		saveContext(contexts, sessionId + "_kept", 300);
		saveContext(contexts, sessionId + "_expired0", 300);
		Thread.sleep(1500);
		contexts.maintain();
		assertEquals("the contexts still stored stay in the index", Set.of(sessionId + "_kept", sessionId + "_expired0"),
				contexts.readSessionContextIds(sessionId));
		assertTrue(contexts.readLiveContextIds().containsAll(Set.of(sessionId + "_kept", sessionId + "_expired0")));
	}

	@Test public void theContextsStillStoredDoNotHideTheExpiredOnes() throws Exception {
		var contexts = new RedisContextStore(configuration);
		var byExpiry = client.<String>getScoredSortedSet(prefix + "index:contextsByExpiry", StringCodec.INSTANCE);
		var sessionId = newId();
		try {
			var stored = new java.util.HashSet<String>();
			for (int i = 0; i < 500; i++) {
				var id = sessionId + "_stored" + i;
				saveContext(contexts, id, 300);
				// the score of an instance whose clock is late
				byExpiry.add(i + 1, id);
				stored.add(id);
			}
			saveContext(contexts, sessionId + "_expired", 1);
			Thread.sleep(1500);
			contexts.maintain();
			assertNull("purged behind a whole batch of stored ones", byExpiry.getScore(sessionId + "_expired"));
			assertEquals(stored, contexts.readSessionContextIds(sessionId));
			assertNotNull(byExpiry.getScore(sessionId + "_stored0"));
		} finally {
			contexts.deleteBySessionPrefix(sessionId + "_");
		}
	}

	private static boolean isStoredOrIndexed(String contextId) {
		var sessionId = contextId.substring(0, contextId.indexOf('_'));
		return client.getMap(configuration.contextKey(contextId), StringCodec.INSTANCE).isExists()
				|| client.getScoredSortedSet(prefix + "index:contextsByExpiry", StringCodec.INSTANCE).getScore(contextId) != null
				|| client.getSet(prefix + "index:sessionContexts:" + sessionId, StringCodec.INSTANCE).contains(contextId);
	}

	@Test public void aContextOfAnInvalidatedSessionIsDeletedInsteadOfSaved() throws Exception {
		var contexts = new RedisContextStore(configuration);
		var invalidated = newId();
		var live = newId();
		saveContext(contexts, invalidated + "_a", 60);
		store.delete(invalidated);

		// saved again by a request that ended after the invalidation, here or on another instance
		saveContext(contexts, invalidated + "_a", 60);
		saveContext(new RedisContextStore(configuration), invalidated + "_b", 60);
		assertFalse(isStoredOrIndexed(invalidated + "_a"));
		assertFalse(isStoredOrIndexed(invalidated + "_b"));
		assertFalse(client.getSet(prefix + "index:sessionContexts:" + invalidated, StringCodec.INSTANCE).isExists());

		saveContext(contexts, live + "_c", 60);
		assertTrue("the contexts of the other sessions are saved", isStoredOrIndexed(live + "_c"));
		assertEquals(Set.of(live + "_c"), contexts.readSessionContextIds(live));
		contexts.delete(live + "_c");
	}

	/**
	 * A sequence invalidates the session of its request, which holds a named context: the context is gone with the
	 * other contexts of the session when the request ends, and is not indexed again (it was stored again for one second).
	 */
	@Test public void theContextOfTheRequestThatInvalidatesItsSessionIsGoneAtTheEndOfTheRequest() throws Exception {
		var contexts = new RedisContextStore(configuration);
		var manager = new LiveContextManager(contexts);
		var logger = Engine.logRedis;
		Engine.logContextManager = Engine.logContext = Engine.logUsageMonitor = logger;
		if (Engine.theApp == null) {
			Engine.theApp = new Engine();
		}
		var previousManager = Engine.theApp.contextManager;
		var storeMode = ConvertigoHttpSessionManager.class.getDeclaredField("storeMode");
		storeMode.setAccessible(true);
		var previousMode = storeMode.get(ConvertigoHttpSessionManager.getInstance());
		Engine.theApp.contextManager = manager;
		storeMode.set(ConvertigoHttpSessionManager.getInstance(), SessionStoreMode.redis);
		try {
			for (var stored : new boolean[] { true, false }) {
				var sessionId = newId();
				var session = RedisHttpSession.newSession(store, null, configuration, sessionId);
				session.flush();
				saveContext(contexts, sessionId + "_a", 60);
				saveContext(contexts, sessionId + "_b", 60);

				var context = new Context(sessionId + "_request");
				context.name = "request";
				context.lastAccessTime = System.currentTimeMillis();
				context.set("n", 1);
				if (stored) {
					contexts.save(context, 60);
				}
				manager.add(context);
				// the session of the request, which answers 1 second once invalidated
				var wrap = Class.forName("com.twinsoft.convertigo.engine.util.HttpSessionTwsWrapper")
						.getDeclaredMethod("wrap", HttpSession.class);
				wrap.setAccessible(true);
				context.httpSession = (HttpSession) wrap.invoke(null, session);

				// the request holds the lock of its context, and its sequence, run by another thread, invalidates the
				// session
				var requestLock = manager.lockContext(context);
				var sequence = new Thread(() -> context.httpSession.invalidate());
				sequence.start();
				sequence.join();
				assertFalse(isStoredOrIndexed(sessionId + "_a"));
				assertFalse(isStoredOrIndexed(sessionId + "_b"));

				// end of the request, which keeps its context (__removeContext=false): saved before its lock is released,
				// or when this instance drops its copy without the request cache
				manager.saveBeforeUnlock(null, context);
				requestLock.close();
				manager.evictFromCache(context);

				assertFalse("stored: " + stored, isStoredOrIndexed(sessionId + "_request"));
				assertFalse(client.getKeys().getKeys(KeysScanOptions.defaults().pattern(configuration.contextKey(sessionId + "_*")))
						.iterator().hasNext());
				assertFalse(client.getSet(prefix + "index:sessionContexts:" + sessionId, StringCodec.INSTANCE).isExists());
				assertFalse(client.getMap(configuration.key(sessionId), StringCodec.INSTANCE).isExists());
			}
		} finally {
			storeMode.set(ConvertigoHttpSessionManager.getInstance(), previousMode);
			Engine.theApp.contextManager = previousManager;
		}
	}

	/** Redis goes silent while a request ends: the lock of its context must be free once its lease is over. */
	@Test(timeout = 60000) public void theLockOfAContextIsFreeAfterAReleaseThatRedisDidNotAnswer() throws Exception {
		Engine.logContextManager = Engine.logRedis;
		var shortClient = RedisClients.createConfig(configuration);
		shortClient.setLockWatchdogTimeout(6000);
		shortClient.useSingleServer().setTimeout(500).setRetryAttempts(0);
		var clientField = RedisClients.class.getDeclaredField("client");
		clientField.setAccessible(true);
		var storeMode = ConvertigoHttpSessionManager.class.getDeclaredField("storeMode");
		storeMode.setAccessible(true);
		var previousMode = storeMode.get(ConvertigoHttpSessionManager.getInstance());
		var instance = org.redisson.Redisson.create(shortClient);
		clientField.set(null, instance);
		storeMode.set(ConvertigoHttpSessionManager.getInstance(), SessionStoreMode.redis);
		try {
			var manager = new ContextManager();
			var contexts = ContextManager.class.getDeclaredField("contexts");
			contexts.setAccessible(true);
			contexts.set(manager, new ConcurrentHashMap<String, Context>());
			var id = newId() + "_locked";
			var lock = manager.lockContext(id);
			var target = System.getProperty("redisSessionTestHost").split(":");
			try (var socket = new java.net.Socket(target[0], Integer.parseInt(target[1]))) {
				socket.getOutputStream().write("CLIENT PAUSE 3000 ALL\r\n".getBytes());
				socket.getInputStream().read();
				lock.close();
			}
			Thread.sleep(12000);
			assertTrue("free for the other instances", client.getLock(prefix + "lock:context:" + id).tryLock());
		} finally {
			clientField.set(null, client);
			storeMode.set(ConvertigoHttpSessionManager.getInstance(), previousMode);
			instance.shutdown();
		}
	}

	private static Context dynamicContext(ContextManager instance, String sessionId) throws Exception {
		return instance.get(null, "default*", sessionId, null, "ContextTest", null, null);
	}

	@Test public void eachDynamicContextOfASessionIsANewOne() throws Exception {
		var logger = Engine.logRedis;
		Engine.logContextManager = Engine.logContext = Engine.logUsageMonitor = logger;
		if (Engine.theApp == null) {
			Engine.theApp = new Engine();
		}
		Engine.isEngineMode();
		var contexts = new RedisContextStore(configuration);
		var a = new LiveContextManager(contexts);
		var b = new LiveContextManager(new RedisContextStore(configuration));
		var sessionId = newId();
		// as stored by a former version, which does not count them
		saveContext(contexts, sessionId + "_default2", 60);

		var first = dynamicContext(a, sessionId);
		assertEquals("default1", first.name);
		first.set("n", 1);
		// used at the same time by a request on another instance, not stored yet
		assertEquals("default3", dynamicContext(b, sessionId).name);
		a.evictFromCache(first);
		assertNotNull(contexts.read(first.contextID));

		var next = dynamicContext(a, sessionId);
		assertEquals("default4", next.name);
		assertNull("without the variables of the previous request", next.get("n"));
		assertEquals("the ones of another session", "default1", dynamicContext(b, newId()).name);

		// a context in use here whose name was asked for as it is
		var named = a.get(null, "default5", sessionId, null, "ContextTest", null, null);
		assertEquals("default6", dynamicContext(a, sessionId).name);
		assertSame(named, a.get(named.contextID));

		// the store does not answer: the name is looked for here, as before
		var offline = new LiveContextManager(new ContextStore() {
			@Override public Context read(String contextId) { return null; }
			@Override public void save(Context context, int ttlSeconds) {}
			@Override public void delete(String contextId) {}
			@Override public void deleteBySessionPrefix(String sessionIdPrefix) {}
			@Override public void shutdown() {}
		});
		assertEquals("default1", dynamicContext(offline, sessionId).name);
		assertEquals("default2", dynamicContext(offline, sessionId).name);
	}

	/** The real context manager on the Redis context store, with local locks only, which another thread cannot take. */
	private static final class LiveContextManager extends ContextManager {
		final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();

		LiveContextManager(ContextStore store) throws Exception {
			set("contexts", new ConcurrentHashMap<String, Context>());
			set("contextStore", store);
			set("inflightContexts", Proxy.newProxyInstance(getClass().getClassLoader(),
					new Class<?>[] { RMapCache.class },
					(proxy, method, args) -> "readAllKeySet".equals(method.getName()) ? Set.of() : null));
		}

		private void set(String name, Object value) throws Exception {
			var field = ContextManager.class.getDeclaredField(name);
			field.setAccessible(true);
			field.set(this, value);
		}

		private ReentrantLock lockOf(String contextID) {
			return locks.computeIfAbsent(contextID, id -> new ReentrantLock());
		}

		@Override public AutoCloseable lockContext(Context context) {
			return lockContext(context.contextID);
		}
		@Override public AutoCloseable lockContext(String contextID) {
			var lock = lockOf(contextID);
			lock.lock();
			return lock::unlock;
		}
		@Override public AutoCloseable tryLockContext(Context context, long timeoutMillis) {
			return tryLockContext(context.contextID, timeoutMillis);
		}
		@Override public AutoCloseable tryLockContext(String contextID, long timeoutMillis) {
			var lock = lockOf(contextID);
			return lock.tryLock() ? lock::unlock : null;
		}
	}

	@Test public void theFormerIndexOfTheContextsIsMovedThenRemoved() throws Exception {
		var contexts = new RedisContextStore(configuration);
		var byExpiry = client.<String>getScoredSortedSet(prefix + "index:contextsByExpiry", StringCodec.INSTANCE);
		var former = client.<String>getSet(prefix + "index:contexts", StringCodec.INSTANCE);
		var session = newId();
		var live = session + "_live";
		var gone = session + "_gone";
		saveContext(contexts, live, 60);
		// as saved by a former version: in the former index only
		byExpiry.remove(live);
		client.getSet(prefix + "index:sessionContexts:" + session, StringCodec.INSTANCE).delete();
		former.addAll(Set.of(live, gone));

		assertEquals(1, contexts.moveFormerIndex());
		assertFalse("removed", former.isExists());
		assertNotNull(byExpiry.getScore(live));
		assertNull("not stored any more", byExpiry.getScore(gone));
		assertEquals(Set.of(live), contexts.readSessionContextIds(session));
		assertTrue(client.getSet(prefix + "index:sessionContexts:" + session, StringCodec.INSTANCE).remainTimeToLive() > 0);

		// an instance of a former version writes it again during a rolling update
		former.add(live);
		assertEquals(1, contexts.moveFormerIndex());
		assertFalse(former.isExists());
		assertEquals(Set.of(live), contexts.readSessionContextIds(session));
		contexts.delete(live);
	}
}
