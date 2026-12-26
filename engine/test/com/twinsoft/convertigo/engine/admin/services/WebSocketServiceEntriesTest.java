/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.admin.services;

import static org.junit.Assert.assertEquals;

import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;

import org.apache.log4j.Level;
import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.engine.Engine;

/** Each WebSocket opened at the same time as others has its own entry. */
public class WebSocketServiceEntriesTest {
	private static final int THREADS = 8;
	private static final int SOCKETS = 1_000;

	private Logger previousAdminLogger;

	@Before
	public void setUp() throws Exception {
		previousAdminLogger = Engine.logAdmin;
		Engine.logAdmin = Logger.getLogger("websocket-service-test");
		Engine.logAdmin.setLevel(Level.OFF);
		entries().clear();
	}

	@After
	public void tearDown() throws Exception {
		entries().clear();
		Engine.logAdmin = previousAdminLogger;
	}

	@Test
	public void noEntryReplacesAnother() throws Exception {
		together(THREADS, () -> {
			for (int i = 0; i < SOCKETS; i++) {
				// without a container the upgrade stops once the entry is registered
				new WebSocketService() { }.run("test", request(), null);
			}
			return null;
		});
		assertEquals(THREADS * SOCKETS, entries().size());
	}

	private static HttpServletRequest request() {
		var loader = WebSocketServiceEntriesTest.class.getClassLoader();
		var context = Proxy.newProxyInstance(loader, new Class<?>[] { ServletContext.class }, (proxy, method, args) -> null);
		return (HttpServletRequest) Proxy.newProxyInstance(loader, new Class<?>[] { HttpServletRequest.class },
				(proxy, method, args) -> switch (method.getName()) {
				case "getHeader" -> "websocket";
				case "getRequestURI" -> "/convertigo/admin/services/test";
				case "getServletContext" -> context;
				default -> null;
				});
	}

	private static Map<?, ?> entries() throws Exception {
		var field = WebSocketService.class.getDeclaredField("entries");
		field.setAccessible(true);
		return (Map<?, ?>) field.get(null);
	}

	private static void together(int threads, Callable<Void> work) throws Exception {
		var pool = Executors.newFixedThreadPool(threads);
		try {
			var results = pool.invokeAll(Collections.nCopies(threads, work), 60, TimeUnit.SECONDS);
			for (var result : results) {
				result.get();
			}
		} finally {
			pool.shutdownNow();
		}
	}
}
