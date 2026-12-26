/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.beans.common;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.log4j.Level;
import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.beans.core.Block;
import com.twinsoft.convertigo.engine.Engine;

/** The Date rule applied by several sessions at the same time gives to each one the date of its own screen. */
public class DateRuleParallelTest {
	private Logger previousBeansLogger;

	@Before
	public void setUp() {
		previousBeansLogger = Engine.logBeans;
		Engine.logBeans = Logger.getLogger("date-rule-test");
		Engine.logBeans.setLevel(Level.WARN);
	}

	@After
	public void tearDown() {
		Engine.logBeans = previousBeansLogger;
	}

	@Test
	public void eachScreenKeepsItsOwnDate() throws Exception {
		var original = new Date();
		original.setFormat("dd/MM/yyyy");
		var threads = new AtomicInteger();
		together(8, () -> {
			var rule = (Date) original.clone();
			int n = threads.incrementAndGet();
			var day = "0" + n;
			var month = "0" + (9 - n);
			var year = "200" + n;
			for (int i = 0; i < 5_000; i++) {
				var block = new Block();
				block.setText(day + "/" + month + "/" + year);
				block.type = "field";
				assertTrue(rule.execute2(null, block, null, null).hasMatched);
				assertEquals("date", block.type);
				assertEquals(day, block.getOptionalAttribute("day"));
				assertEquals(month, block.getOptionalAttribute("month"));
				assertEquals(year, block.getOptionalAttribute("year"));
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
