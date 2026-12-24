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

import java.util.List;

import org.junit.Test;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.flow.FlowEngine;
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.EngineException;

public class FlowEngineBridgeCacheTest {
	@Test
	public void aggregatesNestedPerformanceDurationsWithoutMovingTheProfileCursor() throws Exception {
		var response = new JSONObject();
		var owner = FlowStudioSupport.startPerformanceProfile(true, "nested-proof");
		FlowStudioSupport.performanceProfileAdd("frontend.model.authoring.serialize", 1_500_000L);
		FlowStudioSupport.performanceProfileAdd("frontend.model.authoring.serialize", 2_500_000L);
		FlowStudioSupport.finishPerformanceProfile(owner, response);

		var profile = response.getJSONObject("_profile");
		assertEquals(4.0, profile.getJSONObject("phases")
				.getDouble("frontend.model.authoring.serialize"), 0.001);
		assertTrue(profile.getJSONObject("phases").has("service.response"));
	}

	@Test
	public void keepsTheSourceMemoAcrossDataInvalidationsUntilTheCachesAreCleared() throws Exception {
		FlowEngineBridge.clearCaches();
		var builds = new java.util.concurrent.atomic.AtomicInteger();
		java.util.concurrent.Callable<String> builder = () -> "{\"parsed\":" + builds.incrementAndGet() + "}";
		assertEquals("{\"parsed\":1}", FlowEngineBridge.sharedSourceMemo("memo-test\nsource", "1", builder));
		assertEquals("{\"parsed\":1}", FlowEngineBridge.sharedSourceMemo("memo-test\nsource", "1", builder));
		FlowEngineBridge.invalidateDataCaches();
		assertEquals("Its keys name what it depends on: a data invalidation keeps it", "{\"parsed\":1}",
				FlowEngineBridge.sharedSourceMemo("memo-test\nsource", "1", builder));
		assertEquals("{\"parsed\":2}", FlowEngineBridge.sharedSourceMemo("memo-test\nsource", "2", builder));
		FlowEngineBridge.clearSharedMetadata();
		assertEquals("{\"parsed\":3}", FlowEngineBridge.sharedSourceMemo("memo-test\nsource", "2", builder));
		FlowEngineBridge.clearCaches();
		assertEquals("{\"parsed\":4}", FlowEngineBridge.sharedSourceMemo("memo-test\nsource", "2", builder));
		FlowEngineBridge.clearCaches();
	}

	@Test
	public void exposesAnUnambiguousRhinoRevealEntryPoint() throws Exception {
		assertEquals(void.class, FlowEngineBridge.class
				.getMethod("notifySourceMutationWithReveal", String.class, String.class, boolean.class)
				.getReturnType());
	}

	@Test
	public void preservesBrowserDescriptorsForAdminEvents() throws Exception {
		var payload = FlowEngineBridge.browserEventPayload(new JSONObject()
					.put("kind", "frontbuilder.svelte.dev")
					.put("project", "Demo")
					.put("url", "/convertigo/gw/ticket/")
					.toString());

		assertEquals("Demo", payload.getString("project"));
		assertEquals("frontbuilder.svelte.dev", payload.getString("kind"));
	}

	@Test
	public void keepsNoResponseTheFlowEngineMarksNotCacheable() throws Exception {
		var request = new JSONObject().put("target", "engine");
		assertTrue(FlowEngineBridge.isCacheableResponse("describeTree", request, new JSONObject().put("children", "[]")));
		assertFalse("a tree with an invalid frontend model", FlowEngineBridge.isCacheableResponse("describeTree", request,
				new JSONObject().put("cacheable", false)));
		assertFalse(FlowEngineBridge.isCacheableResponse("describeTree", request, null));
		assertFalse("a method never cached", FlowEngineBridge.isCacheableResponse("run", request, new JSONObject()));
	}

	@Test
	public void distinguishesRuntimeSourcesFromAuthoringData() {
		assertTrue(FlowEngineBridge.requiresRuntimeCacheInvalidation("_flow/Engine.js"));
		assertTrue(FlowEngineBridge.requiresRuntimeCacheInvalidation("_flow/modules/runtime.js"));
		assertTrue(FlowEngineBridge.requiresRuntimeCacheInvalidation("_flow\\lib\\helper.js"));
		assertFalse(FlowEngineBridge.requiresRuntimeCacheInvalidation("other/Engine.js"));

		assertFalse(FlowEngineBridge.requiresRuntimeCacheInvalidation("_flow/engine.yaml"));
		assertFalse(FlowEngineBridge.requiresRuntimeCacheInvalidation("_flow/blocks/list/map.block.js"));
		assertFalse(FlowEngineBridge.requiresRuntimeCacheInvalidation(
				"_flow/frontbuilder/svelte/model/app/src/routes/+page.flow.svelte"));
	}

	@Test
	public void recognizesFrontendModelsAndDrafts() {
		assertTrue(FlowEngineBridge.isFrontendAuthoringSourcePath(
				"_flow/frontbuilder/svelte/model/app/src/routes/+page.flow.svelte"));
		assertTrue(FlowEngineBridge.isFrontendAuthoringSourcePath(
				"/_flow/frontbuilder/svelte/.flow-drafts/draft/src/routes/+page.flow.svelte"));

		assertFalse(FlowEngineBridge.isFrontendAuthoringSourcePath(
				"_flow/frontbuilder/svelte/components/Text.flow.svelte"));
		assertFalse(FlowEngineBridge.isFrontendAuthoringSourcePath("_flow/flows/MyFlow.flow.js"));
		assertFalse(FlowEngineBridge.isFrontendAuthoringSourcePath("other/frontbuilder/svelte/model/app/src/routes/+page.flow.svelte"));
	}

	@Test
	public void serializesOnlyFrontendDocumentProviderCalls() throws Exception {
		assertTrue(FlowEngineBridge.usesFrontendDocumentProvider("authoringMutate",
				new JSONObject().put("action", new JSONObject().put("surface", "frontend"))));
		assertTrue(FlowEngineBridge.usesFrontendDocumentProvider("authoringMutate", new JSONObject().put("surface", "frontend")));
		assertFalse(FlowEngineBridge.usesFrontendDocumentProvider("authoringMutate", new JSONObject().put("surface", "virtual")));
		assertTrue(FlowEngineBridge.usesFrontendDocumentProvider("authoringTree",
				new JSONObject().put("surface", "frontend")));
		assertTrue(FlowEngineBridge.usesFrontendDocumentProvider("authoringPalette",
				new JSONObject().put("surface", "frontend")));
		assertTrue(FlowEngineBridge.usesFrontendDocumentProvider("propertyEditor",
				new JSONObject().put("frontendSourceDrafts", new JSONObject())));
		assertTrue(FlowEngineBridge.usesFrontendDocumentProvider("describeTree",
				new JSONObject().put("target", "engine").put("frontendSourceDrafts", new JSONObject())));
		assertTrue(FlowEngineBridge.usesFrontendDocumentProvider("applySourceMutation",
				new JSONObject().put("target", "frontendSource").put("frontendSourceDrafts", new JSONObject())));

		assertTrue(FlowEngineBridge.usesFrontendDocumentProvider("contextAction", new JSONObject()
				.put("frontendSourceDrafts", new JSONObject()).put("action", new JSONObject().put("id", "frontbuilder.svelte.generate"))));
		assertFalse("a production build runs out of the authoring lock", FlowEngineBridge.usesFrontendDocumentProvider(
				"contextAction", new JSONObject().put("frontendSourceDrafts", new JSONObject())
						.put("action", new JSONObject().put("id", "frontbuilder.svelte.build").put("authoring", false))));

		assertFalse(FlowEngineBridge.usesFrontendDocumentProvider("authoringTree",
				new JSONObject().put("surface", "backend")));
		assertFalse(FlowEngineBridge.usesFrontendDocumentProvider("propertyEditor", new JSONObject()));
		assertFalse(FlowEngineBridge.usesFrontendDocumentProvider("applyMutation",
				new JSONObject().put("surface", "frontend").put("frontendSourceDrafts", new JSONObject())));
	}

	@Test
	public void exposesFrontendAuthoringLockMetrics() throws Exception {
		Class<?> statsClass = null;
		for (var candidate : FlowEngineBridge.class.getDeclaredClasses()) {
			if ("InvocationStats".equals(candidate.getSimpleName())) {
				statsClass = candidate;
				break;
			}
		}
		assertTrue("InvocationStats must remain available", statsClass != null);

		var constructor = statsClass.getDeclaredConstructor(String.class, String.class);
		constructor.setAccessible(true);
		var stats = constructor.newInstance("lib_flow_engine.Engine", "authoringPalette");
		var record = statsClass.getDeclaredMethods();
		java.lang.reflect.Method recordMethod = null;
		java.lang.reflect.Method toJsonMethod = null;
		for (var method : record) {
			if ("record".equals(method.getName())) {
				recordMethod = method;
			} else if ("toJson".equals(method.getName())) {
				toJsonMethod = method;
			}
		}
		assertTrue("InvocationStats.record must remain available", recordMethod != null);
		assertTrue("InvocationStats.toJson must remain available", toJsonMethod != null);
		recordMethod.setAccessible(true);
		toJsonMethod.setAccessible(true);
		recordMethod.invoke(stats, 12_000_000L, null, false, true, true, true,
				5_000_000L, 7_000_000L, 3_000_000L, 1_000_000L);

		var json = (JSONObject) toJsonMethod.invoke(stats);
		assertEquals(1L, json.getLong("authoringLockCalls"));
		assertEquals(1L, json.getLong("authoringLockContentions"));
		assertEquals(5.0, json.getDouble("authoringLockWaitTotalMs"), 0.001);
		assertEquals(7.0, json.getDouble("authoringLockHeldTotalMs"), 0.001);
		assertEquals(3.0, json.getDouble("methodFingerprintTotalMs"), 0.001);
		assertEquals(1.0, json.getDouble("methodCacheLookupTotalMs"), 0.001);

		var cacheInfo = FlowEngineBridge.class.getDeclaredMethod("bridgeCacheInfo", String.class);
		cacheInfo.setAccessible(true);
		var bridgeInfo = (JSONObject) cacheInfo.invoke(null, "lib_flow_engine.Engine");
		assertTrue(bridgeInfo.has("frontendAuthoringLocks"));
		assertEquals(32, bridgeInfo.getInt("frontendAuthoringSingleFlightLimit"));
		assertTrue(bridgeInfo.has("frontendAuthoringSingleFlightActive"));
		assertTrue(bridgeInfo.has("frontendAuthoringSingleFlightFollowers"));
	}

	@Test
	public void servesOptimisticReadsOnlyOutsideMutationWindows() {
		var gate = new FlowEngineBridge.FrontendAuthoringMutationGate();
		var initial = gate.readStamp();
		assertTrue(initial >= 0);
		assertTrue(gate.canServe(initial));

		gate.beginMutation();
		assertEquals(-1L, gate.readStamp());
		assertFalse(gate.canServe(initial));
		gate.endMutation();

		var after = gate.readStamp();
		assertTrue(after > initial);
		assertTrue(gate.canServe(after));
		assertFalse(gate.canServe(initial));
	}

	@Test
	public void sharesIdenticalFrontendAuthoringMisses() throws Exception {
		var leader = FlowEngineBridge.acquireFrontendAuthoringFlight("same-authoring-request");
		var follower = FlowEngineBridge.acquireFrontendAuthoringFlight("same-authoring-request");
		try {
			assertNotNull(leader);
			assertTrue(leader.leader());
			assertNotNull(follower);
			assertFalse(follower.leader());

			leader.complete(new JSONObject().put("ok", true).put("value", "shared"));
			assertEquals("shared", follower.await().getString("value"));
		} finally {
			FlowEngineBridge.releaseFrontendAuthoringFlight(leader);
			FlowEngineBridge.releaseFrontendAuthoringFlight(follower);
		}
	}

	@Test
	public void propagatesSingleFlightLeaderFailures() {
		var leader = FlowEngineBridge.acquireFrontendAuthoringFlight("failing-authoring-request");
		var follower = FlowEngineBridge.acquireFrontendAuthoringFlight("failing-authoring-request");
		try {
			leader.completeExceptionally(new EngineException("expected single-flight failure"));
			try {
				follower.await();
				throw new AssertionError("The follower must receive the leader failure.");
			} catch (EngineException e) {
				assertEquals("expected single-flight failure", e.getMessage());
			}
		} finally {
			FlowEngineBridge.releaseFrontendAuthoringFlight(leader);
			FlowEngineBridge.releaseFrontendAuthoringFlight(follower);
		}
	}

	@Test
	public void boundsIndependentFrontendAuthoringMisses() {
		var leaders = new java.util.ArrayList<FlowEngineBridge.FrontendAuthoringFlight>();
		try {
			for (var i = 0; i < 32; i++) {
				var flight = FlowEngineBridge.acquireFrontendAuthoringFlight("bounded-authoring-request-" + i);
				assertNotNull(flight);
				assertTrue(flight.leader());
				leaders.add(flight);
			}
			assertNull(FlowEngineBridge.acquireFrontendAuthoringFlight("bounded-authoring-overflow"));
		} finally {
			leaders.forEach(FlowEngineBridge::releaseFrontendAuthoringFlight);
		}
	}

	@Test
	public void cachesFrontendAuthoringTreesWithTheirStrictRequestFingerprint() throws Exception {
		var method = FlowEngineBridge.class.getDeclaredMethod("isCacheableMethod", String.class, JSONObject.class);
		method.setAccessible(true);
		var request = new JSONObject()
				.put("surface", "frontend")
				.put("focusPath", "frontends.svelte.routes.home.structure.title")
				.put("frontendSourceDrafts", new JSONObject().put("page.flow.svelte", "draft"));

		assertTrue((boolean) method.invoke(null, "authoringTree", request));
		assertFalse((boolean) method.invoke(null, "applySourceMutation", request));
	}

	@Test
	public void asksTheMenuOfAFrontendNodeAgainAsARead() throws Exception {
		var kept = FlowEngineBridge.class.getDeclaredMethod("isCacheableMethod", String.class, JSONObject.class);
		kept.setAccessible(true);
		var invalidates = FlowEngineBridge.class.getDeclaredMethod("invalidatesMethodResponseCache", String.class, JSONObject.class);
		invalidates.setAccessible(true);
		var request = new JSONObject()
				.put("frontendSourceDrafts", new JSONObject())
				.put("targetObject", new JSONObject().put("kind", "frontendBuilder").put("path", "frontends.builder_svelte"));

		assertFalse("its state changes without a source: asked again", (boolean) kept.invoke(null, "contextMenu", request));
		assertFalse("a read: the kept responses stay", (boolean) invalidates.invoke(null, "contextMenu", request));
		assertTrue("an action of the same node may write", (boolean) invalidates.invoke(null, "contextAction", request));
		assertTrue("the menu of the engine is kept", (boolean) kept.invoke(null, "contextMenu", new JSONObject()));
	}

	@Test
	public void theUsagesOfAnObjectAreReadAtEachSelectionWithoutLosingTheKeptResponses() throws Exception {
		var invalidates = FlowEngineBridge.class.getDeclaredMethod("invalidatesMethodResponseCache", String.class, JSONObject.class);
		invalidates.setAccessible(true);
		assertFalse((boolean) invalidates.invoke(null, "objectUsages", new JSONObject()));
	}

	@Test
	public void aChangeWrittenInAnotherFileProjectsTheTreeAgain() throws Exception {
		var answer = new JSONObject().put("ok", true);
		var bridge = new FlowEngineBridge() {
			@Override
			JSONObject invoke(String engineQName, String method, JSONObject request, Context convertigoContext,
					org.mozilla.javascript.Context cx, org.mozilla.javascript.Scriptable scope) {
				return answer;
			}
		};
		var engine = new FlowEngine();
		engine.restoreFlowVirtualChildrenCache(List.of(new FlowVirtualObject()));
		answer.put("source", engine.getEngineSource());
		bridge.applyMutation(engine, new JSONObject());
		assertNotNull("nothing written: the tree stays", engine.snapshotFlowVirtualChildrenCache());

		answer.put("written", true);
		bridge.applyMutation(engine, new JSONObject());
		assertNull("the entity model is not in the Engine source", engine.snapshotFlowVirtualChildrenCache());
	}
}
