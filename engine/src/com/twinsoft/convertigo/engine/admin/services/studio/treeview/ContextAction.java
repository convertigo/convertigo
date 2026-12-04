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
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public
 * License along with this program;
 * if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.engine.admin.services.studio.treeview;

import jakarta.servlet.http.HttpServletRequest;

import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;

@ServiceDefinition(
		name = "ContextAction",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "profile",
						description = "true to profile the performance of the action",
						type = Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "id",
						description = "the id of the object in the tree",
						required = true
					),
				@ServiceParameterDefinition(
						name = "action",
						description = "the JSON of the action to run, required unless actionId is given",
						type = Type.JSON
					),
				@ServiceParameterDefinition(
						name = "actionId",
						description = "the id of the action to run, used when action is missing"
					)
		},
		returnValue = "the result of the action",
		description = "Runs an action of the context menu of an object of the tree."
	)
public class ContextAction extends JSonService {

	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {
		// profile=true: the durations of its phases in _profile, as studio.treeview.Get
		var profileOwner = FlowStudioSupport.startPerformanceProfile(
				Boolean.parseBoolean(request.getParameter("profile")), "studio.treeview.ContextAction");
		try {
			runAction(request, response);
		} finally {
			FlowStudioSupport.finishPerformanceProfile(profileOwner, response);
		}
	}

	private void runAction(HttpServletRequest request, JSONObject response) throws Exception {
		var id = request.getParameter("id");
		if (id == null || id.isBlank()) {
			throw new ServiceException("missing id parameter");
		}
		var actionSource = request.getParameter("action");
		if (actionSource == null || actionSource.isBlank()) {
			var actionId = request.getParameter("actionId");
			if (actionId == null || actionId.isBlank()) {
				throw new ServiceException("missing action parameter");
			}
			actionSource = new JSONObject().put("id", actionId).toString();
		}
		var dbo = FlowStudioSupport.resolveTreeObject(id);
		response.put("id", id);
		var action = new JSONObject(actionSource);
		var actionId = action.optString("id", "");
		response.put("result", actionId.startsWith("object.") && ObjectActions.handles(dbo)
				? ObjectActions.run(dbo, actionId)
				: FlowStudioSupport.contextAction(dbo, action));
	}
}
