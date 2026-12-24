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


import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.core.Connector;
import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.RequestableObject;
import com.twinsoft.convertigo.beans.core.Sequence;
import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.beans.variables.RequestableVariable;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.studio.ngxbuilder.BuilderUtils;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;
import com.twinsoft.convertigo.engine.util.StringUtils;

@ServiceDefinition(
		name = "Rename",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "id",
						description = "the id of the object to rename",
						required = true
					),
				@ServiceParameterDefinition(
						name = "name",
						description = "the new name of the object",
						required = true
					),
				@ServiceParameterDefinition(
						name = "update",
						description = "how to update the references to the object, ASK to ask first",
						required = true,
						values = { "ASK", "UPDATE_NONE", "UPDATE_LOCAL", "UPDATE_ALL" }
					)
		},
		returnValue = "the result of the rename with the changed ids",
		description = "Renames a database object of a project."
	)
public class Rename extends JSonService {

	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {

		// id the id of the bean in tree
		var id = request.getParameter("id");
		if (id == null) {
			throw new ServiceException("missing id parameter");
		}

		String newName = request.getParameter("name");
		if (newName == null) {
			throw new ServiceException("missing name parameter");
		}
		
		String update = request.getParameter("update");
		if (update == null) {
			throw new ServiceException("missing update parameter");
		}
		
		boolean done = false;
		JSONArray ids = new JSONArray();
		DatabaseObject dbo = resolveTarget(id);
		// an input of the header of a Flow has a variable, which other objects use by its name: both are renamed as one
		var inputId = "";
		if (dbo instanceof FlowVirtualObject node) {
			var variable = FlowStudioSupport.inputVariable(node);
			if (variable != null) {
				inputId = node.getParent().getFullQName() + "." + newName;
				dbo = variable;
			}
		}
		if (dbo instanceof FlowVirtualObject virtual) {
			if (!FlowStudioSupport.canRenameVirtualObject(virtual)) {
				throw new com.twinsoft.convertigo.engine.EngineException("This projected object does not support renaming.");
			}
			// ASK: the Studio first shows the pages and the Flows that name the object, which its rename changes
			var usages = "ASK".equals(update) ? renameUsages(virtual, newName) : null;
			if (usages != null) {
				response.put("done", false);
				response.put("ask", true);
				response.put("objectType", virtual.getVirtualInfoObject().optString("renameUsages"));
				response.put("usages", usages);
				return;
			}
			var result = renameVirtual(virtual, newName);
			DboUtils.copyResult(result, response);
			response.put("ids", ids.put(result.optString("id")));
			return;
		}
		if (dbo instanceof com.twinsoft.convertigo.beans.couchdb.DesignDocumentView view) {
			// a view is a part of the JSON of its design document, the views refer to it by name
			var designDocument = view.getDesignDocument();
			designDocument.renameView(view.getViewName(), newName);
			var renamed = designDocument.getView(newName);
			var renamedId = renamed == null ? designDocument.getFullQName() : renamed.getFullQName();
			response.put("done", true);
			response.put("id", renamedId);
			response.put("ids", ids.put(renamedId));
			return;
		}
		if (dbo instanceof com.twinsoft.convertigo.beans.couchdb.DesignDocumentFunction function) {
			var designDocument = function.getDesignDocument();
			designDocument.renameFunction(function.getKind(), function.getFunctionName(), newName);
			var renamed = designDocument.getFunction(function.getKind(), newName);
			var renamedId = renamed == null ? designDocument.getFullQName() : renamed.getFullQName();
			response.put("done", true);
			response.put("id", renamedId);
			response.put("ids", ids.put(renamedId));
			return;
		}
		// ASK: the Studio asks where to update the references of an object other objects use by its name
		if ("ASK".equals(update)) {
			var referenceType = dbo == null || dbo instanceof Project ? null : DboUtils.referenceType(dbo);
			if (referenceType != null) {
				response.put("done", false);
				response.put("ask", true);
				response.put("objectType", referenceType);
				return;
			}
			update = "UPDATE_NONE";
		}
		if (dbo != null) {
			if (dbo instanceof Project project) {
				// a project renames its folder and its file, keeping the references of the other projects to it, as
				// the tree of the Eclipse Studio renames it
				Project.checkName(newName);
				if (!newName.equals(project.getName())
						&& Engine.theApp.databaseObjectsManager.existsProject(newName)) {
					throw new ServiceException("The project \"" + newName + "\" already exists.");
				}
				com.twinsoft.convertigo.engine.mobile.MobileBuilder.releaseBuilder(project);
				Engine.theApp.databaseObjectsManager.renameProject(project, newName, true);
				done = true;
				response.put("id", project.getName());
				ids.put(project.getName());
			} else {
				String oldName = dbo.getName();
				
				var target = (dbo instanceof RequestableVariable ? dbo.getParent() : dbo).getQName();
				if (dbo instanceof Sequence && !oldName.equals(StringUtils.normalize(newName))) {
					checkImplicitCalls(dbo.getProject(), target, update);
				}
				var input = dbo instanceof RequestableVariable && dbo.getParent() instanceof Flow flow
						? FlowStudioSupport.inputNode(flow, oldName) : null;
				
				// read before the rename, the file is named after the Flow
				var source = dbo instanceof Flow flow ? flow.getFlowSource() : null;
				
				if (input != null) {
					FlowStudioSupport.checkInputName(input, newName);
				}
				
				// changes bean name and does the refactoring
				done = DboUtils.changeBeanName(ids, dbo, oldName, newName, update);
				
				if (done && dbo instanceof Flow flow && !oldName.equals(flow.getName())) {
					DboRemoval.renamedFlow(flow, oldName);
					// its function has the name of the Flow
					flow.setFlowSource(source.replaceFirst("(?m)^function " + java.util.regex.Pattern.quote(oldName) + "\\(",
							java.util.regex.Matcher.quoteReplacement("function " + flow.getName() + "(")));
				}
				
				if (done && input != null) {
					// the header and the code of the Flow, which the variables of its inputs follow
					renameVirtual(input, dbo.getName());
				}
				if (done) {
					response.put("requestableProjectionId", renameInFlows(dbo, target, oldName, update));
				}
				
				// notify for app generation
				if (done) {
					BuilderUtils.dboChanged(dbo, "name", oldName, newName);
					// the name the object took: a normalized one, or one with a number when it was taken
					response.put("id", inputId.isEmpty() ? dbo.getFullQName() : inputId);
				}
			}
		}
		
		response.put("done", done);
		response.put("ids", ids);
	}

	private static void checkImplicitCalls(Project own, String target, String update) throws Exception {
		checkImplicitCalls(own, target);
		if ("UPDATE_ALL".equals(update)) {
			for (var name : Engine.theApp.databaseObjectsManager.getAllProjectNamesList(true)) {
				if (!own.getName().equals(name)) {
					checkImplicitCalls(projectForRename(name, target), target);
				}
			}
		}
	}

	private static void checkImplicitCalls(Project project, String target) throws Exception {
		var caller = project == null ? null : FlowStudioSupport.implicitCaller(project, target);
		if (caller != null) {
			throw new ServiceException(caller.getVirtualType() + " (" + caller.getFullQName() + ") implicitly calls "
					+ target + ". Keep this name or change the component to use explicit calls before renaming.");
		}
	}

	/**
	 * Updates the nodes of the Flows and of the pages that name the renamed object, or that send it as an input.
	 * @param target the former qualified name of the object, or the one of the requestable of a variable
	 * @return the projects changed, whose tree is to be read again
	 */
	static JSONArray renameInFlows(DatabaseObject dbo, String target, String oldName, String update) throws Exception {
		var changed = new JSONArray();
		if (!(dbo instanceof RequestableObject || dbo instanceof Connector || dbo instanceof RequestableVariable)
				|| !"UPDATE_LOCAL".equals(update) && !"UPDATE_ALL".equals(update)) {
			return changed;
		}
		// only its transactions are named with a connector
		var end = dbo instanceof Connector ? "." : "";
		var projects = Engine.theApp.databaseObjectsManager;
		for (var name : "UPDATE_ALL".equals(update) ? projects.getAllProjectNamesList(true) : List.of(dbo.getProject().getName())) {
			var project = projectForRename(name, target);
			if (project != null && (dbo instanceof RequestableVariable
					? FlowStudioSupport.renameSentInput(project, target, oldName, dbo.getName())
					: FlowStudioSupport.renameTarget(project, target + end, dbo.getQName() + end))) {
				changed.put(name);
			}
		}
		return changed;
	}

	private static Project projectForRename(String name, String target) {
		try {
			return Engine.theApp.databaseObjectsManager.getOriginalProjectByName(name);
		} catch (Exception e) {
			Engine.logEngine.warn("The project " + name + " does not load: its Flows were not read for the rename of " + target + ".", e);
			return null;
		}
	}

	protected DatabaseObject resolveTarget(String id) throws Exception {
		return DboUtils.findDbo(id);
	}

	protected JSONObject renameUsages(FlowVirtualObject object, String name) throws Exception {
		return FlowStudioSupport.renameUsages(object, name);
	}

	protected JSONObject renameVirtual(FlowVirtualObject object, String name) throws Exception {
		return FlowStudioSupport.renameVirtualObject(object, name);
	}
}
