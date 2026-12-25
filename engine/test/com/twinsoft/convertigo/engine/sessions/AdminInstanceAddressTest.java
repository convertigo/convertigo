/* Copyright (c) 2001-2026 Convertigo SA. Licensed under the GNU AGPL v3. */
package com.twinsoft.convertigo.engine.sessions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.redisson.api.RMapCache;
import org.redisson.api.RedissonClient;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.servlets.AdminInstanceForwardFilter;

/** The instances of a cluster can have the same configured address: a request for one is never answered by another. */
public class AdminInstanceAddressTest {
	private static final String COMMON = "https://apps.example.com/convertigo";
	private static final String OWN = "http://10.0.0.2:28080/convertigo";
	private static final List<String> LOCALS = List.of("127.0.1.1", "127.0.0.1", "[::1]", "[0:0:0:0:0:0:0:1]", "localhost", "0.0.0.0");

	/** The discovery entries, in place of Redis. */
	private final Map<String, String> records = new ConcurrentHashMap<>();
	private Object previousMode;
	private Object previousRedis;
	private Object previousClient;
	private final Map<String, Object> previousAddress = new HashMap<>();
	private AuthenticatedSessionManager previousSessions;

	@Before
	public void setUp() throws Exception {
		Engine.logEngine = Engine.logRedis = Engine.logContext = Logger.getLogger(getClass());
		EnginePropertiesManager.initProperties();
		// resolved once, before the address of the test
		RedisInstanceDiscovery.getLocalBaseUrl();
		previousMode = set(field(ConvertigoHttpSessionManager.class, "storeMode"), SessionStoreMode.redis);
		for (var name : List.of("localInstanceId", "localBaseUrl", "localOwnUrl", "configuredBaseUrl")) {
			previousAddress.put(name, field(RedisInstanceDiscovery.class, name).get(null));
		}
		set(field(RedisInstanceDiscovery.class, "configuredBaseUrl"), COMMON);
		previousRedis = set(field(RedisClients.class, "configuration"), RedisSessionConfiguration.fromProperties());
		previousClient = set(field(RedisClients.class, "client"), Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { RedissonClient.class }, (client, call, names) -> !call.getName().equals("getMapCache") ? null
						: Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { RMapCache.class },
								(map, method, args) -> switch (method.getName()) {
								case "get" -> records.get(args[0]);
								case "fastPut" -> records.put((String) args[0], (String) args[1]) == null;
								default -> null;
								})));
		previousSessions = Engine.authenticatedSessionManager;
		Engine.authenticatedSessionManager = new AuthenticatedSessionManager() {
			@Override
			public boolean isAuthenticated(HttpSession session) {
				return true;
			}
		};
	}

	@After
	public void tearDown() throws Exception {
		set(field(ConvertigoHttpSessionManager.class, "storeMode"), previousMode);
		for (var address : previousAddress.entrySet()) {
			set(field(RedisInstanceDiscovery.class, address.getKey()), address.getValue());
		}
		set(field(RedisClients.class, "configuration"), previousRedis);
		set(field(RedisClients.class, "client"), previousClient);
		Engine.authenticatedSessionManager = previousSessions;
	}

	@Test
	public void anInstanceWithTheCommonAddressIsReachedAtItsOwn() {
		assertEquals(OWN, baseUrl("{\"baseUrl\":\"" + COMMON + "/\",\"ownUrl\":\"" + OWN + "\"}"));
	}

	@Test
	public void anInstanceWithItsOwnConfiguredAddressIsReachedAtThisOne() {
		var configured = "https://engine-b.example.com/convertigo";
		assertEquals(configured, baseUrl("{\"baseUrl\":\"" + configured + "\",\"ownUrl\":\"" + OWN + "\"}"));
		// a frontend with one path or port for each instance
		for (var other : List.of("https://apps.example.com/engine-b", "https://apps.example.com:9002/convertigo")) {
			assertEquals(other, baseUrl("{\"baseUrl\":\"" + other + "\",\"ownUrl\":\"" + OWN + "\"}"));
		}
	}

	@Test
	public void theRecordsWithoutOwnAddressAreStillRead() {
		var record = "{\"baseUrl\":\"" + COMMON + "\"}";
		assertEquals(COMMON, baseUrl(record));
		assertTrue(RedisInstanceDiscovery.parseInfo("engine-b", record).onlyCommonUrl);
		record = "{\"baseUrl\":\"" + OWN + "\"}";
		assertEquals(OWN, baseUrl(record));
		assertFalse(RedisInstanceDiscovery.parseInfo("engine-b", record).onlyCommonUrl);
		assertNull(baseUrl("{\"ownUrl\":\"" + OWN + "\"}"));
	}

	@Test
	public void withoutConfiguredAddressHereTheAnnouncedOneIsUsed() throws Exception {
		set(field(RedisInstanceDiscovery.class, "configuredBaseUrl"), null);
		assertEquals(COMMON, baseUrl("{\"baseUrl\":\"" + COMMON + "\",\"ownUrl\":\"" + OWN + "\"}"));
	}

	/** An older instance that announces only the common address: another one could answer. Nothing is sent. */
	@Test
	public void aRequestIsNotSentToTheCommonAddress() throws Exception {
		records.put("engine-b", "{\"baseUrl\":\"" + COMMON + "\"}");
		var served = new AtomicBoolean();
		var status = new AtomicInteger(200);
		var body = new StringWriter();
		new AdminInstanceForwardFilter().doFilter(request("engine-b", null), response(status, body),
				(request, response) -> served.set(true));
		assertFalse(served.get());
		assertEquals(502, status.get());
		assertTrue(body.toString(), body.toString().contains("common address"));
	}

	/** Such a request says nothing of the address of this instance: the host of the common address is not its own. */
	@Test
	public void aRequestThroughTheLoopbackKeepsTheOwnAddress() throws Exception {
		startEngineB(COMMON, "10.0.0.1");
		assertEquals("http://10.0.0.1:28080/convertigo", announcedAfterRequestOn("127.0.0.1", 28080, COMMON).baseUrl);
		assertEquals("http://10.0.0.9:28080/convertigo", announcedAfterRequestOn("10.0.0.9", 28080, COMMON).baseUrl);
	}

	/** The host name can lead to a network that the others do not reach: its own configured address is still used. */
	@Test
	public void aRequestThroughTheLoopbackKeepsTheConfiguredHostOfOneInstance() throws Exception {
		startEngineB("http://engine-b:28080/convertigo", "192.168.0.1");
		assertEquals("http://engine-b:28080/convertigo",
				announcedAfterRequestOn("127.0.0.1", 28080, "http://engine-a:28080/convertigo").baseUrl);
	}

	/** Also when it is the configured address, common to the instances: the one found at startup can be on another network. */
	@Test
	public void theAddressOfADirectRequestIsAlwaysTheOwnOne() throws Exception {
		startEngineB(OWN, "192.168.0.1");
		assertEquals(OWN, announcedAfterRequestOn("10.0.0.2", 28080, OWN).baseUrl);
	}

	/** With "127.0.1.1 engine-b" in /etc/hosts, the address of the host is a local one: it leads the others to themselves. */
	@Test
	public void aLocalAddressNeverReplacesTheConfiguredOne() throws Exception {
		for (var local : LOCALS) {
			startEngineB("http://engine-b:28080/convertigo", local);
			var engineB = announcedAfterRequestOn("127.0.0.1", 28080, "http://engine-a:28080/convertigo");
			assertEquals(local, "http://engine-b:28080/convertigo", engineB.baseUrl);
			assertFalse(local, engineB.onlyCommonUrl);
			assertFalse(records.get("engine-b"), records.get("engine-b").contains(local));
			// the address of a direct request is a real one
			assertEquals(local, OWN, announcedAfterRequestOn("10.0.0.2", 28080, "http://engine-a:28080/convertigo").baseUrl);
			assertEquals(local, OWN, announcedAfterRequestOn("127.0.0.1", 28080, "http://engine-a:28080/convertigo").baseUrl);
		}
	}

	/** The common address can be the one of this instance: it is tried, a loop is an error. */
	@Test
	public void aLocalAddressIsNotTheOwnOneBehindTheCommonAddress() throws Exception {
		for (var common : List.of("http://apps/convertigo", "http://apps:28080/convertigo")) {
			for (var local : LOCALS) {
				startEngineB(common, local);
				var engineB = announcedAfterRequestOn("127.0.0.1", 28080, common);
				assertEquals(local, "http://apps:28080/convertigo", engineB.baseUrl);
				assertFalse(local, engineB.onlyCommonUrl);
				assertFalse(records.get("engine-b"), records.get("engine-b").contains(local));
				assertEquals(local, OWN, announcedAfterRequestOn("10.0.0.2", 28080, common).baseUrl);
			}
		}
	}

	/** Two servers on one machine with the same configured address: the port tells them apart. */
	@Test
	public void behindTheCommonAddressTheServersOfOneMachineKeepTheirPorts() throws Exception {
		for (var common : List.of("http://apps/convertigo", "http://apps:28080/convertigo")) {
			for (var port : new int[] { 28080, 28081 }) {
				startEngineB(common, "127.0.1.1");
				var engineB = announcedAfterRequestOn("127.0.0.1", port, common);
				assertEquals("http://apps:" + port + "/convertigo", engineB.baseUrl);
				assertFalse(common + " " + port, engineB.onlyCommonUrl);
			}
		}
	}

	/** Several servers on one machine, without configured address: the local one with the port of each leads to it. */
	@Test
	public void withoutConfiguredAddressALocalOneTakesThePortOfTheServer() throws Exception {
		startEngineB(null, "127.0.1.1");
		var engineB = announcedAfterRequestOn("127.0.0.1", 38080, null);
		assertEquals("http://127.0.1.1:38080/convertigo", engineB.baseUrl);
		assertFalse(engineB.onlyCommonUrl);
	}

	private void startEngineB(String configured, String address) throws Exception {
		records.clear();
		var own = "http://" + address + ":28080/convertigo";
		set(field(RedisInstanceDiscovery.class, "localInstanceId"), "engine-b");
		set(field(RedisInstanceDiscovery.class, "configuredBaseUrl"), configured);
		set(field(RedisInstanceDiscovery.class, "localBaseUrl"), configured != null ? configured : own);
		set(field(RedisInstanceDiscovery.class, "localOwnUrl"), own);
	}

	/** What an instance with this configured address reads of engine-b, after a request that engine-b received. */
	private RedisInstanceDiscovery.InstanceInfo announcedAfterRequestOn(String localAddr, int port, String readerConfigured)
			throws Exception {
		RedisInstanceDiscovery.updateFromRequest(request(null, null, localAddr, port));
		// the next heartbeat, also when the request changed nothing
		var heartbeat = RedisInstanceDiscovery.class.getDeclaredMethod("heartbeat");
		heartbeat.setAccessible(true);
		heartbeat.invoke(null);
		var configured = set(field(RedisInstanceDiscovery.class, "configuredBaseUrl"), readerConfigured);
		try {
			return RedisInstanceDiscovery.parseInfo("engine-b", records.get("engine-b"));
		} finally {
			set(field(RedisInstanceDiscovery.class, "configuredBaseUrl"), configured);
		}
	}

	/** The address of the target leads back to the instance that forwards the request. */
	@Test
	public void aRequestForAnotherInstanceThatComesBackIsAnError() throws Exception {
		var local = RedisInstanceDiscovery.getLocalInstanceId();
		for (var forwardedBy : List.of(local, "engine-c," + local)) {
			var served = new AtomicBoolean();
			var status = new AtomicInteger(200);
			var body = new StringWriter();
			new AdminInstanceForwardFilter().doFilter(request("engine-b", forwardedBy), response(status, body),
					(request, response) -> served.set(true));
			assertFalse("answered in the place of the other instance", served.get());
			assertEquals(409, status.get());
			assertTrue(body.toString(), body.toString().contains("\"error\""));
		}
	}

	@Test
	public void aRequestForThisInstanceIsServedEvenWhenItWasForwarded() throws Exception {
		var served = new AtomicBoolean();
		new AdminInstanceForwardFilter().doFilter(request(RedisInstanceDiscovery.getLocalRoutingId(), "engine-c"),
				response(new AtomicInteger(), new StringWriter()), (request, response) -> served.set(true));
		assertTrue(served.get());
	}

	private static String baseUrl(String record) {
		return RedisInstanceDiscovery.parseInfo("engine-b", record).baseUrl;
	}

	/** Without port: the discovery does not write its address. */
	private static HttpServletRequest request(String instance, String forwardedBy) {
		return request(instance, forwardedBy, null, 0);
	}

	private static HttpServletRequest request(String instance, String forwardedBy, String localAddr, int port) {
		return (HttpServletRequest) Proxy.newProxyInstance(AdminInstanceAddressTest.class.getClassLoader(),
				new Class<?>[] { HttpServletRequest.class }, (proxy, method, args) -> switch (method.getName()) {
				case "getHeader" -> switch ((String) args[0]) {
					case "X-C8O-Instance" -> instance;
					case "X-C8O-Forwarded-By" -> forwardedBy;
					default -> null;
				};
				case "getLocalPort", "getServerPort" -> port;
				case "getLocalAddr" -> localAddr;
				case "getContextPath" -> "/convertigo";
				default -> null;
				});
	}

	private static HttpServletResponse response(AtomicInteger status, StringWriter body) {
		var writer = new PrintWriter(body, true);
		return (HttpServletResponse) Proxy.newProxyInstance(AdminInstanceAddressTest.class.getClassLoader(),
				new Class<?>[] { HttpServletResponse.class }, (proxy, method, args) -> {
					switch (method.getName()) {
					case "setStatus":
						status.set((Integer) args[0]);
						break;
					case "getWriter":
						return writer;
					case "isCommitted":
						return false;
					}
					return null;
				});
	}

	private static Field field(Class<?> type, String name) throws Exception {
		var field = type.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}

	private static Object set(Field field, Object value) throws Exception {
		var owner = field.getDeclaringClass() == ConvertigoHttpSessionManager.class ? ConvertigoHttpSessionManager.getInstance() : null;
		var previous = field.get(owner);
		field.set(owner, value);
		return previous;
	}
}
