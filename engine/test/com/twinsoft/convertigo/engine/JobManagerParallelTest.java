/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine;

import static org.junit.Assert.assertEquals;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Asynchronous jobs started or ended at the same time are all known by the job manager. */
public class JobManagerParallelTest {
	private static final int THREADS = 8;
	private static final int JOBS = 5_000;

	private Engine previousEngine;
	private Logger previousEngineLogger;

	@Before
	public void setUp() throws Exception {
		previousEngine = Engine.theApp;
		previousEngineLogger = Engine.logEngine;
		Engine.logEngine = Logger.getLogger("job-manager-test");
		EnginePropertiesManager.initProperties();
		Engine.theApp = new Engine();
	}

	@After
	public void tearDown() {
		Engine.theApp = previousEngine;
		Engine.logEngine = previousEngineLogger;
	}

	@Test
	public void noJobIsLost() throws Exception {
		var jobs = jobs();
		var threads = new AtomicInteger();
		var lost = new AtomicInteger();
		var context = new Context("job-manager-test");
		var job = new Job(null, null, null, context);
		together(THREADS, () -> {
			var id = "test-" + threads.incrementAndGet() + "-";
			for (int i = 0; i < JOBS; i++) {
				jobs.put(id + i, job);
			}
			for (int i = 0; i < JOBS; i++) {
				if (!JobManager.jobExists(id + i)) {
					lost.incrementAndGet();
				}
				jobs.remove(id + i);
			}
			return null;
		});
		assertEquals(0, lost.get());
		assertEquals(0, jobs.size());
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Job> jobs() throws Exception {
		var field = JobManager.class.getDeclaredField("jobs");
		field.setAccessible(true);
		return (Map<String, Job>) field.get(null);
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
