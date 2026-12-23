/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.admin.services.studio.dbo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.beans.connectors.SqlConnector;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.beans.flow.FlowEngine;
import com.twinsoft.convertigo.beans.steps.ThenStep;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;

/**
 * The deletion the web Studio and the Flow MCP share: what it removes too, then the object; a removed Flow
 * takes its source and its learned schemas with it at the save of the project, not before.
 */
public class DboRemovalTest {
	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private Engine previousEngine;

	@BeforeClass
	public static void initializeLogging() {
		Engine.logBeans = Logger.getLogger("dbo-removal-test");
		Engine.logEngine = Engine.logStudio = Engine.logAdmin = Engine.logDatabaseObjectManager = Engine.logBeans;
	}

	@Before
	public void installEngine() throws Exception {
		EnginePropertiesManager.initProperties();
		previousEngine = Engine.theApp;
		Engine.theApp = new Engine();
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager() {
			@Override
			public Object getCompiledValue(Object propertyObjectValue) {
				return propertyObjectValue;
			}
		};
	}

	@After
	public void restoreEngine() {
		Engine.theApp = previousEngine;
	}

	private Project project(File directory) throws Exception {
		var project = new Project() {
			@Override
			public File getDirFile() {
				return directory;
			}
		};
		project.setName("Lab");
		project.add(new FlowEngine());
		return project;
	}

	@Test
	public void aRemovedFlowTakesItsSourceAndItsSchemasAtTheSaveOfTheProject() throws Exception {
		var directory = folder.newFolder();
		var source = directory.toPath().resolve("_flow/flows/SeedLab.flow.js");
		var schema = directory.toPath().resolve("_flow/schemas/SeedLab/seed.out.schema.json");
		var other = directory.toPath().resolve("_flow/flows/Keep.flow.js");
		Files.createDirectories(schema.getParent());
		Files.createDirectories(source.getParent());
		Files.writeString(source, "saved seed");
		Files.writeString(schema, "{}");
		Files.writeString(other, "saved keep");
		var project = project(directory);
		var seed = new Flow();
		seed.setName("SeedLab");
		project.add(seed);
		var keep = new Flow();
		keep.setName("Keep");
		project.add(keep);

		var check = DboRemoval.check(seed);
		assertEquals(Set.of("_flow/flows/SeedLab.flow.js", "_flow/schemas/SeedLab/seed.out.schema.json"),
				Set.of(check.getJSONArray("sources").getString(0), check.getJSONArray("sources").getString(1)));
		assertEquals(0, check.getJSONArray("folders").length());

		assertTrue(DboRemoval.remove(seed, List.of(), false).getBoolean("done"));
		assertEquals("the Flow left the project", List.of("Keep"),
				project.getSequencesList().stream().map(sequence -> sequence.getName()).toList());
		assertTrue(Files.isRegularFile(source));
		assertTrue("the removal is a working copy until the save", Files.isRegularFile(schema));
		assertEquals(Set.of(source.toFile().getCanonicalPath(), schema.toFile().getCanonicalPath()),
				project.getFlowEngine().getSourceChanges().removals());

		project.getFlowEngine().saveSources();
		assertFalse(Files.exists(source));
		assertFalse(Files.exists(schema));
		assertEquals("saved keep", Files.readString(other));
	}

	@Test
	public void aConnectorTakesTheFoldersChosenAmongItsLinkedOnes() throws Exception {
		var directory = folder.newFolder();
		var project = project(directory);
		var connector = new SqlConnector();
		connector.setName("LabSql");
		project.add(connector);
		var check = DboRemoval.check(connector);
		assertEquals(0, check.getJSONArray("folders").length());
		assertFalse(check.has("sources"));
		assertTrue(DboRemoval.remove(connector, List.of("/not/a/linked/folder"), false).getBoolean("done"));
		assertTrue(project.getConnectorsList().isEmpty());
	}

	@Test
	public void theDeletionsTheStudioRefusesAreRefused() throws Exception {
		try {
			DboRemoval.check(new ThenStep());
			fail("a Then step is not deleted alone");
		} catch (ServiceException e) {
			assertEquals("Cannot delete this step!", e.getMessage());
		}
		var project = project(folder.newFolder());
		var root = new com.twinsoft.convertigo.beans.screenclasses.JavelinScreenClass() {
			@Override
			public com.twinsoft.convertigo.beans.core.DatabaseObject getParent() {
				return project;
			}
		};
		try {
			DboRemoval.check(root);
			fail("the root screen class is not deleted");
		} catch (ServiceException e) {
			assertEquals("Cannot delete the root screen class!", e.getMessage());
		}
	}

	@Test
	public void theSourcesOfAFlowTheProjectNoLongerHasAreRemovedAtTheSaveOfTheProject() throws Exception {
		var directory = folder.newFolder();
		var source = directory.toPath().resolve("_flow/flows/SeedLab.flow.js");
		var schema = directory.toPath().resolve("_flow/schemas/SeedLab/seed.out.schema.json");
		var kept = directory.toPath().resolve("_flow/flows/Keep.flow.js");
		Files.createDirectories(schema.getParent());
		Files.createDirectories(source.getParent());
		Files.writeString(source, "left by an older Studio");
		Files.writeString(schema, "{}");
		Files.writeString(kept, "saved keep");
		var project = project(directory);
		var keep = new Flow();
		keep.setName("Keep");
		project.add(keep);

		var check = DboRemoval.checkOrphanFlow(project, "SeedLab");
		assertEquals(Set.of("_flow/flows/SeedLab.flow.js", "_flow/schemas/SeedLab/seed.out.schema.json"),
				Set.of(check.getJSONArray("sources").getString(0), check.getJSONArray("sources").getString(1)));
		assertEquals("the Flow of the project is not an orphan", null, DboRemoval.checkOrphanFlow(project, "Keep"));
		assertEquals("no FlowScript of this name", null, DboRemoval.checkOrphanFlow(project, "Missing"));
		assertEquals("a name is not a path", null, DboRemoval.checkOrphanFlow(project, "../flows/SeedLab"));

		assertTrue(DboRemoval.removeOrphanFlow(project, "SeedLab").getBoolean("done"));
		assertTrue("a working copy removal until the save", Files.isRegularFile(source));
		assertEquals("its removal is under way", null, DboRemoval.checkOrphanFlow(project, "SeedLab"));
		assertEquals(Set.of(source.toFile().getCanonicalPath(), schema.toFile().getCanonicalPath()),
				project.getFlowEngine().getSourceChanges().removals());
		project.getFlowEngine().saveSources();
		assertFalse(Files.exists(source));
		assertFalse(Files.exists(schema));
		assertEquals("saved keep", Files.readString(kept));
		assertFalse("nothing left to remove", DboRemoval.removeOrphanFlow(project, "SeedLab").getBoolean("done"));
	}

	@Test
	public void theFilesOfARenamedFlowFollowItAtTheSaveOfTheProject() throws Exception {
		var directory = folder.newFolder();
		var source = directory.toPath().resolve("_flow/flows/Before.flow.js");
		var schema = directory.toPath().resolve("_flow/schemas/Before/seed.out.schema.json");
		Files.createDirectories(schema.getParent());
		Files.createDirectories(source.getParent());
		Files.writeString(source, "saved");
		Files.writeString(schema, "{\"type\":\"object\"}");
		var project = project(directory);
		var flow = new Flow();
		flow.setName("Before");
		project.add(flow);

		// renamed twice before the save
		flow.setName("Between");
		DboRemoval.renamedFlow(flow, "Before");
		flow.setName("After");
		DboRemoval.renamedFlow(flow, "Between");
		assertTrue("a working copy until the save", Files.isRegularFile(source));
		project.getFlowEngine().saveSources();
		assertFalse(Files.exists(source));
		assertFalse(Files.exists(schema));
		assertFalse(Files.exists(directory.toPath().resolve("_flow/schemas/Between/seed.out.schema.json")));
		assertEquals("{\"type\":\"object\"}",
				Files.readString(directory.toPath().resolve("_flow/schemas/After/seed.out.schema.json")).strip());

		// it takes its former name back
		Files.createDirectories(source.getParent());
		Files.writeString(source.resolveSibling("After.flow.js"), "saved by the Flow");
		flow.setName("Before");
		DboRemoval.renamedFlow(flow, "After");
		project.getFlowEngine().saveSources();
		assertTrue(Files.isRegularFile(schema));
		assertFalse(Files.exists(directory.toPath().resolve("_flow/schemas/After/seed.out.schema.json")));
	}

	@Test
	public void aSourceEditedOnDiskSinceItsFlowWasRenamedIsNotLost() throws Exception {
		var directory = folder.newFolder();
		var source = directory.toPath().resolve("_flow/flows/Before.flow.js");
		Files.createDirectories(source.getParent());
		Files.writeString(source, "saved");
		var project = project(directory);
		var flow = new Flow();
		flow.setName("Before");
		project.add(flow);
		flow.setName("After");
		DboRemoval.renamedFlow(flow, "Before");
		Files.writeString(source, "edited elsewhere");
		// renamed again: the text to compare is still the one of the first rename
		flow.setName("Last");
		DboRemoval.renamedFlow(flow, "After");
		var refused = org.junit.Assert.assertThrows(com.twinsoft.convertigo.engine.EngineException.class, () -> project.getFlowEngine().saveSources());
		assertTrue(refused.getMessage(), refused.getMessage().contains("Before.flow.js"));
		assertEquals("edited elsewhere", Files.readString(source));
		// given back as it was, it is removed
		Files.writeString(source, "saved");
		project.getFlowEngine().saveSources();
		assertFalse(Files.exists(source));
	}
}
