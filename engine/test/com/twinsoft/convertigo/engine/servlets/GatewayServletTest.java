/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.servlets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;

import jakarta.servlet.http.HttpServletResponse;

import org.apache.http.HttpHost;
import org.junit.Test;

import com.twinsoft.convertigo.engine.ReverseProxyManager;

public class GatewayServletTest {
	@Test
	public void aTargetListensOnlyWhileItsPortAcceptsConnections() throws Exception {
		int port;
		try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			port = server.getLocalPort();
			assertTrue(GatewayServlet.isListening(new HttpHost("127.0.0.1", port, "http")));
		}
		assertFalse(GatewayServlet.isListening(new HttpHost("127.0.0.1", port, "http")));
	}

	@Test
	public void aWebsocketToADevelopmentServerThatDoesNotListenIsRefused() throws Exception {
		// Vite reloads its page as soon as a websocket to its server opens: refused, it keeps polling
		int port;
		try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			port = server.getLocalPort();
		}
		var errors = new ArrayList<Integer>();
		var response = (HttpServletResponse) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { HttpServletResponse.class }, (proxy, method, args) -> {
					if ("sendError".equals(method.getName())) {
						errors.add((Integer) args[0]);
					}
					return null;
				});
		assertTrue(GatewayServlet.refusedUntilListening(new HttpHost("127.0.0.1", port, "http"), response));
		assertEquals(List.of(HttpServletResponse.SC_SERVICE_UNAVAILABLE), errors);
	}

	@Test
	public void theAddressOfAStoppedDevelopmentServerTellsABrowserHowItAnswersAgain() throws Exception {
		var status = new ArrayList<Integer>();
		var page = new StringWriter();
		var writer = new PrintWriter(page, true);
		var response = (HttpServletResponse) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { HttpServletResponse.class }, (proxy, method, args) -> {
					if ("setStatus".equals(method.getName())) {
						status.add((Integer) args[0]);
					}
					return "getWriter".equals(method.getName()) ? writer : null;
				});
		var key = ReverseProxyManager.createManagedRouteKey("instance");
		assertFalse(GatewayServlet.stoppedPage(key, "application/json", response));
		assertFalse(GatewayServlet.stoppedPage(key, null, response));
		assertFalse(GatewayServlet.stoppedPage("other", "text/html", response));
		assertFalse(GatewayServlet.stoppedPage(key, "application/json, text/html;q=0", response));
		assertFalse(GatewayServlet.stoppedPage(key, "application/json, text/html; level=1; Q=0.0", response));
		assertEquals("", page.toString());
		assertTrue(GatewayServlet.stoppedPage(key, "text/html;level=1;q=0, text/html,*/*;q=0.8", response));
		writer.flush();
		assertEquals(List.of(HttpServletResponse.SC_NOT_FOUND), status);
		assertTrue(page.toString().contains("Frontend view of the Studio"));
	}

	@Test
	public void theRootOfADevelopmentServerServesTheApplicationRatherThanFlashUpdate() {
		// FlashUpdate, at the root and as index.html, sends a browser to index.html, itself, every second
		var base = "/convertigo/projects/Crm/DisplayObjects/dev47297/";
		assertEquals(base + "__c8o_application", GatewayServlet.developmentTarget(base));
		assertEquals(base + "__c8o_application", GatewayServlet.developmentTarget(base + "index.html"));
		// the pages of the application and its files go as they are
		assertEquals(base + "login", GatewayServlet.developmentTarget(base + "login"));
		assertEquals(base + "main.js", GatewayServlet.developmentTarget(base + "main.js"));
		assertEquals(base + "assets/index.html", GatewayServlet.developmentTarget(base + "assets/index.html"));
		assertEquals(base + "index-fu.html", GatewayServlet.developmentTarget(base + "index-fu.html"));
		assertEquals("/convertigo/projects/Crm/DisplayObjects/mobile/",
				GatewayServlet.developmentTarget("/convertigo/projects/Crm/DisplayObjects/mobile/"));
	}
}
