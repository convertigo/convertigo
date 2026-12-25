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

import java.io.Serializable;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import javax.servlet.ServletContext;
import javax.servlet.http.HttpSession;
import javax.servlet.http.HttpSessionContext;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.enums.SessionAttribute;
import com.twinsoft.convertigo.engine.util.HttpUtils;
import com.twinsoft.convertigo.engine.util.Log4jHelper;

@SuppressWarnings("deprecation")
final class RedisHttpSession implements HttpSession, Serializable {
	private static final long serialVersionUID = 1L;
	private static final Object NULL = new Object();
	private static final LocalAttributeStore LOCAL_STORE = new LocalAttributeStore();
	// Attributes whose write also updates an index of the store (see RedisSessionStore.writeDelta): written each time they
	// are set, even unchanged, so that the counted sessions index keeps the session as before.
	private static final Set<String> ALWAYS_WRITTEN = Set.of(SessionAttribute.countedSession.value());
	// A request that ends this long after its first write refreshes the TTL of its session again
	private static final long TTL_REFRESH_AFTER_MILLIS = 1000L;

	private final transient SessionStore store;
	private final transient RedisSessionConfiguration configuration;
	private final transient ServletContext servletContext;
	private final transient SessionValueCodec codec = new SessionValueCodec();
	private final transient AtomicBoolean invalidated = new AtomicBoolean(false);
	private final transient Object mutex = new Object();

	private final String id;
	private final long creationTime;
	private long lastAccessedTime;
	private int maxInactiveInterval;
	private boolean isNew;

	private boolean dirtyCreation;
	private boolean dirtyLastAccess;
	private boolean dirtyMaxInactive;

	private final Map<String, Object> cache = new HashMap<>();
	private final Set<String> dirtyAttributes = new HashSet<>();
	private final Set<String> removedAttributes = new HashSet<>();
	// The serialized form Redis holds for an attribute, as this session knows it: read by getAttribute or written by
	// flush. A dirty attribute that serializes to the same form is not written again; one modified in place serializes
	// differently and is written.
	private final Map<String, String> storedForms = new HashMap<>();
	// Serialized forms read with the metadata of the session (null for an attribute not stored), used by the first
	// getAttribute of each one instead of a read of its own
	private final Map<String, String> prefetched = new HashMap<>();
	// Attributes handled by a write made before the end of the request (flushChanges) whose value can still be modified
	// in place: the last write of the request serializes them again and writes those that changed since
	private final Set<String> mutableWrittenEarly = new HashSet<>();
	// A write was done by this session object, at writtenAt: the next ones only send what changed since
	private boolean written;
	private long writtenAt;

	private RedisHttpSession(SessionStore store, RedisSessionConfiguration configuration, ServletContext servletContext, String id,
			long creationTime, long lastAccessedTime, int maxInactiveInterval, boolean isNew) {
		this.store = store;
		this.configuration = configuration;
		this.servletContext = servletContext;
		this.id = id;
		this.creationTime = creationTime;
		this.lastAccessedTime = lastAccessedTime;
		this.maxInactiveInterval = maxInactiveInterval;
		this.isNew = isNew;
	}

	static RedisHttpSession newSession(SessionStore store, ServletContext servletContext,
			RedisSessionConfiguration configuration, String id) {
		var now = System.currentTimeMillis();
		var session = new RedisHttpSession(store, configuration, servletContext, id, now, now, configuration.getDefaultTtlSeconds(),
				true);
		session.dirtyCreation = true;
		session.dirtyLastAccess = true;
		session.dirtyMaxInactive = true;
		return session;
	}

	static RedisHttpSession fromMeta(SessionStore store, ServletContext servletContext, RedisSessionConfiguration configuration,
			String id, SessionStoreMeta meta) {
		var session = new RedisHttpSession(store, configuration, servletContext, id, meta.creationTime(), meta.lastAccessedTime(),
				meta.maxInactiveInterval(), false);
		if (meta.attributes() != null) {
			session.prefetched.putAll(meta.attributes());
		}
		return session;
	}

	void markAccessed() {
		synchronized (mutex) {
			ensureValid();
			lastAccessedTime = System.currentTimeMillis();
			dirtyLastAccess = true;
			LOCAL_STORE.touchSession(id, resolveLocalTtlSeconds());
		}
	}

	/**
	 * Last write of the request, at its end: what changed since an earlier write of the request (all of it without
	 * one), and the attributes that an earlier write sent and that were modified in place since.
	 */
	void flush() {
		flush(true);
	}

	/**
	 * Writes the changes made so far, before the context lock is released or the response is sent, so that the next
	 * requests of the session find them. Nothing is sent when nothing changed since an earlier write of the request,
	 * apart from the last access time. The request keeps its view of the session; the attributes never stored
	 * (contexts, request objects...) are left to the last write.
	 */
	void flushChanges() {
		flush(false);
	}

	/**
	 * Changes a text attribute at once, from the value that Redis holds now: another request of the session may have
	 * written it since this one read it.
	 */
	void changeStored(String name, UnaryOperator<String> change) {
		synchronized (mutex) {
			ensureValid();
			// the session itself, when this request creates it
			flushChanges();
			String read;
			String value;
			String written;
			try {
				do {
					read = store.readAttribute(id, name);
					value = change.apply(read == null ? null : String.valueOf(codec.deserialize(name, read)));
					written = value == null ? null : codec.serialize(name, value);
				} while (!Objects.equals(read, written) && !store.replaceAttribute(id, name, read, written));
			} catch (SessionStoreUnavailableException e) {
				throw e;
			} catch (Exception e) {
				SessionStoreUnavailableException.throwIfRedisDoesNotAnswer("Failed to change '" + name + "' of the session " + id, e);
				Engine.logRedis.warn("(RedisHttpSession) Failed to change '" + name + "' of the session " + id, e);
				return;
			}
			prefetched.remove(name);
			cache.put(name, value == null ? NULL : value);
			if (written == null) {
				storedForms.remove(name);
			} else {
				storedForms.put(name, written);
			}
		}
	}

	private void flush(boolean last) {
		synchronized (mutex) {
			if (invalidated.get()) {
				return;
			}
			var hset = new HashMap<String, String>();
			var hdel = new HashSet<String>();

			if (dirtyCreation) {
				hset.put(SessionStoreKeys.META_CREATION, Long.toString(creationTime));
			}
			if (dirtyMaxInactive) {
				hset.put(SessionStoreKeys.META_MAX_INACTIVE, Integer.toString(maxInactiveInterval));
			}

			for (var name : removedAttributes) {
				if (name != null && !SessionAttributeFilter.isNeverStored(name)) {
					hdel.add(name);
				}
			}

			var handled = new HashSet<String>();
			var mutable = new HashSet<String>();
			// values that failed their serialization, kept on this instance (session.redis.pin_on_serialization_failure)
			var keptHere = new HashSet<String>();
			var autoPin = InstancePins.pinOnSerializationFailure();
			for (var name : dirtyAttributes) {
				if (name == null) {
					continue;
				}
				if (removedAttributes.contains(name)) {
					continue;
				}
				if (!last && SessionAttributeFilter.isNeverStored(name)) {
					// nothing to write
					continue;
				}
				handled.add(name);
				var value = cache.get(name);
				value = value == NULL ? null : value;
				value = SessionAttributeFilter.sanitizeValue(this, name, value);
				if (value == null) {
					if (!SessionAttributeFilter.isNeverStored(name)) {
						hdel.add(name);
					}
					if (last) {
						cache.put(name, NULL);
					}
					continue;
				}
				try {
					var serialized = codec.serialize(name, value);
					if (!last && isMutable(value)) {
						mutable.add(name);
					}
					if (serialized != null && serialized.equals(storedForms.get(name)) && !ALWAYS_WRITTEN.contains(name)) {
						continue;
					}
					hset.put(name, serialized);
				} catch (Exception e) {
					hdel.add(name);
					if (autoPin && !InstancePins.ATTRIBUTE.equals(name)) {
						keepHere(name, value, keptHere, e);
						continue;
					}
					Engine.logRedis.warn("(RedisHttpSession) Skip attribute '" + name + "' serialization failure", e);
					if (last) {
						cache.put(name, NULL);
					}
				}
			}

			if (last) {
				for (var name : mutableWrittenEarly) {
					if (handled.contains(name) || removedAttributes.contains(name) || hdel.contains(name)) {
						continue;
					}
					var value = cache.get(name);
					if (value == null || value == NULL) {
						continue;
					}
					try {
						var serialized = codec.serialize(name, value);
						if (serialized != null && !serialized.equals(storedForms.get(name))) {
							hset.put(name, serialized);
						}
					} catch (Exception e) {
						hdel.add(name);
						if (autoPin) {
							keepHere(name, value, keptHere, e);
							continue;
						}
						Engine.logRedis.warn("(RedisHttpSession) Skip attribute '" + name + "' serialization failure", e);
					}
				}
			}

			updateAutoPin(hset, hdel, keptHere, last);

			hdel.remove(SessionStoreKeys.META_CREATION);
			hdel.remove(SessionStoreKeys.META_LAST_ACCESS);
			hdel.remove(SessionStoreKeys.META_MAX_INACTIVE);

			var ttlSeconds = maxInactiveInterval > 0 ? maxInactiveInterval : configuration.getDefaultTtlSeconds();
			var ttlMillis = ttlSeconds > 0 ? ttlSeconds * 1000L : 0L;
			// The first write of the request refreshes the TTL as before. The next ones are needed for a change only
			// (the last access time alone moves by a few milliseconds), or at the end of a request that went on long
			// after its first write, so that the session still expires counting from the end of the request.
			var now = System.currentTimeMillis();
			var send = !written || !hset.isEmpty() || !hdel.isEmpty()
					|| (last && ttlMillis > 0 && now - writtenAt > TTL_REFRESH_AFTER_MILLIS);
			if (send) {
				if (dirtyLastAccess) {
					hset.put(SessionStoreKeys.META_LAST_ACCESS, Long.toString(lastAccessedTime));
				}
				if (!hset.isEmpty() || !hdel.isEmpty() || ttlMillis > 0) {
					store.writeDelta(id, hset, hdel, ttlMillis);
				}
				written = true;
				writtenAt = now;
				dirtyLastAccess = false;
			}
			for (var entry : hset.entrySet()) {
				if (!entry.getKey().startsWith(SessionStoreKeys.META_PREFIX) && entry.getValue() != null) {
					storedForms.put(entry.getKey(), entry.getValue());
				}
			}
			for (var name : hdel) {
				storedForms.remove(name);
			}

			dirtyCreation = false;
			dirtyMaxInactive = false;
			removedAttributes.clear();
			if (last) {
				dirtyAttributes.clear();
				mutableWrittenEarly.clear();
				isNew = false;
			} else {
				dirtyAttributes.removeAll(handled);
				mutableWrittenEarly.removeAll(handled);
				mutableWrittenEarly.removeAll(hdel);
				mutableWrittenEarly.addAll(mutable);
			}
		}
	}

	/**
	 * A value that fails its serialization stays on this instance, as a stateful attribute that this session reads
	 * first, instead of being lost for the next requests: the pin of the engine sends them here.
	 */
	private void keepHere(String name, Object value, Set<String> keptHere, Exception cause) {
		LOCAL_STORE.setAttribute(id, name, value, resolveLocalTtlSeconds());
		keptHere.add(name);
		if (Engine.logRedis.isDebugEnabled()) {
			Engine.logRedis.debug("(RedisHttpSession) Attribute '" + name + "' kept on this instance: serialization failure", cause);
		}
	}

	/**
	 * Updates the pin of the engine in this write: the attributes kept here are added to it, those written to Redis or
	 * removed since are taken away; the pin is dropped once it keeps nothing.
	 */
	private void updateAutoPin(Map<String, String> hset, Set<String> hdel, Set<String> keptHere, boolean last) {
		var current = cache.containsKey(InstancePins.ATTRIBUTE) ? cache.get(InstancePins.ATTRIBUTE) : null;
		if (current == null && keptHere.isEmpty() && !storedForms.containsKey(InstancePins.ATTRIBUTE)
				&& !prefetched.containsKey(InstancePins.ATTRIBUTE)) {
			// no pin read nor written by this session, nothing kept here: nothing to update
			return;
		}
		var currentJson = current == null || current == NULL ? null : current.toString();
		if (current == null) {
			try {
				var pins = getAttribute(InstancePins.ATTRIBUTE);
				currentJson = pins == null ? null : pins.toString();
			} catch (SessionStoreUnavailableException e) {
				// as a write that fails: the answer of the request does not change, and the pins stored are not replaced
				Engine.logRedis.warn("(RedisHttpSession) Failed to update the serialization pin of session " + id, e);
				return;
			}
		}
		var notKeptAnyMore = new HashSet<String>(hset.keySet());
		for (var name : hdel) {
			if (!keptHere.contains(name)) {
				notKeptAnyMore.add(name);
			}
		}
		var json = InstancePins.autoPinJson(currentJson, keptHere, notKeptAnyMore, id);
		if (json == null) {
			return;
		}
		try {
			if (InstancePins.parse(json).isEmpty()) {
				hdel.add(InstancePins.ATTRIBUTE);
				hset.remove(InstancePins.ATTRIBUTE);
				cache.put(InstancePins.ATTRIBUTE, NULL);
			} else {
				hset.put(InstancePins.ATTRIBUTE, codec.serialize(InstancePins.ATTRIBUTE, json));
				hdel.remove(InstancePins.ATTRIBUTE);
				cache.put(InstancePins.ATTRIBUTE, json);
			}
			dirtyAttributes.remove(InstancePins.ATTRIBUTE);
		} catch (Exception e) {
			Engine.logRedis.warn("(RedisHttpSession) Failed to write the serialization pin of session " + id, e);
		}
	}

	/** False for the values that cannot change once set, which need no new serialization at the end of the request. */
	private static boolean isMutable(Object value) {
		return !(value instanceof String || value instanceof Boolean || value instanceof Character || value instanceof Integer
				|| value instanceof Long || value instanceof Double || value instanceof Float || value instanceof Short
				|| value instanceof Byte || value instanceof java.math.BigInteger || value instanceof java.math.BigDecimal
				|| value instanceof Enum<?>);
	}

	@Override
	public long getCreationTime() {
		synchronized (mutex) {
			ensureValid();
			return creationTime;
		}
	}

	@Override
	public String getId() {
		return id;
	}

	@Override
	public long getLastAccessedTime() {
		synchronized (mutex) {
			ensureValid();
			return lastAccessedTime;
		}
	}

	@Override
	public ServletContext getServletContext() {
		return servletContext;
	}

	@Override
	public void setMaxInactiveInterval(int interval) {
		synchronized (mutex) {
			ensureValid();
			maxInactiveInterval = interval;
			dirtyMaxInactive = true;
			LOCAL_STORE.touchSession(id, resolveLocalTtlSeconds());
		}
	}

	@Override
	public int getMaxInactiveInterval() {
		synchronized (mutex) {
			ensureValid();
			return maxInactiveInterval;
		}
	}

	@Override
	public HttpSessionContext getSessionContext() {
		return null;
	}

	@Override
	public Object getAttribute(String name) {
		synchronized (mutex) {
			ensureValid();
			if (name == null) {
				return null;
			}
			var localValue = LOCAL_STORE.getAttribute(id, name, resolveLocalTtlSeconds());
			if (localValue != null) {
				return localValue;
			}
			if (removedAttributes.contains(name)) {
				return null;
			}
			if (cache.containsKey(name)) {
				var v = cache.get(name);
				return v == NULL ? null : v;
			}
			if (SessionAttributeFilter.isNeverStored(name)) {
				// flush never writes it: no need to read it
				cache.put(name, NULL);
				return null;
			}
			var raw = prefetched.containsKey(name) ? prefetched.remove(name) : store.readAttribute(id, name);
			if (raw == null) {
				cache.put(name, NULL);
				storedForms.remove(name);
				return null;
			}
			try {
				var value = codec.deserialize(name, raw);
				cache.put(name, value != null ? value : NULL);
				storedForms.put(name, raw);
				return value;
			} catch (Exception e) {
				Engine.logRedis.warn("(RedisHttpSession) Failed to deserialize attribute '" + name + "'", e);
				removedAttributes.add(name);
				dirtyAttributes.remove(name);
				cache.put(name, NULL);
				return null;
			}
		}
	}

	@Override
	public Object getValue(String name) {
		return getAttribute(name);
	}

	@Override
	public Enumeration<String> getAttributeNames() {
		synchronized (mutex) {
			ensureValid();
			var names = new HashSet<String>();
			names.addAll(store.readAttributeNames(id));
			names.addAll(LOCAL_STORE.getAttributeNames(id, resolveLocalTtlSeconds()));
			for (var entry : cache.entrySet()) {
				if (entry.getKey() != null && entry.getValue() != NULL) {
					names.add(entry.getKey());
				}
			}
			names.removeAll(removedAttributes);
			names.removeIf(name -> name == null || name.startsWith(SessionStoreKeys.META_PREFIX));
			return Collections.enumeration(names);
		}
	}

	@Override
	public String[] getValueNames() {
		return Collections.list(getAttributeNames()).toArray(String[]::new);
	}

	@Override
	public void setAttribute(String name, Object value) {
		synchronized (mutex) {
			ensureValid();
			if (name == null) {
				return;
			}
			LOCAL_STORE.removeAttribute(id, name, resolveLocalTtlSeconds());
			cache.put(name, value != null ? value : NULL);
			dirtyAttributes.add(name);
			removedAttributes.remove(name);
			lastAccessedTime = System.currentTimeMillis();
			dirtyLastAccess = true;
		}
	}

	@Override
	public void putValue(String name, Object value) {
		setAttribute(name, value);
	}

	@Override
	public void removeAttribute(String name) {
		synchronized (mutex) {
			ensureValid();
			if (name == null) {
				return;
			}
			LOCAL_STORE.removeAttribute(id, name, resolveLocalTtlSeconds());
			cache.put(name, NULL);
			removedAttributes.add(name);
			dirtyAttributes.remove(name);
			lastAccessedTime = System.currentTimeMillis();
			dirtyLastAccess = true;
		}
	}

	@Override
	public void removeValue(String name) {
		removeAttribute(name);
	}

	@Override
	public void invalidate() {
		if (invalidated.compareAndSet(false, true)) {
			try {
				store.delete(id);
			} catch (Exception e) {
				Engine.logRedis.warn("(RedisHttpSession) Failed to invalidate session", e);
			} finally {
				removeContexts();
				LOCAL_STORE.invalidate(id);
				synchronized (mutex) {
					cache.clear();
					dirtyAttributes.clear();
					removedAttributes.clear();
					storedForms.clear();
					prefetched.clear();
				}
			}
		}
	}

	/** The contexts of an invalidated session are removed with it, as with the in-memory store. */
	private void removeContexts() {
		try {
			var contextManager = Engine.theApp != null ? Engine.theApp.contextManager : null;
			if (contextManager != null) {
				contextManager.removeAll(id);
			}
		} catch (Exception e) {
			Engine.logRedis.warn("(RedisHttpSession) Failed to remove the contexts of the invalidated session " + id, e);
		}
	}

	@Override
	public boolean isNew() {
		synchronized (mutex) {
			ensureValid();
			return isNew;
		}
	}

	boolean isInvalidatedInternal() {
		return invalidated.get();
	}

	private int resolveLocalTtlSeconds() {
		return maxInactiveInterval > 0 ? maxInactiveInterval : configuration.getDefaultTtlSeconds();
	}

	Object getStatefulAttribute(String name) {
		synchronized (mutex) {
			ensureValid();
			if (name == null) {
				return null;
			}
			return LOCAL_STORE.getAttribute(id, name, resolveLocalTtlSeconds());
		}
	}

	/** The engine-local attribute of this session, created once for all the requests of the session on this engine. */
	Object computeStatefulAttributeIfAbsent(String name, Supplier<?> factory) {
		synchronized (mutex) {
			ensureValid();
			var value = LOCAL_STORE.computeIfAbsent(id, name, factory, resolveLocalTtlSeconds());
			cache.put(name, NULL);
			removedAttributes.add(name);
			dirtyAttributes.remove(name);
			lastAccessedTime = System.currentTimeMillis();
			dirtyLastAccess = true;
			return value;
		}
	}

	void setStatefulAttribute(String name, Object value) {
		synchronized (mutex) {
			ensureValid();
			if (name == null) {
				return;
			}
			if (value == null) {
				LOCAL_STORE.removeAttribute(id, name, resolveLocalTtlSeconds());
			} else {
				LOCAL_STORE.setAttribute(id, name, value, resolveLocalTtlSeconds());
			}
			cache.put(name, NULL);
			removedAttributes.add(name);
			dirtyAttributes.remove(name);
			lastAccessedTime = System.currentTimeMillis();
			dirtyLastAccess = true;
		}
	}

	void removeStatefulAttribute(String name) {
		synchronized (mutex) {
			ensureValid();
			if (name == null) {
				return;
			}
			LOCAL_STORE.removeAttribute(id, name, resolveLocalTtlSeconds());
			cache.put(name, NULL);
			removedAttributes.add(name);
			dirtyAttributes.remove(name);
			lastAccessedTime = System.currentTimeMillis();
			dirtyLastAccess = true;
		}
	}

	private void ensureValid() {
		if (invalidated.get()) {
			throw new IllegalStateException("Session has been invalidated");
		}
	}

	private static final class LocalAttributeStore {
		private static final long CLEANUP_INTERVAL_MILLIS = 10000L;
		private final ConcurrentHashMap<String, LocalSessionData> sessions = new ConcurrentHashMap<>();

		LocalAttributeStore() {
			var cleaner = new Thread(this::cleanupLoop);
			cleaner.setDaemon(true);
			cleaner.setName("RedisSession LocalAttributeStore Cleaner");
			cleaner.start();
		}

		void touchSession(String sessionId, int ttlSeconds) {
			if (sessionId == null) {
				return;
			}
			getSessionIfPresent(sessionId, ttlSeconds);
		}

		Object getAttribute(String sessionId, String name, int ttlSeconds) {
			if (sessionId == null || name == null) {
				return null;
			}
			var data = getSessionIfPresent(sessionId, ttlSeconds);
			if (data == null) {
				return null;
			}
			return data.attributes.get(name);
		}

		void setAttribute(String sessionId, String name, Object value, int ttlSeconds) {
			if (sessionId == null || name == null) {
				return;
			}
			if (value == null) {
				removeAttribute(sessionId, name, ttlSeconds);
				return;
			}
			var data = getOrCreateSession(sessionId, ttlSeconds);
			var previous = data.attributes.put(name, value);
			if (previous != null && previous != value) {
				closeValue(previous);
			}
		}

		Object computeIfAbsent(String sessionId, String name, Supplier<?> factory, int ttlSeconds) {
			return getOrCreateSession(sessionId, ttlSeconds).attributes.computeIfAbsent(name, key -> factory.get());
		}

		void removeAttribute(String sessionId, String name, int ttlSeconds) {
			if (sessionId == null || name == null) {
				return;
			}
			var data = getSessionIfPresent(sessionId, ttlSeconds);
			if (data == null) {
				return;
			}
			var previous = data.attributes.remove(name);
			if (previous != null) {
				closeValue(previous);
			}
		}

		Set<String> getAttributeNames(String sessionId, int ttlSeconds) {
			if (sessionId == null) {
				return Collections.emptySet();
			}
			var data = getSessionIfPresent(sessionId, ttlSeconds);
			if (data == null) {
				return Collections.emptySet();
			}
			return new HashSet<>(data.attributes.keySet());
		}

		void invalidate(String sessionId) {
			if (sessionId == null) {
				return;
			}
			var data = sessions.remove(sessionId);
			if (data != null) {
				closeSession(data);
			}
		}

		private LocalSessionData getSessionIfPresent(String sessionId, int ttlSeconds) {
			var data = sessions.get(sessionId);
			if (data == null) {
				return null;
			}
			var now = System.currentTimeMillis();
			if (data.isExpired(now)) {
				if (sessions.remove(sessionId, data)) {
					closeSession(data);
				}
				return null;
			}
			data.touch(now, ttlSeconds);
			return data;
		}

		private LocalSessionData getOrCreateSession(String sessionId, int ttlSeconds) {
			var now = System.currentTimeMillis();
			while (true) {
				var data = sessions.get(sessionId);
				if (data == null) {
					var created = new LocalSessionData(now, ttlSeconds);
					var previous = sessions.putIfAbsent(sessionId, created);
					if (previous == null) {
						return created;
					}
					data = previous;
				}
				if (data.isExpired(now)) {
					if (sessions.remove(sessionId, data)) {
						closeSession(data);
					}
					continue;
				}
				data.touch(now, ttlSeconds);
				return data;
			}
		}

		private void cleanupLoop() {
			Log4jHelper.mdcClear();
			while (true) {
				try {
					Thread.sleep(CLEANUP_INTERVAL_MILLIS);
					cleanupExpired();
				} catch (InterruptedException ignore) {
					Thread.currentThread().interrupt();
					return;
				} catch (Exception ignore) {
					// ignore
				}
			}
		}

		private void cleanupExpired() {
			var now = System.currentTimeMillis();
			for (var entry : sessions.entrySet()) {
				var data = entry.getValue();
				if (data == null || !data.isExpired(now)) {
					continue;
				}
				if (sessions.remove(entry.getKey(), data)) {
					closeSession(data);
				}
			}
		}

		private void closeSession(LocalSessionData data) {
			for (var value : data.attributes.values()) {
				closeValue(value);
			}
			data.attributes.clear();
		}

		private void closeValue(Object value) {
			if (value instanceof org.apache.commons.httpclient.HttpClient httpClient) {
				HttpUtils.closeHttpClient3(httpClient);
			} else if (value instanceof AutoCloseable closeable) {
				try {
					closeable.close();
				} catch (Exception e) {
					Engine.logRedis.warn("(RedisHttpSession) Failed to close local session attribute", e);
				}
			}
		}
	}

	private static final class LocalSessionData {
		private final ConcurrentHashMap<String, Object> attributes = new ConcurrentHashMap<>();
		private volatile long lastAccessTime;
		private volatile int ttlSeconds;

		private LocalSessionData(long now, int ttlSeconds) {
			this.lastAccessTime = now;
			this.ttlSeconds = ttlSeconds;
		}

		private void touch(long now, int ttlSeconds) {
			this.lastAccessTime = now;
			this.ttlSeconds = ttlSeconds;
		}

		private boolean isExpired(long now) {
			return ttlSeconds > 0 && (now - lastAccessTime) > ttlSeconds * 1000L;
		}
	}
}
