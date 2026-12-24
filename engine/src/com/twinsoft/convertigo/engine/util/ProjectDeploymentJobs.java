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

package com.twinsoft.convertigo.engine.util;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONException;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.engine.Engine;

/**
 * The project deployments of a workspace, one JSON file each, and the projects they are deploying, one lock file each.
 * Both live in the configuration of the workspace: every instance sharing it reads the deployments of the others.
 * <p>
 * A deployment runs on the instance that received its archives. It is alive while that instance updates it: an
 * unfinished deployment of another instance not updated for {@link #STALE_MS}, or one of this instance that this
 * process does not run (the instance restarted), was interrupted and no longer holds its projects.
 */
public final class ProjectDeploymentJobs {
	public static final String PREPARING = "preparing";
	public static final String RUNNING = "running";
	public static final String SUCCEEDED = "succeeded";
	public static final String FAILED = "failed";
	public static final String INTERRUPTED = "interrupted";

	static final long HEARTBEAT_MS = 10_000L;
	static final long STALE_MS = 60_000L;
	static final int RETAINED = 50;
	private static final Pattern ID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
	private static final String EXTENSION = ".json";
	private static final ScheduledThreadPoolExecutor heartbeats = new ScheduledThreadPoolExecutor(1, runnable -> {
		var thread = new Thread(runnable, "ProjectDeploymentHeartbeat");
		thread.setDaemon(true);
		return thread;
	});

	static {
		heartbeats.setRemoveOnCancelPolicy(true);
	}

	private static final Map<Path, ProjectDeploymentJobs> workspaces = new ConcurrentHashMap<>();

	/** The deployments of the workspace of this engine. */
	public static ProjectDeploymentJobs shared() {
		var root = Path.of(Engine.CONFIGURATION_PATH, "deployments").toAbsolutePath().normalize();
		return workspaces.computeIfAbsent(root, path -> new ProjectDeploymentJobs(path, InstanceIdentity.getLocalInstanceId(), HEARTBEAT_MS, STALE_MS));
	}

	/** The deployments recorded in a directory, for an instance. */
	public static ProjectDeploymentJobs at(Path root, String instance) {
		return new ProjectDeploymentJobs(root, instance, HEARTBEAT_MS, STALE_MS);
	}

	public record FileInfo(String name, long size) {}
	public record ProjectState(String name, String version, String status, String warning, String detail) {}

	/** A deployment as stored, its state told as its readers see it. */
	public record Snapshot(String id, String service, String mode, String user, String instance, String state,
			long startedAt, long updatedAt, long endedAt, String digest, List<FileInfo> files, List<String> warnings,
			List<String> messages, List<ProjectState> projects, String error, String conflict, boolean sameContent) {
		public boolean ended() {
			return !PREPARING.equals(state) && !RUNNING.equals(state);
		}
	}

	/** Another deployment holds a project. */
	public static final class Conflict extends IOException {
		private static final long serialVersionUID = 1L;
		private final String job;
		private final String project;
		private final boolean sameContent;

		public Conflict(String job, String project, boolean sameContent) {
			super(sameContent
					? "The same archives are already being deployed" + (job == null ? "" : " (deployment " + job + ")")
					: "The project " + project + " is already being deployed" + (job == null ? "" : " (deployment " + job + ")"));
			this.job = job;
			this.project = project;
			this.sameContent = sameContent;
		}

		public String job() { return job; }
		public String project() { return project; }
		public boolean sameContent() { return sameContent; }
	}

	private final Path root;
	private final Path locks;
	private final String instance;
	private final long heartbeatMs;
	private final long staleMs;
	private final Map<String, Job> active = new ConcurrentHashMap<>();

	ProjectDeploymentJobs(Path root, String instance, long heartbeatMs, long staleMs) {
		this.root = root;
		this.locks = root.resolve("locks");
		this.instance = instance;
		this.heartbeatMs = heartbeatMs;
		this.staleMs = staleMs;
	}

	/** Records a deployment of archives just received, then kept alive until it ends. */
	public Job create(String service, String user, boolean async, List<FileInfo> files, String digest) throws IOException {
		Files.createDirectories(root);
		var job = new Job(UUID.randomUUID().toString(), service, async ? "async" : "sync", user, List.copyOf(files), digest);
		active.put(job.id, job);
		try {
			job.save();
		} catch (IOException | RuntimeException failure) {
			active.remove(job.id);
			throw failure;
		}
		job.heartbeat = heartbeats.scheduleWithFixedDelay(job::beat, heartbeatMs, heartbeatMs, TimeUnit.MILLISECONDS);
		prune();
		return job;
	}

	/** The deployment, or null if unknown. */
	public Snapshot read(String id) throws IOException {
		if (id == null || !ID.matcher(id).matches()) return null;
		var running = active.get(id);
		if (running != null) return running.snapshot();
		return load(root.resolve(id + EXTENSION));
	}

	/** The most recent deployments, the unfinished ones first. */
	public List<Snapshot> list(int limit) {
		var snapshots = new ArrayList<Snapshot>();
		for (var path : records()) {
			try {
				var snapshot = read(path.getFileName().toString().replace(EXTENSION, ""));
				if (snapshot != null) snapshots.add(snapshot);
			} catch (IOException failure) {
				// being replaced or unreadable: listed at the next call
			}
		}
		snapshots.sort(Comparator.comparing(Snapshot::ended).thenComparing(Comparator.comparingLong(Snapshot::startedAt).reversed()));
		return snapshots.size() > limit ? List.copyOf(snapshots.subList(0, limit)) : snapshots;
	}

	/** The id of an unfinished deployment of the same archives, or null. */
	public String deploying(String digest) {
		if (digest == null) return null;
		for (var snapshot : list(Integer.MAX_VALUE)) {
			if (snapshot.ended()) break;
			if (digest.equals(snapshot.digest())) return snapshot.id();
		}
		return null;
	}

	private List<Path> records() {
		if (!Files.isDirectory(root)) return List.of();
		try (var files = Files.list(root)) {
			return files.filter(path -> {
				var name = path.getFileName().toString();
				return name.endsWith(EXTENSION) && ID.matcher(name.substring(0, name.length() - EXTENSION.length())).matches();
			}).toList();
		} catch (IOException failure) {
			return List.of();
		}
	}

	/** Keeps the most recent ended deployments. */
	private void prune() {
		var ended = new ArrayList<Snapshot>();
		for (var snapshot : list(Integer.MAX_VALUE)) if (snapshot.ended()) ended.add(snapshot);
		for (int i = RETAINED; i < ended.size(); i++) {
			try {
				Files.deleteIfExists(root.resolve(ended.get(i).id() + EXTENSION));
			} catch (IOException failure) {
				// another instance prunes it
			}
		}
	}

	private Snapshot load(Path path) throws IOException {
		String text;
		try {
			text = Files.readString(path, StandardCharsets.UTF_8);
		} catch (NoSuchFileException missing) {
			return null;
		}
		try {
			var json = new JSONObject(text);
			var files = new ArrayList<FileInfo>();
			var fileArray = json.optJSONArray("files");
			for (int i = 0; fileArray != null && i < fileArray.length(); i++) {
				var file = fileArray.getJSONObject(i);
				files.add(new FileInfo(file.optString("name"), file.optLong("size")));
			}
			var projects = new ArrayList<ProjectState>();
			var projectArray = json.optJSONArray("projects");
			for (int i = 0; projectArray != null && i < projectArray.length(); i++) {
				var project = projectArray.getJSONObject(i);
				projects.add(new ProjectState(project.optString("name"), project.optString("version"), project.optString("status"),
						project.optString("warning"), project.optString("detail")));
			}
			var state = json.optString("state");
			var owner = json.optString("instance");
			long updatedAt = json.optLong("updatedAt");
			String error = json.optString("error");
			boolean unfinished = PREPARING.equals(state) || RUNNING.equals(state);
			if (unfinished && (instance.equals(owner) || System.currentTimeMillis() - updatedAt > staleMs)) {
				// not run by this process: the instance restarted or stopped updating it
				state = INTERRUPTED;
				error = "The deployment was interrupted: its instance " + owner + " stopped before its end";
				projects = new ArrayList<>(stopped(projects));
			}
			return new Snapshot(json.optString("id"), json.optString("service"), json.optString("mode"), json.optString("user"),
					owner, state, json.optLong("startedAt"), updatedAt, json.optLong("endedAt"), json.optString("digest"),
					List.copyOf(files), strings(json.optJSONArray("warnings")), strings(json.optJSONArray("messages")),
					List.copyOf(projects), error, json.optString("conflict"), json.optBoolean("sameContent"));
		} catch (JSONException failure) {
			throw new IOException("Unreadable deployment " + path.getFileName(), failure);
		}
	}

	/** The projects of a deployment that has stopped: the waiting ones were not attempted, the current one was interrupted. */
	private static List<ProjectState> stopped(List<ProjectState> projects) {
		return projects.stream().map(project -> switch (project.status()) {
			case "pending" -> new ProjectState(project.name(), project.version(), "not_attempted", project.warning(), project.detail());
			case "installing", "loading" -> new ProjectState(project.name(), project.version(), INTERRUPTED, project.warning(), project.detail());
			default -> project;
		}).toList();
	}

	private static List<String> strings(JSONArray array) {
		var values = new ArrayList<String>();
		for (int i = 0; array != null && i < array.length(); i++) values.add(array.optString(i));
		return List.copyOf(values);
	}

	private Path lockPath(String project) {
		return locks.resolve(URLEncoder.encode(project, StandardCharsets.UTF_8) + ".lock");
	}

	private static String holder(Path lock) {
		try {
			return Files.readString(lock, StandardCharsets.UTF_8).trim();
		} catch (IOException failure) {
			return null;
		}
	}

	private static void write(Path path, String content) throws IOException {
		var temporary = path.resolveSibling(path.getFileName() + ".tmp-" + UUID.randomUUID());
		Files.writeString(temporary, content, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
		try {
			Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (AtomicMoveNotSupportedException e) {
			Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
		} finally {
			Files.deleteIfExists(temporary);
		}
	}

	private static void warn(String message, Throwable failure) {
		if (Engine.logAdmin != null) Engine.logAdmin.warn(message, failure);
	}

	private static void createLock(Path path, String content) throws IOException {
		try (var output = Files.newOutputStream(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
			output.write(content.getBytes(StandardCharsets.UTF_8));
		}
	}

	private static long lastModified(Path path) {
		try {
			return Files.getLastModifiedTime(path).toMillis();
		} catch (IOException failure) {
			return 0;
		}
	}

	/** A deployment run by this process. */
	public final class Job {
		private final String id;
		private final String service;
		private final String mode;
		private final String user;
		private final List<FileInfo> files;
		private final String digest;
		private final long startedAt = System.currentTimeMillis();
		private final List<String> warnings = new ArrayList<>();
		private final List<String> messages = new ArrayList<>();
		private final List<ProjectState> projects = new ArrayList<>();
		private final List<Path> held = new ArrayList<>();
		private String state = PREPARING;
		private long updatedAt = startedAt;
		private long endedAt;
		private String error = "";
		private String conflict = "";
		private boolean sameContent;
		private ScheduledFuture<?> heartbeat;

		private Job(String id, String service, String mode, String user, List<FileInfo> files, String digest) {
			this.id = id;
			this.service = service;
			this.mode = mode;
			this.user = user == null ? "" : user;
			this.files = files;
			this.digest = digest == null ? "" : digest;
		}

		public String id() { return id; }

		/** The projects to deploy, in their order. */
		public synchronized void projects(List<ProjectState> list) {
			projects.clear();
			projects.addAll(list);
			saveQuietly();
		}

		public synchronized void project(String name, String status, String warning, String detail) {
			for (int i = 0; i < projects.size(); i++) {
				var project = projects.get(i);
				if (project.name().equals(name)) {
					projects.set(i, new ProjectState(name, project.version(), status,
							warning == null ? project.warning() : warning, detail == null ? project.detail() : detail));
					saveQuietly();
					return;
				}
			}
			projects.add(new ProjectState(name, "", status, warning == null ? "" : warning, detail == null ? "" : detail));
			saveQuietly();
		}

		public synchronized void warnings(Collection<String> values) {
			warnings.addAll(values);
			saveQuietly();
		}

		public synchronized void message(String value) {
			messages.add(value);
			saveQuietly();
		}

		public synchronized void running() {
			state = RUNNING;
			saveQuietly();
		}

		/**
		 * Holds the projects for this deployment, all or none: another unfinished deployment holding one of them
		 * makes a {@link Conflict}.
		 */
		public void lock(Collection<String> names) throws IOException {
			synchronized (ProjectDeploymentJobs.this) {
				Files.createDirectories(locks);
				var taken = new ArrayList<Path>();
				try {
					for (var name : names.stream().distinct().sorted().toList()) {
						var lock = lockPath(name);
						for (int attempt = 0; ; attempt++) {
							try {
								createLock(lock, id);
								taken.add(lock);
								break;
							} catch (FileAlreadyExistsException exists) {
								var holder = holder(lock);
								if (id.equals(holder)) break;
								Snapshot other = null;
								try {
									if (holder != null && ID.matcher(holder).matches()) other = read(holder);
								} catch (IOException unreadable) {
									// told by the age of its lock
								}
								boolean alive = other != null ? !other.ended()
										: System.currentTimeMillis() - lastModified(lock) <= staleMs;
								if (alive || attempt > 2) {
									throw new Conflict(other == null ? null : other.id(), name,
											other != null && !digest.isEmpty() && digest.equals(other.digest()));
								}
								// left by an ended or interrupted deployment
								if (Objects.equals(holder, holder(lock))) Files.deleteIfExists(lock);
							}
						}
					}
					synchronized (this) {
						held.addAll(taken);
					}
				} catch (IOException | RuntimeException failure) {
					release(taken);
					throw failure;
				}
			}
		}

		private void release(List<Path> paths) {
			for (var lock : paths) {
				try {
					if (id.equals(holder(lock))) Files.deleteIfExists(lock);
				} catch (IOException failure) {
					warn("Unable to release the deployment lock " + lock.getFileName(), failure);
				}
			}
		}

		/** Another deployment holds a project of this one: this one ends without deploying. */
		public synchronized void conflict(Conflict other) {
			conflict = other.job() == null ? "" : other.job();
			sameContent = other.sameContent();
			end(FAILED, other.getMessage());
		}

		/** Ends this deployment and releases its projects. */
		public synchronized void end(String endState, String failure) {
			if (endedAt != 0) return;
			state = endState;
			if (failure != null && !failure.isBlank()) error = failure;
			if (!SUCCEEDED.equals(endState)) {
				var stopped = stopped(projects);
				projects.clear();
				projects.addAll(stopped);
			}
			endedAt = System.currentTimeMillis();
			if (heartbeat != null) heartbeat.cancel(false);
			release(held);
			held.clear();
			saveQuietly();
			active.remove(id);
		}

		synchronized void beat() {
			// one may wait for the end of the deployment, whose record is then final
			if (endedAt == 0) saveQuietly();
		}

		public synchronized Snapshot snapshot() {
			return new Snapshot(id, service, mode, user, instance, state, startedAt, updatedAt, endedAt, digest, files,
					List.copyOf(warnings), List.copyOf(messages), List.copyOf(projects), error, conflict, sameContent);
		}

		private void saveQuietly() {
			try {
				save();
			} catch (IOException | RuntimeException failure) {
				warn("Unable to record the state of the deployment " + id, failure);
			}
		}

		private synchronized void save() throws IOException {
			updatedAt = System.currentTimeMillis();
			try {
				var json = new JSONObject();
				json.put("id", id);
				json.put("service", service);
				json.put("mode", mode);
				json.put("user", user);
				json.put("instance", instance);
				json.put("state", state);
				json.put("startedAt", startedAt);
				json.put("updatedAt", updatedAt);
				json.put("endedAt", endedAt);
				json.put("digest", digest);
				var fileArray = new JSONArray();
				for (var file : files) fileArray.put(new JSONObject().put("name", file.name()).put("size", file.size()));
				json.put("files", fileArray);
				json.put("warnings", new JSONArray(warnings));
				json.put("messages", new JSONArray(messages));
				var projectArray = new JSONArray();
				for (var project : projects) {
					projectArray.put(new JSONObject().put("name", project.name()).put("version", project.version())
							.put("status", project.status()).put("warning", project.warning()).put("detail", project.detail()));
				}
				json.put("projects", projectArray);
				json.put("error", error);
				json.put("conflict", conflict);
				json.put("sameContent", sameContent);
				Files.createDirectories(root);
				ProjectDeploymentJobs.write(root.resolve(id + EXTENSION), json.toString());
			} catch (JSONException failure) {
				throw new IOException("Unable to write the deployment " + id, failure);
			}
		}
	}
}
