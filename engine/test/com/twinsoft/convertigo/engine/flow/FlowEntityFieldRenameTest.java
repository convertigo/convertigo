package com.twinsoft.convertigo.engine.flow;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.codehaus.jettison.json.JSONObject;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.Sequence;
import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.beans.flow.FlowEngine;
import com.twinsoft.convertigo.beans.flow.FlowModelChanges;
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.beans.flow.FlowWorkingCopies;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;

/** A renamed field of the entity model is renamed in the sources that name it, and the undo history gives both back. */
public class FlowEntityFieldRenameTest {
	private static final String MODEL = "version: 2\nentities:\n  Item:\n    fields:\n      name: string\n      due: date\n";
	private static final String FLOW = "function late({ input }) {\n  local.p = entity.list({ entity: \"Item\", options: { orderBy: \"due\" } })\n  return local.p\n}\n";

	@Rule public TemporaryFolder folder = new TemporaryFolder();
	private org.apache.log4j.Logger previousStudioLogger;
	private Path model;
	private Path page;
	private Project project;
	private FlowEngine owner;
	private Flow flow;

	private static class Provider extends FlowEngineBridge {
		@Override JSONObject invoke(String engineQName, String method, JSONObject request, Context context,
				org.mozilla.javascript.Context javascriptContext, Scriptable ignored) throws EngineException {
			var root = System.getenv("FLOW_ENGINE_RESOURCE_ROOT");
			Assume.assumeTrue("Set FLOW_ENGINE_RESOURCE_ROOT for the real provider contract", root != null);
			var cx = org.mozilla.javascript.Context.enter();
			try {
				cx.setLanguageVersion(org.mozilla.javascript.Context.VERSION_ES6);
				var scope = cx.initStandardObjects();
				var file = Path.of(root, "Engine.js");
				initializeSourceScope(scope, file.toFile());
				ScriptableObject.putProperty(scope, "__flowProjectDir", request.optString("projectDir"));
				var engine = (Scriptable) cx.evaluateString(scope, Files.readString(file), file.toString(), 1, null);
				var call = (Function) ScriptableObject.getProperty(engine, method);
				return new JSONObject(org.mozilla.javascript.Context.toString(call.call(cx, scope, engine,
						new Object[] { request.toString() })));
			} catch (Exception e) {
				throw new EngineException("Entity model provider failed", e);
			} finally { org.mozilla.javascript.Context.exit(); }
		}
	}

	@Before public void savedProject() throws Exception {
		previousStudioLogger = Engine.logStudio;
		Engine.logStudio = org.apache.log4j.Logger.getLogger(getClass());
		File directory = folder.newFolder();
		model = directory.toPath().resolve("_flow/data/model.yaml");
		page = directory.toPath().resolve("_flow/frontbuilder/svelte/model/P/src/routes/+page.flow.svelte");
		Files.createDirectories(model.getParent());
		Files.createDirectories(page.getParent());
		Files.createDirectories(directory.toPath().resolve("_flow/flows"));
		Files.writeString(model, MODEL);
		Files.writeString(page, "<EntityTable entity=\"Item\" columns={[{path:\"due\"}]} />");
		Files.writeString(directory.toPath().resolve("_flow/flows/late.flow.js"), FLOW);
		project = new Project() {
			@Override public File getDirFile() { return directory; }
			@Override public String getDirPath() { return directory.getAbsolutePath(); }
			@Override public FlowEngine getFlowEngine() { return owner; }
			@Override public List<Sequence> getSequencesList() { return List.of(flow); }
		};
		project.setName("EntityProof");
		owner = new FlowEngine() { @Override public Project getProject() { return project; } };
		owner.setName("FlowEngine");
		flow = new Flow() { @Override public Project getProject() { return project; } };
		flow.setName("late");
	}

	@After public void closeProject() {
		Flow.projectUnloaded(project);
		Engine.logStudio = previousStudioLogger;
	}

	private static JSONObject rename(String field, String name) throws Exception {
		return new JSONObject().put("op", "renameKey").put("path", "entities.Item.fields." + field).put("value", name);
	}

	@Test public void theWorkingCopiesOfTheFlowsAndOfThePagesFollowTheNewName() throws Exception {
		var provider = new Provider();
		// the working copy is what is read, and what is changed
		flow.setFlowSource(FLOW.replace("return local.p", "return local.p.rows[0].values.due"));
		var preview = provider.previewMutation(owner, rename("due", "deadline"));
		assertEquals(preview.toString(), 3, preview.getJSONObject("usages").getJSONArray("change").length());
		assertEquals(MODEL, Files.readString(model));

		var saved = FlowWorkingCopies.of(project);
		var renamed = provider.applyMutation(owner, rename("due", "deadline"), false);
		assertTrue(renamed.toString(), renamed.getBoolean("ok"));
		assertFalse("the sources stay on the server", renamed.has("sourceChanges") || renamed.has("writtenTexts"));
		assertTrue(Files.readString(model).contains("deadline: date"));
		assertTrue(flow.getFlowSource(), flow.getFlowSource().contains("orderBy: \"deadline\"") && flow.getFlowSource().contains("values.deadline"));
		assertEquals("<EntityTable entity=\"Item\" columns={[{path:\"deadline\"}]} />", owner.getSource(page.toString()));
		// the saved files agree with the model at once, the working copy keeps what was not saved
		assertTrue(Files.readString(page).contains("deadline") && !owner.isSourceDirty(page.toString()));
		assertEquals(FLOW.replace("due", "deadline"), Files.readString(flowFile()));
		assertTrue(flow.isFlowSourceDirty());

		var used = provider.applyMutation(owner, new JSONObject().put("op", "delete").put("path", "entities.Item.fields.deadline"), false);
		assertEquals("ENTITY_FIELD_USED", used.getJSONObject("error").getString("code"));

		// undone as a whole, then redone
		var after = Files.readString(model);
		FlowModelChanges.restore(project, provider, 0);
		FlowWorkingCopies.replace(project, saved);
		assertEquals(MODEL, Files.readString(model));
		assertEquals(FLOW, Files.readString(flowFile()));
		assertTrue(flow.getFlowSource().contains("orderBy: \"due\"") && flow.getFlowSource().contains("values.due"));
		assertTrue(owner.getSource(page.toString()).contains("due"));
		FlowModelChanges.restore(project, provider, 1);
		assertEquals(after, Files.readString(model));
		assertTrue(Files.readString(page).contains("deadline"));

		// two changes in one state, one of which cannot be undone any more: none is
		provider.applyMutation(owner, rename("name", "title"), false);
		var last = Files.readString(model);
		Files.writeString(page, Files.readString(page) + "\n<!-- edited -->");
		assertThrows(EngineException.class, () -> FlowModelChanges.restore(project, provider, 0));
		assertEquals(last, Files.readString(model));
		assertEquals(2, FlowModelChanges.current(project));
	}

	private Path flowFile() {
		return project.getDirFile().toPath().resolve("_flow/flows/late.flow.js");
	}

	@Test public void aFieldAddedByThePaletteIsUndoneAndRedone() throws Exception {
		var provider = new Provider();
		var added = provider.authoringMutate(owner, new JSONObject().put("surface", "virtual").put("mutation", new JSONObject()
				.put("op", "merge").put("__engineMutationPath", "entities.Item.fields.note").put("value", new JSONObject().put("type", "text"))));
		assertTrue(added.toString(), added.getBoolean("ok"));
		assertFalse("the sources stay on the server", added.has("writtenTexts"));
		var after = Files.readString(model);
		assertTrue(after, after.contains("note:"));
		assertEquals(1, FlowModelChanges.current(project));
		FlowModelChanges.restore(project, provider, 0);
		assertEquals(MODEL, Files.readString(model));
		FlowModelChanges.restore(project, provider, 1);
		assertEquals(after, Files.readString(model));
	}

	@Test public void aFileChangedSinceIsNeverOverwritten() throws Exception {
		var provider = new Provider();
		provider.applyMutation(owner, rename("name", "title"), false);
		provider.applyMutation(owner, rename("title", "label"), false);
		var second = Files.readString(model);
		assertEquals(2, FlowModelChanges.current(project));
		FlowModelChanges.restore(project, provider, 0);
		assertEquals("two changes of one state", MODEL, Files.readString(model));
		FlowModelChanges.restore(project, provider, 2);
		assertEquals(second, Files.readString(model));
		// git gives back the very first text: the change is not redone nor undone over it
		Files.writeString(model, MODEL);
		assertThrows(EngineException.class, () -> FlowModelChanges.restore(project, provider, 1));
		assertEquals(MODEL, Files.readString(model));
		assertEquals(2, FlowModelChanges.current(project));
		// a new change starts from this text, and is undone back to it only
		provider.applyMutation(owner, rename("name", "code"), false);
		FlowModelChanges.restore(project, provider, 2);
		assertEquals(MODEL, Files.readString(model));
		assertThrows(EngineException.class, () -> FlowModelChanges.restore(project, provider, 1));
	}

	@Test public void theRenameAsksFirstOnlyWhenSomethingNamesTheField() throws Exception {
		var provider = new Provider();
		var used = field("due", "field");
		var usages = FlowStudioSupport.renameUsages(used, "deadline", provider);
		assertEquals(2, usages.getJSONArray("change").length());
		assertNull(FlowStudioSupport.renameUsages(field("name", "field"), "title", provider));
		assertNull("another object of the tree", FlowStudioSupport.renameUsages(field("due", ""), "deadline", provider));
		assertThrows(EngineException.class, () -> FlowStudioSupport.renameUsages(used, "name", provider));
	}

	private FlowVirtualObject field(String name, String usages) throws Exception {
		var object = new FlowVirtualObject();
		object.setParent(owner);
		object.setVirtualInfo(new JSONObject().put("renameUsages", usages).put("renameValue", name)
				.put("renameMutation", new JSONObject().put("op", "renameKey").put("path", "entities.Item.fields." + name)).toString());
		return object;
	}
}
