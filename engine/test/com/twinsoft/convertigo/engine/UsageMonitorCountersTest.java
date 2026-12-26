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

import org.junit.Test;

/** The usage counters are written by several threads. */
public class UsageMonitorCountersTest {
	private static final int THREADS = 8;
	private static final int COUNTERS = 5_000;

	@Test
	public void noCounterIsLost() throws Exception {
		var monitor = new UsageMonitor();
		monitor.init();
		var threads = new AtomicInteger();
		together(THREADS, () -> {
			var name = "counter-" + threads.incrementAndGet() + "-";
			for (int i = 0; i < COUNTERS; i++) {
				monitor.setUsageCounter(name + i, i);
			}
			return null;
		});
		var field = UsageMonitor.class.getDeclaredField("usageCounters");
		field.setAccessible(true);
		assertEquals(THREADS * COUNTERS, ((Map<?, ?>) field.get(monitor)).size());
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
