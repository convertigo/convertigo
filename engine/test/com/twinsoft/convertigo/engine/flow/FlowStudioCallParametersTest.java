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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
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
import com.twinsoft.convertigo.engine.enums.FolderType;
import com.twinsoft.convertigo.engine.sessions.RequestScopedHttpSession;
import com.twinsoft.convertigo.engine.util.XMLUtils;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The call of a page to a script-based requestable, as the web Studio shows it: the objects of the tree of a real
 * project (the bridge with its caches, the engine library, the frontend builder) and their properties as the
 * properties service answers them. The name of a parameter proposes the inputs the requestable declares, each with
 * its type and its default, and takes a typed name as well; the value of a parameter named after a number input is
 * edited as a number; the call shows the schema of the result, the one learned once a developer ran the requestable.
 * All of it holds for the objects a change of the page answers, which replace those of the tree in the Studio: a
 * parameter added or renamed there proposed nothing.
 *
 * What the source of a page has to fix (a call to a requestable that does not exist, a parameter its requestable does
 * not declare) is told where a person maintains the page: on the row of its object in the tree, on the rows above
 * it, and with its properties.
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

		/** The answer of the service for an object, found by its id as the Studio names it. */
		JSONObject answer(DatabaseObject dbo) throws Exception {
			var response = new JSONObject();
			getServiceResult(request(dbo), response);
			return response;
		}
	}

	/** The source of an object, as studio.source.Get answers it to the code editor. */
	private static final class StudioSource extends com.twinsoft.convertigo.engine.admin.services.studio.source.Get {
		JSONObject answer(DatabaseObject dbo) throws Exception {
			var response = new JSONObject();
			getServiceResult(request(dbo), response);
			return response;
		}
	}

	/** The source of an object written by the code editor, as studio.source.Set answers it. */
	private static final class StudioSourceSet extends com.twinsoft.convertigo.engine.admin.services.studio.source.Set {
		JSONObject answer(DatabaseObject dbo, String content, String revision) throws Exception {
			var response = new JSONObject();
			getServiceResult(request(dbo, Map.of("content", content, "revision", revision)), response);
			return response;
		}
	}

	/** The request of the Studio for an object, by its id. */
	private static HttpServletRequest request(DatabaseObject dbo) {
		return request(dbo, Map.of());
	}

	/** The request of the Studio for an object, by its id, with other parameters. */
	private static HttpServletRequest request(DatabaseObject dbo, Map<String, String> parameters) {
		var id = dbo.getFullQName();
		return (HttpServletRequest) Proxy.newProxyInstance(FlowStudioCallParametersTest.class.getClassLoader(),
				new Class<?>[] { HttpServletRequest.class }, (proxy, method, args) -> {
			if (method.getName().equals("getParameter")) {
				return "id".equals(args[0]) ? id : parameters.get(args[0]);
			}
			if (method.getName().equals("getSession")) {
				return null;
			}
			throw new AssertionError(method.getName());
		});
	}

	/**
	 * The row of an object in the tree of the Studio, as studio.treeview.Get answers it among the children of the
	 * object that holds it.
	 */
	private static JSONObject row(DatabaseObject object) throws Exception {
		var service = new com.twinsoft.convertigo.engine.admin.services.studio.treeview.Get();
		var children = service.getClass().getDeclaredMethod("getChildren", DatabaseObject.class, FolderType.class, boolean.class, boolean.class);
		children.setAccessible(true);
		var rows = (JSONArray) children.invoke(service, object.getParent(), null, false, false);
		for (int i = 0; i < rows.length(); i++) {
			if (object.getFullQName().equals(rows.getJSONObject(i).optString("id"))) {
				return rows.getJSONObject(i);
			}
		}
		throw new AssertionError("no row " + object.getFullQName() + " among " + rows);
	}

	/** The rows of the objects an object holds, at any depth, that tell something of their own or of what they hold. */
	private static List<String> tellingBelow(FlowVirtualObject object) throws Exception {
		var telling = new java.util.ArrayList<String>();
		for (var child : object.getDatabaseObjectChildren()) {
			var row = row(child);
			if (row.has("diagnostics") || row.has("diagnosticsBelow")) {
				telling.add(row.getString("label"));
			}
			telling.addAll(tellingBelow((FlowVirtualObject) child));
		}
		return telling;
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

	/** A helper added from the palette was refused: its parameter had no value the source can write. */
	@Test
	public void aHelperAddedFromThePaletteReturnsItsParameter() throws Exception {
		var helpers = FlowStudioSupport.paletteCategories(replay);
		JSONObject helper = null;
		for (int i = 0; i < helpers.length(); i++) {
			var items = helpers.getJSONObject(i).getJSONArray("items");
			for (int j = 0; j < items.length(); j++) {
				if ("Helper function".equals(items.getJSONObject(j).optString("name"))) {
					helper = items.getJSONObject(j);
				}
			}
		}
		assertTrue("no helper in " + helpers, helper != null);
		var result = FlowStudioSupport.addFromPalette(replay, "inside", new JSONObject().put("data", helper));
		assertTrue(result.toString(), result.getBoolean("done"));
		assertTrue(replay.getFlowSource(), replay.getFlowSource().matches("(?s).*function helper\\(\\{ value \\}\\) \\{\\s*return value;?\\s*\\}.*"));
	}

	/** The engine reads the libraries of a project in its saved descriptor: until then their blocks are missing. */
	@Test
	public void thePaletteTellsToSaveAReferenceAddedToTheProject() throws Exception {
		var projects = Engine.PROJECTS_PATH;
		Engine.PROJECTS_PATH = folder.toString();
		try {
			assertEquals("", FlowStudioSupport.paletteNotice(replay));
			var reference = new com.twinsoft.convertigo.beans.references.ProjectSchemaReference();
			reference.setName("Orders");
			reference.setProjectName("lib_orders");
			project.add(reference);
			assertEquals("a project without blocks adds nothing", "", FlowStudioSupport.paletteNotice(replay));
			Files.createDirectories(folder.resolve("lib_orders/_flow"));
			assertEquals("Save the project to add the blocks of lib_orders.", FlowStudioSupport.paletteNotice(replay));
			write("c8oProject.yaml", "↓" + PROJECT + " [core.Project]: \n  ↓Orders [references.ProjectSchemaReference]: \n    projectName: lib_orders\n");
			assertEquals("", FlowStudioSupport.paletteNotice(replay));
		} finally {
			Engine.PROJECTS_PATH = projects;
		}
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
		// The warning is in the answer of the tree request, which the agents read; the tree and the Properties panel of
		// the Studio tell it on the parameter (theTreeAndThePropertiesTellWhatAPageHasToFix).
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

	@Test
	public void theTreeAndThePropertiesTellWhatAPageHasToFix() throws Exception {
		// The requestable a page calls is hidden, as a frontend calls it; another one is private.
		write("_flow/flows/Replay.flow.js", REPLAY.replace("sourceVersion: 3,", "sourceVersion: 3, accessibility: \"hidden\","));
		write("_flow/flows/Internal.flow.js", String.join("\n", "const _flow = { sourceVersion: 3 }", "",
				"function Internal({ input }) {", "  return {}", "}", ""));
		var internal = new Flow();
		internal.setName("Internal");
		project.add(internal);
		// A page with a call to a requestable that does not exist, a parameter its requestable does not declare, a call
		// to a private requestable and an attribute its tag does not have; and a page with nothing to fix.
		var orders = String.join("\n",
				"<script module>export const _flow = { sourceVersion: 2 };</script><FlowComponent $$id=\"orders\" label=\"Orders list\">",
				"  <Variables>",
				"    <State $$id=\"listed\" type=\"object\" />",
				"  </Variables>",
				"  <Events><OnMount $$id=\"loadOrders\"><Actions>",
				"    <CallSequence $$id=\"missing\" $$out=\"page.listed\" requestable=\".Missing\" />",
				"    <CallSequence $$id=\"listOrders\" $$out=\"page.listed\" requestable=\".Replay\"><Variables>"
						+ "<Variable $$id=\"byLimit\" name=\"limit\" type=\"integer\" value={5} />"
						+ "<Variable $$id=\"byRegion\" name=\"region\" type=\"number\" value={100} />"
						+ "</Variables></CallSequence>",
				"    <CallSequence $$id=\"internalCall\" $$out=\"page.listed\" requestable=\".Internal\" />",
				"  </Actions></OnMount></Events>",
				"  <Structure><Text $$id=\"ordersTitle\" text=\"Orders\" /><a $$id=\"ordersLink\" hreff=\"x\">back</a></Structure>",
				"</FlowComponent>",
				"");
		write("_flow/frontbuilder/svelte/model/PageProof/src/routes/orders/+page.flow.svelte", orders);
		write("_flow/frontbuilder/svelte/model/PageProof/src/routes/clean/+page.flow.svelte", String.join("\n",
				"<script module>export const _flow = { sourceVersion: 2 };</script><FlowComponent $$id=\"clean\" label=\"Clean\">",
				"  <Variables>",
				"    <State $$id=\"cleanState\" type=\"object\" />",
				"  </Variables>",
				"  <Events><OnMount $$id=\"loadClean\"><Actions>",
				"    <CallSequence $$id=\"cleanCall\" $$out=\"page.cleanState\" requestable=\".Replay\"><Variables>"
						+ "<Variable $$id=\"cleanTotal\" name=\"minTotal\" type=\"number\" value={1} />"
						+ "</Variables></CallSequence>",
				"  </Actions></OnMount></Events>",
				"  <Structure><Text $$id=\"cleanTitle\" text=\"Clean\" /></Structure>",
				"</FlowComponent>",
				""));
		var studio = new StudioProperties();

		// The row of the call tells that its requestable does not exist, in the words of the library, with what to do
		// and the line of the page it is written on.
		var missing = row(object("missing"));
		var unknown = onlyDiagnostic(missing);
		assertEquals(unknown.toString(), "warning", unknown.getString("severity"));
		assertEquals(unknown.toString(), "FRONTEND_CALLS_UNKNOWN_FLOW", unknown.getString("code"));
		assertTrue(unknown.toString(), unknown.getString("message").startsWith("CallSequence calls .Missing, which does not exist"));
		assertEquals(unknown.toString(), "Create the requestable with this name, or correct the name in Sequence.", unknown.getString("hint"));
		assertEquals(unknown.toString(), "requestable", unknown.getString("property"));
		assertEquals(unknown.toString(), 6, unknown.getInt("line"));
		assertFalse("a call without anything below tells of below: " + missing, missing.has("diagnosticsBelow"));
		// The row of the call to the private requestable tells it as an error.
		var refused = onlyDiagnostic(row(object("internalCall")));
		assertEquals(refused.toString(), "error", refused.getString("severity"));
		assertEquals(refused.toString(), "FRONTEND_CALLSEQUENCE_PRIVATE", refused.getString("code"));
		assertTrue(refused.toString(), refused.getString("hint").contains("Hidden"));
		assertEquals(refused.toString(), 8, refused.getInt("line"));
		// The row of the parameter tells that its requestable does not declare it; the declared one tells nothing.
		var undeclared = onlyDiagnostic(row(object("byRegion")));
		assertEquals(undeclared.toString(), "warning", undeclared.getString("severity"));
		assertEquals(undeclared.toString(), "FRONTEND_CALLSEQUENCE_VARIABLE_UNKNOWN", undeclared.getString("code"));
		assertTrue(undeclared.toString(), undeclared.getString("message").contains("\"region\" is not an input declared by .Replay (declared inputs: limit, minTotal)"));
		assertTrue(undeclared.toString(), undeclared.getString("hint").contains("Add input under the Inputs node of .Replay"));
		assertEquals(undeclared.toString(), "name", undeclared.getString("property"));
		var declared = row(object("byLimit"));
		assertFalse("a declared parameter tells something: " + declared, declared.has("diagnostics") || declared.has("diagnosticsBelow"));
		// An unknown attribute is an error.
		assertEquals("error", onlyDiagnostic(row(object("ordersLink"))).getString("severity"));

		// Each row above them tells the worst it holds, down to the folded row of the page: a warning below the call of
		// the parameter, an error below the event, which holds the call to the private requestable, and below the page.
		// None of them tells it as its own.
		var call = row(object("listOrders"));
		assertEquals(call.toString(), "warning", call.optString("diagnosticsBelow"));
		assertFalse("the call tells the problem of its parameter as its own: " + call, call.has("diagnostics"));
		// it names that object, and says why
		var told = call.getJSONObject("diagnosticBelow");
		assertEquals(object("byRegion").getFullQName(), told.getString("id"));
		assertEquals(undeclared.getString("message"), told.getString("message"));
		assertEquals("error", row(object("loadOrders")).optString("diagnosticsBelow"));
		assertEquals("error", row(object("orders")).optString("diagnosticsBelow"));
		assertFalse(row(object("orders")).has("diagnostics"));
		var above = 0;
		for (var holder = object("orders").getParent(); holder instanceof FlowVirtualObject; holder = holder.getParent()) {
			assertEquals("a row above the page does not tell it: " + row(holder), "error", row(holder).optString("diagnosticsBelow"));
			above++;
		}
		assertTrue("the page is not held by objects of the tree", above > 0);

		// The page with nothing to fix tells nothing, on its row and on those of what it holds.
		var clean = row(object("clean"));
		assertFalse("a page with nothing to fix tells something: " + clean, clean.has("diagnostics") || clean.has("diagnosticsBelow"));
		assertEquals(List.of(), tellingBelow(object("clean")));

		// The Properties panel reads them with the properties of the selected object, and nothing for a clean one.
		var selected = studio.answer(object("byRegion"));
		assertEquals(selected.toString(), "region", property(selected.getJSONObject("properties"), "name").optString("value"));
		assertEquals(undeclared.toString(), onlyDiagnostic(selected).toString());
		assertEquals(unknown.toString(), onlyDiagnostic(studio.answer(object("missing"))).toString());
		assertFalse(studio.answer(object("byLimit")).has("diagnostics"));
		assertFalse(studio.answer(object("listOrders")).has("diagnostics"));

		// The code editor of the page marks the lines the library knows: the two calls; the parameter and the attribute
		// have no line of their own, the tree tells them. The clean page has nothing to mark.
		var source = new StudioSource();
		var page = source.answer(object("orders"));
		assertEquals(page.toString(), orders, page.getString("content"));
		assertEquals(page.toString(), "6 warning FRONTEND_CALLS_UNKNOWN_FLOW, 8 error FRONTEND_CALLSEQUENCE_PRIVATE", marked(page));
		assertFalse(page.toString(), page.getJSONObject("check").getBoolean("valid"));
		assertEquals("", marked(source.answer(object("clean"))));

		// "Apply" of a declared name in the Properties panel: the parameter no longer tells anything, nor the call that
		// holds it; the event still holds the call to the private requestable and the one that does not exist.
		assertTrue(object("byRegion").setDynamicProperty("name", "minTotal"));
		var corrected = row(object("byRegion"));
		assertFalse("a corrected parameter still tells its problem: " + corrected, corrected.has("diagnostics"));
		assertFalse(studio.answer(object("byRegion")).has("diagnostics"));
		assertFalse("the call of a corrected parameter still tells it: " + row(object("listOrders")), row(object("listOrders")).has("diagnosticsBelow"));
		assertEquals("error", row(object("loadOrders")).optString("diagnosticsBelow"));
		assertEquals("FRONTEND_CALLS_UNKNOWN_FLOW", onlyDiagnostic(row(object("missing"))).getString("code"));
		assertEquals("error", row(object("orders")).optString("diagnosticsBelow"));
		// And a name that is not declared tells it at once.
		assertTrue(object("byLimit").setDynamicProperty("name", "zone"));
		assertTrue(onlyDiagnostic(row(object("byLimit"))).getString("message").contains("\"zone\" is not an input declared by .Replay"));
		assertEquals("warning", row(object("listOrders")).optString("diagnosticsBelow"));

		// The page written again by the code editor, as it was written first without the call to the private
		// requestable: what it answers marks the line of the call left, and the event holds only warnings now.
		var written = orders.replaceFirst("\n    <CallSequence \\$\\$id=\"internalCall\"[^\n]*", "");
		assertFalse(written, written.contains("internalCall"));
		var saved = new StudioSourceSet().answer(object("orders"), written, source.answer(object("orders")).getString("revision"));
		assertEquals(saved.toString(), "6 warning FRONTEND_CALLS_UNKNOWN_FLOW", marked(saved));
		assertTrue(saved.toString(), saved.getJSONObject("check").getBoolean("valid"));
		assertEquals("warning", row(object("loadOrders")).optString("diagnosticsBelow"));
		assertEquals(marked(saved), marked(source.answer(object("orders"))));
	}

	/** The lines a code editor marks, as studio.source.Get or Set answers them: "line severity code", in order. */
	private static String marked(JSONObject answer) throws Exception {
		var diagnostics = answer.getJSONObject("check").getJSONArray("diagnostics");
		var marks = new java.util.ArrayList<String>();
		for (int i = 0; i < diagnostics.length(); i++) {
			var diagnostic = diagnostics.getJSONObject(i);
			marks.add(diagnostic.getInt("line") + " " + diagnostic.getString("severity") + " " + diagnostic.getString("code"));
		}
		return String.join(", ", marks);
	}

	/** The one diagnostic of a row of the tree, or of an answer of the properties service. */
	private static JSONObject onlyDiagnostic(JSONObject answer) throws Exception {
		var diagnostics = answer.optJSONArray("diagnostics");
		assertNotNull("nothing is told: " + answer, diagnostics);
		assertEquals(diagnostics.toString(), 1, diagnostics.length());
		return diagnostics.getJSONObject(0);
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
