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
 * MERCHANTABILITY  or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public
 * License along with Convertigo; if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.engine.admin.services.studio.dbo;

import jakarta.servlet.http.HttpServletRequest;

import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.ReadmeBuilder;
import com.twinsoft.convertigo.engine.ReadmeBuilder.MarkdownType;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;

@ServiceDefinition(
		name = "Save",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "projectName",
						description = "the name of the project to save, required when id is missing"
					),
				@ServiceParameterDefinition(
						name = "id",
						description = "the id of an object of the project to save, used when projectName is missing"
					),
				@ServiceParameterDefinition(
						name = "readme",
						description = "true to generate the readme file instead of the project file",
						type = Type.BOOLEAN
					)
		},
		returnValue = "the result of the save",
		description = "Saves a project to its files."
	)
public class Save extends JSonService {

	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {
		String projectName = request.getParameter("projectName");
		String id = request.getParameter("id");
		Project project = null;

		if (projectName != null && !projectName.isBlank()) {
			project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(projectName);
		} else if (id != null && !id.isBlank()) {
			DatabaseObject dbo = DboUtils.findDbo(id);
			if (dbo != null) {
				project = dbo.getProject();
			}
		} else {
			throw new ServiceException("missing projectName or id parameter");
		}

		if (project == null) {
			throw new ServiceException("The project " + (projectName != null ? projectName : id)
					+ " cannot be saved: it is closed or missing.");
		}

		// the other instances of a shared workspace reload it (DatabaseObjectsManager.exportProject)
		Engine.theApp.databaseObjectsManager.exportProject(project);
		// the project.md file, and the readme.md file when asked, as the Eclipse Studio writes them on save
		ReadmeBuilder.generate(project, "true".equals(request.getParameter("readme")) ? MarkdownType.Readme : MarkdownType.Project);
		response.put("done", true);
		response.put("id", project.getName());
		response.put("state", "success");
		response.put("message", "Project has been saved.");
	}
}
