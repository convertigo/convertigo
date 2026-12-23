/*
 * Copyright (c) 2001-2026 Convertigo SA.
 * Licensed under the GNU Affero General Public License, version 3 or later.
 */
package com.twinsoft.convertigo.engine.requesters;

import static org.junit.Assert.*;

import java.util.HashMap;
import java.util.Map;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Document;

import com.twinsoft.convertigo.beans.connectors.HttpConnector;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.sequences.GenericSequence;
import com.twinsoft.convertigo.beans.steps.SequenceStep;
import com.twinsoft.convertigo.beans.steps.XMLElementStep;
import com.twinsoft.convertigo.beans.transactions.XmlHttpTransaction;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.ContextManager;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EventManager;
import com.twinsoft.convertigo.engine.PluginsManager;
import com.twinsoft.convertigo.engine.cache.FileCacheManager;

/** A project of sequences only has no connector: its requests do not look for one. */
public class ProjectWithoutConnectorTest {
	private Project project;
	private Engine previousEngine;

	@Before
	public void setUp() throws Exception {
		Logger logger = Logger.getLogger(getClass());
		for (var field : Engine.class.getFields()) {
			if (field.getType() == Logger.class && field.get(null) == null) {
				field.set(null, logger);
			}
		}
		EnginePropertiesManager.initProperties();
		previousEngine = Engine.theApp;
		Engine.theApp = new Engine();
		Engine.theApp.cacheManager = new FileCacheManager();
		Engine.theApp.eventManager = new EventManager();
		Engine.theApp.contextManager = new ContextManager();
		Engine.theApp.contextManager.init();
		Engine.theApp.pluginsManager = new PluginsManager();
		project = new Project() {
			@Override public ClassLoader getProjectClassLoader() {
				return ProjectWithoutConnectorTest.class.getClassLoader();
			}
		};
		project.setName("SequencesOnly");
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager() {
			@Override public Project getOriginalProjectByName(String name, boolean checkOpenable) {
				return project.getName().equals(name) ? project : null;
			}
		};
	}

	@After
	public void tearDown() throws Exception {
		Engine.theApp.contextManager.destroy();
		Engine.theApp = previousEngine;
	}

	@Test(timeout = 15000)
	public void aSequenceIsCalledAgainInItsNamedContext() throws Exception {
		var ran = new XMLElementStep();
		ran.setNodeName("ran");
		ran.setOutput(true);
		sequence("Sub").add(ran);
		var main = sequence("Main");
		for (int i = 0; i < 3; i++) {
			var call = new SequenceStep();
			call.setName("Call" + i);
			call.setSourceSequence("SequencesOnly.Sub");
			call.setStepContextName("'kept'");
			call.setOutput(true);
			main.add(call);
		}
		var parameters = new HashMap<String, Object>(Map.of("__project", project.getName(), "__sequence", "Main"));
		var response = (Document) new InternalRequester(parameters).processRequest();
		assertEquals(3, response.getElementsByTagName("ran").getLength());
	}

	@Test
	public void aRequestIsRunInAContextThatExists() throws Exception {
		sequence("Sub");
		for (var servlet : new boolean[] { false, true }) {
			var context = context(Map.of("__sequence", "Sub"), servlet);
			assertEquals("Sub", context.sequenceName);
			assertNull(context.connectorName);
		}
	}

	@Test
	public void theDefaultConnectorIsStillNamed() throws Exception {
		var connector = new HttpConnector();
		connector.setName("main");
		connector.isDefault = true;
		project.add(connector);
		var transaction = new XmlHttpTransaction();
		transaction.setName("Read");
		connector.add(transaction);
		for (var servlet : new boolean[] { false, true }) {
			assertEquals("main", context(Map.of("__transaction", "Read"), servlet).connectorName);
		}
	}

	/** @return a context that already ran in the project, once this request has prepared it */
	private Context context(Map<String, String> parameters, boolean servlet) throws Exception {
		var input = new HashMap<String, Object>(parameters);
		input.put("__project", project.getName());
		var http = new InternalHttpServletRequest();
		var internal = new InternalRequester(input, http);
		GenericRequester requester = internal;
		if (servlet) {
			requester = new XmlServletRequester();
			requester.inputData = http;
		}
		requester.initInternalVariables();
		var context = new Context("session_kept");
		context.project = project;
		context.projectName = project.getName();
		requester.initContext(context);
		return context;
	}

	private GenericSequence sequence(String name) throws Exception {
		var sequence = new GenericSequence();
		sequence.setName(name);
		project.add(sequence);
		return sequence;
	}
}
