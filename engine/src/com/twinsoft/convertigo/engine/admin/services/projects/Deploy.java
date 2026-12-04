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
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.SessionKey;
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

@ServiceDefinition(
		name = "Deploy",
		roles = { Role.WEB_ADMIN, Role.TRIAL, Role.PROJECTS_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "file",
						description = "the .car or .zip archive of the project",
						type = ServiceParameterDefinition.Type.FILE,
						in = ServiceParameterDefinition.In.MULTIPART,
						required = true
					),
				@ServiceParameterDefinition(
						name = "bAssembleXsl",
						description = "true to assemble the XSL style sheets of the project",
						type = ServiceParameterDefinition.Type.BOOLEAN,
						in = ServiceParameterDefinition.In.QUERY
					)
		},
		returnValue = "the result of the deployment",
		description = "Deploys a project archive."
	)
public class Deploy extends UploadService {

	boolean bAssembleXsl = false;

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
	protected void doUpload(HttpServletRequest request, Document document, FileItem item) throws Exception {
		if (!item.getName().endsWith(".car") && !item.getName().endsWith(".zip")) {
			ServiceUtils.addMessage(document, document.getDocumentElement(), "The deployment of the project "
					+ item.getName() + " has failed. The archive file is not valid (.car or .zip required).", "error", false);
		}

		super.doUpload(request, document, item);

		// Depending on client browsers, according to the documentation,
		// item.getName() can either return a full path file name, or
		// simply a file name.
		String projectArchive = item.getName();

		// Bugfix #1425
		int i = projectArchive.lastIndexOf('/');
		if (i == -1) {
			i = projectArchive.lastIndexOf('\\');
			if (i != -1) {
				projectArchive = projectArchive.substring(i + 1);
			}
		} else {
			projectArchive = projectArchive.substring(i + 1);
		}

		Project project = deployArchive(request, getRepository() + projectArchive, bAssembleXsl);
		String message = "The project '" + project.getName() + "' has been successfully deployed.";
		Engine.logAdmin.info(message);
		ServiceUtils.addMessage(document, document.getDocumentElement(), message, "message", false);
	}

	static Project deployArchive(HttpServletRequest request, String projectArchive, boolean assembleXsl) throws Exception {
		Project project = Engine.theApp.databaseObjectsManager.deployProject(projectArchive, true,
				assembleXsl);

		completeDeployment(request, project);
		return project;
	}

	static void completeDeployment(HttpServletRequest request, Project project) throws Exception {
		String projectName = project.getName();
		Engine.theApp.schemaManager.clearCache(projectName);
		Project.executeAutoStartSequences(projectName);
		SharedWorkspaceSyncManager.markProjectReload(projectName);

		if (Boolean.parseBoolean(
				EnginePropertiesManager.getProperty(PropertyName.NOTIFICATIONS_NOTIFY_PROJECT_DEPLOYMENT))) {

			final String fUser = (String) request.getSession().getAttribute(SessionKey.ADMIN_USER.toString());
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
	}

}
