/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation; either version 3 of the License, or
 * (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.sessions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;

/**
 * Pins of a Redis session ({@link InstancePins}) and the pin the engine sets by itself for a value that does not
 * serialize, on an in-memory session store: no Redis server required.
 */
public class InstancePinsTest {
	private static final SessionValueCodec CODEC = new SessionValueCodec();
	private RedisSessionConfiguration configuration;
	private SessionStoreMode previousMode;
	private String sessionId;

	/** One session hash; what the requests write is kept for the next ones. */
	private static final class MemoryStore implements SessionStore {
		final Map<String, String> fields = new HashMap<>();

		@Override public SessionStoreMeta readMeta(String id) {
			var now = System.currentTimeMillis();
			return new SessionStoreMeta(now, now, 1800, new HashMap<>(fields));
		}
		@Override public String readAttribute(String id, String name) { return fields.get(name); }
		@Override public Set<String> readAttributeNames(String id) { return Set.copyOf(fields.keySet()); }
		@Override public void writeDelta(String id, Map<String, String> hset, Set<String> hdel, long ttlMillis) {
			hset.forEach((k, v) -> {
				if (!k.startsWith(SessionStoreKeys.META_PREFIX)) {
					fields.put(k, v);
				}
			});
			hdel.forEach(fields::remove);
		}
		@Override public void delete(String id) { fields.clear(); }
		@Override public void shutdown() {}
	}

	/** A value no codec can write: it refers to itself. */
	public static final class Cyclic {
		public Cyclic getSelf() {
			return this;
		}
	}

	@Before public void setup() throws Exception {
		Engine.logRedis = org.apache.log4j.Logger.getLogger("instance-pins-test");
		Engine.logEngine = org.apache.log4j.Logger.getLogger("instance-pins-test");
		EnginePropertiesManager.initProperties();
		configuration = RedisSessionConfiguration.fromProperties();
		previousMode = setMode(SessionStoreMode.redis);
		sessionId = "pins-" + UUID.randomUUID();
	}

	@After public void restore() throws Exception {
		EnginePropertiesManager.setProperty(PropertyName.SESSION_REDIS_PIN_ON_SERIALIZATION_FAILURE, "false");
		setMode(previousMode);
	}

	private static SessionStoreMode setMode(SessionStoreMode mode) throws Exception {
		var field = ConvertigoHttpSessionManager.class.getDeclaredField("storeMode");
		field.setAccessible(true);
		var previous = (SessionStoreMode) field.get(ConvertigoHttpSessionManager.getInstance());
		field.set(ConvertigoHttpSessionManager.getInstance(), mode);
		return previous;
	}

	/** A request of the session: a new session object over what the store holds. */
	private RedisHttpSession request(MemoryStore store) {
		return RedisHttpSession.fromMeta(store, null, configuration, sessionId, store.readMeta(sessionId));
	}

	@Test public void aPinIsWrittenAtOnceAndSeenByTheNextRequestsOfOtherInstances() throws Exception {
		var store = new MemoryStore();
		var session = request(store);
		var local = InstancePins.localInstanceId();
		assertNotNull(local);

		assertTrue(InstancePins.pin(session, "tigo", List.of("lib_ConvertigoAssistant", " lib_ConvertigoAgentBridge "), "vibe", "release"));
		// written before the end of the request: no flush() called
		assertTrue(store.fields.containsKey(InstancePins.ATTRIBUTE));

		var other = request(store);
		var pin = InstancePins.elsewhere(other, "lib_ConvertigoAgentBridge", "another-instance");
		assertNotNull(pin);
		assertEquals("tigo", pin.name);
		assertEquals(local, pin.instance);
		assertEquals(List.of("lib_ConvertigoAssistant", "lib_ConvertigoAgentBridge"), pin.projects);
		assertTrue(pin.releasesWhenLost());
		assertEquals("vibe", pin.reason);
		// another project, or the pinned instance itself: served where the request landed
		assertNull(InstancePins.elsewhere(other, "C8Oforms", "another-instance"));
		assertNull(InstancePins.elsewhere(other, "lib_ConvertigoAssistant", local));

		assertTrue(InstancePins.unpin(other, "tigo"));
		assertFalse(store.fields.containsKey(InstancePins.ATTRIBUTE));
		assertNull(InstancePins.elsewhere(request(store), "lib_ConvertigoAssistant", "another-instance"));
		assertFalse(InstancePins.unpin(request(store), "tigo"));
	}

	/** Requests of the session at the same time, each one with the pins as they were when it started. */
	@Test public void thePinsWrittenAtTheSameTimeAreAllKept() throws Exception {
		var store = new MemoryStore();
		var first = request(store);
		var second = request(store);
		assertTrue(InstancePins.all(first).isEmpty());
		assertTrue(InstancePins.all(second).isEmpty());
		assertTrue(InstancePins.pin(first, "c8o:sql:one", null, "open SQL transaction", "release"));
		assertTrue(InstancePins.pin(second, "c8o:sql:two", null, "open SQL transaction", "release"));
		assertEquals(Set.of("c8o:sql:one", "c8o:sql:two"), InstancePins.all(request(store)).keySet());
		// the end of the requests writes nothing older
		first.flush();
		second.flush();
		assertEquals(Set.of("c8o:sql:one", "c8o:sql:two"), InstancePins.all(request(store)).keySet());

		var commit = request(store);
		var insert = request(store);
		assertEquals(2, InstancePins.all(commit).size());
		assertEquals(2, InstancePins.all(insert).size());
		assertTrue(InstancePins.pin(insert, "c8o:sql:three", null, "open SQL transaction", "release"));
		assertTrue(InstancePins.unpin(commit, "c8o:sql:one"));
		assertEquals(Set.of("c8o:sql:two", "c8o:sql:three"), InstancePins.all(request(store)).keySet());
	}

	@Test public void aPinWithoutProjectsCoversThemAllAndKeepsItsDateWhenRenewed() throws Exception {
		var store = new MemoryStore();
		var session = request(store);
		assertTrue(InstancePins.pin(session, "all", null, null, "whatever"));
		var first = InstancePins.get(request(store), "all");
		assertEquals(List.of(InstancePins.ALL_PROJECTS), first.projects);
		assertEquals(InstancePins.ON_LOST_ERROR, first.onLost);
		assertTrue(first.covers("any_project"));

		Thread.sleep(5);
		assertTrue(InstancePins.pin(request(store), "all", List.of("p1"), null, null));
		var renewed = InstancePins.get(request(store), "all");
		assertEquals(first.since, renewed.since);
		assertEquals(List.of("p1"), renewed.projects);
	}

	@Test public void aReleaseIsKeptForTheNextRequestsUntilTheNameIsPinnedAgain() throws Exception {
		var store = new MemoryStore();
		var local = InstancePins.localInstanceId();
		assertTrue(InstancePins.pin(request(store), "tigo", List.of("p"), null, "release"));
		assertTrue(InstancePins.pin(request(store), "other", List.of("q"), null, "release"));
		assertNull(InstancePins.released(request(store), "tigo"));

		assertTrue(InstancePins.release(request(store), "tigo"));
		assertNull("the pin is gone", InstancePins.get(request(store), "tigo"));
		assertEquals(local, InstancePins.released(request(store), "tigo"));
		assertNotNull("the other pins stay", InstancePins.get(request(store), "other"));
		assertNull(InstancePins.released(request(store), "other"));
		assertFalse("nothing left to release", InstancePins.release(request(store), "tigo"));
		assertEquals(local, InstancePins.released(request(store), "tigo"));

		assertTrue(InstancePins.pin(request(store), "tigo", List.of("p"), null, "release"));
		assertNull("a new pin forgets the release", InstancePins.released(request(store), "tigo"));
	}

	@Test public void nothingIsPinnedWithoutTheRedisSessionStore() throws Exception {
		setMode(SessionStoreMode.tomcat);
		var store = new MemoryStore();
		assertFalse(InstancePins.pin(request(store), "tigo", List.of("p"), null, null));
		assertNull(InstancePins.localInstanceId());
		assertTrue(store.fields.isEmpty());
	}

	@Test public void theEngineReservesTheNameOfItsOwnPin() throws Exception {
		assertFalse(InstancePins.pin(request(new MemoryStore()), InstancePins.AUTO_PIN, List.of("p"), null, null));
	}

	@Test public void aValueThatDoesNotSerializeIsLostByDefault() throws Exception {
		var store = new MemoryStore();
		var session = request(store);
		session.setAttribute("process", new Cyclic());
		session.flush();
		assertFalse(store.fields.containsKey("process"));
		assertFalse(store.fields.containsKey(InstancePins.ATTRIBUTE));
		assertNull(request(store).getAttribute("process"));
	}

	@Test public void aValueThatDoesNotSerializeStaysHereAndPinsItsSessionUntilItIsReplaced() throws Exception {
		EnginePropertiesManager.setProperty(PropertyName.SESSION_REDIS_PIN_ON_SERIALIZATION_FAILURE, "true");
		var store = new MemoryStore();
		var session = request(store);
		var value = new Cyclic();
		session.setAttribute("process", value);
		session.setAttribute("name", "kept in Redis");
		session.flush();

		assertFalse(store.fields.containsKey("process"));
		assertTrue(store.fields.containsKey("name"));
		var pin = InstancePins.get(request(store), InstancePins.AUTO_PIN);
		assertNotNull(pin);
		assertEquals(List.of("process"), pin.attributes);
		assertTrue(pin.covers("any_project"));
		assertEquals(InstancePins.ON_LOST_ERROR, pin.onLost);
		// the next request of the session on this instance still has the value
		assertSame(value, request(store).getAttribute("process"));
		// on another instance, the requests of every project are sent here
		assertNotNull(InstancePins.elsewhere(request(store), "any_project", "another-instance"));

		// a value that serializes replaces it: nothing is kept here any more, the pin goes
		var next = request(store);
		next.setAttribute("process", "now a text");
		next.flush();
		assertEquals("now a text", CODEC.deserialize("process", store.fields.get("process")));
		assertNull(InstancePins.get(request(store), InstancePins.AUTO_PIN));
		assertFalse(store.fields.containsKey(InstancePins.ATTRIBUTE));
	}

	@Test public void removingTheKeptValueDropsThePinButKeepsTheOthers() throws Exception {
		EnginePropertiesManager.setProperty(PropertyName.SESSION_REDIS_PIN_ON_SERIALIZATION_FAILURE, "true");
		var store = new MemoryStore();
		var session = request(store);
		assertTrue(InstancePins.pin(session, "tigo", List.of("p"), null, "release"));
		session.setAttribute("a", new Cyclic());
		session.setAttribute("b", new Cyclic());
		session.flush();
		assertEquals(Set.of("a", "b"), Set.copyOf(InstancePins.get(request(store), InstancePins.AUTO_PIN).attributes));

		var next = request(store);
		next.removeAttribute("a");
		next.flush();
		assertEquals(List.of("b"), InstancePins.get(request(store), InstancePins.AUTO_PIN).attributes);

		var last = request(store);
		last.removeAttribute("b");
		last.flush();
		assertNull(InstancePins.get(request(store), InstancePins.AUTO_PIN));
		assertNotNull("the pin of the project stays", InstancePins.get(request(store), "tigo"));
	}

	@Test public void unreadablePinsAreIgnored() {
		assertTrue(InstancePins.parse("not json").isEmpty());
		assertTrue(InstancePins.parse("{\"x\":{\"projects\":[\"p\"]}}").isEmpty());
		var pins = InstancePins.parse("{\"x\":{\"instance\":\"i\"}}");
		assertEquals(List.of(InstancePins.ALL_PROJECTS), pins.get("x").projects);
		var again = InstancePins.parse(InstancePins.toJson(pins)).get("x");
		assertEquals("i", again.instance);
		assertEquals(InstancePins.ON_LOST_ERROR, again.onLost);
	}
}
