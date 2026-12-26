/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.requesters;

import static org.junit.Assert.assertEquals;

import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;

/** Each internal request that starts without a session gets a session of its own. */
public class InternalSessionIdTest {
	private static final int THREADS = 8;
	private static final int REQUESTS = 20_000;

	private Logger previousEngineLogger;

	@Before
	public void setUp() throws Exception {
		previousEngineLogger = Engine.logEngine;
		Engine.logEngine = Logger.getLogger("internal-session-test");
		EnginePropertiesManager.initProperties();
	}

	@After
	public void tearDown() {
		Engine.logEngine = previousEngineLogger;
	}

	@Test
	public void simultaneousRequestsHaveDifferentSessions() throws Exception {
		var ids = ConcurrentHashMap.<String>newKeySet();
		together(THREADS, () -> {
			for (int i = 0; i < REQUESTS; i++) {
				ids.add(new InternalHttpServletRequest().getSession().getId());
			}
			return null;
		});
		assertEquals(THREADS * REQUESTS, ids.size());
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
