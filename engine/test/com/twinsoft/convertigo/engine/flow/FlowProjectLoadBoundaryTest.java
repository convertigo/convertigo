package com.twinsoft.convertigo.engine.flow;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;

public class FlowProjectLoadBoundaryTest {
	@Rule public TemporaryFolder folder = new TemporaryFolder();
	private org.apache.log4j.Logger savedBeansLogger;
	private org.apache.log4j.Logger savedEngineLogger;
	private org.apache.log4j.Logger savedDatabaseObjectsLogger;
	private Engine savedEngine;
	private String savedProjectsPath;
	private final Map<String, File> descriptors = new HashMap<>();
	private final DatabaseObjectsManager manager = new DatabaseObjectsManager() {
		@Override public Object getCompiledValue(Object value) { return value; }
		@Override public StudioProjects getStudioProjects() {
			return new StudioProjects() {
				@Override public File getProject(String name) { return descriptors.get(name); }
				@Override public Map<String, File> getProjects(boolean openable) { return Map.copyOf(descriptors); }
				@Override public void reloadProject(String name) { fail("No reload during preflight"); }
				@Override public void renameProject(String oldName, String newName) { fail("No rename during preflight"); }
			};
		}
		@Override public Project getOriginalProjectByName(String name, boolean openable) {
			throw new AssertionError("No recursive project import during preflight: " + name);
		}
	};

	@Before public void initializeEngine() {
		savedBeansLogger = Engine.logBeans;
		Engine.logBeans = org.apache.log4j.Logger.getLogger(getClass());
		savedEngineLogger = Engine.logEngine;
		Engine.logEngine = Engine.logBeans;
		savedDatabaseObjectsLogger = Engine.logDatabaseObjectManager;
		Engine.logDatabaseObjectManager = Engine.logBeans;
		savedEngine = Engine.theApp;
		savedProjectsPath = Engine.PROJECTS_PATH;
		Engine.theApp = new Engine();
		Engine.theApp.databaseObjectsManager = manager;
	}

	@After public void restoreEngine() {
		Engine.logBeans = savedBeansLogger;
		Engine.logEngine = savedEngineLogger;
		Engine.logDatabaseObjectManager = savedDatabaseObjectsLogger;
		Engine.theApp = savedEngine;
		Engine.PROJECTS_PATH = savedProjectsPath;
	}

	@Test public void canonicalSourcesAreAdmittedWithoutMigrationReceiptOrStartupHost() throws Exception {
		var descriptor = project("Canonical");
		write(descriptor, "_flow/flows/Test.flow.js", "export default {};\n");

		FlowProjectLoadBoundary.beforeImport(descriptor, manager);
		FlowProjectLoadBoundary.checkLocalAdmission(descriptor.getParentFile().toPath(), FlowSourceLayout.FLOW);
		assertEquals("Canonical", DatabaseObjectsManager.getProjectName(descriptor));
	}

	@Test public void pendingAndSourceLessFlowProjectsRemainBlocked() throws Exception {
		var pending = project("Pending");
		write(pending, FlowProjectLoadBoundary.PENDING_FILE, "pending");
		expectCode("FLOW_PROJECT_RECOVERY_REQUIRED", () -> FlowProjectLoadBoundary.beforeImport(pending, manager));

		var sourceLess = project("SourceLess");
		expectCode("FLOW_PROJECT_SOURCE_REQUIRED", () -> FlowProjectLoadBoundary.beforeImport(sourceLess, manager));
	}

	@Test public void unsafeMarkersAndDanglingCanonicalRootsAreNotTreatedAsAbsent() throws Exception {
		var descriptor = project("Unsafe");
		var root = descriptor.toPath().getParent();
		Files.createSymbolicLink(root.resolve("_private"), Path.of("missing"));
		expectCode("FLOW_PROJECT_UNSAFE_PATH", () -> FlowProjectLoadBoundary.beforeImport(descriptor, manager));
		Files.delete(root.resolve("_private"));
		Files.createSymbolicLink(root.resolve("_flow"), Path.of("missing"));
		expectCode("FLOW_PROJECT_UNSAFE_PATH", () -> FlowProjectLoadBoundary.beforeImport(descriptor, manager));
	}

	@Test public void pendingReferencesBlockTheirParentsBeforeProjectLoading() throws Exception {
		var dependency = project("Dependency");
		var parent = project("Parent", "Dependency");
		write(parent, "_flow/flows/Parent.flow.js", "canonical");
		write(dependency, FlowProjectLoadBoundary.PENDING_FILE, "pending");

		expectCode("FLOW_PROJECT_RECOVERY_REQUIRED", () -> FlowProjectLoadBoundary.beforeImport(parent, manager));
	}

	@Test public void registeredProjectRootLinksResolveButSourceRootLinksAreRefused() throws Exception {
		var descriptor = project("Linked");
		write(descriptor, "_flow/flows/Test.flow.js", "canonical");
		var alias = folder.getRoot().toPath().resolve("registered-link");
		Files.createSymbolicLink(alias, descriptor.getParentFile().toPath());
		FlowProjectLoadBoundary.beforeImport(alias.resolve("c8oProject.yaml").toFile(), manager);
		Files.delete(descriptor.toPath().getParent().resolve("_flow/flows/Test.flow.js"));
		Files.delete(descriptor.toPath().getParent().resolve("_flow/flows"));
		Files.delete(descriptor.toPath().getParent().resolve("_flow"));
		Files.createSymbolicLink(descriptor.toPath().getParent().resolve("_flow"), Path.of("missing"));
		expectCode("FLOW_PROJECT_UNSAFE_PATH", () -> FlowProjectLoadBoundary.beforeImport(descriptor, manager));
	}

	@Test public void ordinaryProjectsRemainLoadableWithoutMigrationTooling() throws Exception {
		var ordinary = project("Ordinary");

		FlowProjectLoadBoundary.beforeImport(ordinary, manager);
	}

	@Test public void anUnreadableProjectTellsWhy() throws Exception {
		var duplicate = descriptor("Duplicate", "convertigo: 8.5.0.m006\nDuplicate [core.Project]:\n  comment: one\n  comment: two\n");
		var truncated = descriptor("Truncated", "convertigo: 8.5.0.m006\nTruncated [core.Project]:\n  comment: \"cut");

		var error = assertThrows(EngineException.class, () -> FlowProjectLoadBoundary.beforeImport(duplicate, manager));
		assertEquals("Unable to read the project \"Duplicate\": Cannot read standard YAML c8oProject.yaml: Duplicate mapping key at line 4, column 12",
				error.getMessage());
		error = assertThrows(EngineException.class, () -> FlowProjectLoadBoundary.beforeImport(truncated, manager));
		assertTrue(error.getMessage(), error.getMessage()
				.startsWith("Unable to read the project \"Truncated\": Invalid standard YAML in c8oProject.yaml at line "));
	}

	@Test public void anInvalidLineOfALegacyProjectIsToldByItsNumberOnly() throws Exception {
		var broken = descriptor("Broken", "↑convertigo: 8.4.0.m006\n↓Broken [core.Project]: \n  comment: |\n    first\n  s3cr3t value\n");

		var error = assertThrows(EngineException.class, () -> FlowProjectLoadBoundary.beforeImport(broken, manager));
		assertEquals("Unable to read the project \"Broken\": Invalid line 5 in c8oProject.yaml", error.getMessage());

		var sub = descriptor("Sub", "↑convertigo: 8.4.0.m006\n↓Sub [core.Project]: \n  ↓sequence [sequences.GenericSequence]: 🗏 sequences/sequence.yaml\n");
		write(sub, "_c8oProject/sequences/sequence.yaml", "comment: one\ns3cr3t value\n");
		error = assertThrows(EngineException.class, () -> FlowProjectLoadBoundary.beforeImport(sub, manager));
		assertEquals("Unable to read the project \"Sub\": Invalid line 2 in sequences/sequence.yaml", error.getMessage());
	}

	@Test public void aLegacyProjectWithAnInvalidByteStillLoads() throws Exception {
		var latin = descriptor("Latin", "↑convertigo: 8.4.0.m006\n↓Latin [core.Project]: \n  comment: caf");
		Files.write(latin.toPath(), new byte[] { (byte) 0xe9, '\n' }, java.nio.file.StandardOpenOption.APPEND);

		FlowProjectLoadBoundary.beforeImport(latin, manager);
		assertEquals("Latin", DatabaseObjectsManager.getProjectName(latin));
	}

	@Test public void anUnreadableReferenceDoesNotPreventAProjectFromLoading() throws Exception {
		descriptor("Broken", "convertigo: 8.5.0.m006\nBroken [core.Project]:\n  comment: one\n  comment: two\n");

		FlowProjectLoadBoundary.beforeImport(project("Ordinary", "Broken"), manager);
	}

	@Test public void anOrdinaryProjectMayKeepItsPrivateFolderBehindALink() throws Exception {
		var ordinary = project("Ordinary");
		var elsewhere = folder.newFolder("elsewhere").toPath();
		var link = ordinary.toPath().getParent().resolve("_private");
		Files.createSymbolicLink(link, elsewhere);
		FlowProjectLoadBoundary.beforeImport(ordinary, manager);

		write(ordinary, FlowProjectLoadBoundary.PENDING_FILE, "pending");
		expectCode("FLOW_PROJECT_RECOVERY_REQUIRED", () -> FlowProjectLoadBoundary.beforeImport(ordinary, manager));

		Files.delete(link);
		Files.createSymbolicLink(link, Path.of("missing"));
		FlowProjectLoadBoundary.beforeImport(ordinary, manager);
	}

	private File descriptor(String name, String yaml) throws Exception {
		var descriptor = folder.newFolder(name).toPath().resolve("c8oProject.yaml");
		Files.writeString(descriptor, yaml);
		descriptors.put(name, descriptor.toFile());
		return descriptor.toFile();
	}

	private File project(String name, String... references) throws Exception {
		var root = folder.newFolder(name).toPath();
		var text = new StringBuilder("↑convertigo: 8.5.0.m006\n↓" + name + " [core.Project]: \n");
		for (var index = 0; index < references.length; index++) {
			text.append("  ↓ref").append(index).append(" [references.ProjectSchemaReference]: \n    projectName: ")
					.append(references[index]).append('\n');
		}
		if (!name.equals("Ordinary")) text.append("  ↓engine [flow.FlowEngine]: \n");
		var descriptor = root.resolve("c8oProject.yaml");
		Files.writeString(descriptor, text);
		descriptors.put(name, descriptor.toFile());
		return descriptor.toFile();
	}

	private void write(File project, String relative, String content) throws Exception {
		var path = project.toPath().getParent().resolve(relative);
		Files.createDirectories(path.getParent());
		Files.writeString(path, content);
	}

	private void expectCode(String code, org.junit.function.ThrowingRunnable operation) {
		var error = assertThrows(EngineException.class, operation);
		assertTrue(error.toString(), error.getMessage().startsWith(code));
	}
}
