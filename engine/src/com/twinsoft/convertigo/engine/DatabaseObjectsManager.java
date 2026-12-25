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
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.event.EventListenerList;
import javax.xml.parsers.ParserConfigurationException;

import org.apache.commons.lang3.tuple.Pair;
import org.apache.http.client.HttpResponseException;
import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import com.twinsoft.convertigo.beans.BeansDefaultValues;
import com.twinsoft.convertigo.beans.common.XMLVector;
import com.twinsoft.convertigo.beans.core.Connector;
import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.IStepSourceContainer;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.RequestableObject;
import com.twinsoft.convertigo.beans.core.RequestableStep;
import com.twinsoft.convertigo.beans.core.Sequence;
import com.twinsoft.convertigo.beans.core.Step;
import com.twinsoft.convertigo.beans.core.StepWithExpressions;
import com.twinsoft.convertigo.beans.core.Transaction;
import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.beans.flow.FlowWorkingCopies;
import com.twinsoft.convertigo.beans.ngx.components.MobileComponent;
import com.twinsoft.convertigo.beans.ngx.components.UIComponent;
import com.twinsoft.convertigo.beans.ngx.components.dynamic.ComponentManager;
import com.twinsoft.convertigo.beans.steps.ReadFileStep;
import com.twinsoft.convertigo.beans.steps.SmartType;
import com.twinsoft.convertigo.beans.steps.TransactionStep;
import com.twinsoft.convertigo.beans.steps.XMLActionStep;
import com.twinsoft.convertigo.beans.steps.XMLGenerateDatesStep;
import com.twinsoft.convertigo.beans.variables.StepVariable;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.admin.events.AdminEventBus;
import com.twinsoft.convertigo.engine.dbo_explorer.DboBean;
import com.twinsoft.convertigo.engine.dbo_explorer.DboBeans;
import com.twinsoft.convertigo.engine.dbo_explorer.DboCategory;
import com.twinsoft.convertigo.engine.dbo_explorer.DboExplorerManager;
import com.twinsoft.convertigo.engine.dbo_explorer.DboGroup;
import com.twinsoft.convertigo.engine.dbo_explorer.DboParent;
import com.twinsoft.convertigo.engine.dbo_explorer.DboUtils;
import com.twinsoft.convertigo.engine.enums.DeleteProjectOption;
import com.twinsoft.convertigo.engine.helpers.WalkHelper;
import com.twinsoft.convertigo.engine.migration.Migration001;
import com.twinsoft.convertigo.engine.migration.Migration8_0_0;
import com.twinsoft.convertigo.engine.mobile.MobileBuilder;
import com.twinsoft.convertigo.engine.providers.couchdb.CouchDbManager;
import com.twinsoft.convertigo.engine.sync.SharedWorkspaceSyncManager;
import com.twinsoft.convertigo.engine.util.CarUtils;
import com.twinsoft.convertigo.engine.util.Crypto2;
import com.twinsoft.convertigo.engine.util.DirClassLoader;
import com.twinsoft.convertigo.engine.util.FileUtils;
import com.twinsoft.convertigo.engine.util.GenericUtils;
import com.twinsoft.convertigo.engine.util.HttpUtils;
import com.twinsoft.convertigo.engine.util.ProjectUtils;
import com.twinsoft.convertigo.engine.util.PropertiesUtils;
import com.twinsoft.convertigo.engine.util.StringUtils;
import com.twinsoft.convertigo.engine.util.VersionUtils;
import com.twinsoft.convertigo.engine.util.XMLUtils;
import com.twinsoft.convertigo.engine.util.XSLTUtils;
import com.twinsoft.convertigo.engine.util.YamlConverter;
import com.twinsoft.convertigo.engine.util.ZipUtils;

/**
 * This class is responsible for serializing objects to the Convertigo database
 * repository and restoring them from the Convertigo database repository.
 */
public class DatabaseObjectsManager implements AbstractManager {
	private static final Pattern pValidSymbolName = Pattern.compile("[\\{=}\\r\\n]");
	private static final Pattern pFindSymbol = Pattern.compile("\\$\\{([^\\{\\r\\n]*?)(?:=(.*?(?<!\\\\)))?}");
	private static final Pattern pFindEnv = Pattern.compile("\\%([^\\r\\n]*?)(?:=(.*?(?<!\\\\)))?\\%");
	private static final Pattern pYamlProjectVersion = Pattern.compile("↑(?:(convertigo)|.*?): (.*)");
	private static final Pattern pYamlProjectName = Pattern.compile("(?:↑.*?:.*)|(?:↓(.*?) \\[core\\.Project\\]: )");
	private static final Pattern pProjectName = Pattern.compile("(.*)\\.(?:xml|car)");
	private static final String removePrefix = "_remove_";
	private static final Random lockWait = new Random(System.currentTimeMillis());
	private static final ThreadLocal<Set<Lock>> acquiredLocks = ThreadLocal.withInitial(HashSet::new);

	@FunctionalInterface
	public interface Function<T, R> {
		R apply(T t) throws Exception;
	}

	public static interface StudioProjects {
		default public void declareProject(String projectName, File projectFile) {
		}

		default public boolean canOpen(String projectName) {
			return true;
		}

		default public Map<String, File> getProjects(boolean checkOpenable) {
			return Collections.emptyMap();
		}

		default public void projectLoaded(Project project) {
		}

		public File getProject(String projectName);

		public void reloadProject(String name) throws EngineException;

		public void renameProject(String oldName, String newName);

		/**
		 * @return whether the project is in the workspace but closed, as a Studio closes one: it does not
		 * load until it is opened again
		 */
		default public boolean isClosed(String projectName) {
			return false;
		}

		/**
		 * Closes a project, which stays in the workspace without loading, or opens it again.
		 * @return false if the project cannot be closed or opened here
		 */
		default public boolean setClosed(String projectName, boolean closed) throws EngineException {
			return false;
		}

		/**
		 * The project is deleted from the workspace: a project created later with its name is not closed.
		 */
		default public void projectRemoved(String projectName) {
		}

		/**
		 * Waits for the unsaved changes a Studio is still writing in {@link #UNSAVED_FOLDER}, before the folder of a
		 * project is moved.
		 */
		default public void awaitUnsavedCopies() {
		}
	}

	/** Where a Studio keeps the unsaved changes of a project replaced from outside: the next deployment keeps it. */
	public static final String UNSAVED_FOLDER = "_private/unsaved";

	public static StudioProjects studioProjects = new StudioProjects() {
		Map<String, File> projectsDir = new HashMap<String, File>();

		/** the projects closed by the web Studio, kept in the configuration of the workspace */
		Set<String> closedProjects;

		private File closedProjectsFile() {
			return new File(Engine.CONFIGURATION_PATH, "studio_closed_projects.json");
		}

		private synchronized Set<String> closedProjects() {
			if (closedProjects == null) {
				closedProjects = new TreeSet<String>();
				var file = closedProjectsFile();
				if (file.exists()) {
					try {
						var names = new JSONArray(FileUtils.readFileToString(file, StandardCharsets.UTF_8));
						for (int i = 0; i < names.length(); i++) {
							closedProjects.add(names.getString(i));
						}
					} catch (Exception e) {
						Engine.logDatabaseObjectManager.warn("Unable to read the closed projects from " + file, e);
					}
				}
			}
			return closedProjects;
		}

		@Override
		public boolean canOpen(String projectName) {
			return !isClosed(projectName);
		}

		@Override
		public synchronized boolean isClosed(String projectName) {
			return closedProjects().contains(projectName);
		}

		@Override
		public void projectRemoved(String projectName) {
			try {
				setClosed(projectName, false);
			} catch (EngineException e) {
				Engine.logDatabaseObjectManager.warn("Unable to forget the closed project " + projectName, e);
			}
		}

		@Override
		public synchronized boolean setClosed(String projectName, boolean closed) throws EngineException {
			var names = closedProjects();
			if (!(closed ? names.add(projectName) : names.remove(projectName))) {
				return true;
			}
			var file = closedProjectsFile();
			try {
				if (names.isEmpty()) {
					FileUtils.deleteQuietly(file);
				} else {
					FileUtils.writeStringToFile(file, new JSONArray(names).toString(1), StandardCharsets.UTF_8);
				}
			} catch (Exception e) {
				throw new EngineException("Unable to write the closed projects to " + file, e);
			}
			return true;
		}

		@Override
		public void declareProject(String projectName, File projectFile) {
			if (projectFile != null && projectFile.exists()) {
				projectsDir.put(projectName, projectFile);
			}
		}

		public File getProject(String projectName) {
			File file = projectsDir.get(projectName);
			if (file != null && file.exists()) {
				return file;
			}
			file = new File(Engine.PROJECTS_PATH + "/" + projectName + "/" + projectName + ".xml");
			return file.exists() ? file : null;
		}

		@Override
		public void reloadProject(String name) throws EngineException {
			Engine.theApp.databaseObjectsManager.importProject(Engine.projectFile(name), true);
		}

		@Override
		public void renameProject(String oldName, String newName) {
			var file = projectsDir.remove(oldName);
			projectsDir.put(newName, file);
		}
	};

	private class Lock {
		private boolean checkDone = false;
		private ReentrantLock lock = new ReentrantLock();
	}

	private Map<String, Project> projects;
	private Map<String, Lock> importLocks;

	private String globalSymbolsFilePath = null;
	/**
	 * The symbols repository for compiling text properties.
	 */
	protected Properties symbolsProperties;
	private Object symbolsMutex = new Object();

	/** changes each time the global symbols are loaded or changed: what is compiled from them stays valid until then */
	private final AtomicLong symbolsGeneration = new AtomicLong();

	// private static String XSL_NAMESPACE_URI =
	// "http://www.w3.org/1999/XSL/Transform";

	public DatabaseObjectsManager() {
	}

	public void init() throws EngineException {
		projects = new HashMap<>();
		importLocks = new ConcurrentHashMap<>();
		symbolsInit();
		resumePendingRemovals();
	}

	public void destroy() throws EngineException {
		projects = null;
		symbolsProperties = null;
	}

	private EventListenerList databaseObjectListeners = new EventListenerList();

	public void addDatabaseObjectListener(DatabaseObjectListener databaseObjectListener) {
		databaseObjectListeners.add(DatabaseObjectListener.class, databaseObjectListener);
	}

	public void removeDatabaseObjectListener(DatabaseObjectListener databaseObjectListener) {
		databaseObjectListeners.remove(DatabaseObjectListener.class, databaseObjectListener);
	}

	private void fireDatabaseObjectImported(DatabaseObjectImportedEvent event) {
		// Guaranteed to return a non-null array
		Object[] listeners = databaseObjectListeners.getListenerList();
		// Process the listeners last to first, notifying
		// those that are interested in this event
		for (int i = listeners.length - 2; i >= 0; i -= 2) {
			if (listeners[i] == DatabaseObjectListener.class) {
				((DatabaseObjectListener) listeners[i + 1]).databaseObjectImported(event);
			}
		}
	}

	public List<String> getAllProjectNamesList() {
		return getAllProjectNamesList(true);
	}

	public List<String> getAllProjectNamesList(boolean checkOpenable) {
		Engine.logDatabaseObjectManager.trace("Retrieving all project names from \"" + Engine.PROJECTS_PATH + "\"");

		File projectsDir = new File(Engine.PROJECTS_PATH);
		SortedSet<String> projectNames = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
		projectNames.addAll(projects.keySet());
		projectNames.addAll(getStudioProjects().getProjects(checkOpenable).keySet());

		File[] list = projectsDir.listFiles();
		if (list == null) {
			projectsDir.mkdirs();
			list = projectsDir.listFiles();
		}

		if (list != null) {
			for (File projectDir : list) {
				String projectName = projectDir.getName();

				if (!projectNames.contains(projectName)) {
					if (projectDir.isFile() && projectDir.length() < 4096) {
						try {
							projectDir = new File(FileUtils.readFileToString(projectDir, StandardCharsets.UTF_8));
						} catch (IOException e) {
						}
					}
					if (projectDir.isDirectory()) {
						File pFile = new File(projectDir, projectName + ".xml");
						if (!pFile.exists()) {
							pFile = new File(projectDir, "c8oProject.yaml");
						}
						try {
							if (projectName.equals(DatabaseObjectsManager.getProjectName(pFile))) {
								if (!checkOpenable || canOpenProject(projectName)) {
									projectNames.add(projectName);
								}
							}
						} catch (EngineException e) {
						}
					}
				}
			}
		}

		Engine.logDatabaseObjectManager.trace("Project names found: " + projectNames.toString());
		return new ArrayList<String>(projectNames);
	}

	/**
	 * Fails at once for a project still loading at the engine start: the requests on a project wait for it at their
	 * entry ({@link MigrationManager#waitProjectForRequest(String)}), the other callers, such as the ones going through
	 * all the projects, go on without it.
	 */
	private void checkForEngineMigrationProcess(String projectName) throws ProjectInMigrationProcessException {
		if (!(Thread.currentThread() instanceof MigrationJob)) {
			if (!MigrationManager.isProjectMigrated(projectName)) {
				throw new ProjectInMigrationProcessException();
			}
		}
	}

	// Thread reference to currently loaded project for log needs
	public static class ProjectLoadingData {
		public ProjectLoadingData() {
		}

		private String projectName;
		public boolean undefinedGlobalSymbol = false;
		public Set<Pair<String, String>> defaultSymbols = null;
		public List<Runnable> afterLoaded = null;

		public void addAfterLoaded(Runnable runnable) {
			if (afterLoaded == null) {
				afterLoaded = new ArrayList<>();
			}
			afterLoaded.add(runnable);
		}
	}

	private static ThreadLocal<ProjectLoadingData> projectLoadingDataThreadLocal = new ThreadLocal<ProjectLoadingData>() {
		@Override
		protected ProjectLoadingData initialValue() {
			return new ProjectLoadingData();
		}
	};

	public static ProjectLoadingData getProjectLoadingData() {
		return projectLoadingDataThreadLocal.get();
	}

	public Project getOriginalProjectByName(String projectName) throws EngineException {
		return getOriginalProjectByName(projectName, true);
	}

	public Project getOriginalProjectByName(String projectName, boolean checkOpenable) throws EngineException {
		Engine.logDatabaseObjectManager.trace("Requiring loading of project \"" + projectName + "\"");

		if (checkOpenable && !canOpenProject(projectName) && clearCacheIfCannotOpen(projectName)) {
			Engine.logDatabaseObjectManager.trace("The project \"" + projectName + "\" cannot be open");
			return null;
		}

		var importGroup = ProjectImportGroup.current(this, projectName);
		if (importGroup != null && importGroup.completed(projectName)) return importGroup.completedProject(projectName);
		Project project;

		synchronized (projects) {
			project = projects.get(projectName);
		}

		if (project == null) {
			long t0 = Calendar.getInstance().getTime().getTime();
			try {
				if (Engine.isStudioMode()) {
					var name = Thread.currentThread().getName();
					if ("main".equals(name)) {
						throw new RuntimeException("Cannot load project in the UI Thread");
					}
				}
				checkForEngineMigrationProcess(projectName);
				File projectPath = getStudioProjects().getProjects(checkOpenable).get(projectName);
				if (projectPath == null) {
					projectPath = Engine.projectYamlFile(projectName);
					if (projectPath == null || !projectPath.exists()) {
						projectPath = Engine.projectFile(projectName);
					}
				}
				project = importProject(projectPath, false);
			} catch (ClassCastException e) {
				throw new EngineException("The requested object \"" + projectName + "\" is not a project!", e);
			} catch (ProjectInMigrationProcessException e) {
				throw new EngineException(
						"Unable to load the project \"" + projectName + "\": the project is in migration process.", e);
			} catch (VersionException e) {
				throw e;
			} catch (Exception e) {
				throw new EngineException("Unable to load the project \"" + projectName + "\"", e);
			} finally {
				long t1 = Calendar.getInstance().getTime().getTime();
				Engine.logDatabaseObjectManager.info("Project \"" + projectName + "\" loaded in " + (t1 - t0) + " ms");
			}
		} else if (!project.getDirFile().exists()) {
			Engine.logDatabaseObjectManager.warn("Retrieve from cache project \"" + projectName
					+ "\" but removing it because its folder missing: " + project.getDirFile());
			clearCache(project);
			project = null;
		} else {
			Engine.logDatabaseObjectManager.trace("Retrieve from cache project \"" + projectName + "\"");
		}

		return project;
	}

	public static boolean checkParent(Class<? extends DatabaseObject> parentObjectClass, DboBean bean)
			throws ClassNotFoundException {
		Collection<DboParent> parents = bean.getParents();
		for (DboParent possibleParent : parents) {
			// Check if parent allow inheritance
			if (Class.forName(possibleParent.getClassName()).equals(parentObjectClass)
					|| possibleParent.allowInheritance()
					&& Class.forName(possibleParent.getClassName()).isAssignableFrom(parentObjectClass)) {
				return true;
			}
		}
		return false;
	}

	public static boolean acceptDatabaseObjects(DatabaseObject parentObject, DatabaseObject object) {
		try {
			Class<? extends DatabaseObject> parentObjectClass = parentObject.getClass();
			Class<? extends DatabaseObject> objectClass = object.getClass();

			if (parentObject instanceof MobileComponent &&
					object instanceof MobileComponent &&
					UIComponent.class.isAssignableFrom(objectClass)) {				
				return ComponentManager.acceptDatabaseObjects(parentObject, object);
			}

			if (parentObject instanceof com.twinsoft.convertigo.beans.mobile.components.MobileComponent &&
					object instanceof com.twinsoft.convertigo.beans.mobile.components.MobileComponent &&
					com.twinsoft.convertigo.beans.mobile.components.UIComponent.class.isAssignableFrom(objectClass)) {				
				return com.twinsoft.convertigo.beans.mobile.components.dynamic.ComponentManager.acceptDatabaseObjects(parentObject, object);
			}

			DboExplorerManager manager = Engine.theApp.getDboExplorerManager();
			List<DboGroup> groups = manager.getGroups();
			for (DboGroup group : groups) {
				List<DboCategory> categories = group.getCategories();
				for (DboCategory category : categories) {
					List<DboBeans> beansCategories = category.getBeans();
					for (DboBeans beansCategory : beansCategories) {
						List<DboBean> beans = beansCategory.getBeans();
						for (DboBean bean : beans) {
							String className = bean.getClassName();
							Class<DatabaseObject> beanClass = GenericUtils.cast(Class.forName(className));

							// The bean should derived from DatabaseObject...
							boolean isDatabaseObject = (DatabaseObject.class.isAssignableFrom(beanClass));

							if (isDatabaseObject) {
								// ... and should derived from the specified class
								boolean isFromSpecifiedClass = ((objectClass == null)
										|| ((objectClass != null) && (objectClass.isAssignableFrom(beanClass))));
								if (isFromSpecifiedClass) {
									// Check parent
									boolean bFound = checkParent(parentObjectClass, bean);
									if (bFound) {
										// Check technology if needed
										String technology = DboUtils.getTechnology(parentObject, objectClass);
										if (technology != null) {
											Collection<String> acceptedTechnologies = bean.getEmulatorTechnologies();
											if (!acceptedTechnologies.isEmpty()
													&& !acceptedTechnologies.contains(technology)) {
												continue;
											}
										}
										return true;
									}
								}
							}
						}
					}
				}
			}
			return false;
		} catch (Exception e) {
			Engine.logDatabaseObjectManager.error("Unable to load database objects properties.", e);
			return false;
		}
	}

	public Project getProjectByName(String projectName) throws EngineException {
		try {
			Project project = getOriginalProjectByName(projectName);
			return project != null ? project.clone() : null;
		} catch (CloneNotSupportedException e) {
			throw new EngineException("Exception on getProjectByName", e);
		}
	}

	public void clearCache(Project project) {
		String name = project.getName();
		clearCache(name);
	}

	public void clearCache(String projectName) {
		clearCache(projectName, () -> true);
	}

	/**
	 * Clears the cache of a project that cannot be opened. The check is repeated under the import lock:
	 * an import running meanwhile declares the project, which can then be opened and stays in the cache.
	 * @return false if the project can be opened now
	 */
	private boolean clearCacheIfCannotOpen(String projectName) {
		boolean[] cannotOpen = {true};
		clearCache(projectName, () -> cannotOpen[0] = !canOpenProject(projectName));
		return cannotOpen[0];
	}

	private void clearCache(String projectName, BooleanSupplier condition) {
		Project  project = lockAndRun(projectName, (lock) -> {
			if (!condition.getAsBoolean()) {
				return null;
			}
			XSLTUtils.clearProjectCache(projectName);
			Project prj = null;
			synchronized (projects) {
				prj = projects.remove(projectName);
				if (prj != null) {
					Engine.logDatabaseObjectManager
					.info("[clearCache] project removed from cache: " + Project.formatNameWithHash(prj));
				}
			}
			lock.checkDone = false;
			return prj;
		});

		if (project != null) {
			Engine.logDatabaseObjectManager
			.info("[clearCache] start releasing for " + Project.formatNameWithHash(project));
			releaseProject(project);
			Engine.logDatabaseObjectManager
			.info("[clearCache] end releasing for " + Project.formatNameWithHash(project));
		}
	}

	public void clearCacheIfSymbolError(String projectName) throws Exception {
		Project  project = lockAndRun(projectName, (lock) -> {
			Project prj = null;
			synchronized (projects) {
				if (projects.containsKey(projectName) && symbolsProjectCheckUndefined(projectName)) {
					prj = projects.remove(projectName);
					if (prj != null) {
						XSLTUtils.clearProjectCache(projectName);
						Engine.logDatabaseObjectManager.info("[clearCacheIfSymbolError] project removed from cache: "
								+ Project.formatNameWithHash(prj));
					}
				}
			}
			lock.checkDone = false;
			return prj;
		});

		if (project != null) {
			Engine.logDatabaseObjectManager
			.info("[clearCacheIfSymbolError] start releasing for " + Project.formatNameWithHash(project));
			releaseProject(project);
			Engine.logDatabaseObjectManager
			.info("[clearCacheIfSymbolError] end releasing for " + Project.formatNameWithHash(project));
		}
	}

	/**
	 * The projects whose application builder the web Studio initialized when they left the cache: an engine without
	 * the Eclipse Studio neither releases nor initializes it with the project, the next version gets it again.
	 */
	private final java.util.Set<String> webStudioBuilders = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/** Releases what the engine keeps for a version of a project removed from the cache. */
	private void releaseProject(Project project) {
		String projectName = project.getName();
		project.markUnloaded();
		ProjectLibraries.checkAtNextUse(projectName);
		com.twinsoft.convertigo.engine.tags.TagManager.get().projectClosed(project);
		Flow.projectUnloaded(project);
		RestApiManager.getInstance().removeUrlMapper(projectName);
		if (!Engine.isStudioMode() && project.isMobileBuilderInitialized()) {
			// reloaded by a pull, a checkout, a reset or the update of a reference: built again once loaded
			webStudioBuilders.add(projectName);
			MobileBuilder.releaseBuilder(project, true);
		} else {
			MobileBuilder.releaseBuilder(project);
		}
		RequestableObject.clearUseCache(project);
		// javascript.shared_class_cache and classloader.lookup_cache: nothing kept for the classes of this version
		RequestableObject.resetSharedJavaScriptCaches();
		if (Engine.getEngineClassLoader() instanceof DirClassLoader) {
			((DirClassLoader) Engine.getEngineClassLoader()).clearLookups();
		}
		if (Engine.theApp.schemaManager != null) {
			Engine.theApp.schemaManager.clearCache(projectName);
		}
		if (Engine.theApp.sqlConnectionManager != null) {
			Engine.theApp.sqlConnectionManager.removeDatabasePools(project);
		}
		if (Engine.isStudioMode()) {
			Engine.theApp.contextManager.removeStudioContexts(project);
		}
	}

	protected Project getCachedProject(String projectName) {
		synchronized (projects) {
			return projects.get(projectName);
		}
	}

	public Project getLoadedProjectByName(String projectName) {
		return getCachedProject(projectName);
	}

	/** @return the projects loaded, in no order: a copy, empty when the manager is not initialized */
	public List<Project> getLoadedProjects() {
		var loaded = projects;
		if (loaded == null) {
			return List.of();
		}
		synchronized (loaded) {
			return new ArrayList<>(loaded.values());
		}
	}

	/** True while the current thread is importing this project, including the check of its references. */
	public boolean isImportingByCurrentThread(String projectName) {
		var lock = importLocks.get(projectName);
		return lock != null && acquiredLocks.get().contains(lock);
	}

	public boolean existsProject(String projectName) {
		File file = getStudioProjects().getProject(projectName);
		if (file == null) {
			file = new File(Engine.PROJECTS_PATH + "/" + projectName);
		}
		return file.exists();
	}

	public void deleteProject(String projectName, boolean bCreateBackup, boolean bDataOnly) throws EngineException {
		deleteProject(projectName, bCreateBackup ? DeleteProjectOption.createBackup : null,
				bDataOnly ? DeleteProjectOption.dataOnly : null);
	}

	/**
	 * A project is about to be replaced or unloaded without a question to the web Studio which may edit it: its
	 * unsaved changes are kept in a folder of the project, told to the web Studio, as the Eclipse Studio does with
	 * its own.
	 * @param unloaded true when no other version of the project takes its place, as for a stopped engine
	 */
	public void keepUnsavedChanges(String projectName, boolean unloaded) {
		var project = Engine.isStudioMode() || !Engine.isWebStudioAllowed() ? null : getLoadedProjectByName(projectName);
		if (project == null) {
			return;
		}
		var folder = UNSAVED_FOLDER + "/" + new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
		var fate = unloaded ? "unloaded" : "replaced";
		var kept = true;
		try {
			// the sources of the Flows not saved yet are not in the project itself
			var sources = FlowWorkingCopies.of(project);
			if (!project.hasUnsavedChanges() && sources.isEmpty()) {
				return;
			}
			var dir = new File(project.getDirFile(), folder);
			dir.mkdirs();
			FlowWorkingCopies.write(sources, new File(dir, "editors"));
			YamlConverter.writeYaml(BeansDefaultValues.shrinkProject(CarUtils.exportProjectDocument(project)),
					new File(dir, "c8oProject.yaml"), new File(dir, "_c8oProject"));
			// the project shows until it is replaced: no longer as modified
			project.unsavedChangesKept();
		} catch (Exception e) {
			kept = false;
			Engine.logDatabaseObjectManager.error("Unable to keep the unsaved changes of the project \"" + projectName + "\"", e);
		}
		Engine.logDatabaseObjectManager.warn("Project \"" + projectName + "\" " + fate + ". Its unsaved changes "
				+ (kept ? "are" : "could not all be") + " kept in its folder " + folder);
		try {
			AdminEventBus.publish(AdminEventBus.PROJECTS_CHANGED, new JSONObject().put("project", projectName)
					.put("reason", "project." + fate).put("folder", folder).put("kept", kept));
		} catch (Exception e) {
			Engine.logDatabaseObjectManager.warn("Unable to tell where the unsaved changes are kept", e);
		}
	}

	public void deleteProject(String projectName, DeleteProjectOption... options) throws EngineException {
		var bCreateBackup = DeleteProjectOption.createBackup.as(options);
		var bDataOnly = DeleteProjectOption.dataOnly.as(options);
		var bPreserveEclipe = DeleteProjectOption.preserveEclipse.as(options);
		var bPreserveVCS = DeleteProjectOption.preserveVCS.as(options);
		var bUnloadOnly = DeleteProjectOption.unloadOnly.as(options);
		// the application of the project, served or built by the web Studio, stops with it
		com.twinsoft.convertigo.engine.admin.services.studio.ngxbuilder.WsBuilder.stop(projectName);
		try {
			// Remove all pooled related contexts in server mode
			if (Engine.isEngineMode() && !Engine.isCliMode()) {
				// Bugfix #1659: do not call getProjectByName() if the migration
				// process is ongoing!
				if (!(Thread.currentThread() instanceof MigrationJob)) {
					Project projectToDelete = Engine.theApp.databaseObjectsManager.getCachedProject(projectName);
					if (projectToDelete != null) {
						for (Connector connector : projectToDelete.getConnectorsList()) {
							Engine.theApp.contextManager.removeDevicePool(connector.getQName());
						}
					}
					Engine.theApp.contextManager.removeAll("/" + projectName);
				}
			}

			if (bPreserveEclipe || bUnloadOnly) {
				keepUnsavedChanges(projectName, bUnloadOnly);
			}
			// unloads the project before touching its files: when its lock cannot be taken, nothing is deleted
			clearCache(projectName);
			if (bUnloadOnly) {
				return;
			}

			// its rebuildable data goes with its _private folder
			LocalWorkDirectory.projectRemoved(projectName);
			ProjectLibraries.projectRemoved(projectName);

			var projectDir = new File(Engine.projectDir(projectName));
			var removeDir = projectDir;

			getStudioProjects().awaitUnsavedCopies();
			if (!bDataOnly) {
				removeDir = renameForRemoval(projectDir);
			}

			if (bCreateBackup && EnginePropertiesManager.getPropertyAsBoolean(PropertyName.ZIP_BACKUP_OLD_PROJECT)
					&& !Engine.isCliMode()) {
				Engine.logDatabaseObjectManager.info("Making backup of project \"" + projectName + "\"");
				makeProjectBackup(projectName, removeDir);
			}

			if (bDataOnly) {
				Engine.logDatabaseObjectManager.info("Deleting _data for project \"" + projectName + "\"");
				var dataDir = new File(removeDir, "_data");
				deleteDir(dataDir);

				Engine.logDatabaseObjectManager.info("Deleting _private for project \"" + projectName + "\"");
				var privateDir = new File(removeDir, "/_private");
				var unsavedDir = new File(removeDir, UNSAVED_FOLDER);
				if (unsavedDir.exists()) {
					for (var child : privateDir.listFiles(file -> !file.equals(unsavedDir))) {
						deleteDir(child);
					}
				} else {
					deleteDir(privateDir);
				}
			} else {
				Engine.logDatabaseObjectManager.info("Deleting  project \"" + projectName + "\"");
				if (bPreserveEclipe || bPreserveVCS) {
					if (!projectDir.mkdirs() && !projectDir.isDirectory()) {
						throw new IOException("Unable to recreate the directory \"" + projectDir.getAbsolutePath() + "\".");
					}
					for (var child : new String[] { ".project", ".settings", ".git", ".svn" }) {
						var preserve = switch (child) {
						case ".project", ".settings" -> bPreserveEclipe;
						case ".git", ".svn" -> bPreserveVCS;
						default -> false;
						};
						if (!preserve) {
							continue;
						}
						var source = new File(removeDir, child);
						if (!source.exists()) {
							continue;
						}
						Files.move(source.toPath(), new File(projectDir, child).toPath());
					}
					var unsavedCopies = new File(removeDir, UNSAVED_FOLDER).listFiles();
					if (bPreserveEclipe && unsavedCopies != null) {
						// one by one: a Studio may already write another one in the new folder
						var unsavedDir = Files.createDirectories(projectDir.toPath().resolve(UNSAVED_FOLDER));
						for (var copy : unsavedCopies) {
							Files.move(copy.toPath(), unsavedDir.resolve(copy.getName()));
						}
					}
				} else {
					var link = new File(Engine.PROJECTS_PATH, projectName);
					if (link.exists() && link.isFile()) {
						link.delete();
					}
				}
				FileUtils.deleteAsync(removeDir);
				if (!bPreserveEclipe && !bPreserveVCS) {
					getStudioProjects().projectRemoved(projectName);
				}
			}

			clearCache(projectName);
		} catch (Exception e) {
			throw new EngineException(
					"Unable to delete" + (bDataOnly ? " datas for" : "") + " project \"" + projectName + "\".", e);
		}
	}

	public void deleteProjectAndCar(String projectName, DeleteProjectOption... options) throws EngineException {
		try {
			var projectArchives = findProjectArchives(projectName);
			deleteProject(projectName, options);

			for (var projectArchive : projectArchives) {
				if (projectArchive.exists()) {
					FileUtils.deleteAsync(renameForRemoval(projectArchive));
				}
			}
		} catch (Exception e) {
			throw new EngineException("Unable to delete the project \"" + projectName + "\".", e);
		}
	}

	static List<File> findProjectArchives(String projectName) throws IOException {
		var archives = new ArrayList<File>();
		var files = new File(Engine.PROJECTS_PATH).listFiles(file -> file.isFile() && file.getName().endsWith(".car"));
		if (files == null) {
			throw new IOException("Unable to list project archives in " + Engine.PROJECTS_PATH);
		}
		for (var file : files) {
			try {
				// The archive filename may include a version: match the enclosed project instead.
				if (projectName.equals(ZipUtils.getProjectName(file.getPath()))) {
					archives.add(file);
				}
			} catch (Exception e) {
				Engine.logDatabaseObjectManager.warn("Cannot identify project archive \"" + file + "\"; leaving it untouched.", e);
			}
		}
		return archives;
	}

	static void removeDeployedArchive(File archive) {
		try {
			// Consume workspace deployment inputs only, never a Studio/CLI archive elsewhere.
			if (archive.getName().endsWith(".car") && archive.getCanonicalFile().getParentFile()
					.equals(new File(Engine.PROJECTS_PATH).getCanonicalFile())) {
				Files.deleteIfExists(archive.toPath());
				Engine.logDatabaseObjectManager.info("Removed deployed project archive \"" + archive + "\".");
			}
		} catch (IOException e) {
			// A cleanup failure must not report an otherwise successful deployment as failed.
			Engine.logDatabaseObjectManager.warn("Unable to remove deployed project archive \"" + archive + "\".", e);
		}
	}

	/** Holds the date of the last deployment of a project, since its archive is removed once deployed. */
	static final String DEPLOYMENT_FILE = "_private/deployment";

	static void recordDeployment(String projectDirPath) {
		try {
			var file = new File(projectDirPath, DEPLOYMENT_FILE);
			file.getParentFile().mkdirs();
			Files.writeString(file.toPath(), Long.toString(System.currentTimeMillis()));
		} catch (Exception e) {
			// The deployment date is informative: its loss must not fail the deployment.
			Engine.logDatabaseObjectManager.warn("Unable to record the deployment date in \"" + projectDirPath + "\".", e);
		}
	}

	/** @return the date of the last deployment of the project, 0 if it is unknown */
	public static long getDeploymentTime(String projectName, String projectDirPath) {
		try {
			return Long.parseLong(Files.readString(new File(projectDirPath, DEPLOYMENT_FILE).toPath()).trim());
		} catch (Exception e) {
			// Deployed by an earlier version: the archive kept in the workspace gives the date.
			return new File(Engine.projectDir(projectName) + ".car").lastModified();
		}
	}

	public static void deleteDir(File dir) throws IOException {
		if (dir == null) {
			return;
		}
		Engine.logDatabaseObjectManager.trace("Deleting the directory \"" + dir.getAbsolutePath() + "\"");
		if (!dir.exists()) {
			return;
		}
		if (dir.isDirectory()) {
			var deleted = FileUtils.deleteQuietly(dir);
			if (deleted || !dir.exists()) {
				Engine.logDatabaseObjectManager
				.debug("Deleting the file \"" + dir.getAbsolutePath() + "\" by a native command.");
				return;
			}

			var children = dir.listFiles();
			if (children != null) {
				for (var child : children) {
					deleteDir(child);
				}
			}
			if (!dir.delete() && dir.exists()) {
				throw new IOException("Unable to delete the directory \"" + dir.getAbsolutePath() + "\".");
			}
		} else {
			Engine.logDatabaseObjectManager.trace("Deleting the file \"" + dir.getAbsolutePath() + "\"");
			if (!dir.delete() && dir.exists()) {
				throw new IOException("Unable to delete the file \"" + dir.getAbsolutePath() + "\".");
			}
		}
	}

	private File renameForRemoval(File file) throws EngineException {
		if (!file.exists()) {
			throw new EngineException("Unable to rename \"" + file.getAbsolutePath() + "\". It may be locked.");
		}

		var removeFile = nextRemovalFile(file);
		if (!file.renameTo(removeFile)) {
			throw new EngineException("Unable to rename \"" + file.getAbsolutePath() + "\". It may be locked.");
		}
		return removeFile;
	}

	private File nextRemovalFile(File file) {
		var name = file.getName();
		var suffix = "";
		var base = name;
		var i = name.lastIndexOf('.');
		if (i > 0) {
			base = name.substring(0, i);
			suffix = name.substring(i);
		}

		var candidateBase = removePrefix + base;
		var candidate = new File(file.getParentFile(), candidateBase + suffix);
		while (candidate.exists()) {
			candidateBase += "_";
			candidate = new File(file.getParentFile(), candidateBase + suffix);
		}
		return candidate;
	}

	private void resumePendingRemovals() {
		var projectsDir = new File(Engine.PROJECTS_PATH);
		var entries = projectsDir.listFiles((dir, name) -> name.startsWith(removePrefix));
		if (entries == null) {
			return;
		}
		for (var entry : entries) {
			FileUtils.deleteAsync(entry);
		}
	}

	private void makeProjectBackup(String projectName, File projectDir) throws EngineException {
		try {

			if (projectDir.exists()) {
				Calendar calendar = Calendar.getInstance();
				int iMonth = (calendar.get(Calendar.MONTH) + 1);
				int iDay = calendar.get(Calendar.DAY_OF_MONTH);
				String day = (iDay < 10 ? "0" + iDay : iDay + "");
				String month = (iMonth < 10 ? "0" + iMonth : iMonth + "");
				String stamp = calendar.get(Calendar.YEAR) + "-" + month + "-" + day;
				String projectArchiveFilename = Engine.PROJECTS_PATH + "/" + projectName + "_" + stamp + ".zip";

				File file = new File(projectArchiveFilename);
				int i = 1;
				while (file.exists()) {
					projectArchiveFilename = Engine.PROJECTS_PATH + "/" + projectName + "_" + stamp + "_" + i + ".zip";
					file = new File(projectArchiveFilename);
					i++;
				}

				// Creating backup
				ZipUtils.makeZip(projectArchiveFilename, projectDir.getPath(), projectName,
						new HashSet<File>(Arrays.asList(new File(projectDir, "_private"), new File(projectDir, ".git"),
								new File(projectDir, ".svn"))));
			} else {
				Engine.logDatabaseObjectManager
				.warn("Cannot make project archive, the folder '" + projectDir + "' doesn't exist.");
			}
		} catch (Exception e) {
			throw new EngineException("Unable to make backup archive for the project \"" + projectName + "\".", e);
		}
	}

	Project updateProject(File projectFile) throws EngineException {
		return updateProject(projectFile.getAbsolutePath());
	}

	private Project updateProject(String projectFileName) throws EngineException {
		try {
			boolean isArchive = false, needsMigration = false;
			Project project = null;

			Engine.logDatabaseObjectManager
			.trace("DatabaseObjectsManager.updateProject() - projectFileName  :  " + projectFileName);
			File projectFile = new File(projectFileName);
			Engine.logDatabaseObjectManager
			.trace("DatabaseObjectsManager.updateProject() - projectFile.exists()  :  " + projectFile.exists());

			if (projectFile.exists()) {
				if (projectFileName.endsWith(".car")) {
					isArchive = true;
				}

				if (isArchive) {
					// Deploy project (will backup project and perform the
					// migration through import if necessary)
					project = deployProject(projectFileName, needsMigration);
				} else {
					project = importProject(projectFile, false);
				}
			} else {
				// Added by julienda - 10/09/2012
				Engine.logDatabaseObjectManager
				.trace("DatabaseObjectsManager.updateProject() - projectFileName :  " + projectFileName);
				// Get the correct archive file (path)
				String archiveFileProject = ZipUtils.getArchiveName(projectFileName);

				if (archiveFileProject == null) {
					throw new EngineException("File \"" + projectFileName + "\" is missing");
				} else {
					// Call method with the correct archive (path)
					project = updateProject(new File(new File(projectFileName).getParent(), archiveFileProject).getPath());
				}

				Engine.logDatabaseObjectManager
				.trace("DatabaseObjectsManager.updateProject() - archiveFileProject  :  " + archiveFileProject);
			}
			return project;
		} catch (Exception e) {
			throw new EngineException("Unable to update the project from the file \"" + projectFileName + "\".", e);
		}
	}

	/**
	 * Saves a project to its files, in standard YAML once its beans require engine 8.5.0 even if it was read in the
	 * legacy format (CarUtils.ExportFormat.SAVED). On a shared workspace, the other instances reload it
	 * (SharedWorkspaceSyncManager.markProjectReload).
	 */
	public void exportProject(Project project) throws EngineException {
		exportProject(project, true, CarUtils.ExportFormat.SAVED);
	}

	/**
	 * Saves a project in standard YAML, its explicit conversion (CarUtils.convertToStandardYaml). As any save, the
	 * other instances of a shared workspace reload it, in its new format.
	 */
	public void convertProjectToStandardYaml(Project project) throws EngineException {
		exportProject(project, true, CarUtils.ExportFormat.STANDARD);
	}

	/**
	 * @param announce whether the other instances of a shared workspace reload it: not for a migration at its load
	 * @param format the format of its files: the one it was read with for a migration at its load, which is not a save
	 */
	protected void exportProject(Project project, boolean announce, CarUtils.ExportFormat format) throws EngineException {
		String projectName = project.getName();

		// Export project
		String exportedProjectFileName = Engine.projectFile(projectName).getAbsolutePath();
		Engine.logDatabaseObjectManager.info((format == CarUtils.ExportFormat.STANDARD
				? "Converting project \"" + projectName + "\" to standard YAML, saving it to: "
				: "Saving project \"" + projectName + "\" to: ") + exportedProjectFileName);
		var readFormat = project.getYamlFormat();
		var flowEngine = project.getFlowEngine();
		var requestableRevision = flowEngine == null ? null : flowEngine.requestableRevision();
		try {
			CarUtils.exportProject(project, exportedProjectFileName, format);
			project.migrationSaveError = null;
		} catch (EngineException e) {
			project.migrationSaveError = CarUtils.exportErrorMessage(e);
			throw e;
		}
		if (format == CarUtils.ExportFormat.SAVED && readFormat != project.getYamlFormat()) {
			Engine.logDatabaseObjectManager.info("Project \"" + projectName + "\" requires engine " + project.getMinVersion()
					+ ": saved in standard YAML instead of the legacy format it was read with");
		}
		// its descriptor and beans written: the authoring keys walk the project again
		com.twinsoft.convertigo.engine.flow.FlowEngineBridge.projectFilesWritten(project.getDirFile());
		if (flowEngine != null) {
			flowEngine.requestablesSaved(requestableRevision);
		}
		if (exportedProjectFileName.endsWith(".xml")) {
			File yaml = new File(new File(exportedProjectFileName).getParentFile(), "c8oProject.yaml");
			Engine.logDatabaseObjectManager
			.info("Declaring project project \"" + projectName + "\" to: " + yaml.getAbsolutePath());
			getStudioProjects().declareProject(projectName, yaml);
		}
		RestApiManager.getInstance().putUrlMapper(project);
		Engine.logDatabaseObjectManager.info("Project \"" + projectName + "\" saved!");
		try {
			AdminEventBus.publishProjectChanged(projectName, projectName, "project", "project.exported");
		} catch (Exception e) {
			Engine.logDatabaseObjectManager.warn("Unable to publish the project change for \"" + projectName + "\"", e);
		}
		if (announce) {
			SharedWorkspaceSyncManager.markProjectReload(projectName);
		}
	}

	Project deployProject(String projectArchiveFilename, boolean bForce) throws EngineException {
		return deployProject(projectArchiveFilename, null, bForce);
	}

	public Project deployProject(String projectArchiveFilename, String targetProjectName, boolean bForce)
			throws EngineException {
		return deployProject(projectArchiveFilename, targetProjectName, bForce, false);
	}

	private Project deployProject(URL projectUrl, String targetProjectName, boolean bForce, boolean keepOldReferences, boolean newPriorities)
			throws Exception {
		File archive = File.createTempFile("convertigoImportFromHttp", ".car");
		archive.deleteOnExit();
		try {
			HttpUtils.downloadFile(projectUrl.toString(), archive);
			return deployProject(archive.getAbsolutePath(), targetProjectName, bForce, keepOldReferences, newPriorities);
		} finally {
			archive.delete();
		}
	}

	public Project deployProject(String projectArchiveFilename, String targetProjectName, boolean bForce,
			boolean keepOldReferences) throws EngineException {
		return deployProject(projectArchiveFilename, targetProjectName, bForce, keepOldReferences, false);
	}
	
	public Project deployProject(String projectArchiveFilename, String targetProjectName, boolean bForce,
			boolean keepOldReferences, boolean newPriorities) throws EngineException {
		if (projectArchiveFilename.matches("https?://.+")) {
			try {
				return deployProject(new URI(projectArchiveFilename).toURL(), targetProjectName, bForce, keepOldReferences, newPriorities);
			} catch (HttpResponseException e) {
				throw new EngineException(e.getMessage(), e);
			} catch (Exception e) {
				Engine.logDatabaseObjectManager.warn("Failed to load project from '" + projectArchiveFilename
						+ "', try again\nBecause of [" + e.getClass().getSimpleName() + "] " + e.getMessage());
				try {
					return deployProject(new URI(projectArchiveFilename).toURL(), targetProjectName, bForce, keepOldReferences, newPriorities);
				} catch (Exception e2) {
					throw new EngineException("Failed to load project from '" + projectArchiveFilename
							+ "' because of [" + e2.getClass().getSimpleName() + "] " + e2.getMessage(), e2);
				}
			}
		}
		var deployment = installProjectArchive(projectArchiveFilename, targetProjectName, bForce, keepOldReferences, newPriorities);
		if (deployment == null) return null;
		deployment.load();
		return deployment.finish();
	}

	@FunctionalInterface
	private interface ProjectArchiveExtractor {
		void extract(String archive, String directory, String prefix) throws Exception;
	}

	/** Installs a local archive with the normal backup/replacement policy, without loading beans. */
	public ProjectDeployment installProjectArchive(String projectArchiveFilename, String targetProjectName, boolean bForce,
			boolean keepOldReferences, boolean newPriorities) throws EngineException {
		return installProjectArchive(projectArchiveFilename, targetProjectName, bForce, keepOldReferences, newPriorities, ZipUtils::expandZip);
	}

	/** Installs a canonical archive prepared by the bundle reader; extraction failures stop the operation. */
	public ProjectDeployment installPreparedProjectArchive(String filename, String projectName) throws EngineException {
		try {
			com.twinsoft.convertigo.engine.util.ProjectBundlePlan.validateName(projectName);
			var budget = new com.twinsoft.convertigo.engine.util.ProjectBundleZip.Budget(
					com.twinsoft.convertigo.engine.util.ProjectBundleZip.Limits.configured());
			var archive = Path.of(filename);
			var entries = com.twinsoft.convertigo.engine.util.ProjectBundleZip.inspect(archive, budget);
			for (var entry : entries) if (!entry.name().startsWith(projectName + "/")) throw new IOException("The prepared archive contains another project");
			return installProjectArchive(filename, projectName, true, false, false, (file, directory, prefix) ->
					com.twinsoft.convertigo.engine.util.ProjectBundleZip.extractProject(archive, Path.of(directory), entries, budget, projectName));
		} catch (EngineException failure) {
			Throwable cause = failure;
			for (int depth = 0; depth < 20 && cause.getCause() != null; depth++) cause = cause.getCause();
			// The bundle summary needs the project and cause, not local archive or installation paths.
			throw new EngineException("Unable to deploy project \"" + projectName + "\" (" + cause.getClass().getSimpleName() + ").", failure);
		} catch (Exception failure) {
			throw new EngineException("Unable to install the prepared project archive", failure);
		}
	}

	private ProjectDeployment installProjectArchive(String projectArchiveFilename, String targetProjectName, boolean bForce,
			boolean keepOldReferences, boolean newPriorities, ProjectArchiveExtractor extractor) throws EngineException {
		String archiveProjectName, projectDirPath;
		try {
			archiveProjectName = ZipUtils.getProjectName(projectArchiveFilename);
			if (archiveProjectName == null) {
				String message = "Unable to deploy the project from the file \"" + projectArchiveFilename
						+ "\". Inconsistency between the archive and project names.";
				Engine.logDatabaseObjectManager.error(message);
				throw new EngineException(message);
			}

			Engine.logDatabaseObjectManager.trace("Deploying project from \"" + projectArchiveFilename + "\"");
			Engine.logDatabaseObjectManager.trace("- archiveProjectName: " + archiveProjectName);
			Engine.logDatabaseObjectManager.trace("- targetProjectName: " + targetProjectName);

			if (targetProjectName == null && projectArchiveFilename != null) {
				targetProjectName = archiveProjectName;
			}

			// Handle non-normalized project name here (fix ticket #788 : Can
			// not import project 213.car)
			String normalizedProjectName = StringUtils.normalize(targetProjectName);
			if (!targetProjectName.equals(normalizedProjectName)) {
				targetProjectName = "project_" + normalizedProjectName;
			}

			File existingProject = Engine.projectFile(targetProjectName);
			projectDirPath = existingProject.getParent();

			Engine.logDatabaseObjectManager
			.info("Deploying the project \"" + archiveProjectName + "\" to \"" + projectDirPath + "\"");
			try {
				if (existingProject.exists()) {
					if (bForce) {
						// its files are replaced until its import: the runtimes are not prepared from them meanwhile
						com.twinsoft.convertigo.engine.flow.FlowRuntimeWarmup.projectDeploying(targetProjectName);
						// Deleting existing project if any
						deleteProject(targetProjectName, DeleteProjectOption.createBackup,
								DeleteProjectOption.preserveEclipse, DeleteProjectOption.preserveVCS);
					} else {
						Engine.logDatabaseObjectManager
						.info("Project \"" + targetProjectName + "\" has already been deployed.");
						return null;
					}
				}

				var projectDir = new File(projectDirPath);
				if (!projectDir.exists() && !projectDir.mkdirs()) {
					throw new EngineException("Unable to create the project directory \"" + projectDirPath + "\".");
				}
				Engine.logDatabaseObjectManager.debug("Project directory ready: " + projectDirPath);
			} catch (Exception e) {
				throw new EngineException("Unable to create the project directory \"" + projectDirPath + "\".", e);
			}

			// Decompressing Convertigo archive
			Engine.logDatabaseObjectManager.debug("Analyzing the archive entries: " + projectArchiveFilename);
			extractor.extract(projectArchiveFilename, projectDirPath, archiveProjectName);
		} catch (Exception e) {
			if (targetProjectName != null) {
				com.twinsoft.convertigo.engine.flow.FlowRuntimeWarmup.projectDeployed(targetProjectName);
			}
			throw new EngineException("Unable to deploy the project from the file \"" + projectArchiveFilename + "\".",
					e);
		}

		try {
			var projectFile = new File(projectDirPath, "c8oProject.yaml");
			if (!projectFile.exists()) {
				projectFile = new File(projectDirPath, archiveProjectName + ".xml");
			}
			Engine.logDatabaseObjectManager.debug("Deploy project source selected: " + projectFile);
			
			// Rename project and files if necessary
			if (!targetProjectName.equals(archiveProjectName)) {
				projectFile = ProjectUtils.renameProjectFile(projectFile, targetProjectName, keepOldReferences);
				
				// change project priorities if needed
				if (newPriorities) {
					try {
						projectFile = ProjectUtils.changePiorities(projectFile);
						Engine.logDatabaseObjectManager.debug("Successully changed project's priorities.");
					} catch (Exception e) {
						Engine.logDatabaseObjectManager.warn("Could not change project's priorities: "+ e.getMessage());
					}
				}
			}

			return new ProjectDeployment(projectArchiveFilename, targetProjectName, projectDirPath, projectFile);

		} catch (VersionException e) {
			com.twinsoft.convertigo.engine.flow.FlowRuntimeWarmup.projectDeployed(targetProjectName);
			throw e;
		} catch (Exception e) {
			com.twinsoft.convertigo.engine.flow.FlowRuntimeWarmup.projectDeployed(targetProjectName);
			String reason = e.getMessage();
			throw new EngineException("Unable to deploy the project from the file \"" + projectArchiveFilename + "\""
					+ (reason == null || reason.isBlank() ? "." : ": " + reason), e);
		}
	}

	private enum DeploymentState { INSTALLED, LOADING, LOADED, FINISHED, FAILED }

	/** One installation, one complete import and one deployment finalization. */
	public final class ProjectDeployment {
		private final String archiveFilename;
		private final String targetProjectName;
		private final String projectDirPath;
		private final File projectFile;
		private DeploymentState state = DeploymentState.INSTALLED;
		private Project project;

		private ProjectDeployment(String archiveFilename, String targetProjectName, String projectDirPath, File projectFile) {
			this.archiveFilename = archiveFilename;
			this.targetProjectName = targetProjectName;
			this.projectDirPath = projectDirPath;
			this.projectFile = projectFile;
		}

		public String getProjectName() { return targetProjectName; }

		public synchronized Project load() throws EngineException {
			if (state != DeploymentState.INSTALLED) throw new IllegalStateException("This project installation has already been loaded");
			state = DeploymentState.LOADING;
			try {
				var group = ProjectImportGroup.current(DatabaseObjectsManager.this, targetProjectName);
				// A completed group import returns without entering the importer's cleanup.
				if ((group == null || !group.completed(targetProjectName)) && getProjectLoadingData().projectName == null) {
					getProjectLoadingData().projectName = targetProjectName;
				}
				project = importProject(projectFile, true);
				state = DeploymentState.LOADED;
				return project;
			} catch (VersionException failure) {
				state = DeploymentState.FAILED;
				throw failure;
			} catch (Exception failure) {
				state = DeploymentState.FAILED;
				throw failure(failure);
			} finally {
				// Keep preparation suspended between source installation and complete import.
				com.twinsoft.convertigo.engine.flow.FlowRuntimeWarmup.projectDeployed(targetProjectName);
			}
		}

		public synchronized Project finish() throws EngineException {
			if (state != DeploymentState.LOADED) throw new IllegalStateException("This project installation is not ready for finalization");
			try {

				// Rename connector's directory under traces directory if needed
				// (name should be normalized since 4.6)
				File tracesDir = new File(projectDirPath + "/Traces");
				if (tracesDir.isDirectory()) {
					File connectorDir;
					String connectorName;
					File[] files = tracesDir.listFiles();
					for (int i = 0; i < files.length; i++) {
						connectorDir = files[i];
						if (connectorDir.isDirectory()) {
							connectorName = connectorDir.getName();
							if (!StringUtils.isNormalized(connectorName)) {
								if (!connectorDir.renameTo(new File(Engine.PROJECTS_PATH + "/" + targetProjectName
										+ "/Traces/" + StringUtils.normalize(connectorName))))
									Engine.logDatabaseObjectManager.warn("Could not rename \"" + connectorName
											+ "\" directory under \"Traces\" directory.");
							}
						}
					}
				}

				Engine.logDatabaseObjectManager.info("Project \"" + targetProjectName + "\" deployed!");
				if (project != null) {
					recordDeployment(projectDirPath);
					removeDeployedArchive(new File(archiveFilename));
				}
				state = DeploymentState.FINISHED;
				return project;
			} catch (Exception failure) {
				state = DeploymentState.FAILED;
				throw failure(failure);
			}
		}

		public synchronized Project finish(boolean assembleXsl) throws EngineException {
			var result = finish();
			if (assembleXsl && result != null) {
				try { assembleProjectXsl(result.getName()); }
				catch (EngineException failure) { state = DeploymentState.FAILED; throw failure; }
			}
			return result;
		}

		private EngineException failure(Exception cause) {
			String reason = cause.getMessage();
			return new EngineException("Unable to deploy the project from the file \"" + archiveFilename + "\""
					+ (reason == null || reason.isBlank() ? "." : ": " + reason), cause);
		}
	}

	public Project deployProject(String projectArchiveFilename, boolean bForce, boolean bAssembleXsl)
			throws EngineException {
		Project project = deployProject(projectArchiveFilename, bForce);
		String projectName = project.getName();

		if (bAssembleXsl) assembleProjectXsl(projectName);
		return project;
	}

	private void assembleProjectXsl(String projectName) throws EngineException {
		String projectDir = Engine.projectDir(projectName);
		String xmlFilePath = projectDir + "/" + projectName + ".xml";
		try {
			Document document = XMLUtils.loadXml(xmlFilePath);
			Element rootElement = document.getDocumentElement();
			NodeList sheets = rootElement.getElementsByTagName("sheet");

			NodeList properties;
			Element prop;
			String sheetUrl;
			Document xslDom;
			NodeList includes;
			// for each sheet, read file and assemble xsl includes
			for (int i = 0; i < sheets.getLength(); i++) {
				// retrieve sheet url
				properties = ((Element) sheets.item(i)).getElementsByTagName("property");
				prop = (Element) XMLUtils.findNodeByAttributeValue(properties, "name", "url");
				sheetUrl = projectDir + "/"
						+ ((Element) prop.getElementsByTagName("java.lang.String").item(0)).getAttribute("value");
				// read file
				xslDom = XMLUtils.loadXml(sheetUrl);
				if (Engine.logDatabaseObjectManager.isTraceEnabled())
					Engine.logDatabaseObjectManager
					.trace("XSL file read: " + sheetUrl + "\n" + XMLUtils.prettyPrintDOM(xslDom));
				includes = xslDom.getDocumentElement().getElementsByTagName("xsl:include");
				Engine.logDatabaseObjectManager
				.trace(includes.getLength() + " \"xsl:include\" tags in the XSL file");
				// for each include element, include the xsl elemnts
				for (int j = 0; j < includes.getLength(); j++) {
					includeXsl(projectDir, (Element) includes.item(j));
					j--;
					// decrement variable j because includeXsl function
					// removes "includes.item(j)" Node from
					// its parent Node, and so it is also removed from the
					// "includes" NodeList
				}
				// save the xsl dom in the xsl file
				if (Engine.logDatabaseObjectManager.isTraceEnabled())
					Engine.logDatabaseObjectManager.trace(
							"XSL file saved after including include files: \n" + XMLUtils.prettyPrintDOM(xslDom));
				XMLUtils.saveXml(xslDom, sheetUrl);
			}

		} catch (Exception e) {
			deleteProject(projectName);
			throw new EngineException("Unable to assemble the XSL files from project \"" + projectName + "\".", e);
		}
	}

	private void includeXsl(String projectDir, Element includeElem)
			throws ParserConfigurationException, SAXException, IOException {
		Element parentElem = (Element) includeElem.getParentNode();
		Document doc = includeElem.getOwnerDocument();

		String href = includeElem.getAttribute("href");
		String xslFile = href.startsWith("../../xsl/") ? Engine.XSL_PATH + href.substring(href.lastIndexOf("/"))
		: projectDir + "/" + href;
		Document document = XMLUtils.loadXml(xslFile);
		NodeList xslElements = document.getDocumentElement().getChildNodes();
		Node xslElem, importedXslElem;
		for (int i = 0; i < xslElements.getLength(); i++) {
			xslElem = xslElements.item(i);
			if (xslElem.getNodeType() == Node.ELEMENT_NODE && xslElem.getNodeName().equals("xsl:include")) {
				String fileDir = xslFile.substring(0, xslFile.lastIndexOf("/"));
				includeXsl(fileDir, (Element) xslElem);
				// decrement variable i because includeXsl function removes
				// "xslElem" Node from
				// its parent Node and so it is also removed from the
				// "xslElements" NodeList
				i--;
			} else {
				importedXslElem = doc.importNode(xslElem, true);
				parentElem.appendChild(importedXslElem);
			}
		}
		parentElem.removeChild(includeElem);
	}

	static private Map<String, Pair<String, Long>> projectNameCache = new ConcurrentHashMap<>();

	static public String getProjectName(File projectFile) throws EngineException {
		String projectName = null;
		if (projectFile != null) {
			String path = projectFile.getAbsolutePath();
			if (projectFile.exists()) {
				Pair<String, Long> cache;
				long lastModified = projectFile.lastModified();
				if ((cache = projectNameCache.get(path)) != null && cache.getRight() == lastModified) {
					projectName = cache.getLeft();
				} else {
					String filename = projectFile.getName();
					if (filename.equals("c8oProject.yaml")) {
						try {
							if (YamlConverter.getFormat(projectFile) == YamlConverter.Format.STANDARD) {
								projectName = YamlConverter.projectName(YamlConverter.readYaml(projectFile, true));
							}
						} catch (Exception e) { throw new EngineException("Unable to read the project file: " + e.getMessage(), e); }
						if (projectName == null) try (BufferedReader br = new BufferedReader(
								new InputStreamReader(new FileInputStream(projectFile), StandardCharsets.UTF_8))) {
							String line = br.readLine();
							Matcher m = pYamlProjectName.matcher("");
							while (line != null && projectName == null) {
								m.reset(line);
								if (m.matches()) {
									projectName = m.group(1);
									line = br.readLine();
								} else {
									line = null;
								}
							}
						} catch (Exception e) {
							throw new EngineException("Unable to parse the yaml: " + path, e);
						}
					} else if (filename.endsWith(".car") || filename.endsWith(".zip")) {
						try {
							projectName = ZipUtils.getProjectName(path);
						} catch (IOException e) {
						}
					}
					if (projectName == null) {
						Matcher m = pProjectName.matcher(filename);
						if (m.matches()) {
							projectName = m.group(1);
						}
					}
					projectNameCache.put(path, Pair.of(projectName, lastModified));
				}
			} else {
				projectNameCache.remove(path);
			}
		}
		return projectName;
	}

	static public String getProjectVersion(File projectFile) throws EngineException {
		final String[] version = { null };
		if (projectFile.exists()) {
			if (projectFile.getName().equals("c8oProject.yaml")) {
				try {
					if (YamlConverter.getFormat(projectFile) == YamlConverter.Format.STANDARD) {
						return YamlConverter.readYaml(projectFile, true).getDocumentElement().getAttribute("convertigo");
					}
				} catch (Exception e) { throw new EngineException("Unable to read the project file: " + e.getMessage(), e); }
				try (BufferedReader br = new BufferedReader(
						new InputStreamReader(new FileInputStream(projectFile), StandardCharsets.UTF_8))) {
					String line = br.readLine();
					Matcher m = pYamlProjectVersion.matcher("");
					while (line != null && version[0] == null) {
						m.reset(line);
						if (m.matches()) {
							if (m.group(1) != null) {
								version[0] = m.group(2);
							} else {
								line = br.readLine();
							}
						} else {
							line = null;
						}
					}
				} catch (Exception e) {
					throw new EngineException("Unable to parse the yaml: " + projectFile.getAbsolutePath(), e);
				}
			} else if (projectFile.getName().endsWith(".xml")) {
				try {
					XMLUtils.saxParse(projectFile, new DefaultHandler() {

						@Override
						public void startElement(String uri, String localName, String qName, Attributes attributes)
								throws SAXException {
							if ("convertigo".equals(qName)) {
								// since 6.0.6 (fix #2804)
								version[0] = attributes.getValue("beans");
							} else if ("project".equals(qName)) {
								String projectVersion = attributes.getValue("version");
								if (projectVersion != null) {
									// before 6.0.6
									version[0] = projectVersion;
								}
							}
							throw new SAXException("stop");
						}

					});
				} catch (SAXException e) {
					if (!"stop".equals(e.getMessage())) {
						throw new EngineException("Unable to find the project version", e);
					}
				} catch (IOException e) {
					throw new EngineException("Unable to parse the xml: " + projectFile.getAbsolutePath(), e);
				}
			}
		}
		return version[0];
	}

	/**
	 * Replaces the loaded project by the one of a state of it, as the undo of the Studio: its files are not
	 * written, the project is marked changed for a save to write them.
	 * @param projectName the project
	 * @param document the XML of the state, as CarUtils.exportProjectDocument gives it
	 */
	public Project restoreProject(String projectName, Document document) throws EngineException {
		Element rootElement = document.getDocumentElement();
		Element projectElement = (Element) XMLUtils.findChildNode(rootElement, Node.ELEMENT_NODE);
		if (projectElement == null) {
			throw new EngineException("The state of the project " + projectName + " is empty.");
		}
		projectElement.setAttribute("version", rootElement.getAttribute("beans"));
		// the application builder the web Studio initialized, which an engine without the Eclipse Studio
		// neither releases nor initializes with the project: the restored state generates its sources again
		Project previous = getCachedProject(projectName);
		boolean builderInitialized = previous != null && previous.isMobileBuilderInitialized();
		if (builderInitialized && !Engine.isStudioMode()) {
			MobileBuilder.releaseBuilder(previous, true);
		}
		clearCache(projectName);
		ProjectLoadingData[] loadingData = {null};
		Project project = lockAndRun(projectName, (lock) -> {
			projectLoadingDataThreadLocal.remove();
			loadingData[0] = getProjectLoadingData();
			loadingData[0].projectName = projectName;
			Project prj = (Project) importDatabaseObject(projectElement, null);
			prj.undefinedGlobalSymbols = loadingData[0].undefinedGlobalSymbol;
			synchronized (projects) {
				projects.put(prj.getName(), prj);
			}
			return prj;
		});
		if (project == null) {
			throw new EngineException("The state of the project " + projectName + " cannot be loaded.");
		}
		getStudioProjects().projectLoaded(project);
		com.twinsoft.convertigo.engine.tags.TagManager.get().projectOpened(project);
		RestApiManager.getInstance().putUrlMapper(project);
		MobileBuilder.initBuilder(project, builderInitialized);
		if (loadingData[0].afterLoaded != null) {
			for (var run: loadingData[0].afterLoaded) {
				run.run();
			}
		}
		project.hasChanged = true;
		Engine.logDatabaseObjectManager.info("[restoreProject] Restored a state of " + Project.formatNameWithHash(project));
		return project;
	}

	public Project importProject(String importFileName, boolean override) throws EngineException {
		return importProject(new File(importFileName), override);
	}

	public ProjectImportGroup openProjectImportGroup(Set<String> projectNames) {
		return ProjectImportGroup.open(this, projectNames);
	}

	public Project importProject(File file, boolean override) throws EngineException {
		if (ProjectImportGroup.current(this) == null) return importProjectInternal(file, override);
		File descriptor = file;
		if (file.getName().endsWith(".xml") && !file.exists()) descriptor = new File(file.getParentFile(), "c8oProject.yaml");
		var scope = ProjectImportGroup.current(this, getProjectName(descriptor));
		if (scope == null) return importProjectInternal(file, override);
		String name = getProjectName(descriptor);
		return scope.load(name, () -> importProjectInternal(file, override));
	}

	private Project importProjectInternal(File _importFile, boolean override) throws EngineException {
		com.twinsoft.convertigo.engine.flow.FlowProjectLoadBoundary.beforeImport(_importFile, this);
		String filename = _importFile.getName();
		if (filename.endsWith(".xml") && !_importFile.exists()) {
			String oldName = filename;
			_importFile = new File(_importFile.getParentFile(), "c8oProject.yaml");
			Engine.logDatabaseObjectManager
			.info("Trying to load unexisting: " + oldName + "\nLoading instead: " + _importFile);
		}
		File importFile = _importFile;
		// Reject the legacy XML format early (before lockAndRun, which would
		// otherwise swallow the exception and return null) so the caller and the
		// Admin services report the explicit reason instead of a generic error.
		if (!importFile.getName().equals("c8oProject.yaml")
				&& !EnginePropertiesManager.getPropertyAsBoolean(PropertyName.ALLOW_XML_PROJECT_LOADING)) {
			throw new EngineException("Loading projects in the legacy XML format is disabled. "
					+ "Only the YAML project format (c8oProject.yaml) is accepted. "
					+ "To allow the legacy XML format, set the engine property '"
					+ PropertyName.ALLOW_XML_PROJECT_LOADING.getKey() + "' to true.");
		}
		String projectName = getProjectName(importFile);
		if (projectName == null) {
			return null;
		}
		Project project = null;
		ProjectLoadingData[] loadingData = {null};
		try {
			String[] version = {null};
			boolean[] isMigrating = {false};
			boolean[] needExport = {false};
			VersionException[] tooRecent = {null};

			Engine.logDatabaseObjectManager.info("[importProject] Waiting synchronized: " + projectName);
			project = lockAndRun(projectName, (lock) -> {
				Project prj = null;
				Engine.logDatabaseObjectManager.info("[importProject] Enter synchronized: " + projectName);

				if (!lock.checkDone) {
					lock.checkDone = true;
					Engine.theApp.referencedProjectManager.check(importFile, this);
					Engine.logDatabaseObjectManager.info("[importProject] Check for references done: " + projectName);
				}

				if (!override) {
					synchronized (projects) {
						prj = projects.get(projectName);
						if (prj != null) {
							Engine.logDatabaseObjectManager.info("[importProject] Return project from cache: "
									+ Project.formatNameWithHash(prj));
							return prj;
						}
					}
				}

				Document document;
				Engine.logDatabaseObjectManager.info("Importing project from: " + importFile);
				studioProjects.declareProject(projectName, importFile);

				if (importFile.getName().equals("c8oProject.yaml")) {

					Engine.theApp.referencedProjectManager.checkForIonicTemplate(projectName, importFile);

					document = YamlConverter.readYaml(importFile);
					document = BeansDefaultValues.unshrinkProject(document);
				} else {
					if (!EnginePropertiesManager.getPropertyAsBoolean(PropertyName.ALLOW_XML_PROJECT_LOADING)) {
						throw new EngineException("Loading projects in the legacy XML format is disabled. "
								+ "Only the YAML project format (c8oProject.yaml) is accepted. "
								+ "To allow the legacy XML format, set the engine property '"
								+ PropertyName.ALLOW_XML_PROJECT_LOADING.getKey() + "' to true.");
					}
					document = XMLUtils.loadXml(importFile);
				}

				// Performs necessary XML migration
				Element projectNode = performXmlMigration(document);

				Element rootElement = document.getDocumentElement();
				Element projectElement = (Element) XMLUtils.findChildNode(rootElement, Node.ELEMENT_NODE);

				// Retrieve project version
				version[0] = rootElement.getAttribute("beans");
				projectElement.setAttribute("version", version[0]);

				// Retrieve project name
				NodeList properties = projectElement.getElementsByTagName("property");
				Element pName = (Element) XMLUtils.findNodeByAttributeValue(properties, "name", "name");
				String xName = (String) XMLUtils
						.readObjectFromXml((Element) XMLUtils.findChildNode(pName, Node.ELEMENT_NODE));
				if (!projectName.equals(xName)) {
					throw new EngineException("Project name mismatch: " + projectName + " != " + xName);
				}

				needExport[0] = "true".equals(document.getUserData("needExport"));
				isMigrating[0] = "true".equals(document.getUserData("isMigrating"));

				if (isMigrating[0]) {
					Engine.logDatabaseObjectManager.debug("Project '" + projectName + "' needs to be migrated");
					// Delete project's data only (will backup project)
					deleteProject(projectName, true, true);
				}

				projectLoadingDataThreadLocal.remove();
				loadingData[0] = getProjectLoadingData();
				loadingData[0].projectName = projectName;

				// Import will perform necessary beans migration (see deserialization)
				try {
					prj = (Project) importDatabaseObject(projectNode, null);
				} catch (VersionException e) {
					e.setProjectName(projectName);
					e.setProjectPath(importFile.getAbsolutePath());
					tooRecent[0] = e;
					throw e;
				} catch (Exception e) {
					if (document != null) {
						Engine.logDatabaseObjectManager.error("Failed to import project \"" + projectName + "\":\n"
								+ XMLUtils.prettyPrintDOM(document));
					}
					throw e;
				}
				prj.undefinedGlobalSymbols = loadingData[0].undefinedGlobalSymbol;
				ProjectLibraries.projectReloaded(prj);

				synchronized (projects) {
					XSLTUtils.clearProjectCache(prj.getName());
					projects.put(prj.getName(), prj);
				}
				Engine.logDatabaseObjectManager
				.info("[importProject] Put in projects cache: " + Project.formatNameWithHash(prj));
				Engine.logDatabaseObjectManager
				.info("[importProject] Leave synchronized: " + Project.formatNameWithHash(prj));
				return prj;
			});

			// lockAndRun only logs it: a deployment must tell it, a project loaded on demand stays a missing one
			if (override && tooRecent[0] != null) {
				throw tooRecent[0];
			}

			if (project == null || version[0] == null) {
				return project;
			}

			if (this instanceof SystemDatabaseObjectsManager) {
				return project;
			}

			Engine.logDatabaseObjectManager
			.info("[importProject] ProjectLoaded: " + Project.formatNameWithHash(project));
			getStudioProjects().projectLoaded(project);
			// the workspace tags a Studio shows: the shared tags of the project, the default tags of the Studio
			if (Engine.isDesktopStudio() || Engine.isWebStudioAllowed()) {
				com.twinsoft.convertigo.engine.tags.TagManager.get().projectOpened(project);
			}

			Engine.logDatabaseObjectManager
			.info("[importProject] Start initializing: " + Project.formatNameWithHash(project));
			RestApiManager.getInstance().putUrlMapper(project);
			MobileBuilder.initBuilder(project, webStudioBuilders.remove(project.getName()));
			if (loadingData[0].afterLoaded != null) {
				for (var run: loadingData[0].afterLoaded) {
					run.run();
				}
			}
			// Unloading dropped working copies. Notify their consumers only once
			// the replacement project and its referenced runtime are ready.
			com.twinsoft.convertigo.beans.flow.FlowWorkingCopies.projectLoaded(project);
			ApplicationBuilds.projectLoaded(project);
			// loaded again after the start: what was prepared from its files while they were replaced is prepared again
			com.twinsoft.convertigo.engine.flow.FlowEngineBridge.projectLoaded(project);
			// in the background, once the projects of a starting server are loaded: its first requests find it prepared
			com.twinsoft.convertigo.engine.flow.FlowRuntimeWarmup.projectLoaded(project);
			Engine.logDatabaseObjectManager
			.info("[importProject] End initializing: " + Project.formatNameWithHash(project));

			// Creates xsd/wsdl files (Since 4.6.0)
			performWsMigration(version[0], projectName);

			// Performs POST migration
			performPostMigration(version[0], projectName);

			// Export the project (Since 4.6.0)
			if (isMigrating[0] || needExport[0]) {

				// Since 4.6 export project to its xml file
				// Only export project for versions older than 4.0.1
				// TODO: Migration to 4.0.1 (parent bean handles children order
				// (priorities))!!
				if (VersionUtils.compare(version[0], "4.0.1") >= 0) {
					// each instance loading it migrates it the same way: none is told; loading it is not a save, its
					// format stays the one it was read with
					try {
						exportProject(project, false, CarUtils.ExportFormat.KEPT);
					} catch (EngineException e) {
						project.migrationSaveError = CarUtils.exportErrorMessage(e);
						Engine.logDatabaseObjectManager.error("Project \"" + projectName
								+ "\" is loaded, but its migrated version could not be saved", e);
					}
				} else {
					Engine.logDatabaseObjectManager.error("Project \"" + projectName
							+ "\" has been partially migrated. It may not work properly. Please import it trought the Studio and export/upload it again.");
				}
			}

			if (project.undefinedGlobalSymbols) {
				Engine.logDatabaseObjectManager.error("Project \"" + projectName
						+ "\" contains undefined global symbols: " + symbolsGetUndefined(projectName));
			}

			if (Engine.isEngineMode() && !Engine.isCliMode()) {
				File prjDir = project.getDirFile();
				File pDir = new File(Engine.PROJECTS_PATH, projectName);
				if (pDir != prjDir && !pDir.exists()) {
					FileUtils.write(pDir, prjDir.getCanonicalPath(), StandardCharsets.UTF_8);
				}
			}

			Engine.logDatabaseObjectManager.info("Project \"" + projectName + "\" imported!");

			// a Studio shows the project as soon as it is loaded, as the agents of the Assistant create one, not
			// only once it is saved
			if (Engine.isDesktopStudio() || Engine.isWebStudioAllowed()) {
				try {
					AdminEventBus.publishProjectChanged(projectName, projectName, "project", "project.loaded");
				} catch (Exception e) {
					Engine.logDatabaseObjectManager.warn("Unable to publish the loading of \"" + projectName + "\"", e);
				}
			}

			if (!Engine.isCliMode()) {
				Engine.logDatabaseObjectManager
				.debug("Syncing FullSync DesignDocument for the projet loaded from: " + importFile);
				synchronizeFullSyncDocuments(project);
			}

			return project;
		} catch (VersionException e) {
			throw e;
		} catch (Exception e) {
			throw new EngineException("Unable to import the project from \"" + importFile + "\".", e);
		} finally {
			// the afterLoaded runnables hold beans of the project: a pooled thread (http, jobs) must not keep them
			if (loadingData[0] != null) {
				loadingData[0].afterLoaded = null;
				if (projectLoadingDataThreadLocal.get() == loadingData[0]) {
					projectLoadingDataThreadLocal.remove();
				}
			}
		}
	}

	protected void synchronizeFullSyncDocuments(Project project) {
		Engine.execute(() -> CouchDbManager.syncDocument(project));
	}

	private Element performXmlMigration(Document document) throws EngineException {
		try {
			Element rootElement = document.getDocumentElement();

			Element projectNode = (Element) XMLUtils.findChildNode(rootElement, Node.ELEMENT_NODE);

			String version = projectNode.getAttribute("version");
			if ("".equals(version)) {
				version = rootElement.getAttribute("beans");
			}

			// Migration to version m001
			if (VersionUtils.compareMigrationVersion(version, ".m001") < 0) {
				Engine.logDatabaseObjectManager.info("XML project's file migration to m001 schema ...");

				projectNode = Migration001.migrate(document, projectNode);

				if (Engine.logDatabaseObjectManager.isTraceEnabled())
					Engine.logDatabaseObjectManager
					.trace("XML migrated to m001:\n" + (XMLUtils.prettyPrintDOM(document)));

				Engine.logDatabaseObjectManager.info("Project's XML file migrated!");
			}

			// Migration to version 8.0.0 (ngx shared component's events)
			if (VersionUtils.compareProductVersion(version, "8.0.0") <= 0) {
				Engine.logDatabaseObjectManager
				.info("XML project's file migration to 8.0.0 schema (ngx shared component's events)...");

				projectNode = Migration8_0_0.migrate(document, projectNode);

				if (Engine.logDatabaseObjectManager.isTraceEnabled())
					Engine.logDatabaseObjectManager
					.trace("XML migrated to v8.0.0:\n" + (XMLUtils.prettyPrintDOM(document)));

				Engine.logDatabaseObjectManager.info("Project's XML file migrated!");
			}

			return projectNode;
		} catch (Exception e) {
			throw new EngineException("Unable to perform XML migration for project", e);
		}
	}

	private void performPostMigration(String version, String projectName) {
		if (VersionUtils.compare(version, "6.2.0") < 0) {
			try {
				// Project project = getProjectByName(projectName); //recursivity issue since
				// #4780
				Project project = getOriginalProjectByName(projectName, false);
				for (Sequence sequence : project.getSequencesList()) {
					// Modify source's xpath for steps which have a source on a ReadFileStep
					replaceSourceXpath(version, sequence, sequence.getSteps());
				}

			} catch (Exception e) {
				Engine.logDatabaseObjectManager.error(
						"An error occured while performing 6.2.0 migration for project '" + projectName + "'", e);
			}
		}
	}

	private boolean performWsMigration(String version, String projectName) {
		/** Part of 4.6.0 migration : creates and update XSD/WSDL static files **/

		if (VersionUtils.compare(version, "4.6.0") < 0) {
			try {
				// Retrieve a !clone! of project to perform update
				Project project = getProjectByName(projectName);

				for (Connector connector : project.getConnectorsList()) {
					// Retrieve backup wsdlTypes and store Transaction's schema
					for (Transaction transaction : connector.getTransactionsList()) {
						try {
							String xsdTypes = transaction.migrateToXsdTypes();
							transaction.writeSchemaToFile(xsdTypes);
							Engine.logDatabaseObjectManager
							.info("Internal schema stored for \"" + transaction.getName() + "\" transaction");
						} catch (Exception e) {
							Engine.logDatabaseObjectManager.error("An error occured while writing schema to file for \""
									+ transaction.getName() + "\" transaction");
						}
					}
				}

				// Fix sequence's steps sources
				for (Sequence sequence : project.getSequencesList()) {
					try {
						List<Step> steps = sequence.getSteps();

						// Replace source's xpath
						// replace ./xxx by
						// ./transaction/document/xxx or by
						// ./sequence/document/xxx
						replaceSourceXpath(version, sequence, steps);

						Engine.logDatabaseObjectManager
						.info("Step sources updated for sequence \"" + sequence.getName() + "\"");
					} catch (Exception e) {
						Engine.logDatabaseObjectManager
						.error("An error occured while updating step sources for sequence \""
								+ sequence.getName() + "\"");
					}
				}

			} catch (Exception e) {
				Engine.logDatabaseObjectManager
				.error("An error occured while updating project '" + projectName + "' for XSD", e);
				return false;
			}
		}

		return true;
	}

	private void replaceSourceXpath(String version, Sequence sequence, List<Step> stepList) {
		for (Step step : stepList) {
			if (step instanceof IStepSourceContainer) {
				replaceXpath(version, sequence, ((IStepSourceContainer) step).getSourceDefinition());
			} else if (step instanceof XMLGenerateDatesStep) {
				replaceXpath(version, sequence, ((XMLGenerateDatesStep) step).getStartDefinition());
				replaceXpath(version, sequence, ((XMLGenerateDatesStep) step).getStopDefinition());
				replaceXpath(version, sequence, ((XMLGenerateDatesStep) step).getDaysDefinition());
			} else if (step instanceof XMLActionStep) {
				for (int i = 0; i < ((XMLActionStep) step).getSourcesDefinitionSize(); i++) {
					replaceXpath(version, sequence, ((XMLActionStep) step).getSourceDefinition(i));
				}
			}

			// recurse on children steps
			if (step instanceof StepWithExpressions) {
				replaceSourceXpath(version, sequence, ((StepWithExpressions) step).getSteps());
			}
			// recurse on children variables
			else if (step instanceof RequestableStep) {
				for (StepVariable variable : ((RequestableStep) step).getVariables()) {
					replaceXpath(version, sequence, variable.getSourceDefinition());
				}
			}
		}
	}

	private void replaceXpath(String version, Sequence sequence, List<String> definition) {
		if (definition.size() > 0) {
			String xpath = definition.get(1);
			if (xpath.startsWith("./")) {
				Long key = Long.valueOf(definition.get(0));
				Step sourceStep = sequence.loadedSteps.get(key);
				if (sourceStep != null) {
					if (VersionUtils.compare(version, "4.6.0") < 0) {
						if (sourceStep instanceof RequestableStep) {
							String replace = (sourceStep instanceof TransactionStep) ? "transaction" : "sequence";
							xpath = xpath.replaceFirst("./", "./" + replace + "/document/");
							definition.set(1, xpath);
						}
					} else if (VersionUtils.compare(version, "6.2.0") < 0) {
						if (sourceStep instanceof ReadFileStep) {
							xpath = ((ReadFileStep) sourceStep).migrateSourceXpathFor620(xpath);
							definition.set(1, xpath);
						}
					}
				}
			}
		}
	}

	private DatabaseObject importDatabaseObject(Node node, DatabaseObject parentDatabaseObject) throws EngineException {
		try {
			DatabaseObject databaseObject = DatabaseObject.read(node);

			if (parentDatabaseObject != null) {
				parentDatabaseObject.add(databaseObject);
			}

			NodeList childNodes = node.getChildNodes();
			int len = childNodes.getLength();

			Node childNode;
			String childNodeName;

			for (int i = 0; i < len; i++) {
				childNode = childNodes.item(i);

				if (childNode.getNodeType() != Node.ELEMENT_NODE)
					continue;

				childNodeName = childNode.getNodeName();

				if ((!childNodeName.equalsIgnoreCase("property")) && (!childNodeName.equalsIgnoreCase("handlers"))
						&& (!childNodeName.equalsIgnoreCase("wsdltype")) && (!childNodeName.equalsIgnoreCase("docdata"))
						&& (!childNodeName.equalsIgnoreCase("beandata"))) {
					importDatabaseObject(childNode, databaseObject);
				}
			}

			databaseObject.isImporting = false;
			databaseObject.isSubLoaded = true;

			fireDatabaseObjectImported(new DatabaseObjectImportedEvent(databaseObject));
			return databaseObject;
		} catch (VersionException e) {
			throw e;
		} catch (Exception e) {
			if (e instanceof EngineException && ((EngineException) e).getCause() instanceof ClassNotFoundException) {
				Engine.logBeans.error("Maybe a database object doesn't exist anymore, drop it", e);
				return null;
			} else
				throw new EngineException(
						"Unable to import the object from the XML node \"" + node.getNodeName() + "\".", e);
		}
	}

	public void renameProject(Project project, String newName) throws ConvertigoException {
		renameProject(project, newName, false);
	}

	public void renameProject(Project project, String newName, boolean keepOldReferences) throws ConvertigoException {
		String oldName = project.getName();

		if (oldName.equals(newName)) {
			return;
		}
		// the application of the project, served or built by the web Studio, stops before its folder moves
		com.twinsoft.convertigo.engine.admin.services.studio.ngxbuilder.WsBuilder.stop(oldName);
		// Rename dir
		File file = Engine.projectFile(oldName);
		if (!file.exists()) {
			return;
		}

		try (var tagRename = com.twinsoft.convertigo.engine.tags.TagManager.get().beginProjectRename(project)) {
			File oldDir = file.getParentFile();
			File newDir = file.getParentFile();
			boolean renamed = false;
			if (newDir.getName().equals(oldName)) {
				File dir = file.getParentFile();
				newDir = new File(dir.getParentFile(), newName);
				if (!dir.renameTo(newDir)) {
					throw new EngineException("Unable to rename the object path \"" + dir.getAbsolutePath() + "\" to \""
							+ newDir.getAbsolutePath()
							+ "\".\n This directory already exists or is probably locked by another application.");
				}
				renamed = true;
			}

			try {
				Engine.logDatabaseObjectManager.info("Renaming project '" + oldName + "' to '" + newName + "' "
						+ (keepOldReferences ? "with" : "without") + " keepOldReferences");
				clearCache(project);
				if (!renamed) {
					studioProjects.renameProject(oldName, newName);
				}
				project.setName(newName);
				com.twinsoft.convertigo.engine.tags.TagManager.get().renameProject(project, oldName);
				project.hasChanged = true;
				exportProject(project);
				file = new File(newDir, file.getName());
				ProjectUtils.renameProjectFile(file, newName, keepOldReferences);
				FileUtils.deleteQuietly(new File(newDir, ".project"));
				tagRename.commit();
			} catch (Exception e) {
				try { tagRename.close(); } catch (Exception rollback) { e.addSuppressed(rollback); }
				try {
					boolean importing = project.isImporting;
					try { project.isImporting = true; project.setName(oldName); }
					finally { project.isImporting = importing; }
					if (!renamed) studioProjects.renameProject(newName, oldName);
					ProjectUtils.renameProjectFile(new File(newDir, newName + ".xml"), oldName, keepOldReferences);
				} catch (Exception rollback) { e.addSuppressed(rollback); }
				if (renamed && !newDir.renameTo(oldDir)) e.addSuppressed(new IOException("Unable to restore project directory " + oldDir));
				project.hasChanged = true;
				throw new ConvertigoException("Failed to rename to project", e);
			}
		} catch (java.io.IOException e) {
			throw new ConvertigoException("Unable to prepare project tags for rename", e);
		}
	}

	public String getCompiledValue(String value) throws UndefinedSymbolsException {
		if (value.indexOf("${") == -1) {
			// no symbol
			return value;
		}
		Matcher mFindSymbol = pFindSymbol.matcher(value);
		if (mFindSymbol.find(0)) {
			int start = 0;
			StringBuffer newValue = new StringBuffer();
			Set<String> undefinedSymbols = null;
			do {
				newValue.append(value.substring(start, mFindSymbol.start()));

				String name = mFindSymbol.group(1);
				String def = mFindSymbol.group(2);

				String symbolValue = symbolsGetValue(name);

				if (symbolValue == null) {
					if (def != null) {
						symbolValue = def.replace("\\}", "}");
						ProjectLoadingData data = getProjectLoadingData();
						if (data.defaultSymbols != null) {
							data.defaultSymbols.add(Pair.of(name, symbolValue));
						}
					} else {
						if (undefinedSymbols == null) {
							undefinedSymbols = new HashSet<String>();
						}
						undefinedSymbols.add(name);
						symbolValue = "";
					}
				}

				// Handle symbols in this symbol value
				symbolValue = getCompiledValue(symbolValue);

				// Handle environment variables %name%, %name=def%, %name=def\\%%,
				symbolValue = replaceEnvValues(symbolValue);

				newValue.append(symbolValue);

				start = mFindSymbol.end();
			} while (mFindSymbol.find(start));

			newValue.append(value.substring(start));

			if (undefinedSymbols != null) {
				throw new UndefinedSymbolsException(undefinedSymbols, newValue.toString());
			}

			return newValue.toString();
		} else {
			return value;
		}
	}

	private String replaceEnvValues(String symbolValue) {
		Matcher mFindEnv = pFindEnv.matcher(symbolValue);

		// If there is at least an environment variable
		if (mFindEnv.find(0)) {
			int start = 0;
			// The symbol value re-built
			StringBuffer newValue = new StringBuffer();
			do {
				// Append the string between the last occurrence and the next one
				newValue.append(symbolValue.substring(start, mFindEnv.start()));

				// Get the environment variable name and its default value
				String name = mFindEnv.group(1);
				String def = mFindEnv.group(2);

				String envValue = System.getenv(name);

				if (envValue == null) {
					if (def != null) {
						envValue = def.replace("\\%", "%");
					} else {
						// If the environment variable is not defined and there is not default value
						// neither
						Engine.logDatabaseObjectManager.error("The environment variable " + name + " is undefined.");
						envValue = mFindEnv.group(0);
					}
				}

				// Append the value of the environment variable
				newValue.append(envValue);

				start = mFindEnv.end();
			} while (mFindEnv.find(start)); // While there is an environment variable

			// Append the string between the last occurrence and the end
			newValue.append(symbolValue.substring(start));

			return newValue.toString();

		} else {
			return symbolValue;
		}
	}

	public Object getCompiledValue(Object propertyObjectValue) throws UndefinedSymbolsException {
		if (propertyObjectValue instanceof String) {
			return getCompiledValue((String) propertyObjectValue);
		} else {
			Set<String> undefinedSymbols = null;
			if (propertyObjectValue instanceof XMLVector<?>) {

				XMLVector<Object> xmlv = GenericUtils.<XMLVector<Object>>cast(propertyObjectValue);

				for (int i = 0; i < xmlv.size(); i++) {
					Object ob = xmlv.get(i);
					Object compiled;

					try {
						compiled = getCompiledValue(ob);
					} catch (UndefinedSymbolsException e) {
						compiled = e.incompletValue();
						if (undefinedSymbols == null) {
							undefinedSymbols = new HashSet<String>();
						}
						undefinedSymbols.addAll(e.undefinedSymbols());
					}

					if (ob != compiled) { // symbol case
						if (xmlv == propertyObjectValue) {
							propertyObjectValue = xmlv = new XMLVector<Object>(xmlv);
						}
						xmlv.set(i, compiled);
					}
				}
			} else if (propertyObjectValue instanceof SmartType) {
				SmartType smartType = (SmartType) propertyObjectValue;
				if (smartType.isUseExpression()) {
					String expression = smartType.getExpression();
					String compiled;
					try {
						compiled = getCompiledValue(expression);
					} catch (UndefinedSymbolsException e) {
						compiled = (String) e.incompletValue();
						undefinedSymbols = e.undefinedSymbols();
					}
					if (compiled != expression) {
						propertyObjectValue = smartType = smartType.clone();
						smartType.setExpression(compiled);
					}
				}
			}

			if (undefinedSymbols != null) {
				throw new UndefinedSymbolsException(undefinedSymbols, propertyObjectValue);
			}
		}

		return propertyObjectValue;
	}

	protected void symbolsInit() {
		synchronized (symbolsMutex) {
			symbolsProperties = new Properties();
			symbolsGeneration.incrementAndGet();

			if (Engine.isCliMode()) {
				return;
			}

			globalSymbolsFilePath = System.getProperty(Engine.JVM_PROPERTY_GLOBAL_SYMBOLS_FILE_COMPATIBILITY,
					System.getProperty(Engine.JVM_PROPERTY_GLOBAL_SYMBOLS_FILE,
							Engine.CONFIGURATION_PATH + "/global_symbols.properties"));
			Properties prop = new Properties();

			try {
				PropertiesUtils.load(prop, globalSymbolsFilePath);
			} catch (FileNotFoundException e) {
				String msg = "The symbols file specified in JVM argument as \"" + globalSymbolsFilePath
						+ "\" does not exist! Creating a new one...";
				System.out.println(msg);
				if (Engine.logDatabaseObjectManager != null) {
					Engine.logDatabaseObjectManager.warn(msg);
				}

				// Create the global_symbols.properties file into the default workspace
				File globalSymbolsProperties = new File(Engine.CONFIGURATION_PATH + "/global_symbols.properties");
				globalSymbolsFilePath = globalSymbolsProperties.getAbsolutePath();

				try {
					PropertiesUtils.store(prop, globalSymbolsProperties, "global symbols");
					msg = "New global symbols file created: " + globalSymbolsProperties.getAbsolutePath();
					System.out.println(msg);
					if (Engine.logDatabaseObjectManager != null) {
						Engine.logDatabaseObjectManager.warn(msg);
					}
				} catch (Exception e1) {
					Engine.logDatabaseObjectManager.error(
							"Error while creating the global_symbols.properties file; symbols won't be calculated.",
							e1);
					return;
				}
			} catch (IOException e) {
				Engine.logDatabaseObjectManager.error("Error while reading symbols file specified in JVM argument as \""
						+ globalSymbolsFilePath + "\"; symbols won't be calculated.", e);
				return;
			}

			symbolsLoad(prop);

			Engine.logEngine
			.info("Symbols file \"" + globalSymbolsFilePath + "\" loaded! [" + symbolsProperties.size() + "]");
		}
	}

	private void symbolsLoad(Properties map) {
		// Enumeration of the properties
		Enumeration<String> propsEnum = GenericUtils.cast(map.propertyNames());
		while (propsEnum.hasMoreElements()) {
			String propertyName = propsEnum.nextElement();
			try {
				symbolsAdd(propertyName, uncipherSymbol(map, propertyName), false);
			} catch (Exception e) {
				Engine.logEngine.info("Don't add invalid symbol '" + propertyName + "'", e);
			}
		}
		symbolsCheck();
	}

	/** @return the names of the symbols that are not valid, which are not imported */
	public Set<String> symbolsUpdate(Properties map, String importAction) {
		synchronized (symbolsMutex) {
			symbolsReadSharedFile();
			if (importAction == null) {
				importAction = "priority-server";
			}
			File f = new File(globalSymbolsFilePath);

			File oldFile = null;
			if (f.exists()) {
				Date date = new Date();
				DateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd");

				File parentFile = f.getParentFile();
				oldFile = new File(parentFile,
						f.getName().replaceAll(".properties", "_" + dateFormat.format(date) + ".properties"));

				int i = 1;
				while (oldFile.exists()) {
					oldFile = new File(parentFile, f.getName().replaceAll(".properties",
							"_" + dateFormat.format(date) + "_" + i + ".properties"));
					i++;
				}
				try {
					FileUtils.copyFile(f, oldFile);
				} catch (IOException e) {
					Engine.logEngine.error("failed to backup symbols to " + oldFile, e);
				}
			}
			// Remove all symbols & import symbols from file
			if (importAction.equals("clear-import")) {
				return symbolsFileImport(map, false, true);
			}
			// Add symbols from imported file and merge with existing symbols from server
			// (priority to server if same key)
			if (importAction.equals("priority-server")) {
				return symbolsFileImport(map, true, false);
			}
			// Add symbols from imported file and merge with existing symbols from server
			// (priority to import symbols if same key)
			if (importAction.equals("priority-import")) {
				return symbolsFileImport(map, false, false);
			}
			return Set.of();
		}
	}

	static private String uncipherSymbol(Properties props, String name) {
		String value = props.getProperty(name);
		if (value != null && name.endsWith(".secret")) {
			value = Crypto2.decodeFromHexString(value);
		}
		return value;
	}

	private Set<String> symbolsFileImport(Properties map, boolean keepServerSymbols, boolean clear) {
		// Enumeration of the properties
		Enumeration<String> propsEnum = GenericUtils.cast(map.propertyNames());
		Set<String> refused = new TreeSet<>();
		Properties imported = new Properties();
		while (propsEnum.hasMoreElements()) {
			String propertyName = propsEnum.nextElement();
			if (keepServerSymbols && symbolsProperties.containsKey(propertyName)) {
				continue;
			}
			try {
				symbolsValidName(propertyName);
				// a value that cannot be read is null, which is refused
				imported.put(propertyName, uncipherSymbol(map, propertyName));
			} catch (Exception e) {
				Engine.logEngine.info("Don't add invalid symbol '" + propertyName + "'", e);
				refused.add(propertyName);
			}
		}
		if (!imported.isEmpty()) {
			synchronized (symbolsProperties) {
				if (clear) {
					// a refused symbol keeps the value it has on the server
					symbolsProperties.keySet().retainAll(map.keySet());
				}
				symbolsProperties.putAll(imported);
			}
			symbolsUpdated();
		}
		return refused;
	}

	private void symbolsUpdated() {
		synchronized (symbolsMutex) {
			try {
				Properties symbolsToStore = new Properties();
				Enumeration<String> propsEnum = GenericUtils.cast(symbolsProperties.propertyNames());
				while (propsEnum.hasMoreElements()) {
					String name = propsEnum.nextElement();
					symbolsToStore.put(name, symbolsGetValueStore(name));
				}
				if (Engine.logDatabaseObjectManager != null) {
					if (Engine.logDatabaseObjectManager.isTraceEnabled()) {
						Engine.logDatabaseObjectManager.trace("symbolsUpdated: " + symbolsToStore + " [" + symbolsToStore.size() + "] to:"
								+ globalSymbolsFilePath);
					} else {
						Engine.logDatabaseObjectManager.debug("symbolsUpdated: [" + symbolsToStore.size() + "] to:"
								+ globalSymbolsFilePath);
					}
				}
				var content = new ByteArrayOutputStream();
				PropertiesUtils.store(symbolsToStore, content, "global symbols");
				SharedWorkspaceSyncManager.writeConfigurationFile(new File(globalSymbolsFilePath), content.toByteArray());
			} catch (Exception e) {
				Engine.logEngine.error("Failed to store symbols!", e);
			}
			symbolsGeneration.incrementAndGet();
			symbolsCheck();
		}
	}

	public void symbolsCheck() {
		try (var view = com.twinsoft.convertigo.engine.flow.FlowGenericView.open()) {
		for (Project project : new ArrayList<>(projects.values())) {
			ProjectLoadingData data = getProjectLoadingData();
			data.projectName = project.getName();
			data.undefinedGlobalSymbol = false;
			data.defaultSymbols = new TreeSet<>();
			try {
				new WalkHelper() {

					@Override
					protected void walk(DatabaseObject databaseObject) throws Exception {
						databaseObject.updateSymbols();
						super.walk(databaseObject);
					}

				}.init(project);
			} catch (Exception e) {
				Engine.logDatabaseObjectManager
				.error("Failed to update symbols of '" + project.getName() + "' project.", e);
			}
			project.undefinedGlobalSymbols = data.undefinedGlobalSymbol;
			project.defaultSymbols = data.defaultSymbols;
		}
		}
	}

	public String symbolsGetFilePath() {
		return globalSymbolsFilePath;
	}

	public void reloadSymbolsFromFile() throws IOException {
		synchronized (symbolsMutex) {
			symbolsReadFile();
			symbolsCheck();
			Engine.logDatabaseObjectManager.info("Reloaded symbols from \"" + globalSymbolsFilePath + "\" [" + symbolsProperties.size() + "]");
		}
	}

	/**
	 * Replaces the symbols by those of the file. A symbol present before and after stays readable meanwhile. A new
	 * symbols generation starts only if the file brings a change, so that reading it before a local change does not
	 * count twice.
	 */
	private void symbolsReadFile() throws IOException {
		Properties prop = new Properties();
		SharedWorkspaceSyncManager.refreshConfigurationFile(new File(globalSymbolsFilePath));
		try {
			PropertiesUtils.load(prop, globalSymbolsFilePath);
		} catch (FileNotFoundException e) {
			// A file that is there and cannot be opened is not missing: the symbols are kept, rather than dropped
			// and then saved so by the change that follows.
			if (!Files.notExists(Path.of(globalSymbolsFilePath))) {
				throw e;
			}
			Engine.logDatabaseObjectManager.warn("Symbols file '" + globalSymbolsFilePath + "' is missing during shared workspace sync, using an empty symbol set.");
		}

		synchronized (symbolsProperties) {
			Map<Object, Object> previous = new HashMap<>(symbolsProperties);
			symbolsProperties.keySet().retainAll(prop.keySet());
			for (String propertyName : prop.stringPropertyNames()) {
				try {
					symbolsValidName(propertyName);
					symbolsProperties.put(propertyName, uncipherSymbol(prop, propertyName));
				} catch (Exception e) {
					Engine.logEngine.info("Don't add invalid symbol '" + propertyName + "'", e);
				}
			}
			if (!previous.equals(symbolsProperties)) {
				symbolsGeneration.incrementAndGet();
			}
		}
	}

	/**
	 * Before a change: another instance sharing the workspace may have written the file since it was read here, and
	 * writing from memory would drop its changes.
	 */
	private void symbolsReadSharedFile() {
		if (SharedWorkspaceSyncManager.isEnabled()) {
			try {
				symbolsReadFile();
			} catch (IOException e) {
				throw new UncheckedIOException("Unable to read the symbols file before changing it", e);
			}
		}
	}

	public void symbolsCreateUndefined(Set<String> symbolsUndefined) throws Exception {
		if (!symbolsUndefined.isEmpty()) {
			synchronized (symbolsMutex) {
				symbolsReadSharedFile();
				for (String symbolUndefined : symbolsUndefined) {
					if (!symbolsProperties.containsKey(symbolUndefined)) {
						symbolsAdd(symbolUndefined, "", false);
					}
				}
				symbolsUpdated();
			}
		}
	}

	public long getSymbolsGeneration() {
		return symbolsGeneration.get();
	}

	public String symbolsGetValue(String symbolName) {
		return symbolsProperties.getProperty(symbolName);
	}

	public String symbolsGetValueStore(String symbolName) {
		String value = symbolsGetValue(symbolName);
		if (value != null && symbolName.endsWith(".secret")) {
			value = Crypto2.encodeToHexString(value);
		}
		return value;
	}

	public String symbolsGetValueService(String symbolName) {
		String value = symbolsGetValue(symbolName);
		if (value != null && symbolName.endsWith(".secret")) {
			value = "**********";
		}
		return value;
	}

	public Set<String> symbolsGetNames() {
		return Collections.unmodifiableSet(GenericUtils.<Set<String>>cast(symbolsProperties.keySet()));
	}

	private void symbolsValidName(String symbolName) {
		if (symbolName == null || symbolName.isEmpty()) {
			throw new IllegalArgumentException("The symbol name must not be empty");
		} else if (pValidSymbolName.matcher(symbolName).find()) {
			throw new IllegalArgumentException(
					"The symbol name must not contain the following caracters '{', '=', or '}'");
		}
	}

	private void symbolsAdd(String symbolName, String symbolValue, boolean update) {
		symbolsValidName(symbolName);
		synchronized (symbolsProperties) {
			if (symbolsProperties.containsKey(symbolName)) {
				throw new IllegalArgumentException("The symbol name is already defined");
			} else {
				symbolsProperties.put(symbolName, symbolValue);
			}
			if (update) {
				symbolsUpdated();
			}
		}
	}

	public void symbolsAdd(String symbolName, String symbolValue) {
		synchronized (symbolsMutex) {
			symbolsReadSharedFile();
			symbolsAdd(symbolName, symbolValue, true);
		}
	}

	/** @param symbolValue null to keep the value of the symbol */
	public void symbolsEdit(String oldSymbolName, String symbolName, String symbolValue) {
		symbolsValidName(symbolName);
		synchronized (symbolsMutex) {
			symbolsReadSharedFile();
			synchronized (symbolsProperties) {
				if (!symbolName.equals(oldSymbolName) && symbolsProperties.containsKey(symbolName)) {
					throw new IllegalArgumentException("The symbol name is already defined");
				}
				if (symbolValue == null) {
					symbolValue = symbolsGetValue(oldSymbolName);
					// a masked value does not follow a name that would show it
					if (symbolValue == null || oldSymbolName.endsWith(".secret") && !symbolName.endsWith(".secret")) {
						throw new IllegalArgumentException("The symbol value is missing");
					}
				}
				symbolsProperties.remove(oldSymbolName);
				symbolsProperties.put(symbolName, symbolValue);
			}
			symbolsUpdated();
		}
	}

	public void symbolsDelete(String symbolName) {
		synchronized (symbolsMutex) {
			symbolsReadSharedFile();
			synchronized (symbolsProperties) {
				symbolsProperties.remove(symbolName);
			}
			symbolsUpdated();
		}
	}

	public void symbolsDeleteAll() {
		synchronized (symbolsMutex) {
			synchronized (symbolsProperties) {
				symbolsProperties.clear();
			}
			symbolsUpdated();
		}
	}

	public boolean symbolsProjectCheckUndefined(String projectName) throws Exception {
		final Project project = getOriginalProjectByName(projectName, false);
		if (project == null) {
			return false;
		}
		if (project.undefinedGlobalSymbols) {
			project.undefinedGlobalSymbols = false;
			new WalkHelper() {

				@Override
				protected void walk(DatabaseObject databaseObject) throws Exception {
					if (databaseObject.isSymbolError()) {
						project.undefinedGlobalSymbols = true;
					} else {
						super.walk(databaseObject);
					}
				}

			}.init(project);
		}
		return project.undefinedGlobalSymbols;
	}

	public Set<String> symbolsGetUndefined(String projectName) throws Exception {
		Project project = getOriginalProjectByName(projectName, false);
		final Set<String> allUndefinedSymbols = new HashSet<String>();

		if (project.undefinedGlobalSymbols) {
			new WalkHelper() {

				@Override
				protected void walk(DatabaseObject databaseObject) throws Exception {
					if (databaseObject.isSymbolError()) {
						for (Set<String> undefinedSymbols : databaseObject.getSymbolsErrors().values()) {
							allUndefinedSymbols.addAll(undefinedSymbols);
						}
					}
					super.walk(databaseObject);
				}

			}.init(project);
		}

		return Collections.unmodifiableSet(allUndefinedSymbols);
	}

	public void symbolsCreateUndefined(String projectName) throws Exception {
		Set<String> undefinedSymbols = symbolsGetUndefined(projectName);
		symbolsCreateUndefined(undefinedSymbols);
		Engine.logDatabaseObjectManager.info("The undefined global symbols for the project \"" + projectName
				+ "\" are declared: " + undefinedSymbols);
	}

	public Set<String> symbolsSetCheckUndefined(Set<String> value) {
		for (String name : value) {
			if (symbolsProperties.containsKey(name)) {
				value = new HashSet<String>(value);
				value.removeAll(symbolsProperties.keySet());
				return Collections.unmodifiableSet(value);
			}
		}
		return value;
	}

	public void fullsyncUpdate() {
		for (Project project : projects.values()) {
			CouchDbManager.syncDocument(project);
		}
	}

	private boolean canOpenProject(String projectName) {
		return getStudioProjects().canOpen(projectName);
	}

	public DatabaseObject getDatabaseObjectByQName(String qname) throws Exception {
		qname = qname.replaceFirst("\\.\\w+?:$", "");
		String[] name = qname.split("\\.");
		String project = name[0];
		DatabaseObject dbo = getOriginalProjectByName(project);
		for (int i = 1; i < name.length && dbo != null; i++) {
			dbo = dbo.getDatabaseObjectChild(name[i]);
		}
		return dbo;
	}

	public StudioProjects getStudioProjects() {
		return studioProjects;
	}

	/** The lock of a project could not be taken in time: the operation did not happen. */
	public static class ProjectLockTimeoutException extends RuntimeException {
		private static final long serialVersionUID = 1L;

		ProjectLockTimeoutException(String projectName) {
			super("The project \"" + projectName + "\" stayed locked by another operation (loading, reloading or clearing"
					+ " its cache): this operation did not happen, try again");
		}
	}

	private <T> T lockAndRun(String projectName, Function<Lock, T> function) {
		var lock = importLocks.computeIfAbsent(projectName, k -> new Lock());
		T ret = null;
		var locked = false;
		var threadLocks = acquiredLocks.get();
		if (threadLocks.contains(lock)) {
			return null;
		}
		var interrupted = false;
		// an operation that holds no other project lock (a reload, a load asked by a request): when the lock of its
		// project cannot be taken, it gets an error; a nested one keeps getting null, which breaks lock cycles
		var topLevel = threadLocks.isEmpty();
		try {
			for (var i = 0; i < 10 && !locked; i++) {
				if (locked = lock.lock.tryLock(lockWait.nextInt(3, 10), TimeUnit.SECONDS)) {
					Engine.logDatabaseObjectManager
					.debug("[lockAndRun] Get lock for: " + projectName + " [" + i + "]");
					threadLocks.add(lock);
					ret = function.apply(lock);
				} else {
					boolean allLocked = false;
					for (var j = 0; j < 20 && !allLocked; j++) {
						Engine.logDatabaseObjectManager
						.info("[lockAndRun] Failed to lock " + projectName + ", releasing locks for up to 5 secs [" + (j + 1) + "]");
						for (var l : threadLocks) {
							try {
								l.lock.unlock();
							} catch (Exception e) {}
						}
						// until the lock of projectName and the released locks are free, 5 secs at most
						for (var k = 0; k < 50 && (lock.lock.isLocked() || threadLocks.stream().anyMatch(l -> l.lock.isLocked())); k++) {
							Thread.sleep(100);
						}
						allLocked = true;
						for (var l : threadLocks) {
							try {
								allLocked &= l.lock.tryLock();
							} catch (Exception e) {}
						}
					}
				}
			}
		} catch (InterruptedException e) {
			interrupted = true;
			Engine.logDatabaseObjectManager
			.debug("[lockAndRun] InterruptedException occurs for project: " + projectName, e);
		} catch (Exception e) {
			Engine.logDatabaseObjectManager
			.warn("[lockAndRun] Exception occurs for project: " + projectName, e);
		} finally {
			threadLocks.remove(lock);
			if (locked) {
				Engine.logDatabaseObjectManager
				.debug("[lockAndRun] Release lock for: " + projectName);
				lock.lock.unlock();
			} else {
				Engine.logDatabaseObjectManager
				.warn("[lockAndRun] Failed to lock project: " + projectName);
			}
		}
		// the lock was never taken: the caller must know that nothing happened, rather than get null as "nothing to do"
		if (!locked && !interrupted && topLevel) {
			throw new ProjectLockTimeoutException(projectName);
		}
		return ret;
	}
}
