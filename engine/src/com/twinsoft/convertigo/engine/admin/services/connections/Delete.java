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

package com.twinsoft.convertigo.engine.admin.services.connections;

import jakarta.servlet.http.HttpServletRequest;

import org.w3c.dom.Document;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.XmlService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.admin.util.ServiceUtils;
import com.twinsoft.convertigo.engine.sessions.ConvertigoHttpSessionManager;

@ServiceDefinition(
		name = "Delete",
		roles = { Role.WEB_ADMIN, Role.CONNECTIONS_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "contextName",
						description = "the context to remove"
					),
				@ServiceParameterDefinition(
						name = "sessionId",
						description = "the session to remove"
					),
				@ServiceParameterDefinition(
						name = "removeAll",
						description = "true to remove all the contexts and the sessions, but the current session",
						type = ServiceParameterDefinition.Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "purgeRedisAll",
						description = "true to remove all the contexts and purge all the sessions of the session store, but the current session",
						type = ServiceParameterDefinition.Type.BOOLEAN
					)
		},
		returnValue = "the result of the removal",
		description = "Removes a context, a session, or all of them but the current session."
	)
public class Delete extends XmlService {
	private static final long TIMEOUT_MILLIS = 0L;

	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
		String contextName = request.getParameter("contextName");
		if (contextName != null) {
			boolean ok = Engine.theApp.contextManager.tryRemove(contextName, TIMEOUT_MILLIS);
			if (ok) {
				ServiceUtils.addMessage(document, "Context '" + contextName + "' removed", "success");
			} else if (Engine.theApp.contextManager.requestAbort(contextName)) {
				ServiceUtils.addMessage(document, "Context '" + contextName + "' abort requested", "success");
			} else {
				ServiceUtils.addMessage(document, "Context '" + contextName + "' is busy", "warning");
			}
			return;
		}

		String sessionId = request.getParameter("sessionId");
		if (sessionId != null) {
			boolean ok = ConvertigoHttpSessionManager.getInstance().tryTerminateSession(sessionId, TIMEOUT_MILLIS);
			if (ok) {
				ServiceUtils.addMessage(document, "Session '" + sessionId + "' removed", "success");
			} else if (Engine.theApp.contextManager.requestAbortAll(sessionId)) {
				ServiceUtils.addMessage(document, "Session '" + sessionId + "' abort requested", "success");
			} else {
				ServiceUtils.addMessage(document, "Session '" + sessionId + "' is busy", "warning");
			}
			return;
		}

		if ("true".equals(request.getParameter("removeAll"))) {
			Engine.theApp.contextManager.removeAllClusterWide();
			int sessionsRemoved = ConvertigoHttpSessionManager.getInstance().terminateAllSessions(request.getSession().getId());
			ServiceUtils.addMessage(document,
					"All contexts removed, sessions removed: " + sessionsRemoved,
					"success");
			return;
		}

		if ("true".equals(request.getParameter("purgeRedisAll"))) {
			Engine.theApp.contextManager.removeAllClusterWide();
			int sessionsRemoved = ConvertigoHttpSessionManager.getInstance().purgeAllSessions(request.getSession().getId());
			ServiceUtils.addMessage(document,
					"All Redis sessions purged, sessions removed: " + sessionsRemoved,
					"success");
			return;
		}

		throw new IllegalArgumentException();
	}
}
