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

package com.twinsoft.convertigo.engine.sessions;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import jakarta.servlet.http.HttpSession;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.util.HttpServletRequestTwsWrapper;

/**
 * Instance pins of a session, with the Redis session store: the requests of the session for the projects of a pin are
 * served by the pinned instance, whichever instance the load balancer sends them to
 * ({@link com.twinsoft.convertigo.engine.servlets.ProjectInstanceForwardFilter}). A project pins its session when a
 * request leaves on the instance a state the other instances cannot have (a running process, a value that does not
 * serialize); the engine pins it by itself when a session attribute or a context value fails its Redis serialization
 * and {@code session.redis.pin_on_serialization_failure} is on.
 * <p>
 * The pins are a session attribute ({@link #ATTRIBUTE}, a JSON text), written to Redis at once so that the next
 * requests of the session find them, wherever they land. Without the Redis session store, nothing is pinned: every
 * method answers false or null.
 */
public final class InstancePins {
	/** The session attribute of the pins: {@code {name: {instance, projects, reason, onLost, since, attributes}}}. */
	public static final String ATTRIBUTE = "__c8o_instance_pins";
	/** Session attribute: the pins released because their instance was gone, as "name=instance" lines. */
	public static final String RELEASED_ATTRIBUTE = "__c8o_instance_released";
	/** Every project of the session. */
	public static final String ALL_PROJECTS = "*";
	/** The pin of the engine itself, for the values that failed their serialization. */
	public static final String AUTO_PIN = "c8o:serialization";

	/** The pins of the engine for the SQL transactions left open, each one followed by the name of its context. */
	public static final String SQL_PIN = "c8o:sql:";

	/** The pinned instance is gone: its requests are refused with HTTP 502 (default). */
	public static final String ON_LOST_ERROR = "error";
	/** The pinned instance is gone: the pin is dropped and the request is served where it landed. */
	public static final String ON_LOST_RELEASE = "release";

	private static final long WARN_INTERVAL_MS = 60_000L;
	private static final Map<String, Long> lastWarn = new ConcurrentHashMap<>();

	private InstancePins() {
	}

	/** One pin of a session. */
	public static final class Pin {
		public final String name;
		public final String instance;
		public final List<String> projects;
		public final String reason;
		public final String onLost;
		public final long since;
		/** The attributes or context values kept on the instance, for the pin of the engine. */
		public final List<String> attributes;

		Pin(String name, String instance, List<String> projects, String reason, String onLost, long since, List<String> attributes) {
			this.name = name;
			this.instance = instance;
			this.projects = projects;
			this.reason = reason;
			this.onLost = onLost;
			this.since = since;
			this.attributes = attributes;
		}

		public boolean covers(String project) {
			return projects.contains(ALL_PROJECTS) || (project != null && projects.contains(project));
		}

		public boolean releasesWhenLost() {
			return ON_LOST_RELEASE.equals(onLost);
		}
	}

	/** True when the sessions are in Redis: the only mode where a pin means something. */
	public static boolean isAvailable() {
		try {
			return ConvertigoHttpSessionManager.isRedisMode();
		} catch (Exception e) {
			return false;
		}
	}

	/** The id of this instance, as the other instances know it, or null without the Redis session store. */
	public static String localInstanceId() {
		return isAvailable() ? RedisInstanceDiscovery.getLocalInstanceId() : null;
	}

	/**
	 * Pins the session to this instance for these projects (every project with {@link #ALL_PROJECTS} or none), under
	 * this name: a pin of the same name is replaced. Written to Redis at once.
	 *
	 * @param onLost {@link #ON_LOST_ERROR} (default) or {@link #ON_LOST_RELEASE}
	 * @return false without the Redis session store or without a session
	 */
	public static boolean pin(HttpSession session, String name, Collection<String> projects, String reason, String onLost) {
		name = trimToNull(name);
		var local = localInstanceId();
		if (session == null || name == null || local == null || AUTO_PIN.equals(name)) {
			return false;
		}
		var list = new ArrayList<String>();
		if (projects != null) {
			for (var project : projects) {
				var p = trimToNull(project);
				if (p != null && !list.contains(p)) {
					list.add(p);
				}
			}
		}
		if (list.isEmpty()) {
			list.add(ALL_PROJECTS);
		}
		// a new pin of this name: its earlier release is over
		var released = readReleased(session);
		if (released.remove(name) != null) {
			writeReleased(session, released);
		}
		var pinName = name;
		change(session, pins -> {
			var previous = pins.get(pinName);
			var since = previous != null && local.equals(previous.instance) ? previous.since : System.currentTimeMillis();
			pins.put(pinName, new Pin(pinName, local, list, trimToNull(reason), normalizeOnLost(onLost), since, List.of()));
		});
		return true;
	}

	/**
	 * Removes the pin of this name because its instance is gone, and keeps that release in the session (released): the
	 * requests after it learn that what ran on that instance is lost, whichever instance serves them. A new pin of the
	 * same name forgets it.
	 */
	public static boolean release(HttpSession session, String name) {
		name = trimToNull(name);
		if (session == null || name == null || !isAvailable()) {
			return false;
		}
		var pin = read(session).get(name);
		if (pin == null) {
			return false;
		}
		var released = readReleased(session);
		released.put(name, pin.instance);
		writeReleased(session, released);
		change(session, pins -> pins.remove(pin.name));
		return true;
	}

	/** The instance of the pin of this name that was released because it was gone, or null. */
	public static String released(HttpSession session, String name) {
		name = trimToNull(name);
		if (session == null || name == null || !isAvailable()) {
			return null;
		}
		return readReleased(session).get(name);
	}

	private static Map<String, String> readReleased(HttpSession session) {
		var released = new LinkedHashMap<String, String>();
		Object raw;
		try {
			raw = session.getAttribute(RELEASED_ATTRIBUTE);
		} catch (IllegalStateException e) {
			return released;
		}
		if (raw != null) {
			for (var line : raw.toString().split("\n")) {
				var at = line.indexOf('=');
				if (at > 0 && at < line.length() - 1) {
					released.put(line.substring(0, at), line.substring(at + 1));
				}
			}
		}
		return released;
	}

	private static void writeReleased(HttpSession session, Map<String, String> released) {
		if (released.isEmpty()) {
			session.removeAttribute(RELEASED_ATTRIBUTE);
			return;
		}
		var text = new StringBuilder();
		released.forEach((name, instance) -> text.append(text.length() > 0 ? "\n" : "").append(name).append('=').append(instance));
		session.setAttribute(RELEASED_ATTRIBUTE, text.toString());
	}

	/** Drops the pin of this name. False when the session had none. */
	public static boolean unpin(HttpSession session, String name) {
		name = trimToNull(name);
		if (session == null || name == null || !isAvailable()) {
			return false;
		}
		var pinName = name;
		if (!read(session).containsKey(pinName)) {
			return false;
		}
		change(session, pins -> pins.remove(pinName));
		return true;
	}

	/** The pin of this name, or null. */
	public static Pin get(HttpSession session, String name) {
		name = trimToNull(name);
		if (session == null || name == null || !isAvailable()) {
			return null;
		}
		return read(session).get(name);
	}

	/**
	 * The pin that sends the requests of this project elsewhere: the first one that covers it and names another
	 * instance. A pin to this instance wins over a pin elsewhere (the request is served here).
	 */
	public static Pin elsewhere(HttpSession session, String project, String localInstance) {
		return elsewhere(session, project, localInstance, null);
	}

	/**
	 * The same; when the session has SQL transactions left open on several instances, the one of the context of the request
	 * wins over the others.
	 *
	 * @param contextName the name of the context of the request, null if unknown
	 */
	public static Pin elsewhere(HttpSession session, String project, String localInstance, String contextName) {
		if (session == null || !isAvailable()) {
			return null;
		}
		var pins = read(session);
		if (contextName != null
				&& pins.values().stream().filter(pin -> pin.name.startsWith(SQL_PIN)).map(pin -> pin.instance).distinct().count() > 1) {
			var pin = pins.get(SQL_PIN + contextName);
			if (pin != null) {
				return pin.instance.equals(localInstance) ? null : pin;
			}
		}
		Pin found = null;
		for (var pin : pins.values()) {
			if (!pin.covers(project)) {
				continue;
			}
			if (pin.instance.equals(localInstance)) {
				return null;
			}
			if (found == null) {
				found = pin;
			}
		}
		return found;
	}

	/** All the pins of the session, by name. */
	public static Map<String, Pin> all(HttpSession session) {
		if (session == null || !isAvailable()) {
			return Map.of();
		}
		return read(session);
	}

	/** {@code session.redis.pin_on_serialization_failure}: the engine pins a session whose values fail to serialize. */
	public static boolean pinOnSerializationFailure() {
		try {
			return EnginePropertiesManager.getPropertyAsBoolean(PropertyName.SESSION_REDIS_PIN_ON_SERIALIZATION_FAILURE);
		} catch (Exception e) {
			return false;
		}
	}

	/**
	 * The pin of the engine once a flush of the session knows its values: the attributes kept on this instance
	 * because they failed their serialization are added, those written or removed since are taken away. The JSON
	 * text of the new pins, or null when nothing changes. Called by {@link RedisHttpSession} under its lock.
	 */
	static String autoPinJson(String currentJson, Collection<String> keptHere, Collection<String> notKeptAnyMore, String sessionId) {
		var local = localInstanceId();
		if (local == null) {
			return null;
		}
		var pins = parse(currentJson);
		var auto = pins.get(AUTO_PIN);
		var attributes = new LinkedHashSet<String>(auto != null && local.equals(auto.instance) ? auto.attributes : List.of());
		var before = new HashSet<>(attributes);
		attributes.removeAll(notKeptAnyMore);
		attributes.addAll(keptHere);
		if (attributes.equals(before) && (auto == null) == attributes.isEmpty()) {
			return null;
		}
		if (attributes.isEmpty()) {
			pins.remove(AUTO_PIN);
		} else {
			var since = auto != null && local.equals(auto.instance) ? auto.since : System.currentTimeMillis();
			pins.put(AUTO_PIN, new Pin(AUTO_PIN, local, List.of(ALL_PROJECTS), "serialization", ON_LOST_ERROR, since,
					new ArrayList<>(attributes)));
			for (var name : keptHere) {
				if (!before.contains(name)) {
					warnPinned(sessionId, name, local);
				}
			}
		}
		return toJson(pins);
	}

	/**
	 * Adds or removes context values of the pin of the engine of a session known by its id only (the context store
	 * saves the contexts of a session after its request). Written straight to the session store.
	 */
	static void updateStoredAutoPin(SessionStore store, String sessionId, Collection<String> keptHere, Collection<String> notKeptAnyMore) {
		if (store == null || sessionId == null || (keptHere.isEmpty() && notKeptAnyMore.isEmpty())) {
			return;
		}
		try {
			var codec = new SessionValueCodec();
			var raw = store.readAttribute(sessionId, ATTRIBUTE);
			String current = null;
			if (raw != null) {
				var value = codec.deserialize(ATTRIBUTE, raw);
				current = value == null ? null : value.toString();
			}
			var json = autoPinJson(current, keptHere, notKeptAnyMore, sessionId);
			if (json == null) {
				return;
			}
			var meta = store.readMeta(sessionId);
			if (meta == null) {
				return;
			}
			var ttlSeconds = meta.maxInactiveInterval();
			var hset = new HashMap<String, String>();
			hset.put(ATTRIBUTE, codec.serialize(ATTRIBUTE, json));
			store.writeDelta(sessionId, hset, Set.of(), ttlSeconds > 0 ? TimeUnit.SECONDS.toMillis(ttlSeconds) : 0L);
		} catch (Exception e) {
			Engine.logRedis.warn("(InstancePins) Failed to update the serialization pin of session " + sessionId, e);
		}
	}

	private static void warnPinned(String sessionId, String name, String local) {
		var key = sessionId + "|" + name;
		var now = System.currentTimeMillis();
		var last = lastWarn.get(key);
		if (last != null && now - last < WARN_INTERVAL_MS) {
			return;
		}
		lastWarn.put(key, now);
		if (lastWarn.size() > 10_000) {
			lastWarn.clear();
		}
		Engine.logRedis.warn("(InstancePins) '" + name + "' does not serialize: kept on " + local
				+ " and its session pinned there (session.redis.pin_on_serialization_failure)");
	}

	private static Map<String, Pin> read(HttpSession session) {
		Object raw;
		try {
			raw = session.getAttribute(ATTRIBUTE);
		} catch (IllegalStateException e) {
			return new LinkedHashMap<>();
		}
		return parse(raw == null ? null : raw.toString());
	}

	/**
	 * Written at once, a request of the session may already be on its way to another instance; and from the pins that Redis
	 * holds, those that the other requests of the session wrote meanwhile are kept.
	 */
	private static void change(HttpSession session, Consumer<Map<String, Pin>> change) {
		UnaryOperator<String> changeJson = json -> {
			var pins = parse(json);
			change.accept(pins);
			return pins.isEmpty() ? null : toJson(pins);
		};
		if (HttpServletRequestTwsWrapper.unwrapSession(session) instanceof RedisHttpSession redisSession) {
			redisSession.changeStored(ATTRIBUTE, changeJson);
			return;
		}
		var json = changeJson.apply(toJson(read(session)));
		if (json == null) {
			session.removeAttribute(ATTRIBUTE);
		} else {
			session.setAttribute(ATTRIBUTE, json);
		}
	}

	static Map<String, Pin> parse(String json) {
		var pins = new LinkedHashMap<String, Pin>();
		if (json == null || json.isBlank()) {
			return pins;
		}
		try {
			var root = JsonCodec.MAPPER.readTree(json);
			if (root == null || !root.isObject()) {
				return pins;
			}
			var names = root.fieldNames();
			while (names.hasNext()) {
				var name = names.next();
				var node = root.get(name);
				var instance = trimToNull(node.path("instance").asText(null));
				if (instance == null) {
					continue;
				}
				var projects = new ArrayList<String>();
				node.path("projects").forEach(p -> projects.add(p.asText()));
				if (projects.isEmpty()) {
					projects.add(ALL_PROJECTS);
				}
				var attributes = new ArrayList<String>();
				node.path("attributes").forEach(a -> attributes.add(a.asText()));
				pins.put(name, new Pin(name, instance, projects, trimToNull(node.path("reason").asText(null)),
						normalizeOnLost(node.path("onLost").asText(null)), node.path("since").asLong(0L), attributes));
			}
		} catch (Exception e) {
			Engine.logRedis.debug("(InstancePins) Unreadable pins ignored", e);
		}
		return pins;
	}

	static String toJson(Map<String, Pin> pins) {
		ObjectNode root = JsonCodec.MAPPER.createObjectNode();
		for (var pin : pins.values()) {
			var node = root.putObject(pin.name);
			node.put("instance", pin.instance);
			ArrayNode projects = node.putArray("projects");
			pin.projects.forEach(projects::add);
			if (pin.reason != null) {
				node.put("reason", pin.reason);
			}
			node.put("onLost", pin.onLost);
			node.put("since", pin.since);
			if (!pin.attributes.isEmpty()) {
				ArrayNode attributes = node.putArray("attributes");
				pin.attributes.forEach(attributes::add);
			}
		}
		return root.toString();
	}

	private static String normalizeOnLost(String onLost) {
		return ON_LOST_RELEASE.equalsIgnoreCase(trimToNull(onLost)) ? ON_LOST_RELEASE : ON_LOST_ERROR;
	}

	private static String trimToNull(String s) {
		if (s == null) {
			return null;
		}
		s = s.trim();
		return s.isEmpty() ? null : s;
	}
}
