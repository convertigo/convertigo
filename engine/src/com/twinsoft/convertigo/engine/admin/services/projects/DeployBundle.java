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
import com.twinsoft.convertigo.engine.util.ProjectBundlePlan;
import com.twinsoft.convertigo.engine.util.ProjectBundleZip.Limits;
import com.twinsoft.convertigo.engine.util.ProjectDeploymentJobs;
import com.twinsoft.convertigo.engine.util.ProjectDeploymentJobs.Job;
import com.twinsoft.convertigo.engine.util.ProjectDeploymentJobs.Snapshot;

@ServiceDefinition(
		name = "DeployBundle",
		roles = { Role.WEB_ADMIN, Role.TRIAL, Role.PROJECTS_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "file",
						description = "a .car or .zip archive of a project; repeat the part for several archives; at least one is required unless status is given",
						type = ServiceParameterDefinition.Type.FILE,
						in = ServiceParameterDefinition.In.MULTIPART,
						multiple = true
					),
				@ServiceParameterDefinition(
						name = "bAssembleXsl",
						description = "true to assemble the XSL style sheets of the projects",
						type = ServiceParameterDefinition.Type.BOOLEAN,
						in = ServiceParameterDefinition.In.QUERY
					),
				@ServiceParameterDefinition(
						name = "async",
						description = "true to answer once the archives are received, with the id of their deployment",
						type = ServiceParameterDefinition.Type.BOOLEAN,
						in = ServiceParameterDefinition.In.QUERY
					),
				@ServiceParameterDefinition(
						name = "status",
						description = "the id of a deployment to tell, without archives; empty for the recent deployments",
						in = ServiceParameterDefinition.In.QUERY
					)
		},
		returnValue = "the result of each project, or the id of the deployment when async",
		description = "Deploys several project archives, in the order of their dependencies."
	)
public class DeployBundle extends XmlService {
	protected Limits limits() { return Limits.configured(); }

	protected Path createTemporaryDirectory() throws IOException {
		return Files.createTempDirectory("convertigo-project-upload-");
	}

	protected ProjectDeploymentJobs jobs() { return ProjectDeploymentJobs.shared(); }

	/** Runs a deployment after the answer of its upload. */
	protected void execute(Runnable deployment) { Engine.execute(deployment); }

	protected ProjectBundleDeployment.Completion install(String user, String name, Path archive, boolean assembleXsl) throws Exception {
		var deployment = Engine.theApp.databaseObjectsManager.installPreparedProjectArchive(archive.toString(), name);
		if (deployment == null) throw new IOException("The project could not be installed");
		return () -> {
			try {
				var project = deployment.load();
				if (project == null || !name.equals(project.getName())) throw new IOException("The loaded project differs from its descriptor");
				deployment.finish(assembleXsl);
				Deploy.completeDeployment(user, project);
				return project.migrationSaveError;
			} catch (Exception failure) {
				Engine.logAdmin.warn("Project bundle deployment stopped at " + name, failure);
				throw failure;
			}
		};
	}

	protected AutoCloseable openGroup(ProjectBundlePlan.Group group) {
		if (!group.cyclic()) return () -> {};
		return Engine.theApp.databaseObjectsManager.openProjectImportGroup(
				group.projects().stream().map(ProjectBundlePlan.ProjectInfo::name)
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
		var status = request.getParameter(Deployments.STATUS);
		if (status != null) {
			Deployments.status(jobs(), status, document);
			return;
		}
		if (!JakartaServletFileUploadSupport.isMultipartContent(request)) throw new IOException("A multipart project upload is required");
		var limits = limits();
		var temporary = createTemporaryDirectory();
		List<FileItem> items = List.of();
		boolean handedOver = false;
		try {
			var factory = new DiskFileItemFactory(16 * 1024, temporary.toFile());
			var upload = new ServletFileUpload(factory);
			// the archives share the upload size, if any, the multipart envelope comes on top of it
			AdminUploadLimits.configure(upload, limits.uploadBytes());
			upload.setFileCountMax(limits.uploads() + 8L);
			items = AdminUploadLimits.parse(upload, request);
			var uploads = new ArrayList<Deployments.Upload>();
			long uploadedBytes = 0;
			boolean assemble = Boolean.parseBoolean(request.getParameter("bAssembleXsl"));
			boolean async = Deployments.async(request);
			for (var item : items) {
				if (item.isFormField()) {
					if (item.getSize() > 4096) throw new IOException("Project upload options are too large");
					if (item.getFieldName().equals("bAssembleXsl")) assemble = Boolean.parseBoolean(item.getString("UTF-8"));
					if (item.getFieldName().equals(Deployments.ASYNC)) async = Boolean.parseBoolean(item.getString("UTF-8"));
				} else {
					String name = item.getName();
					if (name == null || !name.toLowerCase(Locale.ROOT).matches(".+\\.(car|zip)")) throw new IOException("Choose .car or .zip project archives");
					if (uploads.size() >= limits.uploads()) throw new IOException("Too many project archives");
					uploadedBytes += item.getSize();
					if (uploadedBytes > limits.uploadBytes()) throw AdminUploadLimits.tooLarge(uploadedBytes, limits.uploadBytes());
					uploads.add(Deployments.save(item, temporary.resolve("upload-" + uploads.size()), Deployments.baseName(name)));
				}
			}
			// the received parts are copied: only the archives stay in the directory of the deployment
			for (var item : items) item.delete();
			boolean assembleXsl = assemble;
			var user = Deployments.user(request);
			var files = uploads.stream().map(Deployments.Upload::path).toList();
			var submission = Deployments.submit(jobs(), this::execute, document, "DeployBundle", user, async, uploads, temporary,
					job -> deploy(job, files, temporary, assembleXsl, user));
			handedOver = submission.handedOver();
			if (!async) result(document, submission.snapshot());
		} finally {
			try {
				for (var item : items) item.delete();
			} finally {
				if (!handedOver) org.apache.commons.io.FileUtils.deleteDirectory(temporary.toFile());
			}
		}
	}

	/** Deploys the projects of the archives in the order of their dependencies, true if all were deployed. */
	boolean deploy(Job job, List<Path> files, Path temporary, boolean assembleXsl, String user) throws Exception {
		try (var prepared = ProjectBundleImport.prepare(files, temporary, limits())) {
			var warnings = new ArrayList<>(prepared.warnings());
			warnings.addAll(prepared.checkDependencies(this::projectAvailable));
			job.warnings(warnings);
			var projects = prepared.plan().projects();
			job.projects(projects.stream().map(project -> new ProjectDeploymentJobs.ProjectState(project.name(), project.version(),
					"pending", "", "")).toList());
			job.lock(projects.stream().map(ProjectBundlePlan.ProjectInfo::name).toList());
			job.running();
			var names = projects.stream().map(ProjectBundlePlan.ProjectInfo::name).toList();
			for (var name : names) warmupDeploying(name);
			List<ProjectBundleDeployment.Result> results;
			try {
				results = ProjectBundleDeployment.apply(prepared, new ProjectBundleDeployment.Installer() {
					@Override public ProjectBundleDeployment.Completion install(String name, Path archive) throws Exception {
						return DeployBundle.this.install(user, name, archive, assembleXsl);
					}
					@Override public AutoCloseable openGroup(ProjectBundlePlan.Group group) {
						return DeployBundle.this.openGroup(group);
					}
				}, new ProjectBundleDeployment.Listener() {
					@Override public void installing(String name) { job.project(name, "installing", null, null); }
					@Override public void loading(String name) { job.project(name, "loading", null, null); }
					@Override public void deployed(ProjectBundleDeployment.Result result) { job.project(result.name(), "deployed", result.warning(), ""); }
				});
			} finally {
				for (var name : names) warmupDeployed(name);
			}
			for (var result : results) job.project(result.name(), result.status().name().toLowerCase(Locale.ROOT), result.warning(), result.error());
			return results.stream().allMatch(result -> result.status() == ProjectBundleDeployment.Status.DEPLOYED);
		}
	}

	/** The result of a deployment run before the answer, as before deployments were recorded. */
	static void result(Document document, Snapshot snapshot) {
		for (var warning : snapshot.warnings()) ServiceUtils.addMessage(document, warning, "warning");
		var summary = document.createElement("deployment");
		summary.setAttribute("id", snapshot.id());
		summary.setAttribute("state", snapshot.state());
		summary.setAttribute("success", Boolean.toString(ProjectDeploymentJobs.SUCCEEDED.equals(snapshot.state())));
		document.getDocumentElement().appendChild(summary);
		for (var result : snapshot.projects()) {
			var project = document.createElement("project");
			project.setAttribute("name", result.name());
			project.setAttribute("version", result.version());
			project.setAttribute("status", result.status());
			if (!result.warning().isEmpty()) project.setAttribute("warning", result.warning());
			if (!result.detail().isEmpty()) project.setAttribute("detail", result.detail());
			summary.appendChild(project);
		}
	}
}
