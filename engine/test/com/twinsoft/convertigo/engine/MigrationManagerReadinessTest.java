/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */

package com.twinsoft.convertigo.engine;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * The supervision reports convertigo.projects=KO until the projects of the workspace are loaded (#1263): a pod is
 * not ready for its readiness probe while the background jobs that load them have not all been added and finished.
 */
public class MigrationManagerReadinessTest {
	private Map<String, MigrationJob> jobs;

	@SuppressWarnings("unchecked")
	@Before
	public void reset() throws Exception {
		jobs = (Map<String, MigrationJob>) field("jobs").get(null);
		jobs.clear();
		field("jobsAdded").set(null, false);
		field("migrationStarted").set(null, false);
	}

	@After
	public void clear() throws Exception {
		reset();
	}

	/** A project whose loading job has started and is not finished, in a started engine. */
	private void loading(String projectName) throws Exception {
		jobs.put(projectName, new MigrationJob(projectName));
		field("jobsAdded").set(null, true);
		field("migrationStarted").set(null, true);
		previousEngine = Engine.theApp;
		previousEngineLogger = Engine.logEngine;
		previousDatabaseObjectManagerLogger = Engine.logDatabaseObjectManager;
		Engine.logEngine = Engine.logDatabaseObjectManager = Logger.getLogger("migration-manager-readiness-test");
		// the wait stops at once without an engine
		Engine.theApp = new Engine();
		engineReplaced = true;
	}

	private boolean engineReplaced;
	private Engine previousEngine;
	private Logger previousEngineLogger;
	private Logger previousDatabaseObjectManagerLogger;

	@After
	public void restoreEngine() {
		if (engineReplaced) {
			Engine.theApp = previousEngine;
			Engine.logEngine = previousEngineLogger;
			Engine.logDatabaseObjectManager = previousDatabaseObjectManagerLogger;
			engineReplaced = false;
		}
	}

	private static Field field(String name) throws Exception {
		Field field = MigrationManager.class.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}

	@Test
	public void projectsAreLoadingUntilTheirJobsAreAddedAndFinished() throws Exception {
		// before the migration thread adds its jobs (it waits for the engine to be started), the map is empty
		assertTrue(MigrationManager.isMigrationFinished());
		assertFalse(MigrationManager.areProjectsLoaded());

		MigrationJob first = new MigrationJob("first");
		MigrationJob second = new MigrationJob("second");
		jobs.put("first", first);
		jobs.put("second", second);
		field("jobsAdded").set(null, true);
		assertFalse(MigrationManager.areProjectsLoaded());

		first.isFinished = true;
		assertFalse(MigrationManager.areProjectsLoaded());
		second.isFinished = true;
		assertTrue(MigrationManager.areProjectsLoaded());
	}

	@Test(timeout = 10000)
	public void aLookupOutsideARequestFailsAtOnceForAProjectStillLoading() throws Exception {
		loading("loading");
		var manager = new DatabaseObjectsManager();
		Field projects = DatabaseObjectsManager.class.getDeclaredField("projects");
		projects.setAccessible(true);
		projects.set(manager, new HashMap<>());
		long start = System.nanoTime();
		try {
			// as a loop over all the projects does (projects list, FullSync policy, pools): no wait
			manager.getOriginalProjectByName("loading", false);
			fail("A project still loading must not be returned");
		} catch (EngineException e) {
			assertTrue(String.valueOf(e.getMessage()), String.valueOf(e.getMessage()).contains("migration"));
		}
		assertTrue("waited", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 1000);
	}

	@Test(timeout = 10000)
	public void aRequestWaitsForItsProjectStillLoading() throws Exception {
		loading("loading");
		var job = jobs.get("loading");
		var finisher = new Thread(() -> {
			try {
				Thread.sleep(500);
			} catch (InterruptedException e) {
				return;
			}
			job.isFinished = true;
		});
		long start = System.nanoTime();
		finisher.start();
		MigrationManager.waitProjectForRequest("loading");
		assertTrue("not waited", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) >= 400);
		assertTrue("not loaded", MigrationManager.isProjectMigrated("loading"));
		finisher.join();
		assertTrue("permit kept", MigrationManager.waitingRequests.availablePermits() == MigrationManager.MAX_WAITING_REQUESTS);
	}

	@Test(timeout = 10000)
	public void aRequestBeyondTheWaitingOnesDoesNotWait() throws Exception {
		loading("loading");
		MigrationManager.waitingRequests.acquire(MigrationManager.MAX_WAITING_REQUESTS);
		try {
			long start = System.nanoTime();
			MigrationManager.waitProjectForRequest("loading");
			assertTrue("waited", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 1000);
			assertFalse(MigrationManager.isProjectMigrated("loading"));
		} finally {
			MigrationManager.waitingRequests.release(MigrationManager.MAX_WAITING_REQUESTS);
		}
	}

	@Test
	public void theJobsCanBeReadWhileTheyAreAdded() throws Exception {
		AtomicReference<Throwable> failure = new AtomicReference<>();
		Thread reader = new Thread(() -> {
			try {
				for (int i = 0; i < 20000; i++) {
					MigrationManager.areProjectsLoaded();
				}
			} catch (Throwable t) {
				failure.set(t);
			}
		});
		reader.start();
		for (int i = 0; i < 20000; i++) {
			jobs.put("project" + i, new MigrationJob("project" + i));
		}
		reader.join();
		assertTrue(String.valueOf(failure.get()), failure.get() == null);
	}
}
