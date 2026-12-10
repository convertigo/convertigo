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

import java.io.BufferedReader;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;
import org.apache.commons.cli.help.HelpFormatter;
import org.apache.commons.httpclient.HttpMethod;
import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.log4j.Level;
import org.apache.log4j.Logger;

import com.google.common.io.Files;
import com.twinsoft.convertigo.beans.core.MobileApplication;
import com.twinsoft.convertigo.beans.core.MobilePlatform;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.Reference;
import com.twinsoft.convertigo.beans.mobileplatforms.IOs;
import com.twinsoft.convertigo.beans.references.ProjectSchemaReference;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.admin.services.mobiles.GetBuildStatus;
import com.twinsoft.convertigo.engine.admin.services.mobiles.GetPackage;
import com.twinsoft.convertigo.engine.admin.services.mobiles.LaunchBuild;
import com.twinsoft.convertigo.engine.admin.services.mobiles.MobileResourceHelper;
import com.twinsoft.convertigo.engine.enums.ArchiveExportOption;
import com.twinsoft.convertigo.engine.enums.MobileBuilderBuildMode;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;
import com.twinsoft.convertigo.engine.enums.NgxBuilderBuildMode;
import com.twinsoft.convertigo.engine.localbuild.BuildLocally;
import com.twinsoft.convertigo.engine.localbuild.BuildLocally.Status;
import com.twinsoft.convertigo.engine.mobile.ComponentRefManager;
import com.twinsoft.convertigo.engine.mobile.ComponentRefManager.Mode;
import com.twinsoft.convertigo.engine.mobile.MobileBuilder;
import com.twinsoft.convertigo.engine.process.ManagedProcessSpec;
import com.twinsoft.convertigo.engine.process.ManagedProcesses;
import com.twinsoft.convertigo.engine.util.CarUtils;
import com.twinsoft.convertigo.engine.util.FileUtils;
import com.twinsoft.convertigo.engine.util.HttpUtils;
import com.twinsoft.convertigo.engine.util.ProcessUtils;
import com.twinsoft.convertigo.engine.util.RemoteAdmin;

public class CLI {
	public static final CLI instance = new CLI();
	
	private static Pattern pRemoveEchap = Pattern.compile("\\x1b\\[\\d+m");
	
	/** A project as the CLI engine loaded it: the folder it was read from and the fingerprint of its files then */
	private record LoadedProject(Project project, File dir, String fingerprint) {
	}
	
	/**
	 * The projects the CLI engine loaded, by name. A JVM that lives on (the Gradle daemon, the server mode) keeps
	 * them in the projects cache: they are read again when their files changed, as a new JVM would read them.
	 */
	private static final Map<String, LoadedProject> loadedProjects = new HashMap<>();
	
	private CLI() {
	}
	
	synchronized void checkInit() throws EngineException {
		if (Engine.bCliMode) {
			return;
		}
		Engine.bCliMode = true;
		
		Engine.startStopDate = System.currentTimeMillis();
		
		EnginePropertiesManager.initProperties();
		Engine.logConvertigo = Logger.getLogger("cems");
		Engine.logEngine = Logger.getLogger("cems.Engine");
		Engine.logAdmin = Logger.getLogger("cems.Admin");
		Engine.logBeans = Logger.getLogger("cems.Beans");
		Engine.logBillers = Logger.getLogger("cems.Billers");
		Engine.logEmulators = Logger.getLogger("cems.Emulators");
		Engine.logContext = Logger.getLogger("cems.Context");
		Engine.logUser = Logger.getLogger("cems.Context.User");
		Engine.logUsageMonitor = Logger.getLogger("cems.UsageMonitor");
		Engine.logStatistics = Logger.getLogger("cems.Statistics");
		Engine.logScheduler = Logger.getLogger("cems.Scheduler");
		Engine.logSiteClipper = Logger.getLogger("cems.SiteClipper");
		Engine.logSecurityFilter = Logger.getLogger("cems.SecurityFilter");
		Engine.logStudio = Logger.getLogger("cems.Studio");
		Engine.logAudit = Logger.getLogger("cems.Context.Audit");
		
		// Managers
		Engine.logContextManager = Logger.getLogger("cems.ContextManager");
		Engine.logCacheManager = Logger.getLogger("cems.CacheManager");
		Engine.logTracePlayerManager = Logger.getLogger("cems.TracePlayerManager");
		Engine.logJobManager = Logger.getLogger("cems.JobManager");
		Engine.logCertificateManager = Logger.getLogger("cems.CertificateManager");
		Engine.logDatabaseObjectManager = Logger.getLogger("cems.DatabaseObjectManager");
		Engine.logProxyManager = Logger.getLogger("cems.ProxyManager");
		Engine.logDevices = Logger.getLogger("cems.Devices");
		Engine.logCouchDbManager = Logger.getLogger("cems.CouchDbManager");
		Engine.logSecurityTokenManager = Logger.getLogger("cems.SecurityTokenManager");

		Engine.theApp = new Engine();
		Engine.theApp.eventManager = new EventManager();
		Engine.theApp.eventManager.init();
		Engine.theApp.referencedProjectManager = new ReferencedProjectManager();
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager();
		Engine.theApp.databaseObjectsManager.init();
		Engine.theApp.databaseObjectsManager.addDatabaseObjectListener(ComponentRefManager.get(Mode.start));
		// each project read, the reference or the template one included, with the fingerprint of its files
		Engine.theApp.databaseObjectsManager.addDatabaseObjectListener(event -> {
			if (event.getSource() instanceof Project p) {
				recordLoadedProject(p, null, null);
			}
		});
		Engine.theApp.proxyManager = new ProxyManager();
		Engine.theApp.proxyManager.init();
		
		Engine.theApp.httpClient4 = HttpUtils.makeHttpClient(true);
		Engine.theApp.httpClient = HttpUtils.makeHttpClient3(true);
		
		Engine.logEngine.info("Using Properties: " + System.getProperties());
		
		MigrationManager.performProjectsMigration();
		
		Engine.isStarted = true;
	}
	
	public Project loadProject(File projectDir, String version, String mobileApplicationEndpoint, String gitContainer) throws EngineException {
		File projectFile = new File(projectDir, "c8oProject.yaml");
		if (!projectFile.exists()) {
			throw new EngineException("No Convertigo project here: " + projectDir);
		}
		
		checkInit();
		
		Project project;
		Engine.PROJECTS_PATH = projectFile.getParentFile().getParent();
		
		String fingerprint = forgetChangedProjects(projectFile.getParentFile());
		
		File testFile;
		boolean ok = false;
		if (gitContainer != null) {
			testFile = new File(gitContainer, "convertigoWriteTest");
			if (ok = testFile.mkdirs()) {
				ok = testFile.delete();
				if (ok) {
					EnginePropertiesManager.setProperty(PropertyName.GIT_CONTAINER, testFile.getParent());
					Engine.logConvertigo.info("Use GitContainer to: " + testFile.getParent());
				}
			}
			if (!ok) {
				Engine.logConvertigo.info("Cannot write to: " + testFile.getParent());
			}
		}
		
		if (!ok) {
			testFile = new File(EnginePropertiesManager.getProperty(PropertyName.GIT_CONTAINER), "convertigoWriteTest");
			if (ok = testFile.mkdirs()) {
				ok = testFile.delete();
				if (ok) {
					Engine.logConvertigo.info("Use GitContainer to: " + testFile.getParent());
				}
			}
			if (!ok) {
				Engine.logConvertigo.info("Cannot write to: " + testFile.getParent());
			}
		}
		
		if (!ok) {
			testFile = new File(Engine.PROJECTS_PATH, "convertigoWriteTest");
			if (ok = testFile.mkdirs()) {
				ok = testFile.delete();
			}
			if (ok) {
				EnginePropertiesManager.setProperty(PropertyName.GIT_CONTAINER, testFile.getParent());
				Engine.logConvertigo.info("Use GitContainer to: " + testFile.getParent());
			}
			if (!ok) {
				Engine.logConvertigo.info("Cannot write to: " + testFile.getParent());
			}
		}
		
		if (!ok) {
			File tmpFile;
			try {
				tmpFile = File.createTempFile("convertigoWriteTest", "Tmp");
				tmpFile.delete();
				testFile = new File(tmpFile, "convertigoWriteTest");
				if (ok = testFile.mkdirs()) {
					ok = testFile.delete();
				}
				if (ok) {
					EnginePropertiesManager.setProperty(PropertyName.GIT_CONTAINER, testFile.getParent());
					Engine.logConvertigo.info("Use GitContainer to: " + testFile.getParent());
				} else {
					Engine.logConvertigo.info("Cannot write to: " + testFile.getParent());
				}
			} catch (IOException e) {
			}
		}
		
		if (!ok) {
			File _private = new File(projectDir, "_private/gitContainer");
			testFile = new File(_private, "convertigoWriteTest");
			if (ok = testFile.mkdirs()) {
				ok = testFile.delete();
			}
			if (ok) {
				EnginePropertiesManager.setProperty(PropertyName.GIT_CONTAINER, testFile.getParent());
				Engine.logConvertigo.info("Use GitContainer to: " + testFile.getParent());
			} else {
				Engine.logConvertigo.info("Cannot write to: " + testFile.getParent());
			}
		}
		
		try {
			project = Engine.theApp.databaseObjectsManager.importProject(projectFile, false);
		} catch (VersionException e) {
			throw e;
		} catch (Exception e) {
			Engine.logConvertigo.warn("Failed to import the project from '" + projectFile + "' (" + e.getMessage() + ") trying again...");
			project = Engine.theApp.databaseObjectsManager.importProject(projectFile, false);
		}
		
		if (project != null) {
			// the fingerprint taken before it was read
			recordLoadedProject(project, projectFile.getParentFile(), fingerprint);
		}
		
		if (version != null) {
			project.setVersion(version);
		}
		
		if (mobileApplicationEndpoint != null) {
			MobileApplication ma = project.getMobileApplication();
			if (ma != null) {
				ma.setEndpoint(mobileApplicationEndpoint);
			}
		}
		return project;
	}
	
	public void export(Project project) throws EngineException {
		try {
			Engine.theApp.databaseObjectsManager.exportProject(project);
		} catch (Exception e) {
			Engine.logConvertigo.warn("Failed to export the project from '" + project.getDirFile() + "' (" + e.getMessage() + ") trying again...");
			Engine.theApp.databaseObjectsManager.exportProject(project);
		}
	}
	
	public File exportToCar(Project project, File dest, boolean includeTestCases, boolean includeStubs,
			boolean includeMobileApp, boolean includeMobileAppAssets, boolean includeMobileDataset,
			boolean includeMobilePlatformsAssets) throws Exception {
		dest.mkdirs();
		Set<ArchiveExportOption> options = new HashSet<>(ArchiveExportOption.all);
		if (!includeTestCases) {
			options.remove(ArchiveExportOption.includeTestCase);
		}
		if (!includeStubs) {
			options.remove(ArchiveExportOption.includeStubs);
		}
		if (!includeMobileApp) {
			options.remove(ArchiveExportOption.includeMobileApp);
		}
		if (!includeMobileAppAssets) {
			options.remove(ArchiveExportOption.includeMobileAppAssets);
		}
		if (!includeMobileDataset) {
			options.remove(ArchiveExportOption.includeMobileDataset);
		}
		if (!includeMobilePlatformsAssets) {
			options.remove(ArchiveExportOption.includeMobilePlatformsAssets);
		}
		return CarUtils.makeArchive(dest.getAbsolutePath(), project, options);
	}
	
	public void generateMobileBuilder(Project project, String mode) throws Exception {
		MobileBuilder mb = project.getMobileBuilder();
		if (mb == null) {
			return;
		}
		MobileBuilderBuildMode bm = MobileBuilderBuildMode.production;
		try {
			bm = MobileBuilderBuildMode.valueOf(mode);
		} catch (Exception e) { }
		mb.setAppBuildMode(bm);
		List<Project> projects = importReferences(project);
		Collections.reverse(projects);
		for (Project p: projects) {
			MobileBuilder.initBuilder(p, true);
		}
		Collections.reverse(projects);
		for (Project p: projects) {
			MobileBuilder.releaseBuilder(p, true);
		}
	}
	
	private static File canonical(File file) {
		try {
			return file.getCanonicalFile();
		} catch (IOException e) {
			return file.getAbsoluteFile();
		}
	}
	
	/** @return the fingerprint of the project folder, one that matches none if its files cannot be read */
	private static String fingerprint(File projectDir) {
		try {
			return ProjectFingerprint.of(projectDir);
		} catch (IOException e) {
			Engine.logConvertigo.warn("Cannot read the files of " + projectDir + " (" + e.getMessage() + "): the project will be read again");
			return "unreadable:" + System.nanoTime();
		}
	}
	
	/**
	 * Clears from the projects cache the projects whose files changed since they were loaded, those a new JVM
	 * would now read from another folder (the requested project, a reference found in the projects folder), those
	 * loaded without the CLI engine knowing, and the projects that reference any of them: the next import reads
	 * them again from their files instead of returning them from the cache. The others stay loaded. In a new JVM,
	 * nothing is loaded yet: nothing changes.
	 * 
	 * @param projectDir the folder of the requested project, whose parent is the projects folder
	 * @return the fingerprint of the requested project, taken before it is read
	 */
	static synchronized String forgetChangedProjects(File projectDir) throws EngineException {
		projectDir = canonical(projectDir);
		String projectName = DatabaseObjectsManager.getProjectName(new File(projectDir, ProjectFingerprint.PROJECT_FILE));
		String projectFingerprint = fingerprint(projectDir);
		var dom = Engine.theApp.databaseObjectsManager;
		Map<String, File> stale = new HashMap<>();
		List<Project> loaded = dom.getLoadedProjects();
		for (Project p: loaded) {
			String name = p.getName();
			File dir = canonical(p.getDirFile());
			File expected = dir;
			if (name.equals(projectName)) {
				expected = projectDir;
			} else {
				File inProjects = canonical(new File(Engine.PROJECTS_PATH, name));
				if (new File(inProjects, ProjectFingerprint.PROJECT_FILE).isFile()) {
					expected = inProjects;
				}
			}
			LoadedProject lp = loadedProjects.get(name);
			String reason = null;
			if (lp == null || lp.project() != p) {
				reason = "loaded without its fingerprint";
			} else if (!expected.equals(lp.dir())) {
				reason = "now read from " + expected;
			} else if (!lp.fingerprint().equals(name.equals(projectName) ? projectFingerprint : fingerprint(expected))) {
				reason = "its files changed";
			}
			if (reason != null) {
				Engine.logConvertigo.info("Project " + name + " is read again from " + expected + ": " + reason);
				stale.put(name, expected);
			}
		}
		// what a project references is part of it: one that references a project read again is read again
		for (boolean added = !stale.isEmpty(); added;) {
			added = false;
			for (Project p: loaded) {
				if (!stale.containsKey(p.getName())) {
					for (Reference ref: p.getReferenceList()) {
						if (ref instanceof ProjectSchemaReference pref && stale.containsKey(pref.getParser().getProjectName())) {
							Engine.logConvertigo.info("Project " + p.getName() + " is read again: it references " + pref.getParser().getProjectName());
							stale.put(p.getName(), canonical(p.getDirFile()));
							added = true;
							break;
						}
					}
				}
			}
		}
		for (var entry: stale.entrySet()) {
			String name = entry.getKey();
			loadedProjects.remove(name);
			dom.clearCache(name);
			// its consumers of shared components are declared again by its import
			ComponentRefManager.get(Mode.use).removeConsumersOf(name);
			// resolved by name from this folder, as a new JVM resolves it
			DatabaseObjectsManager.studioProjects.declareProject(name, new File(entry.getValue(), ProjectFingerprint.PROJECT_FILE));
		}
		return projectFingerprint;
	}
	
	/**
	 * Records the folder a project is read from and the fingerprint of its files.
	 * 
	 * @param dir its folder, null for its folder
	 * @param fingerprint the fingerprint of its files taken before they were read, null to take it now
	 */
	static synchronized void recordLoadedProject(Project project, File dir, String fingerprint) {
		dir = canonical(dir == null ? project.getDirFile() : dir);
		loadedProjects.put(project.getName(), new LoadedProject(project, dir, fingerprint == null ? fingerprint(dir) : fingerprint));
	}
	
	/** The project is read again from its files by the next load. */
	static synchronized void forgetLoadedProject(String projectName) {
		loadedProjects.remove(projectName);
	}

	/** @return the project, then the projects it references, imported when needed, each once */
	private List<Project> importReferences(Project project) throws Exception {
		List<Project> projects = new ArrayList<>();
		projects.add(project);
		int i = 0;
		do {
			for (Reference ref: projects.get(i).getReferenceList()) {
				if (ref instanceof ProjectSchemaReference) {
					ProjectSchemaReference pref = (ProjectSchemaReference) ref;
					Project p = Engine.theApp.referencedProjectManager.importProject(pref.getParser());
					if (p == null) {
						Engine.logConvertigo.warn("Failed to import project reference: " + pref.getProjectName() + " (ignored)");
					} else if (!projects.contains(p)) {
						projects.add(p);
					}
				}
			}
		} while (++i < projects.size());
		return projects;
	}

	/**
	 * Builds the applications of the frontends of a Flow project (the Svelte builder), as the server builds those
	 * deployed without their build: the build command each builder gives.
	 *
	 * @return whether the project has Flow frontends to build
	 */
	private boolean compileFlowFrontends(Project project) throws Exception {
		var flowEngine = project.getFlowEngine();
		if (flowEngine == null) {
			return false;
		}
		// the engine and the builders are projects it references
		importReferences(project);
		var builders = FlowStudioSupport.contextMenu(flowEngine).optJSONArray("builders");
		var built = false;
		for (int i = 0; builders != null && i < builders.length(); i++) {
			var builder = builders.getJSONObject(i);
			var commands = builder.optJSONObject("commands");
			var command = commands == null ? null : commands.optJSONObject("build");
			if (!builder.optBoolean("available", false) || command == null || !command.optBoolean("enabled", true)) {
				continue;
			}
			var name = builder.optString("label", builder.optString("id", "frontend"));
			Engine.logConvertigo.info("Building the " + name + " frontend of " + project.getName());
			var result = FlowStudioSupport.contextAction(flowEngine, command);
			var details = result.optJSONObject("details");
			var steps = details == null ? null : details.optJSONArray("steps");
			for (int j = 0; steps != null && j < steps.length(); j++) {
				var step = steps.optJSONObject(j);
				if (step != null) {
					Engine.logConvertigo.info(step.optString("action") + " (" + step.optLong("durationMs") + " ms, exit "
							+ step.optInt("exitCode") + ")" + (step.optBoolean("ok", true) ? "" : ":\n" + step.optString("stdout")));
				}
			}
			if (!result.optBoolean("ok", false)) {
				var error = result.optJSONObject("error");
				throw new EngineException("The build of the " + name + " frontend of " + project.getName() + " failed: "
						+ (error == null ? result.optString("message") : error.optString("message", error.toString())));
			}
			Engine.logConvertigo.info(result.optString("message", "The " + name + " frontend of " + project.getName() + " is built"));
			built = true;
		}
		return built;
	}

	public void compileMobileBuilder(Project project, String mode) throws Exception {
		if (compileFlowFrontends(project)) {
			return;
		}
		File ionicDir = new File(project.getDirPath() + "/_private/ionic");
		if (!ionicDir.exists()) {
			Engine.logConvertigo.warn("Failed to perform NodeJS build, no folder: " + ionicDir);
			return;
		}
		boolean b_ngx = project.getMobileApplication().getApplicationComponent() instanceof com.twinsoft.convertigo.beans.ngx.components.ApplicationComponent;
		boolean ngx = b_ngx;
		
		String nodeVersion = ProcessUtils.getNodeVersion(project);
		Engine.logConvertigo.info("Requested nodeVersion: " + nodeVersion);
		File nodeDir = ProcessUtils.getNodeDir(nodeVersion, (pBytesRead, pContentLength, pItems) -> {
				Engine.logConvertigo.info("download NodeJS " + nodeVersion + ": " + Math.round(100f * pBytesRead / pContentLength) + "% [" + pBytesRead + "/" + pContentLength + "]");
		});
		String nodePath = nodeDir.getAbsolutePath();
		File nodeModules = new File(ionicDir, "node_modules");
		
		ProcessBuilder pb;
		String line;
		
		if (ngx) {
			File packageLockTpl = new File(ionicDir, "package-lock-tpl.json");
			File packageLock = new File(ionicDir, "package-lock.json");
			if (packageLockTpl.exists() && !packageLock.exists()) {
				com.twinsoft.convertigo.engine.util.FileUtils.copyFile(packageLockTpl, packageLock);
			}
			pb = ProcessUtils.getNpmProcessBuilder(nodePath, ionicDir, "npm", "install", "--legacy-peer-deps");
		} else {
			pb = ProcessUtils.getNpmProcessBuilder(nodePath, ionicDir, "npm", "install", ionicDir.toString(), "--no-shrinkwrap", "--no-package-lock");
		}
		pb.redirectErrorStream(true);
		LocalWorkDirectory.beginWork(nodeModules);
		// managed: stopped with its tree when the JVM exits, Node.js also when it dies
		Process p = ManagedProcesses.get().start(ManagedProcessSpec.of("cli-install:" + project.getName()).builder(pb).nodePreload(true)).getProcess();
		try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
			while ((line = br.readLine()) != null) {
				line = pRemoveEchap.matcher(line).replaceAll("");
				if (StringUtils.isNotBlank(line)) {
					Engine.logConvertigo.info(line);
				}
			}
		}
		int code = p.waitFor();
		if (code == 0) {
			LocalWorkDirectory.endWork(nodeModules);
		}
		Engine.logConvertigo.info("npm install finished with exit: " + code);
		
		ngx = b_ngx;
		
		if (ngx) {
			File displayObjectsMobile = new File(project.getDirPath(), "DisplayObjects/mobile");
			displayObjectsMobile.mkdirs();
			
			for (File f: displayObjectsMobile.listFiles()) {
				if (!f.getName().equals("assets")) {
					com.twinsoft.convertigo.engine.util.FileUtils.deleteQuietly(f);
				}
			}
			
			String endPointUrl = project.getMobileApplication().getComputedEndpoint();
			String appBaseHref = "/convertigo/projects/" + project.getName() + "/DisplayObjects/mobile/";
			try {
				appBaseHref = (endPointUrl.isEmpty() ? "/convertigo": endPointUrl.replaceFirst("https?://.*?/", "/").replaceFirst("(/.*)/.*?$", "$1")) + 
									"/projects/"+ project.getName() +"/DisplayObjects/mobile/";
			} catch (Exception e) {}
			
			NgxBuilderBuildMode buildMode = "production".equals(mode) ? NgxBuilderBuildMode.prod : NgxBuilderBuildMode.fast;
			pb = ProcessUtils.getNpmProcessBuilder(nodePath, ionicDir, "npm", "run", buildMode.command(), "--nobrowser");
			
			List<String> cmd = pb.command();
			cmd.add("--");
			// #393 add base href for project's web app
			cmd.add("--base-href="+ appBaseHref);
			Engine.logConvertigo.info("running command: " + cmd.toString());
			
			pb.environment().put("NODE_OPTIONS", "max-old-space-size=8192");
		} else {
			if ("debug".equals(mode)) {
				pb = ProcessUtils.getNpmProcessBuilder(nodePath, ionicDir, "npm", "run", "build", "--nobrowser");
			} else {
//				pb = ProcessUtils.getNpmProcessBuilder(nodePath, "npm", "run", "build", "--aot", "--minifyjs", "--minifycss", "--release", "--nobrowser");
				pb = ProcessUtils.getNpmProcessBuilder(nodeDir.getAbsolutePath(), ionicDir, "npm", "run", MobileBuilderBuildMode.production.command(), "--nobrowser");
			}
		}
		pb.redirectErrorStream(true);
		p = ManagedProcesses.get().start(ManagedProcessSpec.of("cli-build:" + project.getName()).builder(pb).nodePreload(true)).getProcess();
		try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
			while ((line = br.readLine()) != null) {
				line = pRemoveEchap.matcher(line).replaceAll("");
				if (StringUtils.isNotBlank(line)) {
					Engine.logConvertigo.info(line);
				}
			}
		}
		code = p.waitFor();
		if (code != 0) {
			throw new EngineException("npm build return a '" + code + "' failure code, see --info logs for details");
		}
		Engine.logConvertigo.info("npm run finished with exit: " + code);
	}
	
	public void deploy(File file, String server, String user, String password, boolean trustAllCertificates, boolean assembleXsl, int retry) throws EngineException {
		boolean isHttps = server.startsWith("https://");
		String convertigoServer = server.substring(isHttps ? 8 : 7);
		int r = retry;
		while (r > 0) {
			try {
				RemoteAdmin remoteAdmin = new RemoteAdmin(convertigoServer, isHttps, trustAllCertificates);
				Engine.logConvertigo.info("Trying to connect the user '" + user + "' to the Convertigo remote server: " + server);
				remoteAdmin.login(user, password);
				Engine.logConvertigo.info("Deployement of '" + file + "' to the Convertigo remote server: " + server);
				remoteAdmin.deployArchive(file, assembleXsl);
				Engine.logConvertigo.info("File '" + file + "' deployed to the Convertigo remote server: " + server);
				r = 0;
			} catch (Exception e) {
				r--;
				Engine.logConvertigo.error("Deploy failed: " + e.getClass().getSimpleName() + " " + e.getMessage(), e);
				if (r <= 0) {
					throw e;
				}
			}
		}
	}
	
	public void launchRemoteBuild(Project project, List<String> platforms) {
		String buildFolder = "mobile/www";
		MobileApplication mobileApplication = project.getMobileApplication();
		for (MobilePlatform mobilePlatform : mobileApplication.getMobilePlatformList()) {
			String platformName = mobilePlatform.getName();
			try {
				if (platforms.isEmpty() || platforms.contains(platformName)) {
					MobileResourceHelper mobileResourceHelper = new MobileResourceHelper(null, buildFolder, project.getName(), platformName);
					String sResult = LaunchBuild.perform(mobileResourceHelper, null);
					Engine.logConvertigo.info("build: " + sResult);
				}
			} catch (Exception e) {
				e.printStackTrace();
				Engine.logConvertigo.error("failed to launch build for " + platformName, e);
			}
		}
	}
	
	public List<File> downloadRemoteBuild(Project project, List<String> platforms, File destinationDir) {
		MobileApplication mobileApplication = project.getMobileApplication();
		List<MobilePlatform> platformList = new ArrayList<>(mobileApplication.getMobilePlatformList());
		List<File> files = new ArrayList<File>(platformList.size());
		boolean hasMore = true;
		while (hasMore) {
			hasMore = false;
			for (Iterator<MobilePlatform> it = platformList.iterator(); it.hasNext();) {
				MobilePlatform platform = it.next();
				HttpMethod method = null;
				String platformName = platform.getName();
				
				if (!platforms.isEmpty() && !platforms.contains(platformName)) {
					it.remove();
					continue;
				}
				
				try {
					String sResult = GetBuildStatus.perform(mobileApplication, platformName, null);
					Engine.logConvertigo.info("build status: " + sResult);

					if (sResult.contains("status\": \"pending\"")) {
						hasMore = true;
					} else {
						it.remove();
					}

					if (sResult.contains("status\": \"complete\"")) {
						method = GetPackage.perform(mobileApplication, platformName, null);
						String filename = mobileApplication.getComputedApplicationName() + "_" + platformName + "." + platform.getPackageType();
//						try {
//							Engine.logConvertigo.info("ContentDisposition : " + method.getResponseHeader(HeaderName.ContentDisposition.value()));
//							filename = method.getResponseHeader(HeaderName.ContentDisposition.value()).getValue().replaceFirst(".*filename=\"(.*)\".*", "$1");
//						} catch (Exception e) {}
						File file = new File(destinationDir, filename);
						try (FileOutputStream fos = new FileOutputStream(file)) {
							IOUtils.copy(method.getResponseBodyAsStream(), fos);
							files.add(file);
						}
					}
				} catch (Exception e) {
					it.remove();
					Engine.logConvertigo.error("failed to retrieve " + platformName, e);
				} finally {
					if (method != null) {
						method.releaseConnection();
					}
				}
			}
			if (hasMore) {
				try {
					Thread.sleep(5000);
				} catch (InterruptedException e) {}
			}
		}
		return files;
	}
	
	public Map<String, BuildLocally> installCordova(Project project, List<String> platforms) throws EngineException {
		List<MobilePlatform> mobilePlatforms;
		MobileApplication mobileApplication = project.getMobileApplication();
		if (platforms == null || platforms.isEmpty()) {
			mobilePlatforms = mobileApplication.getMobilePlatformList();
		} else {
			mobilePlatforms = new ArrayList<>(platforms.size());
			for (String platform : platforms) {
				try {
					mobilePlatforms.add(mobileApplication.getMobilePlatformByName(platform));
				} catch (EngineException e) {
					Engine.logConvertigo.error("Failed to find the mobile platform: " + platform, e);
				}
			}
		}
		Map<String, BuildLocally> localBuilders = new HashMap<>(mobilePlatforms.size());
		for (MobilePlatform platform: mobilePlatforms) {
			if (platform instanceof IOs && !Engine.isMac()) {
				Engine.logConvertigo.info("Skip IOs build because this is not Mac OS.");
				continue;
			}
			BuildLocally localBuilder = new BuildLocally(platform) {

				@Override
				protected void showLocationInstallFile(MobilePlatform mobilePlatform, int exitValue, String errorLines,
						String buildOption) {
					Engine.logConvertigo.error("BuildLocally location: " + exitValue + " error: " + errorLines + " options: " + buildOption);
				}

				@Override
				protected void logException(Throwable e, String message) {
					Engine.logConvertigo.error("BuildLocally exception: " + message, e);
				}

				@Override
				protected String getLocalBuildAdditionalPath() {
					// TODO Auto-generated method stub
					return null;
				}
			};
			Engine.logConvertigo.info("Checking cordova ...");
			Status status = localBuilder.installCordova();
			Engine.logConvertigo.info("Cordova: " + status);
			localBuilders.put(platform.getName(), localBuilder);
		}
		return localBuilders;
	}
	
	public void cordovaBuild(Map<String, BuildLocally> localBuilders, String mode) throws EngineException {
		for (Entry<String, BuildLocally> localBuilder: localBuilders.entrySet()) {
			Engine.logConvertigo.info("Build for mode '" + mode + "'...");
			Status status;
			switch (mode) {
			case "release": status = localBuilder.getValue().runBuild("release", false, ""); break;
			case "emulator": status = localBuilder.getValue().runBuild("debug", true, "emulator"); break;
			case "device": status = localBuilder.getValue().runBuild("debug", true, "device"); break;
			default: status = localBuilder.getValue().runBuild("debug", false, ""); break;
			}
			Engine.logConvertigo.info("Build and run status for " + localBuilder.getKey() + ": " + status);
			File pkg = localBuilder.getValue().getMobilePackage();
			if (pkg != null) {
				Engine.logConvertigo.info("Mobile package for " + localBuilder.getKey() + ": " + pkg);
			}
		}
	}
	
	public void movePackage(Map<String, BuildLocally> localBuilders, File dir) {
		for (Entry<String, BuildLocally> localBuilder: localBuilders.entrySet()) {
			File pkg = localBuilder.getValue().getMobilePackage();
			if (pkg != null && pkg.exists()) {
				try {
					String ext = pkg.getName().replaceAll(".*(\\..*?)$", "$1");
					File dest = new File(dir, localBuilder.getValue().getMobilePlatform().getParent().getComputedApplicationName() + "_" + localBuilder.getKey() + ext);
					Engine.logEngine.info("Move package from " + pkg + " to " + dest);
					FileUtils.deleteQuietly(dest);
					dest.getParentFile().mkdirs();
					Files.move(pkg, dest);
				} catch (IOException e) {
					Engine.logConvertigo.error("Failed to move for " + localBuilder.getKey() + " package " + pkg + " to " + dir + " cause by " + e, e);
				}
			}
		}
	}

	public void configureSignIOS(Map<String, BuildLocally> localBuilders, File provisioningProfile, String signId) throws Exception {
		for (BuildLocally builder: localBuilders.values()) {
			builder.configureSignIOS(provisioningProfile, signId);
		}
	}

	public void configureSignAndroid(Map<String, BuildLocally> localBuilders, File keystore, String keystorePassword, String alias, String password) {
		for (BuildLocally builder: localBuilders.values()) {
			builder.configureSignAndroid(keystore, keystorePassword, alias, password);
		}
	}
	
	public void exportDependencies(Project project, File dest, boolean includeTestCases, boolean includeStubs,
			boolean includeMobileApp, boolean includeMobileAppAssets, boolean includeMobileDataset,
			boolean includeMobilePlatformsAssets) throws Exception {
		for (var prjName: Engine.theApp.databaseObjectsManager.getAllProjectNamesList(false)) {
			if (prjName.equals(project.getName())) {
				continue;
			}
			var prj = Engine.theApp.databaseObjectsManager.getCachedProject(prjName);
			if (prj != null) {
				export(prj);
				exportToCar(prj, dest, includeTestCases, includeStubs, includeMobileApp, includeMobileAppAssets,
						includeMobileDataset, includeMobilePlatformsAssets);
			}
		}
	}
	
	public static void main(String[] args) throws Exception {
		Options opts = new Options()
			.addOption(Option.builder("p").longOpt("project").optionalArg(false).argName("dir").hasArg().desc("<dir> set the directory to load as project (default current folder).").get())
			.addOption(Option.builder("gc").longOpt("gitContainer").optionalArg(true).argName("path").hasArg().desc("git dependencies can be extrated to the <gitContainer> folder instead of defaults.").get())
			.addOption(Option.builder("g").longOpt("generate").optionalArg(true).argName("mode").hasArg().desc("generate mobilebuilder code into _private/ionic: <mode> can be production (default) or debugplus, debug, fast. If omitted, build mode is used.").get())
			.addOption(Option.builder("b").longOpt("build").optionalArg(true).argName("mode").hasArg().desc("build generated mobilebuilder code with NPM into DisplayObject/mobile: <mode> can be production (default) or debug. If omitted, generate mode is used.").get())
			.addOption(Option.builder("c").longOpt("car").desc("export as <projectName>.car file").get())
			.addOption(Option.builder("icdv").longOpt("installCordova").optionalArg(true).argName("platforms").hasArg().desc("check and install the cordova needed by the project for a specific platform, a list of platform separated by comma, or empty for all.").get())
			.addOption(Option.builder("iosprof").longOpt("iosProfile").optionalArg(false).argName("provisioningProfile").hasArg().desc("use the specified provisioningProfile for iOS builds.").get())
			.addOption(Option.builder("iossignid").longOpt("iosSignIdentity").optionalArg(false).argName("signIdentity").hasArg().desc("override default sign identity for ios builds (iPhone Developer / iPhone Distribution).").get())
			.addOption(Option.builder("andks").longOpt("androidKeystore").optionalArg(false).argName("keystore").hasArg().desc("use the specified keystore for Android builds.").get())
			.addOption(Option.builder("andkspass").longOpt("androidKeystorePassword").optionalArg(false).argName("keystorePassword").hasArg().desc("use this password to unlock the Android keystore.").get())
			.addOption(Option.builder("andalias").longOpt("androidAlias").optionalArg(false).argName("alias").hasArg().desc("use this alias to choose the right certificate in the Android keystore.").get())
			.addOption(Option.builder("andpass").longOpt("androidPassword").optionalArg(false).argName("password").hasArg().desc("use this password to unlock the Android private key.").get())
			.addOption(Option.builder("cdv").longOpt("cordovaBuild").optionalArg(true).argName("mode").hasArg().desc("perform a cordova build need parameter: debug (default), release, emulator, device.").get())
			.addOption(Option.builder("mp").longOpt("movePackage").optionalArg(false).argName("dir").hasArg().desc("move native mobile package after a cordova build to the <dir> folder.").get())
			.addOption(Option.builder("nb").longOpt("nativeBuild").optionalArg(true).argName("platforms").hasArg().desc("perform and download a remote cordova build of the application. Launch build and download for all mobile platforms or add the optional <platforms> parameter with list of plaform separated by coma: Android,IOs.").get())
			.addOption(Option.builder("lrb").longOpt("launchRemoteBuild").optionalArg(true).argName("platforms").hasArg().desc("perform a remote cordova build of the application. Launch build for all mobile platforms or add the optional <platforms> parameter with list of plaform separated by coma: Android,IOs.").get())
			.addOption(Option.builder("drb").longOpt("downloadRemoteBuild").optionalArg(true).argName("platforms").hasArg().desc("download a remote cordova build of the application. Download from previous launch, all mobile platforms or add the optional <platforms> parameter with list of plaform separated by coma: Android,IOs.").get())
			.addOption(Option.builder("noTC").longOpt("excludeTestCases").desc("when export or deploy, do not include TestCases.").get())
			.addOption(Option.builder("noS").longOpt("excludeStubs").desc("when export or deploy, do not include Stubs.").get())
			.addOption(Option.builder("noMA").longOpt("excludeMobileApp").desc("when export or deploy, do not include built MobileApp.").get())
			.addOption(Option.builder("noMAA").longOpt("excludeMobileAppAssets").desc("when export or deploy, do not include built MobileApp assets.").get())
			.addOption(Option.builder("noDS").longOpt("excludeDataset").desc("when export or deploy, do not include mobile dataset.").get())
			.addOption(Option.builder("noPA").longOpt("excludePlatformAssets").desc("when export or deploy, do not include mobile platform assets.").get())
			.addOption(Option.builder("d").longOpt("deploy").optionalArg(false).argName("server").hasArg().desc("deploy the current project to <server> using user/password credentials.").get())
			.addOption(Option.builder("u").longOpt("user").optionalArg(false).argName("user").hasArg().desc("<user> used by the deploy action, default is 'admin'.").get())
			.addOption(Option.builder("w").longOpt("password").optionalArg(false).argName("password").hasArg().desc("<password> used by the deploy action, default is 'admin'.").get())
			.addOption(Option.builder("trust").longOpt("trustAllCertificates").desc("deploy over an https <server> without checking certificates.").get())
			.addOption(Option.builder("retry").longOpt("deployRetry").desc("deploy will retry <retry> times in case of failure.").get())
			.addOption(Option.builder("xsl").longOpt("assembleXsl").desc("assemble XSL files on deploy.").get())
			.addOption(Option.builder("v").longOpt("version").optionalArg(false).argName("version").hasArg().desc("change the 'version' property of the loaded <project>.").get())
			.addOption(Option.builder("l").longOpt("log").optionalArg(true).argName("level").hasArg().desc("optional <level> (default debug): error, info, warn, debug, trace.").get())
			.addOption(Option.builder("srv").longOpt("serve").desc("stay up and serve requests, one JSON object per line on stdin, each answered by one JSON object per line on stdout (the logs go to stderr): {\"cmd\":\"generate\",\"project\":\"<dir>\",\"mode\":\"production\"} generates the mobilebuilder code of the project in <dir>, the projects it references staying loaded for the next requests while their files do not change; {\"cmd\":\"quit\"} stops.").get())
			.addOption(new Option("h", "help", false, "show this help"));
		
		CommandLine cmd = new DefaultParser().parse(opts, args, true);
		if (cmd.getOptions().length == 0 || cmd.hasOption("help")) {
			HelpFormatter help = HelpFormatter.builder().get();
			help.printHelp("cli", "", opts, "", true);
			return;
		}
		
		PrintStream answers = null;
		if (cmd.hasOption("serve")) {
			// stdout carries the answers only: whatever prints to it, the logs first, prints to stderr
			answers = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
			System.setOut(System.err);
		}
		
		try {
			Level level = Level.OFF;
			if (cmd.hasOption("log")) {
				level = Level.toLevel(cmd.getOptionValue("log", "debug"));
			}
			Logger.getRootLogger().setLevel(level);
			Logger.getLogger("org").setLevel(Level.WARN);
			Logger.getLogger("httpclient").setLevel(Level.WARN);
			
			if (answers != null) {
				CLIServer.serve(new CLI(), new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)), answers);
				// the threads the requests started do not keep it up
				System.exit(0);
			}
			
			File projectDir = new File(cmd.hasOption("project") ? cmd.getOptionValue("project") : ".").getCanonicalFile();
			
			CLI cli = new CLI();
			
			String version = cmd.getOptionValue("version", (String) null);
			String mobileApplicationEndpoint = cmd.getOptionValue("mobileApplicationEndpoint", (String) null);
			Project project = cli.loadProject(projectDir, version, mobileApplicationEndpoint, cmd.getOptionValue("gitContainer"));
			
			String gMode = cmd.getOptionValue("generate", (String) null);
			String bMode = cmd.getOptionValue("build", (String) null);
			if (cmd.hasOption("generate") || cmd.hasOption("build")) {
				if (gMode == null && bMode != null) {
					gMode = bMode;
				}
				cli.generateMobileBuilder(project, gMode);
			}
			
			if (cmd.hasOption("build")) {
				if (bMode == null) {
					bMode = (gMode == null || gMode.equals("production")) ? "production" : "debug";
				}
				cli.compileMobileBuilder(project, bMode);
			}
			
			File file = null;
			if (cmd.hasOption("car") || cmd.hasOption("deploy")) {
				cli.export(project);
				File out = new File(projectDir, "build");
				Engine.logConvertigo.info("Building  : " + projectDir);
				
				file = cli.exportToCar(project, out, !cmd.hasOption("excludeTestCases"),
						!cmd.hasOption("excludeStubs"), !cmd.hasOption("excludeMobileApp"),
						!cmd.hasOption("excludeMobileAppAssets"), !cmd.hasOption("excludeDataset"),
						!cmd.hasOption("excludePlatformAssets"));
				Engine.logConvertigo.info("Built to: " + file);	
			}
			
			if (cmd.hasOption("deploy")) {
				String server = cmd.getOptionValue("deploy");
				String user = cmd.getOptionValue("user", "admin");
				String password = cmd.getOptionValue("password", "admin");
				int retry = Integer.parseInt(cmd.getOptionValue("retry", "5"));
				boolean trustAllCertificates = cmd.hasOption("trust");
				boolean assembleXsl = cmd.hasOption("xsl");
				cli.deploy(file, server, user, password, trustAllCertificates, assembleXsl, retry);
			}
			
			if (cmd.hasOption("launchRemoteBuild") || cmd.hasOption("remoteBuild")) {
				String opt = cmd.getOptionValue("remoteBuild");
				if (opt == null) {
					opt = cmd.getOptionValue("launchRemoteBuild");
				}
				List<String> platforms = opt == null ? Collections.emptyList() : Arrays.asList(opt.split(","));
				cli.launchRemoteBuild(project, platforms);
			}
			
			if (cmd.hasOption("downloadRemoteBuild") || cmd.hasOption("remoteBuild")) {
				String opt = cmd.getOptionValue("remoteBuild");
				if (opt == null) {
					opt = cmd.getOptionValue("downloadRemoteBuild");
				}
				List<String> platforms = opt == null ? Collections.emptyList() : Arrays.asList(opt.split(","));
				List<File> files = cli.downloadRemoteBuild(project, platforms, new File(project.getDirFile(), "build"));
				Engine.logConvertigo.info("Downloaded application: " + files);
			}
			
			Map<String, BuildLocally> localBuilders = null;
			if (cmd.hasOption("icdv") || cmd.hasOption("cdv")) {
				String opt = cmd.getOptionValue("icdv");
				List<String> platforms = opt == null ? Collections.emptyList() : Arrays.asList(opt.split(","));
				localBuilders = cli.installCordova(project, platforms);
			}
			
			if (cmd.hasOption("iosprof") && cmd.hasOption("cdv")) {
				String provisioningProfile = cmd.getOptionValue("iosprof");
				String signId = cmd.getOptionValue("iossignid");
				cli.configureSignIOS(localBuilders, new File(provisioningProfile), signId);
			}
			
			if (cmd.hasOption("andks") && cmd.hasOption("cdv")) {
				String keystore = cmd.getOptionValue("andks");
				String keystorePassword = cmd.getOptionValue("andkspass");
				String alias = cmd.getOptionValue("alias");
				String password = cmd.getOptionValue("andpass");
				cli.configureSignAndroid(localBuilders, new File(keystore), keystorePassword, alias, password);
			}
			
			if (cmd.hasOption("cdv")) {
				String opt = cmd.getOptionValue("cdv");
				cli.cordovaBuild(localBuilders, opt);
			}
			
			if (cmd.hasOption("mp")) {
				File dir = new File(cmd.getOptionValue("mp"));
				cli.movePackage(localBuilders, dir);
			}
			
			Engine.logConvertigo.info("Operations terminated!");
		} finally {
		}
	}
}
