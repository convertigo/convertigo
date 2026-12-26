/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.beans.steps;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.beans.core.Step;
import com.twinsoft.convertigo.beans.sequences.GenericSequence;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;

/** The Sleep step waits, whatever the response timeout of its sequence. */
public class SleepStepTimeoutTest {
	private Engine previousApp;
	private Logger previousEngineLogger;
	private Logger previousBeansLogger;

	@Before
	public void setUp() throws Exception {
		previousApp = Engine.theApp;
		previousEngineLogger = Engine.logEngine;
		previousBeansLogger = Engine.logBeans;
		Engine.logEngine = Engine.logBeans = Logger.getLogger("sleep-step-test");
		EnginePropertiesManager.initProperties();
		Engine.theApp = new Engine();
	}

	@After
	public void tearDown() {
		Engine.theApp = previousApp;
		Engine.logEngine = previousEngineLogger;
		Engine.logBeans = previousBeansLogger;
	}

	@Test
	public void aSequenceWithATimeoutOfZeroOrLessSleeps() throws Exception {
		for (long timeout : new long[] { 0, -1 }) {
			assertTrue("timeout " + timeout, sleep(200, timeout) >= 200);
		}
	}

	@Test
	public void theDelayStaysBelowAPositiveTimeout() throws Exception {
		long time = sleep(20000, 1);
		assertTrue(time + " ms", time >= 500 && time < 10000);
		assertTrue(sleep(200, 60) >= 200);
	}

	@Test
	public void theDelayStaysBelowTheLimitOfTheEngineWithoutTimeout() {
		assertEquals(59500, SleepStep.getSleepTime(90000, 0));
		assertEquals(59500, SleepStep.getSleepTime(90000, -1));
		assertEquals(119500, SleepStep.getSleepTime(200000, 120));
		assertEquals(90000, SleepStep.getSleepTime(90000, 120));
	}

	@Test
	public void aDelayOfZeroOrLessDoesNotSleep() throws Exception {
		for (long timeout : new long[] { -1, 0, 1, 60 }) {
			assertTrue(sleep(0, timeout) < 10000);
			assertTrue(sleep(-5, timeout) < 10000);
		}
	}

	/** Executes the step in a running sequence, and gives its duration in milliseconds. */
	private static long sleep(long delay, long responseTimeout) throws Exception {
		var sequence = new GenericSequence() {
			private static final long serialVersionUID = 1L;

			@Override
			public boolean isRunning() {
				return true;
			}

			@Override
			public void addCopy(String executeTimeID, Step step) {
			}
		};
		sequence.context = new Context("sleep-step-test");
		sequence.context.nativeExecution = true; // no output document
		sequence.setResponseTimeout(responseTimeout);
		var step = new SleepStep() {
			private static final long serialVersionUID = 1L;
			{
				executedSteps = new HashMap<>();
			}
		};
		step.setSequence(sequence);
		step.setDelay(delay);
		long start = System.nanoTime();
		assertTrue(step.stepExecute(null, null));
		return (System.nanoTime() - start) / 1000000 + 1;
	}
}
