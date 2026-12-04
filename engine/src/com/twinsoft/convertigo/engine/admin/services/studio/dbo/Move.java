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
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.admin.services.studio.Utils;
import com.twinsoft.convertigo.engine.admin.services.studio.ngxbuilder.BuilderUtils;
import com.twinsoft.convertigo.engine.enums.FolderType;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;

@ServiceDefinition(
		name = "Move",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "profile",
						description = "true to profile the performance of the move",
						type = Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "target",
						description = "the id of the target object in the tree",
						required = true
					),
				@ServiceParameterDefinition(
						name = "position",
						description = "where to move relative to the target, inside by default",
						values = { "inside", "first", "before", "after" }
					),
				@ServiceParameterDefinition(
						name = "data",
						description = "the JSON of the dragged tree item",
						type = Type.JSON,
						required = true
					)
		},
		returnValue = "the result of the move",
		description = "Moves a database object next to another one."
	)
public class Move extends JSonService {

	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {
		var profileOwner = FlowStudioSupport.startPerformanceProfile(
				Boolean.parseBoolean(request.getParameter("profile")), "studio.dbo.Move");
		try {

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

		// data : the json item object of Tree
		var data = request.getParameter("data");
		if (data == null) {
			throw new ServiceException("missing data parameter");
		}
		FlowStudioSupport.performanceProfileMark("move.parameters");

		boolean done = false;
		
		JSONObject jsonData = new JSONObject(data);
		var type = jsonData.has("type") ? jsonData.getString("type") : "";
		if (type.equals("treeData")) {
			JSONObject jsonItem = jsonData.getJSONObject("data");
			DatabaseObject dbo = DboUtils.findDbo(jsonItem.getString("id"));
			if (dbo != null) {
				DatabaseObject targetDbo = DboUtils.findDbo(target);
				FlowStudioSupport.performanceProfileMark("move.resolveObjects");
				if (targetDbo != null) {
					if (dbo instanceof FlowVirtualObject || targetDbo instanceof FlowVirtualObject) {
						DboUtils.copyResult(FlowStudioSupport.moveNode(dbo, targetDbo, position), response);
						FlowStudioSupport.performanceProfileMark("move.copyResponse");
						return;
					}
					Long after = null;
					DatabaseObject parentDbo;
					if (position.equals("inside")) {
						parentDbo = targetDbo;
					} else {
						parentDbo = targetDbo.getParent();
						after = getAfter(dbo, targetDbo, position);
					}
					if (!dbo.equals(parentDbo)) {
						boolean isOrdering = parentDbo.equals(dbo.getParent());
						boolean isNoopOrdering = isOrdering && isNoopOrdering(dbo, targetDbo, position);
						if (canMoveDbo(dbo, parentDbo, targetDbo, target, position, isOrdering)) {
							if (isNoopOrdering) {
								done = true;
								response.put("id", dbo.getFullQName());
								response.put("parentId", parentDbo.getFullQName());
								response.put("previousParentId", parentDbo.getFullQName());
							} else {
								DatabaseObject previousParent = dbo.getParent();
								DatabaseObject previousSibling = dbo.getPreviousSiblingInFolder();
								// a default connector or transaction is not the default one of another parent
								boolean wasDefault = !isOrdering && DboUtils.dropDefault(dbo);
								try {
									com.twinsoft.convertigo.engine.tags.TagManager.get().prepareStructuralChange(dbo, parentDbo.getProject());
									dbo.delete();
									if (parentDbo instanceof IContainerOrdered) {
										((IContainerOrdered) parentDbo).add(dbo, after);
									} else {
										parentDbo.add(dbo);
									}
									done = true;
									response.put("id", dbo.getFullQName());
									response.put("parentId", parentDbo.getFullQName());
									response.put("previousParentId",
											previousParent == null ? "" : previousParent.getFullQName());

									// notify for app generation
									if (isOrdering) {
										BuilderUtils.dboUpdated(parentDbo);
									} else {
										BuilderUtils.dboMoved(previousParent, parentDbo, dbo);
									}
									com.twinsoft.convertigo.engine.tags.TagManager.get().reconcile();
								} catch (Exception e) {
									response.put("error", "The object cannot be moved: " + e.getMessage());
									done = false;
									if (dbo.getParent() != previousParent && previousParent != null) {
										if (dbo.getParent() != null) dbo.delete();
										DboUtils.restoreDefault(dbo, wasDefault);
										after = previousSibling == null ? 0L : previousSibling.priority;
										if (previousParent instanceof IContainerOrdered) {
											((IContainerOrdered) previousParent).add(dbo, after);
										} else {
											previousParent.add(dbo);
										}
									}
								}
							}
						}
					}
				}			
			}
		}
		response.put("done", done);
		} finally {
			FlowStudioSupport.finishPerformanceProfile(profileOwner, response);
		}
	}

	private boolean canMoveDbo(DatabaseObject dbo, DatabaseObject parentDbo, DatabaseObject targetDbo, String target,
			String position, boolean isOrdering) throws Exception {
		if (isOrdering) {
			return !position.equals("inside");
		}
		if (!DboUtils.canCut(dbo) || !DboUtils.acceptDbo(parentDbo, dbo, false)) {
			return false;
		}
		FolderType folderType = position.equals("inside") ? Utils.getFolderType(target) : targetDbo.getFolderType();
		if (folderType != null && folderType != FolderType.NONE) {
			return DatabaseObject.getFolderType(dbo.getClass()) == folderType;
		}
		return true;
	}

	private Long getAfter(DatabaseObject dbo, DatabaseObject targetDbo, String position) {
		if (position.equals("first")) {
			return 0L;
		}
		if (position.equals("before")) {
			DatabaseObject previousSibling = targetDbo.getPreviousSiblingInFolder();
			if (dbo.equals(previousSibling)) {
				previousSibling = dbo.getPreviousSiblingInFolder();
			}
			return previousSibling == null ? 0L : previousSibling.priority;
		}
		return targetDbo.priority;
	}

	private boolean isNoopOrdering(DatabaseObject dbo, DatabaseObject targetDbo, String position) {
		if (dbo.equals(targetDbo)) {
			return true;
		}
		if (position.equals("before")) {
			return dbo.equals(targetDbo.getPreviousSiblingInFolder());
		}
		if (position.equals("after")) {
			return dbo.equals(targetDbo.getNextSiblingInFolder());
		}
		if (position.equals("first")) {
			return dbo.getPreviousSiblingInFolder() == null;
		}
		return false;
	}
}
