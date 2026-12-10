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
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Properties;

import javax.mail.Authenticator;
import javax.mail.Message;
import javax.mail.MessagingException;
import javax.mail.PasswordAuthentication;
import javax.mail.Session;
import javax.mail.Transport;
import javax.mail.internet.InternetAddress;
import javax.mail.internet.MimeMessage;
import jakarta.servlet.http.HttpServletRequest;

import org.apache.commons.fileupload.FileItem;
import org.w3c.dom.Document;

import com.twinsoft.convertigo.beans.core.MobileApplication;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.admin.services.UploadService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.In;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.admin.util.ServiceUtils;
import com.twinsoft.convertigo.engine.sync.SharedWorkspaceSyncManager;
import com.twinsoft.convertigo.engine.util.ProjectBundleImport;
import com.twinsoft.convertigo.engine.util.ProjectDeploymentJobs;
import com.twinsoft.convertigo.engine.util.ProjectDeploymentJobs.Job;
import com.twinsoft.convertigo.engine.util.StringUtils;
import com.twinsoft.convertigo.engine.util.ZipUtils;

@ServiceDefinition(
		name = "Deploy",
		roles = { Role.WEB_ADMIN, Role.TRIAL, Role.PROJECTS_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "file",
						description = "the .car or .zip archive of the project, required unless status is given",
						type = ServiceParameterDefinition.Type.FILE,
						in = ServiceParameterDefinition.In.MULTIPART
					),
				@ServiceParameterDefinition(
						name = "bAssembleXsl",
						description = "true to assemble the XSL style sheets of the project",
						type = ServiceParameterDefinition.Type.BOOLEAN,
						in = ServiceParameterDefinition.In.QUERY
					),
				@ServiceParameterDefinition(
						name = "async",
						description = "true to answer once the archive is received, with the id of its deployment",
						type = ServiceParameterDefinition.Type.BOOLEAN,
						in = ServiceParameterDefinition.In.QUERY
					),
				@ServiceParameterDefinition(
						name = "status",
						description = "the id of a deployment to tell, without archive; empty for the recent deployments",
						in = ServiceParameterDefinition.In.QUERY
					)
		},
		returnValue = "the result of the deployment, or the id of the deployment when async",
		description = "Deploys a project archive."
	)
public class Deploy extends UploadService {

	boolean bAssembleXsl = false;
	boolean async = false;

	protected ProjectDeploymentJobs jobs() { return ProjectDeploymentJobs.shared(); }

	/** Runs a deployment after the answer of its upload. */
	protected void execute(Runnable deployment) { Engine.execute(deployment); }

	private static String getNotificationSubject(String projectName, String user) {
		var prefix = EnginePropertiesManager.getProperty(PropertyName.NOTIFICATIONS_SUBJECT_PREFIX);
		return (prefix == null || prefix.isBlank() ? "" : prefix + " ") + "deployment of " + projectName + " by " + user;
	}

	private static String getProjectUrl(String projectName) {
		var urlPrefix = EnginePropertiesManager.getProperty(PropertyName.NOTIFICATIONS_PROJECT_URL_PREFIX);
		if (urlPrefix == null || urlPrefix.isBlank()) {
			urlPrefix = MobileApplication.getDefaultServerEnpoint();
		}
		if (urlPrefix.endsWith("/")) {
			urlPrefix = urlPrefix.substring(0, urlPrefix.length() - 1);
		}
		return urlPrefix + "/projects/" + projectName;
	}

	@Override
	protected String getRepository() {
		return Engine.PROJECTS_PATH + "/";
	}

	@Override
	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
		var status = request.getParameter(Deployments.STATUS);
		if (status != null) {
			Deployments.status(jobs(), status, document);
			return;
		}
		super.getServiceResult(request, document);
	}

	@Override
	protected void doUpload(HttpServletRequest request, Document document, FileItem item) throws Exception {
		if (!item.getName().endsWith(".car") && !item.getName().endsWith(".zip")) {
			ServiceUtils.addMessage(document, document.getDocumentElement(), "The deployment of the project "
					+ item.getName() + " has failed. The archive file is not valid (.car or .zip required).", "error", false);
		}

		// Depending on client browsers, according to the documentation,
		// item.getName() can either return a full path file name, or
		// simply a file name (bugfix #1425).
		String projectArchive = Deployments.baseName(item.getName());

		var temporary = Files.createTempDirectory("convertigo-project-upload-");
		boolean handedOver = false;
		try {
			var upload = Deployments.save(item, temporary.resolve("upload-0"), projectArchive);
			var user = Deployments.user(request);
			boolean assembleXsl = bAssembleXsl;
			// a bundle of several projects is deployed like by DeployBundle, any other archive as a single project
			boolean bundle = ProjectBundleImport.isBundle(upload.path());
			var submission = Deployments.submit(jobs(), this::execute, document, "Deploy", user, async, List.of(upload), temporary,
					bundle ? job -> new DeployBundle().deploy(job, List.of(upload.path()), temporary, assembleXsl, user)
							: job -> deploy(job, upload.path(), projectArchive, user, assembleXsl));
			handedOver = submission.handedOver();
			if (!async) {
				if (bundle) {
					DeployBundle.result(document, submission.snapshot());
				} else {
					for (var message : submission.snapshot().messages()) {
						ServiceUtils.addMessage(document, document.getDocumentElement(), message, "message", false);
					}
				}
			}
		} finally {
			if (!handedOver) org.apache.commons.io.FileUtils.deleteDirectory(temporary.toFile());
		}
	}

	/** Deploys a single project archive from the projects directory, as before deployments were recorded. */
	private boolean deploy(Job job, Path upload, String projectArchive, String user, boolean assembleXsl) throws Exception {
		String target = null;
		try {
			String name = ZipUtils.getProjectName(upload.toString());
			String normalized = StringUtils.normalize(name);
			target = name.equals(normalized) ? name : "project_" + normalized;
		} catch (Exception unreadable) {
			// the deployment tells why
		}
		if (target != null) {
			job.projects(List.of(new ProjectDeploymentJobs.ProjectState(target, "", "pending", "", "")));
			job.lock(List.of(target));
		}
		job.running();
		if (target != null) job.project(target, "installing", null, null);
		var archive = Path.of(getRepository(), projectArchive);
		Files.move(upload, archive, StandardCopyOption.REPLACE_EXISTING);
		try {
			Project project = deployArchive(user, archive.toString(), assembleXsl);
			String message = "The project '" + project.getName() + "' has been successfully deployed.";
			Engine.logAdmin.info(message);
			job.project(target != null ? target : project.getName(), "deployed", null, "");
			job.message(message);
			return true;
		} catch (Exception failure) {
			if (target != null) job.project(target, "failed", null, failure.getMessage() == null ? "" : failure.getMessage());
			throw failure;
		}
	}

	static Project deployArchive(String user, String projectArchive, boolean assembleXsl) throws Exception {
		Project project = Engine.theApp.databaseObjectsManager.deployProject(projectArchive, true,
				assembleXsl);

		completeDeployment(user, project);
		return project;
	}

	static void completeDeployment(String user, Project project) throws Exception {
		String projectName = project.getName();
		Engine.theApp.schemaManager.clearCache(projectName);
		Project.executeAutoStartSequences(projectName);
		SharedWorkspaceSyncManager.markProjectReload(projectName);

		if (Boolean.parseBoolean(
				EnginePropertiesManager.getProperty(PropertyName.NOTIFICATIONS_NOTIFY_PROJECT_DEPLOYMENT))) {

			final String fUser = user;
			final String fProjectName = projectName;

			Engine.execute(new Runnable() {
				public void run() {
					try {
						Properties props = new Properties();
						String smtpServer = EnginePropertiesManager.getProperty(PropertyName.NOTIFICATIONS_SMTP_HOST);
						String smtpPort = EnginePropertiesManager.getProperty(PropertyName.NOTIFICATIONS_SMTP_PORT);
						String smtpUsername = EnginePropertiesManager.getProperty(PropertyName.NOTIFICATIONS_SMTP_USER);
						String smtpPassword = EnginePropertiesManager
								.getProperty(PropertyName.NOTIFICATIONS_SMTP_PASSWORD);
						props.put("mail.transport.protocol", "smtps");
						props.put("mail.smtps.host", smtpServer);
						props.put("mail.smtps.port", smtpPort);
						props.put("mail.smtps.auth", "true");
						props.put("mail.smtps.ssl.protocols", "TLSv1.2");

						// Initializing
						Session mailSession = Session.getInstance(props, new Authenticator() {

							@Override
							protected PasswordAuthentication getPasswordAuthentication() {
								return new PasswordAuthentication(smtpUsername, smtpPassword);
							}
						});
						MimeMessage message = new MimeMessage(mailSession);
						var sender = new InternetAddress(EnginePropertiesManager.getProperty(PropertyName.NOTIFICATIONS_SENDER_EMAIL));
						message.setFrom(sender);
						message.setSender(sender);
						message.addRecipient(Message.RecipientType.TO, new InternetAddress(
								EnginePropertiesManager.getProperty(PropertyName.NOTIFICATIONS_TARGET_EMAIL)));
						message.setSubject(getNotificationSubject(fProjectName, fUser));
						message.setText(message.getSubject() + "\n" + getProjectUrl(fProjectName));
						Transport transport = mailSession.getTransport("smtps");
						transport.connect(smtpServer, Integer.parseInt(smtpPort), smtpUsername, smtpPassword);
						transport.sendMessage(message, message.getAllRecipients());
						transport.close();
					} catch (MessagingException e1) {
					}
				}
			});
		}

	}

	@Override
	protected void handleFormFields(HttpServletRequest request) {
		bAssembleXsl = Boolean.parseBoolean(request.getParameter("bAssembleXsl"));
		async = Deployments.async(request);
	}

	@Override
	protected void handleFormField(FileItem field) throws Exception {
		// the options can also come in the body, like for DeployBundle
		if (field.getSize() > 4096) throw new IOException("Project upload options are too large");
		if (field.getFieldName().equals("bAssembleXsl")) bAssembleXsl = Boolean.parseBoolean(field.getString("UTF-8"));
		if (field.getFieldName().equals(Deployments.ASYNC)) async = Boolean.parseBoolean(field.getString("UTF-8"));
	}

}
