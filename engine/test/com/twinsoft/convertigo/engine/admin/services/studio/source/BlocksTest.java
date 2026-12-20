/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */

package com.twinsoft.convertigo.engine.admin.services.studio.source;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;

import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;
import org.junit.Test;

public class BlocksTest {

	private static JSONArray blocks(String... ids) throws Exception {
		var blocks = new JSONArray();
		for (var id : ids) {
			blocks.put(new JSONObject().put("id", id).put("properties", new JSONObject()));
		}
		return blocks;
	}

	@Test
	public void theBlocksAreAnsweredOnceThenOnlyWhenTheyChanged() throws Exception {
		// an editor that has no block yet
		var first = new JSONObject();
		Blocks.put(first, blocks("http.get", "log"), null);
		assertEquals(2, first.getJSONArray("blocks").length());
		var revision = first.getString("revision");
		assertEquals(64, revision.length());

		// the same blocks, asked with their revision
		var same = new JSONObject();
		Blocks.put(same, blocks("http.get", "log"), revision);
		assertEquals(revision, same.getString("revision"));
		assertFalse("the blocks the editor has are not sent again", same.has("blocks"));

		// a block was added to the project
		var changed = new JSONObject();
		Blocks.put(changed, blocks("http.get", "log", "orders.total"), revision);
		assertNotEquals(revision, changed.getString("revision"));
		assertEquals(3, changed.getJSONArray("blocks").length());
	}
}
