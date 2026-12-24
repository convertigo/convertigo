/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation; either version 3 of the License, or
 * (at your option) any later version.
 */
package com.twinsoft.convertigo.engine;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.log4j.Logger;
import org.codehaus.jettison.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.engine.DatabaseObjectsManager.StudioProjects;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.admin.events.AdminEventBus;
import com.twinsoft.convertigo.engine.enums.DeleteProjectOption;

/** The unsaved changes a Studio keeps in the folder of a replaced project outlive the next deployments. */
public class ProjectUnsavedCopiesTest {
	private static final String FIRST = "_private/unsaved/20261223-040000/c8oProject.yaml";
	/** the mark each deployment writes */
	private static final String DEPLOYED = "_private/deployment";

	@Rule public TemporaryFolder folder = new TemporaryFolder();
	private String previousProjects;
	private Engine previousApp;
	private boolean previousCli;
	private StudioProjects previousStudio;
	private Path archive;
	private Path project;

	@Before public void setup() throws Exception {
		previousProjects = Engine.PROJECTS_PATH;
		previousApp = Engine.theApp;
		previousCli = Engine.bCliMode;
		previousStudio = DatabaseObjectsManager.studioProjects;
		Engine.bCliMode = true;
		Engine.logEngine = Engine.logBeans = Engine.logDatabaseObjectManager = Logger.getLogger("unsaved-copies-test");
		EnginePropertiesManager.initProperties();
		Engine.theApp = new Engine();
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager();
		Engine.theApp.referencedProjectManager = new ReferencedProjectManager();
		Engine.PROJECTS_PATH = folder.newFolder("projects").getAbsolutePath();
		Engine.theApp.databaseObjectsManager.init();

		archive = folder.newFile("Demo.car").toPath();
		try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
			zip.putNextEntry(new ZipEntry("Demo/c8oProject.yaml"));
			zip.write("↑convertigo: 8.4.0.m006\n↓Demo [core.Project]: \n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
			zip.closeEntry();
		}
		deploy();
		project = Path.of(Engine.projectDir("Demo"));
		write(".git/HEAD", "head");
		write(".project", "eclipse");
		write("_private/other", "rebuildable");
	}

	@After public void restore() {
		DatabaseObjectsManager.studioProjects = previousStudio;
		Engine.PROJECTS_PATH = previousProjects;
		Engine.theApp = previousApp;
		Engine.bCliMode = previousCli;
	}

	@Test public void twoDeploymentsKeepTheFirstCopy() throws Exception {
		write(FIRST, "first");
		deploy();
		assertEquals(Set.of(".git/HEAD", ".project", DEPLOYED, "c8oProject.yaml", FIRST), files());
		var second = FIRST.replace("040000", "040500");
		write(second, "second");
		deploy();
		assertEquals(Set.of(".git/HEAD", ".project", DEPLOYED, "c8oProject.yaml", FIRST, second), files());
		assertEquals("first", Files.readString(project.resolve(FIRST)));
		assertEquals("second", Files.readString(project.resolve(second)));
	}

	@Test public void aProjectWithoutCopyIsReplacedAsBefore() throws Exception {
		deploy();
		assertEquals(Set.of(".git/HEAD", ".project", DEPLOYED, "c8oProject.yaml"), files());
		assertFalse("no folder appears", Files.exists(project.resolve("_private/unsaved")));
	}

	@Test public void aMigrationDeletesThePrivateFolderButTheCopies() throws Exception {
		write(FIRST, "first");
		Engine.theApp.databaseObjectsManager.deleteProject("Demo", DeleteProjectOption.dataOnly);
		assertEquals(Set.of(".git/HEAD", ".project", "c8oProject.yaml", FIRST), files());
		com.twinsoft.convertigo.engine.util.FileUtils.deleteDirectory(project.resolve("_private/unsaved").toFile());
		Engine.theApp.databaseObjectsManager.deleteProject("Demo", DeleteProjectOption.dataOnly);
		assertFalse(Files.exists(project.resolve("_private")));
	}

	@Test public void aDeletedProjectLeavesNothing() throws Exception {
		write(FIRST, "first");
		Engine.theApp.databaseObjectsManager.deleteProject("Demo");
		assertFalse(Files.exists(project));
	}

	@Test public void aDeploymentWaitsForTheCopyInProgress() throws Exception {
		write(FIRST, "beginning");
		DatabaseObjectsManager.studioProjects = new StudioProjects() {
			@Override public File getProject(String projectName) { return previousStudio.getProject(projectName); }
			@Override public void reloadProject(String name) { }
			@Override public void renameProject(String oldName, String newName) { }
			@Override public void awaitUnsavedCopies() {
				// The copy ends here: its folder has not moved yet.
				assertTrue(Files.exists(project.resolve(FIRST)));
				try {
					write(FIRST, "complete");
				} catch (Exception e) {
					throw new AssertionError(e);
				}
			}
		};
		deploy();
		assertEquals("complete", Files.readString(project.resolve(FIRST)));
	}

	@Test public void aDeploymentKeepsAndTellsTheUnsavedChangesOfTheWebStudio() throws Exception {
		var events = new ArrayList<JSONObject>();
		try (var subscription = AdminEventBus.subscribe(List.of(AdminEventBus.PROJECTS_CHANGED), event -> {
			if (event.payload().has("folder")) {
				events.add(event.payload());
			}
		})) {
			change("typed in the web Studio");
			deploy();
			assertEquals(1, events.size());
			assertEquals("Demo", events.get(0).getString("project"));
			assertTrue(events.get(0).getBoolean("kept"));
			var folder = events.get(0).getString("folder");
			assertTrue(folder, folder.matches("_private/unsaved/\\d{8}-\\d{6}"));
			var copy = Files.readString(project.resolve(folder).resolve("c8oProject.yaml"));
			assertTrue(copy, copy.contains("typed in the web Studio"));
			assertFalse(Files.readString(project.resolve("c8oProject.yaml")).contains("typed in the web Studio"));
			// nothing to keep in the project just deployed
			deploy();
			assertEquals(1, events.size());
			assertEquals("project.replaced", events.get(0).getString("reason"));
		}
	}

	@Test public void aDeploymentKeepsAChangeThatOnlyMarksItsObject() throws Exception {
		EnginePropertiesManager.setProperty(PropertyName.WEB_STUDIO, "enabled");
		var loaded = Engine.theApp.databaseObjectsManager.getOriginalProjectByName("Demo");
		var sequence = new com.twinsoft.convertigo.beans.sequences.GenericSequence();
		sequence.setName("Orders");
		loaded.add(sequence);
		loaded.unsavedChangesKept();
		assertFalse(loaded.hasUnsavedChanges());
		// as the Properties of the web Studio do
		sequence.setComment("typed on the sequence");
		sequence.hasChanged = true;
		assertFalse("the project itself is not marked", loaded.hasChanged);
		assertTrue(loaded.hasUnsavedChanges());
		deploy();
		try (var copies = Files.walk(project.resolve("_private/unsaved"))) {
			assertTrue(copies.filter(Files::isRegularFile).anyMatch(file -> {
				try {
					return Files.readString(file).contains("typed on the sequence");
				} catch (Exception e) {
					throw new AssertionError(e);
				}
			}));
		}
	}

	@Test public void aProjectClosedByAnotherUserKeepsItsUnsavedChanges() throws Exception {
		var reasons = new ArrayList<String>();
		try (var subscription = AdminEventBus.subscribe(List.of(AdminEventBus.PROJECTS_CHANGED), event -> {
			if (event.payload().has("folder")) {
				reasons.add(event.payload().optString("reason"));
			}
		})) {
			change("typed in the web Studio");
			Engine.theApp.databaseObjectsManager.deleteProject("Demo", DeleteProjectOption.unloadOnly);
		}
		assertEquals("nothing takes its place", List.of("project.unloaded"), reasons);
		try (var copies = Files.list(project.resolve("_private/unsaved"))) {
			assertTrue(Files.readString(copies.findFirst().get().resolve("c8oProject.yaml")).contains("typed in the web Studio"));
		}
	}

	@Test public void anEngineWithoutWebStudioKeepsNothing() throws Exception {
		change("changed");
		EnginePropertiesManager.setProperty(PropertyName.WEB_STUDIO, "disabled");
		deploy();
		assertFalse(Files.exists(project.resolve("_private/unsaved")));
	}

	private void change(String comment) throws Exception {
		EnginePropertiesManager.setProperty(PropertyName.WEB_STUDIO, "enabled");
		var loaded = Engine.theApp.databaseObjectsManager.getOriginalProjectByName("Demo");
		loaded.setComment(comment);
		loaded.hasChanged = true;
	}

	private void deploy() throws Exception {
		Engine.theApp.databaseObjectsManager.deployProject(archive.toString(), "Demo", true);
	}

	private void write(String name, String content) throws Exception {
		Path target = project.resolve(name);
		Files.createDirectories(target.getParent());
		Files.writeString(target, content);
	}

	private Set<String> files() throws Exception {
		try (var files = Files.walk(project)) {
			return files.filter(Files::isRegularFile).map(file -> project.relativize(file).toString().replace('\\', '/'))
					.collect(Collectors.toCollection(TreeSet::new));
		}
	}
}
