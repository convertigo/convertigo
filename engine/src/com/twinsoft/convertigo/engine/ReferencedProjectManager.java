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

package com.twinsoft.convertigo.engine;

import java.io.File;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.Map;
import java.util.Set;

import org.apache.http.client.HttpResponseException;
import org.codehaus.jettison.json.JSONObject;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.beans.BeansDefaultValues;
import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.Reference;
import com.twinsoft.convertigo.beans.ngx.components.ApplicationComponent;
import com.twinsoft.convertigo.beans.references.ProjectSchemaReference;
import com.twinsoft.convertigo.engine.util.FileUtils;
import com.twinsoft.convertigo.engine.util.GitUtils;
import com.twinsoft.convertigo.engine.util.HttpUtils;
import com.twinsoft.convertigo.engine.util.ProjectUrlParser;
import com.twinsoft.convertigo.engine.util.StringUtils;
import com.twinsoft.convertigo.engine.util.YamlConverter;
import com.twinsoft.convertigo.engine.util.XMLUtils;
import com.twinsoft.convertigo.engine.util.ZipUtils;

public class ReferencedProjectManager {
	private Map<File, Object> dirLock = new HashMap<>();
	private Map<String, Long> lastFetch = Collections.synchronizedMap(new HashMap<>());

	static public String getTemplateUrl(String projectName) {
		return "https://github.com/convertigo/c8oprj-mobilebuilder-tpl/archive/" + projectName + ".zip";
	}

	private Object getLock(File dir) {
		synchronized (dirLock) {
			Object lock = dirLock.get(dir);
			if (lock == null) {
				dirLock.put(dir, lock = new Object());
			}
			return lock;
		}
	}

	public boolean check() {
		var todo = new LinkedList<ProjectUrlParser>();
		var done = new HashSet<String>();
		var loaded = false;
		for (var projectName: Engine.theApp.databaseObjectsManager.getAllProjectNamesList()) {
			try {
				todo.addAll(parsers(Engine.theApp.databaseObjectsManager.getOriginalProjectByName(projectName, false)));
			} catch (Exception e) {
				Engine.logEngine.debug("(ReferencedProjectManager) " + projectName + " failed to load for check: " + e);
			}
		}
		while (!todo.isEmpty()) {
			var parser = todo.poll();
			var projectName = parser.getProjectName();
			if (!done.add(projectName)) {
				continue;
			}

			try {
				var project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(parser.getProjectName(), false);
				Project nProject = importProject(parser);
				if (nProject != null && nProject != project) {
					todo.addAll(parsers(nProject));
					loaded = true;
				}
			} catch (Exception e) {
				Engine.logEngine.debug("(ReferencedProjectManager) " + parser.getProjectUrl() + " failed to load for check: " + e);
			}
		}

		return loaded;
	}

	private Collection<ProjectUrlParser> parsers(Project project) {
		var parsers = new LinkedList<ProjectUrlParser>();
		if (project != null) {
			for (var ref: project.getReferenceList()) {
				if (ref instanceof ProjectSchemaReference pref) {
					var parser = pref.getParser();
					if (parser.getGitUrl() != null) {
						parsers.add(parser);
					}
				}
			}
		}
		return parsers;
	}

	public ProjectSchemaReference getReferenceFromProject(Project project, String projectName) throws EngineException {
		ProjectSchemaReference prjRef = null;
		for (Reference ref: project.getReferenceList()) {
			if (ref instanceof ProjectSchemaReference) {
				prjRef = (ProjectSchemaReference) ref;
				if (projectName.equals(prjRef.getParser().getProjectName())) {
					break;
				} else {
					prjRef = null;
				}
			}
		}

		if (prjRef == null) {
			prjRef = new ProjectSchemaReference();
			if (projectName.startsWith("mobilebuilder_tpl_")) {
				prjRef.setProjectName(projectName + "=" + getTemplateUrl(projectName));
			} else {
				prjRef.setProjectName(projectName);
			}
			project.add(prjRef);
			project.changed();
			project.hasChanged = true;
		}

		return prjRef;
	}

	public Project importProjectFrom(Project project, String projectName) throws Exception {
		Project targetProject = project.getName().equals(projectName) ? project : Engine.theApp.databaseObjectsManager.getOriginalProjectByName(projectName, false);
		if (targetProject == null) {
			ProjectSchemaReference ref = getReferenceFromProject(project, projectName);
			if (ref != null) {
				targetProject = importProject(ref.getParser());
			}
		}
		return targetProject;
	}

	public Project importProject(ProjectUrlParser parser) throws Exception {
		return importProject(parser, false);
	}

	public Project importProject(ProjectUrlParser parser, boolean force) throws Exception {
		return importProject(parser, force, false);
	}
	
	public Project importProject(ProjectUrlParser parser, boolean force, boolean newPriorities) throws Exception {
		String projectName = parser.getProjectName();
		// a Studio, the Eclipse one or an engine that allows the web Studio, never pulls its referenced projects by
		// itself: the reset to their remote branch would lose the changes made there; the user updates them
		boolean update = force || (parser.isAutoPull() && !Engine.isWebStudioAllowed());
		Project project = null;
		try {
			project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(projectName, false);
		} catch (EngineException e) {
			if (!update || parser.getGitRepo() == null) {
				throw e;
			}
			Engine.logEngine.warn("(ReferencedProjectManager) " + projectName + " cannot be loaded, look for its next version", e);
		}
		if (project == null && Engine.theApp.databaseObjectsManager.isImportingByCurrentThread(projectName)) {
			// cyclic reference: the project is already being loaded up the stack, don't clone or deploy another copy
			Engine.logEngine.debug("(ReferencedProjectManager) " + projectName + " is being loaded by this thread, skip its reference");
			return null;
		}
		File dir = null;
		File prjDir = null;
		boolean cloneDone = false;
		Project outdated = null;
		// a name that is no name of project, as the name of its repository the Marketplace copies, names nothing:
		// the project keeps its own name
		boolean projectNamed = StringUtils.normalize(projectName).equals(projectName);
		if (parser.getGitRepo() == null) {
			if ((!force && project != null) || parser.getGitUrl() == null) {
				return project;
			} else {
				return Engine.theApp.databaseObjectsManager.deployProject(parser.getGitUrl(), projectNamed ? projectName : null, true, false, newPriorities);
			}
		}
		if (project != null) {
			prjDir = project.getDirFile();
			dir = GitUtils.getWorkingDir(project.getDirFile());
			if (dir != null) {
				Engine.logEngine.debug("(ReferencedProjectManager) " + projectName + " has repo " + dir);
			} else {
				Engine.logEngine.debug("(ReferencedProjectManager) " + projectName + " exists without repo");
			}
		} else {
			File gitContainer = GitUtils.getGitContainer();
			String suffix = parser.getGitBranch() != null ? "_" + parser.getGitBranch() : "";
			dir = new File(gitContainer, parser.getGitRepo() + suffix);
			synchronized (getLock(dir)) {
				if (dir.exists()) {
					if (GitUtils.asRemoteAndBranch(dir, parser.getGitUrl(), parser.getGitBranch())) {
						Engine.logEngine.info("(ReferencedProjectManager) folder has remote " + parser.getGitUrl());
					} else {
						Engine.logEngine.info("(ReferencedProjectManager) folder hasn't remote " + parser.getGitUrl());
						int i = 1;
						suffix += "_";
						while (i > 0 && (dir = new File(gitContainer, parser.getGitRepo() + suffix + i++)).exists()) {
							if (GitUtils.asRemoteAndBranch(dir, parser.getGitUrl(), parser.getGitBranch())) {
								i = 0;
							}
						}
						Engine.logEngine.info("(ReferencedProjectManager) new folder " + dir);
					}
				}
				if (!dir.exists()) {
					GitUtils.clone(parser.getGitUrl(), parser.getGitBranch(), dir);
					cloneDone = true;
					lastFetch.put(parser.getProjectName(), System.currentTimeMillis() + 20000);
				} else {
					Engine.logEngine.info("(ReferencedProjectManager) Use repo " + dir);
				}
			}
			if (parser.getProjectPath() != null) {
				prjDir = new File(dir, parser.getProjectPath());
			} else {
				prjDir = dir;
			}
		}
		if (dir != null) {
			if (!cloneDone && update) {
				synchronized (getLock(dir)) {
					var lf = lastFetch.get(parser.getProjectName());
					var now = System.currentTimeMillis();
					if (!force && lf != null && now < lf && project != null) {
						Engine.logEngine.info("(ReferencedProjectManager) Referenced project fetch skip: " + project);
						return project;
					}
					String exRev = GitUtils.getRev(dir);
					GitUtils.fetch(dir);
					GitUtils.reset(dir, parser.getGitBranch());
					String newRev = GitUtils.getRev(dir);
					if (!exRev.equals(newRev)) {
						outdated = project;
						project = null;
					}
					lastFetch.put(parser.getProjectName(), now + 20000);
				}
			}
			if (project == null) {
				if (outdated != null && !Engine.isStudioMode()) {
					Engine.theApp.databaseObjectsManager.keepUnsavedChanges(outdated.getName(), false);
					Engine.theApp.databaseObjectsManager.clearCache(outdated.getName());
				}
				project = Engine.theApp.databaseObjectsManager.importProject(new File(prjDir, "c8oProject.yaml"), false);
				if (project != null && projectNamed && !projectName.equals(project.getName())) {
					throw new EngineException("Referenced name is '" + projectName + "' but loaded project is '" + project.getName() + "'");
				}
				Engine.logEngine.info("(ReferencedProjectManager) Referenced project is loaded: " + project);
			}
		}
		return project;
	}

	public void check(File projectFile) {
		check(projectFile, Engine.theApp.databaseObjectsManager);
	}

	void check(File projectFile, DatabaseObjectsManager owner) {
		try {
			String source = ProjectImportGroup.current(owner) == null ? null : DatabaseObjectsManager.getProjectName(projectFile);
			for (var ref: references(projectFile)) {
				if (ProjectImportGroup.skipsReference(owner, source, ref.getParser().getProjectName())) continue;
				try {
					importProject(ref.getParser());
				} catch (Exception e) {
					if (e.getCause() instanceof HttpResponseException) {
						Engine.logEngine.error("Failed to load " + ref.getProjectName() + "\n" + e.getCause().getMessage());
					} else {
						Engine.logEngine.error("Failed to load " + ref.getProjectName(), e);
					}
				}
			}
		} catch (Exception e) {
			Engine.logEngine.warn("(ReferencedProjectManager) Failed to check " + projectFile + " [" + e.getClass().getSimpleName() + "] " + e.getMessage());
		}
	}

	public static Set<ProjectSchemaReference> references(File file) throws Exception {
		if (file.getName().endsWith(".xml")) {
			var doc = XMLUtils.parseDOM(file);
			var refs = new HashSet<ProjectSchemaReference>();
			var nodes = doc.getElementsByTagName("reference");
			for (int i = 0; i < nodes.getLength(); i++) {
				var node = (Element) nodes.item(i);
				if (node.getAttribute("classname").equals(ProjectSchemaReference.class.getName()))
					refs.add((ProjectSchemaReference) DatabaseObject.read(node));
			}
			return refs;
		}
		if (!file.getName().endsWith(".yaml")) {
			return Collections.emptySet();
		}
		var doc = YamlConverter.readYaml(file, true);
		var nl = doc.getElementsByTagName("bean");
		boolean hasReferences = false;
		for (int i = 0; i < nl.getLength();) {
			var n = (Element) nl.item(i);
			var key = n.getAttribute("yaml_key");
			if (key == null || !(key.contains("[core.Project]") || key.contains("[references.ProjectSchemaReference"))) {
				n.getParentNode().removeChild(n);
			} else {
				hasReferences |= key.contains("[references.ProjectSchemaReference");
				i++;
			}
		}
		if (!hasReferences) {
			return Collections.emptySet();
		}
		doc = BeansDefaultValues.unshrinkProject(doc);
		nl = doc.getElementsByTagName("reference");
		var refs = new HashSet<ProjectSchemaReference>(nl.getLength());
		for (int i = 0; i < nl.getLength(); i++) {
			var n = nl.item(i);
			var ref = (ProjectSchemaReference) DatabaseObject.read(n);
			refs.add(ref);
		}
		return refs;
	}

	protected void checkForIonicTemplate(String projectName, File projectFile) {
		try {
			if (projectFile != null && projectFile.exists()) {
				File projectDir = projectFile.getParentFile();
				File ionicTplDir = new File(projectDir, "ionicTpl");
				// this is a ionic builder template
				if (ionicTplDir.exists() && ionicTplDir.isDirectory()) {
					// this is a ngx ionic builder template
					if (new File(ionicTplDir,"angular.json").exists()) {

						// if template's ion folder does not exist: get and copy default one
						File versionJson = new File(ionicTplDir,"version.json");
						if (versionJson.exists()) {
							String tplVersion = null;
							try {
								String tsContent = FileUtils.readFileToString(versionJson, "UTF-8");
								JSONObject jsonOb = new JSONObject(tsContent);
								tplVersion = jsonOb.getString("version");
							} catch (Exception e) {
								Engine.logEngine.warn("(ReferencedProjectManager) Could not retrieve template's version for " + projectName);
							}

							File ngxIonObjects = new File(ionicTplDir,"ion/ion_objects.json");
							if (tplVersion != null && !ngxIonObjects.exists()) {
								String v = tplVersion;
								File ionZipFile = null;
								boolean delete = false;
								try {
									v = tplVersion.substring(0, 3);
									ionZipFile = new File(Engine.TEMPLATES_PATH, "ionic/"+ v + "/ion.zip");
									if (Engine.isCliMode() || !ionZipFile.exists() ) {
										ionZipFile = File.createTempFile("ion-" + v + "-", ".zip");
										var url = "https://github.com/convertigo/convertigo/raw/refs/tags/8.3.0/eclipse-plugin-studio/tomcat/webapps/convertigo/templates/ionic/" + v + "/ion.zip";
										Engine.logEngine.info("(ReferencedProjectManager) Trying to download default "+ v +" ionic objects from " + url + " to " + ionZipFile);
										HttpUtils.downloadFile(url, ionZipFile);
										delete = true;
									}
									if (ionZipFile.exists()) {
										Engine.logEngine.info("(ReferencedProjectManager) Copying default "+ v +" ionic objects in template for " + projectName);
										ZipUtils.expandZip(ionZipFile.getAbsolutePath(), ionicTplDir.getAbsolutePath());
									} else {
										Engine.logEngine.warn("(ReferencedProjectManager) Could not retrieve default "+ v +" ionic objects for " + projectName);
									}
								} catch(Exception e) {
									Engine.logEngine.warn("(ReferencedProjectManager) Could not retrieve default "+ v +" ionic objects for " + projectName);
								} finally {
									if (delete && ionZipFile != null) {
										FileUtils.deleteQuietly(ionZipFile);
									}
								}
							}
						}

						// this template has its own ion_objects.json file
						File ngxIonObjects = new File(ionicTplDir,"ion/ion_objects.json");
						if (ngxIonObjects.exists()) {
							Engine.logEngine.info("(ReferencedProjectManager) Found ionic objects in template for " + projectName);
							com.twinsoft.convertigo.beans.ngx.components.dynamic.ComponentManager
							.addIonicTemplateProject(projectName, projectDir);
							Engine.execute(() -> {
								var dbom = Engine.theApp.databaseObjectsManager;
								for (var name: dbom.getAllProjectNamesList(true)) {
									if (name.equals(projectName)) {
										continue;
									}
									try {
										var prj = dbom.getCachedProject(name);
										if (prj != null && prj.getMobileApplication() != null && prj.getMobileApplication().getApplicationComponent() != null) {
											var app = prj.getMobileApplication().getApplicationComponent();
											if (app instanceof ApplicationComponent && app.getTplProjectName().equals(projectName)) {
												Engine.logEngine.debug("(ReferencedProjectManager) Reloading project " + name + " ("+ prj.hashCode() +")");
												dbom.getStudioProjects().reloadProject(name);
											}
										}
									} catch (Exception e) {
										Engine.logEngine.warn("(ReferencedProjectManager) Failed to reload project " + name + " [" + e.getClass().getSimpleName() + "] " + e.getMessage());
									}
								}
							});
						}
					}
				}
			}
		} catch (Exception e) {
			Engine.logEngine.warn("(ReferencedProjectManager) Failed to check for ionic template of " + projectName + " [" + e.getClass().getSimpleName() + "] " + e.getMessage());
		}
	}
}
