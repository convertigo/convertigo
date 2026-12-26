/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.fail;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.log4j.Logger;
import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.SessionKey;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.admin.services.XmlService;
import com.twinsoft.convertigo.engine.util.PropertiesUtils;

/**
 * Instances sharing a workspace behind a round-robin balancer: changes made in a row, each on the next instance, are
 * all kept, although the other instances reload the configuration files only at their next poll.
 */
public class SharedWorkspaceConcurrentUpdatesTest {
	private Path workspace;
	private String previousUserWorkspacePath;
	private String previousConfigurationPath;
	private String previousProjectsPath;
	private Engine previousEngine;
	private AuthenticatedSessionManager previousAuthenticatedSessionManager;
	private Logger previousEngineLogger;
	private Logger previousAdminLogger;
	private Logger previousDatabaseObjectManagerLogger;

	@Before
	public void setUp() throws Exception {
		previousUserWorkspacePath = Engine.USER_WORKSPACE_PATH;
		previousConfigurationPath = Engine.CONFIGURATION_PATH;
		previousProjectsPath = Engine.PROJECTS_PATH;
		previousEngine = Engine.theApp;
		previousAuthenticatedSessionManager = Engine.authenticatedSessionManager;
		previousEngineLogger = Engine.logEngine;
		previousAdminLogger = Engine.logAdmin;
		previousDatabaseObjectManagerLogger = Engine.logDatabaseObjectManager;

		workspace = Files.createTempDirectory("convertigo-shared-workspace-test-");
		Engine.USER_WORKSPACE_PATH = workspace.toString();
		Engine.CONFIGURATION_PATH = Files.createDirectories(workspace.resolve("configuration")).toString();
		Engine.PROJECTS_PATH = Files.createDirectories(workspace.resolve("projects")).toString();
		Engine.logEngine = Engine.logAdmin = Engine.logDatabaseObjectManager = Logger.getLogger("shared-workspace-test");

		Files.writeString(workspace.resolve("configuration/engine.properties"),
				PropertyName.SESSION_SHARED_WORKSPACE_SYNC_ENABLED.getKey() + "=true\n");
		EnginePropertiesManager.unload();
		EnginePropertiesManager.loadProperties(false);
		Engine.theApp = new Engine();
		Engine.authenticatedSessionManager = new AuthenticatedSessionManager();
	}

	@After
	public void tearDown() throws Exception {
		EnginePropertiesManager.unload();
		Engine.USER_WORKSPACE_PATH = previousUserWorkspacePath;
		Engine.CONFIGURATION_PATH = previousConfigurationPath;
		Engine.PROJECTS_PATH = previousProjectsPath;
		Engine.theApp = previousEngine;
		Engine.authenticatedSessionManager = previousAuthenticatedSessionManager;
		Engine.logEngine = previousEngineLogger;
		Engine.logAdmin = previousAdminLogger;
		Engine.logDatabaseObjectManager = previousDatabaseObjectManagerLogger;
		try (var paths = Files.walk(workspace)) {
			for (var path : paths.sorted(Comparator.reverseOrder()).toList()) {
				try {
					Files.deleteIfExists(path);
				} catch (java.nio.file.FileSystemException e) {
					// Windows keeps the log, still open, and its folders
					if (!Engine.isWindows()) {
						throw e;
					}
					path.toFile().deleteOnExit();
				}
			}
		}
	}

	@Test
	public void rejectsAnInvalidAdminPasswordBeforeChangingTheUsername() throws Exception {
		var original = EnginePropertiesManager.getProperty(PropertyName.ADMIN_USERNAME);
		var configuration = workspace.resolve("configuration/engine.properties");
		var saved = Files.readString(configuration);
		var error = assertThrows(InvocationTargetException.class, () ->
				call(new com.twinsoft.convertigo.engine.admin.services.configuration.Update(), request(Map.of(), """
					<configuration>
					  <property key="ADMIN_USERNAME" value="new-admin"/>
					  <property key="ADMIN_PASSWORD" value="weak"/>
					</configuration>
					""")));
		assertTrue(error.getCause().getMessage().startsWith("Invalid password"));
		assertEquals(original, EnginePropertiesManager.getProperty(PropertyName.ADMIN_USERNAME));
		assertEquals(saved, Files.readString(configuration));
	}

	@Test
	public void symbolsChangedInARowOnTwoInstancesAreAllKept() throws Exception {
		var instances = List.of(symbolsInstance(), symbolsInstance());
		for (int i = 1; i <= 6; i++) {
			Engine.theApp.databaseObjectsManager = instances.get(i % 2);
			assertEquals("success", symbols("Add", Map.of("symbolName", "s" + i, "symbolValue", "v" + i)));
		}
		assertEquals(Set.of("s1", "s2", "s3", "s4", "s5", "s6"), symbolsInFile());

		// a symbol deleted on one instance is not written back by the other
		Engine.theApp.databaseObjectsManager = instances.get(0);
		assertEquals("success", symbols("Delete", Map.of("symbolName", "s1")));
		Engine.theApp.databaseObjectsManager = instances.get(1);
		assertEquals("success", symbols("Add", Map.of("symbolName", "s7", "symbolValue", "v7")));
		assertEquals(Set.of("s2", "s3", "s4", "s5", "s6", "s7"), symbolsInFile());

		// a secret symbol written by one instance stays ciphered and readable when the other writes the file
		Engine.theApp.databaseObjectsManager = instances.get(0);
		assertEquals("success", symbols("Add", Map.of("symbolName", "password.secret", "symbolValue", "pa55")));
		Engine.theApp.databaseObjectsManager = instances.get(1);
		assertEquals("success", symbols("Add", Map.of("symbolName", "s8", "symbolValue", "v8")));
		assertEquals("pa55", instances.get(1).symbolsGetValue("password.secret"));
		assertNotEquals("pa55", symbolsFile().getProperty("password.secret"));
		assertEquals("v8", symbolsFile().getProperty("s8"));
	}

	@Test
	public void usersAddedInARowOnTwoInstancesAreAllKept() throws Exception {
		var instances = List.of(new AuthenticatedSessionManager(), new AuthenticatedSessionManager());
		for (int i = 1; i <= 4; i++) {
			Engine.authenticatedSessionManager = instances.get(i % 2);
			var result = call(new com.twinsoft.convertigo.engine.admin.services.roles.Add(),
					request(Map.of("username", "u" + i, "password", "Passw0rd" + i), null));
			assertEquals("success", ((Element) result.getElementsByTagName("response").item(0)).getAttribute("state"));
		}
		assertEquals(Set.of("u1", "u2", "u3", "u4"), new AuthenticatedSessionManager().getUsers());
	}

	@Test
	public void usersImportedOnAnInstanceAreMergedWithThoseOfTheFile() throws Exception {
		new AuthenticatedSessionManager().setUser("u1", "Passw0rd1", Set.of(Role.WEB_ADMIN));

		// the import is received by an instance that has not read the file since the change
		var imported = new JSONObject();
		imported.put("u2", new JSONObject().put("password", "Passw0rd2").put("roles", new JSONArray().put(Role.WEB_ADMIN.name())));
		new AuthenticatedSessionManager().updateUsers(imported, "priority-server");
		assertEquals(Set.of("u1", "u2"), new AuthenticatedSessionManager().getUsers());

		imported = new JSONObject();
		imported.put("u3", new JSONObject().put("password", "Passw0rd3").put("roles", new JSONArray()));
		new AuthenticatedSessionManager().updateUsers(imported, "priority-import");
		assertEquals(Set.of("u1", "u2", "u3"), new AuthenticatedSessionManager().getUsers());

		imported = new JSONObject();
		imported.put("u4", new JSONObject().put("password", "Passw0rd4").put("roles", new JSONArray()));
		new AuthenticatedSessionManager().updateUsers(imported, "clear-import");
		assertEquals(Set.of("u4"), new AuthenticatedSessionManager().getUsers());
	}

	@Test
	public void propertiesSavedByAnotherInstanceAreKept() throws Exception {
		updateProperty(PropertyName.CONVERTIGO_MAX_CONTEXTS, "1101");

		// another instance saves its own change before this one reloads the file
		var file = new File(Engine.CONFIGURATION_PATH, "engine.properties");
		var saved = PropertiesUtils.load(file);
		saved.setProperty(PropertyName.DOCUMENT_THREADING_MAX_WORKER_THREADS.getKey(), "2202");
		PropertiesUtils.store(saved, file);

		updateProperty(PropertyName.CONVERTIGO_MAX_CONTEXTS, "1303");
		var stored = PropertiesUtils.load(file);
		assertEquals("1303", stored.getProperty(PropertyName.CONVERTIGO_MAX_CONTEXTS.getKey()));
		assertEquals("2202", stored.getProperty(PropertyName.DOCUMENT_THREADING_MAX_WORKER_THREADS.getKey()));
	}

	/**
	 * A file that is there and cannot be opened (access denied, too many open files...) is not a missing file: the
	 * change fails and nothing is lost. A directory stands here for such a file, whoever runs the test.
	 */
	@Test
	public void aChangeFailsWhenTheFileCannotBeOpened() throws Exception {
		var instance = symbolsInstance();
		Engine.theApp.databaseObjectsManager = instance;
		assertEquals("success", symbols("Add", Map.of("symbolName", "kept", "symbolValue", "v")));
		updateProperty(PropertyName.CONVERTIGO_MAX_CONTEXTS, "1101");

		var symbolsFile = Path.of(Engine.CONFIGURATION_PATH, "global_symbols.properties");
		var symbolsContent = replaceByDirectory(symbolsFile);
		assertEquals("error", symbols("Add", Map.of("symbolName", "other", "symbolValue", "v")));
		assertEquals("v", instance.symbolsGetValue("kept"));
		restore(symbolsFile, symbolsContent);
		assertEquals("success", symbols("Add", Map.of("symbolName", "other", "symbolValue", "v")));
		assertEquals(Set.of("kept", "other"), symbolsInFile());

		var propertiesFile = Path.of(Engine.CONFIGURATION_PATH, "engine.properties");
		var propertiesContent = replaceByDirectory(propertiesFile);
		try {
			updateProperty(PropertyName.CONVERTIGO_MAX_CONTEXTS, "1303");
			fail("The properties were changed without their file");
		} catch (InvocationTargetException expected) {
			// the change is refused
		}
		assertEquals("1101", EnginePropertiesManager.getProperty(PropertyName.CONVERTIGO_MAX_CONTEXTS));
		restore(propertiesFile, propertiesContent);
		updateProperty(PropertyName.CONVERTIGO_MAX_CONTEXTS, "1303");
		assertEquals("1303", PropertiesUtils.load(propertiesFile.toFile()).getProperty(PropertyName.CONVERTIGO_MAX_CONTEXTS.getKey()));
	}

	private static byte[] replaceByDirectory(Path file) throws Exception {
		var content = Files.readAllBytes(file);
		Files.delete(file);
		Files.createDirectory(file);
		return content;
	}

	private static void restore(Path file, byte[] content) throws Exception {
		Files.delete(file);
		Files.write(file, content);
	}

	private static DatabaseObjectsManager symbolsInstance() throws Exception {
		var instance = new DatabaseObjectsManager();
		instance.init();
		return instance;
	}

	private static String symbols(String service, Map<String, String> parameters) throws Exception {
		var instance = (XmlService) Class.forName("com.twinsoft.convertigo.engine.admin.services.global_symbols." + service)
				.getDeclaredConstructor().newInstance();
		var result = call(instance, request(parameters, null));
		return ((Element) result.getElementsByTagName("response").item(0)).getAttribute("state");
	}

	private static java.util.Properties symbolsFile() throws Exception {
		return PropertiesUtils.load(new File(Engine.CONFIGURATION_PATH, "global_symbols.properties"));
	}

	private static Set<String> symbolsInFile() throws Exception {
		return new TreeSet<>(symbolsFile().stringPropertyNames());
	}

	private static void updateProperty(PropertyName property, String value) throws Exception {
		var body = "<configuration><property key=\"" + property.name() + "\" value=\"" + value + "\"/></configuration>";
		call(new com.twinsoft.convertigo.engine.admin.services.configuration.Update(), request(Map.of(), body));
	}

	private static Document call(XmlService service, HttpServletRequest request) throws Exception {
		var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
		document.appendChild(document.createElement("admin"));
		Method getServiceResult = XmlService.class.getDeclaredMethod("getServiceResult", HttpServletRequest.class, Document.class);
		getServiceResult.setAccessible(true);
		getServiceResult.invoke(service, request, document);
		return document;
	}

	private static HttpServletRequest request(Map<String, String> parameters, String body) {
		var session = (HttpSession) Proxy.newProxyInstance(SharedWorkspaceConcurrentUpdatesTest.class.getClassLoader(),
				new Class<?>[] { HttpSession.class }, (proxy, method, args) -> switch (method.getName()) {
					case "getAttribute" -> SessionKey.ADMIN_ROLES.toString().equals(args[0]) ? new Role[] { Role.WEB_ADMIN } : null;
					case "getId" -> "shared-workspace-test";
					case "hashCode" -> System.identityHashCode(proxy);
					case "equals" -> proxy == args[0];
					default -> null;
				});
		return (HttpServletRequest) Proxy.newProxyInstance(SharedWorkspaceConcurrentUpdatesTest.class.getClassLoader(),
				new Class<?>[] { HttpServletRequest.class }, (proxy, method, args) -> switch (method.getName()) {
					case "getParameter" -> parameters.get(args[0]);
					case "getSession" -> session;
					case "getInputStream" -> inputStream(body);
					case "hashCode" -> System.identityHashCode(proxy);
					case "equals" -> proxy == args[0];
					default -> null;
				});
	}

	private static ServletInputStream inputStream(String body) {
		var input = new ByteArrayInputStream(body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8));
		return new ServletInputStream() {
			@Override
			public int read() {
				return input.read();
			}

			@Override
			public boolean isFinished() {
				return input.available() == 0;
			}

			@Override
			public boolean isReady() {
				return true;
			}

			@Override
			public void setReadListener(ReadListener readListener) {
			}
		};
	}
}
