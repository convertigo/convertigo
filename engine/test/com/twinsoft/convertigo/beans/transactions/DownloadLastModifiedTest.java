/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.beans.transactions;

import static org.junit.Assert.assertEquals;

import java.time.Instant;
import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

/** Files downloaded at the same time keep their own date. */
public class DownloadLastModifiedTest {

	@Test
	public void eachDownloadReadsItsOwnDate() throws Exception {
		var threads = new AtomicInteger();
		together(8, () -> {
			int n = threads.incrementAndGet();
			var expected = Instant.parse("202" + n + "-03-01T0" + n + ":10:20Z").toEpochMilli();
			var header = java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME
					.format(Instant.ofEpochMilli(expected).atOffset(java.time.ZoneOffset.UTC));
			for (int i = 0; i < 5_000; i++) {
				assertEquals(expected, DownloadHttpTransaction.parseLastModified(header));
			}
			return null;
		});
	}

	@Test
	public void aMissingOrUnreadableDateIsIgnored() {
		assertEquals(-1, DownloadHttpTransaction.parseLastModified(null));
		assertEquals(-1, DownloadHttpTransaction.parseLastModified("yesterday"));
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
