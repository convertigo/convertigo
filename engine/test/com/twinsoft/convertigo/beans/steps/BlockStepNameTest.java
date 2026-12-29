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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.apache.log4j.Logger;
import org.junit.BeforeClass;
import org.junit.Test;

import com.twinsoft.convertigo.engine.Engine;

public class BlockStepNameTest {
	@BeforeClass
	public static void initializeLogging() {
		Engine.logBeans = Logger.getLogger("block-step-name-test");
		Engine.logEngine = Engine.logBeans;
	}

	private static List<BlockStep> blocks() {
		return List.of(new IteratorStep(), new SimpleIteratorStep(), new IfStep(), new IfThenElseStep(), new WhileStep(), new DoWhileStep(), new IfFileExistStep());
	}

	@Test
	public void anEmptyConditionStaysEmpty() throws Exception {
		for (var empty : List.of("", "  ")) {
			for (var step : blocks()) {
				step.setCondition(empty);
				step.setName("Rows");
				step.setName("Lines");
				assertEquals(step.getClass().getSimpleName(), "Lines", step.getName());
				assertEquals(step.getClass().getSimpleName(), empty, step.getCondition());
			}
		}
	}

	@Test
	public void aRenameWithAnEmptyConditionDoesNotMarkTheConditionAsChanged() throws Exception {
		var step = new IteratorStep();
		step.hasChanged = false;
		step.onBeanNameChanged("Iterator", "Rows");
		assertFalse(step.hasChanged);
	}

	@Test
	public void aConditionThatGaveTheNameStillFollowsIt() throws Exception {
		for (var step : blocks()) {
			if (step instanceof SimpleIteratorStep) {
				continue; // its name follows its expression, not its condition
			}
			step.setName("ready");
			step.setCondition("ready");
			step.hasChanged = false;
			step.setName("finished");
			assertEquals(step.getClass().getSimpleName(), "finished", step.getCondition());
			assertTrue(step.hasChanged);
		}
	}

	@Test
	public void aConditionThatIsNotTheNameIsKept() throws Exception {
		for (var step : blocks()) {
			step.setName("test");
			step.setCondition("rows.length > 0");
			step.setName("hasRows");
			assertEquals(step.getClass().getSimpleName(), "rows.length > 0", step.getCondition());
		}
	}
}
