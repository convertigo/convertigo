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
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.List;

import org.codehaus.jettison.json.JSONObject;
import org.junit.Test;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.flow.FlowEngine;
import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;

public class FlowStudioSupportSelectionTest {
	private static final String SOURCE = "_flow/frontbuilder/svelte/model/Project/src/routes/+page.flow.svelte";

	@Test
	public void replacingAProjectionKeepsNestedEditorSnapshotsAttachedToTheirProject() throws Exception {
		var project = new com.twinsoft.convertigo.beans.core.Project();
		project.setName("Qualification");
		var owner = new FlowEngine();
		owner.setParent(project);
		var root = new FlowVirtualObject();
		root.setParent(owner);
		root.setVirtualPath("projection");
		var child = new JSONObject().put("path", "projection.group.item").put("name", "item");
		var group = new JSONObject().put("path", "projection.group").put("name", "group")
				.put("children", new org.codehaus.jettison.json.JSONArray().put(child));
		var tree = new JSONObject().put("path", "projection").put("name", "projection")
				.put("children", new org.codehaus.jettison.json.JSONArray().put(group));
		assertTrue(root.replaceProjectedTree(tree));
		var oldGroup = root.getDatabaseObjectChildren().get(0);
		var edited = oldGroup.getDatabaseObjectChildren().get(0);
		assertSame(project, edited.getProject());
		assertTrue(root.replaceProjectedTree(tree));
		assertSame(project, edited.getProject());
		assertFalse(root.getDatabaseObjectChildren().contains(oldGroup));
		assertSame(project, root.getDatabaseObjectChildren().get(0).getProject());
	}

	@Test
	public void propertyMutationRefreshesBeanFromWrappedProviderProjection() throws Exception {
		var object = new FlowVirtualObject();
		object.setVirtualPath("nodes[0]");
		object.setSummary("Old summary");
		var projected = new JSONObject().put("path", "nodes[0]").put("name", "equix").put("kind", "node")
				.put("summary", "Provider summary")
				.put("definition", new JSONObject().put("id", "equix").put("comment", "Human note").toString());
		var response = new JSONObject().put("projectedTree", new JSONObject().put("path", "nodes")
				.put("children", new org.codehaus.jettison.json.JSONArray().put(projected)));
		assertTrue(FlowStudioSupport.refreshVirtualObjectFromTree(object, response));
		assertEquals("Provider summary", object.getSummary());
		assertEquals("Human note", object.getComment());
	}

	@Test
	public void backendPaletteActionKeepsProviderProjectionAndSelectionOnOwnerOrSlot() throws Exception {
		var flow = new Flow() {
			@Override public List<DatabaseObject> getDatabaseObjectChildren() { return List.of(); }
		};
		flow.setName("backend");
		var slot = new FlowVirtualObject();
		slot.setParent(flow);
		slot.setVirtualPath("nodes");
		var data = new JSONObject().put("authoringAction", new JSONObject().put("id", "provider.action"))
				.put("acceptedPositions", new org.codehaus.jettison.json.JSONArray().put("inside"))
				.put("targetSlot", new JSONObject().put("id", "nodes"));
		var transfer = new JSONObject().put("data", data);
		for (var target : List.of(flow, slot)) {
			assertTrue(FlowStudioSupport.canAddFromPalette(target, "inside", transfer));
			var calls = new int[1];
			var bridge = new FlowEngineBridge() {
				@Override public JSONObject authoringMutate(Flow owner, JSONObject options) {
					assertSame(flow, owner);
					assertEquals(target == flow ? "" : "nodes", options.optJSONObject("action").optString("targetPath"));
					assertEquals("provider.action", options.optJSONObject("action").optString("id"));
					assertEquals("nodes", options.optJSONObject("action").optString("targetSlotId"));
					calls[0]++;
					try {
						var child = new JSONObject().put("name", "created").put("path", "nodes[0]")
								.put("kind", "node").put("type", "provider.block")
								.put("info", new JSONObject().put("sourceMutationPath", "nodes[0]").toString());
						var tree = new JSONObject().put("name", "flow").put("path", "nodes")
								.put("children", new org.codehaus.jettison.json.JSONArray().put(child));
						return new JSONObject().put("ok", true).put("selectionMutationPath", "nodes[0]")
								.put("children", new org.codehaus.jettison.json.JSONArray().put(tree));
					} catch (Exception e) { throw new AssertionError(e); }
				}
			};
			var result = FlowStudioSupport.addFromPalette(target, "inside", transfer, bridge);
			assertEquals(1, calls[0]);
			assertTrue(result.getBoolean("done"));
			assertTrue(result.getBoolean("projected"));
			assertEquals("nodes", result.getString("projectedRootPath"));
			assertEquals("nodes[0]", result.getString("selectionVirtualPath"));
			assertNotEquals(flow.getFullQName(), result.getString("id"));
		}
	}

	// A palette entry that creates an entry of the header (an input, a configuration group): the provider names it by a
	// path below a first-level node of its tree (flow.inputs.input under flow.inputs), which becomes the projection.
	@Test
	public void backendPaletteActionOnAHeaderEntrySelectsTheCreatedEntry() throws Exception {
		var flow = new Flow() {
			@Override public List<DatabaseObject> getDatabaseObjectChildren() { return List.of(); }
		};
		flow.setName("backend");
		var inputs = new FlowVirtualObject();
		inputs.setParent(flow);
		inputs.setVirtualPath("flow.inputs");
		var data = new JSONObject().put("authoringAction", new JSONObject().put("id", "provider.entry"))
				.put("targetSlot", new JSONObject().put("id", "entries"));
		var transfer = new JSONObject().put("data", data);
		assertTrue(FlowStudioSupport.canAddFromPalette(inputs, "inside", transfer));
		var bridge = new FlowEngineBridge() {
			@Override public JSONObject authoringMutate(Flow owner, JSONObject options) {
				assertSame(flow, owner);
				assertEquals("flow.inputs", options.optJSONObject("action").optString("targetPath"));
				assertEquals("entries", options.optJSONObject("action").optString("targetSlotId"));
				try {
					var created = new JSONObject().put("name", "input").put("path", "flow.inputs.input")
							.put("kind", "input").put("type", "string")
							.put("info", new JSONObject().put("sourceMutationPath", "flow.inputs.input").toString());
					var entries = new JSONObject().put("name", "inputs").put("path", "flow.inputs").put("kind", "schema")
							.put("children", new org.codehaus.jettison.json.JSONArray().put(created));
					// neighbours whose path begins alike without holding the entry
					var former = new JSONObject().put("name", "inputs").put("path", "flow.input").put("kind", "schema");
					var nodes = new JSONObject().put("name", "flow").put("path", "nodes").put("kind", "folder");
					return new JSONObject().put("ok", true).put("selectionMutationPath", "flow.inputs.input")
							.put("children", new org.codehaus.jettison.json.JSONArray().put(former).put(entries).put(nodes));
				} catch (Exception e) { throw new AssertionError(e); }
			}
		};
		var result = FlowStudioSupport.addFromPalette(inputs, "inside", transfer, bridge);
		assertTrue(result.getBoolean("done"));
		assertTrue(result.getBoolean("projected"));
		assertEquals("flow.inputs", result.getString("projectedRootPath"));
		assertEquals("flow.inputs.input", result.getString("selectionVirtualPath"));
		assertNotEquals(flow.getFullQName(), result.getString("id"));
	}

	@Test
	public void sourceCreationActionUsesProviderSelectionWithoutJavaRecipes() throws Exception {
		var projection = new FlowVirtualObject();
		projection.setVirtualPath("frontends");
		var owner = new FlowEngine() {
			@Override public List<DatabaseObject> getDatabaseObjectChildren() { return List.of(projection); }
		};
		owner.setName("Engine");
		projection.setParent(owner);
		var target = new FlowVirtualObject();
		target.setParent(projection);
		target.setVirtualPath("frontends.customContainer");
		target.setVirtualKind("arbitraryProviderContainer");
		var action = new JSONObject().put("id", "provider.createSource").put("surface", "frontend").put("builder", "custom");
		var descriptor = new JSONObject().put("id", "provider.createSource").put("authoringAction", action)
				.put("iconFile32", "/fixture/icon.png").put("targetSlot", new JSONObject().put("id", "documents"))
				.put("targetKinds", new org.codehaus.jettison.json.JSONArray().put("obsoletePresentationKind"));
		var data = FlowStudioSupport.frontendPaletteItem(target, descriptor);
		assertEquals(action.toString(), data.getJSONObject("authoringAction").toString());
		var transfer = new JSONObject().put("data", data);
		assertTrue(FlowStudioSupport.canAddFromPalette(target, "inside", transfer));
		var bridge = new FlowEngineBridge() {
			@Override public JSONObject authoringMutate(FlowEngine actualOwner, JSONObject options) {
				assertSame(owner, actualOwner);
				assertEquals("frontend", options.optString("surface"));
				assertEquals("documents", options.optJSONObject("action").optString("targetSlotId"));
				assertEquals("custom", options.optJSONObject("action").optString("builder"));
				assertEquals(target.getVirtualPath(), options.optJSONObject("action").optString("targetPath"));
				try { return new JSONObject().put("ok", true).put("selectionSourcePath", "/fixture/new/.marker.json"); }
				catch (Exception e) { throw new AssertionError(e); }
			}
			@Override public JSONObject describeTree(FlowEngine actualOwner) {
				try {
					var created = new JSONObject().put("name", "created").put("path", "frontends.newDocument")
							.put("info", new JSONObject().put("sourcePath", "/fixture/new/.marker.json").toString());
					var tree = new JSONObject().put("name", "frontends").put("path", "frontends")
							.put("children", new org.codehaus.jettison.json.JSONArray().put(created));
					return new JSONObject().put("children", new org.codehaus.jettison.json.JSONArray().put(tree));
				} catch (Exception e) { throw new AssertionError(e); }
			}
		};
		var result = FlowStudioSupport.addFromPalette(target, "inside", transfer, bridge);
		assertTrue(result.getBoolean("done"));
		assertTrue(result.getBoolean("projected"));
		assertEquals("frontends.newDocument", result.getString("selectionVirtualPath"));
		assertNotEquals(owner.getFullQName(), result.getString("id"));
	}

	/** Frontends > builder (svelte) > Missing model, under an engine whose source is the default one or the given one. */
	private record FirstPage(FlowEngine owner, FlowVirtualObject frontends, FlowVirtualObject builder, FlowVirtualObject missingModel) {
		private static FirstPage of(String engineSource) throws Exception {
			var frontends = virtual(null, "frontends", "folder", "frontends");
			var owner = new FlowEngine() {
				@Override public List<DatabaseObject> getDatabaseObjectChildren() { return List.of(frontends); }
			};
			owner.setName("FlowEngine");
			if (engineSource != null) owner.setEngineSource(engineSource);
			frontends.setParent(owner);
			var builder = virtual(frontends, "frontends.svelte", "frontendBuilder", "svelte");
			return new FirstPage(owner, frontends, builder, virtual(builder, "frontends.svelte.model", "error", "frontendModel"));
		}

		private static FlowVirtualObject virtual(DatabaseObject parent, String path, String kind, String type) {
			var object = new FlowVirtualObject();
			object.setParent(parent);
			object.setVirtualPath(path);
			object.setVirtualKind(kind);
			object.setVirtualType(type);
			return object;
		}
	}

	@Test
	public void frontendsFolderOffersTheBuilderBeforeAnyBuilderIsConfigured() throws Exception {
		// its palette was asked for a builder named svelte that does not exist yet: an error instead of the builder
		var frontends = FirstPage.of(null).frontends();
		var categories = FlowStudioSupport.paletteCategories(frontends);
		assertEquals(1, categories.length());
		var items = categories.getJSONObject(0).getJSONArray("items");
		assertEquals(1, items.length());
		assertEquals("frontbuilder.svelte.builder", items.getJSONObject(0).getString("block"));
		assertEquals("Svelte builder", items.getJSONObject(0).getString("name"));
		assertTrue(FlowStudioSupport.canAddFromPalette(frontends, "inside", new JSONObject().put("data", items.getJSONObject(0))));
	}

	@Test
	public void projectWithoutFrontendOffersOne() throws Exception {
		var owner = FirstPage.of(null).owner();
		var project = new Project() {
			@Override public FlowEngine getFlowEngine() { return owner; }
		};
		var item = FlowStudioSupport.projectFrontendCategory(project).getJSONArray("items").getJSONObject(0);
		assertEquals("Svelte frontend", item.getString("name"));
		var transfer = new JSONObject().put("type", "paletteData").put("data", item);
		assertTrue(FlowStudioSupport.isFlowPaletteData(transfer));
		assertTrue(FlowStudioSupport.canAddFromPalette(project, "inside", transfer));
		assertFalse("a frontend goes in its project", FlowStudioSupport.canAddFromPalette(project, "after", transfer));
		owner.setEngineSource("version: 1\nconfig:\n  frontbuilder:\n    svelte:\n      target: svelte5\n");
		assertNull("one frontend by project", FlowStudioSupport.projectFrontendCategory(project));
		assertFalse(FlowStudioSupport.canAddFromPalette(project, "inside", transfer));
	}

	@Test
	public void frontendActionGoesWhereTheFrontendPaletteOfItsTargetWasComputed() throws Exception {
		// the palette of Frontends is the one of its builder, the one of Missing model the one of its nearest parent that
		// takes something (applyFallback): the action of their items is sent as their palette was asked
		for (var expected : List.of("frontends>frontends.svelte>catalog", "builder>frontends.svelte>catalog", "missingModel>frontends.svelte.model>")) {
			var fixture = FirstPage.of("version: 1\nconfig:\n  frontbuilder:\n    svelte:\n      target: svelte5\n");
			var parts = expected.split(">", -1);
			var target = "frontends".equals(parts[0]) ? fixture.frontends() : "builder".equals(parts[0]) ? fixture.builder() : fixture.missingModel();
			var action = new JSONObject().put("id", "frontbuilder.svelte.page").put("surface", "frontend").put("builder", "svelte");
			var descriptor = new JSONObject().put("id", "frontbuilder.svelte.page").put("authoringAction", action)
					.put("iconFile32", "/fixture/icon.png").put("targetSlot", new JSONObject().put("id", "catalog"))
					.put("targetPath", "frontends.svelte");
			var transfer = new JSONObject().put("data", FlowStudioSupport.frontendPaletteItem(target, descriptor));
			assertTrue(parts[0], FlowStudioSupport.canAddFromPalette(target, "inside", transfer));
			var calls = new int[1];
			var bridge = new FlowEngineBridge() {
				@Override public JSONObject authoringMutate(FlowEngine owner, JSONObject options) {
					calls[0]++;
					assertSame(fixture.owner(), owner);
					assertEquals("frontend", options.optString("surface"));
					assertTrue(parts[0], options.optBoolean("applyFallback", false));
					assertEquals(parts[0], parts[1], options.optJSONObject("action").optString("targetPath"));
					assertEquals(parts[0], parts[2], options.optJSONObject("action").optString("targetSlotId"));
					try { return new JSONObject().put("ok", true).put("selectionSourcePath", "/fixture/routes/+page.flow.svelte")
							.put("selectionPath", "frontends.svelte.routes.page"); }
					catch (Exception e) { throw new AssertionError(e); }
				}
				@Override public JSONObject describeTree(FlowEngine owner) {
					try {
						var created = new JSONObject().put("name", "page").put("path", "frontends.svelte.routes.page")
								.put("info", new JSONObject().put("sourcePath", "/fixture/routes/+page.flow.svelte").toString());
						// the builder names the file of its first page too
						var builder = new JSONObject().put("name", "svelte").put("path", "frontends.svelte")
								.put("info", created.getString("info"))
								.put("children", new org.codehaus.jettison.json.JSONArray().put(created));
						var tree = new JSONObject().put("name", "frontends").put("path", "frontends")
								.put("children", new org.codehaus.jettison.json.JSONArray().put(builder));
						return new JSONObject().put("children", new org.codehaus.jettison.json.JSONArray().put(tree));
					} catch (Exception e) { throw new AssertionError(e); }
				}
			};
			var result = FlowStudioSupport.addFromPalette(target, "inside", transfer, bridge);
			assertEquals(parts[0], 1, calls[0]);
			assertTrue(parts[0], result.getBoolean("done"));
			assertEquals(parts[0], "frontends.svelte.routes.page", result.getString("selectionVirtualPath"));
		}
	}

	@Test
	public void webRemovalUsesTheSameVirtualDeleteAsEclipse() throws Exception {
		var calls = new int[1];
		var parent = new FlowEngine();
		var object = new FlowVirtualObject() {
			@Override public boolean isDeletable() { return true; }
			@Override public void delete() { calls[0]++; }
		};
		object.setParent(parent);
		object.setVirtualPath("config.namedGroup");
		var result = FlowStudioSupport.removeNode(object);
		assertEquals(1, calls[0]);
		assertTrue(result.getBoolean("done"));
		assertTrue(parent.hasChanged);
		assertEquals(parent.getFullQName(), result.getString("parentId"));
	}

	@Test
	public void sourceClipboardUsesEffectiveSnapshotAndSourceMutationAdapter() throws Exception {
		var engine = new FlowEngine() {
			@Override public String getSource(String path) {
				assertEquals(SOURCE, path);
				return "effective source at copy time";
			}
		};
		var target = candidate("projected.component.card", "frontAst.children[0]", "card");
		target.setParent(engine);
		var info = target.getVirtualInfoObject().put("sourceWritable", true);
		target.setVirtualInfo(info.toString());
		var clipboard = FlowStudioSupport.virtualClipboard(target);
		assertEquals("effective source at copy time", clipboard.getString("sourceSnapshot"));
		assertEquals("frontAst.children[0]", clipboard.getString("sourceMutationPath"));
		var calls = new int[1];
		var bridge = new FlowEngineBridge() {
			@Override public JSONObject applySourceMutation(FlowEngine owner, String path, JSONObject mutation, String root) {
				calls[0]++;
				assertSame(engine, owner);
				assertEquals(SOURCE, path);
				assertEquals("paste", mutation.optString("op"));
				assertEquals("frontAst.children[0]", mutation.optString("from"));
				assertEquals("effective source at copy time", mutation.optString("sourceSnapshot"));
				// its own copy goes next to an object, not in the one that took its place
				assertEquals(new String[] { "", "after", "auto", "after" }[calls[0] - 1], mutation.optString("position", ""));
				try { return new JSONObject().put("ok", false).put("message", "Test rejection"); }
				catch (Exception e) { throw new AssertionError(e); }
			}
			@Override public JSONObject authoringMutate(FlowEngine owner, JSONObject options) {
				throw new AssertionError("Source clipboard must never mutate engine.yaml");
			}
		};
		assertFalse(FlowStudioSupport.pasteVirtualClipboard(target, clipboard.toString(), bridge).getBoolean("done"));
		assertEquals(1, calls[0]);
		assertFalse(FlowStudioSupport.pasteVirtualClipboard(target, clipboard.toString(), "auto", bridge).getBoolean("done"));
		assertEquals(2, calls[0]);
		clipboard.put("name", "previous");
		assertFalse(FlowStudioSupport.pasteVirtualClipboard(target, clipboard.toString(), "auto", bridge).getBoolean("done"));
		assertFalse(FlowStudioSupport.pasteVirtualClipboard(target, clipboard.toString(), "after", bridge).getBoolean("done"));
		assertEquals(4, calls[0]);
		clipboard.remove("sourceSnapshot");
		assertFalse(FlowStudioSupport.pasteVirtualClipboard(target, clipboard.toString(), bridge).getBoolean("done"));
		assertEquals(4, calls[0]);
	}

	@Test
	public void sourcePasteSelectsTheNewObjectAndKeepsThePreviousOwnerUntilUiReconciliation() throws Exception {
		var engine = new FlowEngine() {
			@Override public String getSource(String path) { return "snapshot"; }
			@Override public List<DatabaseObject> getDatabaseObjectChildren() { return List.of(); }
		};
		var root = candidate("projected.page", "frontAst", "page");
		root.setParent(engine);
		var targetInfo = new JSONObject().put("sourcePath", SOURCE).put("sourceWritable", true)
				.put("sourceMutationPath", "frontAst.children[0]");
		var tree = new JSONObject().put("path", "projected.page").put("name", "page")
				.put("info", root.getVirtualInfo()).put("children", new org.codehaus.jettison.json.JSONArray()
						.put(new JSONObject().put("path", "projected.page.card").put("name", "card")
								.put("info", targetInfo.toString())));
		assertTrue(root.replaceProjectedTree(tree));
		var target = (FlowVirtualObject) root.getDatabaseObjectChildren().get(0);
		var clipboard = FlowStudioSupport.virtualClipboard(target);
		var bridge = new FlowEngineBridge() {
			@Override public JSONObject applySourceMutation(FlowEngine owner, String path, JSONObject mutation, String rootPath) {
				try {
					return new JSONObject().put("ok", true).put("selectionMutationPath", "frontAst.children[0]")
							.put("authoringTree", new JSONObject().put("ok", true)
									.put("children", new org.codehaus.jettison.json.JSONArray().put(tree)));
				} catch (Exception e) { throw new AssertionError(e); }
			}
		};
		// No running Studio/dev server in this projection-only fixture.
		var previousLogger = com.twinsoft.convertigo.engine.Engine.logStudio;
		JSONObject result;
		try {
			com.twinsoft.convertigo.engine.Engine.logStudio = org.apache.log4j.Logger.getLogger(getClass());
			result = FlowStudioSupport.pasteVirtualClipboard(target, clipboard.toString(), bridge);
		} finally {
			com.twinsoft.convertigo.engine.Engine.logStudio = previousLogger;
		}
		assertSame(root, target.getParent());
		assertFalse(root.getDatabaseObjectChildren().contains(target));
		assertTrue(result.getBoolean("done"));
		assertEquals("projected.page.card", result.getString("selectionVirtualPath"));
		assertSame(tree, result.getJSONObject("projectedTree"));
		assertEquals("projected.page", result.getString("projectedRootPath"));
		assertEquals(root.getDatabaseObjectChildren().get(0).getFullQName(), result.getString("id"));
	}

	@Test
	public void aMovedNodeIsSelectedByItsIdentityNotByItsFormerPaths() throws Exception {
		var engine = new FlowEngine() {
			@Override public List<DatabaseObject> getDatabaseObjectChildren() { return List.of(); }
		};
		var root = candidate("projected.page", "frontAst", "page");
		var folder = new FlowVirtualObject() {
			@Override public List<DatabaseObject> getDatabaseObjectChildren() { return List.of(root); }
		};
		folder.setName("arbitraryFolder");
		folder.setVirtualPath("projected");
		folder.setParent(engine);
		root.setParent(folder);
		var children = new org.codehaus.jettison.json.JSONArray()
				.put(node("projected.page.layout", "layout", "frontAst.children[0]"))
				.put(node("projected.page.moved", "moved", "frontAst.children[1]"))
				.put(node("projected.page.title", "title", "frontAst.children[2]"));
		var tree = new JSONObject().put("path", "projected.page").put("name", "page")
				.put("info", root.getVirtualInfo()).put("children", children);
		assertTrue(root.replaceProjectedTree(tree));
		var moved = (FlowVirtualObject) root.getDatabaseObjectChildren().get(1);
		var bridge = new FlowEngineBridge() {
			@Override public JSONObject applySourceMutation(FlowEngine owner, String path, JSONObject mutation, String rootPath) {
				assertEquals("move", mutation.optString("op"));
				try {
					// "moved" goes into "layout": its former path now addresses "title"
					var layout = node("projected.page.layout", "layout", "frontAst.children[0]")
							.put("children", new org.codehaus.jettison.json.JSONArray()
									.put(node("projected.page.layout.moved", "moved", "frontAst.children[0].children[0]")));
					var after = new JSONObject().put("path", "projected.page").put("name", "page")
							.put("info", root.getVirtualInfo()).put("children", new org.codehaus.jettison.json.JSONArray()
									.put(layout).put(node("projected.page.title", "title", "frontAst.children[1]")));
					return new JSONObject().put("ok", true).put("authoringTree", new JSONObject().put("ok", true)
							.put("children", new org.codehaus.jettison.json.JSONArray().put(after)));
				} catch (Exception e) { throw new AssertionError(e); }
			}
		};
		var previousLogger = com.twinsoft.convertigo.engine.Engine.logStudio;
		JSONObject result;
		try {
			com.twinsoft.convertigo.engine.Engine.logStudio = org.apache.log4j.Logger.getLogger(getClass());
			result = FlowStudioSupport.applyProjectedMutation(engine, moved, new JSONObject().put("op", "move")
					.put("from", "frontAst.children[1]").put("fromId", "moved")
					.put("path", "frontAst.children[0].children"), bridge);
		} finally {
			com.twinsoft.convertigo.engine.Engine.logStudio = previousLogger;
		}
		assertTrue(result.getBoolean("done"));
		assertEquals("the moved node, not the one now at its former place", "projected.page.layout.moved",
				result.getString("selectionVirtualPath"));
	}

	private static JSONObject node(String path, String id, String mutationPath) throws Exception {
		return new JSONObject().put("path", path).put("name", id).put("definition", "{\"id\":\"" + id + "\"}")
				.put("info", new JSONObject().put("sourcePath", SOURCE).put("sourceRelativePath", SOURCE)
						.put("sourceWritable", true).put("sourceMutationPath", mutationPath).toString());
	}

	@Test
	public void sourceRenameSelectsTheNewIdentityAfterTheOldProjectionIsReplaced() throws Exception {
		assertSourceIdentityChangeSelection(true);
	}

	@Test
	public void sourcePropertyEditSelectsTheNewIdentityUsingItsDescriptorAddress() throws Exception {
		assertSourceIdentityChangeSelection(false);
	}

	private void assertSourceIdentityChangeSelection(boolean rename) throws Exception {
		var engine = new FlowEngine() {
			@Override public List<DatabaseObject> getDatabaseObjectChildren() { return List.of(); }
		};
		var root = candidate("projected.page", "frontAst", "page");
		var folder = new FlowVirtualObject() {
			@Override public List<DatabaseObject> getDatabaseObjectChildren() { return List.of(root); }
		};
		folder.setName("arbitraryFolder");
		folder.setVirtualPath("projected");
		folder.setParent(engine);
		root.setParent(folder);
		var info = new JSONObject().put("sourcePath", SOURCE).put("sourceWritable", true)
				.put("sourceMutationPath", "frontAst.children[0]").put("renameValue", "before")
				.put("renameMutation", new JSONObject().put("op", "replace").put("path", "frontAst.children[0].id")
						.put("selectionMutationPath", "frontAst.children[0]"));
		var child = new JSONObject().put("path", "projected.page.before").put("name", "before")
				.put("info", info.toString()).put("definition", "{\"id\":\"before\"}");
		var tree = new JSONObject().put("path", "projected.page").put("name", "page")
				.put("info", root.getVirtualInfo()).put("children", new org.codehaus.jettison.json.JSONArray().put(child));
		assertTrue(root.replaceProjectedTree(tree));
		var target = (FlowVirtualObject) root.getDatabaseObjectChildren().get(0);
		var bridge = new FlowEngineBridge() {
			@Override public JSONObject applySourceMutation(FlowEngine owner, String path, JSONObject mutation, String rootPath) {
				assertSame(engine, owner);
				assertEquals(SOURCE, path);
				assertEquals("projected.page", rootPath);
				assertEquals("frontAst.children[0].id", mutation.optString("path"));
				assertEquals("after", mutation.optString("value"));
				try {
					child.put("path", "projected.page.after").put("name", "authoring_after")
							.put("definition", "{\"id\":\"after\"}")
							.put("info", info.put("renameValue", "after").toString());
					return new JSONObject().put("ok", true).put("authoringTree", new JSONObject().put("ok", true)
							.put("children", new org.codehaus.jettison.json.JSONArray().put(tree)));
				} catch (Exception e) { throw new AssertionError(e); }
			}
		};
		var previousLogger = com.twinsoft.convertigo.engine.Engine.logStudio;
		JSONObject result;
		try {
			com.twinsoft.convertigo.engine.Engine.logStudio = org.apache.log4j.Logger.getLogger(getClass());
			result = rename ? FlowStudioSupport.renameVirtualObject(target, "after", bridge)
					: FlowStudioSupport.applyProjectedMutation(engine, target,
							new JSONObject().put("op", "replace").put("path", "frontAst.children[0].id")
									.put("value", "after"), bridge);
		} finally {
			com.twinsoft.convertigo.engine.Engine.logStudio = previousLogger;
		}
		assertSame(root, target.getParent());
		assertFalse(root.getDatabaseObjectChildren().contains(target));
		assertTrue(result.getBoolean("done"));
		assertTrue(result.getBoolean("projected"));
		assertEquals("frontAst.children[0]", result.getString("selectionMutationPath"));
		assertEquals("projected.page.after", result.getString("selectionVirtualPath"));
		assertEquals(root.getDatabaseObjectChildren().get(0).getFullQName(), result.getString("id"));
	}

	@Test
	public void backendClipboardRoutesLeafFolderAndOwnerToTheSameProvider() throws Exception {
		var owner = new Flow();
		var folder = new FlowVirtualObject();
		folder.setParent(owner);
		folder.setVirtualPath("nodes");
		var leaf = new FlowVirtualObject();
		leaf.setParent(folder);
		leaf.setVirtualPath("nodes[0]");
		var provider = new FlowEngineBridge() {
			@Override
			public JSONObject authoringMutate(Flow flow, JSONObject options) {
				assertSame(owner, flow);
				try {
					return new JSONObject().put("ok", true).put("selectionMutationPath", "nodes[1]")
							.put("children", new org.codehaus.jettison.json.JSONArray().put(new JSONObject().put("path", "nodes")));
				} catch (Exception e) { throw new AssertionError(e); }
			}
		};
		for (DatabaseObject target : List.of(leaf, folder, owner)) {
			var result = FlowStudioSupport.pasteVirtualClipboard(target, FlowStudioSupport.virtualClipboard(leaf).toString(), provider);
			assertTrue(result.getBoolean("done"));
			assertTrue(result.getBoolean("projected"));
			assertEquals("nodes", result.getString("projectedRootPath"));
			assertEquals("nodes[1]", result.getString("selectionMutationPath"));
		}
	}

	@Test
	public void valueDisplayUsesProviderProjectionWithoutKindOrPropertyHeuristics() throws Exception {
		var object = new FlowVirtualObject();
		object.setVirtualPath("arbitrary.entry");
		object.setSummary("old display");
		var node = new JSONObject().put("path", "arbitrary.entry").put("name", "entry")
				.put("kind", "provider.custom").put("type", "provider.type")
				.put("summary", "formatted new value").put("definition", "\"new value\"");
		var tree = new JSONObject().put("children", new org.codehaus.jettison.json.JSONArray().put(node));
		assertTrue(FlowStudioSupport.refreshVirtualObjectFromTree(object, tree));
		assertEquals("formatted new value", object.getSummary());
		assertEquals("new value", object.getDefinitionValue());
		assertFalse(FlowStudioSupport.refreshVirtualObjectFromTree(object, new JSONObject()));
		assertEquals("formatted new value", object.getSummary());
	}

	@Test
	public void pasteUsesReturnedProjectionWithoutMaterializingTheWholeEngine() throws Exception {
		var root = new FlowVirtualObject();
		root.setVirtualPath("config");
		var reads = new int[1];
		var engine = new FlowEngine() {
			@Override
			public List<DatabaseObject> getDatabaseObjectChildren() {
				reads[0]++;
				return List.of(root);
			}
		};
		var target = new FlowVirtualObject();
		target.setParent(engine);
		target.setVirtualPath("config.group");
		var bridge = new FlowEngineBridge() {
			@Override
			public JSONObject authoringMutate(FlowEngine owner, JSONObject options) {
				assertTrue(options.optBoolean("includeTree", false));
				try {
					assertEquals("config", options.getJSONArray("projectionPaths").getString(0));
					return new JSONObject().put("ok", true).put("selectionVirtualPath", "config.group.copy")
							.put("children", new org.codehaus.jettison.json.JSONArray().put(new JSONObject()
									.put("path", "config").put("name", "Config")
									.put("children", new org.codehaus.jettison.json.JSONArray().put(new JSONObject()
											.put("path", "config.group.copy").put("name", "copy")))));
				} catch (Exception e) { throw new AssertionError(e); }
			}
		};
		var result = FlowStudioSupport.pasteVirtualClipboard(target, FlowStudioSupport.virtualClipboard(target).toString(), bridge);
		assertTrue(result.getBoolean("done"));
		assertTrue(result.getBoolean("projected"));
		assertEquals("config.group.copy", result.getString("selectionVirtualPath"));
		assertEquals("config", result.getJSONObject("projectedTree").getString("path"));
		assertNotEquals(engine.getFullQName(), result.getString("id"));
		assertTrue(result.getString("id").endsWith(".copy"));
		assertTrue(result.getString("parentId").endsWith(".Config"));
		assertEquals(0, reads[0]);
	}

	@Test
	public void renameUsesProviderInstructionAndReturnedProjectionForEitherOwner() throws Exception {
		for (DatabaseObject owner : List.of(new Flow(), new FlowEngine())) {
		var root = new FlowVirtualObject();
		root.setParent(owner);
		root.setVirtualPath("config");
		var tree = new JSONObject().put("path", "config").put("name", "Config")
				.put("children", new org.codehaus.jettison.json.JSONArray().put(new JSONObject()
						.put("path", "config.after").put("name", "after")
						.put("info", "{\"sourceMutationPath\":\"config.after\"}")));
		var object = new FlowVirtualObject() {
			@Override
			public boolean isDefinitionWritable() { return true; }
		};
		object.setParent(root);
		object.setVirtualKind("provider.unknown-kind");
		object.setVirtualPath("config.before");
		object.setVirtualInfo("{\"renameValue\":\"before\",\"renameMutation\":{\"op\":\"provider.rename\",\"path\":\"config.before\"}}");
		assertEquals("before", FlowStudioSupport.virtualRenameValue(object));
		var calls = new int[1];
		var bridge = new FlowEngineBridge() {
			private JSONObject apply(DatabaseObject target, JSONObject mutation, boolean includeTree) {
				assertSame(owner, target);
				assertTrue(includeTree);
				assertEquals("provider.rename", mutation.optString("op"));
				assertEquals("config.before", mutation.optString("path"));
				assertEquals("after", mutation.optString("value"));
				calls[0]++;
				try {
					return new JSONObject().put("ok", true).put("selectionMutationPath", "config.after")
							.put("children", new org.codehaus.jettison.json.JSONArray().put(tree));
				} catch (Exception e) { throw new AssertionError(e); }
			}
			@Override public JSONObject applyMutation(Flow target, JSONObject mutation, boolean includeTree) {
				return apply(target, mutation, includeTree);
			}
			@Override public JSONObject applyMutation(FlowEngine target, JSONObject mutation, boolean includeTree, String path) {
				assertEquals("config", path);
				return apply(target, mutation, includeTree);
			}
		};
		var result = FlowStudioSupport.renameVirtualObject(object, "after", bridge);
		assertEquals(object.getFullQName(), result.getString("previousId"));
		assertTrue(result.getBoolean("projected"));
		assertEquals("config", result.getString("projectedRootPath"));
		assertEquals("config.after", result.getString("selectionMutationPath"));
		assertEquals("config.after", result.getString("selectionVirtualPath"));
		assertSame(tree, result.getJSONObject("projectedTree"));
		assertTrue(result.getString("id").endsWith(".Config.after"));
		assertEquals(1, calls[0]);
		assertFalse(object.getVirtualInfoObject().getJSONObject("renameMutation").has("value"));
		}
	}

	@Test
	public void resourceRenameUsesGenericSourcePlanAndSelectsTheNewSourcePath() throws Exception {
		var owner = new FlowEngine();
		var root = new FlowVirtualObject();
		root.setParent(owner);
		root.setVirtualPath("projection");
		var object = new FlowVirtualObject() {
			@Override public boolean isDefinitionWritable() { return true; }
		};
		object.setParent(root);
		object.setVirtualKind("provider.arbitrary-resource");
		object.setVirtualPath("projection.before");
		object.setVirtualInfo(new JSONObject().put("sourcePath", "/fixture/before")
				.put("sourceWritable", true).put("renameValue", "before")
				.put("renameMutation", new JSONObject().put("target", "sources")
						.put("op", "provider.resource.rename").put("sourcePath", "/fixture/before")).toString());
		var unchanged = FlowStudioSupport.renameVirtualObject(object, "before", new FlowEngineBridge());
		assertFalse(unchanged.getBoolean("changed"));
		assertEquals(object.getFullQName(), unchanged.getString("id"));
		var tree = new JSONObject().put("path", "projection").put("name", "Projection")
				.put("children", new org.codehaus.jettison.json.JSONArray().put(new JSONObject()
						.put("path", "projection.after").put("name", "after")
						.put("info", "{\"sourcePath\":\"/fixture/after\"}")));
		var calls = new int[2];
		var bridge = new FlowEngineBridge() {
			@Override public JSONObject authoringMutate(FlowEngine target, JSONObject request) {
				assertSame(owner, target);
				var mutation = request.optJSONObject("mutation");
				assertEquals("sources", mutation.optString("target"));
				assertEquals("provider.resource.rename", mutation.optString("op"));
				assertEquals("after", mutation.optString("value"));
				assertFalse(request.optBoolean("includeTree", true));
				calls[0]++;
				try { return new JSONObject().put("ok", true).put("changed", true)
						.put("selectionSourcePath", "/fixture/after"); }
				catch (Exception e) { throw new AssertionError(e); }
			}
			@Override public JSONObject describeTree(FlowEngine target) {
				calls[1]++;
				try { return new JSONObject().put("children", new org.codehaus.jettison.json.JSONArray().put(tree)); }
				catch (Exception e) { throw new AssertionError(e); }
			}
		};
		var result = FlowStudioSupport.renameVirtualObject(object, "after", bridge);
		assertTrue(result.getBoolean("done"));
		assertEquals("projection.after", result.getString("selectionVirtualPath"));
		assertTrue(result.getString("id").endsWith(".Projection.after"));
		assertSame(tree, result.getJSONObject("projectedTree"));
		assertEquals(1, calls[0]);
		assertEquals(1, calls[1]);
		assertFalse(object.getVirtualInfoObject().getJSONObject("renameMutation").has("value"));
	}

	@Test
	public void ordinaryProjectedMutationKeepsSelectionAndProjectionForContextMenus() throws Exception {
		var owner = new Flow();
		var root = new FlowVirtualObject();
		root.setParent(owner);
		root.setVirtualPath("nodes");
		var child = new FlowVirtualObject();
		child.setParent(root);
		child.setVirtualPath("nodes[0]");
		var tree = new JSONObject().put("path", "nodes").put("name", "Flow")
				.put("children", new org.codehaus.jettison.json.JSONArray().put(new JSONObject()
						.put("path", "nodes[0]").put("name", "kept")));
		var bridge = new FlowEngineBridge() {
			@Override public JSONObject applyMutation(Flow flow, JSONObject mutation, boolean includeTree) {
				try {
					return new JSONObject().put("ok", true).put("changed", false)
							.put("children", new org.codehaus.jettison.json.JSONArray().put(tree));
				} catch (Exception e) { throw new AssertionError(e); }
			}
		};
		var result = FlowStudioSupport.applyProjectedMutation(owner, child, new JSONObject().put("op", "provider.action"), bridge);
		assertTrue(result.getBoolean("projected"));
		assertTrue(result.getBoolean("done"));
		assertFalse(result.getBoolean("changed"));
		assertEquals("nodes[0]", result.getString("selectionVirtualPath"));
		assertTrue(result.getString("id").endsWith(".Flow.kept"));
	}

	@Test
	public void clipboardTransportsProviderTraitsWithoutInterpretingTheKind() throws Exception {
		var source = new FlowVirtualObject();
		source.setVirtualKind("arbitraryProviderKind");
		source.setVirtualInfo("{\"traits\":[\"example.entry\",\"example.named\"]}");
		var clipboard = FlowStudioSupport.virtualClipboard(source);
		assertEquals("example.entry", clipboard.getJSONArray("traits").getString(0));
		assertEquals("example.named", clipboard.getJSONArray("traits").getString(1));
		assertTrue(FlowStudioSupport.isVirtualClipboard(clipboard.toString()));
	}

	@Test
	public void distinguishesNativePaletteEntriesFromVirtualDescriptors() throws Exception {
		for (var type : List.of("Dbo", "Ion")) {
			var data = new JSONObject().put("type", type).put("id", "any.native.component");
			assertFalse(FlowStudioSupport.isFlowPaletteData(
					new JSONObject().put("type", "paletteData").put("data", data)));
		}
		var data = new JSONObject().put("id", "opaque.virtual.prototype");
		assertTrue(FlowStudioSupport.isFlowPaletteData(
				new JSONObject().put("type", "paletteData").put("data", data)));
		assertFalse(FlowStudioSupport.isFlowPaletteData(
				new JSONObject().put("type", "treeData").put("data", data)));
		assertFalse(FlowStudioSupport.isFlowPaletteData(null));
	}

	@Test
	public void matchesProjectedFrontendNodesByStableMutationMetadata() throws Exception {
		var candidate = candidate("frontends.svelte.routes.home.structure.text", "frontAst.nodes[2]", "text");

		assertTrue(FlowStudioSupport.matchesProjectedSelection(candidate, SOURCE, "frontAst.nodes[2]", "", ""));
		assertTrue(FlowStudioSupport.matchesProjectedSelection(candidate, SOURCE, "", "text", ""));
		assertTrue(FlowStudioSupport.matchesProjectedSelection(candidate, "", "", "",
				"frontends.svelte.routes.home.structure.text"));
	}

	@Test
	public void exposesTheSameStableReferenceUsedByTheGeneratedFrontend() throws Exception {
		var candidate = candidate("frontends.svelte.routes.home.structure.text", "frontAst.nodes[2]", "text");
		candidate.setDefinition("{\"id\":\"text\",\"props\":{\"id\":5}}");
		candidate.setVirtualInfo(new JSONObject(candidate.getVirtualInfo())
				.put("propertyDefinitions", new JSONObject().put("id", new JSONObject().put("definitionPath", "props.id")))
				.toString());

		var reference = FlowStudioSupport.authoringReference(candidate);

		assertEquals("text", reference.getString("nodeId"));
		assertEquals(SOURCE, reference.getString("sourceRelativePath"));
		assertEquals("frontAst.nodes[2]", reference.getString("sourceMutationPath"));
		assertFalse(reference.has("sourceProject"));
	}

	@Test
	public void exposesFileLevelFrontendSourcesWithoutMutationMetadata() throws Exception {
		var source = candidate("frontends.svelte.appStyles", "", "appStyles");

		assertEquals(SOURCE, FlowStudioSupport.authoringSourceRelativePath(source));
		assertNull(FlowStudioSupport.authoringReference(source));
	}

	@Test
	public void resolvesAFrontendSourceWithoutRequiringMutationMetadata() throws Exception {
		var source = candidate("frontends.svelte.appStyles", "", "appStyles");
		var root = new TestContainer(source);

		assertEquals(source, FlowStudioSupport.findFrontendSource(root, SOURCE));
		assertNull(FlowStudioSupport.findFrontendSource(root,
				"_flow/frontbuilder/svelte/model/Project/src/routes/other.flow.svelte"));
	}

	@Test
	public void exposesStudioClientActionsThroughTheSharedMenuDescriptor() throws Exception {
		var candidate = candidate("frontends.svelte.routes.home.structure.text", "frontAst.nodes[2]", "text");
		var menu = new JSONObject()
				.put("ok", true)
				.put("protocol", "flow.studio.menu.v1")
				.put("items", new org.codehaus.jettison.json.JSONArray());

		FlowStudioSupport.appendStudioClientActions(menu, candidate);
		FlowStudioSupport.appendStudioClientActions(menu, candidate);

		var items = menu.getJSONArray("items");
		assertEquals(3, items.length());
		assertEquals("frontend.reveal", items.getJSONObject(0).getString("clientAction"));
		assertEquals("icons/studio/web_color_16x16.png", items.getJSONObject(0).getString("iconFile16"));
		assertEquals("palette.reveal", items.getJSONObject(1).getString("clientAction"));
		assertEquals("definition.reveal", items.getJSONObject(2).getString("clientAction"));
	}

	@Test
	public void rejectsStaleSourceAndMutationMetadata() throws Exception {
		var candidate = candidate("frontends.svelte.routes.home.structure.text", "frontAst.nodes[2]", "text");

		assertFalse(FlowStudioSupport.matchesProjectedSelection(candidate, "model/Other/+page.flow.svelte",
				"frontAst.nodes[2]", "", ""));
		assertFalse(FlowStudioSupport.matchesProjectedSelection(candidate, SOURCE, "frontAst.nodes[3]", "", ""));
		assertFalse(FlowStudioSupport.matchesProjectedSelection(candidate, SOURCE, "", "other", ""));
	}

	@Test
	public void webRemovalRequiresTheVirtualDeleteCapability() throws Exception {
		var item = candidate("frontends.svelte.routes.home.structure.text", "frontAst.nodes[2]", "text");
		item.setParent(new FlowEngine());
		assertFalse(FlowStudioSupport.canRemoveNode(item));
		assertFalse(FlowStudioSupport.removeNode(item).getBoolean("done"));
	}

	@Test
	public void allocatesFrontendIdsAcrossNestedSourceProjection() throws Exception {
		var existing = candidate("frontends.svelte.routes.home.structure.card.text",
				"frontAst.nodes[0].children[0]", "text");
		existing.setVirtualKind("frontendWidget");
		var used = new HashSet<String>();
		FlowStudioSupport.collectFrontendWidgetIds(new TestContainer(existing), used);

		assertEquals("text2", FlowStudioSupport.uniqueFrontendInsertValue(
				new JSONObject().put("id", "text").put("kind", "Text"), used).getString("id"));
		used.add("text2");
		assertEquals("text3", FlowStudioSupport.uniqueFrontendInsertValue(
				new JSONObject().put("id", "text").put("kind", "Text"), used).getString("id"));
	}

	@Test
	public void derivesFrontendContainerCapabilityFromTheProviderContract() throws Exception {
		assertTrue(FlowStudioSupport.frontendBlockCanContainChildren(new JSONObject()
				.put("slots", new JSONObject().put("children", new JSONObject()))));
		assertTrue(FlowStudioSupport.frontendBlockCanContainChildren(new JSONObject()
				.put("traits", new org.codehaus.jettison.json.JSONArray().put("ui.block").put("ui.container"))));
		assertFalse(FlowStudioSupport.frontendBlockCanContainChildren(new JSONObject()
				.put("traits", new org.codehaus.jettison.json.JSONArray().put("ui.block"))));
		var projectedContainer = new FlowVirtualObject();
		projectedContainer.setVirtualKind("frontendContainerBlock");
		assertTrue(FlowStudioSupport.frontendBlockCanContainChildren(projectedContainer));
	}

	@Test
	public void usesHumanFrontendCategoriesWithoutProviderInternals() throws Exception {
		assertEquals("Svelte / Layout", FlowStudioSupport.frontendBlockCategoryName(new JSONObject()
				.put("provider", "lib_flow_frontbuilder_svelte")
				.put("namespace", "svelte")
				.put("category", "Svelte / Layout")));
		assertEquals("Charts", FlowStudioSupport.frontendBlockCategoryName(new JSONObject()
				.put("provider", "lib_flow_frontend_charts_svelte")));
		assertEquals("Components", FlowStudioSupport.frontendBlockCategoryName(new JSONObject()));
	}

	@Test
	public void acceptsPropsAsTheFrontendPalettePropertyContract() throws Exception {
		var props = new JSONObject().put("value", new JSONObject()
				.put("label", "Value")
				.put("description", "Current value."));
		assertEquals(props.toString(), FlowStudioSupport.frontendPalettePropertyDefinitions(
				new JSONObject().put("props", props)).toString());
		assertEquals(0, FlowStudioSupport.frontendPalettePropertyDefinitions(new JSONObject()).length());
	}

	@Test
	public void exposesOnlyProviderRelativePaletteSources() throws Exception {
		var root = new java.io.File("build/test-provider").getAbsoluteFile();
		var source = new java.io.File(root,
				"_flow/frontbuilder/svelte/components/DatePicker.flow.svelte");
		assertEquals("_flow/frontbuilder/svelte/components/DatePicker.flow.svelte",
				FlowStudioSupport.relativePaletteSourcePath(root.getPath(), source.getPath()));
		assertEquals("", FlowStudioSupport.relativePaletteSourcePath(root.getPath(),
				new java.io.File(root.getParentFile(), "outside.flow.svelte").getPath()));

		var projectRoots = new java.util.LinkedHashMap<String, String>();
		projectRoots.put("frontbuilder.svelte", new java.io.File(root, "unrelated").getPath());
		projectRoots.put("lib_flow_frontbuilder_svelte", root.getPath());
		var location = FlowStudioSupport.resolvePaletteSourceLocation(projectRoots,
				"frontbuilder.svelte", "", source.getPath());
		assertEquals("lib_flow_frontbuilder_svelte", location.getString("project"));
		assertEquals("_flow/frontbuilder/svelte/components/DatePicker.flow.svelte",
				location.getString("relativePath"));

		location = FlowStudioSupport.resolvePaletteSourceLocation(projectRoots,
				"lib_flow_frontbuilder_svelte",
				"_flow/frontbuilder/svelte/components/DatePicker.flow.svelte", "");
		assertEquals("lib_flow_frontbuilder_svelte", location.getString("project"));
		assertEquals("_flow/frontbuilder/svelte/components/DatePicker.flow.svelte",
				location.getString("relativePath"));
	}

	@Test
	public void exposesPerformancePhasesOnlyForAnExplicitProfile() throws Exception {
		var regular = new JSONObject();
		var regularOwner = FlowStudioSupport.startPerformanceProfile(false, "regular");
		FlowStudioSupport.finishPerformanceProfile(regularOwner, regular);
		assertFalse(regular.has("_profile"));

		var profiled = new JSONObject();
		var profileOwner = FlowStudioSupport.startPerformanceProfile(true, "test.operation");
		assertTrue(profileOwner);
		FlowStudioSupport.performanceProfileMark("test.phase");
		FlowStudioSupport.finishPerformanceProfile(profileOwner, profiled);

		var profile = profiled.getJSONObject("_profile");
		assertEquals("flow.performance.v1", profile.getString("protocol"));
		assertEquals("test.operation", profile.getString("operation"));
		assertTrue(profile.getDouble("totalMs") >= 0);
		assertTrue(profile.getJSONObject("phases").has("test.phase"));
		assertTrue(profile.getJSONObject("phases").has("service.response"));
	}

	@Test
	public void preservesAProjectedTreeWhenOnlyCatalogDataIsInvalidated() throws Exception {
		var engine = new FlowEngine();
		var projected = candidate("frontends.svelte.routes.home", "frontAst", "home");
		projected.setParent(engine);
		engine.restoreFlowVirtualChildrenCache(List.of(projected));

		FlowStudioSupport.clearCatalogCache(engine, false);

		assertSame(projected, engine.snapshotFlowVirtualChildrenCache().get(0));
		assertSame(projected, engine.getFlowVirtualChildren().get(0));

		FlowStudioSupport.clearCatalogCache(engine);
		assertNull(engine.snapshotFlowVirtualChildrenCache());
	}

	@Test
	public void resolvesCurrentProjectionRatherThanDetachedViewerBean() throws Exception {
		for (var path : List.of("config", "custom.scope", "frontends.svelte.routes.home")) {
			var previous = candidate(path, "", "old");
			var current = candidate(path, "", "new");
			var owner = new TestContainer(current);
			previous.setParent(owner);
			current.setParent(owner);
			assertSame(current, FlowStudioSupport.currentProjectionRoot(previous.getParent(), SOURCE, path));
			assertNull(FlowStudioSupport.currentProjectionRoot(owner, "another-source", path));
			assertNull(FlowStudioSupport.currentProjectionRoot(owner, SOURCE, "missing"));
		}
	}

	@Test
	public void aPaletteInsertSelectsTheInsertedNodeOfTheFreshProjectionWithItsParent() throws Exception {
		var engine = new FlowEngine() {
			@Override public List<DatabaseObject> getDatabaseObjectChildren() { return List.of(); }
		};
		var root = candidate("projected.page", "frontAst", "page");
		root.setParent(engine);
		// the fresh projection, after the insert, holds the new node beside the one already there
		var structureInfo = new JSONObject().put("sourcePath", SOURCE).put("sourceMutationPath", "frontAst.slots.structure");
		var shellInfo = new JSONObject().put("sourcePath", SOURCE).put("sourceMutationPath", "frontAst.slots.structure.children[0]");
		var iconInfo = new JSONObject().put("sourcePath", SOURCE).put("sourceMutationPath", "frontAst.slots.structure.children[1]");
		var tree = new JSONObject().put("path", "projected.page").put("name", "page").put("info", root.getVirtualInfo())
				.put("children", new org.codehaus.jettison.json.JSONArray().put(new JSONObject()
						.put("path", "projected.page.structure").put("name", "structure").put("info", structureInfo.toString())
						.put("children", new org.codehaus.jettison.json.JSONArray()
								.put(new JSONObject().put("path", "projected.page.structure.shell").put("name", "shell")
										.put("info", shellInfo.toString()))
								.put(new JSONObject().put("path", "projected.page.structure.icon").put("name", "icon")
										.put("info", iconInfo.toString())))));
		assertTrue(root.replaceProjectedTree(tree));
		var structure = root.getDatabaseObjectChildren().get(0);
		var icon = structure.getDatabaseObjectChildren().get(1);
		// the provider selects the target of the mutation, as for a property edit
		var inserted = new JSONObject().put("done", true).put("id", engine.getFullQName())
				.put("selectionSourcePath", SOURCE).put("selectionMutationPath", "frontAst.slots.structure.children[1]")
				.put("selectionId", "icon").put("projected", true).put("selectionVirtualPath", "projected.page.structure");

		var result = FlowStudioSupport.insertedNodeSelection(inserted, root);
		assertEquals(icon.getFullQName(), result.getString("id"));
		assertEquals(structure.getFullQName(), result.getString("parentId"));
		assertEquals("projected.page.structure.icon", result.getString("selectionVirtualPath"));

		// a projection the insert did not replace does not hold the new node: the host resolves it
		var notProjected = new JSONObject().put("done", true).put("id", engine.getFullQName())
				.put("selectionSourcePath", SOURCE).put("selectionMutationPath", "frontAst.slots.structure.children[1]")
				.put("projected", false).put("selectionVirtualPath", "projected.page.structure");
		var unresolved = FlowStudioSupport.insertedNodeSelection(notProjected, root);
		assertEquals(engine.getFullQName(), unresolved.getString("id"));
		assertEquals("", unresolved.getString("selectionVirtualPath"));
		assertFalse(unresolved.has("parentId"));
	}

	@Test
	public void aPaletteBlockDroppedOnAnotherNodeGoesToTheSlotOfThatNode() throws Exception {
		var engine = new FlowEngine() {
			@Override public List<DatabaseObject> getDatabaseObjectChildren() { return List.of(); }
		};
		var root = candidate("projected.page", "frontAst", "page");
		root.setParent(engine);
		var blocks = new org.codehaus.jettison.json.JSONArray().put("ui.block").put("ui.directive");
		var cardPath = "frontAst.slots.structure.children[0]";
		var ifPath = cardPath + ".slots.children.children[2]";
		var tree = node("projected.page", "page", "frontAst", null, new JSONObject()
				.put("structure", slot(blocks, "frontAst.slots.structure.children")))
				.put("children", new org.codehaus.jettison.json.JSONArray().put(node("projected.page.structure", "structure",
						"frontAst.slots.structure.children", parentSlot("frontAst", "structure"), new JSONObject()
								.put("structure", slot(blocks, "frontAst.slots.structure.children")))
						.put("children", new org.codehaus.jettison.json.JSONArray().put(node("projected.page.structure.card", "card",
								cardPath, parentSlot("frontAst", "structure"), new JSONObject()
										.put("children", slot(blocks, cardPath + ".slots.children.children")))
								.put("children", new org.codehaus.jettison.json.JSONArray()
										.put(node("projected.page.structure.card.title", "title", cardPath + ".slots.children.children[0]",
												parentSlot(cardPath, "children"), new JSONObject()))
										.put(node("projected.page.structure.card.button", "button", cardPath + ".slots.children.children[1]",
												parentSlot(cardPath, "children"), new JSONObject().put("events", slot(
														new org.codehaus.jettison.json.JSONArray().put("ui.event"),
														cardPath + ".slots.children.children[1].slots.events.children"))))
										.put(node("projected.page.structure.card.when", "when", ifPath, parentSlot(cardPath, "children"),
												new JSONObject().put("then", new JSONObject().put("acceptsFrom", "parentSlot")
														.put("sourceMutationPath", ifPath + ".slots.then.children")))))))));
		assertTrue(root.replaceProjectedTree(tree));
		var structure = root.getDatabaseObjectChildren().get(0);
		var card = structure.getDatabaseObjectChildren().get(0);
		var title = card.getDatabaseObjectChildren().get(0);
		var button = card.getDatabaseObjectChildren().get(1);
		var when = card.getDatabaseObjectChildren().get(2);
		// the palette was computed for the Structure, the node selected when the block was dragged
		var icon = new JSONObject().put("type", "FrontendBlock").put("block", "svelte.icon")
				.put("targetKinds", new org.codehaus.jettison.json.JSONArray().put("frontendStructure"))
				.put("acceptedPositions", new org.codehaus.jettison.json.JSONArray().put("inside"))
				.put("traits", new org.codehaus.jettison.json.JSONArray().put("ui.block"))
				.put("targetPath", "projected.page.structure")
				.put("targetSlot", new JSONObject().put("id", "structure").put("accepts", blocks)
						.put("sourceMutationPath", "frontAst.slots.structure.children").put("sourcePath", "/project/" + SOURCE))
				.put("insert", new JSONObject().put("id", "icon").put("kind", "icon").put("tag", "Icon")
						.put("__frontendSourcePath", "/project/" + SOURCE));

		// inside the palette node, its own slot
		var mutation = FlowStudioSupport.frontendDropMutation(structure, "inside", icon);
		assertEquals("append", mutation.getString("op"));
		assertEquals("frontAst.slots.structure.children", mutation.getString("path"));
		assertEquals("/project/" + SOURCE, mutation.getString("__sourcePath"));
		// inside a container, its content, not the end of the Structure
		mutation = FlowStudioSupport.frontendDropMutation(card, "inside", icon);
		assertEquals("append", mutation.getString("op"));
		assertEquals(cardPath + ".slots.children.children", mutation.getString("path"));
		assertEquals(SOURCE, mutation.getString("__sourcePath"));
		assertFalse(mutation.getJSONObject("value").has("__frontendSourcePath"));
		assertTrue(FlowStudioSupport.canAddFrontendBlock(card, "inside", icon));
		// a slot inheriting the accepts of the slot holding its node
		assertEquals(ifPath + ".slots.then.children", FlowStudioSupport.frontendDropMutation(when, "inside", icon).getString("path"));
		// a button takes events only, a text nothing: the drop inside is refused, and goes beside them
		for (var leaf : List.of(title, button)) {
			assertFalse(FlowStudioSupport.canAddFrontendBlock(leaf, "inside", icon));
			assertNull(FlowStudioSupport.frontendDropMutation(leaf, "inside", icon));
			assertTrue(FlowStudioSupport.canAddFrontendBlock(leaf, "after", icon));
		}
		mutation = FlowStudioSupport.frontendDropMutation(button, "after", icon);
		assertEquals("insert", mutation.getString("op"));
		assertEquals(cardPath + ".slots.children.children", mutation.getString("path"));
		assertEquals(2, mutation.getInt("index"));
		mutation = FlowStudioSupport.frontendDropMutation(title, "before", icon);
		assertEquals(0, mutation.getInt("index"));
		// beside the card, in the Structure slot of the page, whatever form its source path takes
		mutation = FlowStudioSupport.frontendDropMutation(card, "after", icon);
		assertEquals("frontAst.slots.structure.children", mutation.getString("path"));
		assertEquals(1, mutation.getInt("index"));
		// an event goes to the events of the button, never in a content slot
		var event = new JSONObject(icon.toString()).put("block", "svelte.onclick")
				.put("traits", new org.codehaus.jettison.json.JSONArray().put("ui.event"))
				.put("insert", new JSONObject().put("id", "onclick").put("kind", "click").put("tag", "OnClick"));
		assertEquals(cardPath + ".slots.children.children[1].slots.events.children",
				FlowStudioSupport.frontendDropMutation(button, "inside", event).getString("path"));
		assertFalse(FlowStudioSupport.canAddFrontendBlock(card, "inside", event));
		assertFalse(FlowStudioSupport.canAddFrontendBlock(title, "after", event));
		// an item of a provider that does not tell the traits: the accepts of its slot stand for them
		var untyped = new JSONObject(icon.toString());
		untyped.remove("traits");
		assertEquals(cardPath + ".slots.children.children", FlowStudioSupport.frontendDropMutation(card, "inside", untyped).getString("path"));
		// a read-only slot takes nothing
		var readOnly = (FlowVirtualObject) card;
		var info = readOnly.getVirtualInfoObject();
		info.getJSONObject("slots").getJSONObject("children").put("sourceWritable", false);
		readOnly.setVirtualInfo(info.toString());
		assertFalse(FlowStudioSupport.canAddFrontendBlock(card, "inside", icon));
		assertFalse(FlowStudioSupport.canAddFrontendBlock(title, "after", icon));
	}

	@Test
	public void aProviderActionDroppedOnAnotherNodeLetsTheProviderChooseItsSlot() throws Exception {
		var flow = new Flow() {
			@Override public List<DatabaseObject> getDatabaseObjectChildren() { return List.of(); }
		};
		flow.setName("backend");
		var slot = new FlowVirtualObject();
		slot.setParent(flow);
		slot.setVirtualPath("nodes");
		var other = new FlowVirtualObject();
		other.setParent(slot);
		other.setVirtualPath("nodes[0]");
		var data = new JSONObject().put("authoringAction", new JSONObject().put("id", "provider.action"))
				.put("acceptedPositions", new org.codehaus.jettison.json.JSONArray().put("inside"))
				.put("targetSlot", new JSONObject().put("id", "nodes")).put("targetPath", "nodes");
		var transfer = new JSONObject().put("data", data);
		for (var target : List.of(slot, other)) {
			var slotIds = new java.util.ArrayList<String>();
			var bridge = new FlowEngineBridge() {
				@Override public JSONObject authoringMutate(Flow owner, JSONObject options) {
					slotIds.add(options.optJSONObject("action").optString("targetSlotId", "none"));
					try { return new JSONObject().put("ok", false); }
					catch (Exception e) { throw new AssertionError(e); }
				}
			};
			FlowStudioSupport.addFromPalette(target, "inside", transfer, bridge);
			assertEquals(List.of(target == slot ? "nodes" : "none"), slotIds);
		}
	}

	private JSONObject node(String path, String name, String mutationPath, JSONObject parentSlot, JSONObject slots) throws Exception {
		var info = new JSONObject().put("sourcePath", SOURCE).put("sourceMutationPath", mutationPath)
				.put("sourceWritable", true).put("slots", slots);
		if (parentSlot != null) {
			info.put("parentSlot", parentSlot);
		}
		return new JSONObject().put("path", path).put("name", name).put("info", info.toString());
	}

	private JSONObject slot(org.codehaus.jettison.json.JSONArray accepts, String mutationPath) throws Exception {
		return new JSONObject().put("accepts", accepts).put("sourceMutationPath", mutationPath).put("sourceWritable", true);
	}

	private JSONObject parentSlot(String ownerPath, String slotId) throws Exception {
		// the provider names the source relative to the project, the palette absolute
		return new JSONObject().put("ownerPath", ownerPath).put("slotId", slotId)
				.put("sourcePath", "frontAst".equals(ownerPath) ? "/project/" + SOURCE : SOURCE);
	}

	private FlowVirtualObject candidate(String virtualPath, String mutationPath, String id) throws Exception {
		var candidate = new FlowVirtualObject();
		candidate.setVirtualPath(virtualPath);
		candidate.setVirtualInfo(new JSONObject()
				.put("sourcePath", SOURCE)
				.put("sourceRelativePath", SOURCE)
				.put("sourceMutationPath", mutationPath)
				.toString());
		candidate.setDefinition(new JSONObject().put("id", id).toString());
		return candidate;
	}

	private static final class TestContainer extends DatabaseObject {
		private static final long serialVersionUID = 1L;
		private final List<DatabaseObject> children;

		private TestContainer(DatabaseObject... children) {
			this.children = List.of(children);
		}

		@Override
		public List<DatabaseObject> getDatabaseObjectChildren() {
			return children;
		}
	}
}
