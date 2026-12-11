/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.Hashtable;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.commons.codec.digest.DigestUtils;
import org.apache.log4j.AppenderSkeleton;
import org.apache.log4j.Level;
import org.apache.log4j.Logger;
import org.apache.log4j.spi.LoggingEvent;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Document;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.MigrationManager;
import com.twinsoft.convertigo.engine.SchemaManager;
import com.twinsoft.convertigo.engine.cache.CacheEntry;
import com.twinsoft.convertigo.engine.cache.CacheManager;
import com.twinsoft.convertigo.engine.requesters.Requester;
import com.twinsoft.convertigo.engine.util.PropertiesUtils;
import com.twinsoft.convertigo.engine.util.SharedFileUtils;
import com.twinsoft.tas.KeyManager;

/**
 * Another instance sharing the workspace changes a configuration file and writes the change marker, but the storage
 * shows the file here only later: missing at first, or with its previous content. The change is applied once the
 * announced version is read, or after a delay if this version never comes, never frozen on the missing or previous
 * state.
 */
public class SharedWorkspaceDelayedFilesTest {
	private static final String OTHER_INSTANCE = "other-instance";

	private Path workspace;
	private Path hidden;
	private String previousUserWorkspacePath;
	private String previousConfigurationPath;
	private String previousProjectsPath;
	private Engine previousEngine;
	private AuthenticatedSessionManager previousAuthenticatedSessionManager;
	private Logger previousEngineLogger;
	private Logger previousAdminLogger;
	private Logger previousDatabaseObjectManagerLogger;
	private Hashtable<Object, Object> previousKeys;
	private boolean previousJobsAdded;
	private SharedWorkspaceSyncManager syncManager;

	@Before
	public void setUp() throws Exception {
		previousUserWorkspacePath = Engine.USER_WORKSPACE_PATH;
		previousConfigurationPath = Engine.CONFIGURATION_PATH;
		previousProjectsPath = Engine.PROJECTS_PATH;
		previousEngine = Engine.theApp;
		previousAuthenticatedSessionManager = Engine.authenticatedSessionManager;
		previousEngineLogger = Engine.logEngine;
		previousAdminLogger = Engine.logAdmin;
		previousDatabaseObjectManagerLogger = Engine.logDatabaseObjectManager;
		previousKeys = KeyManager.keys;

		workspace = Files.createTempDirectory("convertigo-shared-delayed-test-");
		hidden = Files.createDirectories(workspace.resolve("not-yet-visible"));
		Engine.USER_WORKSPACE_PATH = workspace.toString();
		Engine.CONFIGURATION_PATH = Files.createDirectories(workspace.resolve("configuration")).toString();
		Engine.PROJECTS_PATH = Files.createDirectories(workspace.resolve("projects")).toString();
		Engine.logEngine = Engine.logAdmin = Engine.logDatabaseObjectManager = Logger.getLogger("shared-workspace-test");

		Files.writeString(workspace.resolve("configuration/engine.properties"),
				PropertyName.SESSION_SHARED_WORKSPACE_SYNC_ENABLED.getKey() + "=true\n");
		EnginePropertiesManager.unload();
		EnginePropertiesManager.loadProperties(false);
		Engine.theApp = new Engine();
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager();
		Engine.theApp.databaseObjectsManager.init();
		Engine.authenticatedSessionManager = new AuthenticatedSessionManager();
		// as in a started engine whose projects are loaded: a project is then loaded at once, without waiting for
		// the loading of the engine start
		previousJobsAdded = jobsAdded(true);
		syncManager = new SharedWorkspaceSyncManager();
	}

	private static boolean jobsAdded(boolean value) throws Exception {
		var field = MigrationManager.class.getDeclaredField("jobsAdded");
		field.setAccessible(true);
		var previous = field.getBoolean(null);
		field.setBoolean(null, value);
		return previous;
	}

	@After
	public void tearDown() throws Exception {
		Engine.logEngine.removeAllAppenders();
		Engine.logEngine.setLevel(null);
		EnginePropertiesManager.unload();
		Engine.USER_WORKSPACE_PATH = previousUserWorkspacePath;
		Engine.CONFIGURATION_PATH = previousConfigurationPath;
		Engine.PROJECTS_PATH = previousProjectsPath;
		Engine.theApp = previousEngine;
		Engine.authenticatedSessionManager = previousAuthenticatedSessionManager;
		Engine.logEngine = previousEngineLogger;
		Engine.logAdmin = previousAdminLogger;
		Engine.logDatabaseObjectManager = previousDatabaseObjectManagerLogger;
		KeyManager.keys = previousKeys;
		jobsAdded(previousJobsAdded);
		try (var paths = Files.walk(workspace)) {
			for (var path : paths.sorted(Comparator.reverseOrder()).toList()) {
				Files.deleteIfExists(path);
			}
		}
	}

	@Test
	public void userAddedOnAnotherInstanceIsAcceptedOnceItsFileIsVisible() throws Exception {
		var here = Engine.authenticatedSessionManager;
		assertEquals(Set.of(), here.getUsers());

		// the other instance creates the users file, which this instance does not see yet
		var usersFile = usersFile();
		new AuthenticatedSessionManager().setUser("u1", "Passw0rd1", Set.of(Role.WEB_ADMIN));
		writeMarker("roles.marker", "roles", null, SharedFileUtils.sha256(usersFile.toString()));
		hide(usersFile);

		syncManager.pollMarkers();
		assertEquals(Set.of(), here.getUsers());

		show(usersFile);
		syncManager.pollMarkers();
		assertEquals(Set.of("u1"), here.getUsers());
	}

	@Test
	public void markerWaitingForItsFileDoesNotHoldThePoll() throws Exception {
		new AuthenticatedSessionManager().setUser("u1", "Passw0rd1", Set.of(Role.WEB_ADMIN));
		writeMarker("roles.marker", "roles", null, DigestUtils.sha256Hex("announced version"));
		writeMarker("symbols.marker", "symbols", null, DigestUtils.sha256Hex("announced version"));

		var start = System.nanoTime();
		syncManager.pollMarkers();
		var elapsed = (System.nanoTime() - start) / 1000000L;
		assertTrue("checked without waiting (" + elapsed + " ms)", elapsed < 1000L);
	}

	@Test
	public void announcedVersionNeverReadIsAppliedAfterTheDelay() throws Exception {
		syncManager.announcedVersionTimeout = 300L;
		var here = Engine.authenticatedSessionManager;
		assertEquals(Set.of(), here.getUsers());

		// the users file is written again before this instance reads the announced version
		new AuthenticatedSessionManager().setUser("u1", "Passw0rd1", Set.of(Role.WEB_ADMIN));
		writeMarker("roles.marker", "roles", null, DigestUtils.sha256Hex("version written then replaced"));

		var logs = captureLogs();
		syncManager.pollMarkers();
		assertEquals(Set.of(), here.getUsers());
		assertEquals(logs.toString(), 0, count(logs, "without the announced version"));

		Thread.sleep(400L);
		syncManager.pollMarkers();
		assertEquals(Set.of("u1"), here.getUsers());
		assertEquals(logs.toString(), 1, count(logs, "without the announced version"));

		syncManager.pollMarkers();
		assertEquals(logs.toString(), 1, count(logs, "without the announced version"));
	}

	@Test
	public void changeFailingWithoutTheAnnouncedVersionIsNotRetriedAtEachPoll() throws Exception {
		syncManager.announcedVersionTimeout = 300L;
		Engine.theApp.schemaManager = new SchemaManager();
		// the project file never comes
		writeMarker("projects/R.marker", "project", "R", DigestUtils.sha256Hex("never written"));

		var logs = captureLogs();
		syncManager.pollMarkers();
		assertEquals(logs.toString(), 0, count(logs, "Shared workspace sync failed for"));

		Thread.sleep(400L);
		syncManager.pollMarkers();
		assertEquals(logs.toString(), 1, count(logs, "Shared workspace sync failed for"));
		assertEquals(logs.toString(), 1, count(logs, "not retried before its next marker"));
		assertEquals(logs.toString(), 0, count(logs, "applied"));

		syncManager.pollMarkers();
		assertEquals(logs.toString(), 1, count(logs, "Shared workspace sync failed for"));
	}

	@Test
	public void markersOfTwoInstancesInARowAreBothApplied() throws Exception {
		var here = Engine.authenticatedSessionManager;
		assertEquals(Set.of(), here.getUsers());
		var usersFile = usersFile();

		new AuthenticatedSessionManager().setUser("u1", "Passw0rd1", Set.of(Role.WEB_ADMIN));
		writeMarker("roles.marker", "roles", null, null, "instance-a", SharedFileUtils.sha256(usersFile.toString()));
		syncManager.pollMarkers();
		assertEquals(Set.of("u1"), here.getUsers());

		// a second instance adds another user, this instance still reads the version of the first one
		var previous = Files.readAllBytes(usersFile);
		new AuthenticatedSessionManager().setUser("u2", "Passw0rd2", Set.of(Role.WEB_ADMIN));
		var announced = Files.readAllBytes(usersFile);
		writeMarker("roles.marker", "roles", null, null, "instance-b", SharedFileUtils.sha256(usersFile.toString()));
		Files.write(usersFile, previous);

		syncManager.pollMarkers();
		assertEquals(Set.of("u1"), here.getUsers());

		Files.write(usersFile, announced);
		syncManager.pollMarkers();
		assertEquals(Set.of("u1", "u2"), here.getUsers());
	}

	@Test
	public void deletedProjectAndClearedCacheAreAppliedAtOnce() throws Exception {
		Engine.theApp.schemaManager = new SchemaManager();
		var cleared = new AtomicInteger();
		Engine.theApp.cacheManager = new TestCacheManager(cleared);

		// as written by the instance that makes the change: no file announced, no SHA-256
		SharedWorkspaceSyncManager.markProjectDelete("P");
		SharedWorkspaceSyncManager.markCacheCleared();
		for (var name : new String[] { "projects/P.marker", "cache-clear.marker" }) {
			var marker = PropertiesUtils.load(new File(Engine.CONFIGURATION_PATH, "cluster-sync/" + name));
			assertNull(name, marker.getProperty("sha256"));
		}

		writeMarker("projects/P.marker", "project", "P", "delete", OTHER_INSTANCE, null);
		writeMarker("cache-clear.marker", "cache-clear", null, null);
		var logs = captureLogs();
		syncManager.pollMarkers();
		assertEquals(logs.toString(), 1, count(logs, "unloaded deleted project \"P\""));
		assertEquals(1, cleared.get());
	}

	@Test
	public void keysAreReloadedOnceTheAnnouncedVersionIsRead() throws Exception {
		KeyManager.keys = new Hashtable<>();
		var keysFile = Path.of(EnginePropertiesManager.getProperty(PropertyName.CARIOCA_URL), "Java", "keys.txt");
		Files.createDirectories(keysFile.getParent());
		Files.writeString(keysFile, "# previous version\n");
		writeMarker("keys.marker", "keys", null, DigestUtils.sha256Hex("# announced version\n"));

		var logs = captureLogs();
		syncManager.pollMarkers();
		assertEquals(logs.toString(), 0, count(logs, "reloaded keys"));

		Files.writeString(keysFile, "# announced version\n");
		syncManager.pollMarkers();
		assertEquals(logs.toString(), 1, count(logs, "reloaded keys"));
	}

	@Test
	public void configurationFileIsNotLookedForWhenTheSyncIsDisabled() throws Exception {
		var lookups = new AtomicInteger();
		var file = new File(Engine.CONFIGURATION_PATH, "user_roles.db") {
			private static final long serialVersionUID = 1L;

			@Override
			public String getPath() {
				lookups.incrementAndGet();
				return super.getPath();
			}
		};

		EnginePropertiesManager.setProperty(PropertyName.SESSION_SHARED_WORKSPACE_SYNC_ENABLED, "false");
		SharedWorkspaceSyncManager.refreshConfigurationFile(file);
		assertEquals(0, lookups.get());

		EnginePropertiesManager.setProperty(PropertyName.SESSION_SHARED_WORKSPACE_SYNC_ENABLED, "true");
		SharedWorkspaceSyncManager.refreshConfigurationFile(file);
		assertTrue(lookups.get() > 0);
	}

	@Test
	public void newProjectInADirectoryStillMissingIsReloadedOnceVisible() throws Exception {
		Engine.theApp.schemaManager = new SchemaManager();
		var directory = Path.of(Engine.PROJECTS_PATH, "Q");
		Files.writeString(Files.createDirectories(directory).resolve("c8oProject.yaml"), "new project");
		writeMarker("projects/Q.marker", "project", "Q", DigestUtils.sha256Hex("new project"));
		hide(directory);

		var logs = captureLogs();
		syncManager.pollMarkers();
		assertEquals(logs.toString(), 1, count(logs, "c8oProject.yaml missing"));
		assertEquals(logs.toString(), 0, count(logs, "Shared workspace sync failed for"));

		// the project is read now (and fails to load here, the content not being a project)
		show(directory);
		syncManager.pollMarkers();
		assertEquals(logs.toString(), 1, count(logs, "Shared workspace sync failed for"));
	}

	@Test
	public void symbolsShownWithTheirPreviousContentAreReloadedOnceUpToDate() throws Exception {
		var manager = Engine.theApp.databaseObjectsManager;
		var symbolsFile = Path.of(manager.symbolsGetFilePath());
		Files.writeString(symbolsFile, "s1=v1\n");
		manager.reloadSymbolsFromFile();
		var generation = manager.getSymbolsGeneration();

		// the other instance writes a new version, this instance still reads the previous one
		var previous = Files.readString(symbolsFile);
		Files.writeString(symbolsFile, "s1=v1\ns2=v2\n");
		writeMarker("symbols.marker", "symbols", null, SharedFileUtils.sha256(symbolsFile.toString()));
		Files.writeString(symbolsFile, previous);

		syncManager.pollMarkers();
		assertNull(manager.symbolsGetValue("s2"));
		assertEquals(generation, manager.getSymbolsGeneration());

		Files.writeString(symbolsFile, "s1=v1\ns2=v2\n");
		syncManager.pollMarkers();
		assertEquals("v2", manager.symbolsGetValue("s2"));

		// what was compiled from the previous symbols is no longer used, and reading the same file again changes nothing
		assertTrue(manager.getSymbolsGeneration() > generation);
		generation = manager.getSymbolsGeneration();
		manager.reloadSymbolsFromFile();
		assertEquals(generation, manager.getSymbolsGeneration());
	}

	@Test
	public void projectShownWithItsPreviousVersionIsNotReloadedBeforeTheAnnouncedOne() throws Exception {
		Engine.theApp.schemaManager = new SchemaManager();
		var yaml = Files.createDirectories(Path.of(Engine.PROJECTS_PATH, "P")).resolve("c8oProject.yaml");
		Files.writeString(yaml, "previous version");
		writeMarker("projects/P.marker", "project", "P", DigestUtils.sha256Hex("announced version"));

		var logs = captureLogs();
		syncManager.pollMarkers();
		assertTrue(logs.toString(), logs.stream().anyMatch(log -> log.contains("c8oProject.yaml not as expected")));
		assertFalse(logs.toString(), logs.stream().anyMatch(log -> log.contains("Shared workspace sync failed for")));

		// the announced version is read: the reload is done now (and fails here, the content not being a project)
		Files.writeString(yaml, "announced version");
		logs.clear();
		syncManager.pollMarkers();
		assertTrue(logs.toString(), logs.stream().anyMatch(log -> log.contains("Shared workspace sync failed for")));
	}

	@Test
	public void markerOfAPreviousVersionIsAppliedAtOnce() throws Exception {
		var here = Engine.authenticatedSessionManager;
		assertEquals(Set.of(), here.getUsers());

		new AuthenticatedSessionManager().setUser("u1", "Passw0rd1", Set.of(Role.WEB_ADMIN));
		writeMarker("roles.marker", "roles", null, null);

		var start = System.currentTimeMillis();
		syncManager.pollMarkers();
		assertEquals(Set.of("u1"), here.getUsers());
		var elapsed = System.currentTimeMillis() - start;
		assertTrue("applied without waiting (" + elapsed + " ms)", elapsed < SharedFileUtils.DEFAULT_TIMEOUT);
	}

	@Test
	public void markerRecordsTheVersionOfTheAnnouncedFile() throws Exception {
		new AuthenticatedSessionManager().setUser("u1", "Passw0rd1", Set.of(Role.WEB_ADMIN));
		SharedWorkspaceSyncManager.markRolesChanged();
		var marker = PropertiesUtils.load(new File(Engine.CONFIGURATION_PATH, "cluster-sync/roles.marker"));
		assertEquals(SharedFileUtils.sha256(usersFile().toString()), marker.getProperty("sha256"));

		// all the users or symbols deleted: an empty file is written, and announced as well
		Engine.authenticatedSessionManager.deleteUsers();
		SharedWorkspaceSyncManager.markRolesChanged();
		marker = PropertiesUtils.load(new File(Engine.CONFIGURATION_PATH, "cluster-sync/roles.marker"));
		assertNotNull(marker.getProperty("sha256"));
		assertEquals(SharedFileUtils.sha256(usersFile().toString()), marker.getProperty("sha256"));

		Engine.theApp.databaseObjectsManager.symbolsDeleteAll();
		SharedWorkspaceSyncManager.markSymbolsChanged();
		marker = PropertiesUtils.load(new File(Engine.CONFIGURATION_PATH, "cluster-sync/symbols.marker"));
		assertNotNull(marker.getProperty("sha256"));
		assertEquals(SharedFileUtils.sha256(Engine.theApp.databaseObjectsManager.symbolsGetFilePath()), marker.getProperty("sha256"));
	}

	private static List<String> captureLogs() {
		var logs = new CopyOnWriteArrayList<String>();
		Engine.logEngine.setLevel(Level.ALL);
		Engine.logEngine.addAppender(new AppenderSkeleton() {
			@Override
			protected void append(LoggingEvent event) {
				logs.add(String.valueOf(event.getMessage()));
			}

			@Override
			public boolean requiresLayout() {
				return false;
			}

			@Override
			public void close() {
			}
		});
		return logs;
	}

	private static int count(List<String> logs, String text) {
		return (int) logs.stream().filter(log -> log.contains(text)).count();
	}

	private static Path usersFile() {
		return Path.of(Engine.CONFIGURATION_PATH, "user_roles.db");
	}

	/** The file or directory is not visible here yet: kept aside, as the storage of this instance does. */
	private void hide(Path file) throws Exception {
		Files.move(file, hidden.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
	}

	private void show(Path file) throws Exception {
		Files.move(hidden.resolve(file.getFileName()), file, StandardCopyOption.REPLACE_EXISTING);
	}

	private static void writeMarker(String name, String kind, String target, String sha256) throws Exception {
		writeMarker(name, kind, target, null, OTHER_INSTANCE, sha256);
	}

	private static void writeMarker(String name, String kind, String target, String operation, String instanceId, String sha256) throws Exception {
		var properties = new Properties();
		properties.setProperty("eventId", UUID.randomUUID().toString());
		properties.setProperty("updatedAt", Long.toString(System.currentTimeMillis()));
		properties.setProperty("instanceId", instanceId);
		properties.setProperty("kind", kind);
		if (target != null) {
			properties.setProperty("target", target);
		}
		if (operation != null) {
			properties.setProperty("operation", operation);
		}
		if (sha256 != null) {
			properties.setProperty("sha256", sha256);
		}
		var file = new File(Engine.CONFIGURATION_PATH, "cluster-sync/" + name);
		file.getParentFile().mkdirs();
		PropertiesUtils.store(properties, file);
	}

	private static class TestCacheManager extends CacheManager {
		private final AtomicInteger cleared;

		private TestCacheManager(AtomicInteger cleared) {
			this.cleared = cleared;
		}

		@Override
		public void updateCacheEntry(CacheEntry cacheEntry) {
		}

		@Override
		protected CacheEntry getCacheEntry(String requestString) {
			return null;
		}

		@Override
		protected CacheEntry storeResponse(Document response, String requestString, long expiryDate) {
			return null;
		}

		@Override
		protected Document getStoredResponse(Requester requester, CacheEntry cacheEntry) {
			return null;
		}

		@Override
		protected void removeStoredResponse(CacheEntry cacheEntry) {
		}

		@Override
		protected void removeExpiredCacheEntries(long time) {
			cleared.incrementAndGet();
		}

		@Override
		protected void checkRepository() {
		}
	}
}
