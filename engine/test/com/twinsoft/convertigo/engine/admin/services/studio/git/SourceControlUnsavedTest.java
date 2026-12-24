/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation; either version 3 of the License, or
 * (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.admin.services.studio.git;

import static org.junit.Assert.*;

import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.log4j.Logger;
import org.codehaus.jettison.json.JSONObject;
import org.eclipse.jgit.api.Git;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.ReferencedProjectManager;
import com.twinsoft.convertigo.engine.SchemaManager;

/** An operation on a repository loads again all its projects it changed: the unsaved changes of each are kept. */
public class SourceControlUnsavedTest {
	@Rule public TemporaryFolder folder = new TemporaryFolder();
	private String previousProjects;
	private Engine previousApp;
	private boolean previousCli;
	private Path projects;

	@Before public void setup() throws Exception {
		previousProjects = Engine.PROJECTS_PATH;
		previousApp = Engine.theApp;
		previousCli = Engine.isCliMode();
		cliMode(true);
		Engine.logEngine = Engine.logBeans = Engine.logDatabaseObjectManager = Engine.logAdmin = Logger.getLogger("source-control-test");
		EnginePropertiesManager.initProperties();
		Engine.theApp = new Engine();
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager();
		Engine.theApp.referencedProjectManager = new ReferencedProjectManager();
		Engine.theApp.schemaManager = new SchemaManager();
		projects = folder.newFolder("projects").getCanonicalFile().toPath();
		Engine.PROJECTS_PATH = projects.toString();
		Engine.theApp.databaseObjectsManager.init();
		EnginePropertiesManager.setProperty(PropertyName.WEB_STUDIO, "enabled");
	}

	@After public void restore() throws Exception {
		Engine.PROJECTS_PATH = previousProjects;
		Engine.theApp = previousApp;
		cliMode(previousCli);
	}

	/** without the workspace of an engine */
	private static void cliMode(boolean value) throws Exception {
		var field = Engine.class.getDeclaredField("bCliMode");
		field.setAccessible(true);
		field.setBoolean(null, value);
	}

	@Test public void anotherProjectOfTheRepositoryKeepsItsUnsavedChanges() throws Exception {
		write("Demo", "");
		write("Library", "");
		try (var git = Git.init().setDirectory(projects.toFile()).call()) {
			var config = git.getRepository().getConfig();
			config.setBoolean("commit", null, "gpgsign", false);
			config.setString("user", null, "name", "A developer");
			config.setString("user", null, "email", "developer@example.com");
			config.save();
			git.add().addFilepattern(".").call();
			git.commit().setMessage("Initial commit").call();
			load("Demo");
			var library = load("Library");
			library.setComment("typed and not saved");
			library.hasChanged = true;

			var before = SourceControl.snapshot(git);
			var head = git.getRepository().resolve("HEAD^{commit}");
			// what an operation of the project Demo pulls
			write("Library", "  comment: pulled\n");
			var response = new JSONObject();
			SourceControl.afterOperation(git, "Demo/", "Demo", head, before, response);

			assertEquals("[\"Library\"]", response.getJSONArray("reloadedProjects").toString());
			assertEquals("pulled", Engine.theApp.databaseObjectsManager.getOriginalProjectByName("Library").getComment());
			var unsaved = projects.resolve("Library/_private/unsaved");
			assertTrue("the unsaved changes are kept", Files.isDirectory(unsaved));
			try (var copies = Files.list(unsaved)) {
				assertTrue(Files.readString(copies.findFirst().get().resolve("c8oProject.yaml")).contains("typed and not saved"));
			}
			assertFalse("nothing to keep in the others", Files.exists(projects.resolve("Demo/_private/unsaved")));
		}
	}

	private Project load(String name) throws Exception {
		return Engine.theApp.databaseObjectsManager.importProject(projects.resolve(name).resolve("c8oProject.yaml").toFile(), true);
	}

	private void write(String name, String properties) throws Exception {
		var file = projects.resolve(name).resolve("c8oProject.yaml");
		Files.createDirectories(file.getParent());
		Files.writeString(file, "↑convertigo: 8.4.0.m006\n↓" + name + " [core.Project]: \n" + properties);
	}
}
