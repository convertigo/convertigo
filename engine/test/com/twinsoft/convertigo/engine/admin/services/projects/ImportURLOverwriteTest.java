/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation; either version 3 of the License, or
 * (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.admin.services.projects;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.log4j.Logger;
import org.eclipse.jgit.api.Git;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.sun.net.httpserver.HttpServer;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.MigrationManager;
import com.twinsoft.convertigo.engine.ReferencedProjectManager;
import com.twinsoft.convertigo.engine.SchemaManager;
import com.twinsoft.convertigo.engine.util.HttpUtils;
import com.twinsoft.convertigo.engine.util.XMLUtils;

import jakarta.servlet.http.HttpServletRequest;

/** An import told not to overwrite leaves the project of the workspace as it is, and tells it exists. */
public class ImportURLOverwriteTest {
	@Rule public TemporaryFolder folder = new TemporaryFolder();
	private String previousProjects;
	private Engine previousApp;
	private boolean previousCli;
	private boolean previousMigrated;
	private HttpServer server;
	private String origin;
	private Path projects;

	@Before public void setup() throws Exception {
		previousProjects = Engine.PROJECTS_PATH;
		previousApp = Engine.theApp;
		// the projects of the workspace are loaded, without the workspace of an engine
		previousMigrated = flag(MigrationManager.class, "jobsAdded", true);
		previousCli = flag(Engine.class, "bCliMode", true);
		Engine.logEngine = Engine.logBeans = Engine.logDatabaseObjectManager = Engine.logAdmin = Logger.getLogger("import-url-test");
		EnginePropertiesManager.initProperties();
		Engine.theApp = new Engine();
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager();
		Engine.theApp.referencedProjectManager = new ReferencedProjectManager();
		Engine.theApp.schemaManager = new SchemaManager();
		Engine.theApp.httpClient4 = HttpUtils.makeHttpClient(false);
		projects = folder.newFolder("projects").toPath();
		Engine.PROJECTS_PATH = projects.toString();
		Engine.theApp.databaseObjectsManager.init();
		EnginePropertiesManager.setProperty(PropertyName.GIT_CONTAINER, folder.newFolder("repositories").getAbsolutePath());

		var bytes = new ByteArrayOutputStream();
		try (var zip = new ZipOutputStream(bytes)) {
			zip.putNextEntry(new ZipEntry("Demo/c8oProject.yaml"));
			zip.write(yaml("Demo", "downloaded").getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
		}
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.createContext("/", exchange -> {
			exchange.sendResponseHeaders(200, bytes.size());
			try (var out = exchange.getResponseBody()) {
				bytes.writeTo(out);
			}
		});
		server.start();
		origin = "http://127.0.0.1:" + server.getAddress().getPort();
	}

	@After public void restore() throws Exception {
		server.stop(0);
		Engine.PROJECTS_PATH = previousProjects;
		Engine.theApp = previousApp;
		flag(Engine.class, "bCliMode", previousCli);
		flag(MigrationManager.class, "jobsAdded", previousMigrated);
	}

	private static boolean flag(Class<?> type, String name, boolean value) throws Exception {
		var field = type.getDeclaredField(name);
		field.setAccessible(true);
		var previous = field.getBoolean(null);
		field.setBoolean(null, value);
		return previous;
	}

	@Test public void anArchiveNeverReplacesAProjectWithoutBeingTold() throws Exception {
		// the name of the file is not the one of its project
		var url = origin + "/demo-8.5.0.car";
		assertTrue(run(url, "false").contains("<success>"));
		var file = projects.resolve("Demo/c8oProject.yaml");
		Files.writeString(file, yaml("Demo", "changed here"));

		assertTrue(run(url, "false").contains("<exists>Demo</exists>"));
		assertTrue(run("Demo=" + url, "false").contains("<exists>Demo</exists>"));
		assertTrue(Files.readString(file).contains("changed here"));

		assertTrue(run(url, "true").contains("<success>"));
		assertTrue(Files.readString(file).contains("downloaded"));
	}

	@Test public void theOtherClientsStillReplaceTheProject() throws Exception {
		var url = origin + "/demo-8.5.0.car";
		run(url, null);
		var file = projects.resolve("Demo/c8oProject.yaml");
		Files.writeString(file, yaml("Demo", "changed here"));
		assertTrue(run(url, null).contains("<success>"));
		assertTrue(Files.readString(file).contains("downloaded"));
	}

	@Test public void aNewProjectOfAClonedRepositoryLeavesTheChangesOfTheOthers() throws Exception {
		var remote = folder.newFolder("origin", "shared.git").toPath();
		try (var git = Git.init().setDirectory(remote.toFile()).call()) {
			var config = git.getRepository().getConfig();
			config.setBoolean("commit", null, "gpgsign", false);
			config.setString("user", null, "name", "A developer");
			config.setString("user", null, "email", "developer@example.com");
			config.save();
			for (var name : new String[] { "First", "Second" }) {
				Files.createDirectories(remote.resolve(name));
				Files.writeString(remote.resolve(name).resolve("c8oProject.yaml"), yaml(name, "committed"));
			}
			git.add().addFilepattern(".").call();
			git.commit().setMessage("Initial commit").call();
		}
		var url = "=" + remote.toString().replace('\\', '/') + ":path=";
		assertTrue(run("First" + url + "First", "false").contains("<success>"));
		var first = folder.getRoot().toPath().resolve("repositories/shared/First/c8oProject.yaml");
		Files.writeString(first, yaml("First", "changed here"));

		assertTrue(run("First" + url + "First", "false").contains("<exists>First</exists>"));
		assertTrue(run("Second" + url + "Second", "false").contains("<success>"));
		assertTrue(Files.readString(first).contains("changed here"));
	}

	private static String yaml(String name, String comment) {
		return "↑convertigo: 8.4.0.m006\n↓" + name + " [core.Project]: \n  comment: " + comment + "\n";
	}

	private static String run(String url, String overwrite) throws Exception {
		var parameters = new HashMap<String, String>();
		parameters.put("url", url);
		parameters.put("overwrite", overwrite);
		var request = (HttpServletRequest) Proxy.newProxyInstance(HttpServletRequest.class.getClassLoader(), new Class<?>[] { HttpServletRequest.class },
				(proxy, method, args) -> "getParameter".equals(method.getName()) ? parameters.get(args[0]) : null);
		var document = XMLUtils.getDefaultDocumentBuilder().newDocument();
		document.appendChild(document.createElement("admin"));
		new ImportURL().getServiceResult(request, document);
		return XMLUtils.prettyPrintDOM(document);
	}
}
