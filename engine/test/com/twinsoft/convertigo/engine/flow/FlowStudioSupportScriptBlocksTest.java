/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.flow;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.codehaus.jettison.json.JSONArray;
import org.junit.Test;

public class FlowStudioSupportScriptBlocksTest {

	/** blocks as the catalog of the library describes them, and a helper of a Flow as it adds it */
	private static final String CATALOG_BLOCKS = """
			[
			  { "blockId": "http.get", "name": "http.get", "localName": "get", "namespace": "http", "origin": "core",
			    "provider": "lib_flow_engine", "visibility": "public", "icon": "http.svg", "tags": ["http"],
			    "description": "Shortcut for http.request with method GET.",
			    "props": {
			      "url": { "label": "URL", "kind": "template", "type": "string", "description": "HTTP URL template to call." },
			      "headers": { "label": "Headers", "kind": "expression", "type": "object", "category": "Expert" }
			    },
			    "outputs": { "out": { "type": "object", "properties": { "status": { "type": "integer" }, "body": { "type": "unknown" } } } },
			    "slots": [] },
			  { "blockId": "email.mock", "origin": "core", "description": "Keeps an email instead of sending it.",
			    "longDescription": "Use it in a test.",
			    "properties": {
			      "to": { "type": "string" },
			      "body": { "kind": "template", "type": "string", "hidden": true }
			    } },
			  { "blockId": "forEachChunk", "origin": "core", "props": { "size": { "type": "integer", "default": 100 } },
			    "slots": [ { "name": "each", "label": "Each chunk", "params": ["chunk"], "description": "Runs once per chunk." } ] },
			  { "blockId": "total", "origin": "helper", "provider": "Current Flow", "props": { "rows": { "type": "array" } } },
			  { "description": "a block without identifier" }
			]
			""";

	@Test
	public void theBlocksOfTheScriptEditorAreTheOnesOfTheCatalogWithWhatACallIsWrittenFrom() throws Exception {
		var blocks = FlowStudioSupport.scriptBlocks(new JSONArray(CATALOG_BLOCKS));
		assertEquals("the helper of the Flow and the block without identifier are not listed", 3, blocks.length());

		var get = blocks.getJSONObject(0);
		assertEquals("http.get", get.getString("id"));
		assertEquals("Shortcut for http.request with method GET.", get.getString("description"));
		assertFalse(get.has("longDescription"));
		// its properties under their legacy spelling, as the catalog describes them
		assertEquals("string", get.getJSONObject("properties").getJSONObject("url").getString("type"));
		assertEquals("HTTP URL template to call.", get.getJSONObject("properties").getJSONObject("url").getString("description"));
		assertTrue(get.getJSONObject("properties").has("headers"));
		assertEquals("integer", get.getJSONObject("outputs").getJSONObject("out").getJSONObject("properties")
				.getJSONObject("status").getString("type"));
		assertFalse("no slot, no slots", get.has("slots"));
		// what the palette shows of a block and the editor does not need stays in the catalog
		assertFalse(get.has("icon"));
		assertFalse(get.has("tags"));
		assertFalse(get.has("provider"));

		var mock = blocks.getJSONObject(1);
		assertEquals("email.mock", mock.getString("id"));
		assertEquals("Use it in a test.", mock.getString("longDescription"));
		assertTrue(mock.getJSONObject("properties").has("to"));
		assertFalse("a hidden property is not proposed", mock.getJSONObject("properties").has("body"));
		assertFalse(mock.has("outputs"));

		var chunks = blocks.getJSONObject(2);
		assertEquals("forEachChunk", chunks.getString("id"));
		assertEquals(100, chunks.getJSONObject("properties").getJSONObject("size").getInt("default"));
		assertEquals("each", chunks.getJSONArray("slots").getJSONObject(0).getString("name"));
		assertEquals("chunk", chunks.getJSONArray("slots").getJSONObject(0).getJSONArray("params").getString(0));
	}

	@Test
	public void aCatalogWithoutBlocksGivesNone() throws Exception {
		assertEquals(0, FlowStudioSupport.scriptBlocks((JSONArray) null).length());
		assertEquals(0, FlowStudioSupport.scriptBlocks(new JSONArray()).length());
	}
}
