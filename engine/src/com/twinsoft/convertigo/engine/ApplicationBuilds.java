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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.admin.services.studio.ngxbuilder.WsBuilder;
import com.twinsoft.convertigo.engine.sessions.RedisInstanceDiscovery;
import com.twinsoft.convertigo.engine.util.FileUtils;
import com.twinsoft.convertigo.engine.util.InstanceIdentity;
import com.twinsoft.convertigo.engine.util.Log4jHelper;

/**
 * Production builds of applications loaded without a build, and builds requested after frontend source writes:
 * one at a time, in the background. An application already built is kept at load time.
 * <p>
 * The instances sharing a workspace build an application once: the one that creates the lock file of the project
 * builds, and renews it while building; a lock no longer renewed, or held by an instance that is no longer alive
 * (when the instances are known), is taken over. Until the application is built, its index.html is replaced by a page
 * telling the state of a load build (see {@link #statusPage}). Save builds keep the current page visible.
 */
public final class ApplicationBuilds {
	/** The state of the build of the application of a project on this instance. */
	public enum State {
		/** waiting for its turn */
		pending,
		/** being built by this instance */
		building,
		/** being built by another instance */
		elsewhere,
		/** built by this instance */
		built,
		/** the build failed, see the logs */
		failed,
		/** not built, as this server does not build */
		notAllowed
	}

	static final String LOCK = ".mobile.server-build.lock";
	// Shared by the old Mobile Builder and new Frontend Application versions of index_mb.html.
	private static final String UNBUILT_INDEX_MESSAGE =
			"Please use a Convertigo Studio to execute the MobileApplication/Application object from the current project.";
	/** The output lines told when a build fails. */
	private static final int FAILURE_LINES = 40;

	static long lockRenewal = TimeUnit.MINUTES.toMillis(1);
	static long lockExpiry = TimeUnit.MINUTES.toMillis(5);
	static long frontendDelay = TimeUnit.SECONDS.toMillis(20);
	/** The identity of this instance in the lock files (overridden by the tests). */
	static java.util.function.Supplier<String> instanceId = InstanceIdentity::getLocalInstanceId;

	private static final Map<String, State> states = new ConcurrentHashMap<>();
	private static final Set<String> queued = ConcurrentHashMap.newKeySet();
	private static final Map<String, ScheduledFuture<?>> pendingFrontend = new ConcurrentHashMap<>();
	private static final Map<String, Long> frontendRequests = new ConcurrentHashMap<>();
	private static final AtomicLong frontendRequestId = new AtomicLong();
	private static ExecutorService executor;
	private static ScheduledExecutorService renewer;
	private static ScheduledExecutorService frontendScheduler;

	private ApplicationBuilds() {
	}

	/** A project is loaded: its application is built if it has none, on a server that builds. */
	public static void projectLoaded(Project project) {
		if (Engine.isStudioMode() || Engine.isCliMode() || !mayNeedBuild(project)) {
			return;
		}
		var name = project.getName();
		if (queued.add(name)) {
			// only an application known to have no build waits; the builders of a Flow project tell it in the background
			if (ngxApplication(project) != null) {
				states.put(name, State.pending);
			} else {
				states.remove(name);
			}
			executor().execute(() -> {
				queued.remove(name);
				Log4jHelper.mdcClear();
				try {
					build(name);
				} catch (Throwable t) {
					states.put(name, State.failed);
					warn("Application of the project " + name + ": unable to build it", t);
				}
			});
		}
	}

	/** A frontend source was saved. Only the last write within the delay requests a production build. */
	public static synchronized void frontendWritten(String name) {
		if (name == null || name.isBlank() || Engine.isCliMode()) return;
		frontendWritten(name, () -> frontendEligible(name), () -> {
			try {
				buildWhileEditing(name);
			} catch (Exception e) {
				warn("Application of the project " + name + ": unable to build after editing", e);
			}
		});
	}

	/** The same debounce and serial queue, with injectable work for concurrency tests. */
	static synchronized void frontendWritten(String name, BooleanSupplier eligible, Runnable build) {
		var previous = pendingFrontend.remove(name);
		if (previous != null) previous.cancel(false);
		var request = frontendRequestId.incrementAndGet();
		frontendRequests.put(name, request);
		pendingFrontend.put(name, frontendScheduler().schedule(() -> {
			if (!frontendRequests.remove(name, request)) return;
			pendingFrontend.remove(name);
			if (!eligible.getAsBoolean()) return;
			if (queued.add(name)) {
				executor().execute(() -> {
				queued.remove(name);
				Log4jHelper.mdcClear();
				try {
					build.run();
				} catch (Throwable t) {
					warn("Application of the project " + name + ": unable to build after editing", t);
				}
			});
			}
		}, frontendDelay, TimeUnit.MILLISECONDS));
	}

	private static boolean frontendEligible(String name) {
		if (!Engine.isStarted || !frontendAllowed(StudioPreferences.autoBuildProdWhileEditing(), Engine.isCliMode(),
				Engine.serverBuild())) return false;
		try {
			var project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(name, false);
			// built or not yet: the server builds the application of a project edited in dev mode either way
			var menu = project == null ? null : flowMenu(project);
			if (menu == null) return false;
			if (builderStarting(menu)) {
				// a dev mode still starting installs its dependencies: a build meanwhile could stop it, so wait again
				frontendWritten(name);
				return false;
			}
			return builderServing(menu);
		} catch (Exception e) {
			warn("Application of the project " + name + ": unable to check the production build", e);
			return false;
		}
	}

	/** @return the builders of the Flow engine of the project, null without Flow engine */
	private static JSONObject flowMenu(Project project) {
		try {
			var engine = project.getFlowEngine();
			if (engine == null) return null;
			return com.twinsoft.convertigo.engine.flow.FlowStudioSupport.contextMenu(engine);
		} catch (Exception e) {
			warn("Application of the project " + project.getName() + ": unable to read its builders", e);
		}
		return null;
	}

	/** @return whether a dev mode is starting: serving, its viewer address not known yet */
	static boolean builderStarting(JSONObject menu) {
		var builders = menu.optJSONArray("builders");
		for (int i = 0; builders != null && i < builders.length(); i++) {
			var builder = builders.optJSONObject(i);
			var state = builder == null ? null : builder.optJSONObject("state");
			if (builder != null && builder.optBoolean("available", false) && state != null
					&& state.optBoolean("serving", false) && state.optString("url", "").isEmpty()) return true;
		}
		return false;
	}

	static boolean builderServing(JSONObject menu) {
		var builders = menu.optJSONArray("builders");
		for (int i = 0; builders != null && i < builders.length(); i++) {
			var builder = builders.optJSONObject(i);
			var state = builder == null ? null : builder.optJSONObject("state");
			if (builder != null && builder.optBoolean("available", false) && state != null
					&& state.optBoolean("serving", false)) return true;
		}
		return false;
	}

	static boolean frontendAllowed(boolean preference, boolean cli, EnginePropertiesManager.ServerBuild level) {
		return preference && !cli && level.allows(EnginePropertiesManager.ServerBuild.studio);
	}

	/** The builds of the applications are now allowed: those not built as they were not are built. */
	public static void buildsAllowed() {
		if (!Engine.serverBuild().allows(EnginePropertiesManager.ServerBuild.all)) {
			return;
		}
		for (var entry : states.entrySet()) {
			if (entry.getValue() == State.notAllowed) {
				try {
					var project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(entry.getKey(), false);
					if (project != null) {
						projectLoaded(project);
					}
				} catch (Exception e) {
					warn("Application of the project " + entry.getKey() + ": unable to build it", e);
				}
			}
		}
	}

	/** @return the state of the build of the application of a project on this instance, null if it has none */
	public static State getState(String project) {
		return states.get(project);
	}

	/**
	 * The page served instead of DisplayObjects/mobile/index.html while the application of a project has no build on
	 * this instance: waiting, being built (here or by another instance, reloading until it is ready), failed or not
	 * built as this server does not build.
	 *
	 * @return the page, or null when the application is served as it is
	 */
	public static String statusPage(String project, File projectDir) {
		var state = states.get(project);
		if (state == null || state == State.built) {
			return null;
		}
		if ((state == State.pending || state == State.elsewhere || state == State.notAllowed) && looksBuilt(projectDir)) {
			// an application is there, whatever the queue thinks: built since, as by the Build of a Studio, which this
			// server does not do itself
			return null;
		}
		if (state == State.elsewhere && !new File(projectDir, "DisplayObjects/" + LOCK).exists()) {
			// the other instance is done
			states.remove(project, state);
			return null;
		}
		String title;
		String message;
		var progress = state == State.pending || state == State.building || state == State.elsewhere;
		switch (state) {
		case pending -> {
			title = "Waiting to be built";
			message = "This server builds the application shortly. This page reloads when it is ready.";
		}
		case building -> {
			title = "Being built";
			message = "This server is building the application. This page reloads when it is ready.";
		}
		case elsewhere -> {
			title = "Being built";
			message = "Another instance of this server is building the application. This page reloads when it is ready.";
		}
		case failed -> {
			title = "Build failed";
			message = "This server could not build the application. Its administrator finds the cause in the logs of"
					+ " the engine. The build is tried again when the project is deployed again.";
		}
		default -> {
			title = "Not built";
			message = "The application was deployed without its build, and this server does not build applications."
					+ " Deploy an archive that includes the build, or allow the builds in the configuration of the server"
					+ " (server_build all).";
		}
		}
		return page().replace("%REFRESH%", progress ? "<meta http-equiv=\"refresh\" content=\"15\">\n" : "")
				.replace("%STATE%", state.name()).replace("%TITLE%", title).replace("%MESSAGE%", message)
				.replace("%PROJECT%", escape(project));
	}

	/** @return whether DisplayObjects/mobile has an application page instead of the delivered placeholder */
	static boolean looksBuilt(File projectDir) {
		var index = readIndex(new File(projectDir, "DisplayObjects/mobile"));
		if (index == null) {
			return false;
		}
		var html = new String(index, StandardCharsets.UTF_8);
		return !html.isBlank() && !html.contains(UNBUILT_INDEX_MESSAGE);
	}

	/** For the tests: the state of the build of the application of a project. */
	static void setState(String project, State state) {
		if (state == null) {
			states.remove(project);
		} else {
			states.put(project, state);
		}
	}

	/** @return whether the page tells a build going on, which a client can wait for */
	public static boolean isInProgress(String project) {
		var state = states.get(project);
		return state == State.pending || state == State.building || state == State.elsewhere;
	}

	private static String page;

	private static synchronized String page() {
		if (page == null) {
			try (var input = ApplicationBuilds.class.getResourceAsStream("ApplicationBuilds-page.html")) {
				page = input == null ? "<!DOCTYPE html><title>%TITLE%</title><main class=\"%STATE%\"><h1>%TITLE%</h1><p>%MESSAGE%</p></main>"
						: new String(input.readAllBytes(), StandardCharsets.UTF_8);
			} catch (IOException e) {
				page = "<!DOCTYPE html><title>%TITLE%</title><h1>%TITLE%</h1><p>%MESSAGE%</p>";
			}
		}
		return page;
	}

	private static String escape(String text) {
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
	}

	/** At engine stop: the running build is stopped. */
	public static synchronized void stop() {
		for (var future : pendingFrontend.values()) future.cancel(false);
		pendingFrontend.clear();
		frontendRequests.clear();
		if (executor != null) {
			executor.shutdownNow();
			executor = null;
		}
		if (renewer != null) {
			renewer.shutdownNow();
			renewer = null;
		}
		if (frontendScheduler != null) {
			frontendScheduler.shutdownNow();
			frontendScheduler = null;
		}
		for (var name : states.keySet()) {
			if (states.get(name) == State.building) {
				WsBuilder.stopBuildForServer(name);
			}
		}
		queued.clear();
	}

	/** An application to build in DisplayObjects/mobile: it has a builder and no build. */
	private interface Application {
		/** @return whether it is built */
		boolean build(java.util.function.Consumer<String> listener) throws Exception;
	}

	/** @return whether the project may have an application to build, cheaply, while it is loaded */
	private static boolean mayNeedBuild(Project project) {
		try {
			if (project.getFlowEngine() != null) {
				// its builders tell it, in the background
				return true;
			}
		} catch (Exception e) {
			// no Flow
		}
		return application(project) != null;
	}

	/** @return the application of the project when it has no build, else null */
	private static Application application(Project project) {
		var flow = flowApplication(project);
		return flow != null ? flow : ngxApplication(project);
	}

	/** @return whether the project has an NGX application without its production build, as the Studio asks: cheap */
	public static boolean ngxApplicationNotBuilt(Project project) {
		return ngxApplication(project) != null;
	}

	/** @return the NGX application of the project when it has no build, else null: cheap */
	private static Application ngxApplication(Project project) {
		try {
			var mobileApplication = project.getMobileApplication();
			if (mobileApplication != null && mobileApplication
					.getApplicationComponent() instanceof com.twinsoft.convertigo.beans.ngx.components.ApplicationComponent) {
				// An interrupted build can leave both an index and the lock. Let the server recover it.
				if (!new File(project.getDirPath(), "DisplayObjects/" + LOCK).exists() && looksBuilt(project.getDirFile())) {
					return null;
				}
				var projectName = project.getName();
				return listener -> WsBuilder.buildForServer(projectName,
						EnginePropertiesManager.getProperty(PropertyName.APPLICATION_SERVER_CONVERTIGO_URL), listener);
			}
		} catch (Exception e) {
			// no application
		}
		return null;
	}

	/**
	 * @return the application of a Flow builder of the project that tells it has no build (state.built), with a build
	 *         command, else null
	 */
	private static Application flowApplication(Project project) {
		return flowApplication(project, false, false);
	}

	private static Application flowApplication(Project project, boolean includeBuilt, boolean requireServing) {
		try {
			var engine = project.getFlowEngine();
			if (engine == null) {
				return null;
			}
			var builders = com.twinsoft.convertigo.engine.flow.FlowStudioSupport.contextMenu(engine).optJSONArray("builders");
			for (int i = 0; builders != null && i < builders.length(); i++) {
				var builder = builders.getJSONObject(i);
				var state = builder.optJSONObject("state");
				var commands = builder.optJSONObject("commands");
				var command = commands == null ? null : commands.optJSONObject("build");
				// a builder that does not tell whether it is built is never built by the server
				if (builder.optBoolean("available", false) && state != null && state.has("built")
						&& (includeBuilt || !state.optBoolean("built", true))
						&& (!requireServing || state.optBoolean("serving", false))
						&& command != null && command.optBoolean("enabled", true)) {
					return new Application() {
						@Override
						public boolean build(java.util.function.Consumer<String> listener) throws Exception {
							var result = com.twinsoft.convertigo.engine.flow.FlowStudioSupport.contextAction(engine, command);
							listener.accept(result.optString("message", ""));
							var error = result.optJSONObject("error");
							if (error != null) {
								listener.accept(error.toString());
							}
							var details = result.optJSONObject("details");
							var steps = details == null ? null : details.optJSONArray("steps");
							for (int j = 0; steps != null && j < steps.length(); j++) {
								listener.accept(steps.get(j).toString());
							}
							return result.optBoolean("ok", false);
						}
					};
				}
			}
		} catch (Exception e) {
			warn("Application of the project " + project.getName() + ": unable to read its Flow builders", e);
		}
		return null;
	}

	private static void build(String name) throws Exception {
		waitForEngine();
		var project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(name, false);
		var application = project == null ? null : application(project);
		if (application == null) {
			states.remove(name);
			return;
		}
		if (!Engine.serverBuild().allows(EnginePropertiesManager.ServerBuild.all)) {
			states.put(name, State.notAllowed);
			info("Application of the project " + name + ": not built, as this server does not build the applications deployed without their build (server_build all)");
			return;
		}
		var displayObjects = new File(project.getDirPath(), "DisplayObjects");
		var lock = new File(displayObjects, LOCK);
		var holder = acquire(lock);
		if (holder != null) {
			states.put(name, State.elsewhere);
			info("Application of the project " + name + ": built by the instance " + holder);
			return;
		}
		states.put(name, State.building);
		var renewal = renewer().scheduleWithFixedDelay(() -> renew(lock), lockRenewal, lockRenewal, TimeUnit.MILLISECONDS);
		var mobile = new File(displayObjects, "mobile");
		var delivered = readIndex(mobile);
		var lines = new ArrayDeque<String>();
		try {
			info("Application of the project " + name + ": production build, as the project has no build");
			var start = System.currentTimeMillis();
			var built = application.build(line -> {
				synchronized (lines) {
					if (lines.size() == FAILURE_LINES) {
						lines.removeFirst();
					}
					lines.addLast(line);
				}
			});
			if (built) {
				states.put(name, State.built);
				info("Application of the project " + name + ": built in " + (System.currentTimeMillis() - start) / 1000
						+ " s");
			} else {
				states.put(name, State.failed);
				restoreIndex(mobile, delivered);
				synchronized (lines) {
					error("Application of the project " + name + ": the production build failed, it is not tried again"
							+ " before the project is loaded again; last output:\n" + String.join("\n", lines));
				}
			}
		} finally {
			renewal.cancel(false);
			release(lock);
		}
	}

	/** A save build keeps the current production page visible while the staged output is built. */
	private static void buildWhileEditing(String name) throws Exception {
		waitForEngine();
		if (!StudioPreferences.autoBuildProdWhileEditing() || Engine.isCliMode()
				|| !Engine.serverBuild().allows(EnginePropertiesManager.ServerBuild.studio)) return;
		var project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(name, false);
		if (project == null) return;
		var application = flowApplication(project, true, true);
		if (application == null) return;
		var lock = new File(project.getDirPath(), "DisplayObjects/" + LOCK);
		if (acquire(lock) != null) {
			frontendWritten(name);
			return;
		}
		var renewal = renewer().scheduleWithFixedDelay(() -> renew(lock), lockRenewal, lockRenewal, TimeUnit.MILLISECONDS);
		var lines = new ArrayDeque<String>();
		try {
			info("Application of the project " + name + ": production build after editing");
			var start = System.currentTimeMillis();
			var built = application.build(line -> {
				synchronized (lines) {
					if (lines.size() == FAILURE_LINES) lines.removeFirst();
					lines.addLast(line);
				}
			});
			if (built) {
				info("Application of the project " + name + ": built after editing in "
						+ (System.currentTimeMillis() - start) / 1000 + " s");
			} else {
				synchronized (lines) {
					error("Application of the project " + name + ": production build after editing failed; last output:\n"
							+ String.join("\n", lines));
				}
			}
		} finally {
			renewal.cancel(false);
			release(lock);
		}
	}

	/** Builds wait for the engine to be started: projects are loaded during its start. */
	private static void waitForEngine() throws InterruptedException {
		for (int i = 0; i < 1200 && !Engine.isStarted; i++) {
			Thread.sleep(500);
		}
	}

	/**
	 * @return null when this instance holds the lock, else the instance that holds it
	 */
	static String acquire(File lock) throws IOException {
		Files.createDirectories(lock.getParentFile().toPath());
		var me = instanceId.get();
		for (int attempt = 0; attempt < 2; attempt++) {
			try {
				Files.writeString(lock.toPath(), me, StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE_NEW,
						java.nio.file.StandardOpenOption.WRITE);
				// a shared file system may let two instances create it: the one written last holds it
				var holder = holder(lock);
				return me.equals(holder) ? null : holder;
			} catch (FileAlreadyExistsException e) {
				var holder = holder(lock);
				// this instance builds one application at a time: its own lock is left by a former run, interrupted
				if (holder == null || !(holder.equals(me) || isStale(lock, holder))) {
					return holder == null ? "unknown" : holder;
				}
				info("Application build: the lock " + lock + " of the instance " + holder + (holder.equals(me)
						? " is left by a former run of this instance" : " is no longer renewed") + ", it is taken over");
				Files.deleteIfExists(lock.toPath());
			}
		}
		return holder(lock);
	}

	private static String holder(File lock) {
		try {
			return Files.readString(lock.toPath(), StandardCharsets.UTF_8).trim();
		} catch (IOException e) {
			return null;
		}
	}

	/** @return whether the lock is no longer renewed, or held by an instance known to be gone */
	static boolean isStale(File lock, String holder) {
		if (System.currentTimeMillis() - lock.lastModified() > lockExpiry) {
			return true;
		}
		try {
			var instances = RedisInstanceDiscovery.listInstances();
			return !instances.isEmpty() && instances.stream().noneMatch(instance -> holder.equals(instance.instanceId));
		} catch (Throwable t) {
			// the instances are not known
			return false;
		}
	}

	private static void renew(File lock) {
		try {
			Files.setLastModifiedTime(lock.toPath(), FileTime.fromMillis(System.currentTimeMillis()));
		} catch (IOException e) {
			// renewed at the next time
		}
	}

	static void release(File lock) {
		try {
			if (instanceId.get().equals(holder(lock))) {
				Files.deleteIfExists(lock.toPath());
			}
		} catch (IOException e) {
			// expires
		}
	}

	/** @return the current mobile index, or null if it cannot be read */
	private static byte[] readIndex(File mobile) {
		try {
			return Files.readAllBytes(new File(mobile, "index.html").toPath());
		} catch (IOException e) {
			return null;
		}
	}

	/** After a failed build: the page delivered with the project comes back, what the build wrote goes, but the assets. */
	static void restoreIndex(File mobile, byte[] delivered) {
		var files = mobile.listFiles();
		if (files != null) {
			for (var file : files) {
				if (!file.getName().equals("assets")) {
					FileUtils.deleteQuietly(file);
				}
			}
		}
		if (delivered != null) {
			try {
				Files.createDirectories(mobile.toPath());
				Files.write(new File(mobile, "index.html").toPath(), delivered);
			} catch (IOException e) {
				warn("Application build: unable to restore " + mobile + "/index.html", e);
			}
		}
	}

	private static synchronized ExecutorService executor() {
		if (executor == null) {
			executor = Executors.newSingleThreadExecutor(runnable -> {
				var thread = new Thread(runnable, "ApplicationBuilds");
				thread.setDaemon(true);
				return thread;
			});
		}
		return executor;
	}

	private static synchronized ScheduledExecutorService renewer() {
		if (renewer == null) {
			renewer = Executors.newSingleThreadScheduledExecutor(runnable -> {
				var thread = new Thread(runnable, "ApplicationBuilds lock");
				thread.setDaemon(true);
				return thread;
			});
		}
		return renewer;
	}

	private static synchronized ScheduledExecutorService frontendScheduler() {
		if (frontendScheduler == null) {
			frontendScheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
				var thread = new Thread(runnable, "ApplicationBuilds frontend delay");
				thread.setDaemon(true);
				return thread;
			});
		}
		return frontendScheduler;
	}

	private static void info(String message) {
		if (Engine.logEngine != null) {
			Engine.logEngine.info(message);
		}
	}

	private static void error(String message) {
		if (Engine.logEngine != null) {
			Engine.logEngine.error(message);
		}
	}

	private static void warn(String message, Throwable t) {
		if (Engine.logEngine != null) {
			Engine.logEngine.warn(message, t);
		}
	}
}
