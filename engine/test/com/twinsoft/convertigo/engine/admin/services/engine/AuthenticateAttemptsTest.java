/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.admin.services.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.http.HttpServletRequest;

import org.apache.log4j.Level;
import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.util.XMLUtils;

/** The refused logins of the administration are all counted, even when they arrive at the same time. */
public class AuthenticateAttemptsTest {
	private static final int THREADS = 5;
	private static final int USERS = 300;

	private Logger previousEngineLogger;
	private Logger previousAdminLogger;
	private AuthenticatedSessionManager previousSessionManager;
	private String previousConfigurationPath;

	@Before
	public void setUp() throws Exception {
		previousEngineLogger = Engine.logEngine;
		previousAdminLogger = Engine.logAdmin;
		previousSessionManager = Engine.authenticatedSessionManager;
		previousConfigurationPath = Engine.CONFIGURATION_PATH;
		Engine.logEngine = Engine.logAdmin = Logger.getLogger("authenticate-test");
		Engine.logAdmin.setLevel(Level.OFF);
		EnginePropertiesManager.initProperties();
		Engine.CONFIGURATION_PATH = Files.createTempDirectory("authenticate-test").toString();
		Engine.authenticatedSessionManager = new AuthenticatedSessionManager();
		attempts().clear();
	}

	@After
	public void tearDown() throws Exception {
		attempts().clear();
		Files.deleteIfExists(java.nio.file.Path.of(Engine.CONFIGURATION_PATH));
		Engine.CONFIGURATION_PATH = previousConfigurationPath;
		Engine.authenticatedSessionManager = previousSessionManager;
		Engine.logEngine = previousEngineLogger;
		Engine.logAdmin = previousAdminLogger;
	}

	@Test
	public void everyRefusedLoginIsCounted() throws Exception {
		var barrier = new CyclicBarrier(THREADS);
		together(THREADS, () -> {
			for (int i = 0; i < USERS; i++) {
				barrier.await(30, TimeUnit.SECONDS);
				login("user" + i);
			}
			return null;
		});
		for (int i = 0; i < USERS; i++) {
			assertEquals("refused logins of user" + i, THREADS, refusedLogins("user" + i));
		}
	}

	@Test
	public void theAccountIsCountedFromZeroAfterItsBlock() throws Exception {
		for (int i = 0; i < USERS; i++) {
			for (int j = 0; j <= THREADS; j++) {
				login("user" + i);
			}
			assertNotEquals(0, field(attempts().get("user" + i), "accountBlockedUntil").getLong(attempts().get("user" + i)));
			login("user" + i);
			assertEquals("a blocked login is not counted", THREADS + 1, refusedLogins("user" + i));
			// the time of the block is over
			field(attempts().get("user" + i), "accountBlockedUntil").setLong(attempts().get("user" + i), 1);
		}
		everyRefusedLoginIsCounted();
	}

	private static void login(String user) throws Exception {
		var parameters = Map.of("authType", "login", "authUserName", user, "authPassword", "wrong");
		var request = (HttpServletRequest) Proxy.newProxyInstance(AuthenticateAttemptsTest.class.getClassLoader(),
				new Class<?>[] { HttpServletRequest.class },
				(proxy, method, args) -> "getParameter".equals(method.getName()) ? parameters.get(args[0]) : null);
		var document = XMLUtils.getDefaultDocumentBuilder().newDocument();
		document.appendChild(document.createElement("admin"));
		new Authenticate().getServiceResult(request, document);
	}

	private static int refusedLogins(String user) throws Exception {
		var attempt = attempts().get(user);
		return field(attempt, "numberOfFailedRequests").getInt(attempt);
	}

	private static Field field(Object attempt, String name) throws Exception {
		var field = attempt.getClass().getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}

	private static Map<?, ?> attempts() throws Exception {
		var field = Authenticate.class.getDeclaredField("authenticationAttempts");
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
