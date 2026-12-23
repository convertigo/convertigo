package com.twinsoft.convertigo.engine.admin.services.studio.treeview;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;
import org.junit.Test;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.sequences.GenericSequence;
import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.beans.flow.FlowEngine;
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.beans.steps.SimpleStep;

public class GetChildrenStateTest {
	@Test
	public void rejectsAnOldProjectionWhenRequestablesAreAddedOrRemoved() throws Exception {
		var engine = new FlowEngine();
		var project = new Project() {
			@Override public FlowEngine getFlowEngine() { return engine; }
		};
		var requestable = new GenericSequence();
		var projection = List.<DatabaseObject>of(new FlowVirtualObject());
		engine.restoreFlowVirtualChildrenCache(projection);
		var beforeAdd = engine.requestableRevision();
		project.add(requestable);
		assertNull(engine.snapshotFlowVirtualChildrenCache());
		assertTrue(engine.requestableRevision().number() > beforeAdd.number());

		engine.restoreFlowVirtualChildrenCache(projection);
		var beforeRemove = engine.requestableRevision();
		project.remove(requestable);
		assertNull(engine.snapshotFlowVirtualChildrenCache());
		assertFalse(engine.restoreFlowVirtualChildrenCache(projection, beforeRemove));
	}

	@Test
	public void distinguishesEmptyContainersFromLeaves() throws Exception {
		var container = new FlowVirtualObject();
		container.setVirtualKind("frontendContainerBlock");
		var leaf = new FlowVirtualObject();
		leaf.setVirtualKind("frontendWidget");

		assertEquals(0, Get.lazyChildrenState(container, false));
		assertEquals(0, Get.loadedChildrenState(container, new JSONArray(), false));
		assertFalse((Boolean) Get.lazyChildrenState(leaf, false));
		assertFalse((Boolean) Get.loadedChildrenState(leaf, new JSONArray(), false));
	}

	@Test
	public void announcesComputedChildrenWithoutComputingThem() throws Exception {
		var flow = new Flow() {
			@Override
			public boolean hasDatabaseObjectChildren() {
				throw new AssertionError("the children of a Flow are computed when its node is expanded");
			}
		};
		var flowEngine = new FlowEngine() {
			@Override
			public boolean hasDatabaseObjectChildren() {
				throw new AssertionError("the children of a FlowEngine are computed when its node is expanded");
			}
		};

		for (var flowMode : new boolean[] { false, true }) {
			assertEquals(Boolean.TRUE, Get.lazyChildrenState(flow, flowMode));
			assertEquals(Boolean.TRUE, Get.lazyChildrenState(flowEngine, flowMode));
		}
	}

	@Test
	public void preservesLoadedChildrenForContainers() throws Exception {
		var container = new FlowVirtualObject();
		container.setVirtualKind("frontendContainerBlock");
		var children = new JSONArray().put("child");

		assertSame(children, Get.loadedChildrenState(container, children, false));
	}

	@Test
	public void marksEngineAndProjectRowsFromTheCurrentProjection() throws Exception {
		var engine = new FlowEngine() {
			@Override
			public List<DatabaseObject> getFlowVirtualChildren() {
				throw new AssertionError("serializing a badge must not project the tree");
			}
		};
		var project = new Project() {
			@Override
			public FlowEngine getFlowEngine() {
				return engine;
			}
		};
		var warning = new FlowVirtualObject();
		warning.setVirtualInfo("{\"diagnostics\":[{\"severity\":\"warning\"}]}");
		var error = new FlowVirtualObject();
		error.setVirtualInfo("{\"diagnostics\":[{\"severity\":\"error\",\"message\":\"refused\"}]}");
		var parent = new FlowVirtualObject() {
			@Override
			public List<DatabaseObject> getDatabaseObjectChildren() {
				return List.of(warning, error);
			}
		};
		var rows = List.<DatabaseObject>of(engine, project);
		for (var object : rows) {
			var row = new JSONObject().put("children", true);
			Get.putDiagnostics(object, row);
			assertEquals("{\"children\":true}", row.toString());
		}

		engine.restoreFlowVirtualChildrenCache(List.of(parent));
		for (var object : rows) {
			var row = new JSONObject().put("children", true);
			Get.putDiagnostics(object, row);
			assertEquals("error", row.getString("diagnosticsBelow"));
			assertEquals("refused", row.getJSONObject("diagnosticBelow").getString("message"));
			assertFalse(row.has("diagnostics"));
		}
		error.setVirtualInfo("");
		for (var object : rows) {
			var row = new JSONObject();
			Get.putDiagnostics(object, row);
			assertEquals("warning", row.getString("diagnosticsBelow"));
		}

		warning.setVirtualInfo("{\"diagnostics\":[{\"severity\":\"info\"},{\"severity\":\"warning\"}]}");
		assertEquals("warning", warning.worstDiagnostic().getString("severity"));
		warning.setVirtualInfo("{\"diagnostics\":[{\"severity\":\"info\",\"message\":\"Partial page\"}]}");
		var informed = new JSONObject();
		Get.putDiagnostics(warning, informed);
		assertEquals("info", informed.getJSONArray("diagnostics").getJSONObject(0).getString("severity"));
		for (var object : List.<DatabaseObject>of(parent, engine, project)) {
			var ancestor = new JSONObject();
			Get.putDiagnostics(object, ancestor);
			assertFalse(ancestor.has("diagnosticsBelow"));
			assertFalse(ancestor.has("diagnosticBelow"));
		}

		engine.clearFlowVirtualChildrenCache();
		var row = new JSONObject().put("children", true);
		var unchanged = row.toString();
		Get.putDiagnostics(project, row);
		assertEquals(unchanged, row.toString());
		Get.putDiagnostics(new Project(), row);
		assertEquals(unchanged, row.toString());
	}

	@Test
	public void exposesDescriptorIconsAsIconifyIdentifiers() throws Exception {
		var avatar = new FlowVirtualObject();
		avatar.setDefinition(new org.codehaus.jettison.json.JSONObject()
				.put("icon", "mdi:account-circle-outline")
				.toString());
		assertEquals("mdi:account-circle-outline", Get.iconifyIcon(avatar));

		var image = new FlowVirtualObject();
		image.setDefinition(new org.codehaus.jettison.json.JSONObject()
				.put("icon", "/images/image.png")
				.toString());
		assertEquals("", Get.iconifyIcon(image));
	}

	@Test
	public void exposesFlowAndBackendEnabledState() throws Exception {
		var enabledFlow = new FlowVirtualObject();
		assertEquals(Boolean.TRUE, Get.enabledState(enabledFlow));

		var disabledDefinition = new FlowVirtualObject();
		disabledDefinition.setDefinition(new org.codehaus.jettison.json.JSONObject()
				.put("disabled", true)
				.toString());
		assertEquals(Boolean.FALSE, Get.enabledState(disabledDefinition));

		var disabledInfo = new FlowVirtualObject();
		disabledInfo.setVirtualInfo(new org.codehaus.jettison.json.JSONObject()
				.put("disabled", true)
				.toString());
		assertEquals(Boolean.FALSE, Get.enabledState(disabledInfo));

		var backendStep = new SimpleStep();
		backendStep.setEnabled(false);
		assertEquals(Boolean.FALSE, Get.enabledState(backendStep));
	}
}
