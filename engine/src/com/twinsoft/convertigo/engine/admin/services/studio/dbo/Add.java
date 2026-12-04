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

package com.twinsoft.convertigo.engine.admin.services.studio.dbo;

import jakarta.servlet.http.HttpServletRequest;

import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.IContainerOrdered;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.admin.services.studio.ngxbuilder.BuilderUtils;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;

@ServiceDefinition(
		name = "Add",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "target",
						description = "the id of the target object in the tree",
						required = true
					),
				@ServiceParameterDefinition(
						name = "position",
						description = "where to add relative to the target, inside by default",
						values = { "inside", "first", "before", "after" }
					),
				@ServiceParameterDefinition(
						name = "data",
						description = "the JSON of the tree or palette item to add",
						type = Type.JSON,
						required = true
					)
		},
		returnValue = "the result of the add with the ids of the new object and its parent",
		description = "Adds a database object to a project from a tree or palette item."
	)
public class Add extends JSonService {

	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {

		// target: the id of the target bean in tree
		var target = request.getParameter("target");
		if (target == null) {
			throw new ServiceException("missing target parameter");
		}

		// position: the position where to add, relative to target (inside|first|before|after)
		var position = request.getParameter("position");
		if (position == null) {
			position = "inside";
		}

		// data : the json item object of Tree or Palette
		var data = request.getParameter("data");
		if (data == null) {
			throw new ServiceException("missing data parameter");
		}

		boolean done = false;
		DatabaseObject targetDbo = DboUtils.findDbo(target);
		if (targetDbo != null) {
			var jsonData = new JSONObject(data);
			if (FlowStudioSupport.isFlowPaletteData(jsonData)) {
				var result = FlowStudioSupport.addFromPalette(targetDbo, position, jsonData);
				DboUtils.copyResult(result, response);
				return;
			}

			Long after = null;
			DatabaseObject parentDbo;
			if (position.equals("inside")) {
				parentDbo = targetDbo;
			} else {
				parentDbo = targetDbo.getParent();
				after = getAfter(targetDbo, position);
			}
			if (parentDbo != null) {
				if (position.equals("inside") && DboUtils.updatesFromTree(jsonData, parentDbo)) {
					// a drop that updates its target, as a sequence dropped on an NGX form fills it
					var changed = DboUtils.updateFromTree(jsonData, parentDbo);
					if (!changed.isEmpty()) {
						done = true;
						response.put("id", changed.get(0).getFullQName());
						response.put("parentId", changed.get(0) == parentDbo && parentDbo.getParent() != null
								? parentDbo.getParent().getFullQName() : parentDbo.getFullQName());
						for (var child : changed) {
							if (child == parentDbo) {
								BuilderUtils.dboUpdated(child);
							} else {
								BuilderUtils.dboAdded(child);
							}
						}
					}
					response.put("done", done);
					return;
				}
				DatabaseObject dbo = DboUtils.createDbo(jsonData, parentDbo);
				if (dbo != null && !dbo.equals(parentDbo)) {
					if (parentDbo instanceof IContainerOrdered) {
						((IContainerOrdered) parentDbo).add(dbo, after);
					} else {
						parentDbo.add(dbo);
					}
					if (DboUtils.isPaletteData(jsonData)) {
						DboUtils.afterAdded(dbo, parentDbo);
					}
					done = true;
					response.put("id", dbo.getFullQName());
					response.put("parentId", parentDbo.getFullQName());

					// notify for app generation
					BuilderUtils.dboAdded(dbo);
				}
			}
		}
		response.put("done", done);
	}

	private Long getAfter(DatabaseObject targetDbo, String position) {
		if (position.equals("first")) {
			return 0L;
		}
		if (position.equals("before")) {
			DatabaseObject previousSibling = targetDbo.getPreviousSiblingInFolder();
			return previousSibling == null ? 0L : previousSibling.priority;
		}
		return targetDbo.priority;
	}
}
