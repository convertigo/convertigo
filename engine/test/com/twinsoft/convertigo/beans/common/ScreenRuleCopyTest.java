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
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

import org.apache.regexp.RE;
import org.junit.Test;

/** A regular expression keeps the result of its last search: each session needs its own. */
public class ScreenRuleCopyTest {

	@Test
	public void eachCopyOfTheCriterionHasItsOwnSearch() throws Exception {
		var criterion = new RegularExpression();
		criterion.setRegularExpression("MENU ([0-9]+)");
		checkSearches(((RegularExpression) criterion.clone()).regexp, ((RegularExpression) criterion.clone()).regexp);
	}

	@Test
	public void eachCopyOfTheRemoveBlocksRuleHasItsOwnSearch() throws Exception {
		var rule = new RemoveBlocks();
		rule.setRegularExpression("MENU ([0-9]+)");
		checkSearches(((RemoveBlocks) rule.clone()).regexp, ((RemoveBlocks) rule.clone()).regexp);
	}

	@Test
	public void eachCopyOfTheRecordRuleHasItsOwnSearches() throws Exception {
		var rule = new Record();
		rule.setBorType("MENU ([0-9]+)");
		rule.setEorType("MENU ([0-9]+)");
		var first = (Record) rule.clone();
		var second = (Record) rule.clone();
		checkSearches(first.borRE, second.borRE);
		checkSearches(first.eorRE, second.eorRE);
	}

	private static void checkSearches(RE first, RE second) {
		assertNotSame(first, second);
		assertTrue(first.match("MENU 12"));
		assertTrue(second.match("THE MENU 34"));
		assertEquals("12", first.getParen(1));
		assertEquals("34", second.getParen(1));
	}
}
