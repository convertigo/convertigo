/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.proxy.util;

import static org.junit.Assert.assertEquals;

import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.engine.Engine;

/** The cookies of a user are found while other users receive theirs. */
public class CookieManagerParallelTest {
	private static final int THREADS = 4;
	private static final int USERS = 50_000;

	private Logger previousEngineLogger;

	@Before
	public void setUp() {
		previousEngineLogger = Engine.logEngine;
		Engine.logEngine = Logger.getLogger("cookie-manager-test");
	}

	@After
	public void tearDown() {
		Engine.logEngine = previousEngineLogger;
	}

	@Test
	public void theCookiesOfAUserAreAlwaysFound() throws Exception {
		var manager = CookieManager.getDefaultInstance();
		manager.addCookie("reader", "", new ClientCookie("name=value", "www.example.com", "/"));
		var expected = manager.getServerCookieString("reader", "www.example.com", "/");
		var threads = new AtomicInteger();
		var missing = new AtomicInteger();
		try {
			together(THREADS * 2, () -> {
				int n = threads.getAndIncrement();
				for (int i = 0; i < USERS; i++) {
					if (n == 0) {
						manager.addCookie("user" + i, "", new ClientCookie("name=other", "www.example.com", "/"));
					} else if (!expected.equals(manager.getServerCookieString("reader", "www.example.com", "/"))) {
						missing.incrementAndGet();
					}
				}
				return null;
			});
			assertEquals(0, missing.get());
		} finally {
			manager.remove("reader");
			for (int i = 0; i < USERS; i++) {
				manager.remove("user" + i);
			}
		}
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
