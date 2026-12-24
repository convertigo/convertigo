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

import java.io.File;

import jakarta.servlet.http.HttpServletRequest;

import org.apache.commons.io.FileUtils;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.XmlService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.sync.SharedWorkspaceSyncManager;
import com.twinsoft.convertigo.engine.util.HttpUtils;
import com.twinsoft.convertigo.engine.util.ProjectUrlParser;
import com.twinsoft.convertigo.engine.util.ZipUtils;

@ServiceDefinition(
		name = "ImportURL",
		roles = { Role.WEB_ADMIN, Role.PROJECTS_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "url",
						description = "a project reference, as in a project dependency, or the http(s) URL of a .car archive",
						required = true
					),
				@ServiceParameterDefinition(
						name = "overwrite",
						description = "false to import nothing when the project already exists, which exists tells; true by default",
						type = Type.BOOLEAN
					)
		},
		returnValue = "the result of the import",
		description = "Imports a project from a project reference or from the URL of a .car archive."
	)
public class ImportURL extends XmlService {

	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
		String error = null;
		String projectName = null;
		boolean overwrite = !"false".equals(request.getParameter("overwrite"));
		File downloaded = null;
		try {
			String url = request.getParameter("url");
			ProjectUrlParser parser = new ProjectUrlParser(url);
			if (parser.isValid()) {
				Project project;
				boolean unnamedArchive = url.trim().matches("(?i)https?://.*") && parser.getGitUrl() != null;
				String archive = parser.getGitUrl();
				if (!overwrite && archive != null) {
					String target = parser.getProjectName();
					if (unnamedArchive) {
						// only the archive tells the name of its project
						downloaded = File.createTempFile("convertigoImportFromHttp", ".car");
						HttpUtils.downloadFile(archive, downloaded);
						archive = downloaded.getAbsolutePath();
						target = ZipUtils.getProjectName(archive);
					}
					if (Engine.theApp.databaseObjectsManager.existsProject(target)) {
						Element exists = document.createElement("exists");
						exists.setTextContent(target);
						document.getDocumentElement().appendChild(exists);
						return;
					}
				}
				if (unnamedArchive) {
					// an archive given without a name keeps the name of its project, as a deployed archive does,
					// instead of the name of its file, as lib_OAuth_8.0.0.car
					project = Engine.theApp.databaseObjectsManager.deployProject(archive, null, true);
				} else {
					// forced, it resets the repository, which may hold the changes of other projects
					project = Engine.theApp.referencedProjectManager.importProject(parser, overwrite);
				}
				if (project == null) {
					error = "No project loaded with: " + url;
				} else {
					projectName = project.getName();
					Engine.theApp.schemaManager.clearCache(projectName);
					Project.executeAutoStartSequences(projectName);
					SharedWorkspaceSyncManager.markProjectReload(projectName);
				}
			} else {
				error = "The format is invalid";
			}
		} catch (Exception e) {
			error = "Failed to import project from URL, " + e.getClass().getSimpleName() + ": " + e.getMessage();
			Engine.logAdmin.warn(error, e);
		} finally {
			FileUtils.deleteQuietly(downloaded);
		}
		
		Element root = document.getDocumentElement();
		Element elt;
		if (error == null) {
			elt = document.createElement("success");
			elt.setTextContent("The project '" + projectName + "' has been successfully imported.");
		} else {
			elt = document.createElement("error");
			elt.setTextContent(error);
		}

		root.appendChild(elt);
	}
}
