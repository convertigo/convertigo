/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.scheduler;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.beans.scheduler.JobGroupJob;
import com.twinsoft.convertigo.beans.scheduler.SchedulerXML;
import com.twinsoft.convertigo.beans.scheduler.SequenceConvertigoJob;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.scheduler.List;
import com.twinsoft.convertigo.engine.util.XMLUtils;

/**
 * The scheduler configuration of a workspace that has never saved one is empty: reloading it, for instance after a
 * refused request, does not fail on the missing file.
 */
public class SchedulerManagerLoadTest {
	private String previousConfigurationPath;
	private Path configuration;

	@Before public void workspace() throws Exception {
		Engine.logEngine = org.apache.log4j.Logger.getLogger("scheduler-manager-load-test");
		previousConfigurationPath = Engine.CONFIGURATION_PATH;
		configuration = Files.createTempDirectory("convertigo-scheduler-test-");
		Engine.CONFIGURATION_PATH = configuration.toString();
	}

	@After public void reset() throws Exception {
		Engine.CONFIGURATION_PATH = previousConfigurationPath;
		Files.deleteIfExists(configuration.resolve("scheduler.xml"));
		Files.deleteIfExists(configuration);
	}

	@Test public void missingFileGivesAnEmptyConfiguration() throws Exception {
		var manager = new SchedulerManager(false);
		var changed = new SchedulerXML();
		changed.addJob(job("unsaved"));
		manager.setSchedulerXML(changed);

		manager.load();

		assertNotNull(manager.getSchedulerXML());
		assertTrue(manager.getSchedulerXML().getJobs().isEmpty());
	}

	@Test public void savedFileIsReloaded() throws Exception {
		var manager = new SchedulerManager(false);
		var saved = new SchedulerXML();
		saved.addJob(job("saved"));
		manager.setSchedulerXML(saved);
		assertTrue(manager.saveWithResult());
		manager.getSchedulerXML().addJob(job("unsaved"));

		manager.load();

		assertEquals(1, manager.getSchedulerXML().getJobs().size());
		assertNotNull(manager.getSchedulerXML().getJob("saved"));
	}

	/** The administration saves the parameters it lists: an empty value that is not listed is lost. */
	@Test public void emptyParameterValuesAreListed() throws Exception {
		var previousApp = Engine.theApp;
		try {
			Engine.theApp = new Engine();
			Engine.theApp.schedulerManager = new SchedulerManager(false);
			var job = new SequenceConvertigoJob();
			job.setName("sequence");
			job.setParameters(Map.of("text", new String[] { "", "01000" }));
			var configuration = new SchedulerXML();
			configuration.addJob(job);
			Engine.theApp.schedulerManager.setSchedulerXML(configuration);
			var document = XMLUtils.createDom();
			document.appendChild(document.createElement("admin"));
			var request = (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(),
					new Class<?>[] { HttpServletRequest.class }, (proxy, method, arguments) -> null);

			new List() {
				void render() throws Exception {
					getServiceResult(request, document);
				}
			}.render();

			var values = document.getElementsByTagName("value");
			assertEquals(2, values.getLength());
			assertEquals("", values.item(0).getTextContent());
			assertEquals("01000", values.item(1).getTextContent());
		} finally {
			Engine.theApp = previousApp;
		}
	}

	private static JobGroupJob job(String name) {
		var job = new JobGroupJob();
		job.setName(name);
		return job;
	}
}
