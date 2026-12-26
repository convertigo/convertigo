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
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

/** Each line of the log of the exceeded sessions has its own date. */
public class SessionLicenseLogTest {

	@Test
	public void eachLineHasItsOwnDate() throws Exception {
		var threads = new AtomicInteger();
		together(8, () -> {
			int n = threads.incrementAndGet();
			Date date = new GregorianCalendar(2020 + n, n - 1, n, n, 10, 20).getTime();
			var expected = "0" + n + "/0" + n + "/202" + n + "-0" + n + ":10:20.000\t5\t6\n";
			for (int i = 0; i < 5_000; i++) {
				assertEquals(expected, HttpSessionListener.exceededSessionsLine(date, 5, 6));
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
