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

package com.twinsoft.convertigo.engine.admin.services.engine;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.w3c.dom.Document;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.SessionKey;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.admin.services.XmlService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.In;
import com.twinsoft.convertigo.engine.admin.util.ServiceUtils;
import com.twinsoft.convertigo.engine.enums.SessionAttribute;
import com.twinsoft.convertigo.engine.util.HttpUtils;
import com.twinsoft.convertigo.engine.util.SimpleCipher;

@ServiceDefinition(
		name = "Authenticate",
		roles = { Role.ANONYMOUS },
		parameters = {
				@ServiceParameterDefinition(
						name = "authType",
						description = "login to log in, any other value to log out",
						required = true,
						values = { "login", "logout" }
					),
				@ServiceParameterDefinition(
						name = "authUserName",
						description = "the user name, to log in"
					),
				@ServiceParameterDefinition(
						name = "authPassword",
						description = "the password, to log in"
					),
				@ServiceParameterDefinition(
						name = "authToken",
						description = "the token of the embedded views of the Eclipse Studio, not used on a server"
					),
				@ServiceParameterDefinition(
						name = "X-XSRF-Token",
						description = "Fetch to receive the XSRF token of the new session in the X-XSRF-Token response header",
						in = ServiceParameterDefinition.In.HEADER,
						example = "Fetch"
					)
		},
		returnValue = "the authentication status, the user and its roles",
		description = "Logs in or out."
	)
	
public class Authenticate extends XmlService {

	/*
	 * Defines the number of seconds the service will block account in case of
	 * successive wrong authentication attempts.
	 */
	private static final int AUTHENTICATION_DELAY = 300;

	/*
	 * Defines the number max of wrong authentication attempts before
	 * introducing a wait delay
	 */
	private static final int MAX_NUMBER_OF_WRONG_AUTHENTICATION_ATTEMPTS = 5;

	/*
	 * Defines the map of the number of currently wrong authentication attempts
	 * with a given user ID
	 */
	private static Map<String, AuthenticationAttempt> authenticationAttempts = Collections.synchronizedMap(new HashMap<String, AuthenticationAttempt>());

	private static class AuthenticationAttempt {
		public int numberOfFailedRequests = 0;
		public long accountBlockedUntil = 0;
	}

	/**
	 * @return whether the token is the one of the application that started the engine, as the desktop
	 * Convertigo Studio, which opens the web Studio authenticated: a secret it gives the engine in the
	 * CONVERTIGO_STUDIO_AUTH_TOKEN environment variable
	 */
	private static boolean isLauncherToken(String authToken) {
		String expected = System.getenv("CONVERTIGO_STUDIO_AUTH_TOKEN");
		return expected != null && expected.length() >= 32 && MessageDigest.isEqual(
				expected.getBytes(StandardCharsets.UTF_8), authToken.getBytes(StandardCharsets.UTF_8));
	}

	/** @return the end of the block of the account, or 0 when it is not blocked: a block that is over is removed */
	private static long getBlockedUntil(String user) {
		synchronized (authenticationAttempts) {
			AuthenticationAttempt authenticationAttempt = authenticationAttempts.get(user);
			if (authenticationAttempt == null || authenticationAttempt.accountBlockedUntil == 0) {
				return 0;
			}
			if (System.currentTimeMillis() > authenticationAttempt.accountBlockedUntil) {
				// Unblock the account
				authenticationAttempt.accountBlockedUntil = 0;
				authenticationAttempt.numberOfFailedRequests = 0;
			}
			return authenticationAttempt.accountBlockedUntil;
		}
	}

	private static void addBlockedMessage(Document document, String user, long blockedUntil) {
		Engine.logAdmin.warn("Detected possible brute force attack: user '" + user
				+ "' has failed to login too many times; authentication request is blocked.");

		long secondsRemaining = (blockedUntil - System.currentTimeMillis()) / 1000;

		ServiceUtils.addMessage(document, document.getDocumentElement(), "The '" + user
				+ "' account is blocked during " + secondsRemaining
				+ " seconds, due to too many failed authentication attempts.\n\n"
				+ "Please wait and retry it later.", "error", false);
	}

	@Override
	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
		boolean logIn = "login".equals(ServiceUtils.getRequiredParameter(request, "authType"));

		HttpSession httpSession = request.getSession(false);

		// Login
		if (logIn) {

			String authToken = request.getParameter("authToken");

			String user = null;
			String password = null;
			
			if (authToken != null) {
				try {
					if (!isLauncherToken(authToken)) {
						Class.forName("com.twinsoft.convertigo.eclipse.views.admin.AdminView").getMethod("checkAuthToken", String.class).invoke(null, authToken);
					}
					user = EnginePropertiesManager.getProperty(PropertyName.ADMIN_USERNAME);
				} catch (Throwable t) {
					authToken = null;
				}
			}
			
			if (authToken == null) {
				user = ServiceUtils.getRequiredParameter(request, "authUserName");
				password = ServiceUtils.getRequiredParameter(request, "authPassword");
			}

			Engine.logAdmin.info("User '" + user + "' is trying to login");

			// Check authentication attempts
			long blockedUntil = getBlockedUntil(user);
			if (blockedUntil != 0) {
				// Continue blocking the account
				Engine.authenticatedSessionManager.removeAuthenticatedSession(httpSession);
				addBlockedMessage(document, user, blockedUntil);
				return;
			}

			Set<Role> rolesSet;
			Role[] roles = null;

			// Legacy authentication
			if (authToken != null || (EnginePropertiesManager.getProperty(PropertyName.ADMIN_USERNAME).equals(user) &&
					EnginePropertiesManager.checkProperty(PropertyName.ADMIN_PASSWORD, password))) {
				roles = AuthenticatedSessionManager.toRoles(Role.WEB_ADMIN, Role.TEST_PLATFORM, Role.AUTHENTICATED);
			} else if ((rolesSet = Engine.authenticatedSessionManager.checkUser(user, password)) != null) {
				roles = new Role[rolesSet.size() + 1];
				rolesSet.toArray(roles);
				roles[roles.length - 1] = Role.AUTHENTICATED;
			}
			// Trial authentication
			else {
				File hackTrial = new File(Engine.CONFIGURATION_PATH + "/hackTrial.txt");
				if (hackTrial.exists()) {
					try {
						BufferedReader br = new BufferedReader(new FileReader(hackTrial));
						String line = br.readLine();
						br.close();
						if (!"ok, you can deploy !!".equals(line)) {
							Engine.logAdmin.error("Trial authentication failure: wrong internal data!");
						} else if (user.matches(".+@.+\\.[a-z]+")
								&& user.equals(SimpleCipher.decode(password))) {
							roles = new Role[] { Role.TRIAL };
						} else {
							Engine.logAdmin.error("Trial authentication failure: wrong username/password");
						}
					} catch (Exception e) {
						Engine.logAdmin.error("Trial authentication failure: wrong internal data!", e);
					}
				}
			}

			if (roles == null) {
				int numberOfFailedRequests;
				synchronized (Authenticate.authenticationAttempts) {
					// another request may have created or changed it since the check above
					AuthenticationAttempt authenticationAttempt = Authenticate.authenticationAttempts.computeIfAbsent(user, u -> new AuthenticationAttempt());
					numberOfFailedRequests = authenticationAttempt.numberOfFailedRequests++;
					if (authenticationAttempt.numberOfFailedRequests > Authenticate.MAX_NUMBER_OF_WRONG_AUTHENTICATION_ATTEMPTS
							&& authenticationAttempt.accountBlockedUntil == 0) {
						authenticationAttempt.accountBlockedUntil = System.currentTimeMillis()
								+ Authenticate.AUTHENTICATION_DELAY * 1000;
					}
					blockedUntil = authenticationAttempt.accountBlockedUntil;
				}

				Engine.logAdmin.error("Invalid password or user name '" + user + "' (attempt #"
						+ numberOfFailedRequests + ")");

				Engine.authenticatedSessionManager.removeAuthenticatedSession(httpSession);

				if (blockedUntil != 0) {
					addBlockedMessage(document, user, blockedUntil);
				} else {
					ServiceUtils.addMessage(document, document.getDocumentElement(),
							"Invalid authentication!\n\nPlease verify your user ID and/or your password.",
							"error", false);
				}
			} else {
				Authenticate.authenticationAttempts.remove(user);
				String token = null;
				if (httpSession != null) {
					token = SessionAttribute.xsrfToken.string(httpSession);
					httpSession.invalidate();
				}
				httpSession = request.getSession(true);
				if (token != null) {
					SessionAttribute.xsrfToken.set(httpSession, token);
				}
				httpSession.setAttribute(SessionKey.ADMIN_USER.toString(), user);
				if (EnginePropertiesManager.getPropertyAsBoolean(PropertyName.XSRF_ADMIN)
						&& request.getAttribute("response") instanceof HttpServletResponse response) {
					try {
						HttpUtils.checkXSRF(request, response);
					} catch (EngineException e) {
						SessionAttribute.xsrfToken.set(httpSession, null);
						HttpUtils.checkXSRF(request, response);
					}
				}
				Engine.authenticatedSessionManager.addAuthenticatedSession(httpSession, roles);

				ServiceUtils.addMessage(document, document.getDocumentElement(), "", "success");
				ServiceUtils.addMessage(document, document.getDocumentElement(), "true", "authenticated", false);
				ServiceUtils.addMessage(document, document.getDocumentElement(),
						"" + httpSession.getAttribute(SessionKey.ADMIN_USER.toString()), "user", false);
				ServiceUtils.addRoleNodes(document.getDocumentElement(), roles);
				ServiceUtils.addMessage(document, document.getDocumentElement(), "" + Engine.isWebStudioOffered(), "webStudio", false);
				ServiceUtils.addMessage(document, document.getDocumentElement(), "" + Engine.isServerBuildAllowed(), "serverBuild", false);
				SessionAttribute.authenticatedUser.set(httpSession, "c8o:admin");

				Engine.logAdmin.info("User '" + user + "' has been successfully authenticated");
			}
		}
		// Logout
		else {
			Engine.authenticatedSessionManager.removeAuthenticatedSession(httpSession);
			SessionAttribute.authenticatedUser.remove(httpSession);
			ServiceUtils.addMessage(document, document.getDocumentElement(), "", "success");
		}
	}

	@Override
	public boolean isXsrfCheck() {
		return false;
	}
}
