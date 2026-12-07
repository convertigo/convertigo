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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import jakarta.servlet.http.HttpServletRequest;

import org.apache.commons.fileupload.FileItem;
import org.apache.commons.fileupload.disk.DiskFileItemFactory;
import org.apache.commons.fileupload.servlet.ServletFileUpload;
import org.w3c.dom.Document;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.XmlService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.In;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.admin.util.ServiceUtils;
import com.twinsoft.convertigo.engine.util.AdminUploadLimits;
import com.twinsoft.convertigo.engine.util.JakartaServletFileUploadSupport;
import com.twinsoft.convertigo.engine.util.ProjectBundleDeployment;
import com.twinsoft.convertigo.engine.util.ProjectBundleImport;
import com.twinsoft.convertigo.engine.util.ProjectBundleZip.Limits;

@ServiceDefinition(
		name = "DeployBundle",
		roles = { Role.WEB_ADMIN, Role.TRIAL, Role.PROJECTS_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "file",
						description = "a .car or .zip archive of a project; repeat the part for several archives",
						type = ServiceParameterDefinition.Type.FILE,
						in = ServiceParameterDefinition.In.MULTIPART,
						required = true,
						multiple = true
					),
				@ServiceParameterDefinition(
						name = "bAssembleXsl",
						description = "true to assemble the XSL style sheets of the projects",
						type = ServiceParameterDefinition.Type.BOOLEAN,
						in = ServiceParameterDefinition.In.QUERY
					)
		},
		returnValue = "the result of each project",
		description = "Deploys several project archives, in the order of their dependencies."
	)
public class DeployBundle extends XmlService {
	protected Limits limits() { return Limits.configured(); }

	protected Path createTemporaryDirectory() throws IOException {
		return Files.createTempDirectory("convertigo-project-upload-");
	}

	protected ProjectBundleDeployment.Completion install(HttpServletRequest request, String name, Path archive, boolean assembleXsl) throws Exception {
		var deployment = Engine.theApp.databaseObjectsManager.installPreparedProjectArchive(archive.toString(), name);
		if (deployment == null) throw new IOException("The project could not be installed");
		return () -> {
			try {
				var project = deployment.load();
				if (project == null || !name.equals(project.getName())) throw new IOException("The loaded project differs from its descriptor");
				deployment.finish(assembleXsl);
				Deploy.completeDeployment(request, project);
				return project.migrationSaveError;
			} catch (Exception failure) {
				Engine.logAdmin.warn("Project bundle deployment stopped at " + name, failure);
				throw failure;
			}
		};
	}

	protected AutoCloseable openGroup(com.twinsoft.convertigo.engine.util.ProjectBundlePlan.Group group) {
		if (!group.cyclic()) return () -> {};
		return Engine.theApp.databaseObjectsManager.openProjectImportGroup(
				group.projects().stream().map(com.twinsoft.convertigo.engine.util.ProjectBundlePlan.ProjectInfo::name)
						.collect(java.util.stream.Collectors.toSet()));
	}

	/**
	 * A project of the selection is deployed from now until its import: neither its runtime nor those of the projects
	 * using it are prepared meanwhile. A project imported before another one of the selection is replaced would else see
	 * the former version of that one prepared against its own new version.
	 */
	protected void warmupDeploying(String name) {
		com.twinsoft.convertigo.engine.flow.FlowRuntimeWarmup.projectDeploying(name);
	}

	/** The deployment of a project of the selection ended, imported or not: one not imported is prepared again. */
	protected void warmupDeployed(String name) {
		com.twinsoft.convertigo.engine.flow.FlowRuntimeWarmup.projectDeployed(name);
	}

	protected boolean projectAvailable(String name) {
		return Engine.theApp.databaseObjectsManager.existsProject(name);
	}

	@Override
	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
		if (!JakartaServletFileUploadSupport.isMultipartContent(request)) throw new IOException("A multipart project upload is required");
		var limits = limits();
		var temporary = createTemporaryDirectory();
		List<FileItem> items = List.of();
		try {
			var factory = new DiskFileItemFactory(16 * 1024, temporary.toFile());
			var upload = new ServletFileUpload(factory);
			// the archives share the upload size, if any, the multipart envelope comes on top of it
			AdminUploadLimits.configure(upload, limits.uploadBytes());
			upload.setFileCountMax(limits.uploads() + 8L);
			items = AdminUploadLimits.parse(upload, request);
			var files = new ArrayList<Path>();
			long uploadedBytes = 0;
			boolean assemble = Boolean.parseBoolean(request.getParameter("bAssembleXsl"));
			for (var item : items) {
				if (item.isFormField()) {
					if (item.getSize() > 4096) throw new IOException("Project upload options are too large");
					if (item.getFieldName().equals("bAssembleXsl")) assemble = Boolean.parseBoolean(item.getString("UTF-8"));
				} else {
					String name = item.getName();
					if (name == null || !name.toLowerCase(Locale.ROOT).matches(".+\\.(car|zip)")) throw new IOException("Choose .car or .zip project archives");
					if (files.size() >= limits.uploads()) throw new IOException("Too many project archives");
					uploadedBytes += item.getSize();
					if (uploadedBytes > limits.uploadBytes()) throw AdminUploadLimits.tooLarge(uploadedBytes, limits.uploadBytes());
					var target = temporary.resolve("upload-" + files.size());
					try (var input = item.getInputStream()) { Files.copy(input, target); }
					files.add(target);
				}
			}
			boolean assembleXsl = assemble;
			try (var prepared = ProjectBundleImport.prepare(files, temporary, limits)) {
				var warnings = new ArrayList<>(prepared.warnings());
				warnings.addAll(prepared.checkDependencies(this::projectAvailable));
				for (var warning : warnings) ServiceUtils.addMessage(document, warning, "warning");
				var names = prepared.plan().groups().stream().flatMap(group -> group.projects().stream())
						.map(com.twinsoft.convertigo.engine.util.ProjectBundlePlan.ProjectInfo::name).toList();
				for (var name : names) warmupDeploying(name);
				List<ProjectBundleDeployment.Result> results;
				try {
					results = ProjectBundleDeployment.apply(prepared, new ProjectBundleDeployment.Installer() {
						@Override public ProjectBundleDeployment.Completion install(String name, Path archive) throws Exception {
							return DeployBundle.this.install(request, name, archive, assembleXsl);
						}
						@Override public AutoCloseable openGroup(com.twinsoft.convertigo.engine.util.ProjectBundlePlan.Group group) {
							return DeployBundle.this.openGroup(group);
						}
					});
				} finally {
					for (var name : names) warmupDeployed(name);
				}
				var summary = document.createElement("deployment");
				boolean success = results.stream().allMatch(result -> result.status() == ProjectBundleDeployment.Status.DEPLOYED);
				summary.setAttribute("success", Boolean.toString(success));
				document.getDocumentElement().appendChild(summary);
				for (var result : results) {
					var project = document.createElement("project");
					project.setAttribute("name", result.name());
					project.setAttribute("version", result.version());
					project.setAttribute("status", result.status().name().toLowerCase(Locale.ROOT));
					if (!result.warning().isEmpty()) project.setAttribute("warning", result.warning());
					if (!result.error().isEmpty()) project.setAttribute("detail", result.error());
					summary.appendChild(project);
				}
			}
		} finally {
			try {
				for (var item : items) item.delete();
			} finally {
				org.apache.commons.io.FileUtils.deleteDirectory(temporary.toFile());
			}
		}
	}
}
