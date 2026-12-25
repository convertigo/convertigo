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

package com.twinsoft.convertigo.engine.admin.services.projects;

import jakarta.servlet.http.HttpServletRequest;

import org.w3c.dom.Document;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.XmlService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.util.ServiceUtils;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;

@ServiceDefinition(
		name = "Reload",
		roles = { Role.WEB_ADMIN, Role.PROJECTS_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "projectName",
						description = "the project name",
						required = true
					),
				@ServiceParameterDefinition(
						name = "discard",
						description = "true when the user agreed to lose the unsaved changes, kept in a folder of the project by default",
						required = false
					)
		},
		returnValue = "the result of the reload",
		description = "Reloads a project from its files."
	)
public class Reload extends XmlService{

	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
        String projectName = request.getParameter("projectName");
		// the web Studio asked its user first
		if (!"true".equals(request.getParameter("discard"))) {
			Engine.theApp.databaseObjectsManager.keepUnsavedChanges(projectName, false);
		}
        Engine.theApp.schemaManager.clearCache(projectName);
    	Engine.theApp.databaseObjectsManager.clearCache(projectName);
    	if (Engine.theApp.databaseObjectsManager.getProjectByName(projectName) == null
    			&& Engine.theApp.databaseObjectsManager.getStudioProjects().canOpen(projectName)) {
    		// asked as a deployment, it tells the version it needs
    		Engine.theApp.databaseObjectsManager.importProject(Engine.projectYamlFile(projectName), true);
    	}
		Engine.logAdmin.info("The project '" + projectName + "' has been reloaded");
		ServiceUtils.addMessage(document, "The project '" + projectName + "' has been reloaded", "success");
	}
	
}
