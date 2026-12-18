/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.beans.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.apache.log4j.Logger;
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
 * The HTTP session that runs a requestable takes the session timeout of the front project. Where the web
 * Studio edits the projects (the Studio, or a server with its web Studio enabled), the session of a developer
 * logged in to the administration also runs the requestables they test: its delay is never lowered. A server
 * without the web Studio applies the delay of the front project to every session, as it always did.
 */
public class RequestableSessionTimeoutTest {
	/** The HTTP session timeout of a new project, in seconds. */
	private static final int PROJECT_TIMEOUT = 60;
	/** The delay the servlet container gives a session, in seconds. */
	private static final int CONTAINER_TIMEOUT = 1800;

	private AuthenticatedSessionManager previousSessionManager;
	private Logger previousAdminLog;
	private boolean previousStudioMode;

	@Before
	public void installSessionManager() throws Exception {
		previousSessionManager = Engine.authenticatedSessionManager;
		previousAdminLog = Engine.logAdmin;
		previousStudioMode = Engine.isStudioMode();
		Engine.authenticatedSessionManager = new AuthenticatedSessionManager();
		Engine.logAdmin = Logger.getLogger("requestable-session-timeout-test");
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
	public void theStudioKeepsTheLongerDelayOfALoggedInDeveloper() throws Exception {
		studioMode(true);
		assertTrue("the session of the administrator was lowered to the delay of the project",
				RequestableObject.keepsHttpSessionTimeout(administrator(CONTAINER_TIMEOUT), PROJECT_TIMEOUT));
		assertTrue("the session of a user with roles was lowered to the delay of the project",
				RequestableObject.keepsHttpSessionTimeout(
						loggedIn(CONTAINER_TIMEOUT, Role.PROJECTS_VIEW, Role.AUTHENTICATED), PROJECT_TIMEOUT));
		// zero or negative: the session never ends
		assertTrue(RequestableObject.keepsHttpSessionTimeout(administrator(0), PROJECT_TIMEOUT));
		assertTrue(RequestableObject.keepsHttpSessionTimeout(administrator(-1), PROJECT_TIMEOUT));
	}

	@Test
	public void theStudioStillGivesALongerDelayOfTheProjectToItsDeveloper() throws Exception {
		studioMode(true);
		assertFalse(RequestableObject.keepsHttpSessionTimeout(administrator(PROJECT_TIMEOUT / 2), PROJECT_TIMEOUT));
		assertFalse(RequestableObject.keepsHttpSessionTimeout(administrator(PROJECT_TIMEOUT), PROJECT_TIMEOUT));
		assertFalse(RequestableObject.keepsHttpSessionTimeout(administrator(CONTAINER_TIMEOUT), 2 * CONTAINER_TIMEOUT));
	}

	@Test
	public void theStudioGivesTheDelayOfTheProjectToASessionNotLoggedInToTheAdministration() throws Exception {
		studioMode(true);
		assertFalse("a session without role kept its delay",
				RequestableObject.keepsHttpSessionTimeout(session(CONTAINER_TIMEOUT), PROJECT_TIMEOUT));
		// the user of an application is authenticated by its project, not by the administration
		var endUser = session(CONTAINER_TIMEOUT);
		SessionAttribute.authenticatedUser.set(endUser, "end-user");
		assertFalse("the session of an application user kept its delay",
				RequestableObject.keepsHttpSessionTimeout(endUser, PROJECT_TIMEOUT));
		// the anonymous access to the dashboard and the trial give roles without a login
		assertFalse(RequestableObject.keepsHttpSessionTimeout(
				loggedIn(CONTAINER_TIMEOUT, Role.TEST_PLATFORM), PROJECT_TIMEOUT));
		assertFalse(RequestableObject.keepsHttpSessionTimeout(loggedIn(CONTAINER_TIMEOUT, Role.TRIAL), PROJECT_TIMEOUT));
	}

	@Test
	public void aServerWithItsWebStudioKeepsTheLongerDelayOfALoggedInDeveloper() throws Exception {
		studioMode(false);
		EnginePropertiesManager.setProperty(PropertyName.WEB_STUDIO, "enabled");
		assertTrue(Engine.isEngineMode());
		assertTrue("the session of the administrator was lowered to the delay of the project",
				RequestableObject.keepsHttpSessionTimeout(administrator(CONTAINER_TIMEOUT), PROJECT_TIMEOUT));
		assertTrue(RequestableObject.keepsHttpSessionTimeout(administrator(-1), PROJECT_TIMEOUT));
		// a longer delay of the project still applies
		assertFalse(RequestableObject.keepsHttpSessionTimeout(administrator(CONTAINER_TIMEOUT), 2 * CONTAINER_TIMEOUT));
		// the sessions of the applications take the delay of their project, as on every server
		assertFalse("a session without role kept its delay",
				RequestableObject.keepsHttpSessionTimeout(session(CONTAINER_TIMEOUT), PROJECT_TIMEOUT));
		var endUser = session(CONTAINER_TIMEOUT);
		SessionAttribute.authenticatedUser.set(endUser, "end-user");
		assertFalse("the session of an application user kept its delay",
				RequestableObject.keepsHttpSessionTimeout(endUser, PROJECT_TIMEOUT));
		assertFalse(RequestableObject.keepsHttpSessionTimeout(
				loggedIn(CONTAINER_TIMEOUT, Role.TEST_PLATFORM), PROJECT_TIMEOUT));
	}

	@Test
	public void aServerWithoutTheWebStudioAlwaysGivesTheDelayOfTheProject() throws Exception {
		studioMode(false);
		assertTrue(Engine.isEngineMode());
		assertFalse(Engine.isWebStudioAllowed());
		assertFalse("the session of the administrator kept its delay on a server",
				RequestableObject.keepsHttpSessionTimeout(administrator(CONTAINER_TIMEOUT), PROJECT_TIMEOUT));
		assertFalse(RequestableObject.keepsHttpSessionTimeout(administrator(-1), PROJECT_TIMEOUT));
		assertFalse(RequestableObject.keepsHttpSessionTimeout(session(CONTAINER_TIMEOUT), PROJECT_TIMEOUT));
		// no session manager is read on a server without the web Studio
		Engine.authenticatedSessionManager = null;
		assertFalse(RequestableObject.keepsHttpSessionTimeout(session(CONTAINER_TIMEOUT), PROJECT_TIMEOUT));
	}

	private static void studioMode(boolean studio) throws Exception {
		var mode = Engine.class.getDeclaredField("bStudioMode");
		mode.setAccessible(true);
		mode.setBoolean(null, studio);
	}

	private static HttpSession session(int maxInactiveInterval) {
		var session = new RequestScopedHttpSession(null);
		session.setMaxInactiveInterval(maxInactiveInterval);
		return session;
	}

	/** A session with the roles the administration gives at login, or without a login. */
	private static HttpSession loggedIn(int maxInactiveInterval, Role... roles) {
		var session = session(maxInactiveInterval);
		Engine.authenticatedSessionManager.addAuthenticatedSession(session, roles);
		return session;
	}

	/** The session of the administrator, with the roles its login gives. */
	private static HttpSession administrator(int maxInactiveInterval) {
		return loggedIn(maxInactiveInterval,
				AuthenticatedSessionManager.toRoles(Role.WEB_ADMIN, Role.TEST_PLATFORM, Role.AUTHENTICATED));
	}
}
