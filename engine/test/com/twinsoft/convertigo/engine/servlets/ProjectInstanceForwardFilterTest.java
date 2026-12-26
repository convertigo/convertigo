/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation; either version 3 of the License, or
 * (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.servlets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.apache.catalina.startup.Tomcat;
import org.apache.log4j.Logger;
import org.apache.tomcat.util.descriptor.web.FilterDef;
import org.apache.tomcat.util.descriptor.web.FilterMap;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.sessions.ConvertigoHttpSessionManager;
import com.twinsoft.convertigo.engine.sessions.InstancePins;
import com.twinsoft.convertigo.engine.sessions.SessionStoreMode;
import com.twinsoft.convertigo.engine.util.HttpUtils;

/**
 * Actual HTTP requests through Tomcat: the "relay" context runs {@link ProjectInstanceForwardFilter} in front of the
 * project requests of its sessions, the "target" context plays the pinned instance. No engine nor Redis: the pins are
 * written in the Tomcat session and the discovery is replaced.
 */
public class ProjectInstanceForwardFilterTest {
	private static final String LOCAL = "relay-1";
	private static final String TARGET = "target-1";
	private static final String GONE = "gone-1";

	@Rule public TemporaryFolder folder = new TemporaryFolder();

	private static final Map<String, String> instances = new ConcurrentHashMap<>();
	private Tomcat tomcat;
	private String relayBase;
	private SessionStoreMode previousMode;
	private ProjectInstanceForwardFilter.Discovery previousDiscovery;
	private HttpClient client;

	@Before public void setup() throws Exception {
		Engine.logContext = Engine.logEngine = Engine.logRedis = Logger.getLogger("project-forward-test");
		EnginePropertiesManager.initProperties();
		previousMode = setMode(SessionStoreMode.redis);
		previousDiscovery = ProjectInstanceForwardFilter.discovery;
		ProjectInstanceForwardFilter.discovery = new ProjectInstanceForwardFilter.Discovery() {
			@Override public String localInstance(HttpServletRequest request) {
				return LOCAL;
			}
			@Override public String baseUrl(String instance) {
				return instances.get(instance);
			}
		};
		client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).cookieHandler(new CookieManager())
				.connectTimeout(Duration.ofSeconds(5)).build();

		tomcat = new Tomcat();
		tomcat.setBaseDir(folder.newFolder("tomcat").getAbsolutePath());
		tomcat.setPort(0);
		tomcat.getConnector().setProperty("address", "127.0.0.1");

		var relay = tomcat.addContext("/relay", folder.newFolder("relay").getAbsolutePath());
		var filterDef = new FilterDef();
		filterDef.setFilterName("pins");
		filterDef.setFilter(new ProjectInstanceForwardFilter());
		relay.addFilterDef(filterDef);
		var filterMap = new FilterMap();
		filterMap.setFilterName("pins");
		filterMap.addURLPattern("/projects/*");
		filterMap.addURLPattern("/system/projects/*");
		relay.addFilterMap(filterMap);
		// the pins of the session, as a project would write them on its instance
		Tomcat.addServlet(relay, "pin", new HttpServlet() {
			private static final long serialVersionUID = 1L;
			@Override protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
				request.getSession(true).setAttribute(InstancePins.ATTRIBUTE, request.getParameter("pins"));
				response.getWriter().write("pinned");
			}
		});
		relay.addServletMappingDecoded("/pin", "pin");
		Tomcat.addServlet(relay, "local", new EchoServlet("local"));
		relay.addServletMappingDecoded("/*", "local");

		var target = tomcat.addContext("/target", folder.newFolder("target").getAbsolutePath());
		Tomcat.addServlet(target, "target", new EchoServlet("target"));
		target.addServletMappingDecoded("/*", "target");
		// a project that chooses its answer, or an instance that refuses the request
		Tomcat.addServlet(target, "status", new HttpServlet() {
			private static final long serialVersionUID = 1L;
			@Override protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
				response.setStatus(Integer.parseInt(request.getQueryString()));
				response.setHeader("Retry-After", "10");
				response.getWriter().write("answer of the project");
			}
		});
		target.addServletMappingDecoded("/projects/Status/.json", "status");
		// a sequence that sets its own response headers
		Tomcat.addServlet(target, "headers", new HttpServlet() {
			private static final long serialVersionUID = 1L;
			@Override protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
				response.setHeader("Access-Control-Allow-Origin", "https://chosen.example");
				response.setHeader("X-Custom", "1");
				response.getWriter().write("headers of the project");
			}
		});
		target.addServletMappingDecoded("/projects/Headers/.json", "headers");

		tomcat.start();
		var port = tomcat.getConnector().getLocalPort();
		relayBase = "http://127.0.0.1:" + port + "/relay";
		instances.clear();
		instances.put(TARGET, "http://127.0.0.1:" + port + "/target");
	}

	@After public void cleanup() throws Exception {
		ProjectInstanceForwardFilter.discovery = previousDiscovery;
		setMode(previousMode);
		if (tomcat != null) {
			tomcat.stop();
			tomcat.destroy();
		}
	}

	private static SessionStoreMode setMode(SessionStoreMode mode) throws Exception {
		var field = ConvertigoHttpSessionManager.class.getDeclaredField("storeMode");
		field.setAccessible(true);
		var previous = (SessionStoreMode) field.get(ConvertigoHttpSessionManager.getInstance());
		field.set(ConvertigoHttpSessionManager.getInstance(), mode);
		return previous;
	}

	/** Answers who served the request, with what it received. */
	private static final class EchoServlet extends HttpServlet {
		private static final long serialVersionUID = 1L;
		private final String who;

		EchoServlet(String who) {
			this.who = who;
		}

		@Override protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
			// as the servlets of the engine
			HttpUtils.applyCorsHeaders(request, response);
			String body;
			if ("params".equals(request.getQueryString())) {
				// the form parameters, as a sequence reads them (the request body must still be whole)
				var params = new StringBuilder();
				for (var name : java.util.Collections.list(request.getParameterNames())) {
					if (!"params".equals(name)) {
						params.append(params.length() > 0 ? "&" : "").append(name).append('=').append(request.getParameter(name));
					}
				}
				body = "params:" + params;
			} else {
				body = new String(request.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			}
			response.setContentType("text/plain");
			response.getWriter().write(who + "|" + request.getRequestURI().substring(request.getContextPath().length())
					+ "|" + request.getQueryString() + "|" + body + "|" + request.getHeader("X-C8O-Forwarded-By")
					+ (request.getAttribute(ProjectInstanceForwardFilter.ATTRIBUTE_INSTANCE_RELEASED) != null
						? "|released=" + request.getAttribute(ProjectInstanceForwardFilter.ATTRIBUTE_INSTANCE_RELEASED) : "")
					+ kept(request.getSession(false)));
		}

		private static String kept(jakarta.servlet.http.HttpSession session) {
			var kept = session == null ? null : session.getAttribute(com.twinsoft.convertigo.engine.sessions.InstancePins.RELEASED_ATTRIBUTE);
			return kept == null ? "" : "|kept=" + kept;
		}
	}

	private void pin(String json) throws Exception {
		var response = client.send(HttpRequest.newBuilder(URI.create(relayBase + "/pin"))
				.POST(BodyPublishers.ofString("pins=" + java.net.URLEncoder.encode(json, StandardCharsets.UTF_8)))
				.header("Content-Type", "application/x-www-form-urlencoded").build(), HttpResponse.BodyHandlers.ofString());
		assertEquals("pinned", response.body());
	}

	private HttpResponse<String> post(String path, String body) throws Exception {
		return client.send(HttpRequest.newBuilder(URI.create(relayBase + path)).POST(BodyPublishers.ofString(body))
				.header("Content-Type", "application/x-www-form-urlencoded").build(), HttpResponse.BodyHandlers.ofString());
	}

	private static String pinJson(String instance, String project, String onLost) {
		return "{\"tigo\":{\"instance\":\"" + instance + "\",\"projects\":[\"" + project + "\"],\"onLost\":\"" + onLost + "\"}}";
	}

	@Test public void theRequestsOfAPinnedProjectAreServedByThePinnedInstance() throws Exception {
		pin(pinJson(TARGET, "lib_Tigo", "error"));
		var response = post("/projects/lib_Tigo/.json?__sequence=Read", "threadid=t1&cursor=4");
		assertEquals(response.body(), 200, response.statusCode());
		assertEquals("target|/projects/lib_Tigo/.json|__sequence=Read|threadid=t1&cursor=4|" + LOCAL, response.body());
		assertEquals(TARGET, response.headers().firstValue("X-C8O-Instance").orElse(null));
		assertEquals("tigo", response.headers().firstValue("X-C8O-Instance-Pin").orElse(null));

		var system = post("/system/projects/lib_Tigo/.json", "a=1");
		assertTrue(system.body(), system.body().startsWith("target|/system/projects/lib_Tigo/.json|"));
	}

	@Test public void eachCommitGoesToTheInstanceOfItsTransaction() throws Exception {
		for (var first : new String[] { "here", "there" }) {
			var here = "\"c8o:sql:here\":{\"instance\":\"" + LOCAL + "\",\"projects\":[\"*\"],\"onLost\":\"release\"}";
			var there = "\"c8o:sql:there\":{\"instance\":\"" + TARGET + "\",\"projects\":[\"*\"],\"onLost\":\"release\"}";
			pin("{" + ("here".equals(first) ? here + "," + there : there + "," + here) + "}");
			assertEquals("target|/projects/Sql/.json|__context=there&n=1|a=%C3%A9&b=!|" + LOCAL,
					post("/projects/Sql/.json?__context=there&n=1", "a=%C3%A9&b=!").body());
			assertTrue(post("/projects/Sql/.json?__context=here", "a=1").body().startsWith("local|"));
			// the name of the context is not looked for in the body, nor for a context without transaction: as before
			assertEquals("local|/projects/Sql/.json|null|__context=there&a=!|null",
					post("/projects/Sql/.json", "__context=there&a=!").body());
			assertTrue(post("/projects/Sql/.json?__context=other", "a=1").body().startsWith("local|"));
		}
	}

	@Test public void theOtherProjectsAndTheApplicationFilesStayHere() throws Exception {
		pin(pinJson(TARGET, "lib_Tigo", "error"));
		assertTrue(post("/projects/C8Oforms/.json", "").body().startsWith("local|"));
		assertTrue(post("/projects/lib_Tigo/DisplayObjects/mobile/index.html", "").body().startsWith("local|"));
		assertTrue(post("/other/lib_Tigo/.json", "").body().startsWith("local|"));
	}

	@Test public void aSessionWithoutPinOrPinnedHereStaysHere() throws Exception {
		assertTrue(post("/projects/lib_Tigo/.json", "").body().startsWith("local|"));
		pin(pinJson(LOCAL, "lib_Tigo", "error"));
		assertTrue(post("/projects/lib_Tigo/.json", "").body().startsWith("local|"));
	}

	@Test public void aRequestAlreadyForwardedByThisInstanceIsNeverSentAgain() throws Exception {
		pin(pinJson(TARGET, "lib_Tigo", "error"));
		var response = client.send(HttpRequest.newBuilder(URI.create(relayBase + "/projects/lib_Tigo/.json"))
				.POST(BodyPublishers.ofString("")).header("X-C8O-Forwarded-By", "x, " + LOCAL).build(),
				HttpResponse.BodyHandlers.ofString());
		assertTrue(response.body(), response.body().startsWith("local|"));
	}

	@Test public void aPinnedInstanceGoneIsAnExplicitError() throws Exception {
		pin(pinJson(GONE, "lib_Tigo", "error"));
		var response = post("/projects/lib_Tigo/.json", "a=1");
		assertEquals(502, response.statusCode());
		assertEquals(GONE, response.headers().firstValue("X-C8O-Instance-Unreachable").orElse(null));
		assertEquals(LOCAL, response.headers().firstValue("X-C8O-Instance-Local").orElse(null));
		assertEquals("tigo", response.headers().firstValue("X-C8O-Instance-Pin").orElse(null));
		assertTrue(response.body(), response.body().contains("\"instance\":\"" + GONE + "\""));
		// the pin stays: the instance may come back
		assertEquals(502, post("/projects/lib_Tigo/.json", "").statusCode());
	}

	@Test public void aPinThatReleasesWhenItsInstanceIsGoneLetsTheRequestsBeServedHere() throws Exception {
		pin(pinJson(GONE, "lib_Tigo", "release"));
		var response = post("/projects/lib_Tigo/.json", "a=1");
		assertEquals(200, response.statusCode());
		assertEquals("local|/projects/lib_Tigo/.json|null|a=1|null|released=" + GONE + "|kept=tigo=" + GONE, response.body());
		assertEquals(GONE, response.headers().firstValue("X-C8O-Instance-Released").orElse(null));
		var next = post("/projects/lib_Tigo/.json", "");
		assertTrue(next.body().startsWith("local|"));
		assertFalse(next.headers().firstValue("X-C8O-Instance-Released").isPresent());
	}

	@Test public void aStoppedInstanceStillRegisteredIsReleasedAtOnceWithTheRequestWhole() throws Exception {
		int closed;
		try (var socket = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
			closed = socket.getLocalPort();
		}
		instances.put("down-1", "http://127.0.0.1:" + closed + "/target");
		pin(pinJson("down-1", "lib_Tigo", "release"));
		var response = post("/projects/lib_Tigo/.json?params", "a=1&b=2");
		assertEquals(200, response.statusCode());
		assertEquals("local|/projects/lib_Tigo/.json|params|params:a=1&b=2|null|released=down-1|kept=tigo=down-1", response.body());
		assertEquals("down-1", response.headers().firstValue("X-C8O-Instance-Released").orElse(null));
		assertFalse(response.headers().firstValue("X-C8O-Instance").isPresent());
		assertTrue(post("/projects/lib_Tigo/.json", "").body().startsWith("local|"));

		// an error pin keeps answering 502: the instance may come back
		pin(pinJson("down-1", "lib_Tigo", "error"));
		var refused = post("/projects/lib_Tigo/.json", "a=1");
		assertEquals(502, refused.statusCode());
		assertEquals("down-1", refused.headers().firstValue("X-C8O-Instance-Unreachable").orElse(null));
	}

	@Test public void theErrorsAnsweredByThePinnedInstanceAreGivenAsTheyAre() throws Exception {
		for (var onLost : new String[] { "error", "release" }) {
			pin(pinJson(TARGET, "Status", onLost));
			for (var status : new int[] { 500, 502, 503, 504 }) {
				var path = "/projects/Status/.json?" + status;
				var get = client.send(HttpRequest.newBuilder(URI.create(relayBase + path)).build(), HttpResponse.BodyHandlers.ofString());
				for (var response : List.of(post(path, "a=1"), get)) {
					var seen = response.request().method() + " " + status + ": " + response.body();
					assertEquals(seen, status, response.statusCode());
					assertEquals(seen, "answer of the project", response.body());
					assertEquals(seen, "10", response.headers().firstValue("Retry-After").orElse(null));
					assertFalse(seen, response.headers().firstValue("X-C8O-Instance-Unreachable").isPresent());
				}
			}
			// from a proxy between the instances: nothing that the client can answer
			var proxy = post("/projects/Status/.json?407", "a=1");
			assertEquals(502, proxy.statusCode());
			assertEquals(TARGET, proxy.headers().firstValue("X-C8O-Instance-Unreachable").orElse(null));
		}
	}

	private static final String ORIGIN = "https://app.example";

	private HttpResponse<String> crossOrigin(HttpClient client, String method, String path) throws Exception {
		var request = HttpRequest.newBuilder(URI.create(relayBase + path)).header("Origin", ORIGIN);
		if ("OPTIONS".equals(method)) {
			request.header("Access-Control-Request-Method", "POST").header("Access-Control-Request-Headers", "x-token");
		}
		return client.send(request.method(method, "POST".equals(method) ? BodyPublishers.ofString("a=1")
				: BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
	}

	/** What a browser needs to give the answer to the page: a single allowed origin, its own. */
	private static void assertAllowed(HttpResponse<String> response) {
		var seen = response.request().method() + " " + response.statusCode() + " " + response.headers().map();
		assertEquals(seen, List.of(ORIGIN), response.headers().allValues("Access-Control-Allow-Origin"));
		assertEquals(seen, List.of("true"), response.headers().allValues("Access-Control-Allow-Credentials"));
		if ("OPTIONS".equals(response.request().method())) {
			assertTrue(seen, response.headers().firstValue("Access-Control-Allow-Methods").orElse("").contains("POST"));
			assertEquals(seen, List.of("x-token"), response.headers().allValues("Access-Control-Allow-Headers"));
		}
	}

	@Test public void aPageOfAnotherOriginReadsTheAnswersOfThePinnedInstance() throws Exception {
		pin(pinJson(TARGET, "lib_Tigo", "error"));
		for (var method : List.of("POST", "GET", "OPTIONS")) {
			var response = crossOrigin(client, method, "/projects/lib_Tigo/.json");
			assertTrue(response.body(), response.body().startsWith("target|"));
			assertAllowed(response);
			assertTrue(response.headers().map().toString(), response.headers().firstValue("Access-Control-Expose-Headers")
					.orElse("").toLowerCase().contains("x-c8o-instance"));
		}
		// a browser sends its preflight without the cookie of the session: it is answered here
		var preflight = crossOrigin(HttpClient.newHttpClient(), "OPTIONS", "/projects/lib_Tigo/.json");
		assertTrue(preflight.body(), preflight.body().startsWith("local|"));
		assertAllowed(preflight);

		// the same origin gets no CORS header
		var same = post("/projects/lib_Tigo/.json", "a=1").headers().map().keySet().stream()
				.filter(name -> name.toLowerCase().startsWith("access-control-")).toList();
		assertEquals(List.of(), same);
	}

	@Test public void aPageOfAnotherOriginReadsWhatTheProjectAnswers() throws Exception {
		pin(pinJson(TARGET, "Status", "error"));
		var error = crossOrigin(client, "POST", "/projects/Status/.json?500");
		assertEquals("answer of the project", error.body());
		assertAllowed(error);

		// the headers set by a sequence replace those of the engine, as when it runs here
		pin(pinJson(TARGET, "Headers", "error"));
		var chosen = crossOrigin(client, "POST", "/projects/Headers/.json");
		assertEquals("headers of the project", chosen.body());
		assertEquals(List.of("https://chosen.example"), chosen.headers().allValues("Access-Control-Allow-Origin"));
		assertEquals(chosen.headers().allValues("Access-Control-Allow-Origin"), crossOrigin(client, "HEAD",
				"/projects/Headers/.json").headers().allValues("Access-Control-Allow-Origin"));
		assertTrue(chosen.headers().map().toString(), chosen.headers().firstValue("Access-Control-Expose-Headers")
				.orElse("").toLowerCase().contains("x-custom"));
	}

	@Test public void aPageOfAnotherOriginReadsTheAnswerWithoutThePinnedInstance() throws Exception {
		int closed;
		try (var socket = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
			closed = socket.getLocalPort();
		}
		instances.put("down-1", "http://127.0.0.1:" + closed + "/target");
		for (var instance : List.of("down-1", GONE)) {
			for (var method : List.of("POST", "OPTIONS")) {
				// served here
				pin(pinJson(instance, "lib_Tigo", "release"));
				var released = crossOrigin(client, method, "/projects/lib_Tigo/.json");
				assertTrue(released.body(), released.body().startsWith("local|"));
				assertEquals(instance, released.headers().firstValue("X-C8O-Instance-Released").orElse(null));
				assertAllowed(released);

				// or refused
				pin(pinJson(instance, "lib_Tigo", "error"));
				var refused = crossOrigin(client, method, "/projects/lib_Tigo/.json");
				assertEquals(502, refused.statusCode());
				assertTrue(refused.body(), refused.body().contains("\"instance\":\"" + instance + "\""));
				assertAllowed(refused);
			}
		}
	}

	@Test public void theCorsPolicyOfTheEngineAppliesToThePinnedProjects() throws Exception {
		var policy = EnginePropertiesManager.getOriginalProperty(PropertyName.CORS_POLICY);
		try {
			EnginePropertiesManager.setProperty(PropertyName.CORS_POLICY, "https://other.example");
			pin(pinJson(TARGET, "lib_Tigo", "error"));
			var response = crossOrigin(client, "POST", "/projects/lib_Tigo/.json");
			assertTrue(response.body(), response.body().startsWith("target|"));
			assertEquals(List.of(), response.headers().allValues("Access-Control-Allow-Origin"));
		} finally {
			EnginePropertiesManager.setProperty(PropertyName.CORS_POLICY, policy);
		}
	}

	@Test public void withoutTheRedisSessionStoreNothingIsForwarded() throws Exception {
		pin(pinJson(TARGET, "lib_Tigo", "error"));
		setMode(SessionStoreMode.tomcat);
		assertTrue(post("/projects/lib_Tigo/.json", "").body().startsWith("local|"));
	}
}
