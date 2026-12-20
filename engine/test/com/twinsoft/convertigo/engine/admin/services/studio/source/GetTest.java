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
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;

import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.beans.flow.FlowEngine;
import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;

public class GetTest {

	@Rule
	public TemporaryFolder temporaryFolder = new TemporaryFolder();

	@Test
	public void readsTheSourceResolvedByTheVirtualObject() throws Exception {
		var source = temporaryFolder.getRoot().toPath().resolve("DatePicker.flow.svelte");
		Files.writeString(source, "<script>const label = 'Date';</script>\n");
		var object = new FlowVirtualObject();
		object.setVirtualInfo(new JSONObject()
				.put("sourcePath", source.toString())
				.put("sourceRelativePath", "_flow/frontbuilder/svelte/components/DatePicker.flow.svelte")
				.toString());

		var document = Get.sourceDocument(object);

		assertEquals(source.toFile().getCanonicalFile(), document.file());
		assertEquals("_flow/frontbuilder/svelte/components/DatePicker.flow.svelte", document.relativePath());
		assertEquals("<script>const label = 'Date';</script>\n", document.content());
		assertEquals(64, document.revision().length());
	}

	@Test
	public void rejectsObjectsAndFilesThatAreNotFlowCodeSources() throws Exception {
		assertThrows(ServiceException.class, () -> Get.sourceDocument(new Project()));

		var text = temporaryFolder.getRoot().toPath().resolve("notes.txt");
		Files.writeString(text, "not a Flow code source");
		var object = new FlowVirtualObject();
		object.setVirtualInfo(new JSONObject().put("sourcePath", text.toString()).toString());

		assertThrows(ServiceException.class, () -> Get.sourceDocument(object));
	}

	@Test
	public void removedWritableSourceDoesNotFallBackToItsSavedContents() throws Exception {
		var directory = temporaryFolder.getRoot();
		var source = directory.toPath().resolve("source.block.js");
		Files.writeString(source, "saved source");
		var holder = new FlowEngine[1];
		var project = new Project() {
			@Override public java.io.File getDirFile() { return directory; }
			@Override public FlowEngine getFlowEngine() { return holder[0]; }
		};
		var owner = new FlowEngine() { @Override public Project getProject() { return project; } };
		holder[0] = owner;
		var object = new FlowVirtualObject() { @Override public Project getProject() { return project; } };
		object.setVirtualInfo(new JSONObject().put("sourcePath", source.toString()).put("sourceWritable", true).toString());
		assertEquals("saved source", Get.sourceDocument(object).content());
		owner.applySourceChanges(java.util.Map.of(), java.util.List.of(source.toString()));
		assertThrows(ServiceException.class, () -> Get.sourceDocument(object));
		assertEquals("saved source", Files.readString(source));
		Flow.projectUnloaded(project);
	}

	@Test
	public void theSourceOfAFlowIsItsFlowScriptWhoseWorkingCopyWins() throws Exception {
		var directory = temporaryFolder.getRoot();
		var file = directory.toPath().resolve("_flow/flows/Seed.flow.js");
		Files.createDirectories(file.getParent());
		Files.writeString(file, "saved flow");
		var project = new Project() { @Override public java.io.File getDirFile() { return directory; } };
		var flow = new Flow() { @Override public Project getProject() { return project; } };
		flow.setName("Seed");
		assertTrue(Get.hasSourceDocument(flow));
		var document = Get.sourceDocument(flow);
		assertEquals("_flow/flows/Seed.flow.js", document.relativePath());
		assertEquals("saved flow", document.content());
		assertTrue(document.writable());
		flow.setFlowSource("edited flow");
		assertEquals("the working copy until the project Save", "edited flow", Get.sourceDocument(flow).content());
		assertEquals("saved flow", Files.readString(file));
		Flow.projectUnloaded(project);
	}

	@Test
	public void aBlockAndItsCodeImplementationHaveASourceButNotTheItemsOfAFlow() throws Exception {
		var source = temporaryFolder.getRoot().toPath().resolve("attachments.block.js");
		Files.writeString(source, "const _meta = {};\n");
		var info = new JSONObject().put("sourcePath", source.toString()).toString();
		var block = new FlowVirtualObject();
		block.setVirtualKind("block");
		block.setVirtualInfo(info);
		var implementation = new FlowVirtualObject();
		implementation.setVirtualKind("blockImplementation");
		implementation.setVirtualType("rhino");
		implementation.setVirtualInfo(info);
		var item = new FlowVirtualObject();
		item.setVirtualKind("node");
		item.setVirtualInfo(info);

		assertTrue(Get.hasSourceDocument(block));
		assertTrue(Get.hasSourceDocument(implementation));
		assertFalse(Get.hasSourceDocument(item));
		assertFalse(Get.hasSourceDocument(new Project()));
	}

	@Test
	public void aFrontendPageALayoutAndAUiBlockHaveTheirSourceButNotWhatTheyContain() throws Exception {
		var directory = temporaryFolder.getRoot();
		var file = directory.toPath().resolve("+page.flow.svelte");
		Files.writeString(file, "<FlowComponent $$id=\"home\"></FlowComponent>\n");
		var holder = new FlowEngine[1];
		var project = new Project() {
			@Override public java.io.File getDirFile() { return directory; }
			@Override public FlowEngine getFlowEngine() { return holder[0]; }
		};
		var owner = new FlowEngine() { @Override public Project getProject() { return project; } };
		holder[0] = owner;
		var info = new JSONObject().put("sourcePath", file.toString()).put("sourceWritable", true).toString();
		for (var kind : new String[] { "frontendPage", "frontendRouteLayout", "frontendComponent" }) {
			var object = new FlowVirtualObject() { @Override public Project getProject() { return project; } };
			object.setVirtualKind(kind);
			object.setVirtualInfo(info);
			assertTrue(kind + " is the object of its file", Get.hasSourceDocument(object));
			assertTrue(Get.sourceDocument(object).writable());
			object.setVirtualInfo(new JSONObject().toString());
			assertFalse(kind + " without a file", Get.hasSourceDocument(object));
		}
		// what the file contains is edited in the tree, as the items of a Flow
		for (var kind : new String[] { "frontendStructure", "frontendWidget", "frontendEvents", "frontendSlot" }) {
			var object = new FlowVirtualObject();
			object.setVirtualKind(kind);
			object.setVirtualInfo(info);
			assertFalse(kind, Get.hasSourceDocument(object));
		}
		var page = new FlowVirtualObject() { @Override public Project getProject() { return project; } };
		page.setVirtualKind("frontendPage");
		page.setVirtualInfo(info);
		var saved = Get.sourceDocument(page);
		owner.setSource(file.toString(), "<FlowComponent $$id=\"home\" label=\"Orders\"></FlowComponent>\n");
		var edited = Get.sourceDocument(page);
		assertEquals("the working copy until the project Save", "<FlowComponent $$id=\"home\" label=\"Orders\"></FlowComponent>\n", edited.content());
		assertFalse(saved.revision().equals(edited.revision()));
		assertEquals("<FlowComponent $$id=\"home\"></FlowComponent>\n", Files.readString(file));
		Flow.projectUnloaded(project);
	}

	@Test
	public void theDiagnosticsOfAFlowScriptKeepTheLinesOfItsFile() throws Exception {
		var lines = new String[] {
				"const _flow = { sourceVersion: 3, inputs: { status: { type: \"string\", default: \"open\" } } }",
				"",
				"const { get: httpGet } = flow.import(\"http\")",
				"",
				"function ListOrders({ input, config, result }) {",
				"  const page = httpGet({ url: \"http://localhost:18104/orders.json\" })",
				"  const orders = nope.missing({ rows: page.body.orders })",
				"  return { orders }",
				"}"
		};
		// the answer of the code-check for this source: it counts the lines from the top of the file, the header
		// and the imports included, for a warning of a valid source as for the errors of a refused one
		var warning = new JSONObject().put("severity", "warning").put("code", "FLOWSCRIPT_HARDCODED_SERVICE_URL")
				.put("line", 6).put("message", "FlowScript contains 1 hard-coded service URL.");
		var valid = Get.flowCheck(new JSONObject().put("ok", true).put("diagnosticCount", 1)
				.put("diagnostics", new JSONArray().put(warning).put(new JSONObject().put("code", "NO_LINE"))));
		assertTrue(valid.getBoolean("valid"));
		assertEquals(1, valid.getInt("diagnosticCount"));
		assertFalse(valid.has("message"));
		var shown = valid.getJSONArray("diagnostics").getJSONObject(0);
		assertEquals("the line of the URL, not that line plus the line of the function", 6, shown.getInt("line"));
		assertTrue(lines[shown.getInt("line") - 1].contains("http://localhost:18104"));
		assertFalse(valid.getJSONArray("diagnostics").getJSONObject(1).has("line"));

		var error = new JSONObject().put("severity", "error").put("code", "UNKNOWN_BLOCK").put("line", 7);
		var refused = Get.flowCheck(new JSONObject().put("ok", false).put("error", new JSONObject()
				.put("message", "FlowScript validation failed at line 7: UNKNOWN_BLOCK")
				.put("details", new JSONObject().put("diagnosticCount", 2)
						.put("diagnostics", new JSONArray().put(error).put(warning)))));
		assertFalse(refused.getBoolean("valid"));
		assertEquals("FlowScript validation failed at line 7: UNKNOWN_BLOCK", refused.getString("message"));
		assertEquals(2, refused.getInt("diagnosticCount"));
		assertEquals(7, refused.getJSONArray("diagnostics").getJSONObject(0).getInt("line"));
		assertTrue(lines[6].contains("nope.missing"));
		assertEquals(6, refused.getJSONArray("diagnostics").getJSONObject(1).getInt("line"));

		// a check that answers nothing to show
		assertEquals(0, Get.flowCheck(new JSONObject().put("ok", true)).getJSONArray("diagnostics").length());
	}
}
