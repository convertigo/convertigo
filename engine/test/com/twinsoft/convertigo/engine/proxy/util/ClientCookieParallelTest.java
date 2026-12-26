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

import java.time.Instant;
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

/** Cookies received at the same time keep their own expiration date. */
public class ClientCookieParallelTest {
	private Logger previousEngineLogger;

	@Before
	public void setUp() {
		previousEngineLogger = Engine.logEngine;
		Engine.logEngine = Logger.getLogger("client-cookie-test");
	}

	@After
	public void tearDown() {
		Engine.logEngine = previousEngineLogger;
	}

	@Test
	public void eachCookieKeepsItsOwnExpiration() throws Exception {
		var threads = new AtomicInteger();
		together(8, () -> {
			int n = threads.incrementAndGet();
			var expected = Instant.parse("203" + n + "-03-0" + n + "T0" + n + ":10:20Z").toEpochMilli();
			var date = "0" + n + "-Mar-203" + n + " 0" + n + ":10:20 GMT";
			for (int i = 0; i < 5_000; i++) {
				var cookie = new ClientCookie("name=value; expires=Mon, " + date, "www.example.com", "/");
				assertEquals(expected, cookie.getExpireTime());
			}
			return null;
		});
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
