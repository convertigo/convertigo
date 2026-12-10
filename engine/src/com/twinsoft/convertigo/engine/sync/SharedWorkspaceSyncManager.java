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

package com.twinsoft.convertigo.engine.sync;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import com.twinsoft.api.Session;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.AbstractRunnableManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.cache.CacheManager;
import com.twinsoft.convertigo.engine.flow.FlowEngineBridge;
import com.twinsoft.convertigo.engine.util.FileUtils;
import com.twinsoft.convertigo.engine.util.GenericUtils;
import com.twinsoft.convertigo.engine.util.InstanceIdentity;
import com.twinsoft.convertigo.engine.util.Log4jHelper;
import com.twinsoft.convertigo.engine.util.PropertiesUtils;
import com.twinsoft.convertigo.engine.util.SharedFileUtils;
import com.twinsoft.tas.Key;
import com.twinsoft.tas.KeyManager;
import com.twinsoft.util.DESKey;
import com.twinsoft.util.TWSKey;

public class SharedWorkspaceSyncManager extends AbstractRunnableManager {
	private enum MarkerKind {
		properties("properties", "properties.marker"),
		roles("roles", "roles.marker"),
		symbols("symbols", "symbols.marker"),
		keys("keys", "keys.marker"),
		cacheConfig("cache-config", "cache-config.marker"),
		cacheClear("cache-clear", "cache-clear.marker"),
		project("project", null),
		/**
		 * Files of a project written without a reload of its beans: its data caches are invalidated, in a marker of its
		 * own so that it never replaces a reload; an instance not knowing this kind reloads the project instead.
		 */
		projectFiles("project-files", null);

		private final String kind;
		private final String fileName;

		MarkerKind(String kind, String fileName) {
			this.kind = kind;
			this.fileName = fileName;
		}

		private static MarkerKind fromKind(String kind) {
			for (MarkerKind markerKind : values()) {
				if (markerKind.kind.equals(kind)) {
					return markerKind;
				}
			}
			return null;
		}
	}

	private static class Marker {
		private final Path path;
		private final MarkerKind kind;
		private final String target;
		private final String operation;
		private final String eventId;
		private final String updatedAt;
		private final String instanceId;
		private final String sha256;

		private Marker(Path path, MarkerKind kind, String target, String operation, String eventId, String updatedAt, String instanceId, String sha256) {
			this.path = path;
			this.kind = kind;
			this.target = target;
			this.operation = operation;
			this.eventId = eventId;
			this.updatedAt = updatedAt;
			this.instanceId = instanceId;
			this.sha256 = sha256;
		}

		private String fingerprint() {
			return eventId + "|" + updatedAt + "|" + instanceId + "|" + operation;
		}
	}

	private record Waiting(String fingerprint, long since) {
	}

	private enum AnnouncedVersion {
		read, awaited, missed
	}

	private static final long POLL_INTERVAL_MS = 5000L;
	/** The changes of the files of a project told within this delay are told by one marker. */
	private static final long FILES_MARKER_DELAY_MS = 100L;
	private static final String FILES_MARKER_SUFFIX = ".files";
	private static final String MARKER_DIRECTORY = "cluster-sync";
	private static final String PROJECT_MARKER_DIRECTORY = "projects";
	private static final String MARKER_EXTENSION = ".marker";
	private static final String OPERATION_DELETE = "delete";
	private static final String OPERATION_RELOAD = "reload";
	private static final String SHA256 = "sha256";
	private static final String INSTANCE_ID = InstanceIdentity.getLocalInstanceId();
	private static final MarkerKind[] CONFIGURATION_KINDS = { MarkerKind.properties, MarkerKind.roles, MarkerKind.symbols, MarkerKind.keys, MarkerKind.cacheConfig, MarkerKind.cacheClear };

	private final Map<String, String> markerStates = new HashMap<>();
	private final Map<String, Waiting> waitings = new HashMap<>();

	/** Delay after which a change is applied even if the announced version of its file is still not read here. */
	long announcedVersionTimeout = 60000L;

	/** The projects whose marker of changed files is about to be written. */
	private static final Set<String> pendingFilesMarkers = ConcurrentHashMap.newKeySet();
	/** Writes them, its thread ending once idle. */
	private static final ScheduledThreadPoolExecutor filesMarkerWriter = new ScheduledThreadPoolExecutor(1, runnable -> {
		var thread = new Thread(runnable, "SharedWorkspaceSyncMarkers");
		thread.setDaemon(true);
		return thread;
	});

	static {
		filesMarkerWriter.setKeepAliveTime(5, TimeUnit.SECONDS);
		filesMarkerWriter.allowCoreThreadTimeOut(true);
	}

	public static boolean isEnabled() {
		try {
			return Engine.isEngineMode()
					&& !Engine.isCliMode()
					&& EnginePropertiesManager.getPropertyAsBoolean(PropertyName.SESSION_SHARED_WORKSPACE_SYNC_ENABLED);
		} catch (IllegalStateException notInitialized) {
			// no engine properties yet: nothing is shared
			return false;
		}
	}

	public static void markProjectReload(String projectName) {
		writeMarker(MarkerKind.project, projectName, OPERATION_RELOAD);
	}

	public static void markProjectDelete(String projectName) {
		writeMarker(MarkerKind.project, projectName, OPERATION_DELETE);
	}

	/**
	 * Files of a project were written by this instance without a save of the project (its sources written by the
	 * Studio or by a provider): the other instances invalidate its data caches, without reloading it. The changes told
	 * within {@link #FILES_MARKER_DELAY_MS} are told by one marker, written after them.
	 */
	public static void markProjectFilesChanged(String projectName) {
		if (projectName == null || projectName.isBlank() || !isEnabled() || !pendingFilesMarkers.add(projectName)) {
			return;
		}
		try {
			filesMarkerWriter.schedule(() -> {
				pendingFilesMarkers.remove(projectName);
				writeMarker(MarkerKind.projectFiles, projectName, null);
			}, FILES_MARKER_DELAY_MS, TimeUnit.MILLISECONDS);
		} catch (RejectedExecutionException e) {
			pendingFilesMarkers.remove(projectName);
			writeMarker(MarkerKind.projectFiles, projectName, null);
		}
	}

	public static void markPropertiesChanged() {
		writeMarker(MarkerKind.properties, null, null);
	}

	public static void markRolesChanged() {
		writeMarker(MarkerKind.roles, null, null);
	}

	public static void markSymbolsChanged() {
		writeMarker(MarkerKind.symbols, null, null);
	}

	public static void markKeysChanged() {
		writeMarker(MarkerKind.keys, null, null);
	}

	public static void markCacheConfigChanged() {
		writeMarker(MarkerKind.cacheConfig, null, null);
	}

	public static void markCacheCleared() {
		writeMarker(MarkerKind.cacheClear, null, null);
	}

	public void init() {
		isRunning = true;
		try {
			// created now rather than with the first marker: looked up here while missing, the directory could then
			// be reported missing for a while by some shared storages
			Files.createDirectories(projectsMarkerDirectory());
		} catch (IOException e) {
			Engine.logEngine.warn("Unable to create the shared workspace sync marker directory " + projectsMarkerDirectory(), e);
		}
		initializeMarkersState();
		var thread = new Thread(this);
		executionThread = thread;
		thread.setName("SharedWorkspaceSyncManager");
		thread.setDaemon(true);
		thread.start();
		Engine.logEngine.info("Shared workspace sync manager started");
	}

	@Override
	public void run() {
		Log4jHelper.mdcClear();
		while (isRunning) {
			try {
				Thread.sleep(POLL_INTERVAL_MS);
			} catch (InterruptedException e) {
				if (!isRunning) {
					break;
				}
			}

			if (!isRunning) {
				break;
			}

			try {
				pollMarkers();
			} catch (Exception e) {
				Engine.logEngine.warn("Shared workspace sync polling failed", e);
			}
		}
	}

	private void initializeMarkersState() {
		markerStates.clear();
		for (Marker marker : listMarkers()) {
			markerStates.put(marker.path.toString(), marker.fingerprint());
		}
	}

	void pollMarkers() {
		// the directory is listed first: looked up by its name only, a marker just created by another instance can be
		// reported missing for a while by some shared storages
		SharedFileUtils.refreshDirectory(rootDirectory().toString());
		for (var kind : CONFIGURATION_KINDS) {
			processMarker(readMarker(markerPath(kind)));
		}

		for (Marker marker : listProjectMarkers()) {
			processMarker(marker);
		}
	}

	private void processMarker(Marker marker) {
		if (marker == null) {
			return;
		}

		var key = marker.path.toString();
		var fingerprint = marker.fingerprint();
		if (fingerprint.equals(markerStates.get(key))) {
			return;
		}

		if (INSTANCE_ID.equals(marker.instanceId)) {
			markProcessed(key, fingerprint);
			return;
		}

		var version = AnnouncedVersion.read;
		try {
			version = announcedVersion(marker, key, fingerprint);
			if (version == AnnouncedVersion.awaited) {
				// checked again at the next poll
				return;
			}
			applyMarker(marker);
			if (version == AnnouncedVersion.missed) {
				Engine.logEngine.warn("Shared workspace sync applied " + marker.path + " without the announced version of its file, still not read after " + announcedVersionTimeout + " ms");
			}
			markProcessed(key, fingerprint);
		} catch (Exception e) {
			if (version == AnnouncedVersion.missed) {
				// not retried at each poll: the next marker of the same change is applied again
				Engine.logEngine.warn("Shared workspace sync failed for " + marker.path + " without the announced version of its file, still not read after " + announcedVersionTimeout + " ms; not retried before its next marker", e);
				markProcessed(key, fingerprint);
			} else {
				Engine.logEngine.warn("Shared workspace sync failed for " + marker.path + ", will retry on next poll", e);
			}
		}
	}

	private void markProcessed(String key, String fingerprint) {
		markerStates.put(key, fingerprint);
		waitings.remove(key);
	}

	/**
	 * The marker records the SHA-256 of the file it announces: the change is applied once this version of the file
	 * is read here, as a shared storage can show the previous state of the file for a while. It is checked again at
	 * each poll, without waiting in between. A marker without it, written by a previous version, is applied at once.
	 * <p>
	 * The announced version can also never come, the file written again since without a new marker: by another
	 * instance, on loading a project, or by hand. The change is then applied anyway after
	 * {@link #announcedVersionTimeout}, counted from the first poll that saw the marker here: unlike the time written
	 * in the marker, it does not depend on the clock of another instance. It is then tried once, not at each poll.
	 */
	private AnnouncedVersion announcedVersion(Marker marker, String key, String fingerprint) {
		if (marker.sha256 == null) {
			return AnnouncedVersion.read;
		}
		var file = announcedFile(marker.kind, marker.target, marker.operation);
		if (file == null || SharedFileUtils.awaitVisible(file.getPath(), 0L, -1L, marker.sha256, 0L)) {
			return AnnouncedVersion.read;
		}

		var waiting = waitings.get(key);
		if (waiting == null || !waiting.fingerprint().equals(fingerprint)) {
			waiting = new Waiting(fingerprint, System.nanoTime());
			waitings.put(key, waiting);
		}
		return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - waiting.since()) < announcedVersionTimeout
				? AnnouncedVersion.awaited
				: AnnouncedVersion.missed;
	}

	private static File announcedFile(MarkerKind kind, String target, String operation) {
		switch (kind) {
		case properties:
		case cacheConfig:
			return new File(Engine.CONFIGURATION_PATH + EnginePropertiesManager.PROPERTIES_FILE_NAME);
		case roles:
			return new File(Engine.CONFIGURATION_PATH + "/user_roles.db");
		case symbols:
			return new File(Engine.theApp.databaseObjectsManager.symbolsGetFilePath());
		case keys:
			return new File(EnginePropertiesManager.getProperty(PropertyName.CARIOCA_URL) + "/Java/keys.txt");
		case project:
			return OPERATION_DELETE.equals(operation) ? null : Engine.projectYamlFile(target);
		default:
			return null;
		}
	}

	private void applyMarker(Marker marker) throws Exception {
		switch (marker.kind) {
		case properties:
			var changedProperties = EnginePropertiesManager.syncPropertiesFromFile();
			Engine.logEngine.info("Shared workspace sync applied properties marker [" + changedProperties.size() + " changed]");
			break;
		case roles:
			Engine.authenticatedSessionManager.invalidateUsersCache();
			Engine.logEngine.info("Shared workspace sync invalidated users cache");
			break;
		case symbols:
			Engine.theApp.databaseObjectsManager.reloadSymbolsFromFile();
			Engine.logEngine.info("Shared workspace sync reloaded symbols");
			break;
		case keys:
			reloadKeys();
			Engine.logEngine.info("Shared workspace sync reloaded keys");
			break;
		case cacheConfig:
			if (Engine.theApp.cacheManager != null) {
				Engine.theApp.cacheManager.destroy();
			}
			Engine.theApp.cacheManager = CacheManager.createConfigured();
			Engine.theApp.cacheManager.init();
			Engine.logEngine.info("Shared workspace sync restarted cache manager");
			break;
		case cacheClear:
			Engine.theApp.cacheManager.clearCacheEntries();
			Engine.logEngine.info("Shared workspace sync cleared cache entries");
			break;
		case project:
			applyProjectMarker(marker);
			break;
		case projectFiles:
			FlowEngineBridge.projectFilesChangedElsewhere(marker.target);
			Engine.logEngine.info("Shared workspace sync invalidated the data caches of the project \"" + marker.target + "\"");
			break;
		default:
			break;
		}
	}

	private void applyProjectMarker(Marker marker) throws Exception {
		var projectName = marker.target;
		Engine.theApp.schemaManager.clearCache(projectName);
		Engine.theApp.databaseObjectsManager.clearCache(projectName);

		if (OPERATION_DELETE.equals(marker.operation)) {
			Engine.logEngine.info("Shared workspace sync unloaded deleted project \"" + projectName + "\"");
			return;
		}

		var project = Engine.theApp.databaseObjectsManager.getProjectByName(projectName);
		if (project == null) {
			throw new EngineException("Project \"" + projectName + "\" is not yet visible on the shared workspace");
		}

		Project.executeAutoStartSequences(projectName);
		Engine.logEngine.info("Shared workspace sync reloaded project \"" + projectName + "\"");
	}

	private List<Marker> listMarkers() {
		var markers = new ArrayList<Marker>();
		for (var kind : CONFIGURATION_KINDS) {
			var marker = readMarker(markerPath(kind));
			if (marker != null) {
				markers.add(marker);
			}
		}
		markers.addAll(listProjectMarkers());
		return markers;
	}

	private List<Marker> listProjectMarkers() {
		var markers = new ArrayList<Marker>();
		var projectsPath = projectsMarkerDirectory();
		if (!Files.isDirectory(projectsPath)) {
			return markers;
		}

		try (Stream<Path> stream = Files.list(projectsPath)) {
			stream
				.filter(path -> Files.isRegularFile(path) && path.getFileName().toString().endsWith(MARKER_EXTENSION))
				.sorted(Comparator.comparing(path -> path.getFileName().toString()))
				.map(this::readMarker)
				.filter(marker -> marker != null)
				.forEach(markers::add);
		} catch (IOException e) {
			Engine.logEngine.warn("Unable to list project sync markers in " + projectsPath, e);
		}
		return markers;
	}

	private Marker readMarker(Path path) {
		if (path == null || !Files.isRegularFile(path)) {
			return null;
		}

		var properties = new Properties();
		try (InputStream inputStream = Files.newInputStream(path)) {
			PropertiesUtils.load(properties, inputStream);
		} catch (IOException e) {
			Engine.logEngine.warn("Unable to read shared workspace sync marker " + path, e);
			return null;
		}

		var eventId = properties.getProperty("eventId");
		if (eventId == null || eventId.isBlank()) {
			return null;
		}

		var kindName = properties.getProperty("kind");
		var kind = MarkerKind.fromKind(kindName);
		if (kind == null) {
			if (path.startsWith(projectsMarkerDirectory())) {
				kind = MarkerKind.project;
			} else {
				return null;
			}
		}

		var target = properties.getProperty("target");
		if ((kind == MarkerKind.project || kind == MarkerKind.projectFiles) && (target == null || target.isBlank())) {
			var filename = path.getFileName().toString();
			target = filename.endsWith(MARKER_EXTENSION) ? filename.substring(0, filename.length() - MARKER_EXTENSION.length()) : filename;
			if (kind == MarkerKind.projectFiles && target.endsWith(FILES_MARKER_SUFFIX)) {
				target = target.substring(0, target.length() - FILES_MARKER_SUFFIX.length());
			}
		}

		var operation = properties.getProperty("operation", kind == MarkerKind.project ? OPERATION_RELOAD : "");
		var updatedAt = properties.getProperty("updatedAt", "0");
		var instanceId = properties.getProperty("instanceId", "");
		var sha256 = properties.getProperty(SHA256);
		return new Marker(path, kind, target, operation, eventId, updatedAt, instanceId, sha256 == null || sha256.isBlank() ? null : sha256);
	}

	private static void writeMarker(MarkerKind kind, String target, String operation) {
		if (!isEnabled()) {
			return;
		}

		var path = markerPath(kind, target);
		var properties = new Properties();
		properties.setProperty("eventId", UUID.randomUUID().toString());
		properties.setProperty("updatedAt", Long.toString(System.currentTimeMillis()));
		properties.setProperty("instanceId", INSTANCE_ID);
		properties.setProperty("kind", kind.kind);
		if (target != null && !target.isBlank()) {
			properties.setProperty("target", target);
		}
		if (operation != null && !operation.isBlank()) {
			properties.setProperty("operation", operation);
		}

		try {
			var file = announcedFile(kind, target, operation);
			var sha256 = file == null ? null : SharedFileUtils.sha256(file.getPath());
			if (sha256 != null) {
				properties.setProperty(SHA256, sha256);
			}
			writeMarkerFile(path, properties);
		} catch (IOException e) {
			Engine.logEngine.warn("Unable to write shared workspace sync marker " + path, e);
		}
	}

	private static void writeMarkerFile(Path path, Properties properties) throws IOException {
		var content = new ByteArrayOutputStream();
		PropertiesUtils.store(properties, content, "shared workspace sync marker");
		replaceFile(path, content.toByteArray());
	}

	/**
	 * Writes a configuration file of the workspace. When the instances share the workspace, the content is written
	 * aside then moved in place: another instance reading the file at the same time gets the previous or the new
	 * content, never a part of it.
	 */
	public static void writeConfigurationFile(File file, byte[] content) throws IOException {
		if (isEnabled()) {
			replaceFile(file.toPath(), content);
		} else {
			FileUtils.writeByteArrayToFile(file, content);
		}
	}

	/**
	 * Before reading a configuration file of the workspace: when the instances share it, a file just created by
	 * another instance can be reported missing for a while by the storage, and is looked for again.
	 */
	public static void refreshConfigurationFile(File file) {
		if (isEnabled()) {
			SharedFileUtils.awaitVisible(file.getPath(), 0L);
		}
	}

	/**
	 * Reads the license keys file again and applies its changes key by key: KeyManager.init alone keeps the keys
	 * of its first call, and a full reload would leave the keys in use unknown while the file is read. The keys
	 * in use are kept if the file cannot be read.
	 */
	public static void reloadKeys() throws IOException {
		var tasRoot = EnginePropertiesManager.getProperty(PropertyName.CARIOCA_URL);
		synchronized (KeyManager.class) {
			if (KeyManager.keys == null) {
				KeyManager.init(tasRoot);
				return;
			}
			var keysProperties = PropertiesUtils.load(tasRoot + "/Java/keys.txt");
			var evalKey = DESKey.encodeToHexString("eval").toUpperCase();
			var fileKeys = new HashSet<String>();
			for (var sKey : keysProperties.stringPropertyNames()) {
				if (!sKey.equals(evalKey) && !sKey.startsWith("#")) {
					fileKeys.add(sKey);
				}
			}

			Map<String, Key> loadedKeys = GenericUtils.cast(KeyManager.keys);
			for (var sKey : new ArrayList<>(loadedKeys.keySet())) {
				if (!fileKeys.contains(sKey)) {
					KeyManager.removeKey(sKey);
				}
			}

			var twsKey = new TWSKey();
			twsKey.CreateKey(52);
			for (var sKey : fileKeys) {
				if (loadedKeys.containsKey(sKey)) {
					continue;
				}
				var keyInfos = twsKey.decypherbis(sKey);
				// only one session key is used and adding another one replaces it: keep the one in use
				if (isSessionKey(keyInfos) && loadedKeys.values().stream().anyMatch(key -> key.emulatorID == Session.EmulIDSE)) {
					continue;
				}
				KeyManager.addKey(sKey, keyInfos);
			}
		}
	}

	private static boolean isSessionKey(String keyInfos) {
		try {
			// same reading of the emulator as KeyManager.addKey
			return (Integer.parseInt(keyInfos.split(";")[1]) & 15) == Session.EmulIDSE;
		} catch (Exception e) {
			return false;
		}
	}

	private static void replaceFile(Path path, byte[] content) throws IOException {
		Files.createDirectories(path.getParent());
		var tmpPath = path.resolveSibling(path.getFileName().toString() + ".tmp-" + UUID.randomUUID());
		try {
			Files.write(tmpPath, content);
			try {
				Files.move(tmpPath, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(tmpPath, path, StandardCopyOption.REPLACE_EXISTING);
			}
		} finally {
			Files.deleteIfExists(tmpPath);
		}
	}

	private static Path markerPath(MarkerKind kind) {
		return markerPath(kind, null);
	}

	private static Path markerPath(MarkerKind kind, String target) {
		if (kind == MarkerKind.project) {
			return projectsMarkerDirectory().resolve(target + MARKER_EXTENSION);
		}
		if (kind == MarkerKind.projectFiles) {
			return projectsMarkerDirectory().resolve(target + FILES_MARKER_SUFFIX + MARKER_EXTENSION);
		}
		return rootDirectory().resolve(kind.fileName);
	}

	private static Path rootDirectory() {
		return Paths.get(Engine.CONFIGURATION_PATH, MARKER_DIRECTORY);
	}

	private static Path projectsMarkerDirectory() {
		return rootDirectory().resolve(PROJECT_MARKER_DIRECTORY);
	}
}
