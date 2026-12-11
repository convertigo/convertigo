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

package com.twinsoft.convertigo.engine.admin.services.studio.project;

import java.io.File;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.http.HttpServletRequest;

import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.studio.StudioPsc;
import com.twinsoft.convertigo.engine.studio.StudioPsc.DeploymentKey;
import com.twinsoft.convertigo.engine.enums.ArchiveExportOption;
import com.twinsoft.convertigo.engine.util.CarUtils;
import com.twinsoft.convertigo.engine.util.RemoteAdmin;

/**
 * Deploys a project on a remote Convertigo server, as the deployment wizard of the Eclipse Studio: its
 * archive is made with the export options of the project, then sent to the server with the credentials of
 * one of its administrators.
 * <ul>
 * <li>projectName: the project to deploy</li>
 * <li>server: the server, as "host[:port]/convertigo"</li>
 * <li>https, trustAllCertificates: how to reach the server</li>
 * <li>user, password: an administrator of the server</li>
 * <li>pscServer: rather than the server and its administrator, the server N of the PSC of a desktop Studio, as the
 * deployment configurations the Eclipse Studio reads from it: its credentials stay in the engine</li>
 * <li>assembleXsl: true to assemble the XSL sheets, for the legacy web clipping projects</li>
 * <li>status: true to only tell the step reached by the deployment of the project in progress, state (uploading
 * or the state of the deployment on the server) and project (the one being deployed on the server)</li>
 * </ul>
 */
@ServiceDefinition(
		name = "Deploy",
		roles = { Role.WEB_ADMIN, Role.PROJECTS_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "projectName",
						description = "the name of the project to deploy",
						required = true
					),
				@ServiceParameterDefinition(
						name = "server",
						description = "the server, as host[:port]/convertigo",
						example = "myserver:28080/convertigo"
					),
				@ServiceParameterDefinition(
						name = "user",
						description = "the administrator of the server"
					),
				@ServiceParameterDefinition(
						name = "password",
						description = "the password of the administrator"
					),
				@ServiceParameterDefinition(
						name = "https",
						description = "true to reach the server with HTTPS",
						type = Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "trustAllCertificates",
						description = "true to trust all the certificates of the server",
						type = Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "assembleXsl",
						description = "true to assemble the XSL sheets, for the legacy web clipping projects",
						type = Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "pscServer",
						description = "the number of the server of the personal studio configuration to use instead of the server and its credentials",
						type = Type.INTEGER
					),
				@ServiceParameterDefinition(
						name = "status",
						description = "true to only tell the step reached by the deployment in progress of the project, with its text",
						type = Type.BOOLEAN
					)
		},
		returnValue = "the result of the deployment",
		description = "Deploys a project on a remote Convertigo server."
	)
public class Deploy extends JSonService {
	/** The step reached by the deployments in progress, as {state, deployed project, text}, by project name. */
	private static final Map<String, String[]> steps = new ConcurrentHashMap<>();

	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {
		var projectName = request.getParameter("projectName");
		if ("true".equals(request.getParameter("status"))) {
			var step = projectName == null ? null : steps.get(projectName);
			response.put("deploying", step != null);
			if (step != null) {
				response.put("state", step[0]);
				if (step[1] != null) {
					response.put("project", step[1]);
				}
				response.put("text", step[2]);
			}
			return;
		}
		var server = request.getParameter("server");
		var user = request.getParameter("user");
		var password = request.getParameter("password");
		var https = "true".equals(request.getParameter("https"));
		var trustAllCertificates = "true".equals(request.getParameter("trustAllCertificates"));
		var assembleXsl = "true".equals(request.getParameter("assembleXsl"));
		var pscServer = request.getParameter("pscServer");
		if (pscServer != null && !pscServer.isBlank()) {
			if (!Engine.isDesktopStudio()) {
				throw new ServiceException("Only a desktop Studio has a Personal Studio Configuration");
			}
			var psc = StudioPsc.decode();
			var index = Integer.parseInt(pscServer.trim());
			server = DeploymentKey.server.value(psc, index);
			user = DeploymentKey.adminUser.value(psc, index);
			password = DeploymentKey.adminPassword.value(psc, index);
			https = Boolean.parseBoolean(DeploymentKey.sslHttps.value(psc, index));
			trustAllCertificates = Boolean.parseBoolean(DeploymentKey.sslTrustCert.value(psc, index));
			assembleXsl |= Boolean.parseBoolean(DeploymentKey.assembleXsl.value(psc, index));
		}
		if (projectName == null || server == null || server.isBlank() || user == null || password == null) {
			throw new ServiceException("missing projectName, server, user or password parameter");
		}
		server = server.trim().replaceFirst("^https?://", "").replaceFirst("/+$", "");

		var project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(projectName);
		if (project == null) {
			throw new ServiceException("The project " + projectName + " does not exist.");
		}
		var options = ArchiveExportOption.load(project.getDirFile());
		File archive;
		try {
			archive = CarUtils.makeArchive(new File(Engine.PROJECTS_PATH, projectName + ".car"), project, options);
		} catch (Exception e) {
			throw new ServiceException("The archive of " + projectName + " cannot be made: " + e.getMessage(), e);
		}
		try {
			var remoteAdmin = new RemoteAdmin(server, https, trustAllCertificates);
			remoteAdmin.login(user, password);
			remoteAdmin.deployArchive(archive, assembleXsl, new RemoteAdmin.DeploymentListener() {
				@Override
				public void uploading() {
					steps.put(projectName, new String[] { "uploading", null, "Sending the archive to the Convertigo server" });
				}

				@Override
				public void deploying(String state, String deployingProject, int deployed, int projects) {
					steps.put(projectName, new String[] { state, deployingProject, RemoteAdmin.describeDeployment(state, deployingProject, deployed, projects) });
				}
			});
		} catch (Exception e) {
			throw new ServiceException("The deployment of " + projectName + " on " + server + " failed: " + e.getMessage(), e);
		} finally {
			steps.remove(projectName);
		}

		var base = (https ? "https://" : "http://") + server;
		response.put("done", true);
		response.put("dashboard", base + "/dashboard/" + projectName + "/backend/");
		if (new File(project.getDirFile(), "DisplayObjects/mobile/index.html").isFile()) {
			response.put("application", base + "/projects/" + projectName + "/DisplayObjects/mobile/");
		}
	}
}
