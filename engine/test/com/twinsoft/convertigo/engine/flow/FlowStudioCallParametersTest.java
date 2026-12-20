/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.flow;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.apache.commons.io.FileUtils;
import org.apache.log4j.Logger;
import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.DatabaseObject.ExportOption;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.beans.flow.FlowEngine;
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.admin.services.studio.properties.Get;
import com.twinsoft.convertigo.engine.sessions.RequestScopedHttpSession;
import com.twinsoft.convertigo.engine.util.XMLUtils;

/**
 * The call of a page to a script-based requestable, as the web Studio shows it: the objects of the tree of a real
 * project (the bridge with its caches, the engine library, the frontend builder) and their properties as the
 * properties service answers them. The name of a parameter proposes the inputs the requestable declares, each with
 * its type and its default, and takes a typed name as well; the value of a parameter named after a number input is
 * edited as a number; the call shows the schema of the result, the one learned once a developer ran the requestable.
 * All of it holds for the objects a change of the page answers, which replace those of the tree in the Studio: a
 * parameter added or renamed there proposed nothing.
 *
 * Needs the engine library with its classes compiled, as its tests compile them (FLOW_ENGINE_RESOURCE_ROOT, a _flow
 * folder of lib_flow_engine), and the frontend builder with its packages: lib_flow_frontbuilder_svelte beside the
 * library, or the _flow/frontbuilder/svelte folder FLOW_FRONTBUILDER_RESOURCE_ROOT names.
 */
public class FlowStudioCallParametersTest {
	private static final String PROJECT = "PageProof";
	private static final String PAGE = "_flow/frontbuilder/svelte/model/PageProof/src/routes/+page.flow.svelte";
	/** Its result is what a run gives it: its code tells nothing of it. It reads an input its header does not declare. */
	private static final String REPLAY = String.join("\n",
			"const _flow = { sourceVersion: 3, inputs: { minTotal: { type: \"number\", default: 0 }, limit: { type: \"integer\", default: 10 } } }",
			"",
			"function Replay({ input, config, result }) {",
			"  return JSON.parse(input.payload)",
			"}",
			"");

	private Engine previous;
	private AuthenticatedSessionManager previousSessionManager;
	private boolean previousStudioMode;
	private final Map<Field, Object> loggers = new HashMap<>();
	private Path folder;
	private Project project;
	private FlowEngine owner;
	private Flow replay;

	/** The properties of an object, as studio.properties.Get answers them. */
	private static final class StudioProperties extends Get {
		JSONObject of(DatabaseObject dbo) throws Exception {
			var props = new JSONObject();
			var element = dbo.toXml(XMLUtils.getDefaultDocumentBuilder().newDocument(), ExportOption.bIncludeBlackListedElements,
					ExportOption.bIncludeCompiledValue, ExportOption.bIncludeDisplayName, ExportOption.bIncludeEditorClass,
					ExportOption.bIncludeShortDescription, ExportOption.bHidePassword);
			for (var node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
				if (node instanceof Element property && property.getNodeName().equals("property")) {
					addDboProperties(dbo, props, property);
				}
			}
			addInfosProperties(dbo, props);
			return props;
		}
	}

	@Before
	public void create() throws Exception {
		var library = System.getenv("FLOW_ENGINE_RESOURCE_ROOT");
		Assume.assumeTrue("Set FLOW_ENGINE_RESOURCE_ROOT for the real provider", library != null);
		var libraryDirectory = new File(library).getAbsoluteFile().getParentFile();
		// The frontend builder beside the library, as a workspace places them: the tests that count the folders a
		// project depends on run with the same variables. FLOW_FRONTBUILDER_RESOURCE_ROOT names another one.
		var given = System.getenv("FLOW_FRONTBUILDER_RESOURCE_ROOT");
		var builder = given != null ? new File(given).getAbsolutePath()
				: new File(libraryDirectory.getParentFile(), "lib_flow_frontbuilder_svelte/_flow/frontbuilder/svelte").getAbsolutePath();
		Assume.assumeTrue("No frontend builder with its packages beside the library: set FLOW_FRONTBUILDER_RESOURCE_ROOT",
				new File(builder, "node_modules").isDirectory());
		// the classes of the library, which read the scripts: a project gets them by its reference to the library
		var classes = new File(libraryDirectory, "libs/build/classes");
		Assume.assumeTrue("Run the tests of the library once (tools/run-tests.sh): they compile its classes",
				new File(classes, "com/convertigo/libflowengine/FlowScriptV3Reader.class").isFile());
		var referenced = new URLClassLoader(new URL[] { classes.toURI().toURL() }, getClass().getClassLoader());
		previous = Engine.theApp;
		previousSessionManager = Engine.authenticatedSessionManager;
		previousStudioMode = Engine.isStudioMode();
		for (var field : Engine.class.getFields()) {
			if (Modifier.isStatic(field.getModifiers()) && field.getType() == Logger.class) {
				loggers.put(field, field.get(null));
				field.set(null, Logger.getLogger("call-parameters-test"));
			}
		}
		EnginePropertiesManager.initProperties();
		Engine.theApp = new Engine();
		folder = Files.createTempDirectory("call-parameters-");
		FlowAuthoringDiskCache.use(new FlowAuthoringDiskCache(folder.resolve("cache"), FlowAuthoringDiskCache.DEFAULT_MAX_BYTES,
				"call-parameters-installation-key".getBytes(StandardCharsets.UTF_8)));

		var directory = folder.resolve(PROJECT).toFile();
		write("c8oProject.yaml", "↓" + PROJECT + " [core.Project]: \n");
		write("_flow/flows/Replay.flow.js", REPLAY);
		write(PAGE, String.join("\n",
				"<script module>export const _flow = { sourceVersion: 2 };</script><FlowComponent $$id=\"home\" label=\"Orders\">",
				"  <Variables>",
				"    <State $$id=\"state\" type=\"object\" />",
				"  </Variables>",
				"  <Events><OnMount $$id=\"load\"><Actions>",
				"    <CallSequence $$id=\"replay\" $$out=\"page.state\" requestable=\".Replay\"><Variables>"
						+ "<Variable $$id=\"byTotal\" name=\"minTotal\" type=\"number\" value=\"\" />"
						+ "<Variable $$id=\"fresh\" name=\"variable\" type=\"string\" value=\"\" />"
						+ "</Variables></CallSequence>",
				"  </Actions></OnMount></Events>",
				"  <Structure><Text $$id=\"title\" text=\"Orders\" /></Structure>",
				"</FlowComponent>",
				""));
		write("_flow/engine.yaml", String.join("\n", "version: 1", "engineQName: lib_flow_engine.Engine", "config:",
				"  frontbuilder:", "    svelte:", "      target: svelte5", "      resourceRoot: " + builder,
				"      modelPath: " + new File(directory, PAGE).getAbsolutePath(), ""));

		var provider = new Project() {
			@Override public File getDirFile() { return libraryDirectory; }
			@Override public String getDirPath() { return libraryDirectory.getAbsolutePath(); }
		};
		provider.setName("lib_flow_engine");
		project = new Project() {
			@Override public File getDirFile() { return directory; }
			@Override public String getDirPath() { return directory.getAbsolutePath(); }
			@Override public ClassLoader getProjectClassLoader() { return referenced; }
		};
		project.setName(PROJECT);
		owner = new FlowEngine();
		owner.setName("FlowEngine");
		project.add(owner);
		// the requestable the page calls: an object of the project, read from its file
		replay = new Flow();
		replay.setName("Replay");
		project.add(replay);
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager() {
			{
				symbolsProperties = new Properties();
			}

			@Override
			public Project getOriginalProjectByName(String name, boolean checkOpenable) {
				return "lib_flow_engine".equals(name) ? provider : PROJECT.equals(name) ? project : null;
			}

			@Override
			public Project getLoadedProjectByName(String name) {
				return PROJECT.equals(name) ? project : null;
			}

			@Override
			public List<String> getAllProjectNamesList(boolean checkOpenable) {
				return List.of(PROJECT);
			}
		};
		FlowEngineBridge.clearCaches();
	}

	@After
	public void remove() throws Exception {
		if (folder == null) {
			// not created: the library or the builder is not given
			return;
		}
		FlowAuthoringDiskCache.use(null);
		FlowEngineBridge.clearCaches();
		Flow.projectUnloaded(project);
		FileUtils.deleteDirectory(folder.toFile());
		EnginePropertiesManager.initProperties();
		studioMode(previousStudioMode);
		Engine.authenticatedSessionManager = previousSessionManager;
		Engine.theApp = previous;
		for (var logger : loggers.entrySet()) {
			logger.getKey().set(null, logger.getValue());
		}
	}

	private void write(String path, String content) throws Exception {
		var file = folder.resolve(PROJECT).resolve(path);
		Files.createDirectories(file.getParent());
		Files.writeString(file, content);
	}

	private static void studioMode(boolean studio) throws Exception {
		var mode = Engine.class.getDeclaredField("bStudioMode");
		mode.setAccessible(true);
		mode.setBoolean(null, studio);
	}

	/**
	 * The run of the requestable by a developer logged in to the administration, as the Execution tab of the Studio.
	 *
	 * @param payload the variable of the request the script reads, which its header does not declare
	 * @return its result
	 */
	private Map<?, ?> runAsDeveloper(String payload) throws Exception {
		studioMode(true);
		Engine.authenticatedSessionManager = new AuthenticatedSessionManager();
		var context = new Context("developer");
		context.project = project;
		context.projectName = PROJECT;
		context.httpSession = new RequestScopedHttpSession(null);
		Engine.authenticatedSessionManager.addAuthenticatedSession(context.httpSession,
				AuthenticatedSessionManager.toRoles(Role.WEB_ADMIN, Role.AUTHENTICATED));
		context.nativeInput = Map.of("payload", payload);
		replay.parseInputDocument(context);
		var answer = new FlowEngineBridge().run(replay, context, null, null);
		assertEquals(answer.toString(), Boolean.TRUE, answer.get("ok"));
		return (Map<?, ?>) answer.get("result");
	}

	/** The object of the tree of the project whose source names it by this id, as the Studio selects it. */
	private FlowVirtualObject object(String id) {
		var found = find(owner.getFlowVirtualChildren(), id);
		assertNotNull("no object " + id + " in the tree of the project", found);
		return found;
	}

	private static FlowVirtualObject find(List<DatabaseObject> objects, String id) {
		for (var candidate : objects) {
			if (candidate instanceof FlowVirtualObject virtual) {
				var definition = virtual.getDefinitionObject();
				if (definition != null && id.equals(definition.optString("id"))) {
					return virtual;
				}
				var found = find(virtual.getDatabaseObjectChildren(), id);
				if (found != null) {
					return found;
				}
			}
		}
		return null;
	}

	/** The property of an object the Properties panel shows, by its name. */
	private static JSONObject property(JSONObject properties, String name) throws Exception {
		for (var keys = properties.keys(); keys.hasNext();) {
			var property = properties.optJSONObject(String.valueOf(keys.next()));
			if (property != null && name.equals(property.optString("name"))) {
				return property;
			}
		}
		throw new AssertionError("no property " + name + " among " + properties);
	}

	/** The name of a parameter proposes the declared inputs, said with their type and default, and takes a typed name. */
	private static void assertProposesTheDeclaredInputs(String when, JSONObject name, String... others) throws Exception {
		var values = name.optJSONArray("values");
		assertNotNull(when + ": the name of a parameter proposes nothing: " + name, values);
		assertEquals(when + ": " + values, 2 + others.length, values.length());
		assertEquals(when, "minTotal", values.getJSONObject(0).getString("value"));
		assertEquals(when, "number, default 0", values.getJSONObject(0).getString("text"));
		assertEquals(when, "limit", values.getJSONObject(1).getString("value"));
		assertEquals(when, "integer, default 10", values.getJSONObject(1).getString("text"));
		for (int i = 0; i < others.length; i++) {
			// a name the requestable does not declare is kept among the proposals, without a label
			assertEquals(when, others[i], values.get(2 + i));
		}
		assertTrue(when + ": a typed name is not taken: " + name, name.optBoolean("freeText"));
		assertTrue(when + ": " + name.optString("shortDescription"), name.optString("shortDescription")
				.contains("Declared inputs: minTotal (number, default 0), limit (integer, default 10)."));
	}

	@Test
	public void aCallProposesTheDeclaredInputsAndShowsTheLearnedResultBeforeAndAfterAChangeOfThePage() throws Exception {
		var studio = new StudioProperties();
		var learned = folder.resolve(PROJECT).resolve("_flow/schemas/Replay/result.out.schema.json");

		// the page as its file describes it, before any run of the requestable
		var byTotal = studio.of(object("byTotal"));
		assertProposesTheDeclaredInputs("the saved page", property(byTotal, "name"));
		// what makes the panel of the web Studio edit it as a list that keeps a typed text (propertyEditors.js, proposesValues)
		assertEquals("the name of a parameter is not a text the panel edits", "java.lang.String", property(byTotal, "name").optString("class"));
		assertEquals("the name of a parameter is edited as a binding", "", property(byTotal, "name").optString("editorClass"));
		assertEquals("the value of a number input is not edited as a number", "number", property(byTotal, "value").optString("flowType"));
		assertProposesTheDeclaredInputs("the saved page, a name that is not declared", property(studio.of(object("fresh")), "name"), "variable");
		var schema = property(studio.of(object("replay")), "outputSchema");
		assertTrue("the call does not say how the schema of its result gets learned: " + schema,
				schema.optString("shortDescription").contains("once in the Execution tab")
						&& !schema.optString("shortDescription").contains("learned from its runs"));

		// A developer runs the requestable: the schema of its result is learned, and the call shows it at once. The
		// script received the variable its header does not declare.
		var result = runAsDeveloper("{\"orders\":[{\"id\":1,\"amount\":12.5}],\"count\":1}");
		assertEquals("the script did not receive the variable its header does not declare: " + result, 1, ((Number) result.get("count")).intValue());
		assertTrue("the run of the developer wrote no schema", Files.isRegularFile(learned));
		assertShowsTheLearnedResult("after the run of a developer", property(studio.of(object("replay")), "outputSchema"));
		// the run that follows completes the schema: the call shows the new field at once too
		runAsDeveloper("{\"orders\":[],\"count\":2,\"total\":12.5}");
		schema = property(studio.of(object("replay")), "outputSchema");
		assertShowsTheLearnedResult("after a second run", schema);
		var total = new JSONObject(schema.getString("value")).getJSONObject("properties").optJSONObject("total");
		assertTrue("the call does not show the field the second run added: " + schema, total != null && "number".equals(total.optString("type")));

		// "Apply" of another name in the Properties panel: the page becomes a working copy, and its objects in the
		// Studio are those the change answered
		assertTrue(object("fresh").setDynamicProperty("name", "limit"));
		var page = owner.getFrontendSource(new File(project.getDirFile(), PAGE).getAbsolutePath());
		assertTrue("the name of an integer input did not write its type: " + page,
				page.matches("(?s).*<Variable\\s+\\$\\$id=\"fresh\"[^>]*name=\"limit\"[^>]*type=\"integer\"[^>]*/>.*"));
		var renamed = studio.of(object("fresh"));
		assertProposesTheDeclaredInputs("after a change of the page", property(renamed, "name"));
		assertEquals("after a change of the page", "limit", property(renamed, "name").optString("value"));
		assertEquals("after a change of the page the value of an integer input is not edited as a number",
				"integer", property(renamed, "value").optString("flowType"));
		assertProposesTheDeclaredInputs("after a change of the page, another parameter", property(studio.of(object("byTotal")), "name"));
		assertShowsTheLearnedResult("after a change of the page", property(studio.of(object("replay")), "outputSchema"));

		// The name of the variable the script reads without declaring it is written and stays proposed: a warning, never
		// a refusal, since the run above received it.
		assertTrue(object("fresh").setDynamicProperty("name", "payload"));
		assertProposesTheDeclaredInputs("a name that is not declared", property(studio.of(object("fresh")), "name"), "payload");
		// The warning is in the answer of the tree request, which the agents read. The Studio shows it nowhere today:
		// its panels show no diagnostic of a page.
		var warning = diagnostic(new FlowEngineBridge().describeTree(owner), "FRONTEND_CALLSEQUENCE_VARIABLE_UNKNOWN");
		assertNotNull("the name that is not declared is not reported in the tree", warning);
		assertEquals(warning.toString(), "warning", warning.optString("severity"));
		assertTrue(warning.toString(), warning.optString("message").contains("\"payload\" is not an input declared by .Replay")
				&& warning.optString("message").contains("receives it as input.payload all the same"));

		// a run while the page is a working copy: the call shows what it learned, and the working copy is kept
		runAsDeveloper("{\"orders\":[],\"count\":3,\"page\":1}");
		schema = property(studio.of(object("replay")), "outputSchema");
		assertShowsTheLearnedResult("after a run with a working copy of the page", schema);
		assertTrue("the call of the working copy does not show the field the run added: " + schema,
				new JSONObject(schema.getString("value")).getJSONObject("properties").has("page"));
		assertEquals("the working copy of the page did not survive the run", "payload",
				property(studio.of(object("fresh")), "name").optString("value"));
	}

	/** The "Output schema" of the call: the result learned from the run, with its fields and their types, said as learned. */
	private static void assertShowsTheLearnedResult(String when, JSONObject schema) throws Exception {
		assertTrue(when + ", the call does not show the learned schema of its result: " + schema,
				schema.optString("shortDescription").contains("learned from its runs in the Studio"));
		var shown = new JSONObject(schema.getString("value"));
		assertEquals(when + ": " + shown, "number", shown.getJSONObject("properties").getJSONObject("orders").getJSONObject("items")
				.getJSONObject("properties").getJSONObject("amount").getString("type"));
		assertEquals(when + ": " + shown, "integer", shown.getJSONObject("properties").getJSONObject("count").getString("type"));
	}

	private static JSONObject diagnostic(Object node, String code) throws Exception {
		if (node instanceof JSONObject object) {
			if (code.equals(object.optString("code"))) {
				return object;
			}
			for (var keys = object.keys(); keys.hasNext();) {
				var value = object.opt(String.valueOf(keys.next()));
				// the definition and the information of an object of the tree are JSON texts
				if (value instanceof String text && text.contains(code) && (text.startsWith("{") || text.startsWith("["))) {
					value = text.startsWith("{") ? new JSONObject(text) : new JSONArray(text);
				}
				var found = diagnostic(value, code);
				if (found != null) {
					return found;
				}
			}
		} else if (node instanceof JSONArray array) {
			for (int i = 0; i < array.length(); i++) {
				var found = diagnostic(array.opt(i), code);
				if (found != null) {
					return found;
				}
			}
		}
		return null;
	}
}
