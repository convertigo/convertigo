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
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.Sequence;
import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.beans.flow.FlowEngine;
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;

public class SetTest {
	private static final String RELATIVE_PATH = "_flow/frontbuilder/svelte/model/App/src/routes/+page.flow.svelte";
	private static final String SAVED = "<FlowComponent $$id=\"home\"></FlowComponent>\n";
	private static final String EDITED = "<FlowComponent $$id=\"home\" label=\"Orders\"></FlowComponent>\n";
	private static final String BROKEN = "<FlowComponent $$id=\"home\"></FlowComponen>\n";

	@Rule
	public TemporaryFolder temporaryFolder = new TemporaryFolder();

	private Project project;
	private FlowEngine owner;
	private Flow flow;
	private FlowVirtualObject page;
	private Path file;
	private String path;

	/** A saved page, the object of its file in the tree of the FlowEngine of its project. */
	@Before
	public void aSavedPage() throws Exception {
		var directory = temporaryFolder.getRoot();
		file = directory.toPath().resolve("+page.flow.svelte");
		path = file.toFile().getCanonicalPath();
		Files.writeString(file, SAVED);
		var holder = new FlowEngine[1];
		project = new Project() {
			@Override public java.io.File getDirFile() { return directory; }
			@Override public FlowEngine getFlowEngine() { return holder[0]; }
			@Override public List<Sequence> getSequencesList() { return List.of(flow); }
		};
		owner = new FlowEngine() { @Override public Project getProject() { return project; } };
		holder[0] = owner;
		flow = new Flow() { @Override public Project getProject() { return project; } };
		flow.setName("example");
		page = new FlowVirtualObject() { @Override public Project getProject() { return project; } };
		page.setVirtualKind("frontendPage");
		page.setVirtualInfo(new JSONObject().put("sourcePath", path).put("sourceWritable", true)
				.put("sourceRelativePath", RELATIVE_PATH).toString());
	}

	@After
	public void unload() {
		Flow.projectUnloaded(project);
	}

	@Test
	public void aContentThatLosesTheObjectOfAFrontendSourceIsRefusedWithItsReasonAndTheWorkingCopyIsBack() throws Exception {
		// the tree of the refused content, as the FlowEngine describes it: no page, the reason on its builder
		var tree = new JSONObject().put("ok", true).put("children", new JSONArray().put(new JSONObject()
				.put("kind", "frontendBuilder")
				.put("diagnostics", new JSONArray().put(new JSONObject()
						.put("level", "error").put("code", "FRONTEND_SOURCE_INVALID")
						.put("message", "`</FlowComponen>` attempted to close an element that was not open\nhttps://svelte.dev/e/element_invalid_closing_tag")
						.put("sourcePath", "/workspace/Project/" + RELATIVE_PATH).put("line", 1).put("column", 30)))));

		var refused = assertThrows(ServiceException.class,
				() -> Set.applyWorkingCopy(Get.sourceDocument(page), BROKEN, page, () -> null, () -> tree));
		assertEquals("+page.flow.svelte was not applied: `</FlowComponen>` attempted to close an element that was not open (line 1, column 30)",
				refused.getMessage());
		assertEquals(SAVED, owner.getSource(path));
		assertFalse("nothing to save", owner.isSourceDirty(path));

		// a content that keeps the page is its working copy, which a refused one leaves as it was
		Set.applyWorkingCopy(Get.sourceDocument(page), EDITED, page, () -> page, () -> tree);
		assertEquals(EDITED, owner.getSource(path));
		assertTrue(owner.isSourceDirty(path));
		// an error object in its place, and a tree that does not tell why
		refused = assertThrows(ServiceException.class,
				() -> Set.applyWorkingCopy(Get.sourceDocument(page), BROKEN, page, FlowVirtualObject::new, JSONObject::new));
		assertEquals("+page.flow.svelte was not applied: it would no longer describe the object it was opened from.", refused.getMessage());
		assertEquals(EDITED, owner.getSource(path));
		assertEquals(SAVED, Files.readString(file));

		// the code of a block is not what makes its object: applied as before
		var block = new FlowVirtualObject() { @Override public Project getProject() { return project; } };
		block.setVirtualKind("frontendBlock");
		block.setVirtualInfo(page.getVirtualInfo());
		Set.applyWorkingCopy(Get.sourceDocument(block), BROKEN, block, () -> null, () -> tree);
		assertEquals(BROKEN, owner.getSource(path));
	}

	@Test
	public void aCheckThatFailsLeavesTheWorkingCopyTheContentReplaced() throws Exception {
		// the tree of the new content cannot be read: nothing tells that it keeps the page
		var failure = new IllegalStateException("the project stayed locked");
		assertSame(failure, assertThrows(IllegalStateException.class,
				() -> Set.applyWorkingCopy(Get.sourceDocument(page), BROKEN, page, () -> { throw failure; }, JSONObject::new)));
		assertEquals(SAVED, owner.getSource(path));
		assertFalse("nothing to save", owner.isSourceDirty(path));

		Set.applyWorkingCopy(Get.sourceDocument(page), EDITED, page, () -> page, JSONObject::new);
		assertSame(failure, assertThrows(IllegalStateException.class,
				() -> Set.applyWorkingCopy(Get.sourceDocument(page), BROKEN, page, () -> { throw failure; }, JSONObject::new)));
		assertEquals(EDITED, owner.getSource(path));
		assertTrue(owner.isSourceDirty(path));
	}

	@Test
	public void aSourceWrittenAgainWhileItsContentIsRefusedKeepsWhatWasWritten() throws Exception {
		// another session applies its content while the tree of the refused one is read
		var other = "<FlowComponent $$id=\"home\" label=\"Invoices\"></FlowComponent>\n";
		assertThrows(ServiceException.class, () -> Set.applyWorkingCopy(Get.sourceDocument(page), BROKEN, page, () -> {
			owner.setSource(path, other);
			return null;
		}, JSONObject::new));
		assertEquals(other, owner.getSource(path));
		assertTrue(owner.isSourceDirty(path));
	}

	@Test
	public void theReasonOfARefusedUiBlockIsTheErrorOfItsObject() throws Exception {
		var relativePath = "_flow/frontbuilder/svelte/model/App/src/lib/components/project/Card.flow.svelte";
		var tree = new JSONObject().put("children", new JSONArray()
				.put(new JSONObject().put("kind", "frontendPage").put("definition", "{\"id\":\"home\"}"))
				.put(new JSONObject().put("kind", "frontendWidget").put("summary", "Invalid Card.flow.svelte")
						.put("definition", new JSONObject().put("id", "error_src_lib_components_project_Card_flow_svelte")
								.put("error", "/workspace/Project/" + relativePath + ":1:57 property _meta: Unexpected token\nhttps://svelte.dev/e/js_parse_error")
								.toString())));
		assertEquals("Card.flow.svelte:1:57 property _meta: Unexpected token", Set.refusalReason(tree, relativePath));
		assertEquals("", Set.refusalReason(tree, "_flow/frontbuilder/svelte/model/App/src/routes/+page.flow.svelte"));
		assertEquals("", Set.refusalReason(null, relativePath));
	}

	@Test
	public void aFileWrittenWhileItsProjectClosesIsSaved() throws Exception {
		var notes = file.resolveSibling("notes.txt");
		Files.writeString(notes, "before");
		var response = writeFile(notes, name -> {
			try {
				if ("after".equals(Files.readString(notes))) throw new IllegalStateException("closed");
			} catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
			return project;
		});
		assertTrue(response.getBoolean("done"));
		assertEquals(Get.sha256("after"), response.getString("revision"));
		assertEquals("after", Files.readString(notes));
	}

	@Test
	public void directWritesRefuseWorkingCopiesAndLeaveTheSavedFilesIntact() throws Exception {
		var script = flow.getFlowSourceFile().toPath();
		Files.createDirectories(script.getParent());
		Files.writeString(script, "saved script");
		var engine = script.getParent().resolveSibling("engine.yaml");
		Files.writeString(engine, "saved engine");
		flow.setFlowSource("draft script");
		owner.setEngineSource("draft engine");
		owner.setSource(path, EDITED);

		for (var entry : Map.of(script, "saved script", engine, "saved engine", file, SAVED).entrySet()) {
			var refused = assertThrows(ServiceException.class, () -> writeFile(entry.getKey(), name -> project));
			assertTrue(refused.getMessage().contains("must be saved in its own editor"));
			assertEquals(entry.getValue(), Files.readString(entry.getKey()));
		}
		assertEquals("draft script", flow.getFlowSource());
		assertEquals("draft engine", owner.getEngineSource());
		assertEquals(EDITED, owner.getSource(path));

		owner.applySourceChanges(Map.of(), List.of(path));
		assertThrows(ServiceException.class, () -> writeFile(file, name -> project));
		assertEquals(SAVED, Files.readString(file));
	}

	private JSONObject writeFile(Path path, Function<String, Project> findProject) throws Exception {
		var relative = project.getDirFile().toPath().relativize(path).toString().replace('\\', '/');
		var parameters = Map.of("id", "App/" + relative, "content", "after", "revision", Get.sha256(Files.readString(path)));
		var previous = Engine.theApp;
		Engine.logEngine = Engine.logBeans = org.apache.log4j.Logger.getLogger("set-test");
		EnginePropertiesManager.initProperties();
		Engine.theApp = new Engine();
		try {
			Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager() {
				@Override public Object getCompiledValue(Object value) { return value; }
				@Override public Project getOriginalProjectByName(String name) { return findProject.apply(name); }
			};
			var request = (jakarta.servlet.http.HttpServletRequest) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
					new Class<?>[] { jakarta.servlet.http.HttpServletRequest.class },
					(proxy, method, args) -> "getParameter".equals(method.getName()) ? parameters.get(args[0]) : null);
			var response = new JSONObject();
			new Set().getServiceResult(request, response);
			return response;
		} finally {
			Engine.theApp = previous;
		}
	}
}
