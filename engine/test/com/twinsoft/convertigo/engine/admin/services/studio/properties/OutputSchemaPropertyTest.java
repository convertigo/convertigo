/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */

package com.twinsoft.convertigo.engine.admin.services.studio.properties;

import static org.junit.Assert.assertEquals;

import org.codehaus.jettison.json.JSONObject;
import org.junit.Test;

/**
 * The information of a script-based requestable shows the schema of its result, as the data pickers of the pages
 * that call it read it, and says how it gets known: by a run in the Execution tab.
 */
public class OutputSchemaPropertyTest {
	@Test
	public void theOutputSchemaOfAScriptSaysHowItGetsKnown() throws Exception {
		var info = new JSONObject().put("category", "Information").put("isDisabled", true);
		var unknown = Get.outputSchemaProperty(info, "ListOrders", new JSONObject(
				"{\"ok\":true,\"source\":\"static\",\"schema\":{\"type\":\"object\",\"properties\":{}}}"));
		assertEquals("Not known yet: run it once in the Execution tab.", unknown.getString("value"));
		assertEquals("Information", unknown.getString("category"));
		assertEquals(true, unknown.getBoolean("isDisabled"));
		assertEquals(true, unknown.getString("shortDescription").startsWith("Run it once in the Execution tab"));

		var learned = Get.outputSchemaProperty(info, "ListOrders", new JSONObject(
				"{\"ok\":true,\"source\":\"learned\",\"learned\":true,"
				+ "\"schema\":{\"type\":\"object\",\"properties\":{\"count\":{\"type\":\"integer\"}}}}"));
		assertEquals("integer", new JSONObject(learned.getString("value"))
				.getJSONObject("properties").getJSONObject("count").getString("type"));
		assertEquals(true, learned.getBoolean("isMultiline"));
		assertEquals(true, learned.getString("shortDescription").contains("learned from its runs in the Studio"));
		// a later run completes the schema and removes nothing: the row says how the fields of an older version leave
		assertEquals(true, learned.getString("shortDescription")
				.contains("stay until the file _flow/schemas/ListOrders/result.out.schema.json is removed"));

		var fromCode = Get.outputSchemaProperty(info, "ListOrders", new JSONObject(
				"{\"ok\":true,\"source\":\"static\",\"learned\":false,\"schema\":{\"type\":\"array\",\"items\":{\"type\":\"string\"}}}"));
		assertEquals(true, fromCode.getString("shortDescription").contains("read from its code only"));
		// a learned schema that tells less than the code (a script changed since its last run) is not the one shown:
		// the row says what it shows, and a source said learned without a learned schema is the code too
		for (var answer : new String[] {
				"{\"ok\":true,\"source\":\"static\",\"learned\":true,\"schema\":{\"type\":\"object\",\"properties\":{\"orders\":{\"type\":\"integer\"}}}}",
				"{\"ok\":true,\"source\":\"learned\",\"learned\":false,\"schema\":{\"type\":\"object\",\"properties\":{\"pong\":{\"type\":\"string\"}}}}" }) {
			var shown = Get.outputSchemaProperty(info, "ListOrders", new JSONObject(answer)).getString("shortDescription");
			assertEquals(shown, true, shown.contains("read from its code only") && !shown.contains("learned from its runs"));
		}
		// a result that is a map (keys that are data) is a known result
		var map = Get.outputSchemaProperty(info, "ListOrders", new JSONObject(
				"{\"ok\":true,\"source\":\"learned\",\"learned\":true,"
				+ "\"schema\":{\"type\":\"object\",\"additionalProperties\":{\"type\":\"integer\"}}}"));
		assertEquals("integer", new JSONObject(map.getString("value")).getJSONObject("additionalProperties").getString("type"));
		assertEquals(true, map.getString("shortDescription").contains("shown as a map, without its keys"));
		assertEquals(true, Get.outputSchemaProperty(info, "ListOrders", new JSONObject(
				"{\"ok\":true,\"declared\":true,\"schema\":{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"}}}}"))
				.getString("shortDescription").contains("declared by the outputs of its header"));
		// no answer of the library: nothing is known
		assertEquals("Not known yet: run it once in the Execution tab.", Get.outputSchemaProperty(info, "ListOrders", null).getString("value"));
	}
}
