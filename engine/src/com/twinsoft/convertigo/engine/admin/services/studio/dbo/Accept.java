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
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.admin.services.studio.Utils;
import com.twinsoft.convertigo.engine.enums.FolderType;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;

@ServiceDefinition(
		name = "Accept",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "action",
						description = "the drag action, copy or move",
						required = true,
						values = { "copy", "move" }
					),
				@ServiceParameterDefinition(
						name = "target",
						description = "the id of the target object in the tree",
						required = true
					),
				@ServiceParameterDefinition(
						name = "position",
						description = "where to drop relative to the target, inside by default",
						values = { "inside", "first", "before", "after" }
					),
				@ServiceParameterDefinition(
						name = "data",
						description = "the JSON of the dragged tree or palette item",
						type = Type.JSON,
						required = true
					)
		},
		returnValue = "the accept flag of the drop",
		description = "Tells whether a tree or palette item can be dropped on a database object."
	)
public class Accept extends JSonService {

	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {

		// action: the drag action (copy|move)
		var action = request.getParameter("action");
		if (action == null) {
			throw new ServiceException("missing action parameter");
		}
		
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

		DatabaseObject targetDbo = DboUtils.findDbo(target);
		DatabaseObject dbo = null;

		JSONObject jsonData = new JSONObject(data);
		if (FlowStudioSupport.isFlowPaletteData(jsonData)) {
			response.put("accept", FlowStudioSupport.canAddFromPalette(targetDbo, position, jsonData));
			return;
		}
		var type = jsonData.has("type") ? jsonData.getString("type") : "";
		if (type.equals("paletteData")) {
			dbo = DboUtils.createDbo(jsonData, targetDbo);
		} else if (type.equals("treeData")) {
			if (!action.equals("move") && position.equals("inside") && DboUtils.updatesFromTree(jsonData, targetDbo)) {
				// a drop that updates its target, checked without updating it (as a sequence dropped on an NGX form)
				response.put("accept", true);
				return;
			}
			if (action.equals("move")) {
				JSONObject jsonItem = jsonData.getJSONObject("data");
				dbo = DboUtils.findDbo(jsonItem.getString("id"));
			} else {
				dbo = DboUtils.createDbo(jsonData, targetDbo);
			}
		}

		boolean accept = false;
		if (targetDbo != null && dbo != null) {
			if (action.equals("move")
					&& (dbo instanceof FlowVirtualObject || targetDbo instanceof FlowVirtualObject)) {
				response.put("accept", FlowStudioSupport.canMoveNode(dbo, targetDbo, position));
				return;
			}
			FolderType folderType = position.equals("inside") ? Utils.getFolderType(target) : targetDbo.getFolderType();
			DatabaseObject parentDbo = position.equals("inside") ? targetDbo : targetDbo.getParent();
			if (parentDbo != null) {
				boolean isMove = dbo.getParent() != null && action.equals("move");
				boolean isOrdering = isMove && !position.equals("inside") && parentDbo.equals(dbo.getParent());
				accept = isOrdering || (isMove ? DboUtils.canCut(dbo) : true);
				if (accept && !isOrdering) {
					accept = DboUtils.acceptDbo(parentDbo, dbo, action.equals("copy"));
					if (accept && action.equals("move")) {
						if (folderType != null && folderType != FolderType.NONE) {
							accept = DatabaseObject.getFolderType(dbo.getClass()) == folderType;
						}
						if (accept && position.equals("inside")) {
							accept = dbo.getParent() == null || !parentDbo.equals(dbo.getParent());
						}
					}
				}
			}
		}
		response.put("accept", accept);
	}
}
