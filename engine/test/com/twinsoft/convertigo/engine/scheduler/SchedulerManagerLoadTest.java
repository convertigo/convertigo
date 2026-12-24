/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.scheduler;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Stream;

import jakarta.servlet.http.HttpServletRequest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Document;

import com.twinsoft.convertigo.beans.scheduler.JobGroupJob;
import com.twinsoft.convertigo.beans.scheduler.SchedulerXML;
import com.twinsoft.convertigo.beans.scheduler.SequenceConvertigoJob;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.scheduler.CreateScheduledElements;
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

			var values = list().getElementsByTagName("value");
			assertEquals(2, values.getLength());
			assertEquals("", values.item(0).getTextContent());
			assertEquals("01000", values.item(1).getTextContent());
		} finally {
			Engine.theApp = previousApp;
		}
	}

	/** The switch of the administration, in its current form and in the one of the console up to 8.4.9. */
	@Test public void theSwitchChangesTheStateOnly() throws Exception {
		withJobs(manager -> {
			edit("sequence", SEQUENCE, "stateOnly", "true");
			edit("group", GROUP, "stateOnly", "true");
			assertStateOnly(manager, false);

			// the whole row of the list, with its objects as texts and its members in a single one
			var row = new String[] { "name", "sequence", "description", "changed", "category", "jobs", "info", "URL", "export", "false",
					"project", "Changed", "context", "", "writeOutput", "true", "sequence", "Changed", "enabled", "true",
					"parameter", "[object Object]", "parameterMap", "[object Object]" };
			edit("sequence", SEQUENCE, row);
			edit("group", GROUP, "name", "group", "description", "", "category", "jobs", "info", "serial", "export", "false",
					"parallelJob", "1", "jobsname", "other,sequence", "enabled", "true");
			assertStateOnly(manager, true);
		});
	}

	/** A form sends the whole job: what it leaves out is removed. */
	@Test public void anEditionReplacesTheParametersAndTheMembers() throws Exception {
		var sequence = new String[] { "name", "sequence", "description", "", "project", "Sample", "context", "", "writeOutput", "false",
				"sequence", "Run" };
		var group = new String[] { "name", "group", "description", "", "parallelJob", "2" };
		withJobs(manager -> {
			edit("sequence", SEQUENCE, with(sequence, "parameters", "0", "requestable_parameter_list", "c", "requestable_parameter_list", "d"));
			assertArrayEquals(new String[] { "c", "d" }, parameters(manager).get("list"));
			edit("sequence", SEQUENCE, with(sequence, "parameters", "Case"));
			assertEquals(Set.of("__testcase"), parameters(manager).keySet());
			edit("sequence", SEQUENCE, with(sequence, "parameters", "0"));
			assertTrue(parameters(manager).isEmpty());
			edit("group", GROUP, with(group, "jobsname", "sequence"));
			assertEquals(1, group(manager).getJobGroup().size());
		});
		// nothing for a target without variables, and nothing or an empty name for a group without members
		withJobs(manager -> {
			edit("sequence", SEQUENCE, sequence);
			assertTrue(parameters(manager).isEmpty());
			edit("group", GROUP, group);
			assertTrue(group(manager).getJobGroup().isEmpty());
			assertEquals(2, group(manager).getParallelJob());
		});
		withJobs(manager -> {
			edit("group", GROUP, with(group, "jobsname", ""));
			assertTrue(group(manager).getJobGroup().isEmpty());
		});
	}

	/** Two administrators save at the same moment, while another one lists the elements. */
	@Test public void elementsSavedAtTheSameTimeAreAllKept() throws Exception {
		var previousApp = Engine.theApp;
		try {
			Engine.theApp = new Engine();
			var manager = Engine.theApp.schedulerManager = new SchedulerManager(false);
			manager.setSchedulerXML(new SchedulerXML());
			var errors = new ConcurrentLinkedQueue<Exception>();
			var start = new CountDownLatch(1);
			var threads = new ArrayList<Thread>();
			for (var name : new String[] { "a", "b" }) {
				var thread = new Thread(() -> {
					for (int i = 0; i < 100; i++) {
						try {
							start.await();
							send("type", "schedulerNewScheduleCron", "name", name + i, "description", "", "enabled", "true",
									"cron", "0 0 0 * * ?");
						} catch (Exception e) {
							errors.add(e);
						}
					}
				});
				threads.add(thread);
				thread.start();
			}
			start.countDown();
			while (threads.stream().anyMatch(Thread::isAlive)) {
				try {
					list();
				} catch (Exception e) {
					errors.add(e);
				}
			}

			manager.load();
			assertEquals("saved elements, with the errors " + errors, 200, manager.getSchedulerXML().getSchedules().size());
			assertTrue(errors.toString(), errors.isEmpty());
		} finally {
			Engine.theApp = previousApp;
		}
	}

	private static final String SEQUENCE = "schedulerNewSequenceConvertigoJob";
	private static final String GROUP = "schedulerNewJobGroupJob";

	private interface Check {
		void accept(SchedulerManager manager) throws Exception;
	}

	/** Two sequence jobs, one with parameters, and a group of both. */
	private static void withJobs(Check check) throws Exception {
		var configuration = new SchedulerXML();
		var group = job("group");
		for (var name : new String[] { "sequence", "other" }) {
			var sequence = new SequenceConvertigoJob();
			sequence.setName(name);
			sequence.setProjectName("Sample");
			sequence.setSequenceName("Run");
			sequence.setParameters(Map.of("list", new String[] { "a", "b" }));
			configuration.addJob(sequence);
			group.addJob(sequence);
		}
		configuration.addJob(group);
		var previousApp = Engine.theApp;
		try {
			Engine.theApp = new Engine();
			Engine.theApp.schedulerManager = new SchedulerManager(false);
			Engine.theApp.schedulerManager.setSchedulerXML(configuration);
			check.accept(Engine.theApp.schedulerManager);
		} finally {
			Engine.theApp = previousApp;
		}
	}

	private static void assertStateOnly(SchedulerManager manager, boolean enabled) {
		var sequence = (SequenceConvertigoJob) manager.getSchedulerXML().getJob("sequence");
		assertEquals(enabled, sequence.isEnable());
		assertEquals("Sample", sequence.getProjectName());
		assertEquals("Run", sequence.getSequenceName());
		assertFalse(sequence.isWriteOutput());
		assertArrayEquals(new String[] { "a", "b" }, parameters(manager).get("list"));
		assertEquals(enabled, group(manager).isEnable());
		assertEquals(2, group(manager).getJobGroup().size());
	}

	private static String[] with(String[] fields, String... more) {
		return Stream.concat(Stream.of(fields), Stream.of(more)).toArray(String[]::new);
	}

	private static Map<String, String[]> parameters(SchedulerManager manager) {
		return ((SequenceConvertigoJob) manager.getSchedulerXML().getJob("sequence")).getParameters();
	}

	private static JobGroupJob group(SchedulerManager manager) {
		return (JobGroupJob) manager.getSchedulerXML().getJob("group");
	}

	/** Sends an edition to the service: the job is disabled unless the fields tell its state. */
	private static void edit(String name, String type, String... fields) throws Exception {
		var state = Arrays.asList(fields).contains("enabled") ? new String[0] : new String[] { "enabled", "false" };
		send(with(with(fields, state), "edit", "true", "exname", name, "type", type));
	}

	/** Sends the fields to the service, each with its value. */
	private static void send(String... fields) throws Exception {
		var sent = new HashMap<String, String[]>();
		for (int i = 0; i < fields.length; i += 2) {
			sent.merge(fields[i], new String[] { fields[i + 1] }, SchedulerManagerLoadTest::with);
		}
		var request = (HttpServletRequest) Proxy.newProxyInstance(SchedulerManagerLoadTest.class.getClassLoader(),
				new Class<?>[] { HttpServletRequest.class }, (proxy, method, arguments) -> switch (method.getName()) {
				case "getParameter" -> sent.containsKey(arguments[0]) ? sent.get(arguments[0])[0] : null;
				case "getParameterValues" -> sent.get(arguments[0]);
				case "getParameterNames" -> Collections.enumeration(sent.keySet());
				default -> null;
				});
		var document = XMLUtils.createDom();
		document.appendChild(document.createElement("admin"));
		new CreateScheduledElements() {
			void render() throws Exception {
				getServiceResult(request, document);
			}
		}.render();
	}

	private static Document list() throws Exception {
		var document = XMLUtils.createDom();
		document.appendChild(document.createElement("admin"));
		var request = (HttpServletRequest) Proxy.newProxyInstance(SchedulerManagerLoadTest.class.getClassLoader(),
				new Class<?>[] { HttpServletRequest.class }, (proxy, method, arguments) -> null);
		new List() {
			void render() throws Exception {
				getServiceResult(request, document);
			}
		}.render();
		return document;
	}

	private static JobGroupJob job(String name) {
		var job = new JobGroupJob();
		job.setName(name);
		return job;
	}
}
