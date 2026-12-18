/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program  is free software; you  can redistribute it and/or
 * Modify  it  under the  terms of the  GNU  Affero General Public
 * License  as published by  the Free Software Foundation;  either
 * version  3  of  the  License,  or  (at your option)  any  later
 * version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY;  without even the implied warranty of
 * MERCHANTABILITY  or  FITNESS  FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public
 * License along with this program;
 * if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.beans.flow;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

import org.apache.log4j.Logger;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.references.ProjectSchemaReference;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.ReferencedProjectManager;
import com.twinsoft.convertigo.engine.flow.FlowEngineBridge;

/**
 * A Flow created in a project that has no FlowEngine makes this project reference the project of the default engine,
 * as a FlowEngine does: the source of a Flow is read with classes of that project, which only the projects referencing
 * it have on their class path. A human adding a first Flow to a new project got "read is not a function" instead of
 * its tree, with nothing saying which reference to add.
 */
public class FlowProjectReferenceTest {
	private static Engine previous;

	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	@BeforeClass
	public static void initialize() throws Exception {
		previous = Engine.theApp;
		Engine.logBeans = Engine.logEngine = Engine.logDatabaseObjectManager = Logger.getLogger("flow-project-reference-test");
		EnginePropertiesManager.initProperties();
		Engine.theApp = new Engine();
		Engine.theApp.referencedProjectManager = new ReferencedProjectManager();
	}

	@AfterClass
	public static void restore() {
		Engine.theApp = previous;
	}

	private static Project project(String name) throws Exception {
		var project = new Project();
		project.setName(name);
		project.hasChanged = false;
		return project;
	}

	private static Flow flow(String name) throws Exception {
		var flow = new Flow();
		flow.bNew = true;
		flow.setName(name);
		return flow;
	}

	private static List<String> referenced(Project project) {
		return project.getReferenceList().stream().filter(ProjectSchemaReference.class::isInstance)
				.map(reference -> ((ProjectSchemaReference) reference).getParser().getProjectName()).toList();
	}

	@Test
	public void aFlowCreatedInAProjectWithoutFlowEngineReferencesTheEngineProject() throws Exception {
		var project = project("FirstSteps");
		project.add(flow("ListOrders"));
		assertEquals(List.of(FlowEngineBridge.ENGINE_PROJECT), referenced(project));
		assertTrue("the reference is to save with the project", project.hasChanged);

		project.add(flow("GetOrder"));
		assertEquals("one reference whatever the number of Flows", List.of(FlowEngineBridge.ENGINE_PROJECT), referenced(project));
	}

	/**
	 * A server (no Studio) builds the class path of a project in the background once its references changed, and still
	 * answers its next use with the previous one: the tree of the Flow just created, read at once, got the error of a
	 * project without the reference and kept it.
	 */
	@Test
	public void theClassesOfTheEngineProjectAreOnTheClassPathAtTheNextUse() throws Exception {
		var base = folder.newFolder().getCanonicalFile();
		var projects = Engine.PROJECTS_PATH;
		var workspace = Engine.USER_WORKSPACE_PATH;
		Engine.PROJECTS_PATH = new File(base, "projects").getPath();
		Engine.USER_WORKSPACE_PATH = new File(base, "workspace").getPath();
		try {
			var engineProject = project(FlowEngineBridge.ENGINE_PROJECT);
			var classes = new File(engineProject.getDirPath(), "libs/classes");
			assertTrue(classes.mkdirs());
			Files.writeString(new File(classes, "engine-project-probe.txt").toPath(), "probe");
			Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager() {
				@Override
				public Project getOriginalProjectByName(String projectName) {
					return FlowEngineBridge.ENGINE_PROJECT.equals(projectName) ? engineProject : null;
				}
			};
			var project = project("FirstStepsOnAServer");
			assertNull("before its first Flow", project.getProjectClassLoader().getResource("engine-project-probe.txt"));
			project.add(flow("ListOrders"));
			assertNotNull("with its first Flow", project.getProjectClassLoader().getResource("engine-project-probe.txt"));
		} finally {
			Engine.theApp.databaseObjectsManager = null;
			Engine.PROJECTS_PATH = projects;
			Engine.USER_WORKSPACE_PATH = workspace;
		}
	}

	/**
	 * A wizard gives the bean it prepares its parent before it is added, as soon as its page is shown, and may be
	 * cancelled: the project it was opened on stays as it was.
	 */
	@Test
	public void aFlowGivenItsParentWithoutBeingAddedLeavesTheReferencesUntouched() throws Exception {
		var project = project("Wizard");
		flow("ListOrders").setParent(project);
		assertEquals(List.of(), referenced(project));
		assertEquals(List.of(), project.getSequencesList());
	}

	@Test
	public void aFlowReadWithItsProjectLeavesTheReferencesToItsFiles() throws Exception {
		// the references of a project are read after its requestables: one added now would come twice
		var project = project("Loading");
		project.isImporting = true;
		project.add(flow("ListOrders"));
		assertEquals(List.of(), referenced(project));
	}

	@Test
	public void aProjectWithAFlowEngineKeepsTheReferenceOfItsEngine() throws Exception {
		var engine = new FlowEngine();
		var project = new Project() {
			private static final long serialVersionUID = 1L;

			@Override
			public FlowEngine getFlowEngine() {
				return engine;
			}
		};
		project.setName("OwnEngine");
		project.add(flow("ListOrders"));
		assertEquals(List.of(), referenced(project));
	}

	@Test
	public void theEngineProjectDoesNotReferenceItself() throws Exception {
		var project = project(FlowEngineBridge.ENGINE_PROJECT);
		project.add(flow("Engine"));
		assertEquals(List.of(), referenced(project));
	}
}
