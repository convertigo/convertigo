/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.flow;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.log4j.Logger;
import org.codehaus.jettison.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.enums.SessionAttribute;
import com.twinsoft.convertigo.engine.sessions.RequestScopedHttpSession;

import jakarta.servlet.http.HttpSession;

/**
 * The run of a script-based requestable learns the schema of its result only for a developer: in the session
 * logged in to the administration of an engine whose web Studio edits the projects (the Studio, or a server with
 * its web Studio enabled), with a role that changes the content of a project. A session that only views the
 * projects, the sessions of the applications, and every session of a server without the web Studio learn nothing.
 */
public class FlowResultSchemaLearningTest {
	private AuthenticatedSessionManager previousSessionManager;
	private Logger previousAdminLog;
	private boolean previousStudioMode;

	@Before
	public void installSessionManager() throws Exception {
		previousSessionManager = Engine.authenticatedSessionManager;
		previousAdminLog = Engine.logAdmin;
		previousStudioMode = Engine.isStudioMode();
		Engine.authenticatedSessionManager = new AuthenticatedSessionManager();
		Engine.logAdmin = Logger.getLogger("flow-result-schema-learning-test");
		// the default configuration: a server without the web Studio
		EnginePropertiesManager.initProperties();
	}

	@After
	public void restoreSessionManager() throws Exception {
		EnginePropertiesManager.initProperties();
		studioMode(previousStudioMode);
		Engine.logAdmin = previousAdminLog;
		Engine.authenticatedSessionManager = previousSessionManager;
	}

	@Test
	public void theStudioLearnsFromTheRunsOfALoggedInDeveloper() throws Exception {
		studioMode(true);
		assertTrue("the run of the administrator learned nothing", FlowEngineBridge.learnsResultSchema(administrator()));
		assertTrue("the run of a user who configures the content of the projects learned nothing",
				FlowEngineBridge.learnsResultSchema(loggedIn(Role.PROJECT_DBO_CONFIG, Role.AUTHENTICATED)));
	}

	@Test
	public void theStudioLearnsNothingFromAUserWhoOnlyViewsTheProjects() throws Exception {
		studioMode(true);
		// the users the administration creates log in with their roles and AUTHENTICATED; learning writes in the folder of
		// the project, which they may not change
		assertFalse("the run of a user who views the projects learned",
				FlowEngineBridge.learnsResultSchema(loggedIn(Role.PROJECTS_VIEW, Role.PROJECT_DBO_VIEW, Role.AUTHENTICATED)));
		assertFalse("the run of a user who configures the projects part, not their content, learned",
				FlowEngineBridge.learnsResultSchema(loggedIn(Role.PROJECTS_CONFIG, Role.AUTHENTICATED)));
		assertFalse("the run of a user who tests the requestables learned",
				FlowEngineBridge.learnsResultSchema(loggedIn(AuthenticatedSessionManager.toRoles(Role.TEST_PLATFORM_PRIVATE, Role.AUTHENTICATED))));
	}

	@Test
	public void theStudioLearnsNothingFromASessionNotLoggedInToTheAdministration() throws Exception {
		studioMode(true);
		assertFalse("a run without session learned", FlowEngineBridge.learnsResultSchema(null));
		assertFalse("a session without role learned", FlowEngineBridge.learnsResultSchema(session()));
		// the user of an application is authenticated by its project, not by the administration
		var endUser = session();
		SessionAttribute.authenticatedUser.set(endUser, "end-user");
		assertFalse("the session of an application user learned", FlowEngineBridge.learnsResultSchema(endUser));
		// the anonymous access to the dashboard and the trial give roles without a login
		assertFalse(FlowEngineBridge.learnsResultSchema(loggedIn(Role.TEST_PLATFORM)));
		assertFalse(FlowEngineBridge.learnsResultSchema(loggedIn(Role.TRIAL)));
	}

	@Test
	public void aServerWithItsWebStudioLearnsFromTheRunsOfALoggedInDeveloper() throws Exception {
		studioMode(false);
		EnginePropertiesManager.setProperty(PropertyName.WEB_STUDIO, "enabled");
		assertTrue(Engine.isEngineMode());
		assertTrue("the run of the administrator learned nothing", FlowEngineBridge.learnsResultSchema(administrator()));
		// the sessions of the applications learn nothing, as on every server
		assertFalse("a session without role learned", FlowEngineBridge.learnsResultSchema(session()));
		var endUser = session();
		SessionAttribute.authenticatedUser.set(endUser, "end-user");
		assertFalse("the session of an application user learned", FlowEngineBridge.learnsResultSchema(endUser));
		assertFalse(FlowEngineBridge.learnsResultSchema(loggedIn(Role.TEST_PLATFORM)));
	}

	@Test
	public void aServerWithoutTheWebStudioNeverLearns() throws Exception {
		studioMode(false);
		assertTrue(Engine.isEngineMode());
		assertFalse(Engine.isWebStudioAllowed());
		assertFalse("the run of the administrator learned on a server", FlowEngineBridge.learnsResultSchema(administrator()));
		assertFalse(FlowEngineBridge.learnsResultSchema(session()));
		// no session manager is read on a server without the web Studio
		Engine.authenticatedSessionManager = null;
		assertFalse(FlowEngineBridge.learnsResultSchema(session()));
	}

	/** A real run through the library: the schema file of the result is written for the developer only. */
	@Test
	public void aRunWritesTheSchemaOfItsResultOnlyForADeveloper() throws Exception {
		var fixture = new ChildInvocationTest();
		fixture.setup();
		try {
			// skipped without the library (FLOW_ENGINE_RESOURCE_ROOT)
			fixture.provider();
			var schema = fixture.directory.resolve("_flow/schemas/Root/result.out.schema.json");
			var source = "function Root(){return {orders:[{id:'A-1',customer:'Ada',amount:12.5}],total:12.5,count:1};}";

			// the Studio, from a session that is not logged in to the administration
			studioMode(true);
			assertEquals(Boolean.TRUE, fixture.execute(source).get("ok"));
			assertFalse("a session that is not logged in wrote the schema", Files.exists(schema));

			// the Studio, from a session logged in to the administration that only views the projects
			Engine.authenticatedSessionManager.addAuthenticatedSession(fixture.parent.httpSession,
					new Role[] { Role.PROJECTS_VIEW, Role.PROJECT_DBO_VIEW, Role.AUTHENTICATED });
			assertEquals(Boolean.TRUE, fixture.execute(source).get("ok"));
			assertFalse("a session that only views the projects wrote the schema", Files.exists(schema));

			// a server without the web Studio, even for its administrator
			studioMode(false);
			Engine.authenticatedSessionManager.addAuthenticatedSession(fixture.parent.httpSession,
					AuthenticatedSessionManager.toRoles(Role.WEB_ADMIN, Role.TEST_PLATFORM, Role.AUTHENTICATED));
			assertEquals(Boolean.TRUE, fixture.execute(source).get("ok"));
			assertFalse("a server without the web Studio wrote the schema", Files.exists(schema));

			// the developer: the same session, where the web Studio edits the projects
			studioMode(true);
			assertEquals(Boolean.TRUE, fixture.execute(source).get("ok"));
			assertTrue("the run of the developer wrote no schema", Files.isRegularFile(schema));
			var learned = new JSONObject(Files.readString(schema));
			var order = learned.getJSONObject("properties").getJSONObject("orders").getJSONObject("items").getJSONObject("properties");
			assertEquals(learned.toString(), "string", order.getJSONObject("customer").getString("type"));
			assertEquals(learned.toString(), "number", order.getJSONObject("amount").getString("type"));
			assertEquals(learned.toString(), "integer", learned.getJSONObject("properties").getJSONObject("count").getString("type"));

			// what the Studio shows as the output schema of the requestable: the learned one, said as learned
			var shown = new AtomicReference<JSONObject>();
			fixture.root(60, owner -> {
				owner.setFlowSource(source);
				shown.set(FlowStudioSupport.outputSchema(owner));
			});
			assertTrue(shown.get().toString(), shown.get().getJSONObject("sources").getJSONObject("learned").getBoolean("available"));
			assertEquals(shown.get().toString(), "number", shown.get().getJSONObject("schema").getJSONObject("properties")
					.getJSONObject("orders").getJSONObject("items").getJSONObject("properties").getJSONObject("amount").getString("type"));
		} finally {
			fixture.cleanup();
		}
	}

	private static void studioMode(boolean studio) throws Exception {
		var mode = Engine.class.getDeclaredField("bStudioMode");
		mode.setAccessible(true);
		mode.setBoolean(null, studio);
	}

	private static HttpSession session() {
		return new RequestScopedHttpSession(null);
	}

	/** A session with the roles the administration gives at login, or without a login. */
	private static HttpSession loggedIn(Role... roles) {
		var session = session();
		Engine.authenticatedSessionManager.addAuthenticatedSession(session, roles);
		return session;
	}

	/** The session of the administrator, with the roles its login gives. */
	private static HttpSession administrator() {
		return loggedIn(AuthenticatedSessionManager.toRoles(Role.WEB_ADMIN, Role.TEST_PLATFORM, Role.AUTHENTICATED));
	}
}
