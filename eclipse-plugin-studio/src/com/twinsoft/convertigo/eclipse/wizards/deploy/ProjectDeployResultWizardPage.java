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

package com.twinsoft.convertigo.eclipse.wizards.deploy;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jface.operation.IRunnableWithProgress;
import org.eclipse.jface.wizard.WizardPage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.PaintEvent;
import org.eclipse.swt.events.PaintListener;
import org.eclipse.swt.widgets.Composite;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.eclipse.ConvertigoPlugin;
import com.twinsoft.convertigo.eclipse.DeploymentConfiguration;
import com.twinsoft.convertigo.eclipse.DeploymentConfigurationReadOnly;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.enums.ArchiveExportOption;
import com.twinsoft.convertigo.engine.events.StudioEvent;
import com.twinsoft.convertigo.engine.events.StudioEventListener;
import com.twinsoft.convertigo.engine.util.CarUtils;
import com.twinsoft.convertigo.engine.util.RemoteAdmin;

class ProjectDeployResultWizardPage extends WizardPage {
	/** The progress of a deployment, out of 100: the archive created, the server reached and the archive sent, then the projects deployed. */
	private static final int ARCHIVE_CREATED = 10, SERVER_SET = 15, CONNECTED = 20, ARCHIVE_SENT = 40, PROJECTS_DEPLOYED = 95, DEPLOYED = 100;

	private Project project = null;
	private boolean deployDone = false;
	private int progress = 0;

	private ProjectDeployResultComposite composite = null;
	private boolean canProcess = false;
	
	private Set<ArchiveExportOption> archiveExportOptions;
	private String convertigoServer;
	private boolean isHttps;
	private boolean trustAllCertificates;
	private String convertigoUserName;
	private String convertigoUserPassword;
	private boolean bAssembleXsl;

	private String getBaseUrl() {
		return (isHttps ? "https" : "http") + "://" + convertigoServer;
	}

	private String getProjectDashboardBackendUrl(String projectName) {
		return getBaseUrl() + "/dashboard/" + projectName + "/backend/";
	}

	private String getProjectMobileUrl(String projectName) {
		return getBaseUrl() + "/projects/" + projectName + "/DisplayObjects/mobile/";
	}
	
	ProjectDeployResultWizardPage(Project project) {
		super("ProjectDeployResultWizardPage", "Deployment result", null);
		this.project = project;
	}

	@Override
	public void createControl(Composite parent) {
		composite = new ProjectDeployResultComposite(parent, SWT.NONE);
		composite.addPaintListener(new PaintListener() {
			@Override
			public void paintControl(PaintEvent e) {
				if (canProcess) {
					canProcess = false;
					parent.getDisplay().asyncExec(() -> {
						doDeploy();
					});
				}
			}
		});
		
		setControl(composite);
		
	}

	private void doDeploy() {
		setDeployDone(false);
		if (composite != null) {
			composite.reset();
		}
		try {
			getWizard().getContainer().run(true, true, runnable);
		} catch (Exception e) {
			deployFailed(e, false);
		} finally {
			setPageComplete(deployDone);
		}
	}

	/** Shows the failure, or the cancel asked by the user, in the page and logs it, without a dialog. */
	private void deployFailed(Throwable e, boolean canceled) {
		if (e instanceof InvocationTargetException && e.getCause() != null) {
			e = e.getCause();
		}
		setDeployDone(false);
		if (canceled) {
			updateLabelText("Canceled.\n\n" + describe(e));
			ConvertigoPlugin.logInfo("Deployment canceled: " + describe(e));
		} else {
			updateLabelText("Deployment failed!\n\n" + describe(e));
			ConvertigoPlugin.logException(e, "Unable to deploy project!", false);
		}
	}

	/** Moves the progress bar up to a step of the deployment, never back. */
	private void advance(IProgressMonitor monitor, int step) {
		if (step > progress) {
			monitor.worked(step - progress);
			progress = step;
		}
	}

	/** Stops a deployment canceled before the upload of its archive. */
	private static void checkCanceled(IProgressMonitor monitor) throws InterruptedException {
		if (monitor.isCanceled()) {
			throw new InterruptedException("The deployment has been canceled before the upload of the archive, the server deploys nothing");
		}
	}

	/** The message of the failure, and the one of its cause if it adds something, without stack trace. */
	private static String describe(Throwable e) {
		String message = e.getMessage();
		if (message == null || message.isBlank()) {
			message = e.getClass().getSimpleName();
		}
		Throwable cause = e.getCause();
		if (cause != null && cause != e) {
			String causeMessage = cause.getMessage();
			if (causeMessage != null && !causeMessage.isBlank() && !message.contains(causeMessage)) {
				message += "\n" + causeMessage;
			}
		}
		return message.trim();
	}
	
	private IRunnableWithProgress runnable = new IRunnableWithProgress() {
	    public void run(IProgressMonitor monitor) throws InterruptedException {
	    	try {
				boolean doubleFound = false;

				Set<String> deploymentConfigurationNames = new HashSet<>();
				deploymentConfigurationNames = ConvertigoPlugin.deploymentConfigurationManager.getAllDeploymentConfigurationNames();
				String currentProjectName = ConvertigoPlugin.projectManager.currentProjectName;

				for (String deploymentConfigurationName: deploymentConfigurationNames) {
					DeploymentConfiguration deploymentConfiguration = null;
					if (convertigoServer.equals(deploymentConfigurationName)) {
						deploymentConfiguration = ConvertigoPlugin.deploymentConfigurationManager.get(deploymentConfigurationName);
						if (deploymentConfiguration != null && !(deploymentConfiguration instanceof DeploymentConfigurationReadOnly)) {
							deploymentConfiguration.setBAssembleXsl(bAssembleXsl);
							deploymentConfiguration.setBHttps(isHttps);
							deploymentConfiguration.setUsername(convertigoUserName);
							deploymentConfiguration.setUserpassword(convertigoUserPassword);
							deploymentConfiguration.setBTrustAllCertificates(trustAllCertificates);
							doubleFound = true;
							ConvertigoPlugin.deploymentConfigurationManager.setDefault(currentProjectName, deploymentConfiguration.getServer());
						}
					}
				}

				if (!doubleFound) {
					DeploymentConfiguration dc = new DeploymentConfiguration(
							convertigoServer,
							convertigoUserName,
							convertigoUserPassword,
							isHttps,
							trustAllCertificates,
							bAssembleXsl
							);
					
					ConvertigoPlugin.deploymentConfigurationManager.add(dc);
					ConvertigoPlugin.deploymentConfigurationManager.setDefault(currentProjectName, dc.getServer());
				}

				File projectDir = new File(ConvertigoPlugin.projectManager.currentProject.getDirPath() + "/_private");
				if (!projectDir.exists()) {
					ConvertigoPlugin.logInfo("Creating \"_private\" project directory");
					try {
						projectDir.mkdirs();
					}
					catch(Exception e) {
						String message = java.text.MessageFormat.format(
								"Unable to create the private project directory \"{0}\"..",
								new Object[] { ConvertigoPlugin.projectManager.currentProject.getName() }
								);
						throw new com.twinsoft.convertigo.engine.EngineException(message);
					}
				}

				ConvertigoPlugin.deploymentConfigurationManager.save();
				
	    		progress = 0;
	    		monitor.beginTask("Deploying", DEPLOYED);
	    		
				monitor.subTask("Archive creation");
				ConvertigoPlugin.logDebug("Creation of the archive...");
				File file;
				try {
					file = CarUtils.makeArchive(new File(Engine.PROJECTS_PATH, project.getName() + ".car"), project, archiveExportOptions);
				} catch(com.twinsoft.convertigo.engine.EngineException e) {
					throw new com.twinsoft.convertigo.engine.EngineException("The archive creation has failed: (EngineException) "+ e.getMessage());
				}
				advance(monitor, ARCHIVE_CREATED);
				ConvertigoPlugin.logDebug("Archive successfully generated!");
				checkCanceled(monitor);

				monitor.subTask("Authenticating to the Convertigo server");
				RemoteAdmin remoteAdmin = new RemoteAdmin(convertigoServer, isHttps, trustAllCertificates);
				advance(monitor, SERVER_SET);
				
				monitor.subTask("Connection to the Convertigo server");
				ConvertigoPlugin.logDebug("Trying to connect to the Convertigo remote server...");
				ConvertigoPlugin.logDebug("Username: " + convertigoUserName);
				ConvertigoPlugin.logDebug("Password: " + "**************");
				remoteAdmin.login(convertigoUserName, convertigoUserPassword);
				advance(monitor, CONNECTED);
				checkCanceled(monitor);
				
				remoteAdmin.deployArchive(file, bAssembleXsl, new RemoteAdmin.DeploymentListener() {
					@Override
					public void uploading() {
						monitor.subTask("Sending the archive to the Convertigo server");
					}

					@Override
					public void deploying(String state, String deployingProject, int deployed, int projects) {
						monitor.subTask(RemoteAdmin.describeDeployment(state, deployingProject, deployed, projects));
						advance(monitor, ARCHIVE_SENT + (projects > 0 ? (PROJECTS_DEPLOYED - ARCHIVE_SENT) * deployed / projects : 0));
					}

					@Override
					public boolean isCanceled() {
						return monitor.isCanceled();
					}
				});
				advance(monitor, DEPLOYED);
				
				String projectName = ConvertigoPlugin.projectManager.currentProject.getName();
				String dashboardBackendUrl = getProjectDashboardBackendUrl(projectName);
				StringBuilder links = new StringBuilder();
				links.append("Your project has been successfully deployed.\n\n");
				links.append("Backend dashboard:\n");
				links.append("<a href=\"").append(dashboardBackendUrl).append("\">").append(dashboardBackendUrl).append("</a>");
				if (new File(project.getDirFile(), "DisplayObjects/mobile/index.html").isFile()) {
					String mobileUrl = getProjectMobileUrl(projectName);
					links.append("\n\nFrontend application:\n");
					links.append("<a href=\"").append(mobileUrl).append("\">").append(mobileUrl).append("</a>");
				}
				updateLinkText(links.toString());
				
				setDeployDone(true);
				ConvertigoPlugin.logDebug("Deployment successfull!");
				Engine.theApp.eventManager.dispatchEvent(new StudioEvent(StudioEvent.DEPLOYMENT, project.getName()), StudioEventListener.class);
				
	    	} catch (Throwable e) {
				deployFailed(e, e instanceof InterruptedException || RemoteAdmin.isCanceled(e));
			} finally {
	    		monitor.done();
	    	}
	    }
	};
	
	protected void setOptionsData(HashMap<String, Object> data) {
		this.archiveExportOptions = ArchiveExportOption.load(project.getDirFile());
		this.convertigoServer = (String) data.get("convertigoServer");
		this.convertigoUserName = (String) data.get("convertigoUserName");
		this.convertigoUserPassword = (String) data.get("convertigoUserPassword");
		this.isHttps = (Boolean) data.get("isHttps");
		this.trustAllCertificates = (Boolean) data.get("trustAllCertificates");
		this.bAssembleXsl = (Boolean) data.get("bAssembleXsl");
		
		canProcess = true;
	}
	
	private void setDeployDone(boolean done) {
		this.deployDone = done;
	}
	
	private void updateLabelText(String message) {
		if (composite != null) {
			composite.updateLabelText(message);
		}
	}
	
	private void updateLinkText(String text) {
		if (composite != null) {
			composite.updateLinkText(text);
		}
	}

	@Override
	public boolean isPageComplete() {
		return deployDone;
	}
}
