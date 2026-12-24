/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.beans.flow;

import static org.junit.Assert.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.variables.RequestableVariable;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.enums.Accessibility;
import com.twinsoft.convertigo.engine.flow.FlowEngineBridge;
import com.twinsoft.convertigo.engine.flow.FlowGenericView;

/**
 * The variables of a Flow follow the inputs its header declares: what a key removed from an input left on its
 * variable goes with it, and an inputs entry emptied of its last input leaves no variable. A header without an
 * inputs entry does not rule the variables, which stay as they are. Shown by the synchronization a request and the
 * tree of a Studio trigger, with the actual library, and by the generic view the test platform lists a project with.
 */
public class FlowDeclaredInputsSyncTest {
	private static final String BODY = "function Orders({ input, config, result }) {\n  return result\n}\n";
	private static final Map<String, Project> projects = new HashMap<String, Project>();
	private Engine previous;

	@BeforeClass
	public static void initializeLogging() {
		Engine.logBeans = Engine.logEngine = Engine.logContext = Engine.logContextManager = Engine.logDatabaseObjectManager
				= Engine.logAdmin = Logger.getLogger("flow-declared-inputs-sync-test");
	}

	@Before
	public void installEngine() throws Exception {
		EnginePropertiesManager.initProperties();
		previous = Engine.theApp;
		Engine.theApp = new Engine();
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager() {
			{
				// a default text is compiled for its global symbols
				symbolsProperties = new Properties();
			}

			@Override
			public Project getOriginalProjectByName(String name, boolean checkOpenable) throws EngineException {
				var project = projects.get(name);
				if (project == null) {
					throw new EngineException("No project " + name);
				}
				return project;
			}
		};
		// the loaded projects, which the bridge walks for the context of a request
		var loaded = DatabaseObjectsManager.class.getDeclaredField("projects");
		loaded.setAccessible(true);
		loaded.set(Engine.theApp.databaseObjectsManager, projects);
	}

	@After
	public void restoreEngine() {
		Engine.theApp = previous;
		projects.clear();
	}

	private static String source(String header) {
		return "const _flow = " + header + "\n" + BODY;
	}

	/** A Flow of a loaded project beside the library the synchronization runs. */
	private static Flow loaded(String name, String header) throws Exception {
		var root = System.getenv("FLOW_ENGINE_RESOURCE_ROOT");
		Assume.assumeTrue("FLOW_ENGINE_RESOURCE_ROOT is required", root != null && Files.isDirectory(Path.of(root)));
		var library = new Project() {
			@Override public String getDirPath() { return Path.of(root).getParent().toString(); }
		};
		library.setName(FlowEngineBridge.ENGINE_PROJECT);
		projects.put(library.getName(), library);
		var project = new Project();
		project.setName(name);
		projects.put(name, project);
		var flow = new Flow();
		flow.setName("Orders");
		project.add(flow);
		flow.setFlowSource(source(header));
		return flow;
	}

	private static RequestableVariable stored(Flow flow, String name, Object value, boolean required, String description) throws Exception {
		var variable = new RequestableVariable();
		variable.setName(name);
		variable.setValueOrNull(value);
		variable.setRequired(required);
		variable.setDescription(description);
		flow.addVariable(variable);
		return variable;
	}

	private interface Scenario {
		void run(String mode) throws Exception;
	}

	/** On a server, then in a Studio, where the library synchronizes the variables too before the bean does. */
	private static void inBothModes(Scenario scenario) throws Exception {
		var mode = Engine.class.getDeclaredField("bStudioMode");
		mode.setAccessible(true);
		boolean previousMode = mode.getBoolean(null);
		try {
			for (var studio : List.of(false, true)) {
				mode.setBoolean(null, studio);
				scenario.run(studio ? "Studio" : "Server");
			}
		} finally {
			mode.setBoolean(null, previousMode);
		}
	}

	private static List<String> names(Flow flow) {
		return flow.getVariablesList().stream().map(variable -> variable.getName()).toList();
	}

	@Test
	public void aKeyRemovedFromADeclaredInputLeavesNothingOnItsVariable() throws Exception {
		inBothModes(mode -> {
			var flow = loaded("RemovedKeys" + mode, "{ sourceVersion: 3, inputs: { limit: { type: \"integer\", default: 10, required: true, description: \"Rows to read\" },"
					+ " zone: { type: \"string\", default: \"${zone=eu}\" } } }");
			assertEquals(List.of("limit", "zone"), names(flow));
			assertTrue(synchronizedWithSuccess(flow));
			var limit = flow.getVariable("limit");
			assertEquals("10", String.valueOf(limit.getValueOrNull()));
			assertTrue(limit.isRequired());
			assertEquals("Rows to read", limit.getDescription());
			assertEquals("eu", String.valueOf(flow.getVariable("zone").getValueOrNull()));

			flow.setFlowSource(source("{ sourceVersion: 3, inputs: { limit: { type: \"string\" }, zone: { type: \"string\" } } }"));
			assertEquals(List.of("limit", "zone"), names(flow));
			assertTrue(synchronizedWithSuccess(flow));
			assertSame("the variable is updated where it stands", limit, flow.getVariable("limit"));
			assertNull("a default value removed from the header is no more the default value of the variable", limit.getValueOrNull());
			assertFalse(limit.isRequired());
			assertEquals("Flow input limit", limit.getDescription());
			assertNull(flow.getVariable("zone").getValueOrNull());
			assertNull("the text of a default value naming a symbol goes with it",
					((RequestableVariable) flow.getVariable("zone")).getCompilablePropertySourceValue("value"));

			// what the header says again is set again
			flow.setFlowSource(source("{ sourceVersion: 3, inputs: { limit: { type: \"integer\", default: 5 }, zone: { type: \"string\" } } }"));
			assertEquals("5", String.valueOf(flow.getVariable("limit").getValueOrNull()));
		});
	}

	@Test
	public void theLastInputRemovedFromTheHeaderLeavesNoVariable() throws Exception {
		inBothModes(mode -> {
			var flow = loaded("LastInput" + mode, "{ sourceVersion: 3, inputs: { customer: { type: \"string\" }, limit: { type: \"integer\", default: 10 } } }");
			assertEquals(List.of("customer", "limit"), names(flow));
			flow.setFlowSource(source("{ sourceVersion: 3, inputs: { limit: { type: \"integer\", default: 10 } } }"));
			assertEquals(List.of("limit"), names(flow));
			// what the tree of a Studio writes when the last input is deleted
			flow.setFlowSource(source("{ sourceVersion: 3, inputs: {} }"));
			assertEquals("an emptied inputs entry declares no input", List.of(), names(flow));
			assertTrue(synchronizedWithSuccess(flow));
			assertFalse(flow.hasVariables());
		});
	}

	@Test
	public void aHeaderWithoutInputsLeavesTheVariablesAsTheyAre() throws Exception {
		inBothModes(mode -> {
			// the synchronization is live here: a declared input becomes a variable
			assertEquals(List.of("limit"), names(loaded("Live" + mode, "{ sourceVersion: 3, inputs: { limit: { type: \"string\" } } }")));
			for (var header : List.of(
					// the header a Flow is born with, and headers that say other things than inputs
					"{ sourceVersion: 3 }",
					"{ sourceVersion: 3, accessibility: \"public\" }",
					"{ sourceVersion: 3, accessibility: \"public\", config: { inputs: {} } }")) {
				var flow = loaded("NativeOnly" + mode, "{ sourceVersion: 3 }");
				var customer = stored(flow, "customer", "Ada", true, "Customer to bill");
				var rows = stored(flow, "rows", null, false, "Rows");
				flow.setFlowSource(source(header) + "// read again\n");
				assertEquals(header, List.of("customer", "rows"), names(flow));
				assertTrue(header + ": the header was synchronized", synchronizedWithSuccess(flow));
				if (header.contains("accessibility")) assertEquals(header, Accessibility.Public, flow.getAccessibility());
				assertSame(header, customer, flow.getVariable("customer"));
				assertSame(header, rows, flow.getVariable("rows"));
				assertEquals(header, "Ada", customer.getValueOrNull());
				assertTrue(header, customer.isRequired());
				assertEquals(header, "Customer to bill", customer.getDescription());
				assertNull(header, rows.getValueOrNull());
				assertEquals(header, "Rows", rows.getDescription());
			}
			// A header the static reader is not certain of (let instead of const) keeps the variables too, even with an
			// empty inputs entry the library reads: nothing tells with certainty that this header rules them.
			var uncertain = loaded("Uncertain" + mode, "{ sourceVersion: 3 }");
			stored(uncertain, "customer", "Ada", true, "Customer to bill");
			uncertain.setFlowSource("let _flow = { sourceVersion: 3, accessibility: \"public\", inputs: {} }\n" + BODY);
			assertEquals(List.of("customer"), names(uncertain));
			assertTrue(synchronizedWithSuccess(uncertain));
			assertEquals(Accessibility.Public, uncertain.getAccessibility());
		});
	}

	@Test
	public void theFormerInputEntryLeavesTheVariablesAsBefore() throws Exception {
		inBothModes(mode -> {
			// emptied: the variables of the Flow stay, and reading its header does not change the Flow
			var emptied = loaded("FormerEmptied" + mode, "{ sourceVersion: 3 }");
			var held = List.of(stored(emptied, "customer", "Ada", true, "Customer to bill"), stored(emptied, "rows", null, false, "Rows"),
					stored(emptied, "zone", "eu", false, "Zone"), stored(emptied, "limit", "10", true, "Rows to read"));
			emptied.setFlowSource(source("{ sourceVersion: 3, input: {} }"));
			justLoaded(emptied);
			assertEquals(List.of("customer", "rows", "zone", "limit"), names(emptied));
			assertTrue(synchronizedWithSuccess(emptied));
			for (var variable : held) assertSame(variable, emptied.getVariable(variable.getName()));
			assertEquals("Ada", held.get(0).getValueOrNull());
			assertTrue(held.get(0).isRequired());
			assertEquals("Customer to bill", held.get(0).getDescription());
			assertEquals("10", held.get(3).getValueOrNull());
			assertFalse("reading an emptied input entry does not change the Flow", emptied.hasChanged);

			// declared without default value, required or description: what its variable holds stays
			var declared = loaded("FormerDeclared" + mode, "{ sourceVersion: 3 }");
			var customer = stored(declared, "customer", "Ada", true, "Customer to bill");
			declared.setFlowSource(source("{ sourceVersion: 3, input: { customer: { type: \"string\" } } }"));
			justLoaded(declared);
			assertEquals(List.of("customer"), names(declared));
			assertTrue(synchronizedWithSuccess(declared));
			assertSame(customer, declared.getVariable("customer"));
			assertEquals("Ada", customer.getValueOrNull());
			assertTrue(customer.isRequired());
			assertEquals("Customer to bill", customer.getDescription());
			assertFalse("reading an input entry its variable already follows does not change the Flow", declared.hasChanged);
		});
	}

	@Test
	public void theInputsReadFromTheSourceAreNoChangeToSave() throws Exception {
		inBothModes(mode -> {
			// its stored variables are not those of its source: one is gone, one differs, one is new
			var flow = loaded("Reading" + mode, "{ sourceVersion: 3 }");
			stored(flow, "gone", "x", false, "Gone");
			stored(flow, "customer", "Ada", true, "Customer to bill");
			flow.setFlowSource(source("{ sourceVersion: 3, inputs: { customer: { type: \"string\" }, limit: { type: \"string\" } } }"));
			justLoaded(flow);
			assertEquals(List.of("customer", "limit"), names(flow));
			assertTrue(synchronizedWithSuccess(flow));
			assertFalse("nobody changed the Flow", flow.hasChanged);
			// a change not saved stays one
			justLoaded(flow);
			flow.hasChanged = true;
			stored(flow, "gone", "x", false, "Gone");
			assertEquals(List.of("customer", "limit"), names(flow));
			assertTrue(flow.hasChanged);
		});
	}

	/** As a Flow just loaded: its header is read at the first use of its variables, and nothing has changed it yet. */
	private static void justLoaded(Flow flow) throws Exception {
		var field = Flow.class.getDeclaredField("inputSync");
		field.setAccessible(true);
		field.set(flow, null);
		flow.hasChanged = false;
	}

	/** Whether the last synchronization of the Flow read its current source with success. */
	private static boolean synchronizedWithSuccess(Flow flow) throws Exception {
		var field = Flow.class.getDeclaredField("inputSync");
		field.setAccessible(true);
		var state = field.get(flow);
		if (state == null) return false;
		var succeeded = state.getClass().getDeclaredMethod("succeeded");
		succeeded.setAccessible(true);
		var source = state.getClass().getDeclaredMethod("source");
		source.setAccessible(true);
		return (Boolean) succeeded.invoke(state) && flow.getFlowSource().equals(source.invoke(state));
	}

	@Test
	public void theGenericViewShowsWhatASynchronizationWouldLeave() throws Exception {
		var cleared = new Flow();
		cleared.setName("Cleared");
		cleared.setFlowSource(source("{ sourceVersion: 3, inputs: { limit: { type: \"string\" }, customer: { type: \"string\", default: \"Ada\" } } }"));
		var limit = stored(cleared, "limit", "10", true, "Rows to read");
		var emptied = new Flow();
		emptied.setName("Emptied");
		emptied.setFlowSource(source("{ sourceVersion: 3, inputs: {} }"));
		stored(emptied, "limit", "10", false, "Rows to read");
		stored(emptied, "__internal", "kept", false, "Not an input");
		var nativeOnly = new Flow();
		nativeOnly.setName("NativeOnly");
		nativeOnly.setFlowSource(source("{ sourceVersion: 3 }"));
		var customer = stored(nativeOnly, "customer", "Ada", true, "Customer to bill");
		var formerEmptied = new Flow();
		formerEmptied.setName("FormerEmptied");
		formerEmptied.setFlowSource(source("{ sourceVersion: 3, input: {} }"));
		var formerLimit = stored(formerEmptied, "limit", "10", false, "Rows to read");
		var former = new Flow();
		former.setName("Former");
		former.setFlowSource(source("{ sourceVersion: 3, input: { customer: { type: \"string\" } } }"));
		stored(former, "customer", "Ada", true, "Customer to bill");
		long calls = FlowEngineBridge.syncInputsAttempts();
		try (var view = FlowGenericView.open()) {
			var shown = cleared.getVariable("limit");
			assertNotSame(limit, shown);
			assertNull("a default value the header does not declare is not shown", shown.getValueOrNull());
			assertFalse(shown.isRequired());
			assertEquals("Flow input limit", shown.getDescription());
			assertEquals("Ada", cleared.getVariable("customer").getValueOrNull());
			assertEquals("an emptied inputs entry shows no input", List.of("__internal"), names(emptied));
			assertEquals(List.of("customer"), names(nativeOnly));
			assertSame("a header without inputs shows the stored variables", customer, nativeOnly.getVariable("customer"));
			assertSame("an emptied former input entry shows the stored variables", formerLimit, formerEmptied.getVariable("limit"));
			var formerShown = former.getVariable("customer");
			assertEquals("the former input entry shows what its variable holds", "Ada", formerShown.getValueOrNull());
			assertTrue(formerShown.isRequired());
			assertEquals("Customer to bill", formerShown.getDescription());
		}
		assertEquals(calls, FlowEngineBridge.syncInputsAttempts());
		// nothing was written: the stored variables are untouched
		assertEquals("10", limit.getValueOrNull());
		assertTrue(limit.isRequired());
		assertEquals("Rows to read", limit.getDescription());
	}
}
