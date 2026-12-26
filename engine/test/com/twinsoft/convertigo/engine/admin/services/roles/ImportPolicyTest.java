/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.admin.services.roles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;

import org.apache.commons.fileupload.FileItem;
import org.apache.commons.fileupload.disk.DiskFileItemFactory;
import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.util.XMLUtils;

/** The import of users keeps the accounts of the server when the request has no policy. */
public class ImportPolicyTest {
	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private String previousConfiguration;
	private AuthenticatedSessionManager previousManager;
	private Logger previousEngineLog;
	private Logger previousAdminLog;
	private AuthenticatedSessionManager manager;

	@Before
	public void setUp() throws Exception {
		previousConfiguration = Engine.CONFIGURATION_PATH;
		previousManager = Engine.authenticatedSessionManager;
		previousEngineLog = Engine.logEngine;
		previousAdminLog = Engine.logAdmin;
		Engine.logEngine = Engine.logAdmin = Logger.getLogger("roles-import-test");
		EnginePropertiesManager.initProperties();
		Engine.CONFIGURATION_PATH = folder.getRoot().getAbsolutePath();
		Engine.authenticatedSessionManager = manager = new AuthenticatedSessionManager();
		manager.setUser("both", "server", Set.of(Role.WEB_ADMIN));
		manager.setUser("server", "server", Set.of(Role.WEB_ADMIN));
	}

	@After
	public void tearDown() {
		Engine.CONFIGURATION_PATH = previousConfiguration;
		Engine.authenticatedSessionManager = previousManager;
		Engine.logEngine = previousEngineLog;
		Engine.logAdmin = previousAdminLog;
	}

	@Test
	public void withoutPolicyTheAccountsOfTheServerAreKept() throws Exception {
		upload(Map.of());
		assertUsers("server", "both", "file", "server");
	}

	@Test
	public void theRequestedPolicyIsApplied() throws Exception {
		upload(Map.of("action-import", "on", "priority", "priority-server"));
		assertUsers("server", "both", "file", "server");
		upload(Map.of("action-import", "on", "priority", "priority-import"));
		assertUsers("file", "both", "file", "server");
		upload(Map.of("action-import", "clear-import"));
		assertUsers("file", "both", "file");
	}

	@Test
	public void anUnknownPolicyChangesNothing() throws Exception {
		assertThrows(EngineException.class, () -> upload(Map.of("action-import", "other")));
		assertUsers("server", "both", "server");
	}

	@Test
	public void onlyTheActionCanRemoveTheAccountsOfTheServer() throws Exception {
		for (var priority : List.of("clear-import", "priority-import", "other")) {
			upload(Map.of("priority", priority));
			assertUsers("server", "both", "file", "server");
		}
	}

	@Test
	public void aMergeHasOnlyTwoPriorities() throws Exception {
		for (var priority : List.of("clear-import", "other", "")) {
			assertThrows(EngineException.class, () -> upload(Map.of("action-import", "on", "priority", priority)));
			assertUsers("server", "both", "server");
		}
		upload(Map.of("action-import", "on"));
		assertUsers("server", "both", "file", "server");
	}

	private void assertUsers(String passwordOfBoth, String... names) throws Exception {
		assertEquals(Set.of(names), manager.getUsers());
		assertEquals(passwordOfBoth, manager.getPassword("both"));
	}

	private void upload(Map<String, String> parameters) throws Exception {
		FileItem item = new DiskFileItemFactory().createItem("userfile", "application/json", false, "users.json");
		try (var out = item.getOutputStream()) {
			out.write("""
					{"both": {"password": "file", "roles": ["WEB_ADMIN"]},
					 "file": {"password": "file", "roles": ["WEB_ADMIN"]}}
					""".getBytes(StandardCharsets.UTF_8));
		}
		var request = (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { HttpServletRequest.class },
				(proxy, method, args) -> method.getName().equals("getParameter") ? parameters.get(args[0]) : null);
		var document = XMLUtils.getDefaultDocumentBuilder().newDocument();
		document.appendChild(document.createElement("admin"));
		new Import().doUpload(request, document, item);
	}
}
