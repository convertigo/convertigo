package com.twinsoft.convertigo.engine.admin.services.studio.project;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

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
import com.twinsoft.convertigo.beans.flow.FlowWorkingCopies;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;

import jakarta.servlet.http.HttpServletRequest;

/** The undo of the web Studio, across a Save of the project. */
public class HistoryTest {
	@Rule public TemporaryFolder folder = new TemporaryFolder();

	private Engine previous;
	private org.apache.log4j.Logger previousStudioLogger;
	private Project project;
	private FlowEngine engine;
	private Flow flow;
	private Path script, page, added, removed;

	@Before public void openProject() throws Exception {
		previous = Engine.theApp;
		previousStudioLogger = Engine.logStudio;
		Engine.logStudio = Engine.logBeans = Engine.logEngine = Engine.logDatabaseObjectManager = org.apache.log4j.Logger.getLogger(getClass());
		var directory = folder.newFolder();
		script = directory.toPath().resolve("_flow/flows/probe.flow.js");
		page = directory.toPath().resolve("_flow/frontbuilder/page.flow.svelte");
		added = page.resolveSibling("added.flow.svelte");
		removed = page.resolveSibling("removed.flow.svelte");
		Files.createDirectories(script.getParent());
		Files.createDirectories(page.getParent());
		Files.writeString(script, "flow 0");
		Files.writeString(page, "page 0");
		Files.writeString(removed, "removed 0");
		project = new Project() {
			@Override public File getDirFile() { return directory; }
			@Override public FlowEngine getFlowEngine() { return engine; }
			@Override public List<Sequence> getSequencesList() { return List.of(flow); }
		};
		project.setName("HistoryProbe");
		engine = new FlowEngine() { @Override public Project getProject() { return project; } };
		flow = new Flow() { @Override public Project getProject() { return project; } };
		flow.setName("probe");
		Engine.theApp = new Engine();
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager() {
			@Override public Project getOriginalProjectByName(String name) { return project; }
			@Override public Object getCompiledValue(Object value) { return value; }
			@Override public List<String> getAllProjectNamesList(boolean checkOpenable) { return List.of(); }
		};
	}

	@After public void closeProject() {
		Flow.projectUnloaded(project);
		Engine.theApp = previous;
		Engine.logStudio = previousStudioLogger;
	}

	private JSONObject history(String action) throws Exception {
		var request = (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { HttpServletRequest.class },
				(proxy, method, args) -> Map.of("project", "HistoryProbe", "action", action).get(args[0]));
		var response = new JSONObject();
		new History().getServiceResult(request, response);
		return response;
	}

	private void save() throws Exception {
		engine.saveSources();
		flow.saveFlowSourceFile();
		assertEquals(Map.of(), FlowWorkingCopies.of(project));
	}

	@Test public void anUndoAfterASaveGivesTheFormerSourcesBackAsAChangeNotSaved() throws Exception {
		history("baseline");
		flow.setFlowSource("flow 1");
		history("snapshot");
		engine.applySourceChanges(Map.of(page.toString(), "page 1", added.toString(), "added 1"), List.of(removed.toString()));
		history("snapshot");
		save();

		assertTrue(history("undo").getBoolean("done"));
		assertEquals(Map.of("file:_flow/frontbuilder/page.flow.svelte", "page 0", "file:_flow/frontbuilder/removed.flow.svelte", "removed 0",
				"removed-file:_flow/frontbuilder/added.flow.svelte", "added 1"), FlowWorkingCopies.of(project));
		assertEquals("flow 1", flow.getFlowSource());
		var first = history("undo");
		assertTrue(first.getBoolean("done"));
		assertFalse(first.getBoolean("canUndo"));
		assertEquals("flow 0", flow.getFlowSource());
		assertTrue(flow.isFlowSourceDirty());
		assertEquals("page 0", engine.getFrontendSource(page.toString()));
		// the saved files stay as they are until the next Save
		assertEquals("flow 1", Files.readString(script));
		assertEquals("page 1", Files.readString(page));

		assertTrue(history("redo").getBoolean("done"));
		assertEquals("flow 1", flow.getFlowSource());
		assertEquals("page 0", engine.getFrontendSource(page.toString()));
		assertTrue(history("redo").getBoolean("done"));
		assertEquals(Map.of(), FlowWorkingCopies.of(project));
	}

	@Test public void anUndoLeavesAFileWrittenOutsideTheStudioAsItIs() throws Exception {
		history("baseline");
		engine.applySourceChanges(Map.of(page.toString(), "page 1", added.toString(), "added 1"), List.of());
		history("snapshot");
		save();
		flow.setFlowSource("flow 1");
		history("snapshot");
		Files.writeString(added, "written outside");
		assertTrue(history("undo").getBoolean("done"));
		assertEquals("flow 0", flow.getFlowSource());
		assertEquals(Map.of(), FlowWorkingCopies.of(project));
		assertTrue(history("undo").getBoolean("done"));
		assertEquals(Map.of("file:_flow/frontbuilder/page.flow.svelte", "page 0"), FlowWorkingCopies.of(project));
		// a change not saved yet is still undone and done again over it
		engine.applySourceChanges(Map.of(removed.toString(), "removed 1"), List.of());
		history("snapshot");
		engine.applySourceChanges(Map.of(removed.toString(), "removed 2"), List.of());
		history("snapshot");
		Files.writeString(removed, "written outside too");
		assertTrue(history("undo").getBoolean("done"));
		assertEquals("removed 1", engine.getFrontendSource(removed.toString()));
	}

	@Test public void theUndoGoesBackThroughSeveralSaves() throws Exception {
		history("baseline");
		for (var i = 1; i < 4; i++) {
			flow.setFlowSource("flow " + i);
			history("snapshot");
			save();
			history("snapshot");
		}
		for (var i = 2; i >= 0; i--) {
			var undone = history("undo");
			assertTrue(undone.getBoolean("done"));
			assertEquals(i > 0, undone.getBoolean("canUndo"));
			assertEquals("flow " + i, flow.getFlowSource());
		}
		assertFalse(history("undo").getBoolean("done"));
		for (var i = 1; i < 4; i++) {
			assertTrue(history("redo").getBoolean("done"));
			assertEquals("flow " + i, flow.getFlowSource());
		}
		assertFalse(flow.isFlowSourceDirty());
	}
}
