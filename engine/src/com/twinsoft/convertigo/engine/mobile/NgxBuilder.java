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

package com.twinsoft.convertigo.engine.mobile;

import java.io.File;
import java.io.FileFilter;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.apache.commons.io.filefilter.DirectoryFileFilter;
import org.apache.commons.io.filefilter.FalseFileFilter;
import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.common.XMLVector;
import com.twinsoft.convertigo.beans.core.IApplicationComponent;
import com.twinsoft.convertigo.beans.core.IPageComponent;
import com.twinsoft.convertigo.beans.core.ISharedComponent;
import com.twinsoft.convertigo.beans.core.IUIComponent;
import com.twinsoft.convertigo.beans.core.MobileApplication;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.ngx.components.ApplicationComponent;
import com.twinsoft.convertigo.beans.ngx.components.Contributor;
import com.twinsoft.convertigo.beans.ngx.components.IScriptComponent;
import com.twinsoft.convertigo.beans.ngx.components.MobileComponent;
import com.twinsoft.convertigo.beans.ngx.components.PageComponent;
import com.twinsoft.convertigo.beans.ngx.components.UIActionStack;
import com.twinsoft.convertigo.beans.ngx.components.UIComponent;
import com.twinsoft.convertigo.beans.ngx.components.UICustomAction;
import com.twinsoft.convertigo.beans.ngx.components.UISharedComponent;
import com.twinsoft.convertigo.beans.ngx.components.UISharedRegularComponent;
import com.twinsoft.convertigo.beans.ngx.components.UIUseShared;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.enums.MobileBuilderBuildMode;
import com.twinsoft.convertigo.engine.util.EventHelper;
import com.twinsoft.convertigo.engine.util.FileUtils;
import com.twinsoft.convertigo.engine.util.ZipUtils;

public class NgxBuilder extends MobileBuilder {
	private Map<String,String> tpl_appCompTsImports = null;
	private Map<String,String> tpl_mainTsImports = null;
	private Map<String,String> tpl_pageTsImports = null;
	private Map<String,String> tpl_compTsImports = null;

	private Map<String,String> tpl_appModuleTsImports = null;
	private Map<String,String> tpl_pageModuleTsImports = null;
	private Map<String,String> tpl_compModuleTsImports = null;

	private Map<String,String> tpl_serviceActionTsImports = null;

	private String tpl_appModuleNgImports = null;
	private String tpl_appModuleNgProviders = null;
	private String tpl_appModuleNgDeclarations = null;
	private String tpl_appModuleNgComponents = null;

	private String tpl_pageModuleNgImports = null;
	private String tpl_pageModuleNgProviders = null;
	private String tpl_pageModuleNgDeclarations = null;
	private String tpl_pageModuleNgComponents = null;
	String tpl_pageModuleNgRoutes = null;

	private String tpl_compModuleNgImports = null;
	private String tpl_compModuleNgProviders = null;
	private String tpl_compModuleNgDeclarations = null;
	private String tpl_compModuleNgComponents = null;

	private File appDir, pagesDir, servicesDir, componentsDir;
	private File themeDir;
	private File srcDir;
	
	private static final ThreadLocal<Set<File>> existingFiles = ThreadLocal.withInitial(() -> null);

	private static String FakeDeleted = "fake_deleted.ts";
	
	static class AppFileComparator implements Comparator<String> {
		public int compare(String path1, String path2) {
			String pound1 = isCompFile(path1) ? "0" : isPageFile(path1) ? "1" : "2";
			String pound2 = isCompFile(path2) ? "0" : isPageFile(path2) ? "1" : "2";
			return pound1.compareTo(pound2);
		}
	}

	static private boolean isPageFile(String path) {
		String search = File.separator + "src" + File.separator + "app" + File.separator + "pages" + File.separator;
		return path == null ? false : path.indexOf(search) != -1;
	}
	
	static private boolean isCompFile(String path) {
		String search = File.separator + "src" + File.separator + "app" + File.separator + "components" + File.separator;
		return path == null ? false : path.indexOf(search) != -1;
	}

	private static boolean existTargetComp(String compDirName) {
		return compQName(compDirName) != null;
	}

	static private String compQName(String compDirName) {
		if (compDirName != null && !compDirName.isEmpty()) {
			String pname = compDirName.substring(0, compDirName.indexOf('.'));

			String projectName = null;
			List<String> projectNames = Engine.theApp.databaseObjectsManager.getAllProjectNamesList();
			for (String s : projectNames) {
				if (s.toLowerCase().equals(pname)) {
					projectName = s;
					break;
				}
			}

			if (projectName != null) {
				Project project = null;
				try {
					project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(projectName, false);
				} catch (EngineException e) {
					e.printStackTrace();
				}
				if (project != null) {
					MobileApplication mobileApplication = project.getMobileApplication();
					ApplicationComponent app = (ApplicationComponent)mobileApplication.getApplicationComponent();
					for (UISharedComponent uisc: app.getSharedComponentList()) {
						if (compDirName.equals(UISharedComponent.getNsCompDirName(uisc))) {
							return uisc.getQName();
						}
					}
				}
			}
		}
		return null;
	}

	static private String replaceAll(String source, String regex, String replacement) {
		if (source != null && regex != null && replacement != null) {
			// the markers are literals: replaced as such, without escaping then parsing the replacement, which can be
			// the megabytes of the functions of a page
			String literal = toLiteral(regex);
			if (literal != null) {
				return source.replace(literal, replacement);
			}
			return source.replaceAll(regex, Matcher.quoteReplacement(replacement));
		}
		return source;
	}
	
	/**
	 * The text matched by a regular expression made of plain characters and escaped non alphanumeric ones, as the
	 * escaped markers of the templates; null for another regular expression.
	 */
	static private String toLiteral(String regex) {
		StringBuilder literal = new StringBuilder(regex.length());
		for (int i = 0; i < regex.length(); i++) {
			char c = regex.charAt(i);
			if (c == '\\') {
				if (++i == regex.length() || Character.isLetterOrDigit(c = regex.charAt(i))) {
					return null;
				}
			} else if ("[](){}.*+?^$|".indexOf(c) != -1) {
				return null;
			}
			literal.append(c);
		}
		return literal.length() == 0 ? null : literal.toString();
	}
	
	static private String asCleanString(String entry) {
		try {
			return entry.replaceAll("\\s", "");
		} catch (Exception e) {
			e.printStackTrace();
		}
		return entry;
	}
	
	static private List<String> asCleanList(String tplMarkerContent) {
		try {
			List<String> entries = new ArrayList<>();
			StringBuilder current = new StringBuilder();
			int depth = 0;

			for (char c : tplMarkerContent.toCharArray()) {
			    if (c == '(' || c == '{' || c == '[') depth++;
			    if (c == ')' || c == '}' || c == ']') depth--;

			    if (c == ',' && depth == 0) {
			        entries.add(current.toString().trim());
			        current.setLength(0);
			        continue;
			    }

			    current.append(c);
			}

			if (current.length() > 0) {
			    entries.add(current.toString().trim());
			}

			List<String> cleaned = entries.stream()
			        .map(e -> e.replaceAll("\\s+", ""))
			        .filter(e -> !e.isEmpty())
			        .collect(Collectors.toList());
			//System.out.println(cleaned);
			return cleaned;
		} catch (Exception e) {
			e.printStackTrace();
		}
		return new ArrayList<>();
	}
	
	protected NgxBuilder(Project project) {
		super(project);
		initDirs("src");
	}

	private void initDirs(String src) {
		srcDir = new File(ionicWorkDir, src);
		themeDir = new File(srcDir, "theme");
		appDir = new File(srcDir, "app");

		componentsDir = new File(appDir, "components");
		servicesDir = new File(appDir, "services");
		pagesDir = new File(appDir, "pages");
	}

	private File pageDir(PageComponent page) {
		return new File(pagesDir, page.getName().toLowerCase());
	}

	private File compDir(UISharedComponent uisc) {
		return new File(componentsDir, UISharedComponent.getNsCompDirName(uisc));
	}

	private String compFileName(UISharedComponent uisc) {
		return UISharedComponent.getNsCompFileName(uisc);
	}

	private String compName(UISharedComponent uisc) {
		return UISharedComponent.getNsCompName(uisc);
	}

	@Override
	public void setAppBuildMode(MobileBuilderBuildMode buildMode) {
		super.setAppBuildMode(buildMode);

		if (project != null) {
			try {
				appPwaChanged(project.getMobileApplication().getApplicationComponent());
			} catch (Exception e) {
				Engine.logEngine.warn("("+ builderType +") enabled to change build mode");
			}
		}
	}

	@Override
	public void pageEnabled(final IPageComponent pageComponent) throws EngineException {
	}

	@Override
	public void pageDisabled(final IPageComponent pageComponent) throws EngineException {
	}

	@Override
	public void pageAdded(final IPageComponent pageComponent) throws EngineException {
	}

	@Override
	public void compAdded(final ISharedComponent sharedComponent) throws EngineException {
	}

	@Override
	public void pageRemoved(final IPageComponent pageComponent) throws EngineException {
	}

	@Override
	public void compRemoved(final ISharedComponent sharedComponent) throws EngineException {
	}

	@Override
	public void pageRenamed(final IPageComponent pageComponent, final String oldName) throws EngineException {
	}

	@Override
	public void compRenamed(final ISharedComponent sharedComponent, final String oldName) throws EngineException {
	}

	@Override
	public void pageTemplateChanged(final IPageComponent pageComponent) throws EngineException {
	}

	@Override
	public void compTemplateChanged(final ISharedComponent sharedComponent) throws EngineException {
	}

	@Override
	public void pageStyleChanged(final IPageComponent pageComponent) throws EngineException {
	}


	@Override
	public void compStyleChanged(ISharedComponent sharedComponent) throws EngineException {
	}

	@Override
	public void appContributorsChanged(final IApplicationComponent appComponent) throws EngineException {
	}

	@Override
	public void pageTsChanged(final IPageComponent pageComponent, boolean forceTemp) throws EngineException {
	}

	@Override
	public void compTsChanged(ISharedComponent sharedComponent, boolean forceTemp) throws EngineException {
	}

	@Override
	public void pageModuleTsChanged(final IPageComponent pageComponent) throws EngineException {
	}

	@Override
	public void compModuleTsChanged(ISharedComponent sharedComponent) throws EngineException {
	}

	public void appChanged() throws EngineException {
		// a released builder belongs to an unloaded version of the project: its sources would replace those of
		// the loaded version
		if (released) {
			Engine.logEngine.debug("("+ builderType +") Ignored 'appChanged' of the released builder of ionic project '"+ project.getName() +"'");
			return;
		}
		// a builder never initialized, as the one of an engine without Studio before the application is built,
		// does not know its template yet: it cannot write the sources, its initialization writes them all
		if (ionicTplDir == null) {
			Engine.logEngine.debug("("+ builderType +") Ignored 'appChanged' of the builder never initialized of ionic project '"+ project.getName() +"'");
			return;
		}
		updateSourceFiles();
	}
	
	@Override
	public void appTsChanged(final IApplicationComponent appComponent, boolean forceTemp) throws EngineException {
	}

	@Override
	public void appStyleChanged(final IApplicationComponent appComponent) throws EngineException {
	}

	@Override
	public void appTemplateChanged(final IApplicationComponent appComponent) throws EngineException {
	}

	@Override
	public void appThemeChanged(final IApplicationComponent appComponent) throws EngineException {
	}

	@Override
	public void appCompTsChanged(final IApplicationComponent appComponent) throws EngineException {
	}

	@Override
	public void appModuleTsChanged(final IApplicationComponent appComponent) throws EngineException {
	}

	@Override
	public void appPwaChanged(final IApplicationComponent appComponent) throws EngineException {
		ApplicationComponent app = (ApplicationComponent)appComponent;
		if (app != null && initDone) {
			synchronized (app) {
				configurePwaApp(app);		// for worker
				writeAppComponentTs(app);	// for prod mode
				if (!app.isTplStandalone()) {
					writeAppModuleTs(app); // for worker
				}
				else {
					writeAppMainTs(app); // for worker
				}
				moveFiles();
				Engine.logEngine.trace("("+ builderType +") Handled 'appPwaChanged'");
			}
		}
	}

	@Override
	public void appRootChanged(final IApplicationComponent appComponent) throws EngineException {
	}

	@Override
	public void appRouteChanged(final IApplicationComponent appComponent) throws EngineException {
	}

	@Override
	protected synchronized void init() throws EngineException {
		String projectID = Project.formatNameWithHash(project);
		
		if (initDone) {
			Engine.logEngine.warn("("+ builderType +") Builder already initialized for ionic project "+ projectID +". Skipping");
			return;
		}
		released = false;

		ApplicationComponent application = (ApplicationComponent) project.getMobileApplication().getApplicationComponent();
		String tplName = application.getTplProjectName();
		if (!project.getName().equals(tplName)) {
			try {
				Engine.theApp.referencedProjectManager.getReferenceFromProject(project, tplName);
				Engine.theApp.referencedProjectManager.importProjectFrom(project, tplName);
			} catch (Exception e) {
				throw new EngineException("Failed to import referenced template: " + tplName + " :" + e.getMessage(), e);
			}
		}

		ionicTplDir = application.getIonicTplDir();
		if (!ionicTplDir.exists()) {
			throw new EngineException("Missing template project '" + application.getTplProjectName() + "'\nThe template folder should be in: " + ionicTplDir.getPath());
		}

		if (isIonicTemplateBased()) {
			Engine.logEngine.debug("("+ builderType +") Start initializing builder for ionic project "+ projectID);
			
			if (eventHelper == null) {
				eventHelper = new EventHelper<>();
			}

			setNeedPkgUpdate(false);

			relocateWorkFolder();

			// Clean directories
			FileUtils.deleteQuietly(new File(projectDir,"_private/ionic_tmp"));
			
			existingFiles.set(FileUtils.indexExistingFiles(new File(projectDir,"_private/ionic/src")));

			// Copy template directory to working directory
			copyTemplateFiles();

			// Copy template assets to build directory
			copyAssetsToBuildDir();

			// Modify configuration files
			updateConfigurationFiles();

			// Tpl version
			updateTplProperties();

			// Modify env.json
			initEnvFile();

			// PWA
			configurePwaApp(application);

			// Write source files (based on bean components)
			updateSourceFiles();

			if (Engine.isStudioMode() || Engine.isCliMode()) {
				// map for deferring write of source files
				if (pushedFiles == null) {
					pushedFiles = new HashMap<String, CharSequence>();
				}
			}

			// retrieve/set necessary external component files, also for the web Studio, whose engine builds the
			// applications and their libraries
			updateConsumer();
			updateConsumers();
			
			var files = existingFiles.get();
			if (files != null) {
				for (var file: files) {
					Engine.logEngine.info("(" + builderType + ") Delete not generated file: " + file);
				}
			}
			FileUtils.deleteFiles(existingFiles.get());
			existingFiles.set(null);
			
			initDone = true;
			Engine.logEngine.debug("("+ builderType +") End initializing builder for ionic project "+ projectID);
		}
	}

	private void updateConsumer() {
		for (String pname: ComponentRefManager.getProjectsForUpdate(project.getName())) {
			try {
				Project p = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(pname, false);
				if (p != null) {
					((NgxBuilder)p.getMobileBuilder()).updateConsumers(project);
				}
			} catch (Exception e) {
				e.printStackTrace();
				Engine.logEngine.warn("Unable to update consummer for project "+ pname + ": "+ e.getMessage());
			}
		}
	}

	private void updateConsumers() {
		updateConsumers(null);
	}

	private void updateConsumers(Project to) {
		MobileApplication mobileApplication = project.getMobileApplication();
		ApplicationComponent app = (ApplicationComponent)mobileApplication.getApplicationComponent();
		for (UISharedComponent uisc: app.getSharedComponentList()) {
			updateConsumers(uisc, to);
		}
	}

	// for created or modified files
	private void updateConsumers(UISharedComponent uisc, Project to) {
		String compName = uisc.getName();
		String compQName = uisc.getQName();
		String compSharedModule = uisc.getSharedModuleFullName();
		
		Map<String, List<UISharedComponent>> map = uisc.getApplication().getSharedModuleMap();
		List<UISharedComponent> list = new ArrayList<UISharedComponent>();	
		if (compSharedModule.isBlank()) {
			list.add(uisc);
		} else {
			list.addAll(map.get(compSharedModule));
		}

		for (String useQName: ComponentRefManager.getCompConsumersForUpdate(compQName, project, to)) {
			try {
				UIUseShared destUse = (UIUseShared) ComponentRefManager.getDatabaseObjectByQName(useQName);
				for (UISharedComponent sc: list) {
					compName = sc.getName();
					compQName = sc.getQName();
										
					File dest = new File(Engine.projectDir(projectName(useQName)), UISharedComponent.getNsCompDirPath(compQName, compName));
					File src = new File(project.getDirPath(), UISharedComponent.getNsCompDirPath(compQName, compName));
	
					// copy needed components directories
					if (src.exists() && shouldUpdate(src, dest)) {
						Project dest_project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(projectName(useQName), false);
						boolean isDestMobileBuilderInitialized = dest_project != null && dest_project.isMobileBuilderInitialized();
						if (initDone && isDestMobileBuilderInitialized) {
							if (uisc.isEnabled() && !ComponentRefManager.isEnabled(useQName)) {
								Engine.logEngine.trace("["+project.getName()+"] For "+useQName+" ignoring " + compQName + " modifications");
								continue;
							}
						}
						Engine.logEngine.trace("["+project.getName()+"] For "+useQName+" taking into account " + compQName + " modifications");
						Engine.logEngine.debug("["+project.getName()+"] MB copying " + src + " to " + dest);
						var copied = FileUtils.copyDirectoryOptimized(src, dest, ComponentRefManager.copyFileFilter, existingFiles.get());
	
						if (isDestMobileBuilderInitialized && copied) {
							dest_project.getMobileBuilder().updateEnvFile();
						}
					} else {
						var files = existingFiles.get();
						if (files != null && !files.isEmpty()) {
							for (var i = files.iterator(); i.hasNext();) {
								var file = i.next();
								if (file.getPath().startsWith(dest.getPath())) {
									i.remove();
								}
							}
						}
					}
					
					// copy needed shared module file
					if (!compSharedModule.isBlank()) {
						if (destUse != null && !destUse.getApplication().hasSharedModule(compSharedModule)) {
							String compSharedModuleFileName = UISharedComponent.getNsCompModuleFileName(uisc) + ".module.ts";
							File ms = new File(src.getParent(), compSharedModuleFileName);
							File md = new File(dest.getParent(), compSharedModuleFileName);
							if (ms.exists() && shouldUpdate(ms, md)) {
								Engine.logEngine.debug("["+project.getName()+"] MB copying " + ms + " to " + md);
								FileUtils.copyFileIfNeeded(ms, md, existingFiles.get());
							} else {
								var files = existingFiles.get();
								if (files != null && !files.isEmpty()) {
									for (var i = files.iterator(); i.hasNext();) {
										var file = i.next();
										if (file.getPath().startsWith(md.getPath())) {
											i.remove();
										}
									}
								}
							}
						}
					}
				}
				
				if (destUse != null) {
					// blank modules only filled in Studio (case of module's name changed)
					for (String blankModule: uisc.getApplication().getBlankModuleSet()) {
						String blankModuleFileName = UISharedComponent.simpleModuleName(blankModule).toLowerCase() + ".module.ts";
						File src = new File(project.getDirPath(), "_private/ionic/src/app/components/" + blankModuleFileName);
						File dest = new File(Engine.projectDir(projectName(useQName)), "_private/ionic/src/app/components/" + blankModuleFileName);
						if (src.exists() && dest.exists() && !destUse.getApplication().hasSharedModule(blankModule)) {
							if (src.lastModified() != dest.lastModified()) {
								Engine.logEngine.debug("["+project.getName()+"] MB copying " + src + " to " + dest);
								FileUtils.copyFileIfNeeded(src, dest, existingFiles.get());
							}
						}
					}
				}
			} catch (Exception e) {
				Engine.logEngine.warn("["+project.getName()+"] MB unabled to update consumers for "+ projectName(useQName) + ": " + e.getMessage());
			}
		}
	}

	static private boolean shouldUpdate(File srcFile, File destFile) {
		var ret = false;
		if (srcFile.isDirectory()) {
			for (final File src : srcFile.listFiles()) {
				if (src.isFile()) {
					if (src.getName().endsWith(".temp.ts")) {
						continue;
					}
					File dest = new File(destFile, src.getName());
					try {
						if (!FileUtils.checkSameFiles(src, dest, true)) {
							return true;
						}
					} catch (IOException e) {
						return true;
					}
				}
			}
			if (destFile.isDirectory()) {
				ret = srcFile.list().length != destFile.list().length;
			}
		} else if (srcFile.isFile()) {
			try {
				if (!FileUtils.checkSameFiles(srcFile, destFile, true)) {
					return true;
				}
			} catch (IOException e) {
				return true;
			}
		}
		return ret;
	}

	@Override
	protected void copyTemplateFiles() throws EngineException {
		FileFilter ff = new FileFilter() {
			@Override
			public boolean accept(File file) {
				var name = file.getName();
				return (file.isDirectory() && (name.equals("ion") || name.equals("platforms"))) ? false : true;
			}
		};
		try {
			FileUtils.copyDirectoryOptimized(ionicTplDir, ionicWorkDir, ff, existingFiles.get());
			Engine.logEngine.trace("("+ builderType +") Template files copied for ionic project '"+ project.getName() +"'");
		}
		catch (Exception e) {
			throw new EngineException("Unable to copy ionic template files for ionic project '"+ project.getName() +"'",e);
		}
	}

	private void initEnvFile() {
		try {
			String appTemplateVersion = getTplVersion() != null ? this.tplVersion : "";

			Long storedGenerationTime = (Long) getStoredEnvKey("appGenerationTime");
			Long appGenerationTime = storedGenerationTime == null ? System.currentTimeMillis() : storedGenerationTime;

			JSONObject envJSON = new JSONObject();
			envJSON.put("appTemplateVersion", appTemplateVersion);
			envJSON.put("appGenerationTime", appGenerationTime);
			envJSON.put("remoteBase", EnginePropertiesManager.getProperty(PropertyName.APPLICATION_SERVER_CONVERTIGO_URL) + "/projects/" + project.getName() + "/_private");
			write(new File(ionicWorkDir, "src/env.json"), envJSON.toString(4));
			Engine.logEngine.trace("("+ builderType +") Initialized env.json for ionic project "+ project.getName());

		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	@Override
	protected void updateEnvFile() {
		JSONObject envJSON = new JSONObject();
		try {
			envJSON.put("appTemplateVersion", getTplVersion() != null ? this.tplVersion : "");
			envJSON.put("appGenerationTime", System.currentTimeMillis());
			envJSON.put("remoteBase", EnginePropertiesManager.getProperty(PropertyName.APPLICATION_SERVER_CONVERTIGO_URL) + "/projects/" + project.getName() + "/_private");
			write(new File(ionicWorkDir, "src/env.json"), envJSON.toString(4));
			Engine.logEngine.trace("("+ builderType +") Updated env.json for ionic project "+ project.getName());
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	private Object getStoredEnvKey(String key) {
		try {
			File storedEnvFile = new File(projectDir, "_private/env.json");
			if (storedEnvFile.exists()) {
				String jsonContent = FileUtils.readFileToString(storedEnvFile, "UTF-8");
				JSONObject jsonOb = new JSONObject(jsonContent);
				if (jsonOb.has(key)) {
					return jsonOb.get(key);
				}
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
		return null;
	}

	private void storeEnvFile() {
		try {
			File src = new File(ionicWorkDir, "src/env.json");
			if (src.exists()) {
				File dest = new File(projectDir, "_private/env.json");
				FileUtils.copyFile(src, dest, true);
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	@Override
	protected synchronized void release() throws EngineException {
		String projectID = Project.formatNameWithHash(project);
		
		if (!initDone) {
			Engine.logEngine.warn("("+ builderType +") Builder already released for ionic project "+ projectID +". Skipping");
			return;
		}
		released = true;

		if (isIonicTemplateBased()) {
			Engine.logEngine.debug("("+ builderType +") Start releasing builder for ionic project "+ projectID);
			isReleasing = true;
			
			moveFilesForce();

			if (pushedFiles != null) {
				pushedFiles.clear();
				pushedFiles = null;
			}

			if (writtenFiles != null) {
				writtenFiles.clear();
			}

			if (tpl_appCompTsImports != null) {
				tpl_appCompTsImports.clear();
				tpl_appCompTsImports = null;
			}
			
			if (tpl_mainTsImports != null) {
				tpl_mainTsImports.clear();
				tpl_mainTsImports = null;
			}
			
			if (tpl_pageTsImports != null) {
				tpl_pageTsImports.clear();
				tpl_pageTsImports = null;
			}
			if (tpl_appModuleTsImports != null) {
				tpl_appModuleTsImports.clear();
				tpl_appModuleTsImports = null;
			}
			if (tpl_pageModuleTsImports != null) {
				tpl_pageModuleTsImports.clear();
				tpl_pageModuleTsImports = null;
			}
			if (tpl_serviceActionTsImports != null) {
				tpl_serviceActionTsImports.clear();
				tpl_serviceActionTsImports = null;
			}
			if (tplVersion != null) {
				tplVersion = null;
			}
			if (eventHelper != null) {
				eventHelper = null;
			}
			setNeedPkgUpdate(false);

			storeEnvFile();

			resetAll();
			
			isReleasing = false;
			initDone = false;
			Engine.logEngine.debug("("+ builderType +") End releasing builder for ionic project "+ projectID);
		}
	}

	@Override
	protected void copyAssetsToBuildDir() throws EngineException {
		super.copyAssetsToBuildDir();
		try {
			File tAssets = new File(ionicTplDir, "src/assets");
			File bAssets = new File(ionicWorkDir, "../../DisplayObjects/mobile/assets");
			if (tAssets.exists() && bAssets.exists()) {
				FileUtils.mergeDirectories(tAssets, bAssets);
				Engine.logEngine.trace("("+ builderType +") Assets files copied for ionic project '"+ project.getName() +"'");
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to copy ionic assets files for ionic project '"+ project.getName() +"'",e);
		}
	}

	@Override
	protected void updateConfigurationFiles() throws EngineException {
		super.updateConfigurationFiles();
	}

	private List<PageComponent> getEnabledPages(final ApplicationComponent application) {
		List<PageComponent> pages = new ArrayList<PageComponent>();
		for (PageComponent page : application.getPageComponentList()) {
			synchronized (page) {
				if (page.isEnabled()) {
					pages.add(page);
				}
			}
		}
		return pages;
	}

	private boolean updateUseCallables = true;

	/** Set by release: the project this builder belongs to was unloaded, its sources must no longer be written. */
	private volatile boolean released = false;
	
	private void updateSourceFiles() throws EngineException {
		if (updateUseCallables) {
			call_updateSourceFiles();
		} else {
			do_updateSourceFiles();
		}
	}
	
	private Callable<String> newCallable(final ApplicationComponent application, final String sharedModule, final List<UISharedComponent> list) {
		return new Callable<String>() {
			@Override
			public String call() throws Exception {
				String s = Thread.currentThread().getName();
				long t0 = System.currentTimeMillis();
				writeCompSharedModuleTs(application, sharedModule, list);
				long t1 = System.currentTimeMillis();
				return ("["+s+"] "+t0+" writeSourceFiles for "+ sharedModule + " done in "+ (t1-t0) + "ms");
			}
		};
	}
	
	private Callable<String> newCallable(final MobileComponent mbc) {
		return new Callable<String>() {
			@Override
			public String call() throws Exception {
				String s = Thread.currentThread().getName();
				long t0 = System.currentTimeMillis();
				if (mbc instanceof UISharedComponent) {
					writeCompSourceFiles((UISharedComponent)mbc);
				}
				else if (mbc instanceof PageComponent) {
					writePageSourceFiles((PageComponent)mbc);
				}
				long t1 = System.currentTimeMillis();
				return ("["+s+"] "+t0+" writeSourceFiles for "+ mbc.getClass().getName() + " " + mbc.getName() + " done in "+ (t1-t0) + "ms");
			}
		};
	}
	
	private static void invokeAll(List<Callable<String>> list) throws Exception {
		if (list != null) {
			for (var c : list) {
				try {
					var out = c.call();
					Engine.logEngine.trace(out);
				} catch (Exception e) {
					// a build without Studio must not go on with sources left from the template
					if (Engine.isCliMode()) {
						throw e;
					}
					Engine.logEngine.error("Unable to write the NGX application sources", e);
				}
			}
		}
	}
	
	private void resetAll() {
		try {
			final MobileApplication mobileApplication = project.getMobileApplication();
			if (mobileApplication != null) {
				final ApplicationComponent application = (ApplicationComponent) mobileApplication.getApplicationComponent();
				if (application != null) {
					application.reset();
					for (UISharedComponent uisc: application.getSharedComponentList()) {
						uisc.reset();
					}
					for (PageComponent page: application.getPageComponentList()) {
						page.reset();
					}
				}
			}
		} catch (Exception e) {}
	}
	
	private void call_updateSourceFiles() throws EngineException {
		try {
			final MobileApplication mobileApplication = project.getMobileApplication();
			if (mobileApplication != null) {
				final ApplicationComponent application = (ApplicationComponent) mobileApplication.getApplicationComponent();
				if (application != null) {
					String usedTplVersion = getTplVersion();
					Engine.logEngine.debug("("+ builderType +") Template version used: " + usedTplVersion 
							+ " for project '"+ application.getProject().getName() +"'.");
					String appTplVersion = application.requiredTplVersion();
					Engine.logEngine.debug("("+ builderType +") Min template version required: " + appTplVersion 
							+ " for project '"+ application.getProject().getName() +"'.");
					if (compareVersions(usedTplVersion, appTplVersion) >= 0) {
						long t0 = System.currentTimeMillis();
						// the first generation writes all the sources, even of the components whose contents
						// were computed before, as when an engine without Studio builds an edited application
						boolean all = !initDone;
						
						// shared components
						List<Callable<String>> cList = new ArrayList<Callable<String>>();
						for (UISharedComponent uisc: application.getSharedComponentList()) {
							if (all || uisc.isReset()) {
								cList.add(newCallable(uisc));
							}
						}
						
						// pages
						List<Callable<String>> pList = new ArrayList<Callable<String>>();
						for (PageComponent page: application.getPageComponentList()) {
							if (all || page.isReset()) {
								pList.add(newCallable(page));
							}
						}
						
						// shared modules
						List<Callable<String>> mList = new ArrayList<Callable<String>>();
						Map<String, List<UISharedComponent>> map = application.getSharedModuleMap();
						for (String declaredModule: application.getDeclaredModules()) {
							if (!declaredModule.isBlank()) {
								mList.add(newCallable(application, declaredModule, map.get(declaredModule)));
							}
						}
						
						// application
						List<Callable<String>> aList = new ArrayList<Callable<String>>();
						if (all || application.isReset()) {
							aList.add(new Callable<String>() {
								@Override
								public String call() throws Exception {
									String s = Thread.currentThread().getName();
									long t0 = System.currentTimeMillis();
									removeUselessComps(application);
									long t1 = System.currentTimeMillis();
									return ("["+s+"] "+t0+" removeUselessComps for application " + application.getName() + " done in "+ (t1-t0) + "ms");
								}
							});
							aList.add(new Callable<String>() {
								@Override
								public String call() throws Exception {
									String s = Thread.currentThread().getName();
									long t0 = System.currentTimeMillis();
									removeUselessPages(application);
									long t1 = System.currentTimeMillis();
									return ("["+s+"] "+t0+" removeUselessPages for application " + application.getName() + " done in "+ (t1-t0) + "ms");
								}
							});
							aList.add(new Callable<String>() {
								@Override
								public String call() throws Exception {
									String s = Thread.currentThread().getName();
									long t0 = System.currentTimeMillis();
									writeAppSourceFiles(application);
									long t1 = System.currentTimeMillis();
									return ("["+s+"] "+t0+" writeAppSourceFiles for application " + application.getName() + " done in "+ (t1-t0) + "ms");
								}
							});
							if (initDone && buildMutex == null) {
								aList.add(new Callable<String>() {
									@Override
									public String call() throws Exception {
										String s = Thread.currentThread().getName();
										long t0 = System.currentTimeMillis();
										updateConsumer();
										long t1 = System.currentTimeMillis();
										return ("["+s+"] "+t0+" updateConsumer for application " + application.getName() + " done in "+ (t1-t0) + "ms");
									}
								});
							}
						}
						
						invokeAll(cList);
						invokeAll(pList);
						invokeAll(mList);
						invokeAll(aList);
						
						if (initDone && autoBuild && buildMutex != null) {
							Engine.logEngine.trace("(NgxBuilder@"+ project.getName()+") start moveFilesForce for consumer update");
							moveFilesForce();
							Engine.logEngine.trace("(NgxBuilder@"+ project.getName()+") end moveFilesForce for consumer update");
						}
						
						long t1 = System.currentTimeMillis();
						Engine.logEngine.debug("("+ builderType +") Application source files updated for ionic project '"+ project.getName() +"' in "+ (t1-t0) + "ms");
					} else {
						cleanDirectories();
						throw new EngineException("Template project minimum "+ appTplVersion +" is required for this project. Current used is "+ usedTplVersion +"\n" +
								"You can change template by configuring the 'Template project' property of your project's 'Application' object.\n" + 
								"Then, be sure to update the project node modules packages (Application Right Click->Update packages and execute) \n");
					}
				}
			}
		}
		catch (EngineException e) {
			throw e;
		}
		catch (Exception e) {
			throw new EngineException("Unable to update application source files for ionic project '"+ project.getName() +"'",e);
		}
	}

	private void do_updateSourceFiles() throws EngineException {
		try {
			MobileApplication mobileApplication = project.getMobileApplication();
			if (mobileApplication != null) {
				ApplicationComponent application = (ApplicationComponent) mobileApplication.getApplicationComponent();
				if (application != null) {
					String appTplVersion = application.requiredTplVersion();
					if (compareVersions(tplVersion, appTplVersion) >= 0) {
						long t0 = System.currentTimeMillis();
						// the first generation writes all the sources, even of the components whose contents
						// were computed before, as when an engine without Studio builds an edited application
						boolean all = !initDone;
						for (UISharedComponent comp: application.getSharedComponentList()) {
							if (all || comp.isReset()) {
								writeCompSourceFiles(comp);
							}
						}
						for (PageComponent page : application.getPageComponentList()) {
							if (all || page.isReset()) {
								writePageSourceFiles(page);
							}
						}
						if (all || application.isReset()) {
							removeUselessComps(application);
							removeUselessPages(application);
							writeAppSourceFiles(application);
							if (initDone && buildMutex == null) {
								updateConsumer();
							}
						}
						
						long t1 = System.currentTimeMillis();
						Engine.logEngine.debug("("+ builderType +") Application source files updated for ionic project '"+ project.getName() +"' in "+ (t1-t0) + "ms");
					} else {
						cleanDirectories();
						throw new EngineException("Template project minimum "+ appTplVersion +" is required for this project.\n" +
								"You can change template by configuring the 'Template project' property of your project's 'Application' object.\n" + 
								"Then, be sure to update the project node modules packages (Application Right Click->Update packages and execute) \n");
					}

				}
			}
		}
		catch (EngineException e) {
			throw e;
		}
		catch (Exception e) {
			throw new EngineException("Unable to update application source files for ionic project '"+ project.getName() +"'",e);
		}
	}
	
	private void writePageTemplate(PageComponent page) throws EngineException {
		try {
			if (page != null) {
				String pageName = page.getName();
				File pageDir = pageDir(page);
				File pageHtmlFile = new File(pageDir, pageName.toLowerCase() + ".html");
				String computedTemplate = page.getComputedTemplate();
				writeFile(pageHtmlFile, computedTemplate, "UTF-8");

				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Ionic template file generated for page '"+pageName+"'");
				}
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic page template file",e);
		}
	}

	private void writeCompTemplate(UISharedComponent comp) throws EngineException {
		try {
			if (comp != null) {
				File compHtmlFile = new File(compDir(comp), compFileName(comp) + ".html");
				String computedTemplate = comp.getComputedTemplate();
				writeFile(compHtmlFile, computedTemplate, "UTF-8");

				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Ionic template file generated for component '"+comp.getName()+"'");
				}
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic page template file",e);
		}
	}

	private void writePageStyle(PageComponent page) throws EngineException {
		try {
			if (page != null) {
				String pageName = page.getName();
				File pageDir = pageDir(page);
				File pageScssFile = new File(pageDir, pageName.toLowerCase() + ".scss");
				String computedScss = page.getComputedStyle();
				writeFile(pageScssFile, computedScss, "UTF-8");

				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Ionic scss file generated for page '"+pageName+"'");
				}
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic page scss file",e);
		}
	}

	private void writeCompStyle(UISharedComponent comp) throws EngineException {
		try {
			if (comp != null) {
				File compScssFile = new File(compDir(comp), compFileName(comp) + ".scss");
				String computedScss = comp.getComputedStyle();
				writeFile(compScssFile, computedScss, "UTF-8");

				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Ionic scss file generated for component '"+comp.getName()+"'");
				}
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic page scss file",e);
		}
	}

	@Override
	public String getTempTsRelativePath(final IPageComponent pageComponent) throws EngineException {
		PageComponent page = (PageComponent) pageComponent;
		try {
			if (page != null) {
				String pageName = page.getName();
				File pageDir = pageDir(page);
				File tempTsFile = new File(pageDir, pageName.toLowerCase() + ".temp.ts");
				String filePath = tempTsFile.getPath().replace(projectDir.getPath(), File.separator);
				return filePath;
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write page temp ts file",e);
		}
		return null;
	}

	@Override
	public String getTempTsRelativePath(final ISharedComponent compComponent) throws EngineException {
		UISharedComponent comp = (UISharedComponent) compComponent;
		try {
			if (comp != null) {
				File tempTsFile = new File(compDir(comp), compFileName(comp) + ".temp.ts");
				String filePath = tempTsFile.getPath().replace(projectDir.getPath(), File.separator);
				return filePath;
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write component temp ts file",e);
		}
		return null;
	}

	@Override
	public String getFunctionTempTsRelativePath(final IUIComponent uiComponent) throws EngineException {
		UIComponent uic = (UIComponent)uiComponent;
		IScriptComponent main = uic.getMainScriptComponent();
		if (main != null) {
			File tempTsDir = null;
			String tempTsFileName = null;

			if (main instanceof ApplicationComponent) {
				UIActionStack stack = uic.getSharedAction();
				tempTsDir = stack == null ? appDir : servicesDir;
				tempTsFileName = stack == null ? "app.component.function.temp.ts" : "actionbeans.service.function.temp.ts";
			}
			if (main instanceof PageComponent) {
				PageComponent page = (PageComponent)main;
				String pageName = page.getName();
				tempTsDir = pageDir(page);
				tempTsFileName = pageName.toLowerCase() + ".function.temp.ts";
			}
			if (main instanceof UISharedComponent) {
				UISharedComponent comp = (UISharedComponent)main;
				tempTsDir = compDir(comp);
				tempTsFileName = compFileName(comp) + ".function.temp.ts";
			}

			if (tempTsDir != null && tempTsFileName != null) {
				if (uiComponent instanceof UICustomAction) {
					tempTsFileName = "CTS" + ((UICustomAction) uiComponent).priority + ".temp.ts";
				}

				File tempTsFile = new File(tempTsDir, tempTsFileName);
				return tempTsFile.getPath().replace(projectDir.getPath(), File.separator);
			}			
		}
		return null;
	}

	@Override
	public void writeFunctionTempTsFile(final IUIComponent uiComponent, String functionMarker) throws EngineException {
		UIComponent uic = (UIComponent)uiComponent;
		try {
			IScriptComponent main = uic.getMainScriptComponent();
			if (main != null) {
				String tempTsFileName = null, tsContent = null;
				File tempTsDir = null;
				UIActionStack sharedAction = null;

				if (main instanceof ApplicationComponent) {
					sharedAction = uic.getSharedAction();

					tempTsDir = sharedAction == null ? appDir : servicesDir;
					tempTsFileName = sharedAction == null ? "app.component.function.temp.ts" : "actionbeans.service.function.temp.ts";

					File appTsFile = sharedAction == null ? new File(appDir, "app.component.ts") : 
						new File(servicesDir, "actionbeans.service.ts");
					synchronized (writtenFiles) {
						if (writtenFiles.contains(appTsFile)) {
							File appTsFileTmp = toTmpFile(appTsFile);
							if (appTsFileTmp.exists()) {
								appTsFile = appTsFileTmp;
							}
						}
					}

					tsContent = FileUtils.readFileToString(appTsFile, "UTF-8");
				}
				if (main instanceof PageComponent) {
					PageComponent page = (PageComponent)main;
					String pageName = page.getName();
					tempTsDir = pageDir(page);
					tempTsFileName = pageName.toLowerCase() + ".function.temp.ts";

					if (page.isEnabled()) {
						File pageTsFile = new File(tempTsDir, pageName.toLowerCase() + ".ts");
						synchronized (writtenFiles) {
							if (writtenFiles.contains(pageTsFile)) {
								File pageTsFileTmp = toTmpFile(pageTsFile);
								if (pageTsFileTmp.exists()) {
									pageTsFile = pageTsFileTmp;
								}
							}
						}

						tsContent = FileUtils.readFileToString(pageTsFile, "UTF-8");
					} else {
						tsContent = getPageTsContent(page);
					}
				}
				if (main instanceof UISharedComponent) {
					UISharedComponent comp = (UISharedComponent)main;
					tempTsDir = compDir(comp);
					tempTsFileName = compFileName(comp) + ".function.temp.ts";

					boolean isEnabled = true;
					if (isEnabled) {
						File compTsFile = new File(tempTsDir, compFileName(comp) + ".ts");
						synchronized (writtenFiles) {
							if (writtenFiles.contains(compTsFile)) {
								File compTsFileTmp = toTmpFile(compTsFile);
								if (compTsFileTmp.exists()) {
									compTsFile = compTsFileTmp;
								}
							}
						}

						tsContent = FileUtils.readFileToString(compTsFile, "UTF-8");
					} else {
						tsContent = getCompTsContent(comp);
					}
				}

				// Replace all Begin_c8o_XXX, End_c8o_XXX except for functionMarker
				tsContent = toFunctionTempTs(tsContent, functionMarker);

				// CustomAction : reduce code lines (action's function only)
				if (tempTsDir != null && tempTsFileName != null) {
					if (uiComponent instanceof UICustomAction) {
						UICustomAction uica = (UICustomAction)uic;
						tempTsFileName = "CTS" + uica.priority + ".temp.ts";
						int index = tsContent.indexOf("export class ");
						if (index != -1) {
							String classType = uica.getMainClassType();
							String sImport = "";
							if (main instanceof ApplicationComponent) {
								if (uic.getSharedAction() == null) {
									sImport = "import { "+ classType +" } from './app.component';";
								}
							} else if (main instanceof PageComponent) {
								sImport = "import { "+ classType +" } from './"+ classType.toLowerCase() +"';";
							} else if (main instanceof UISharedComponent) {
								sImport = "import { "+ compName((UISharedComponent)main) +" } from './"+ compFileName((UISharedComponent)main) +"';";
							}

							int i = tsContent.indexOf("{", index);
							tsContent = tsContent.substring(0, i+1) + System.lineSeparator() +
									uica.getActionCode() + System.lineSeparator() +
									"}" + System.lineSeparator();

							tsContent = tsContent.replace("@Component", sImport + System.lineSeparator() + "@Component");
							tsContent = tsContent.replace("export class "+ classType +" ", "export class _Type_ ");
						}
					}
				}

				// Write file (do not need delay)
				tsContent = LsPattern.matcher(tsContent).replaceAll(System.lineSeparator());
				File tempTsFile = new File(tempTsDir, tempTsFileName);
				write(tempTsFile, tsContent);
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write function temp ts file",e);
		}
	}

	private static final Pattern pFunctionMarker = Pattern.compile("/\\*Begin_c8o_function:(.+)\\*/");
	private static final String functionBegin = "/*Begin_c8o_function:";
	private static final String functionEnd = "/*End_c8o_function:";

	/**
	 * The TS content for the class editor: each function marker of the content replaced by "//---id---",
	 * cut after endMarker and closed. A page of thousands of functions has megabytes of content: when the
	 * marker ids have no '*' nor '/', the content is cut first and its markers replaced in one pass, which
	 * gives the same result as replacing all the markers of each id in turn then cutting.
	 */
	private static String toTempTs(String tsContent, String endMarker) {
		List<String> markerIds = new ArrayList<String>();
		boolean plainIds = true;
		Matcher matcher = pFunctionMarker.matcher(tsContent);
		while (matcher.find()) {
			String markerId = matcher.group(1);
			markerIds.add(markerId);
			plainIds &= markerId.indexOf('*') == -1 && markerId.indexOf('/') == -1;
		}
		if (!plainIds || hasSharedSlash(tsContent)) {
			for (String markerId: markerIds) {
				String beginMarker = functionBegin + markerId + "*/";
				String endFunctionMarker = functionEnd + markerId + "*/";
				tsContent = tsContent.replace(beginMarker, "//---"+markerId+"---");
				tsContent = tsContent.replace(endFunctionMarker, "//---"+markerId+"---");
			}
			int index = tsContent.indexOf(endMarker);
			if (index != -1) {
				tsContent = tsContent.substring(0, index) + endMarker + System.lineSeparator() + "}";
			}
			return tsContent;
		}
		
		int index = tsContent.indexOf(endMarker);
		StringBuilder sb = replaceMarkers(tsContent, index == -1 ? tsContent.length() : index, new HashSet<String>(markerIds), functionBegin, functionEnd);
		if (index != -1) {
			sb.append(endMarker).append(System.lineSeparator()).append("}");
		}
		return sb.toString();
	}

	/**
	 * Whether the closing slash of a marker can also open the next one: replacing the markers of each id in turn
	 * replaces both, these contents keep that way.
	 */
	private static boolean hasSharedSlash(String tsContent) {
		return tsContent.contains("*/*Begin_c8o_") || tsContent.contains("*/*End_c8o_");
	}

	private static final Pattern pMarker = Pattern.compile("/\\*Begin_c8o_(.+)\\*/");
	private static final String markerBegin = "/*Begin_c8o_";
	private static final String markerEnd = "/*End_c8o_";

	/**
	 * The TS content for the function editor: each marker of the content but the ones of keptMarkerId replaced
	 * by "//---id---". The content of a page or of the shared actions has thousands of markers: when the marker
	 * ids have no '*' nor '/', the markers are replaced in one pass, which gives the same result as replacing
	 * all the markers of each id in turn.
	 */
	private static String toFunctionTempTs(String tsContent, String keptMarkerId) {
		List<String> markerIds = new ArrayList<String>();
		boolean plainIds = true;
		Matcher matcher = pMarker.matcher(tsContent);
		while (matcher.find()) {
			String markerId = matcher.group(1);
			if (!markerId.equals(keptMarkerId)) {
				markerIds.add(markerId);
			}
			plainIds &= markerId.indexOf('*') == -1 && markerId.indexOf('/') == -1;
		}
		if (!plainIds || hasSharedSlash(tsContent)) {
			for (String markerId: markerIds) {
				String beginMarker = markerBegin + markerId + "*/";
				String endMarker = markerEnd + markerId + "*/";
				tsContent = tsContent.replace(beginMarker, "//---"+markerId+"---");
				tsContent = tsContent.replace(endMarker, "//---"+markerId+"---");
			}
			return tsContent;
		}
		return replaceMarkers(tsContent, tsContent.length(), new HashSet<String>(markerIds), markerBegin, markerEnd).toString();
	}

	/**
	 * The first length chars of tsContent, each begin and end marker of an id of ids replaced by "//---id---".
	 * The ids having no '*' nor '/' and no closing slash opening a marker, the markers cannot overlap.
	 */
	private static StringBuilder replaceMarkers(String tsContent, int length, Set<String> ids, String begin, String end) {
		StringBuilder sb = new StringBuilder(length + 64);
		int copied = 0, from = 0;
		int nextBegin = tsContent.indexOf(begin), nextEnd = tsContent.indexOf(end);
		while (true) {
			if (nextBegin != -1 && nextBegin < from) {
				nextBegin = tsContent.indexOf(begin, from);
			}
			if (nextEnd != -1 && nextEnd < from) {
				nextEnd = tsContent.indexOf(end, from);
			}
			int start = nextBegin == -1 ? nextEnd : nextEnd == -1 ? nextBegin : Math.min(nextBegin, nextEnd);
			if (start == -1 || start >= length) {
				break;
			}
			int idStart = start + (start == nextBegin ? begin : end).length();
			int close = tsContent.indexOf("*/", idStart);
			if (close != -1 && close + 2 <= length) {
				String id = tsContent.substring(idStart, close);
				if (ids.contains(id)) {
					sb.append(tsContent, copied, start).append("//---").append(id).append("---");
					copied = from = close + 2;
					continue;
				}
			}
			from = start + 2;
		}
		return sb.append(tsContent, copied, length);
	}

	@Override
	public void writePageTempTs(final IPageComponent pageComponent) throws EngineException {
		PageComponent page = (PageComponent) pageComponent;
		try {
			if (page != null) {
				String pageName = page.getName();
				File pageDir = pageDir(page);

				String tsContent;
				if (page.isEnabled()) {
					File pageTsFile = new File(pageDir, pageName.toLowerCase() + ".ts");

					synchronized (writtenFiles) {
						if (writtenFiles.contains(pageTsFile)) {
							File pageTsFileTmp = toTmpFile(pageTsFile);
							if (pageTsFileTmp.exists()) {
								pageTsFile = pageTsFileTmp;
							}
						}
					}

					tsContent = FileUtils.readFileToString(pageTsFile, "UTF-8");
				} else {
					tsContent = getPageTsContent(page);
				}

				// Replace all Begin_c8o_function:XXX, End_c8o_function:XXX and remove all CTSXXX
				tsContent = toTempTs(tsContent, "/*End_c8o_PageFunction*/");

				// Write file if needed (do not need delay)
				tsContent = LsPattern.matcher(tsContent).replaceAll(System.lineSeparator());
				File tempTsFile = new File(pageDir, pageName.toLowerCase() + ".temp.ts");
				write(tempTsFile, tsContent);
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic page temp ts file",e);
		}
	}

	@Override
	public void writeCompTempTs(final ISharedComponent compComponent) throws EngineException {
		UISharedComponent comp = (UISharedComponent) compComponent;
		try {
			if (comp != null) {
				File compDir = compDir(comp);

				String tsContent;
				boolean isEnabled = true;
				if (isEnabled) {
					File compTsFile = new File(compDir, compFileName(comp) + ".ts");

					synchronized (writtenFiles) {
						if (writtenFiles.contains(compTsFile)) {
							File compTsFileTmp = toTmpFile(compTsFile);
							if (compTsFileTmp.exists()) {
								compTsFile = compTsFileTmp;
							}
						}
					}

					tsContent = FileUtils.readFileToString(compTsFile, "UTF-8");
				} else {
					tsContent = getCompTsContent(comp);
				}

				// Replace all Begin_c8o_function:XXX, End_c8o_function:XXX and remove all CTSXXX
				tsContent = toTempTs(tsContent, "/*End_c8o_CompFunction*/");

				// Write file if needed (do not need delay)
				tsContent = LsPattern.matcher(tsContent).replaceAll(System.lineSeparator());
				File tempTsFile = new File(compDir, compFileName(comp) + ".temp.ts");
				write(tempTsFile, tsContent);
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic component temp ts file",e);
		}
	}

	private void writePageTs(PageComponent page) throws EngineException {
		try {
			if (page != null) {
				String pageName = page.getName();
				File pageDir = pageDir(page);
				File pageTsFile = new File(pageDir, pageName.toLowerCase() + ".ts");
				writeFile(pageTsFile, getPageTsContent(page, true), "UTF-8");

				File tempTsFile = new File(pageDir, pageName.toLowerCase() + ".temp.ts");
				if (tempTsFile.exists()) {
					writePageTempTs(page);
				}
				
				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Ionic ts file generated for page '"+pageName+"'");
				}
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic page ts file",e);
		}
	}

	private void writeCompTs(UISharedComponent comp) throws EngineException {
		try {
			if (comp != null) {
				File compTsFile = new File(compDir(comp), compFileName(comp) + ".ts");
				writeFile(compTsFile, getCompTsContent(comp, true), "UTF-8");

				File tempTsFile = new File(compDir(comp), compFileName(comp) + ".temp.ts");
				if (tempTsFile.exists()) {
					writeCompTempTs((UISharedRegularComponent)comp);
				}
				
				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Ionic ts file generated for component '"+comp.getName()+"'");
				}
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic page ts file",e);
		}
	}

	private void writePageRoutingTs(PageComponent page) throws EngineException {
		try {
			if (page != null) {
				boolean tplIsStandalone = page.isTplStandalone();
				File pageDir = pageDir(page);
				String pageName = page.getName();

				String c8o_PageRoutingModuleName =  page.getName() + (!tplIsStandalone ? "RoutingModule" : "Route");

				String c8o_PageImport = "import { "+pageName+" } from \"./"+pageName.toLowerCase()+"\";" + System.lineSeparator();

				String c8o_PageChildRoute = "";
				String c8o_PageChildRoutes = "";
				for (Contributor contributor : page.getContributors()) {
					for (String route: contributor.getModuleNgRoutes(page.getSegment())) {
						if (route.indexOf("redirectTo") == -1) {
							c8o_PageChildRoutes += c8o_PageChildRoutes.isEmpty() ? System.lineSeparator() : "";
							c8o_PageChildRoutes += "\t"+ route + "," + System.lineSeparator();
						} else {
							if (c8o_PageChildRoute.isEmpty()) {
								c8o_PageChildRoute += "\t"+ route + "," + System.lineSeparator();
							}
						}
					}
				}

				String c8o_PageRoutes = "";
				c8o_PageRoutes += "{ path: '', component: "+ pageName +", canActivate: [GuardsService], canDeactivate: [GuardsService], children: [";
				c8o_PageRoutes += c8o_PageChildRoutes;
				c8o_PageRoutes += c8o_PageChildRoute;
				c8o_PageRoutes += "]}," + System.lineSeparator();

				File pageRoutingTpl = new File(ionicTplDir, !tplIsStandalone ? "src/page-routing.module.tpl": "src/page.routes.tpl");
				String mContent = FileUtils.readFileToString(pageRoutingTpl, "UTF-8");
				mContent = replaceAll(mContent, "/\\*\\=c8o_PageImport\\*/", c8o_PageImport);
				mContent = replaceAll(mContent, "/\\*\\=c8o_PageRoutes\\*/", c8o_PageRoutes);
				mContent = replaceAll(mContent, "/\\*\\=c8o_PageRoutingModuleName\\*/", c8o_PageRoutingModuleName);

				File pageRoutingTsFile = new File(pageDir, pageName.toLowerCase() + (!tplIsStandalone ? "-routing.module.ts" : ".routes.ts"));
				writeFile(pageRoutingTsFile, mContent, "UTF-8");


				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Ionic routing module ts file generated for page '"+ page.getName()+"'");
				}

			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic page routing ts file",e);
		}
	}

	private void writePageModuleTs(PageComponent page) throws EngineException {
		try {
			if (page != null) {
				if (page.compareToTplVersion("7.7.0.2") >= 0 && !page.isTplStandalone()) {
					String pageName = page.getName();
					File pageDir = pageDir(page);
					File pageModuleTsFile = new File(pageDir, pageName.toLowerCase() + ".module.ts");
					writeFile(pageModuleTsFile, getPageModuleTsContent(page), "UTF-8");

					if (initDone) {
						Engine.logEngine.trace("("+ builderType +") Ionic module file generated for page '"+pageName+"'");
					}
				}
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic page module file",e);
		}
	}

	private void writeCompModuleTs(UISharedComponent comp) throws EngineException {
		try {
			if (comp != null) {
				if (!comp.isTplStandalone()) {
					File compModuleTsFile = new File(compDir(comp), compFileName(comp) + ".module.ts");
					if (comp.getSharedModuleFullName().isBlank()) {
						writeFile(compModuleTsFile, getCompModuleTsContent(comp), "UTF-8");
					} else {
						writeFile(compModuleTsFile, "", "UTF-8");
					}
	
					if (initDone) {
						Engine.logEngine.trace("("+ builderType +") Ionic module file generated for component '"+comp.getName()+"'");
					}
				}
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic page module file",e);
		}
	}

	private void writeCompSharedModuleTs(ApplicationComponent application, String sharedModule, List<UISharedComponent> list) throws EngineException {
		try {
			if (!application.isTplStandalone()) {
				if (sharedModule != null && !sharedModule.isBlank()) {
					String simpleModule = UISharedComponent.simpleModuleName(sharedModule);
					String sharedModuleFileName = simpleModule.toLowerCase() + ".module.ts";
					String sharedModuleName = simpleModule + "Module";
					
					File sharedModuleTsFile = new File(componentsDir, sharedModuleFileName);
					if (application.hasSharedModule(sharedModule) && list != null && !list.isEmpty()) {
						writeFile(sharedModuleTsFile, getCompSharedModuleTsContent(sharedModuleName, list), "UTF-8");
					} else if (sharedModuleTsFile.exists()) {
						writeFile(sharedModuleTsFile, "", "UTF-8");
					}
					if (initDone) {
						Engine.logEngine.trace("("+ builderType +") Ionic shared module file generated '"+sharedModule+"'");
					}
				}
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write shared module file",e);
		}
	}
	
	@Override
	protected Map<String,String> getTplAppCompTsImports() {
		if (tpl_appCompTsImports == null) {
			tpl_appCompTsImports = initTplImports(new File(ionicTplDir, "src/app/app.component.ts"));
		}
		return tpl_appCompTsImports;
	}
	
	protected Map<String,String> getTplMainTsImports() {
		if (tpl_mainTsImports == null) {
			tpl_mainTsImports = initTplImports(new File(ionicTplDir, "src/main.ts"));
		}
		return tpl_mainTsImports;
	}

	@Override
	protected Map<String,String> getTplPageTsImports() {
		if (tpl_pageTsImports == null) {
			tpl_pageTsImports = initTplImports(new File(ionicTplDir, "src/page.tpl"));
		}
		return tpl_pageTsImports;
	}

	@Override
	protected Map<String,String> getTplCompTsImports() {
		if (tpl_compTsImports == null) {
			tpl_compTsImports = initTplImports(new File(ionicTplDir, "src/comp.tpl"));
		}
		return tpl_compTsImports;
	}

	private Map<String,String> getTplAppModuleTsImports() {
		if (tpl_appModuleTsImports == null) {
			tpl_appModuleTsImports = initTplImports(new File(ionicTplDir, "src/app/app.module.ts"));
		}
		return tpl_appModuleTsImports;
	}

	private Map<String,String> getTplPageModuleTsImports() {
		if (tpl_pageModuleTsImports == null) {
			tpl_pageModuleTsImports = initTplImports(new File(ionicTplDir, "src/page.module.tpl"));
		}
		return tpl_pageModuleTsImports;
	}

	private Map<String,String> getTplCompModuleTsImports() {
		if (tpl_compModuleTsImports == null) {
			tpl_compModuleTsImports = initTplImports(new File(ionicTplDir, "src/comp.module.tpl"));
		}
		return tpl_compModuleTsImports;
	}

	private String getTplAppModuleNgImports() {
		return this.getTplAppNgImports("src/app/app.module.ts");
	}

	private String getTplAppNgImports(String path) {
		if (tpl_appModuleNgImports == null) {
			try {
				String tsContent = FileUtils.readFileToString(new File(ionicTplDir, path), "UTF-8");
				tpl_appModuleNgImports = getMarker(tsContent, "NgModules")
						.replaceAll("/\\*Begin_c8o_NgModules\\*/","")
						.replaceAll("/\\*End_c8o_NgModules\\*/","")
						.replaceAll("\r\n", "").replaceAll("\n", "")
						.replaceAll("\t", "")
						.replaceAll("\\s", "");
			} catch (Exception e) {
				e.printStackTrace();
				tpl_appModuleNgImports = "";
			}
		}
		return tpl_appModuleNgImports;
	}

	private String getTplPageModuleNgImports() {
		if (tpl_pageModuleNgImports == null) {
			try {
				String tsContent = FileUtils.readFileToString(new File(ionicTplDir, "src/page.module.tpl"), "UTF-8");
				tpl_pageModuleNgImports = getMarker(tsContent, "NgModules")
						.replaceAll("/\\*Begin_c8o_NgModules\\*/","")
						.replaceAll("/\\*End_c8o_NgModules\\*/","")
						.replaceAll("\r\n", "").replaceAll("\n", "")
						.replaceAll("\t", "")
						.replaceAll("\\s", "");
			} catch (Exception e) {
				e.printStackTrace();
				tpl_pageModuleNgImports = "";
			}
		}
		return tpl_pageModuleNgImports;
	}

	private String getTplCompModuleNgImports() {
		if (tpl_compModuleNgImports == null) {
			try {
				String tsContent = FileUtils.readFileToString(new File(ionicTplDir, "src/comp.module.tpl"), "UTF-8");
				tpl_compModuleNgImports = getMarker(tsContent, "NgModules")
						.replaceAll("/\\*Begin_c8o_NgModules\\*/","")
						.replaceAll("/\\*End_c8o_NgModules\\*/","")
						.replaceAll("\r\n", "").replaceAll("\n", "")
						.replaceAll("\t", "")
						.replaceAll("\\s", "");
			} catch (Exception e) {
				e.printStackTrace();
				tpl_compModuleNgImports = "";
			}
		}
		return tpl_compModuleNgImports;
	}
	
	private String getTplAppModuleNgProviders() {
		return this.getTplAppNgProviders("src/app/app.module.ts");
	}
	
	private String getTplAppNgProviders(String path) {
		if (tpl_appModuleNgProviders == null) {
			try {
				String tsContent = FileUtils.readFileToString(new File(ionicTplDir, path), "UTF-8");
				tpl_appModuleNgProviders = getMarker(tsContent, "NgProviders")
						.replaceAll("/\\*Begin_c8o_NgProviders\\*/","")
						.replaceAll("/\\*End_c8o_NgProviders\\*/","")
						.replaceAll("\r\n", "").replaceAll("\n", "")
						.replaceAll("\t", "")
						.replaceAll("\\s", "");
			} catch (Exception e) {
				e.printStackTrace();
				tpl_appModuleNgProviders = "";
			}
		}
		return tpl_appModuleNgProviders;
	}

	private String getTplPageModuleNgProviders() {
		if (tpl_pageModuleNgProviders == null) {
			try {
				String tsContent = FileUtils.readFileToString(new File(ionicTplDir, "src/page.module.tpl"), "UTF-8");
				tpl_pageModuleNgProviders = getMarker(tsContent, "NgProviders")
						.replaceAll("/\\*Begin_c8o_NgProviders\\*/","")
						.replaceAll("/\\*End_c8o_NgProviders\\*/","")
						.replaceAll("\r\n", "").replaceAll("\n", "")
						.replaceAll("\t", "")
						.replaceAll("\\s", "");
			} catch (Exception e) {
				e.printStackTrace();
				tpl_pageModuleNgProviders = "";
			}
		}
		return tpl_pageModuleNgProviders;
	}

	private String getTplCompModuleNgProviders() {
		if (tpl_compModuleNgProviders == null) {
			try {
				String tsContent = FileUtils.readFileToString(new File(ionicTplDir, "src/comp.module.tpl"), "UTF-8");
				tpl_compModuleNgProviders = getMarker(tsContent, "NgProviders")
						.replaceAll("/\\*Begin_c8o_NgProviders\\*/","")
						.replaceAll("/\\*End_c8o_NgProviders\\*/","")
						.replaceAll("\r\n", "").replaceAll("\n", "")
						.replaceAll("\t", "")
						.replaceAll("\\s", "");
			} catch (Exception e) {
				e.printStackTrace();
				tpl_compModuleNgProviders = "";
			}
		}
		return tpl_compModuleNgProviders;
	}

	private String getTplAppModuleNgDeclarations() {
		if (tpl_appModuleNgDeclarations == null) {
			try {
				String tsContent = FileUtils.readFileToString(new File(ionicTplDir, "src/app/app.module.ts"), "UTF-8");
				tpl_appModuleNgDeclarations = getMarker(tsContent, "NgDeclarations")
						.replaceAll("/\\*Begin_c8o_NgDeclarations\\*/","")
						.replaceAll("/\\*End_c8o_NgDeclarations\\*/","")
						.replaceAll("\r\n", "").replaceAll("\n", "")
						.replaceAll("\t", "")
						.replaceAll("\\s", "");
			} catch (Exception e) {
				e.printStackTrace();
				tpl_appModuleNgDeclarations = "";
			}
		}
		return tpl_appModuleNgDeclarations;
	}

	private String getTplPageModuleNgDeclarations() {
		if (tpl_pageModuleNgDeclarations == null) {
			try {
				String tsContent = FileUtils.readFileToString(new File(ionicTplDir, "src/page.module.tpl"), "UTF-8");
				tpl_pageModuleNgDeclarations = getMarker(tsContent, "NgDeclarations")
						.replaceAll("/\\*Begin_c8o_NgDeclarations\\*/","")
						.replaceAll("/\\*End_c8o_NgDeclarations\\*/","")
						.replaceAll("\r\n", "").replaceAll("\n", "")
						.replaceAll("\t", "")
						.replaceAll("\\s", "");
			} catch (Exception e) {
				e.printStackTrace();
				tpl_pageModuleNgDeclarations = "";
			}
		}
		return tpl_pageModuleNgDeclarations;
	}

	private String getTplCompModuleNgDeclarations() {
		if (tpl_compModuleNgDeclarations == null) {
			try {
				String tsContent = FileUtils.readFileToString(new File(ionicTplDir, "src/comp.module.tpl"), "UTF-8");
				tpl_compModuleNgDeclarations = getMarker(tsContent, "NgDeclarations")
						.replaceAll("/\\*Begin_c8o_NgDeclarations\\*/","")
						.replaceAll("/\\*End_c8o_NgDeclarations\\*/","")
						.replaceAll("\r\n", "").replaceAll("\n", "")
						.replaceAll("\t", "")
						.replaceAll("\\s", "");
			} catch (Exception e) {
				e.printStackTrace();
				tpl_compModuleNgDeclarations = "";
			}
		}
		return tpl_compModuleNgDeclarations;
	}

	private String getTplAppModuleNgComponents() {
		if (tpl_appModuleNgComponents == null) {
			try {
				String tsContent = FileUtils.readFileToString(new File(ionicTplDir, "src/app/app.module.ts"), "UTF-8");
				tpl_appModuleNgComponents = getMarker(tsContent, "NgComponents")
						.replaceAll("/\\*Begin_c8o_NgComponents\\*/","")
						.replaceAll("/\\*End_c8o_NgComponents\\*/","")
						.replaceAll("\r\n", "").replaceAll("\n", "")
						.replaceAll("\t", "")
						.replaceAll("\\s", "");
			} catch (Exception e) {
				e.printStackTrace();
				tpl_appModuleNgComponents = "";
			}
		}
		return tpl_appModuleNgComponents;
	}

	private String getTplPageModuleNgComponents() {
		if (tpl_pageModuleNgComponents == null) {
			try {
				String tsContent = FileUtils.readFileToString(new File(ionicTplDir, "src/page.module.tpl"), "UTF-8");
				tpl_pageModuleNgComponents = getMarker(tsContent, "NgComponents")
						.replaceAll("/\\*Begin_c8o_NgComponents\\*/","")
						.replaceAll("/\\*End_c8o_NgComponents\\*/","")
						.replaceAll("\r\n", "").replaceAll("\n", "")
						.replaceAll("\t", "")
						.replaceAll("\\s", "");
			} catch (Exception e) {
				e.printStackTrace();
				tpl_pageModuleNgComponents = "";
			}
		}
		return tpl_pageModuleNgComponents;
	}

	private String getTplCompModuleNgComponents() {
		if (tpl_compModuleNgComponents == null) {
			try {
				String tsContent = FileUtils.readFileToString(new File(ionicTplDir, "src/comp.module.tpl"), "UTF-8");
				tpl_compModuleNgComponents = getMarker(tsContent, "NgComponents")
						.replaceAll("/\\*Begin_c8o_NgComponents\\*/","")
						.replaceAll("/\\*End_c8o_NgComponents\\*/","")
						.replaceAll("\r\n", "").replaceAll("\n", "")
						.replaceAll("\t", "")
						.replaceAll("\\s", "");
			} catch (Exception e) {
				e.printStackTrace();
				tpl_compModuleNgComponents = "";
			}
		}
		return tpl_compModuleNgComponents;
	}

	private Map<String,String> getTplServiceActionTsImports() {
		if (tpl_serviceActionTsImports == null) {
			tpl_serviceActionTsImports = initTplImports(new File(ionicTplDir, "src/app/services/actionbeans.service.ts"));
		}
		return tpl_serviceActionTsImports;
	}

	private String getPageTsContent(PageComponent page) throws IOException {
		return getPageTsContent(page, false);
	}
	
	private String getPageTsContent(PageComponent page, boolean checkEnable) throws IOException {
		String pageName = page.getName();
		String c8o_PageName = pageName;
		String c8o_PageHistory = page.getDefaultHistory();
		String c8o_PagePriority = page.getPreloadPriority();
		String c8o_PageSegment = page.getSegment();
		String c8o_PageChangeDetection = page.getChangeDetectionStrategy();
		String c8o_PageTplUrl = pageName.toLowerCase() + ".html";
		String c8o_PageStyleUrls = pageName.toLowerCase() + ".scss";
		String c8o_PageSelector = "page-"+pageName.toLowerCase();
		String c8o_PageImports = page.getComputedImports();
		String c8o_PageDeclarations = page.getComputedDeclarations();
		String c8o_PageConstructors = page.getComputedConstructors();
		String c8o_PageFunctions = page.getComputedFunctions();
		
		boolean tplIsStandalone = page.isTplStandalone();
		
		// import local ts imports from page contributors
		String c8o_PageTsImports = "";
		if(!tplIsStandalone) {
			Map<String, String> page_ts_imports = new HashMap<>();
			for (Contributor contributor : page.getContributors()) {
				contributor.forContainer(page, () -> {
					page_ts_imports.putAll(contributor.getActionTsImports());
				});
			}
			Map<String, String> tpl_page_ts_imports = new HashMap<String, String>();
			tpl_page_ts_imports.putAll(getTplPageTsImports());
			if (!page_ts_imports.isEmpty()) {
				for (String comp : page_ts_imports.keySet()) {
					String from = page_ts_imports.get(comp);
					String entry = cleanImport(page, tpl_page_ts_imports, comp, from, true);
					if (!entry.isBlank()) {
						if (from.startsWith("/components") || from.startsWith("/pages")) {
							from = "../.." + from;
						}
						c8o_PageTsImports += "import "+ entry +" from '"+ from +"';" + System.lineSeparator();
					}
				}
			}
		}
		
		Map<String, File> comp_beans_dirs = new HashMap<>();
		String c8o_ModuleTsImports = "";
		String c8o_ModuleNgImports = "";
		String c8o_ModuleNgProviders = "";
		if (tplIsStandalone && page.isEnabled()) {
			Map<String, String> module_ts_imports = new HashMap<>();
			Set<String> module_ng_imports =  new HashSet<String>();
			Set<String> module_ng_providers =  new HashSet<String>();
			
			List<Contributor> contributors = page.getContributors();
			for (Contributor contributor : contributors) {
				contributor.forContainer(page, () -> {
					comp_beans_dirs.putAll(contributor.getCompBeanDir());
					module_ts_imports.putAll(contributor.getActionTsImports());
					module_ts_imports.putAll(contributor.getModuleTsImports());
					module_ng_imports.addAll(contributor.getModuleNgImports());
					module_ng_providers.addAll(contributor.getModuleNgProviders());
				});
			}
			// fix for BrowserAnimationsModule until it will be handled in config
			module_ts_imports.remove("BrowserAnimationsModule");
			module_ng_imports.remove("BrowserAnimationsModule");
			
			Map<String, String> tpl_ts_imports = new HashMap<String, String>();
			tpl_ts_imports.putAll(getTplPageModuleTsImports());
			if (!module_ts_imports.isEmpty()) {
				for (String comp : module_ts_imports.keySet()) {
					String from = module_ts_imports.get(comp);
					String entry = cleanImport(page, tpl_ts_imports, comp, from, true);
					if (!entry.isBlank()) {
						if (from.startsWith("/components") || from.startsWith("/pages") || from.startsWith("/directives")) {
							from = "../.." + from;
						}
						c8o_ModuleTsImports += "import "+ entry +" from '"+ from +"';" + System.lineSeparator();
					}
				}
			}
			//String tpl_ng_imports = getTplPageModuleNgImports();
			List<String> tpl_ng_imports = asCleanList(getTplPageModuleNgImports());
			if (!module_ng_imports.isEmpty()) {
				for (String module: module_ng_imports) {
					try {
						module = module.substring(0, module.indexOf("."));
					} catch (Exception e) {}
					if (!tpl_ng_imports.contains(asCleanString(module))) {
						c8o_ModuleNgImports += "\t" + module + "," + System.lineSeparator();
					}
				}
				if (!c8o_ModuleNgImports.isEmpty()) {
					c8o_ModuleNgImports = System.lineSeparator() + c8o_ModuleNgImports + System.lineSeparator();
				}
			}
			//String tpl_ng_providers = getTplPageModuleNgProviders();
			List<String> tpl_ng_providers = asCleanList(getTplPageModuleNgProviders());
			if (!module_ng_providers.isEmpty()) {
				for (String provider: module_ng_providers) {
					if (!tpl_ng_providers.contains(asCleanString(provider))) {
						c8o_ModuleNgProviders += "\t" + provider + "," + System.lineSeparator();
					}
				}
				if (!c8o_ModuleNgProviders.isEmpty()) {
					c8o_ModuleNgProviders = System.lineSeparator() + c8o_ModuleNgProviders;
				}
			}
		}	
		
		String scriptcontentstring = page.getScriptContent().getString();
		String c8o_UserCustoms = checkEnable ? (page.isEnabled() ? scriptcontentstring : "") : scriptcontentstring;

		File pageTplTs = new File(ionicTplDir, "src/page.tpl");
		String tsContent = FileUtils.readFileToString(pageTplTs, "UTF-8");
		if (tsContent.indexOf("standalone:") == -1) {
			tsContent = tsContent.replace("selector:", "standalone: false, selector:");
		}
		
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PagePriority\\*/","'"+c8o_PagePriority+"'");
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PageSegment\\*/","'"+c8o_PageSegment+"'");
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PageHistory\\*/",c8o_PageHistory);

		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PageSelector\\*/","'"+c8o_PageSelector+"'");
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PageTplUrl\\*/","'"+c8o_PageTplUrl+"'");
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PageStyleUrls\\*/","'"+c8o_PageStyleUrls+"'");
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PageChangeDetection\\*/",c8o_PageChangeDetection);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PageName\\*/",c8o_PageName);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PageImports\\*/",c8o_PageImports + c8o_PageTsImports + (!tplIsStandalone ? "" : c8o_ModuleTsImports));
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PageDeclarations\\*/",c8o_PageDeclarations);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PageConstructors\\*/",c8o_PageConstructors);
		if(tplIsStandalone) {
			tsContent = replaceAll(tsContent, "/\\*c8o_StandAloneNgModules\\*/", c8o_ModuleNgImports);
			tsContent = replaceAll(tsContent, "/\\*Begin_c8o_NgProviders\\*/",c8o_ModuleNgProviders);
			tsContent = replaceAll(tsContent, "/\\*End_c8o_NgProviders\\*/","");
		}

		Pattern pattern = Pattern.compile("/\\*Begin_c8o_(.+)\\*/"); // begin c8o marker
		Matcher matcher = pattern.matcher(tsContent);
		while (matcher.find()) {
			String markerId = matcher.group(1);
			String tplMarker = getMarker(tsContent, markerId);
			String customMarker = getMarker(c8o_UserCustoms, markerId);
			if (!customMarker.isEmpty()) {
				tsContent = tsContent.replace(tplMarker, customMarker);
			}
		}

		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PageFunctions\\*/", c8o_PageFunctions);

		if (tplIsStandalone) {
			this.createCompBeansDirFiles(comp_beans_dirs);
		}
		return tsContent;
	}
	
	private String getCompTsContent(UISharedComponent comp) throws IOException {
		return getCompTsContent(comp, false);
	}

	private String getCompTsContent(UISharedComponent comp, boolean checkEnable) throws IOException {
		String c8o_CompName = compName(comp);
		String c8o_CompChangeDetection = "ChangeDetectionStrategy.Default"; //comp.getChangeDetectionStrategy();
		String c8o_CompTplUrl = compFileName(comp) + ".html";
		String c8o_CompStyleUrls = compFileName(comp) + ".scss";
		String c8o_CompSelector = comp.getSelector();
		String c8o_CompImports = comp.getComputedImports();
		String c8o_CompInterfaces = comp.getComputedInterfaces();
		String c8o_CompDeclarations = comp.getComputedDeclarations();
		String c8o_CompConstructors = comp.getComputedConstructors();
		String c8o_CompInitializations = comp.getComputedInitializations();
		String c8o_CompFinallizations = comp.getComputedDispositions();
		String c8o_CompFunctions = comp.getComputedFunctions();
		
		
		String scriptcontentstring = comp.getScriptContent().getString();
		String c8o_UserCustoms = checkEnable ? (comp.isEnabled() ? scriptcontentstring : "") : scriptcontentstring;
		
		boolean tplIsStandalone = comp.isTplStandalone();

		// import local ts imports from comp contributors
		String c8o_CompTsImports = "";
		if(!tplIsStandalone) {
			Map<String, String> comp_ts_imports = new HashMap<>();
			for (Contributor contributor : comp.getContributors()) {
				contributor.forContainer(comp, () -> {
					comp_ts_imports.putAll(contributor.getActionTsImports());
				});
			}
			Map<String, String> tpl_comp_ts_imports = new HashMap<String, String>();
			tpl_comp_ts_imports.putAll(getTplCompTsImports());
			if (!comp_ts_imports.isEmpty()) {
				for (String compo : comp_ts_imports.keySet()) {
					String from = comp_ts_imports.get(compo);
					String entry = cleanImport(((UISharedRegularComponent) comp), tpl_comp_ts_imports, compo, from, true);
					if (!entry.isBlank()) {
						if (from.startsWith("/components") || from.startsWith("/pages")) {
							from = "../.." + from;
						}
						c8o_CompTsImports += "import "+ entry +" from '"+ from +"';" + System.lineSeparator();
					}
				}
			}
		}
		
		Map<String, File> comp_beans_dirs = new HashMap<>();
		String c8o_ModuleTsImports = "";
		String c8o_ModuleNgImports = "";
		String c8o_ModuleNgProviders = "";
		if (tplIsStandalone && comp.isEnabled()) {
			Map<String, String> module_ts_imports = new HashMap<>();
			Set<String> module_ng_imports =  new HashSet<String>();
			Set<String> module_ng_providers =  new HashSet<String>();
			
			List<Contributor> contributors = comp.getContributors();
			for (Contributor contributor : contributors) {
				contributor.forContainer(comp, () -> {
					comp_beans_dirs.putAll(contributor.getCompBeanDir());
					module_ts_imports.putAll(contributor.getActionTsImports());
					module_ts_imports.putAll(contributor.getModuleTsImports());
					module_ng_imports.addAll(contributor.getModuleNgImports());
					module_ng_providers.addAll(contributor.getModuleNgProviders());
				});
			}
			// fix for BrowserAnimationsModule until it will be handled in config
			module_ts_imports.remove("BrowserAnimationsModule");
			module_ng_imports.remove("BrowserAnimationsModule");
			
			
			Map<String, String> tpl_ts_imports = new HashMap<String, String>();
			tpl_ts_imports.putAll(getTplCompModuleTsImports());
			if (!module_ts_imports.isEmpty()) {
				for (String comps : module_ts_imports.keySet()) {
					String from = module_ts_imports.get(comps);
					String entry = cleanImport(((UISharedRegularComponent) comp), tpl_ts_imports, comps, from, true);
					if (!entry.isBlank()) {
						if (from.startsWith("/components") || from.startsWith("/pages") || from.startsWith("/directives")) {
							from = "../.." + from;
						}
						c8o_ModuleTsImports += "import "+ entry +" from '"+ from +"';" + System.lineSeparator();
					}
				}
			}
			
			//String tpl_ng_imports = getTplCompModuleNgImports();
			List<String> tpl_ng_imports = asCleanList(getTplCompModuleNgImports());
			if (!module_ng_imports.isEmpty()) {
				for (String module: module_ng_imports) {
					try {
						module = module.substring(0, module.indexOf("."));
					} catch (Exception e) {}
					if (!tpl_ng_imports.contains(asCleanString(module))) {
						c8o_ModuleNgImports += "\t" + module + "," + System.lineSeparator();
					}
				}
				if (!c8o_ModuleNgImports.isEmpty()) {
					c8o_ModuleNgImports = System.lineSeparator() + c8o_ModuleNgImports + System.lineSeparator();
				}
			}
			
			//String tpl_ng_providers = getTplCompModuleNgProviders();
			List<String> tpl_ng_providers = asCleanList(getTplCompModuleNgProviders());
			if (!module_ng_providers.isEmpty()) {
				for (String provider: module_ng_providers) {
					if (!tpl_ng_providers.contains(asCleanString(provider))) {
						c8o_ModuleNgProviders += "\t" + provider + "," + System.lineSeparator();
					}
				}
				if (!c8o_ModuleNgProviders.isEmpty()) {
					c8o_ModuleNgProviders = System.lineSeparator() + c8o_ModuleNgProviders;
				}
			}
		}

		File compTplTs = new File(ionicTplDir, "src/comp.tpl");
		String tsContent = FileUtils.readFileToString(compTplTs, "UTF-8");
		if (tsContent.indexOf("standalone:") == -1) {
			tsContent = tsContent.replace("selector:", "standalone: false, selector:");
		}
		
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_CompSelector\\*/","'"+c8o_CompSelector+"'");
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_CompTplUrl\\*/","'"+c8o_CompTplUrl+"'");
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_CompStyleUrls\\*/","'"+c8o_CompStyleUrls+"'");
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_CompChangeDetection\\*/",c8o_CompChangeDetection);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_CompName\\*/",c8o_CompName);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_CompImports\\*/",c8o_CompImports + c8o_CompTsImports + (!tplIsStandalone ? "" : c8o_ModuleTsImports));
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_CompInterfaces\\*/",c8o_CompInterfaces);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_CompDeclarations\\*/",c8o_CompDeclarations);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_CompConstructors\\*/",c8o_CompConstructors);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_CompInitializations\\*/",c8o_CompInitializations);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_CompFinallizations\\*/",c8o_CompFinallizations);
		if(tplIsStandalone) {
			tsContent = replaceAll(tsContent, "/\\*c8o_StandAloneNgModules\\*/",c8o_ModuleNgImports);
			tsContent = replaceAll(tsContent, "/\\*Begin_c8o_NgProviders\\*/",c8o_ModuleNgProviders);
			tsContent = replaceAll(tsContent, "/\\*End_c8o_NgProviders\\*/","");
		}
		
		Pattern pattern = Pattern.compile("/\\*Begin_c8o_(.+)\\*/"); // begin c8o marker
		Matcher matcher = pattern.matcher(tsContent);
		while (matcher.find()) {
			String markerId = matcher.group(1);
			String tplMarker = getMarker(tsContent, markerId);
			String customMarker = getMarker(c8o_UserCustoms, markerId);
			if (!customMarker.isEmpty()) {
				tsContent = tsContent.replace(tplMarker, customMarker);
			}
		}

		tsContent = replaceAll(tsContent, "/\\*\\=c8o_CompFunctions\\*/", c8o_CompFunctions);
		
		if(tplIsStandalone) {
			//createCompBeansDirFiles(comp);
			this.createCompBeansDirFiles(comp_beans_dirs);
		}
		
		return tsContent;
	}

	private String getPageModuleTsContent(PageComponent page) throws IOException {
		// contributors
		Map<String, File> comp_beans_dirs = new HashMap<>();
		Map<String, String> module_ts_imports = new HashMap<>();
		Set<String> module_ng_imports =  new HashSet<String>();
		Set<String> module_ng_providers =  new HashSet<String>();
		Set<String> module_ng_declarations =  new HashSet<String>();
		Set<String> module_ng_components =  new HashSet<String>();

		List<Contributor> contributors = page.getContributors();
		for (Contributor contributor : contributors) {
			contributor.forContainer(page, () -> {
				comp_beans_dirs.putAll(contributor.getCompBeanDir());
				module_ts_imports.putAll(contributor.getModuleTsImports());
				module_ng_imports.addAll(contributor.getModuleNgImports());
				module_ng_providers.addAll(contributor.getModuleNgProviders());
				module_ng_declarations.addAll(contributor.getModuleNgDeclarations());
				module_ng_components.addAll(contributor.getModuleNgComponents());
			});
		}
		// fix for BrowserAnimationsModule until it will be handled in config
		module_ts_imports.remove("BrowserAnimationsModule");
		module_ng_imports.remove("BrowserAnimationsModule");

		String c8o_ModuleTsImports = "";
		Map<String, String> tpl_ts_imports = new HashMap<String, String>();
		tpl_ts_imports.putAll(getTplPageModuleTsImports());
		if (!module_ts_imports.isEmpty()) {
			for (String comp : module_ts_imports.keySet()) {
				String from = module_ts_imports.get(comp);
				String entry = cleanImport(page, tpl_ts_imports, comp, from, false);
				if (!entry.isBlank()) {
					if (from.startsWith("/components") || from.startsWith("/pages")) {
						from = "../.." + from;
					}
					c8o_ModuleTsImports += "import "+ entry +" from '"+ from +"';" + System.lineSeparator();
				}
			}
		}

		String c8o_ModuleNgImports = "";
		String tpl_ng_imports = getTplPageModuleNgImports();
		if (!module_ng_imports.isEmpty()) {
			for (String module: module_ng_imports) {
				if (!tpl_ng_imports.contains(module)) {
					c8o_ModuleNgImports += "\t" + module + "," + System.lineSeparator();
				}
			}
			if (!c8o_ModuleNgImports.isEmpty()) {
				c8o_ModuleNgImports = System.lineSeparator() + c8o_ModuleNgImports + System.lineSeparator();
			}
		}

		String c8o_ModuleNgProviders = "";
		String tpl_ng_providers = getTplPageModuleNgProviders();
		if (!module_ng_providers.isEmpty()) {
			for (String provider: module_ng_providers) {
				if (!tpl_ng_providers.contains(provider)) {
					c8o_ModuleNgProviders += "\t" + provider + "," + System.lineSeparator();
				}
			}
			if (!c8o_ModuleNgProviders.isEmpty()) {
				c8o_ModuleNgProviders = System.lineSeparator() + c8o_ModuleNgProviders;
			}
		}

		String c8o_ModuleNgDeclarations = "";
		String tpl_ng_declarations = getTplPageModuleNgDeclarations();
		if (!module_ng_declarations.isEmpty()) {
			for (String declaration: module_ng_declarations) {
				if (!tpl_ng_declarations.contains(declaration)) {
					c8o_ModuleNgDeclarations += "\t" + declaration + "," + System.lineSeparator();
				}
			}
			if (!c8o_ModuleNgDeclarations.isEmpty()) {
				c8o_ModuleNgDeclarations = System.lineSeparator() + c8o_ModuleNgDeclarations;
			}
		}

		String c8o_ModuleNgComponents = "";
		String tpl_ng_components = getTplPageModuleNgComponents();
		if (!module_ng_components.isEmpty()) {
			for (String component: module_ng_components) {
				if (!tpl_ng_components.contains(component)) {
					c8o_ModuleNgComponents += "\t" + component + "," + System.lineSeparator();
				}
			}
			if (!c8o_ModuleNgComponents.isEmpty()) {
				c8o_ModuleNgComponents = System.lineSeparator() + c8o_ModuleNgComponents;
			}
		}

		String pageName = page.getName();
		String c8o_PageName = pageName;
		String c8o_PageModuleName = pageName + "Module";
		String c8o_PageRoutingModuleName = pageName + "RoutingModule";
		String c8o_PageImport = "";

		c8o_PageImport += "import { "+pageName+" } from \"./"+pageName.toLowerCase()+"\";" + System.lineSeparator();
		c8o_PageImport += "import { "+pageName+"RoutingModule } from \"./"+pageName.toLowerCase()+"-routing.module\";" + System.lineSeparator();

		File pageTplTs = new File(ionicTplDir, "src/page.module.tpl");
		String tsContent = FileUtils.readFileToString(pageTplTs, "UTF-8");
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PageName\\*/",c8o_PageName);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PageModuleName\\*/",c8o_PageModuleName);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PageRoutingModuleName\\*/",c8o_PageRoutingModuleName);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_PageImport\\*/",c8o_PageImport);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_ModuleTsImports\\*/",c8o_ModuleTsImports);
		tsContent = replaceAll(tsContent, "/\\*Begin_c8o_NgModules\\*/","");
		tsContent = replaceAll(tsContent, "/\\*End_c8o_NgModules\\*/",c8o_ModuleNgImports);
		tsContent = replaceAll(tsContent, "/\\*Begin_c8o_NgProviders\\*/",c8o_ModuleNgProviders);
		tsContent = replaceAll(tsContent, "/\\*End_c8o_NgProviders\\*/","");
		tsContent = replaceAll(tsContent, "/\\*Begin_c8o_NgDeclarations\\*/",c8o_ModuleNgDeclarations);
		tsContent = replaceAll(tsContent, "/\\*End_c8o_NgDeclarations\\*/","");
		tsContent = replaceAll(tsContent, "/\\*Begin_c8o_NgComponents\\*/",c8o_ModuleNgComponents);
		tsContent = replaceAll(tsContent, "/\\*End_c8o_NgComponents\\*/","");

//		for (String compbean : comp_beans_dirs.keySet()) {
//			try {
//				File srcCompDir = comp_beans_dirs.get(compbean);
//				File destCompDir = new File(componentsDir, compbean);
//				Matcher m = Pattern.compile("file:(/.*?)!/(.*)").matcher(srcCompDir.getPath().replace('\\', '/'));
//				if (m.matches()) {
//					ZipUtils.expandZip(m.group(1), destCompDir.getAbsolutePath(), m.group(2));
//				} else {
//					for (File f: srcCompDir.listFiles()) {
//						String fContent = FileUtils.readFileToString(f, "UTF-8");
//						File destFile = new File(componentsDir, compbean+ "/"+ f.getName());
//						writeFile(destFile, fContent, "UTF-8");
//					}
//				}
//			} catch (Exception e) {
//				Engine.logEngine.warn("("+ builderType +") Missing component folder for pseudo-bean '"+ compbean +"' !");
//			}
//		}
		this.createCompBeansDirFiles(comp_beans_dirs);
		return tsContent;
	}

	private String getCompModuleTsContent(UISharedComponent comp) throws IOException {
		// contributors
		Map<String, File> comp_beans_dirs = new HashMap<>();
		Map<String, String> module_ts_imports = new HashMap<>();
		Set<String> module_ng_imports =  new HashSet<String>();
		Set<String> module_ng_providers =  new HashSet<String>();
		Set<String> module_ng_declarations =  new HashSet<String>();
		Set<String> module_ng_components =  new HashSet<String>();

		if (comp.isEnabled()) {
			List<Contributor> contributors = comp.getContributors();
			for (Contributor contributor : contributors) {
				contributor.forContainer(comp, () -> {
					comp_beans_dirs.putAll(contributor.getCompBeanDir());
					module_ts_imports.putAll(contributor.getModuleTsImports());
					module_ng_imports.addAll(contributor.getModuleNgImports());
					module_ng_providers.addAll(contributor.getModuleNgProviders());
					module_ng_declarations.addAll(contributor.getModuleNgDeclarations());
					module_ng_components.addAll(contributor.getModuleNgComponents());
				});
			}
		}
		
		// fix for BrowserAnimationsModule until it will be handled in config
		module_ts_imports.remove("BrowserAnimationsModule");
		module_ng_imports.remove("BrowserAnimationsModule");

		String c8o_ModuleTsImports = "";
		Map<String, String> tpl_ts_imports = new HashMap<String, String>();
		tpl_ts_imports.putAll(getTplCompModuleTsImports());
		if (!module_ts_imports.isEmpty()) {
			for (String compo : module_ts_imports.keySet()) {
				String from = module_ts_imports.get(compo);
				String entry = cleanImport(((UISharedRegularComponent) comp), tpl_ts_imports, compo, from, false);
				if (!entry.isBlank()) {
					if (from.startsWith("/components") || from.startsWith("/pages")) {
						from = "../.." + from;
					}
					c8o_ModuleTsImports += "import "+ entry +" from '"+ from +"';" + System.lineSeparator();
				}
			}
			if (!c8o_ModuleTsImports.isEmpty()) {
				c8o_ModuleTsImports = System.lineSeparator() + c8o_ModuleTsImports + System.lineSeparator();
			}
		}

		String c8o_ModuleNgImports = "";
		String tpl_ng_imports = getTplCompModuleNgImports();
		if (!module_ng_imports.isEmpty()) {
			for (String module: module_ng_imports) {
				if (!tpl_ng_imports.contains(module)) {
					c8o_ModuleNgImports += "\t" + module + "," + System.lineSeparator();
				}
			}
			if (!c8o_ModuleNgImports.isEmpty()) {
				c8o_ModuleNgImports = System.lineSeparator() + c8o_ModuleNgImports + System.lineSeparator();
			}
		}

		String c8o_ModuleNgExports = "";
		String tpl_ng_exports = getTplCompModuleNgImports();
		if (!module_ng_imports.isEmpty()) {
			for (String module: module_ng_imports) {
				if (!tpl_ng_exports.contains(module)) {
					try {
						module = module.substring(0, module.indexOf("."));
					} catch (Exception e) {}
					c8o_ModuleNgExports += "\t" + module + "," + System.lineSeparator();
				}
			}
			if (!c8o_ModuleNgExports.isEmpty()) {
				c8o_ModuleNgExports = System.lineSeparator() + c8o_ModuleNgExports + System.lineSeparator();
			}
		}

		String c8o_ModuleNgProviders = "";
		String tpl_ng_providers = getTplCompModuleNgProviders();
		if (!module_ng_providers.isEmpty()) {
			for (String provider: module_ng_providers) {
				if (!tpl_ng_providers.contains(provider)) {
					c8o_ModuleNgProviders += "\t" + provider + "," + System.lineSeparator();
				}
			}
			if (!c8o_ModuleNgProviders.isEmpty()) {
				c8o_ModuleNgProviders = System.lineSeparator() + c8o_ModuleNgProviders;
			}
		}

		String c8o_ModuleNgDeclarations = "";
		String tpl_ng_declarations = getTplCompModuleNgDeclarations();
		if (!module_ng_declarations.isEmpty()) {
			for (String declaration: module_ng_declarations) {
				if (!tpl_ng_declarations.contains(declaration)) {
					c8o_ModuleNgDeclarations += "\t" + declaration + "," + System.lineSeparator();
				}
			}
			if (!c8o_ModuleNgDeclarations.isEmpty()) {
				c8o_ModuleNgDeclarations = System.lineSeparator() + c8o_ModuleNgDeclarations;
			}
		}

		String c8o_ModuleNgComponents = "";
		String tpl_ng_components = getTplCompModuleNgComponents();
		if (!module_ng_components.isEmpty()) {
			for (String component: module_ng_components) {
				if (!tpl_ng_components.contains(component)) {
					c8o_ModuleNgComponents += "\t" + component + "," + System.lineSeparator();
				}
			}
			if (!c8o_ModuleNgComponents.isEmpty()) {
				c8o_ModuleNgComponents = System.lineSeparator() + c8o_ModuleNgComponents;
			}
		}

		String c8o_CompName = compName(comp);
		String c8o_CompModuleName = compName(comp) + "Module";
		String c8o_CompImport = "";

		c8o_CompImport += "import { "+compName(comp)+" } from \"./"+compFileName(comp)+"\";" + System.lineSeparator();

		File pageTplTs = new File(ionicTplDir, "src/comp.module.tpl");
		String tsContent = FileUtils.readFileToString(pageTplTs, "UTF-8");
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_CompName\\*/",c8o_CompName);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_CompModuleName\\*/",c8o_CompModuleName);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_CompImport\\*/",c8o_CompImport);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_ModuleTsImports\\*/",c8o_ModuleTsImports);
		tsContent = replaceAll(tsContent, "/\\*Begin_c8o_NgModules\\*/","");
		tsContent = replaceAll(tsContent, "/\\*End_c8o_NgModules\\*/",c8o_ModuleNgImports);
		tsContent = replaceAll(tsContent, "/\\*\\=c8o_ModuleNgExports\\*/", c8o_ModuleNgExports);
		tsContent = replaceAll(tsContent, "/\\*Begin_c8o_NgProviders\\*/",c8o_ModuleNgProviders);
		tsContent = replaceAll(tsContent, "/\\*End_c8o_NgProviders\\*/","");
		tsContent = replaceAll(tsContent, "/\\*Begin_c8o_NgDeclarations\\*/",c8o_ModuleNgDeclarations);
		tsContent = replaceAll(tsContent, "/\\*End_c8o_NgDeclarations\\*/","");
		tsContent = replaceAll(tsContent, "/\\*Begin_c8o_NgComponents\\*/",c8o_ModuleNgComponents);
		tsContent = replaceAll(tsContent, "/\\*End_c8o_NgComponents\\*/","");

		this.createCompBeansDirFiles(comp_beans_dirs);

		return tsContent;
	}

	private String getCompSharedModuleTsContent(String sharedModule, List<UISharedComponent> list) throws IOException {
		// contributors
		Map<String, File> comp_beans_dirs = new HashMap<>();
		Map<String, String> module_ts_imports = new HashMap<>();
		Set<String> module_ng_imports =  new HashSet<String>();
		Set<String> module_ng_providers =  new HashSet<String>();
		Set<String> module_ng_declarations =  new HashSet<String>();
		Set<String> module_ng_components =  new HashSet<String>();

		String c8o_CompName = "";
		String c8o_CompImport = "";
		String c8o_CompModuleName = sharedModule;

		for (UISharedComponent comp: list) {
			if (comp.isEnabled()) {
				List<Contributor> contributors = comp.getContributors();
				for (Contributor contributor : contributors) {
					contributor.forContainer(comp, () -> {
						comp_beans_dirs.putAll(contributor.getCompBeanDir());
						module_ts_imports.putAll(contributor.getModuleTsImports());
						module_ng_imports.addAll(contributor.getModuleNgImports());
						module_ng_providers.addAll(contributor.getModuleNgProviders());
						module_ng_declarations.addAll(contributor.getModuleNgDeclarations());
						module_ng_components.addAll(contributor.getModuleNgComponents());
					});
				}
			}
		}
		
		// fix for BrowserAnimationsModule until it will be handled in config
		module_ts_imports.remove("BrowserAnimationsModule");
		module_ng_imports.remove("BrowserAnimationsModule");

		String c8o_ModuleTsImports = "";
		Map<String, String> tpl_ts_imports = new HashMap<String, String>();
		tpl_ts_imports.putAll(getTplCompModuleTsImports());
		if (!module_ts_imports.isEmpty()) {
			for (String compo : module_ts_imports.keySet()) {
				String from = module_ts_imports.get(compo);
				String entry = cleanImport(sharedModule, tpl_ts_imports, compo, from, false);
				if (!entry.isBlank()) {
					if (from.startsWith("/components") || from.startsWith("/pages")) {
						from = ".." + from;
					}
					c8o_ModuleTsImports += "import "+ entry +" from '"+ from +"';" + System.lineSeparator();
				}
			}
			if (!c8o_ModuleTsImports.isEmpty()) {
				c8o_ModuleTsImports = System.lineSeparator() + c8o_ModuleTsImports + System.lineSeparator();
			}
		}

		String c8o_ModuleNgImports = "";
		String tpl_ng_imports = getTplCompModuleNgImports();
		if (!module_ng_imports.isEmpty()) {
			for (String module: module_ng_imports) {
				if (!c8o_CompModuleName.equals(module)) {
					if (!tpl_ng_imports.contains(module)) {
						c8o_ModuleNgImports += "\t" + module + "," + System.lineSeparator();
					}
				}
			}
			if (!c8o_ModuleNgImports.isEmpty()) {
				c8o_ModuleNgImports = System.lineSeparator() + c8o_ModuleNgImports + System.lineSeparator();
			}
		}

		String c8o_ModuleNgExports = "";
		String tpl_ng_exports = getTplCompModuleNgImports();
		if (!module_ng_imports.isEmpty()) {
			for (String module: module_ng_imports) {
				if (!c8o_CompModuleName.equals(module)) {
					if (!tpl_ng_exports.contains(module)) {
						try {
							module = module.substring(0, module.indexOf("."));
						} catch (Exception e) {}
						c8o_ModuleNgExports += "\t" + module + "," + System.lineSeparator();
					}
				}
			}
			if (!c8o_ModuleNgExports.isEmpty()) {
				c8o_ModuleNgExports = System.lineSeparator() + c8o_ModuleNgExports + System.lineSeparator();
			}
		}

		String c8o_ModuleNgProviders = "";
		String tpl_ng_providers = getTplCompModuleNgProviders();
		if (!module_ng_providers.isEmpty()) {
			for (String provider: module_ng_providers) {
				if (!tpl_ng_providers.contains(provider)) {
					c8o_ModuleNgProviders += "\t" + provider + "," + System.lineSeparator();
				}
			}
			if (!c8o_ModuleNgProviders.isEmpty()) {
				c8o_ModuleNgProviders = System.lineSeparator() + c8o_ModuleNgProviders;
			}
		}

		String c8o_ModuleNgDeclarations = "";
		String tpl_ng_declarations = getTplCompModuleNgDeclarations();
		if (!module_ng_declarations.isEmpty()) {
			for (String declaration: module_ng_declarations) {
				if (!tpl_ng_declarations.contains(declaration)) {
					c8o_ModuleNgDeclarations += "\t" + declaration + "," + System.lineSeparator();
					c8o_ModuleNgExports += "\t" + declaration + "," + System.lineSeparator();
				}
			}
			if (!c8o_ModuleNgDeclarations.isEmpty()) {
				c8o_ModuleNgDeclarations = System.lineSeparator() + c8o_ModuleNgDeclarations;
			}
			if (!c8o_ModuleNgExports.isEmpty()) {
				c8o_ModuleNgExports = System.lineSeparator() + c8o_ModuleNgExports + System.lineSeparator();
			}
		}

		String c8o_ModuleNgComponents = "";
		String tpl_ng_components = getTplCompModuleNgComponents();
		if (!module_ng_components.isEmpty()) {
			for (String component: module_ng_components) {
				if (!tpl_ng_components.contains(component)) {
					c8o_ModuleNgComponents += "\t" + component + "," + System.lineSeparator();
				}
			}
			if (!c8o_ModuleNgComponents.isEmpty()) {
				c8o_ModuleNgComponents = System.lineSeparator() + c8o_ModuleNgComponents;
			}
		}

		File pageTplTs = new File(ionicTplDir, "src/comp.module.tpl");
		String tsContent = FileUtils.readFileToString(pageTplTs, "UTF-8");
		tsContent = tsContent.replaceAll("/\\*\\=c8o_CompName\\*/",c8o_CompName);
		tsContent = tsContent.replaceAll("/\\*\\=c8o_CompModuleName\\*/",c8o_CompModuleName);
		tsContent = tsContent.replaceAll("/\\*\\=c8o_CompImport\\*/",c8o_CompImport);
		tsContent = tsContent.replaceAll("/\\*\\=c8o_ModuleTsImports\\*/",c8o_ModuleTsImports);
		tsContent = tsContent.replaceAll("/\\*Begin_c8o_NgModules\\*/","");
		tsContent = tsContent.replaceAll("/\\*End_c8o_NgModules\\*/",c8o_ModuleNgImports);
		tsContent = tsContent.replaceAll("/\\*\\=c8o_ModuleNgExports\\*/", c8o_ModuleNgExports);
		tsContent = tsContent.replaceAll("/\\*Begin_c8o_NgProviders\\*/",c8o_ModuleNgProviders);
		tsContent = tsContent.replaceAll("/\\*End_c8o_NgProviders\\*/","");
		tsContent = tsContent.replaceAll("/\\*Begin_c8o_NgDeclarations\\*/",c8o_ModuleNgDeclarations);
		tsContent = tsContent.replaceAll("/\\*End_c8o_NgDeclarations\\*/","");
		tsContent = tsContent.replaceAll("/\\*Begin_c8o_NgComponents\\*/",c8o_ModuleNgComponents);
		tsContent = tsContent.replaceAll("/\\*End_c8o_NgComponents\\*/","");

		this.createCompBeansDirFiles(comp_beans_dirs);

		return tsContent;
	}
	
//	private void createCompBeansDirFiles(UISharedComponent comp) throws IOException {
//		// contributors
//		Map<String, File> comp_beans_dirs = new HashMap<>();
//
//		if (comp.isEnabled()) {
//			List<Contributor> contributors = comp.getContributors();
//			for (Contributor contributor : contributors) {
//				contributor.forContainer(comp, () -> {
//					comp_beans_dirs.putAll(contributor.getCompBeanDir());
//				});
//			}
//		}
//		this.createCompBeansDirFiles(comp_beans_dirs);
//	}
	
	private void createCompBeansDirFiles(Map<String, File> comp_beans_dirs) throws IOException {
		for (String compbean : comp_beans_dirs.keySet()) {
			File srcCompDir = comp_beans_dirs.get(compbean);
			File destCompDir = new File(componentsDir, compbean);
			Matcher m = Pattern.compile("file:(/.*?)!/(.*)").matcher(srcCompDir.getPath().replace('\\', '/'));
			if (m.matches()) {
				ZipUtils.expandZip(m.group(1), destCompDir.getAbsolutePath(), m.group(2));
			} else {
				for (File f: srcCompDir.listFiles()) {
					String fContent = FileUtils.readFileToString(f, "UTF-8");
					File destFile = new File(componentsDir, compbean+ "/"+ f.getName());
					writeFile(destFile, fContent, "UTF-8");
				}
			}
		}
	}

	@Override
	public String getTempTsRelativePath(IApplicationComponent appComponent) throws EngineException {
		ApplicationComponent app = (ApplicationComponent)appComponent;
		try {
			if (app != null) {
				File appComponentTsFile = new File(appDir, "app.component.temp.ts");
				String filePath = appComponentTsFile.getPath().replace(projectDir.getPath(), File.separator);
				return filePath;
			}
		}
		catch (Exception e) {}
		return null;
	}

	private boolean existPackage(String pkg) {
		File nodeModules = new File(ionicWorkDir, "node_modules");
		if (pkg != null && !pkg.isEmpty()) {
			File pkgDir = new File(nodeModules,pkg);
			return pkgDir.exists() && pkgDir.isDirectory();
		}
		return true;
	}

	private void writeAppBuildSettings(ApplicationComponent app) throws EngineException {
		try {
			if (app != null) {
				Set<String> build_assets = new HashSet<String>();
				Set<String> build_scripts = new HashSet<String>();
				Set<String> build_styles = new HashSet<String>();

				//Menus contributors
				for (Contributor contributor : app.getContributors()) {
					build_assets.addAll(contributor.getBuildAssets());
					build_scripts.addAll(contributor.getBuildScripts());
					build_styles.addAll(contributor.getBuildStyles());
				}

				//Pages contributors
				List<PageComponent> pages = forceEnable ? 
						app.getPageComponentList() :
							getEnabledPages(app);
				for (PageComponent page : pages) {
					synchronized (page) {
						List<Contributor> contributors = page.getContributors();
						for (Contributor contributor : contributors) {
							build_assets.addAll(contributor.getBuildAssets());
							build_scripts.addAll(contributor.getBuildScripts());
							build_styles.addAll(contributor.getBuildStyles());
						}
					}
				}

				File tplAngularJson = new File(ionicTplDir, "angular.json");
				if (tplAngularJson.exists()) {
					String content = FileUtils.readFileToString(tplAngularJson, "UTF-8");
					JSONObject jsonObject = new JSONObject(content);

					JSONArray jsonArray = null;
					try {
						JSONObject jsonOptions = jsonObject
								.getJSONObject("projects")
								.getJSONObject("app")
								.getJSONObject("architect")
								.getJSONObject("build")
								.getJSONObject("options");

						// Assets
						jsonArray = jsonOptions.getJSONArray("assets");
						for (String asset: build_assets) {
							if (jsonArrayContains(jsonArray, asset)) {
								continue;
							}
							try {
								JSONObject jsonAsset = new JSONObject(asset);
								if (isSelfCopyAsset(ionicWorkDir, jsonAsset, jsonOptions)) {
									Engine.logEngine.warn("(" + builderType + ") Skipping redundant application asset in "
											+ project.getName() + ": source and destination are identical: " + asset);
									continue;
								}
								jsonArray.put(jsonAsset);
							} catch (Exception e) {
								e.printStackTrace();
							}
						}
						// Scripts
						jsonArray = jsonOptions.getJSONArray("scripts");
						for (String script: build_scripts) {
							if (jsonArrayContains(jsonArray, script)) {
								continue;
							}
							try {
								jsonArray.put(script);
							} catch (Exception e) {
								e.printStackTrace();
							}
						}
						// Styles
						jsonArray = jsonOptions.getJSONArray("styles");
						for (String style: build_styles) {
							if (jsonArrayContains(jsonArray, style)) {
								continue;
							}
							try {
								jsonArray.put(style);
							} catch (Exception e) {
								e.printStackTrace();
							}
						}
					} catch (Exception e) {
						Engine.logEngine.warn("("+ builderType +") For App angular build options: "+ e.getMessage());
					}

					try {
						JSONObject jsonServe = jsonObject
								.getJSONObject("projects")
								.getJSONObject("app")
								.getJSONObject("architect")
								.getJSONObject("build")
								.getJSONObject("configurations")
								.getJSONObject("serve");
						
						// Assets
						jsonArray = jsonServe.getJSONArray("assets");
						for (String asset: build_assets) {
							if (jsonArrayContains(jsonArray, asset)) {
								continue;
							}
							try {
								JSONObject jsonAsset = new JSONObject(asset);
								jsonArray.put(jsonAsset);
							} catch (Exception e) {
								e.printStackTrace();
							}
						}
					} catch (Exception e) {
						Engine.logEngine.warn("("+ builderType +") For App angular build configurations: "+ e.getMessage());
					}
					
					File angularJson = new File(ionicWorkDir, "angular.json");
					String wContent = FileUtils.readFileToString(angularJson, "UTF-8");
					JSONObject wJsonObject = new JSONObject(wContent);
					
					// the base the development server of the web Studio serves the application at is not a
					// change of the application, which would install its packages and serve it again
					try {
						wJsonObject.getJSONObject("projects").getJSONObject("app").getJSONObject("architect")
								.getJSONObject("build").getJSONObject("configurations").getJSONObject("serve")
								.remove("baseHref");
					} catch (Exception e) {
						// no serve configuration
					}
					
					// during the init, the file on disk is the angular.json of the template, copied back just before:
					// it always differs, which is no change of the application and asks no package installation (the
					// build checks the packages themselves, NpmInstallState); a change once initialized still serves the
					// application again
					boolean needUpdate = !jsonObject.toString().equals(wJsonObject.toString());
					if (needUpdate && initDone) {
						setNeedPkgUpdate(true);
					}
					
					String aContent = jsonObject.toString(1);
					writeFile(angularJson, aContent, "UTF-8");
				}

				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") App angular json file generated");
				}
			}
		} catch (Exception e) {
			throw new EngineException("Unable to write angular json file",e);
		}
	}

	/** Disk builds must not copy preserved project assets onto themselves. The dev server
	 * serves assets in memory, so its separate asset list must keep these entries. */
	static boolean isSelfCopyAsset(File workDir, JSONObject asset, JSONObject options) throws IOException {
		String input = asset.optString("input", "");
		if (input.isBlank() || !asset.has("output")) {
			return false;
		}
		Object outputPath = options.opt("outputPath");
		String outputRoot;
		if (outputPath instanceof JSONObject outputOptions) {
			String base = outputOptions.optString("base", "");
			if (base.isBlank()) return false;
			outputRoot = new File(base, outputOptions.optString("browser", "browser")).getPath();
		} else if (outputPath instanceof String path && !path.isBlank()) {
			outputRoot = path;
		} else {
			return false;
		}
		File source = workDir.toPath().resolve(input).toFile().getCanonicalFile();
		File preservedAssets = new File(workDir, "../../DisplayObjects/mobile/assets").getCanonicalFile();
		if (!source.toPath().startsWith(preservedAssets.toPath())) {
			return false;
		}
		String output = asset.optString("output", "").replaceFirst("^[\\\\/]+", "");
		File destination = workDir.toPath().resolve(outputRoot).resolve(output).toFile().getCanonicalFile();
		return source.equals(destination);
	}

	static private boolean jsonArrayContains(JSONArray jsonArray, String jsonObToString) {
		try {
			for (int i = 0; i <jsonArray.length(); i++) {
				Object object = jsonArray.get(i);
				if (object.toString().equals(jsonObToString)) {
					return true;
				}
			}
		} catch (Exception e) {}
		return false;
	}
	private void writeAppPluginsConfig(ApplicationComponent app) throws EngineException {
		try {
			if (app != null) {
				Map<String, String> cfg_plugins = new HashMap<>();

				//Menus contributors
				for (Contributor contributor : app.getContributors()) {
					cfg_plugins.putAll(contributor.getConfigPlugins());
				}

				//Pages contributors
				List<PageComponent> pages = forceEnable ? 
						app.getPageComponentList() :
							getEnabledPages(app);
				for (PageComponent page : pages) {
					synchronized (page) {
						List<Contributor> contributors = page.getContributors();
						for (Contributor contributor : contributors) {
							cfg_plugins.putAll(contributor.getConfigPlugins());
						}
					}
				}

				// Shared components contributors
				for (UISharedComponent comp: app.getSharedComponentList()) {
					if (comp.isRegular()) {
						List<Contributor> contributors = comp.getContributors();
						for (Contributor contributor : contributors) {
							cfg_plugins.putAll(contributor.getConfigPlugins());
						}
					}
				}
				
				String mandatoryPlugins = "";
				for (String plugin: cfg_plugins.keySet()) {
					try {
						JSONObject json = new JSONObject(cfg_plugins.get(plugin));
						String version = json.getString("version");
						mandatoryPlugins += "\t<plugin name=\""+plugin+"\" spec=\""+version+"\">"+ System.lineSeparator();
						if (json.has("variables")) {
							JSONObject jsonVars = json.getJSONObject("variables");
							@SuppressWarnings("unchecked")
							Iterator<String> it = jsonVars.keys();
							while (it.hasNext()) {
								String variable = it.next();
								if (!variable.isEmpty()) {
									String value = jsonVars.getString(variable);
									mandatoryPlugins += "\t\t<variable name=\""+variable+"\" value=\""+value+"\" />"+ System.lineSeparator();
								}
							}
						}
						mandatoryPlugins += "\t</plugin>"+ System.lineSeparator();
					} catch (Exception e) {}
				}

				File appPlgConfig = new File(srcDir, "plugins.txt");
				writeFile(appPlgConfig, mandatoryPlugins, "UTF-8");

				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") App plugins config file generated");
				}
			}
		} catch (Exception e) {
			throw new EngineException("Unable to write app plugins config file",e);
		}
	}

	private void writeAppPackageJson(ApplicationComponent app) throws EngineException {
		try {
			if (app != null) {
				Map<String, String> pkg_dependencies = new HashMap<>();

				// Menus contributors
				for (Contributor contributor : app.getContributors()) {
					pkg_dependencies.putAll(contributor.getPackageDependencies());
				}

				// Pages contributors
				List<PageComponent> pages = forceEnable ? 
						app.getPageComponentList() :
							getEnabledPages(app);
				for (PageComponent page : pages) {
					synchronized (page) {
						List<Contributor> contributors = page.getContributors();
						for (Contributor contributor : contributors) {
							pkg_dependencies.putAll(contributor.getPackageDependencies());
						}
					}
				}

				// Shared components contributors
				for (UISharedComponent comp: app.getSharedComponentList()) {
					if (comp.isRegular()) {
						List<Contributor> contributors = comp.getContributors();
						for (Contributor contributor : contributors) {
							pkg_dependencies.putAll(contributor.getPackageDependencies());
						}
					}
				}

				File appPkgJsonTpl = new File(ionicTplDir, "package.json");
				String mContent = FileUtils.readFileToString(appPkgJsonTpl, "UTF-8");
				mContent = mContent.replaceAll("\\.\\./DisplayObjects","../../DisplayObjects");
				mContent = mContent.replaceAll("\\{\\{c8o_project\\}\\}", app.getProject().getName());

				JSONObject jsonPackage = new JSONObject(mContent);
				JSONObject jsonDependencies = jsonPackage.getJSONObject("dependencies");
				for (String pkg : pkg_dependencies.keySet()) {
					jsonDependencies.put(pkg, pkg_dependencies.get(pkg));
					if (!existPackage(pkg)) {
						setNeedPkgUpdate(true);
					}
				}

				boolean addNode = !jsonDependencies.has("@types/node");
				if (addNode) {
					try {
						String version = new JSONObject(FileUtils.readFileToString(new File(ionicTplDir, "version.json"), "utf-8")).getString("version");
						addNode = version.matches("7\\.[0-7]\\..*");
					} catch (Exception e) {
					}
					if (addNode) {
						jsonDependencies.put("@types/node", "12.0.10");
					}
				}

				File appPkgJson = new File(ionicWorkDir, "package.json");
				writeFile(appPkgJson, jsonPackage.toString(2), "UTF-8");

				// an engine without the Eclipse Studio writes the files at once: the application it serves
				// installs the new packages now
				if (initDone && getNeedPkgUpdate() && !Engine.isStudioMode()) {
					firePackageUpdated();
				}

				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Ionic package json file generated");
				}
			}
		} catch (Exception e) {
			throw new EngineException("Unable to write ionic package json file",e);
		}
	}

	/**
	 * Adds the action imports and functions of the contributor for the application. A shared action is
	 * contributed by the application and by each page or component invoking it: the contributions of a
	 * contributor with a key are computed once and then reused, in the same order.
	 */
	private static void addActionTs(ApplicationComponent app, Contributor contributor, Map<Object, List<Map<String, String>>> contributions,
			Map<String, String> action_ts_imports, Map<String, String> action_ts_functions) {
		Object key = contributor.getKey();
		List<Map<String, String>> contribution = key == null ? null : contributions.get(key);
		if (contribution == null) {
			List<Map<String, String>> computed = new ArrayList<Map<String, String>>(2);
			contributor.forContainer(app, () -> {
				computed.add(contributor.getActionTsImports());
				computed.add(contributor.getActionTsFunctions());
			});
			contribution = computed;
			if (key != null) {
				contributions.put(key, contribution);
			}
		}
		action_ts_imports.putAll(contribution.get(0));
		action_ts_functions.putAll(contribution.get(1));
	}

	private void writeAppServiceTs(ApplicationComponent app) throws EngineException {
		try {
			if (app != null) {
				Map<String, String> action_ts_imports = new HashMap<>();
				Map<String, String> action_ts_functions = new HashMap<>();
				Map<Object, List<Map<String, String>>> contributions = new IdentityHashMap<>();

				//App contributors
				for (Contributor contributor : app.getContributors()) {
					addActionTs(app, contributor, contributions, action_ts_imports, action_ts_functions);
				}

				//Shared components
				for (UISharedComponent comp: app.getSharedComponentList()) {
					if (comp.isRegular()) {
						List<Contributor> contributors = comp.getContributors();
						for (Contributor contributor : contributors) {
							addActionTs(app, contributor, contributions, action_ts_imports, action_ts_functions);
						}
					}
				}

				//Pages contributors
				List<PageComponent> pages = forceEnable ? 
						app.getPageComponentList() :
							getEnabledPages(app);
				for (PageComponent page : pages) {
					synchronized (page) {
						List<Contributor> contributors = page.getContributors();
						for (Contributor contributor : contributors) {
							addActionTs(app, contributor, contributions, action_ts_imports, action_ts_functions);
						}
					}
				}

				String c8o_ActionTsImports = "";
				Map<String, String> tpl_ts_imports = new HashMap<String, String>();
				tpl_ts_imports.putAll(getTplServiceActionTsImports());
				for (String comp : action_ts_imports.keySet()) {
					String from = action_ts_imports.get(comp);
					String entry = cleanImport(app, tpl_ts_imports, comp, from, false);
					if (!entry.isBlank()) {
						if (from.startsWith("/components") || from.startsWith("/pages")) {
							from = ".." + from;
						}
						c8o_ActionTsImports += "import "+ entry +" from '"+ from +"';" + System.lineSeparator();
					}
				}

				String c8o_ActionTsFunctions = System.lineSeparator();
				for (String function : action_ts_functions.values()) {
					c8o_ActionTsFunctions += function + System.lineSeparator();
				}

				File appServiceTpl = new File(ionicTplDir, "src/app/services/actionbeans.service.ts");
				String mContent = FileUtils.readFileToString(appServiceTpl, "UTF-8");
				mContent = replaceAll(mContent, "/\\*\\=c8o_ActionTsImports\\*/",c8o_ActionTsImports);
				mContent = replaceAll(mContent, "/\\*\\=c8o_ActionTsFunctions\\*/",c8o_ActionTsFunctions);
				File appServiceTsFile = new File(servicesDir, "actionbeans.service.ts");
				writeFile(appServiceTsFile, mContent, "UTF-8");

				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Ionic service ts file generated for 'app'");
				}
			}
		} catch (Exception e) {
			throw new EngineException("Unable to write ionic app service ts file",e);
		}
	}

	private void writeAppRoutingTs(ApplicationComponent app) throws EngineException {
		try {
			if (app != null) {
				boolean tplIsStandalone = app.isTplStandalone();
				String c8o_AppRoutes = "";
				int i=1;

				//Pages contributors
				List<PageComponent> pages = app.getPageComponentList();//getEnabledPages(app);
				for (PageComponent page : pages) {
					synchronized (page) {
						String pageDirName = pageDir(page).getName();
						String pageModuleName =  page.getName() + (!tplIsStandalone ? "Module": "Route");
						String pageModulePath = "./pages/" + pageDirName + "/" + page.getName().toLowerCase() + (!tplIsStandalone ? ".module": ".routes");
						String pageSegment = page.getSegment();
						boolean isLastPage = i == pages.size();
						if (page.isRoot) {
							if (pageSegment.indexOf('/') != -1) {
								String rootSegment = pageSegment.substring(0, pageSegment.indexOf('/'));
								c8o_AppRoutes += "{ path: '', redirectTo: '"+ rootSegment +"', pathMatch: 'full' }," + System.lineSeparator();
								c8o_AppRoutes += " { path: '"+rootSegment+"', loadChildren: () => import('"+pageModulePath+"').then( m => m."+ pageModuleName +")}," + System.lineSeparator();
							} else {
								c8o_AppRoutes += "{ path: '', redirectTo: '"+ pageSegment +"', pathMatch: 'full' }," + System.lineSeparator();
							}
						}
						c8o_AppRoutes += " { path: '"+pageSegment+"', loadChildren: () => import('"+pageModulePath+"').then( m => m."+ pageModuleName +")}" + 
								(isLastPage ? "":",") + System.lineSeparator();
					}
				}

				File appRoutingTpl = new File(ionicTplDir, !tplIsStandalone ? "src/app-routing.module.tpl" : "src/app.routes.tpl");
				String mContent = FileUtils.readFileToString(appRoutingTpl, "UTF-8");
				mContent = replaceAll(mContent, "/\\*\\=c8o_AppRoutes\\*/", c8o_AppRoutes);

				File appRoutingTsFile = new File(appDir, !tplIsStandalone ? "app-routing.module.ts" : "app.routes.ts");
				writeFile(appRoutingTsFile, mContent, "UTF-8");


				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Ionic routing module ts file generated for 'app'");
				}

			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic app routing ts file",e);
		}
	}

	private void writeAppModuleTs(ApplicationComponent app) throws EngineException {
		try {
			if (app != null) {
				String c8o_PagesImport = "";
				String c8o_PagesLinks = "";
				String c8o_PagesDeclarations = "";
				String c8o_ServiceWorkerEnabled = app.isPWA() ? "environment.production":"false";
				int i=1;

				Map<String, File> comp_beans_dirs = new HashMap<>();
				Map<String, String> module_ts_imports = new HashMap<>();
				Set<String> module_ng_imports =  new HashSet<String>();
				Set<String> module_ng_providers =  new HashSet<String>();
				Set<String> module_ng_declarations =  new HashSet<String>();
				Set<String> module_ng_components =  new HashSet<String>();

				//App contributors
				for (Contributor contributor : app.getContributors()) {
					contributor.forContainer(app, () -> {
						comp_beans_dirs.putAll(contributor.getCompBeanDir());
						module_ts_imports.putAll(contributor.getModuleTsImports());
						module_ng_imports.addAll(contributor.getModuleNgImports());
						module_ng_providers.addAll(contributor.getModuleNgProviders());
						module_ng_declarations.addAll(contributor.getModuleNgDeclarations());
						module_ng_components.addAll(contributor.getModuleNgComponents());
					});
				}

				//Pages contributors
				List<PageComponent> pages = getEnabledPages(app);
				for (PageComponent page : pages) {
					synchronized (page) {
						String pageName = page.getName();
						String pageSegment = page.getSegment();
						boolean isLastPage = i == pages.size();

						if (app.compareToTplVersion("7.7.0.2") < 0) {
							c8o_PagesImport += "import { "+pageName+" } from \"../pages/"+pageName+"/"+pageName.toLowerCase()+"\";"+ System.lineSeparator();
							c8o_PagesLinks += " { component: "+pageName+", name: \""+pageName+"\", segment: \""+pageSegment+"\" }" + (isLastPage ? "":",");
							c8o_PagesDeclarations += " " + pageName + (isLastPage ? "":",");

							List<Contributor> contributors = page.getContributors();
							for (Contributor contributor : contributors) {
								contributor.forContainer(page, () -> {
									comp_beans_dirs.putAll(contributor.getCompBeanDir());
									module_ts_imports.putAll(contributor.getModuleTsImports());
									module_ng_imports.addAll(contributor.getModuleNgImports());
									module_ng_providers.addAll(contributor.getModuleNgProviders());
									module_ng_declarations.addAll(contributor.getModuleNgDeclarations());
									module_ng_components.addAll(contributor.getModuleNgComponents());
								});
							}
						} else {
							List<Contributor> contributors = page.getContributors();
							for (Contributor contributor : contributors) {
								contributor.forContainer(app, () -> {
									if (contributor.isNgModuleForApp()) {
										comp_beans_dirs.putAll(contributor.getCompBeanDir());
										module_ts_imports.putAll(contributor.getModuleTsImports());
										module_ng_imports.addAll(contributor.getModuleNgImports());
										module_ng_providers.addAll(contributor.getModuleNgProviders());
										module_ng_declarations.addAll(contributor.getModuleNgDeclarations());
										module_ng_components.addAll(contributor.getModuleNgComponents());
									}
								});
							}

							writePageModuleTs(page);
							writePageRoutingTs(page);
						}

						i++;
					}
				}

				String c8o_ModuleTsImports = "";
				Map<String, String> tpl_ts_imports = new HashMap<String, String>();
				tpl_ts_imports.putAll(getTplAppModuleTsImports());
				if (!module_ts_imports.isEmpty()) {
					for (String comp : module_ts_imports.keySet()) {
						String from = module_ts_imports.get(comp);
						String entry = cleanImport(app, tpl_ts_imports, comp, from, false);
						if (!entry.isBlank()) {
							if (from.startsWith("/components") || from.startsWith("/pages")) {
								from = "." + from;
							}
							c8o_ModuleTsImports += "import "+ entry +" from '"+ from +"';" + System.lineSeparator();
						}
					}
				}

				String c8o_ModuleNgImports = "";
				String tpl_ng_imports = getTplAppModuleNgImports();
				if (!module_ng_imports.isEmpty()) {
					for (String module: module_ng_imports) {
						if (!tpl_ng_imports.contains(module)) {
							c8o_ModuleNgImports += "\t" + module + "," + System.lineSeparator();
						}
					}
					if (!c8o_ModuleNgImports.isEmpty()) {
						c8o_ModuleNgImports = System.lineSeparator() + c8o_ModuleNgImports + System.lineSeparator();;
					}
				}

				String c8o_ModuleNgProviders = "";
				String tpl_ng_providers = getTplAppModuleNgProviders();
				if (!module_ng_providers.isEmpty()) {
					for (String provider: module_ng_providers) {
						if (!tpl_ng_providers.contains(provider)) {
							c8o_ModuleNgProviders += "\t" + provider + "," + System.lineSeparator();
						}
					}
					if (!c8o_ModuleNgProviders.isEmpty()) {
						c8o_ModuleNgProviders = System.lineSeparator() + c8o_ModuleNgProviders;
					}
				}

				String c8o_ModuleNgDeclarations = "";
				String tpl_ng_declarations = getTplAppModuleNgDeclarations();
				if (!module_ng_declarations.isEmpty()) {
					for (String declaration: module_ng_declarations) {
						if (!tpl_ng_declarations.contains(declaration)) {
							c8o_ModuleNgDeclarations += "\t" + declaration + "," + System.lineSeparator();
						}
					}
					if (!c8o_ModuleNgDeclarations.isEmpty()) {
						c8o_ModuleNgDeclarations = System.lineSeparator() + c8o_ModuleNgDeclarations;
					}
				}

				String c8o_ModuleNgComponents = "";
				String tpl_ng_components = getTplAppModuleNgComponents();
				if (!module_ng_components.isEmpty()) {
					for (String component: module_ng_components) {
						if (!tpl_ng_components.contains(component)) {
							c8o_ModuleNgComponents += "\t" + component + "," + System.lineSeparator();
						}
					}
					if (!c8o_ModuleNgComponents.isEmpty()) {
						c8o_ModuleNgComponents = System.lineSeparator() + c8o_ModuleNgComponents;
					}
				}

				File appModuleTpl = new File(ionicTplDir, "src/app/app.module.ts");
				String mContent = FileUtils.readFileToString(appModuleTpl, "UTF-8");
				mContent = replaceAll(mContent, "/\\*\\=c8o_ModuleTsImports\\*/",c8o_ModuleTsImports);
				mContent = replaceAll(mContent, "/\\*\\=c8o_PagesImport\\*/",c8o_PagesImport);
				mContent = replaceAll(mContent, "/\\*\\=c8o_PagesLinks\\*/",c8o_PagesLinks);
				mContent = replaceAll(mContent, "/\\*\\=c8o_PagesDeclarations\\*/",c8o_PagesDeclarations);
				mContent = replaceAll(mContent, "/\\*\\=c8o_ServiceWorkerEnabled\\*/",c8o_ServiceWorkerEnabled);
				mContent = replaceAll(mContent, "/\\*Begin_c8o_NgModules\\*/","");
				mContent = replaceAll(mContent, "/\\*End_c8o_NgModules\\*/",c8o_ModuleNgImports);
				mContent = replaceAll(mContent, "/\\*Begin_c8o_NgProviders\\*/",c8o_ModuleNgProviders);
				mContent = replaceAll(mContent, "/\\*End_c8o_NgProviders\\*/","");
				mContent = replaceAll(mContent, "/\\*Begin_c8o_NgDeclarations\\*/",c8o_ModuleNgDeclarations);
				mContent = replaceAll(mContent, "/\\*End_c8o_NgDeclarations\\*/","");
				mContent = replaceAll(mContent, "/\\*Begin_c8o_NgComponents\\*/",c8o_ModuleNgComponents);
				mContent = replaceAll(mContent, "/\\*End_c8o_NgComponents\\*/","");

				File appModuleTsFile = new File(appDir, "app.module.ts");
				writeFile(appModuleTsFile, mContent, "UTF-8");

				for (String compbean : comp_beans_dirs.keySet()) {
					File srcCompDir = comp_beans_dirs.get(compbean);
					for (File f: srcCompDir.listFiles()) {
						String fContent = FileUtils.readFileToString(f, "UTF-8");
						File destFile = new File(componentsDir, compbean+ "/"+ f.getName());
						writeFile(destFile, fContent, "UTF-8");
					}
				}

				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Ionic module ts file generated for 'app'");
				}
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic app module ts file",e);
		}
	}
	
	private void writeAppMainTs(ApplicationComponent app) throws EngineException {
		try {
			String c8o_PagesImport = "";
			String c8o_ServiceWorkerEnabled = app.isPWA() ? "environment.production":"false";
	
			Map<String, File> comp_beans_dirs = new HashMap<>();
			Map<String, String> module_ts_imports = new HashMap<>();
			Set<String> module_ng_imports =  new HashSet<String>();
			Set<String> module_ng_providers =  new HashSet<String>();
	
			//App contributors
			for (Contributor contributor : app.getContributors()) {
				contributor.forContainer(app, true, () -> {
					comp_beans_dirs.putAll(contributor.getCompBeanDir());
					module_ts_imports.putAll(contributor.getModuleTsImports());
					module_ng_imports.addAll(contributor.getModuleNgImports());
					module_ng_providers.addAll(contributor.getModuleNgProviders());
				});
			}
	
			//Pages contributors
			List<PageComponent> pages = getEnabledPages(app);
			for (PageComponent page : pages) {
				synchronized (page) {
					List<Contributor> contributors = page.getContributors();
					for (Contributor contributor : contributors) {
						contributor.forContainer(app, true, () -> {
							if (contributor.isNgModuleForApp()) {
								comp_beans_dirs.putAll(contributor.getCompBeanDir());
								module_ts_imports.putAll(contributor.getModuleTsImports());
								module_ng_imports.addAll(contributor.getModuleNgImports());
								module_ng_providers.addAll(contributor.getModuleNgProviders());
							}
						});
					}

					writePageModuleTs(page);
					writePageRoutingTs(page);
	
				}
			}
			
			module_ts_imports.remove("BrowserAnimationsModule");
			String c8o_ModuleTsImports = "";
			Map<String, String> tpl_ts_imports = new HashMap<String, String>();
			tpl_ts_imports.putAll(getTplMainTsImports());
			if (!module_ts_imports.isEmpty()) {
				for (String comp : module_ts_imports.keySet()) {
					String from = module_ts_imports.get(comp);
					String entry = cleanImport(app, tpl_ts_imports, comp, from, false);
					if (!entry.isBlank()) {
						if (from.startsWith("/components") || from.startsWith("/pages")) {
							from = "./app" + from;
						}
						c8o_ModuleTsImports += "import "+ entry +" from '"+ from +"';" + System.lineSeparator();
					}
				}
			}
			
			String c8o_ModuleNgProviders = "";
			//String tpl_ng_providers = getTplAppNgProviders("src/main.ts");
			List<String> tpl_ng_providers = asCleanList(getTplAppNgProviders("src/main.ts"));
			// modules
			if (!module_ng_imports.isEmpty()) {
				c8o_ModuleNgProviders += "\t\timportProvidersFrom(" + System.lineSeparator();
				for (String module: module_ng_imports) {
					if (!tpl_ng_providers.contains(asCleanString(module))) {
						c8o_ModuleNgProviders += "\t\t\t" + module + "," + System.lineSeparator();
					}
				}
				c8o_ModuleNgProviders += "\t\t)," + System.lineSeparator();
			}
			//providers
			if (!module_ng_providers.isEmpty()) {
				for (String provider: module_ng_providers) {
					if (!tpl_ng_providers.contains(asCleanString(provider))) {
						c8o_ModuleNgProviders += "\t" + provider + "," + System.lineSeparator();
					}
				}
			}
			if (!c8o_ModuleNgProviders.isEmpty()) {
				c8o_ModuleNgProviders = System.lineSeparator() + c8o_ModuleNgProviders;
			}
			
			File mainTsFile = new File(ionicTplDir, "src/main.ts");
			String mainContent = FileUtils.readFileToString(mainTsFile, "UTF-8");
			mainContent = replaceAll(mainContent, "/\\*c8o_PagesImport\\*/",c8o_PagesImport + c8o_ModuleTsImports);
			mainContent = replaceAll(mainContent, "/\\*\\=c8o_ServiceWorkerEnabled\\*/",c8o_ServiceWorkerEnabled);
			mainContent = replaceAll(mainContent, "/\\*Begin_c8o_NgProviders\\*/",c8o_ModuleNgProviders);
			mainContent = replaceAll(mainContent, "/\\*End_c8o_NgProviders\\*/","");
		
			File appMainTsFile = new File(srcDir, "main.ts");
			writeFile(appMainTsFile, mainContent, "UTF-8");
			
			for (String compbean : comp_beans_dirs.keySet()) {
				File srcCompDir = comp_beans_dirs.get(compbean);
				for (File f: srcCompDir.listFiles()) {
					String fContent = FileUtils.readFileToString(f, "UTF-8");
					File destFile = new File(componentsDir, compbean+ "/"+ f.getName());
					writeFile(destFile, fContent, "UTF-8");
				}
			}

			if (initDone) {
				Engine.logEngine.trace("("+ builderType +") Ionic module ts file generated for 'app'");
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic app module ts file",e);
		}
	}

	private String getAppComponentTsContent(ApplicationComponent app) throws IOException {
		String c8o_AppProdMode = "";
		String c8o_PagesImport = "";
		String c8o_PagesVariables = "";
		String c8o_PagesVariablesKeyValue = "";
		String c8o_RootPage = "null";
		String c8o_PageArrayDef = "Array<>";
		String c8o_Version = app.getC8oVersion();
		String c8o_AppComponentMarkers = app.getComponentScriptContent().getString();
		String c8o_AppImports = app.getComputedImports();
		String c8o_AppDeclarations = app.getComputedDeclarations();
		String c8o_AppConstructors = app.getComputedConstructors();
		String c8o_AppFunctions = app.getComputedFunctions();
		Set<String> module_ng_imports =  new HashSet<String>();
		Map<String, String> module_ts_imports = new HashMap<>();
		
		boolean tplIsStandalone = app.isTplStandalone();
		
		// import local ts imports from app contributors
		String c8o_AppTsImports = "";
		if (!tplIsStandalone) {
			Map<String, String> app_ts_imports = new HashMap<>();
			for (Contributor contributor : app.getContributors()) {
				contributor.forContainer(app, () -> {
					app_ts_imports.putAll(contributor.getActionTsImports());
				});
			}
			
			Map<String, String> tpl_app_ts_imports = new HashMap<String, String>();
			tpl_app_ts_imports.putAll(getTplAppCompTsImports());
			if (!app_ts_imports.isEmpty()) {
				for (String comp : app_ts_imports.keySet()) {
					String from = app_ts_imports.get(comp);
					String entry = cleanImport(app, tpl_app_ts_imports, comp, from, true);
					if (!entry.isBlank()) {
						if (from.startsWith("/components") || from.startsWith("/pages")) {
							from = "." + from;
						}
						c8o_AppTsImports += "import "+ entry +" from '"+ from +"';" + System.lineSeparator();
					}
				}
			}
		}
		
		if(tplIsStandalone) {
			//App contributors
			for (Contributor contributor : app.getContributors()) {
				contributor.forContainer(null, () -> {
					module_ts_imports.putAll(contributor.getActionTsImports());
				});
				contributor.forContainer(app, () -> {
					module_ng_imports.addAll(contributor.getModuleNgImports());
					module_ts_imports.putAll(contributor.getModuleTsImports());
				});
			}
		}
		
		int i=1;

		if (app.compareToTplVersion("7.9.0.2") >= 0) {
			c8o_PageArrayDef = "Array<{title: string, titleKey: string, url: string, icon: string, iconPos: string, name: string, includedInAutoMenu?: boolean}>";
		}

		List<PageComponent> pages = getEnabledPages(app);
		for (PageComponent page : pages) {
			synchronized (page) {
				String pageName = page.getName();
				String pageIcon = page.getIcon();
				String pageIconPos = page.getIconPosition();
				String pageTitle = page.getTitle();
				String pageSegment = page.getSegment();
				String pageTitleKey = TranslateUtils.getComputedKey(project, page.getTitle());
				boolean isRootPage = page.isRoot;
				boolean isMenuPage = page.isInAutoMenu();
				boolean isLastPage = i == pages.size();

				if (isRootPage) {
					c8o_RootPage = pageName;
				}

				if (app.compareToTplVersion("7.9.0.2") >= 0) {
					if (isRootPage) {
						c8o_RootPage = "'"+ c8o_RootPage + "'";
					}
					c8o_PagesVariables += " { title: \""+pageTitle+"\", titleKey: \""+ pageTitleKey +"\", url: \""+ pageSegment +"\", icon: \""+ pageIcon +"\", iconPos: \""+ pageIconPos +"\", name: \""+ pageName +"\", includedInAutoMenu: "+ isMenuPage +"}" + (isLastPage ? "":",");

					c8o_PagesVariablesKeyValue += pageName+":"+ "this.rootPage" + (isLastPage ? "":",");
				}
				if (tplIsStandalone) {
					List<Contributor> contributors = page.getContributors();
					for (Contributor contributor : contributors) {
						contributor.forContainer(null, () -> {
							module_ts_imports.putAll(contributor.getActionTsImports());
						});
						contributor.forContainer(app, () -> {
							if (contributor.isNgModuleForApp()) {
								module_ng_imports.addAll(contributor.getModuleNgImports());
								module_ts_imports.putAll(contributor.getModuleTsImports());
							}
						});
					}
				}

				i++;
			}
		}
		
		String c8o_ModuleNgImports = "";
		String c8o_ModuleTsImports = "";
		if (tplIsStandalone) {
			// fix for BrowserAnimationsModule until it will be handled in config
			module_ts_imports.remove("BrowserAnimationsModule");
			module_ng_imports.remove("BrowserAnimationsModule");
			
			boolean hasSplitPane = !app.getSplitPaneLayout().equals("not set");
			if (hasSplitPane) {
				module_ts_imports.put("{ IonSplitPane }", "@ionic/angular/standalone");
				module_ng_imports.add("IonSplitPane");
			}
			
			Map<String, String> tpl_ts_imports = new HashMap<String, String>();
			tpl_ts_imports.putAll(getTplAppCompTsImports());
			if (!module_ts_imports.isEmpty()) {
				for (String comp : module_ts_imports.keySet()) {
					String from = module_ts_imports.get(comp);
					String entry = cleanImport(app, tpl_ts_imports, comp, from, true);
					if (!entry.isBlank()) {
						if (from.startsWith("/components") || from.startsWith("/pages") || from.startsWith("/directives")) {
							from = "." + from;
						}
						c8o_ModuleTsImports += "import "+ entry +" from '"+ from +"';" + System.lineSeparator();
					}
				}
			}
			
			//String tpl_ng_imports = getTplAppNgImports("src/app/app.component.ts");
			List<String> tpl_ng_imports = asCleanList(getTplAppNgImports("src/app/app.component.ts"));
			if (!module_ng_imports.isEmpty()) {
				for (String module: module_ng_imports) {
					try {
						module = module.substring(0, module.indexOf("."));
					} catch (Exception e) {}
					if (!tpl_ng_imports.contains(asCleanString(module))) {
						c8o_ModuleNgImports += "\t" + module + "," + System.lineSeparator();
					}
				}
				if (!c8o_ModuleNgImports.isEmpty()) {
					c8o_ModuleNgImports = System.lineSeparator() + c8o_ModuleNgImports + System.lineSeparator();;
				}
			}
		}

		String computedRoute = app.getComputedRoute();
		File appComponentTpl = new File(ionicTplDir, "src/app/app.component.ts");
		String cContent = FileUtils.readFileToString(appComponentTpl, "UTF-8");
		if (cContent.indexOf("standalone:") == -1) {
			cContent = cContent.replace("selector:", "standalone: false, selector:");
		}

		if (app.compareToTplVersion("7.7.0.2") >= 0) {
			c8o_AppProdMode = MobileBuilderBuildMode.production.equals(buildMode) ? "enableProdMode();":"";			
		}

		cContent = replaceAll(cContent, "/\\*\\=c8o_PagesImport\\*/",c8o_PagesImport);
		cContent = replaceAll(cContent, "/\\*\\=c8o_RootPage\\*/",c8o_RootPage);
		cContent = replaceAll(cContent, "/\\*\\=c8o_PageArrayDef\\*/",c8o_PageArrayDef);
		cContent = replaceAll(cContent, "/\\*\\=c8o_PagesVariables\\*/",c8o_PagesVariables);
		cContent = replaceAll(cContent, "/\\*\\=c8o_PagesVariablesKeyValue\\*/",c8o_PagesVariablesKeyValue);
		cContent = replaceAll(cContent, "/\\*\\=c8o_RoutingTable\\*/",computedRoute);
		
		cContent = replaceAll(cContent, "/\\*\\=c8o_AppDeclarations\\*/",c8o_AppDeclarations);
		cContent = replaceAll(cContent, "/\\*\\=c8o_AppConstructors\\*/",c8o_AppConstructors);
		cContent = replaceAll(cContent, "/\\*\\=c8o_AppProdMode\\*/",c8o_AppProdMode);
		cContent = replaceAll(cContent, "/\\*\\=c8o_AppImports\\*/",c8o_AppImports + c8o_AppTsImports + (!tplIsStandalone ? "" : c8o_ModuleTsImports));
		if(tplIsStandalone) {
			cContent = replaceAll(cContent, "/\\*Begin_c8o_NgModules\\*/","");
			cContent = replaceAll(cContent, "/\\*End_c8o_NgModules\\*/",c8o_ModuleNgImports);
		}
		
		String c8oInit = "settings.addHeader(\"x-convertigo-mb\", \""+c8o_Version+"\");\n\t\tthis.c8o.init(";
		cContent = cContent.replaceFirst("this\\.c8o\\.init\\(", c8oInit);

		Pattern pattern = Pattern.compile("/\\*Begin_c8o_(.+)\\*/"); // begin c8o marker
		Matcher matcher = pattern.matcher(cContent);
		while (matcher.find()) {
			String markerId = matcher.group(1);
			String tplMarker = getMarker(cContent, markerId);
			String customMarker = getMarker(c8o_AppComponentMarkers, markerId);
			if (!customMarker.isEmpty()) {
				cContent = cContent.replace(tplMarker, customMarker);
			}
		}

		cContent = replaceAll(cContent, "/\\*\\=c8o_AppFunctions\\*/", c8o_AppFunctions);

		return cContent;
	}

	private void writeAppComponentTs(ApplicationComponent app) throws EngineException {
		try {
			if (app != null) {

				File appComponentTsFile = new File(appDir, "app.component.ts");
				writeFile(appComponentTsFile, getAppComponentTsContent(app), "UTF-8");

				File tempTsFile = new File(appDir, "app.component.temp.ts");
				if (tempTsFile.exists()) {
					writeAppComponentTempTs(app);
				}
				
				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Ionic component ts file generated for 'app'");
				}
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic app component ts file",e);
		}
	}

	@Override
	public void writeAppComponentTempTs(final IApplicationComponent appComponent) throws EngineException {
		ApplicationComponent app = (ApplicationComponent)appComponent;
		try {
			if (app != null) {
				File appTsFile = new File(appDir, "app.component.ts");
				synchronized (writtenFiles) {
					if (writtenFiles.contains(appTsFile)) {
						File appTsFileTmp = toTmpFile(appTsFile);
						if (appTsFileTmp.exists()) {
							appTsFile = appTsFileTmp;
						}
					}
				}
				
				// Write file if needed (do not need delay)
				File tempTsFile = new File(appDir, "app.component.temp.ts");
				FileUtils.copyFileIfNeeded(appTsFile, tempTsFile, existingFiles.get());
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic app component temp ts file",e);
		}
	}

	private void writeAppTemplate(ApplicationComponent app) throws EngineException {
		try {
			if (app != null) {
				String appName = app.getName();
				File appHtmlFile = new File(appDir, "app.component.html");
				String computedTemplate = app.getComputedTemplate();
				writeFile(appHtmlFile, computedTemplate, "UTF-8");

				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Ionic template file generated for app '"+appName+"'");
				}
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic app html file",e);
		}
	}

	private void writeAppStyle(ApplicationComponent app) throws EngineException {
		try {
			if (app != null) {
				String appName = app.getName();
				File appScssFile = new File(appDir, "app.component.scss");
				String computedScss = app.getComputedStyle();
				writeFile(appScssFile, computedScss, "UTF-8");

				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Ionic scss file generated for app '"+appName+"'");
				}
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic app scss file",e);
		}
	}

	private void writeAppTheme(ApplicationComponent app) throws EngineException {
		try {
			if (app != null) {
				String appName = app.getName();
				File themeScssFile = new File(themeDir, "variables.scss");
				String tContent = app.getComputedTheme();
				writeFile(themeScssFile, tContent, "UTF-8");

				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Ionic theme scss file generated for app '"+appName+"'");
				}
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic theme scss file",e);
		}
	}

	private void removeUselessPages(ApplicationComponent application) {
		if (application != null) {
			File ionicPagesDir = pagesDir;
			List<String> pageDirectories = new ArrayList<String>();
			pageDirectories.add(ionicPagesDir.getAbsolutePath());

			List<PageComponent> pages = application.getPageComponentList();//getEnabledPages(application);
			for (PageComponent page : pages) {
				File pageDir = pageDir(page);
				pageDirectories.add(pageDir.getAbsolutePath());
			}
			for (File dir: FileUtils.listFilesAndDirs(ionicPagesDir, FalseFileFilter.INSTANCE, DirectoryFileFilter.DIRECTORY)) {
				if (!pageDirectories.contains(dir.getAbsolutePath())) {
					try {
						deleteSourceDir(dir);
					}
					catch(Exception e) {}
				}
			}
		}
	}

	private void removeUselessComps(ApplicationComponent application) {
		if (application != null) {
			File ionicComponentsDir = componentsDir;
			if (!ionicComponentsDir.exists()) return;
			
			List<String> compDirectories = new ArrayList<String>();
			compDirectories.add(ionicComponentsDir.getAbsolutePath());

			List<UISharedComponent> comps = application.getSharedComponentList();
			for (UISharedComponent comp : comps) {
				File compDir = compDir(comp);
				compDirectories.add(compDir.getAbsolutePath());
			}
			String prefix = project.getName().toLowerCase() + ".";
			for (File dir: FileUtils.listFilesAndDirs(ionicComponentsDir, FalseFileFilter.INSTANCE, DirectoryFileFilter.DIRECTORY)) {
				if (!compDirectories.contains(dir.getAbsolutePath())) {
					try {
						String compDirName = dir.getName();
						boolean isUsed = ComponentRefManager.isCompUsedBy(compQName(compDirName), project.getName());
						if (compDirName.startsWith(prefix) || !existTargetComp(compDirName) || !isUsed) {
							deleteSourceDir(dir);
						}
					}
					catch(Exception e) {}
				}
			}
		}
	}

	private void writeAppSourceFiles(ApplicationComponent application) throws EngineException {
		try {
			if (application != null) {
				if (!initDone) {
					FileUtils.deleteQuietly(new File(appDir, "app.component.temp.ts"));
				}

				writeAppPackageJson(application);
				writeAppBuildSettings(application);
				writeAppPluginsConfig(application);
				writeAppServiceTs(application);
				if (!application.isTplStandalone()) {
					writeAppModuleTs(application);
				}
				else {
					writeAppMainTs(application);
				}
				writeAppComponentTs(application);
				writeAppTemplate(application);
				writeAppStyle(application);
				writeAppTheme(application);
				writeAppRoutingTs(application);

				Engine.logEngine.trace("("+ builderType +") Application source files generated for ionic project '"+ project.getName() +"'");
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write application source files for ionic project '"+ project.getName() +"'",e);
		}
	}

	private void writePageSourceFiles(PageComponent page) throws EngineException {
		String pageName = page.getName();
		try {
			File pageDir = pageDir(page);
			pageDir.mkdirs();

			if (!initDone) {
				FileUtils.deleteQuietly(new File(pageDir, pageName.toLowerCase() + ".temp.ts"));
			}

			writePageTs(page);
			writePageModuleTs(page);
			writePageRoutingTs(page);
			writePageStyle(page);
			writePageTemplate(page);

			if (initDone) {
				Engine.logEngine.trace("("+ builderType +") Ionic source files generated for page '"+pageName+"'");
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write source files for page '"+pageName+"'",e);
		}
	}

	private void deleteSourceDir(File dir) throws EngineException {
		try {
			if (dir != null && dir.exists()) {
				File deletedTsFile = new File(dir, FakeDeleted);
				writeFile(deletedTsFile, "", "UTF-8");

				if (initDone) {
					Engine.logEngine.trace("("+ builderType +") Deleted directory '"+dir+"'");
				}
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write ionic page ts file",e);
		}
	}
	
	private void writeCompSourceFiles(UISharedComponent comp) throws EngineException {
		String compName = comp.getName();
		try {
			File compDir = compDir(comp);
			compDir.mkdirs();

			if (!initDone) {
				FileUtils.deleteQuietly(new File(compDir, compFileName(comp) + ".temp.ts"));
			}

			writeCompTs(comp);
			writeCompModuleTs(comp);
			writeCompStyle(comp);
			writeCompTemplate(comp);

			if (initDone) {
				Engine.logEngine.trace("("+ builderType +") Ionic source files generated for component '"+compName+"'");
			}
		}
		catch (Exception e) {
			throw new EngineException("Unable to write source files for component '"+compName+"'",e);
		}
	}

	

	public boolean isBuildProdMode() {
		return MobileBuilderBuildMode.production.equals(this.buildMode);
	}

	private void configurePwaApp(ApplicationComponent app) {
		this.isPWA = app.isPWA();

		try {
			File workerConfig = new File(ionicWorkDir, "ngsw-config.json");
			if (workerConfig.exists()) {
				// nothing to do
			}

			// Set application name (index.html)
			File tpl_index = new File(ionicTplDir, "src/index.html");
			String tpl_index_content = FileUtils.readFileToString(tpl_index, "UTF-8");
			String index_content = tpl_index_content;

			MobileApplication ma = app.getParent();
			String pwaAppName = ma.getComputedApplicationName();
			pwaAppName = pwaAppName.isEmpty() ? app.getName() : pwaAppName;
			index_content = index_content.replace("<!--c8o_App_Name-->", pwaAppName);

			File index = new File(ionicWorkDir, "src/index.html");
			writeFile(index, index_content, "UTF-8");

			// Set application infos (manifest.webmanifest)
			File manifestFile = new File(ionicWorkDir, "src/manifest.webmanifest");
			if (manifestFile.exists()) {
				String jsonContent = FileUtils.readFileToString(manifestFile, "UTF-8");
				JSONObject jsonOb = new JSONObject(jsonContent);
				
				// Set application name 
				jsonOb.put("name", pwaAppName);
				jsonOb.put("short_name", pwaAppName);
				
				// Set application theme color
				String themeColor = ma.getApplicationThemeColor();
				if (!themeColor.isEmpty()) jsonOb.put("theme_color", themeColor);
				
				// Set application bg color
				String bgColor = ma.getApplicationBgColor();
				if (!bgColor.isEmpty()) jsonOb.put("background_color", bgColor);
				
				// Set application icons
				JSONArray icons = new JSONArray();
				XMLVector<XMLVector<String>> xmlv = ma.getApplicationIcons();
				for (XMLVector<String> v: xmlv) {
					try {
						JSONObject jso = new JSONObject(v.get(0));
						icons.put(jso);
					} catch (Exception e) {}
				}
				if (icons.length() > 0) {
					jsonOb.put("icons", icons);
				}
				
				writeFile(manifestFile, jsonOb.toString(4), "UTF-8");
			}
		} catch (Exception e) {
			;
		}
	}

	@Override
	protected void writeFile(File file, CharSequence content, String encoding) throws IOException {
		// Replace eol characters with system line separators
		var str = toSystemLineSeparators(content);
		var charset = Charset.forName(encoding);
		var existingFiles = NgxBuilder.existingFiles.get();
		var generationPending = MobileBuilderGeneration.isPending(project.getName());
		if (existingFiles != null) {
			existingFiles.remove(file);
		}
		var changed = true;
		
		if (initDone && Engine.isStudioMode()) {
			synchronized (writtenFiles) {
				// Checks for content changes
				if (file.exists()) {
					boolean same = false;
					if (writtenFiles.contains(file)) {
						File nFile = toTmpFile(file);
						same = FileUtils.areFilesIdentical(nFile.exists() ? nFile : file, str, charset);
						
					} else {
						same = FileUtils.areFilesIdentical(file, str, charset);
					}
					
					if (same) {
						Engine.logEngine.trace("("+ builderType +") No change for " + file.getPath());
						return;
					}
				}

				if (generationPending) {
					MobileBuilderGeneration.recordFileChange(project.getName(), file);
				}
				
				// write file
				if (buildMutex == null) {
					if (file.getPath().endsWith(FakeDeleted)) {
						try {
							File dir = file.getParentFile();
							FileUtils.deleteDirectory(dir);
							Engine.logEngine.debug("("+ builderType +") Deleted dir " + dir.getPath());
						} catch (Exception e) {}
					} else {
						FileUtils.writeFile(file, str, charset);
						Engine.logEngine.debug("("+ builderType +") Wrote file " + file.getPath());
					}
				}
				// defers the write of file
				else {
					// write to temporary directory (for file edition)
					writtenFiles.add(file);
					File nFile = toTmpFile(file);
					nFile.getParentFile().mkdirs();
					FileUtils.writeFile(nFile, str, charset);
					
					// store files modifications
					if (file.getPath().endsWith(FakeDeleted)) {
						Engine.logEngine.trace("("+ builderType +") Defers the deletion of " + nFile.getParentFile().getPath());
					} else {
						Engine.logEngine.trace("("+ builderType +") Defers the write of " + str.length() + " chars to " + nFile.getPath());
					}
					if (pushedFiles != null) {
						synchronized (pushedFiles) {
							pushedFiles.put(file.getPath(), str);
						}
					}
				}
			}
		} else {
			// an unchanged file is not written again (FileUtils.writeFile compares): it must not renew the generation
			// time of the application either, which tells whether a build is up to date
			changed = file.getPath().endsWith(FakeDeleted) ? file.getParentFile().exists()
					: !file.exists() || !FileUtils.areFilesIdentical(file, str, charset);
			var trackedSourceChanged = true;
			if (generationPending) {
				if (file.getPath().endsWith(FakeDeleted)) {
					trackedSourceChanged = file.getParentFile().exists();
				} else if (file.exists()) {
					trackedSourceChanged = !FileUtils.areFilesIdentical(file, str, charset);
				}
				if (trackedSourceChanged) {
					MobileBuilderGeneration.recordFileChange(project.getName(), file);
				}
			}
			if (file.getPath().endsWith(FakeDeleted)) {
				try {
					File dir = file.getParentFile();
					FileUtils.deleteDirectory(dir);
				} catch (Exception e) {}
			} else {
				FileUtils.writeFile(file, str, charset);
			}
		}
		
		if (changed) {
			writeWorker(file);
		}
	}
	
	@Override
	protected synchronized void moveFilesForce() {
		if (pushedFiles != null) {
			
			if (!isReleasing) {
				updateConsumer(); // retrieve necessary external component files
			}
			
			synchronized (pushedFiles) {
				int size = pushedFiles.size();
				if (size > 0) {
					Engine.logEngine.debug("("+ builderType +") >>> moveFilesForce : "+ size +" files");
					var map = new HashMap<String, CharSequence>();
					map.putAll(Collections.unmodifiableMap(pushedFiles));
					pushedFiles.clear();
					
					List<String> pathList = new ArrayList<String>(map.keySet());
					Collections.sort(pathList, new AppFileComparator());
					
					boolean hasMovedFiles = false, hasDeletedFiles = false, hasMovedCfgFiles = false;
					
					// write or delete files
					for (String path: pathList) {
						File file = new File(path);
						if (file.getPath().endsWith(FakeDeleted)) {
							try {
								File dir = file.getParentFile();
								org.apache.commons.io.FileUtils.forceDelete(dir);//FileUtils.deleteDirectory(dir);
								Engine.logEngine.debug("("+ builderType +") Deleted dir " + dir.getPath());
								hasDeletedFiles = true;
							} catch (Exception e) {
								e.printStackTrace();
							}
						} else {
							try {
								write(file, map.get(path).toString());
								Engine.logEngine.debug("("+ builderType +") Wrote file " + file.getPath());
								hasMovedFiles = true;
								if (path.endsWith("package.json") || path.endsWith("angular.json")) {
									hasMovedCfgFiles = true;
								}
							} catch (Exception e) {
								e.printStackTrace();
							}
						}
					}
					
					// update env file
					if (hasMovedFiles || hasDeletedFiles) {
						NgxBuilder.this.updateEnvFile();
					}

					// Need package installation
					if (hasMovedCfgFiles && getNeedPkgUpdate()) {
						NgxBuilder.this.firePackageUpdated();
					}
				}
			}
		}
	}

	@Override
	protected void writeWorker(File file, boolean bForce) throws IOException {
		// the generation time of the application, which tells whether a build is up to date, in the web Studio too
		if (initDone && buildMutex == null && Engine.isWebStudioAllowed()) {
			updateEnvFile();
		}
	}
	
	protected void write(File file, String str) throws IOException {
		var existingFiles = NgxBuilder.existingFiles.get();
		if (existingFiles != null) {
			existingFiles.remove(file);
		}
		FileUtils.writeFile(file, str, StandardCharsets.UTF_8);
	}
	
	protected String cleanImport(Object ob, Map<String, String> tpl_imports, String entry, String path, boolean forComponentTs) {
		if (ob != null && entry != null && !entry.isBlank() && path != null && !path.isBlank()) {
			IScriptComponent isc = ob instanceof IScriptComponent ? (IScriptComponent)ob : null;
			String oname = isc != null ? ((MobileComponent)isc).getQName() : ob.toString();
			
			String imports = entry;
			for (String name: UIComponent.getImports(entry)) {
				if (name != null && !name.isEmpty()) {
					boolean found = false;
					if (forComponentTs && isc != null) {
						found = isc.containsImport(name) || tpl_imports.containsKey(name);
					} else {
						found = (isc == null && name.equals(oname)) || tpl_imports.containsKey(name);
					}
					
					if (found) {
						imports = imports.replaceAll("\\s*("+ name.replace("*","#") +"\\b)\\s*,?", "");
						imports = imports.replace("#", "*").replace(",,", "").replace("{}", "");
						imports = imports.trim().startsWith(",") ? imports.substring(1) : imports;
						
						if (!name.equals(oname)) {
							Engine.logEngine.trace("["+project.getName()+"] For "+ oname +" removed " + name + " from " + entry);
						}
					} else {
						tpl_imports.put(name, path);
					}
				}
			}
			return imports;
		}
		return "";
	}
	
}
