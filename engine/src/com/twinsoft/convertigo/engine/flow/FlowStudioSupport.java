/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program  is free software; you  can redistribute it and/or
 * Modify  it  under the  terms of the  GNU  Affero General Public
 * License  as published by  the Free Software Foundation;  either
 * version  3  of  the  License,  or  (at your option)  any  later
 * version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY;  without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public
 * License along with this program;
 * if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.engine.flow;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

import org.apache.commons.io.FileUtils;
import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONException;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.beans.flow.FlowEngine;
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.beans.references.ProjectSchemaReference;
import com.twinsoft.convertigo.beans.variables.RequestableVariable;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.helpers.WalkHelper;
import com.twinsoft.convertigo.engine.util.RequiredProjects;

public class FlowStudioSupport {

	private static final String FLOW_BLOCK_TYPE = "FlowBlock";
	private static final String FLOW_BLOCK_DEFINITION_TYPE = "FlowBlockDefinition";
	private static final String FLOW_TYPE_DEFINITION_TYPE = "FlowTypeDefinition";
	private static final String FLOW_PROPERTY_DEFINITION_TYPE = "FlowPropertyDefinition";
	private static final String FLOW_HELPER_DEFINITION_TYPE = "FlowHelperDefinition";
	private static final String FRONTEND_BLOCK_TYPE = "FrontendBlock";
	private static final String FLOW_BLOCK_ID_PREFIX = "flowblock:";
	private static final String FLOW_BLOCK_DEFINITION_ID_PREFIX = "flowblockdef:";
	private static final String FRONTEND_BLOCK_ID_PREFIX = "frontendblock:";
	private static final String FLOW_TYPE_DEFINITION_ID = "flowtypedef:property";
	private static final String FLOW_PROPERTY_DEFINITION_ID = "flowpropdef:property";
	private static final String FLOW_HELPER_DEFINITION_ID = "flowhelperdef:function";
	private static final String FLOW_ICON = "/com/twinsoft/convertigo/beans/flow/images/flow_color_32x32.png";
	private static final String FLOW_VIRTUAL_ICON = "/com/twinsoft/convertigo/beans/flow/images/flowvirtualobject_color_32x32.png";
	private static final String FLOW_SCRIPT_ICON = "/com/twinsoft/convertigo/beans/extractionrules/siteclipper/images/rule_script_color_32x32.png";
	private static final Map<String, JSONObject> catalogCache = new ConcurrentHashMap<>();
	private static final ThreadLocal<PerformanceProfile> performanceProfile = new ThreadLocal<>();
	private static final int PALETTE_CATEGORIES_CACHE_LIMIT = 64;
	private static final Map<String, String> paletteCategoriesCache = Collections.synchronizedMap(
			new LinkedHashMap<String, String>(PALETTE_CATEGORIES_CACHE_LIMIT, 0.75f, true) {
				private static final long serialVersionUID = 1L;

				@Override
				protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
					return size() > PALETTE_CATEGORIES_CACHE_LIMIT;
				}
			});

	private FlowStudioSupport() {
	}

	private static final String VIRTUAL_CLIPBOARD_PROTOCOL = "convertigo.flow.virtual.clipboard.v1";

	public static String virtualRenameValue(FlowVirtualObject object) {
		var info = object.getVirtualInfoObject();
		return info == null ? object.getName() : info.optString("renameValue", object.getName());
	}

	/**
	 * Binding sources of one property of a frontend node, as every Studio editor
	 * host (Properties view, Source Picker) offers them.
	 */
	public static JSONObject frontendBindingSources(FlowEngine flowEngine, FlowVirtualObject object, String property) throws Exception {
		if (flowEngine == null || object == null || object.getVirtualPath().isBlank()) {
			return new JSONObject().put("ok", true).put("bindingSources", new JSONArray());
		}
		var response = new FlowEngineBridge().authoringTree(flowEngine, new JSONObject()
				.put("surface", "frontend")
				.put("focusPath", object.getVirtualPath())
				.put("bindingTargetPath", object.getSourceMutationPath())
				.put("bindingTargetSource", object.getSourcePath())
				.put("detail", "full")
				.put("includeBindings", true)
				.put("includeFrontendCatalog", false)
				.put("includeFlowCatalog", false)
				.put("property", property));
		var children = response.optJSONArray("children");
		var node = children == null || children.length() == 0 ? null : children.optJSONObject(0);
		var rawInfo = node == null ? null : node.opt("info");
		var info = rawInfo instanceof JSONObject object2 ? object2
				: rawInfo instanceof String text && !text.isBlank() ? new JSONObject(text) : null;
		var definitions = info == null ? null : info.optJSONObject("propertyDefinitions");
		var definition = definitions == null ? null : definitions.optJSONObject(property);
		var sources = definition == null ? null : definition.optJSONArray("bindingSources");
		return new JSONObject()
				.put("ok", response.optBoolean("ok", true))
				.put("bindingSources", sources == null ? new JSONArray() : sources);
	}

	public static boolean canRenameVirtualObject(FlowVirtualObject object) {
		var info = object.getVirtualInfoObject();
		return object.isDefinitionWritable() && info != null && info.optJSONObject("renameMutation") != null;
	}

	public static JSONObject renameVirtualObject(FlowVirtualObject object, String name) throws Exception {
		return renameVirtualObject(object, name, new FlowEngineBridge());
	}

	static JSONObject renameVirtualObject(FlowVirtualObject object, String name, FlowEngineBridge bridge) throws Exception {
		if (!canRenameVirtualObject(object)) {
			throw new EngineException("This projected object does not support renaming.");
		}
		var info = object.getVirtualInfoObject();
		var previousId = object.getFullQName();
		if (name.equals(virtualRenameValue(object))) {
			var unchanged = new JSONObject().put("ok", true).put("done", true).put("changed", false)
					.put("id", previousId).put("previousId", previousId);
			if (object.getParent() != null) unchanged.put("parentId", object.getParent().getFullQName());
			return unchanged;
		}
		// The provider owns both the identity and its mutation. The host only supplies
		// the user's value, irrespective of the projected kind or source dialect.
		var mutation = new JSONObject(info.getJSONObject("renameMutation").toString()).put("value", name);
		var response = applyProjectedMutation(flowAuthoringRoot(object), object, mutation, bridge);
		if (!isSuccessResponse(response)) {
			throw new EngineException("Unable to rename projected object: " + response.opt("error"));
		}
		return response.put("previousId", previousId);
	}

	/**
	 * What names an object in the sources of the project, for a provider that tells it before a rename.
	 * @return the usages to change, the ones nothing proves and the same names kept, by kind; null when nothing names it
	 */
	public static JSONObject renameUsages(FlowVirtualObject object, String name) throws Exception {
		return renameUsages(object, name, new FlowEngineBridge());
	}

	static JSONObject renameUsages(FlowVirtualObject object, String name, FlowEngineBridge bridge) throws Exception {
		var info = object.getVirtualInfoObject();
		if (info == null || info.optString("renameUsages").isEmpty() || name.equals(virtualRenameValue(object))
				|| !(flowAuthoringRoot(object) instanceof FlowEngine flowEngine)) {
			return null;
		}
		var response = bridge.previewMutation(flowEngine, new JSONObject(info.getJSONObject("renameMutation").toString()).put("value", name));
		if (!isSuccessResponse(response)) {
			throw new EngineException("Unable to rename projected object: " + response.opt("error"));
		}
		var usages = response.optJSONObject("usages");
		return usages == null || usages.getJSONArray("change").length() + usages.getJSONArray("unsure").length() == 0 ? null : usages;
	}

	/** Refuses the name an input of a Flow cannot take, before the objects that use it change. */
	public static void checkInputName(FlowVirtualObject input, String name) throws Exception {
		var mutation = new JSONObject(input.getVirtualInfoObject().getJSONObject("renameMutation").toString()).put("value", name);
		var response = new FlowEngineBridge().previewMutation((Flow) flowAuthoringRoot(input), mutation, false);
		if (!isSuccessResponse(response)) {
			throw new EngineException("Unable to rename projected object: " + response.opt("error"));
		}
	}

	public static JSONObject virtualClipboard(FlowVirtualObject source) throws EngineException {
		try {
			var clipboard = new JSONObject()
					.put("protocol", VIRTUAL_CLIPBOARD_PROTOCOL)
					.put("project", source.getProject() == null ? "" : source.getProject().getName())
					.put("sourcePath", source.getVirtualPath())
					.put("name", source.getName())
					.put("traits", source.getVirtualInfoObject() == null ? new JSONArray()
							: source.getVirtualInfoObject().optJSONArray("traits"))
					.put("value", source.getDefinitionValue() == null ? JSONObject.NULL : source.getDefinitionValue());
			if (flowAuthoringRoot(source) instanceof FlowEngine engine && !sourcePath(source).isBlank()
					&& !sourceMutationPath(source).isBlank()) {
				clipboard.put("sourceSnapshot", engine.getSource(sourcePath(source)))
						.put("snapshotSourcePath", sourcePath(source))
						.put("sourceMutationPath", sourceMutationPath(source));
			} else if (flowAuthoringRoot(source) instanceof Flow flow) {
				// the provider reads the whole object there: the tree gives its branches as other objects
				clipboard.put("flowSource", flow.getFlowSource());
			}
			return clipboard;
		} catch (JSONException e) {
			throw new EngineException("Unable to serialize Flow virtual clipboard data.", e);
		}
	}

	public static boolean isVirtualClipboard(String source) {
		if (source == null || source.isBlank() || source.charAt(0) != '{') {
			return false;
		}
		try {
			return VIRTUAL_CLIPBOARD_PROTOCOL.equals(new JSONObject(source).optString("protocol"));
		} catch (Exception e) {
			return false;
		}
	}

	public static JSONObject pasteVirtualClipboard(DatabaseObject targetDbo, String source) throws Exception {
		return pasteVirtualClipboard(targetDbo, source, "inside");
	}

	/** @param position inside the target, after it, else where its provider puts by default an object next to it or in it */
	public static JSONObject pasteVirtualClipboard(DatabaseObject targetDbo, String source, String position) throws Exception {
		return pasteVirtualClipboard(targetDbo, source, position, new FlowEngineBridge());
	}

	static JSONObject pasteVirtualClipboard(DatabaseObject targetDbo, String source, FlowEngineBridge bridge) throws Exception {
		return pasteVirtualClipboard(targetDbo, source, "inside", bridge);
	}

	static JSONObject pasteVirtualClipboard(DatabaseObject targetDbo, String source, String position, FlowEngineBridge bridge)
			throws Exception {
		var owner = flowAuthoringRoot(targetDbo);
		if ((!(owner instanceof FlowEngine) && !(owner instanceof Flow)) || !isVirtualClipboard(source)) {
			return new JSONObject().put("done", false).put("error", "The destination has no editable Flow source.");
		}
		var clipboard = new JSONObject(source);
		if (owner instanceof FlowEngine engine && targetDbo instanceof FlowVirtualObject target
				&& !sourcePath(target).isBlank()) {
			if (!isSourceBackedTarget(target) || !clipboard.has("sourceSnapshot")) {
				return new JSONObject().put("done", false).put("error",
						"Paste requires an editable source destination and a source snapshot. Copy the source object again.");
			}
			var mutation = new JSONObject().put("op", "paste").put("path", sourceMutationPath(target))
					.put("from", clipboard.optString("sourceMutationPath"))
					.put("sourceSnapshot", clipboard.getString("sourceSnapshot"))
					.put("snapshotSourcePath", clipboard.optString("snapshotSourcePath"));
			if (!"inside".equals(position)) {
				// its provider puts it in the target, or after it when the target does not hold such an object
				var itself = clipboard.optString("sourceMutationPath").equals(sourceMutationPath(target))
						&& clipboard.optString("snapshotSourcePath").equals(sourcePath(target))
						&& clipboard.optString("name").equals(target.getName());
				mutation.put("position", itself || "after".equals(position) ? "after" : "auto").put("traits", clipboard.optJSONArray("traits"));
			}
			var projectionRoot = frontendProjectionRoot(target, sourcePath(target));
			var response = applyProjectedSourceMutation(engine, target, sourcePath(target), mutation, bridge);
			var done = response.optBoolean("ok", false) && sourceMutationChanged(response);
			var result = withProjectionMetadata(new JSONObject().put("done", done)
					.put("id", done ? owner.getFullQName() : "")
					.put("selectionSourcePath", sourcePath(target))
					.put("selectionMutationPath", response.optString("selectionMutationPath", ""))
					.put("error", done ? JSONObject.NULL : flowErrorMessage(response)), response);
			return withProjectedSelection(result, projectionRoot);
		}
		if (clipboard.has("sourceSnapshot")) {
			return new JSONObject().put("done", false).put("error", "Select a compatible source-backed destination.");
		}
		return transfer(owner, targetDbo, new JSONObject()
				.put("sourcePath", clipboard.optString("sourcePath"))
				.put("position", "inside".equals(position) ? position : "auto")
				.put("name", clipboard.optString("name", "item"))
				.put("traits", clipboard.optJSONArray("traits"))
				.put("flowSource", clipboard.optString("flowSource"))
				.put("value", clipboard.opt("value")), bridge);
	}

	/** A copied or moved object goes to the target; its provider chooses the place and answers the new selection. */
	private static JSONObject transfer(DatabaseObject owner, DatabaseObject targetDbo, JSONObject transfer,
			FlowEngineBridge bridge) throws Exception {
		var targetPath = targetDbo instanceof FlowVirtualObject target ? target.getVirtualPath() : "";
		var topPath = targetPath.split("[.\\[]", 2)[0];
		transfer.put("targetPath", targetPath);
		var options = new JSONObject().put("surface", "virtual").put("includeTree", true)
				.put("projectionPaths", new JSONArray().put(topPath)).put("transfer", transfer);
		var response = owner instanceof Flow flow ? bridge.authoringMutate(flow, options)
				: bridge.authoringMutate((FlowEngine) owner, options);
		if (topPath.isBlank()) topPath = response.optString("selectionMutationPath", "").split("[.\\[]", 2)[0];
		var done = isSuccessResponse(response);
		var result = new JSONObject().put("done", done)
				.put("id", done ? owner.getFullQName() : "")
				.put("selectionMutationPath", done ? response.optString("selectionMutationPath", "") : "")
				.put("selectionVirtualPath", done ? response.optString("selectionVirtualPath", "") : "")
				.put("error", done ? JSONObject.NULL : response.opt("error"));
		if (done) {
			clearCatalogCache(owner);
			var sourceFile = owner instanceof Flow flow ? flow.getFlowSourceFile() : null;
			var projectedTree = findTreeNode(response, topPath);
			if (projectedTree != null) {
				result.put("projected", true).put("projectedRootPath", topPath)
						.put("projectedSourcePath", sourceFile == null ? "" : sourceFile.getAbsolutePath())
						.put("projectedTree", projectedTree);
				var projection = new FlowVirtualObject();
				projection.setParent(owner);
				projection.setVirtualPath(projectedTree.optString("path"));
				if (projection.replaceProjectedTree(projectedTree)) withProjectedSelection(result, projection);
			} else if (owner instanceof FlowEngine flowEngine) {
				withProjectedSelection(result, materializeEngineProjection(flowEngine, topPath, result));
			}
		}
		return result;
	}

	private static FlowVirtualObject materializeEngineProjection(FlowEngine engine, String path, JSONObject result) throws JSONException {
		var root = engineProjectionRoot(engine, path);
		if (root != null) {
			result.put("projected", true).put("projectedRootPath", path).put("projectedSourcePath", "");
		}
		return root;
	}

	/** Refresh display metadata from the provider projection, never from property-name heuristics. */
	public static boolean refreshVirtualObjectFromTree(FlowVirtualObject object, JSONObject tree) {
		var projected = findTreeNode(tree == null ? null : tree.optJSONObject("projectedTree"), object.getVirtualPath());
		if (projected == null) projected = findTreeNode(tree, object.getVirtualPath());
		return projected != null && object.replaceProjectedTree(projected);
	}

	private static final class PerformanceProfile {
		private final String operation;
		private final long startedNanos = System.nanoTime();
		private final long startedHeapBytes = usedHeapBytes();
		private final Map<String, Long> phases = new LinkedHashMap<>();
		private long lastNanos = startedNanos;

		private PerformanceProfile(String operation) {
			this.operation = operation;
		}

		private void mark(String phase) {
			var now = System.nanoTime();
			phases.merge(phase, now - lastNanos, Long::sum);
			lastNanos = now;
		}

		private void add(String phase, long nanos) {
			phases.merge(phase, Math.max(0, nanos), Long::sum);
		}

		private JSONObject toJson() throws JSONException {
			var phaseValues = new JSONObject();
			for (var entry : phases.entrySet()) {
				phaseValues.put(entry.getKey(), nanosToMillis(entry.getValue()));
			}
			return new JSONObject()
					.put("protocol", "flow.performance.v1")
					.put("operation", operation)
					.put("totalMs", nanosToMillis(System.nanoTime() - startedNanos))
					.put("heapDeltaBytes", usedHeapBytes() - startedHeapBytes)
					.put("cacheGeneration", FlowEngineBridge.cacheGeneration())
					.put("dataGeneration", FlowEngineBridge.dataGeneration())
					.put("phases", phaseValues);
		}
	}

	public static boolean startPerformanceProfile(boolean enabled, String operation) {
		if (!enabled || performanceProfile.get() != null) {
			return false;
		}
		performanceProfile.set(new PerformanceProfile(operation == null ? "flow" : operation));
		return true;
	}

	public static void performanceProfileMark(String phase) {
		var profile = performanceProfile.get();
		if (profile != null && phase != null && !phase.isBlank()) {
			profile.mark(phase);
		}
	}

	/**
	 * Adds an already measured nested duration without moving the sequential
	 * profile cursor. Dynamic engines can therefore break down a coarse phase
	 * without changing the existing end-to-end timings.
	 */
	public static void performanceProfileAdd(String phase, long nanos) {
		var profile = performanceProfile.get();
		if (profile != null && phase != null && !phase.isBlank() && nanos >= 0) {
			profile.add(phase, nanos);
		}
	}

	/**
	 * The documents a runtime provider computes for authoring (the front documents of a page or a component) are kept
	 * with its responses, in the authoring cache of the engine: one store on disk, in the local working directory or
	 * else in the workspace, cleared and bounded with them.
	 *
	 * @param key 64 hexadecimal characters, given by the provider from everything the document depends on
	 * @return the text kept for this key, null when there is none, when it cannot be used or when the cache is off
	 */
	public static String authoringDocument(String key) {
		var cache = key == null ? null : FlowAuthoringDiskCache.get();
		var parts = cache == null ? null : cache.read(key);
		return parts == null ? null : parts.get(AUTHORING_DOCUMENT_PART);
	}

	/**
	 * Keeps the text of a document, written in the background by the writer of the authoring cache: the request that
	 * computed it does not wait for its write.
	 *
	 * @param computeNanos the time the provider took to compute it: a document computed faster than reading it back
	 *            would be is not kept
	 * @return false when the cache is off: the document is computed again after a restart
	 */
	public static boolean keepAuthoringDocument(String key, String text, long computeNanos) {
		var cache = key == null || text == null ? null : FlowAuthoringDiskCache.get();
		if (cache == null) {
			return false;
		}
		cache.write(key, () -> Map.of(AUTHORING_DOCUMENT_PART, text), computeNanos, true);
		return true;
	}

	private static final String AUTHORING_DOCUMENT_PART = "document";

	public static void finishPerformanceProfile(boolean owner, JSONObject response) {
		if (!owner) {
			return;
		}
		var profile = performanceProfile.get();
		performanceProfile.remove();
		if (profile == null || response == null) {
			return;
		}
		try {
			profile.mark("service.response");
			response.put("_profile", profile.toJson());
		} catch (Exception e) {
			flowStudioWarn("Unable to expose Flow performance profile.", e);
		}
	}

	private static long usedHeapBytes() {
		var runtime = Runtime.getRuntime();
		return runtime.totalMemory() - runtime.freeMemory();
	}

	private static double nanosToMillis(long nanos) {
		return Math.round(nanos / 1000.0) / 1000.0;
	}

	public static boolean isFlowPaletteTarget(DatabaseObject dbo) {
		return flowAuthoringRoot(dbo) != null
				&& (dbo instanceof Flow || dbo instanceof FlowEngine || dbo instanceof FlowVirtualObject);
	}

	public static boolean isFlowContextTarget(DatabaseObject dbo) {
		return isFlowPaletteTarget(dbo);
	}

	public static String paletteKey(DatabaseObject dbo) {
		var root = flowAuthoringRoot(dbo);
		var project = root == null ? null : root.getProject();
		if (project == null) {
			return "";
		}
		var flowEngine = root instanceof FlowEngine engine ? engine : project.getFlowEngine();
		var engineQName = flowEngine == null || flowEngine.getEngineQName() == null || flowEngine.getEngineQName().isBlank()
				? FlowEngineBridge.DEFAULT_ENGINE_QNAME
				: flowEngine.getEngineQName();
		if (root instanceof Flow flow) {
			return project.getName() + "|" + engineQName + "|" + flow.getFullQName() + "|" + Integer.toHexString(flow.getFlowSource().hashCode());
		}
		return project.getName() + "|" + engineQName;
	}

	public static DatabaseObject resolveTreeObject(String id) throws Exception {
		if (id == null || id.isBlank() || id.contains("/")) {
			return null;
		}
		var direct = resolveRealTreeObject(id);
		if (direct != null) {
			return direct;
		}
		var rootId = flowRootId(id);
		if (rootId.isBlank()) {
			return null;
		}
		var root = resolveRealTreeObject(rootId);
		if (root == null) {
			return null;
		}
		var virtualPath = id.substring(rootId.length() + 1);
		for (var child : root.getDatabaseObjectChildren()) {
			var resolved = resolveVirtualTreeObject(child, id, virtualPath);
			if (resolved != null) {
				return resolved;
			}
		}
		return null;
	}

	public static JSONObject authoringReference(DatabaseObject databaseObject) {
		if (!(databaseObject instanceof FlowVirtualObject fvo)) {
			return null;
		}
		if (!isFrontendSourcePath(sourcePath(fvo))) {
			return null;
		}
		var sourceRelativePath = sourceRelativePath(fvo);
		var sourceMutationPath = sourceMutationPath(fvo);
		if (sourceRelativePath.isBlank() || sourceMutationPath.isBlank()) {
			return null;
		}
		// This is the AST identity, not a possibly homonymous business property.
		var definition = fvo.getDefinitionObject();
		var nodeId = definition == null ? null : definition.opt("id");
		try {
			var reference = new JSONObject()
					.put("nodeId", nodeId == null ? fvo.getName() : String.valueOf(nodeId))
					.put("sourceRelativePath", sourceRelativePath)
					.put("sourceMutationPath", sourceMutationPath);
			var project = fvo.getProject();
			return project == null ? reference : reference.put("sourceProject", project.getName());
		} catch (Exception e) {
			return null;
		}
	}

	public static String authoringSourceRelativePath(DatabaseObject databaseObject) {
		if (!(databaseObject instanceof FlowVirtualObject fvo) || !isFrontendSourcePath(sourcePath(fvo))) {
			return "";
		}
		return sourceRelativePath(fvo);
	}

	public static DatabaseObject resolveAuthoringReference(String projectName, JSONObject reference) throws Exception {
		if (reference == null || projectName == null || projectName.isBlank()) {
			return null;
		}
		var sourceProject = reference.optString("sourceProject", projectName);
		var project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(sourceProject, false);
		if (project == null || project.getFlowEngine() == null) {
			return null;
		}
		var sourceRelativePath = normalizeSourcePath(reference.optString("sourceRelativePath", ""));
		var sourceMutationPath = reference.optString("sourceMutationPath", "");
		if (sourceRelativePath.isBlank() || sourceMutationPath.isBlank()) {
			return null;
		}
		for (var child : project.getFlowEngine().getDatabaseObjectChildren()) {
			var resolved = resolveAuthoringReference(child, sourceRelativePath, sourceMutationPath);
			if (resolved != null) {
				return resolved;
			}
		}
		return null;
	}

	public static DatabaseObject resolveFrontendSource(String projectName, String sourceRelativePath) throws Exception {
		if (projectName == null || projectName.isBlank() || sourceRelativePath == null || sourceRelativePath.isBlank()) {
			return null;
		}
		var project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(projectName, false);
		if (project == null || project.getFlowEngine() == null) {
			return null;
		}
		var normalizedPath = normalizeSourcePath(sourceRelativePath);
		try {
			var sourceFile = new File(sourceRelativePath);
			if (sourceFile.isAbsolute() && project.getDirFile() != null) {
				normalizedPath = normalizeSourcePath(project.getDirFile().toPath().toAbsolutePath().normalize()
						.relativize(sourceFile.toPath().toAbsolutePath().normalize()).toString());
			}
		} catch (Exception e) {
			return null;
		}
		for (var child : project.getFlowEngine().getDatabaseObjectChildren()) {
			var resolved = findFrontendSource(child, normalizedPath);
			if (resolved != null) {
				return resolved;
			}
		}
		return null;
	}

	static DatabaseObject findFrontendSource(DatabaseObject candidate, String sourceRelativePath) {
		if (candidate instanceof FlowVirtualObject fvo
				&& sourceRelativePath.equals(sourceRelativePath(fvo))) {
			return fvo;
		}
		try {
			for (var child : candidate.getDatabaseObjectChildren()) {
				var resolved = findFrontendSource(child, sourceRelativePath);
				if (resolved != null) {
					return resolved;
				}
			}
		} catch (Exception e) {
		}
		return null;
	}

	private static DatabaseObject resolveAuthoringReference(DatabaseObject candidate, String sourceRelativePath,
			String sourceMutationPath) {
		if (candidate instanceof FlowVirtualObject fvo
				&& sourceRelativePath.equals(sourceRelativePath(fvo))
				&& sourceMutationPath.equals(sourceMutationPath(fvo))) {
			return fvo;
		}
		try {
			for (var child : candidate.getDatabaseObjectChildren()) {
				var resolved = resolveAuthoringReference(child, sourceRelativePath, sourceMutationPath);
				if (resolved != null) {
					return resolved;
				}
			}
		} catch (Exception e) {
		}
		return null;
	}

	private static String flowRootId(String id) throws Exception {
		var cursor = id.lastIndexOf('.');
		while (cursor > 0) {
			var candidate = id.substring(0, cursor);
			var dbo = resolveRealTreeObject(candidate);
			if (dbo instanceof Flow || dbo instanceof FlowEngine) {
				return candidate;
			}
			cursor = id.lastIndexOf('.', cursor - 1);
		}
		return "";
	}

	private static DatabaseObject resolveRealTreeObject(String id) throws Exception {
		if (Engine.theApp == null || Engine.theApp.databaseObjectsManager == null) {
			return null;
		}
		try {
			return Engine.theApp.databaseObjectsManager.getDatabaseObjectByQName(id);
		} catch (Exception e) {
			return null;
		}
	}

	private static DatabaseObject resolveVirtualTreeObject(DatabaseObject candidate, String id, String virtualPath) {
		if (candidate instanceof FlowVirtualObject fvo
				&& (id.equals(fvo.getFullQName()) || virtualPath.equals(fvo.getVirtualPath()) || virtualPath.equals(fvo.getName()))) {
			return fvo;
		}
		try {
			for (var child : candidate.getDatabaseObjectChildren()) {
				var resolved = resolveVirtualTreeObject(child, id, virtualPath);
				if (resolved != null) {
					return resolved;
				}
			}
		} catch (Exception e) {
		}
		return null;
	}

	public static void clearCatalogCache(DatabaseObject dbo) {
		clearCatalogCache(dbo, true);
	}

	static void clearCatalogCache(DatabaseObject dbo, boolean clearVirtualChildren) {
		var root = flowAuthoringRoot(dbo);
		if (clearVirtualChildren && root instanceof FlowEngine flowEngine) {
			flowEngine.clearFlowVirtualChildrenCache();
		}
		if (root instanceof Flow flow && flow.getProject() != null) {
			var flowEngine = flow.getProject().getFlowEngine();
			if (clearVirtualChildren && flowEngine != null) {
				flowEngine.requestableFilesChanged();
			}
			var flowPrefix = flow.getProject().getName() + "|" + effectiveEngineQName(flow) + "|" + flow.getFullQName() + "|";
			catalogCache.keySet().removeIf(key -> key.startsWith(flowPrefix));
			clearPaletteCategoriesCache(flowPrefix);
			return;
		}
		var key = paletteKey(dbo);
		if (key.isBlank()) {
			catalogCache.clear();
			paletteCategoriesCache.clear();
			return;
		}
		catalogCache.remove(key);
		clearPaletteCategoriesCache(key);
	}

	private static void clearPaletteCategoriesCache(String prefix) {
		synchronized (paletteCategoriesCache) {
			paletteCategoriesCache.keySet().removeIf(key -> key.startsWith(prefix));
		}
	}

	public static JSONObject contextMenu(DatabaseObject targetDbo) throws Exception {
		var root = flowAuthoringRoot(targetDbo);
		if (root == null) {
			return emptyContextMenu();
		}
		var request = contextRequest(root, targetDbo);
		var menu = root instanceof Flow flow
				? new FlowEngineBridge().contextMenu(flow, request)
				: new FlowEngineBridge().contextMenu((FlowEngine) root, request);
		return appendStudioClientActions(menu, targetDbo);
	}

	static JSONObject appendStudioClientActions(JSONObject menu, DatabaseObject targetDbo) throws Exception {
		if (menu == null || !menu.optBoolean("ok", false)) {
			return menu;
		}
		if (targetDbo instanceof FlowVirtualObject codeObject && isCodeSourceObject(codeObject)) {
			var codeItems = menu.optJSONArray("items");
			if (codeItems == null) {
				codeItems = new JSONArray();
				menu.put("items", codeItems);
			}
			appendStudioClientAction(codeItems, "studio.source.open", "Open source",
					"Edit the code of this definition.", "Source", "source.open", "mdi:file-code-outline",
					"icons/studio/beans/steps/jsource_16x16.png");
		}
		var target = targetObjectId(targetDbo);
		if (!target.isEmpty()) {
			var entity = targetEntity(targetDbo);
			var targetLabel = entity == null ? targetName(targetDbo) + ", the requestable or the Flow this node names."
					: entity.getVirtualPath().substring("entities.".length()) + ", the entity it names.";
			var targetItems = menu.optJSONArray("items");
			if (targetItems == null) {
				targetItems = new JSONArray();
				menu.put("items", targetItems);
			}
			appendStudioClientAction(targetItems, "studio.target.reveal", "Go to target",
					"Select " + targetLabel, "Flow", "target.reveal",
					"mdi:arrow-right-bold-outline", "", new JSONObject().put("targetId", target));
		}
		if (authoringReference(targetDbo) == null) {
			// Backend Flow node: the palette can still reveal its block type.
			if (targetDbo instanceof FlowVirtualObject fvo && "node".equals(fvo.getVirtualKind())
					&& fvo.getVirtualType() != null && !fvo.getVirtualType().isBlank()) {
				var backendItems = menu.optJSONArray("items");
				if (backendItems == null) {
					backendItems = new JSONArray();
					menu.put("items", backendItems);
				}
				appendStudioClientAction(backendItems, "studio.palette.reveal", "Reveal in palette",
						"Show this block type in the palette.", "Flow", "palette.reveal", "mdi:palette-outline",
						"icons/palette_16x16.png");
			}
			return menu;
		}
		var items = menu.optJSONArray("items");
		if (items == null) {
			items = new JSONArray();
			menu.put("items", items);
		}
		appendStudioClientAction(items, "studio.frontend.reveal", "Reveal in application",
				"Open the development preview and reveal this component.", "Frontend", "frontend.reveal", "mdi:target",
				"icons/studio/web_color_16x16.png");
		appendStudioClientAction(items, "studio.palette.reveal", "Reveal in palette",
				"Show this component type among the available frontend blocks.", "Frontend", "palette.reveal", "mdi:palette-outline",
				"icons/palette_16x16.png");
		appendStudioClientAction(items, "studio.definition.reveal", "Open block source",
				"Open the Flow Svelte or code contract provided by the component library.", "Frontend", "definition.reveal", "mdi:file-code-outline",
				"icons/studio/beans/steps/jsource_16x16.png");
		return menu;
	}

	/** A definition implemented as code (a Rhino block, its hooks, a Svelte component) is edited as source. */
	public static boolean isCodeSourceObject(FlowVirtualObject fvo) {
		var kind = fvo.getVirtualKind();
		var codeKind = "frontendBlockImplementation".equals(kind) || "blockHooks".equals(kind)
				|| ("blockImplementation".equals(kind) && !"flow".equals(fvo.getVirtualType()));
		var sourcePath = fvo.getSourcePath();
		return codeKind && sourcePath != null && !sourcePath.isBlank();
	}

	private static void appendStudioClientAction(JSONArray items, String id, String label, String description,
			String group, String clientAction, String icon, String iconFile16) throws Exception {
		appendStudioClientAction(items, id, label, description, group, clientAction, icon, iconFile16, new JSONObject());
	}

	private static void appendStudioClientAction(JSONArray items, String id, String label, String description,
			String group, String clientAction, String icon, String iconFile16, JSONObject payload) throws Exception {
		for (int i = 0; i < items.length(); i++) {
			var item = items.optJSONObject(i);
			if (item != null && id.equals(item.optString("id", ""))) {
				return;
			}
		}
		items.put(new JSONObject()
				.put("id", id)
				.put("label", label)
				.put("description", description)
				.put("group", group)
				.put("enabled", true)
				.put("payload", payload)
				.put("confirm", "")
				.put("icon", icon)
				.put("iconFile16", iconFile16)
				.put("placement", "")
				.put("clientAction", clientAction));
	}

	/**
	 * The name of the object a node names: its requestable (".Seq" or "Seq" in its own project, "other.Seq", "other.Conn.Tx"),
	 * or the Flow of its project that a flow.call runs or a component calls. Empty when it names none, or with a computed value.
	 */
	public static String targetName(DatabaseObject targetDbo) {
		return targetName(targetDbo, false);
	}

	private static String targetName(DatabaseObject targetDbo, boolean implicitOnly) {
		if (!(targetDbo instanceof FlowVirtualObject fvo) || fvo.getProject() == null) {
			return "";
		}
		try {
			var definition = fvo.getDefinitionObject();
			var props = definition == null ? null : definition.optJSONObject("props");
			if (props == null) {
				return "";
			}
			var project = fvo.getProject().getName();
			var requestable = props.opt(requestableProperty(fvo, props)) instanceof String value ? value.strip() : "";
			if (!requestable.isEmpty()) {
				if (implicitOnly) return "";
				var qname = requestable.startsWith(".") ? project + requestable : requestable;
				if (!qname.contains(".")) {
					qname = project + "." + qname;
				}
				return qname.matches("[A-Za-z0-9_$-]+(\\.[A-Za-z0-9_$-]+){1,2}") ? qname : "";
			}
			var flow = "flow.call".equals(definition.optString("block", fvo.getVirtualType())) && props.opt("flow") instanceof String value
					? value.strip() : "";
			if (implicitOnly && !flow.isEmpty()) return "";
			if (flow.isEmpty() && fvo.getVirtualInfoObject() instanceof JSONObject info && info.optString("calls").startsWith(".")) {
				// a component says the Flow it calls when its properties name none
				flow = info.optString("calls").substring(1);
				var target = props.opt("targetProject");
				if (target instanceof String other ? !other.isBlank() : target != null && target != JSONObject.NULL) {
					// the Flow of another project, unless this project is computed
					return (target + "." + flow).matches("[A-Za-z0-9_$-]+\\.[A-Za-z0-9_$-]+") ? target + "." + flow : "";
				}
			}
			return flow.matches("[A-Za-z0-9_$-]+") ? project + "." + flow : "";
		} catch (Exception e) {
			return "";
		}
	}

	/** The property of a node that names its requestable: a call of a page accepts "sequence" for it. */
	private static String requestableProperty(FlowVirtualObject node, JSONObject props) {
		return "CallSequence".equals(node.getVirtualType()) && props.optString("requestable").isBlank() ? "sequence" : "requestable";
	}

	/**
	 * The object a node names, read by its kind (a sequence or a Flow, a transaction of a connector) in its own project
	 * or in a project already loaded; null when it does not exist: there is nothing to go to.
	 */
	public static DatabaseObject targetObject(DatabaseObject targetDbo) {
		var entity = targetEntity(targetDbo);
		if (entity != null) {
			return entity;
		}
		var name = targetName(targetDbo);
		if (name.isEmpty()) {
			return null;
		}
		var parts = name.split("\\.");
		try {
			var own = targetDbo.getProject();
			var project = own != null && own.getName().equals(parts[0]) ? own
					: Engine.theApp == null || Engine.theApp.databaseObjectsManager == null ? null
					: Engine.theApp.databaseObjectsManager.getLoadedProjectByName(parts[0]);
			if (project == null) {
				return null;
			}
			if (parts.length == 2) {
				return project.getSequenceByName(parts[1]);
			}
			var connector = project.getConnectorByName(parts[1]);
			return connector == null ? null : connector.getTransactionByName(parts[2]);
		} catch (Exception e) {
			return null;
		}
	}

	/**
	 * The entity a component names, in its project or in the loaded one its targetProject names; null when it names none,
	 * when the entity does not exist or when the component names its requestable itself.
	 */
	public static FlowVirtualObject targetEntity(DatabaseObject targetDbo) {
		if (!(targetDbo instanceof FlowVirtualObject node) || node.getProject() == null
				|| !(node.getVirtualInfoObject() instanceof JSONObject info) || info.optString("targetPath").isEmpty()
				|| !targetName(node).equals(targetName(node, true))) {
			return null;
		}
		try {
			var project = node.getProject();
			var props = node.getDefinitionObject().optJSONObject("props");
			var other = props == null ? null : props.opt("targetProject");
			if (other != null && other != JSONObject.NULL && !"".equals(other)) {
				project = other instanceof String name ? Engine.theApp.databaseObjectsManager.getLoadedProjectByName(name) : null;
			}
			return project == null ? null : virtualObject(project.getFlowEngine(), info.optString("targetPath"));
		} catch (Exception e) {
			return null;
		}
	}

	/** What uses an object of a FlowEngine, as the engine library answers it; null when it does not know. */
	public static JSONObject objectUsages(FlowVirtualObject object) {
		try {
			if (flowAuthoringRoot(object) instanceof FlowEngine flowEngine) {
				var usages = new FlowEngineBridge().objectUsages(flowEngine, contextRequest(flowEngine, object));
				return usages.optBoolean("ok") && usages.optBoolean("searched") ? usages : null;
			}
		} catch (Exception e) {
			// an earlier library has no such operation
			Engine.logEngine.debug("(FlowStudioSupport) Unable to read the usages of " + object.getVirtualPath(), e);
		}
		return null;
	}

	/** The object of a FlowEngine at a virtual path, reached by the objects that hold it only; null when there is none. */
	public static FlowVirtualObject virtualObject(DatabaseObject holder, String path) throws Exception {
		if (holder != null && !path.isEmpty()) {
			for (var child : holder.getDatabaseObjectChildren()) {
				if (child instanceof FlowVirtualObject object) {
					var own = object.getVirtualPath();
					var found = path.equals(own) ? object : !own.isEmpty() && path.startsWith(own + ".") ? virtualObject(object, path) : null;
					if (found != null) {
						return found;
					}
				}
			}
		}
		return null;
	}

	/** The nodes of the Flows and of the FlowEngine of a project, with the object each one names. */
	public static void walkTargets(DatabaseObject root, BiConsumer<FlowVirtualObject, String> consumer) throws Exception {
		walkNodes(root, node -> {
			var name = targetName(node);
			if (!name.isEmpty()) {
				consumer.accept(node, name);
			}
		});
	}

	public static FlowVirtualObject implicitCaller(Project project, String target) throws Exception {
		var callers = new ArrayList<FlowVirtualObject>();
		var engine = project.getFlowEngine();
		if (engine != null) {
			walkNodes(engine, node -> {
				if (callers.isEmpty() && target.equals(targetName(node, true))) {
					callers.add(node);
				}
			});
		}
		return callers.isEmpty() ? null : callers.get(0);
	}

	private static void walkNodes(DatabaseObject root, java.util.function.Consumer<FlowVirtualObject> consumer) throws Exception {
		new WalkHelper() {
			{
				walkFlowVirtualObjects = true;
			}

			@Override
			protected void walk(DatabaseObject object) throws Exception {
				if (object instanceof FlowVirtualObject node) {
					consumer.accept(node);
				}
				super.walk(object);
			}
		}.init(root);
	}

	/**
	 * The nodes of a project that name a renamed sequence, Flow, transaction or connector name it under its new name,
	 * written as they were (".Seq" stays relative to its project).
	 * @param oldName its former qualified name: "project.Seq", "project.Conn.Tx", or "project.Conn." for a connector, which
	 * a sequence of the same name does not follow
	 * @return whether a node changed
	 */
	public static boolean renameTarget(DatabaseObject root, String oldName, String newName) throws Exception {
		var nodes = new LinkedHashMap<FlowVirtualObject, String>();
		walkTargets(root, (node, name) -> {
			if (node.isDefinitionWritable() && (name.equals(oldName) || oldName.endsWith(".") && name.startsWith(oldName))) {
				nodes.put(node, newName + name.substring(oldName.length()));
			}
		});
		for (var entry : nodes.entrySet()) {
			var node = entry.getKey();
			var name = entry.getValue();
			var local = name.substring(name.indexOf('.') + 1);
			var property = requestableProperty(node, node.getDefinitionObject().getJSONObject("props"));
			if (node.getDefinitionProperty(property) instanceof String requestable && !requestable.isBlank()) {
				node.setDefinitionProperty(property, requestable.strip().startsWith(".") ? "." + local
						: requestable.contains(".") ? name : local);
			} else {
				node.setDefinitionProperty("flow", local);
			}
		}
		if (!nodes.isEmpty()) {
			renameResults(root, oldName, newName);
		}
		return !nodes.isEmpty();
	}

	/**
	 * The properties that read the result of a renamed requestable by its name, as "@.Seq.path" or "@project.Seq#marker"
	 * in a page, read it by its new name.
	 */
	private static void renameResults(DatabaseObject root, String oldName, String newName) throws Exception {
		// ".Seq" is the one of the project that reads it
		var own = root.getProject() != null && oldName.startsWith(root.getProject().getName() + ".");
		var changes = new LinkedHashMap<FlowVirtualObject, Map<String, Object>>();
		walkNodes(root, node -> {
			var definition = node.getDefinitionObject();
			var props = definition == null || !node.isDefinitionWritable() ? null : definition.optJSONObject("props");
			for (var keys = props == null ? Collections.emptyIterator() : props.keys(); keys.hasNext();) {
				var key = String.valueOf(keys.next());
				var value = props.opt(key);
				var renamed = renamedResult(value, "", oldName, newName, own);
				// the text of an explicit JSON null is null
				if (!("" + renamed).equals("" + value)) {
					changes.computeIfAbsent(node, any -> new LinkedHashMap<>()).put(key, renamed);
				}
			}
		});
		for (var node : changes.entrySet()) {
			for (var property : node.getValue().entrySet()) {
				node.getKey().setDefinitionProperty(property.getKey(), property.getValue());
			}
		}
	}

	/** The start of a reference, with the spaces the runtime trims. */
	private static final java.util.regex.Pattern REFERENCE = java.util.regex.Pattern.compile("[\\s\\p{Z}\\ufeff]*@");

	/** A copy of a property value whose result keys (actionId) and "@" references are rewritten. */
	static Object renamedResult(Object value, String key, String oldName, String newName, boolean own) {
		try {
			if (value instanceof JSONObject object) {
				var copy = new JSONObject();
				for (var keys = object.keys(); keys.hasNext();) {
					var name = String.valueOf(keys.next());
					copy.put(name, renamedResult(object.get(name), name, oldName, newName, own));
				}
				return copy;
			}
			if (value instanceof JSONArray array) {
				var copy = new JSONArray();
				for (var i = 0; i < array.length(); i++) {
					copy.put(renamedResult(array.get(i), key, oldName, newName, own));
				}
				return copy;
			}
		} catch (JSONException e) {
			throw new IllegalStateException(e);
		}
		// a reference is a whole value: an "@" inside a text, as in an address, reads nothing
		if (!(value instanceof String text) || !"actionId".equals(key) && !REFERENCE.matcher(text).lookingAt()) {
			return value;
		}
		var local = java.util.regex.Pattern.quote(oldName.substring(oldName.indexOf('.')));
		return java.util.regex.Pattern.compile("^(" + REFERENCE + "|)(" + (own ? local + "|" : "") + java.util.regex.Pattern.quote(oldName) + ")(?![A-Za-z0-9_$-])")
				.matcher(text).replaceAll(match -> java.util.regex.Matcher.quoteReplacement(match.group(1)
						+ (match.group(2).equals(oldName) ? newName : newName.substring(newName.indexOf('.')))));
	}

	/** The nodes of a project that call a requestable send a renamed input under its new name. */
	public static boolean renameSentInput(DatabaseObject root, String target, String oldName, String newName) throws Exception {
		var calls = new ArrayList<FlowVirtualObject>();
		walkTargets(root, (node, name) -> {
			if (name.equals(target) && node.isDefinitionWritable()) {
				calls.add(node);
			}
		});
		var changed = false;
		for (var call : calls) {
			// a Flow sends an object, whose other inputs keep their rank
			if (call.getDefinitionProperty("input") instanceof JSONObject input && input.has(oldName) && !input.has(newName)) {
				var renamed = new JSONObject();
				for (var keys = input.keys(); keys.hasNext();) {
					var key = String.valueOf(keys.next());
					renamed.put(key.equals(oldName) ? newName : key, input.get(key));
				}
				call.setDefinitionProperty("input", renamed);
				changed = true;
			}
			// a page has a Variable for each one
			for (var group : call.getDatabaseObjectChildren()) {
				for (var child : group.getDatabaseObjectChildren()) {
					if (child instanceof FlowVirtualObject variable && "Variable".equals(variable.getVirtualType())
							&& oldName.equals(variable.getDefinitionProperty("name"))) {
						variable.setDefinitionProperty("name", newName);
						changed = true;
					}
				}
			}
		}
		return changed;
	}

	/** The node of a Flow that declares an input in its header; null when it declares none of this name. */
	public static FlowVirtualObject inputNode(Flow flow, String name) throws Exception {
		for (var folder : flow.getFlowVirtualChildren()) {
			for (var child : folder instanceof FlowVirtualObject ? folder.getDatabaseObjectChildren() : List.<DatabaseObject>of()) {
				if (child instanceof FlowVirtualObject node && "input".equals(node.getVirtualKind()) && name.equals(virtualRenameValue(node))) {
					return node;
				}
			}
		}
		return null;
	}

	/** The variable of an input declared in the header of a Flow, from its node; null for another node. */
	public static RequestableVariable inputVariable(FlowVirtualObject node) throws Exception {
		return "input".equals(node.getVirtualKind()) && flowAuthoringRoot(node) instanceof Flow flow
				&& flow.getVariable(virtualRenameValue(node)) instanceof RequestableVariable variable ? variable : null;
	}

	/** The object a node names, as an id of the tree (its full qname); empty when there is nothing to go to. */
	public static String targetObjectId(DatabaseObject targetDbo) {
		var target = targetObject(targetDbo);
		return target == null ? "" : target.getFullQName();
	}

	public static String frontendBlockDefinitionId(DatabaseObject targetDbo) throws Exception {
		if (!(targetDbo instanceof FlowVirtualObject fvo) || authoringReference(targetDbo) == null) {
			return "";
		}
		var expectedType = normalizedFrontendType(fvo.getVirtualType());
		if (expectedType.isBlank()) {
			return "";
		}
		var categories = paletteCategories(targetDbo);
		for (int i = 0; i < categories.length(); i++) {
			var items = categories.optJSONObject(i) == null ? null : categories.optJSONObject(i).optJSONArray("items");
			if (items == null) {
				continue;
			}
			for (int j = 0; j < items.length(); j++) {
				var item = items.optJSONObject(j);
				if (item == null || !matchesFrontendType(item, expectedType)) {
					continue;
				}
				var sourceProject = firstNonBlank(item, "sourceProject", "provider");
				var definitionPath = firstNonBlank(item, "sourceDefinitionPath", "definitionPath");
				if (sourceProject.matches("[A-Za-z0-9_.-]+")
						&& definitionPath.matches("[A-Za-z0-9_.-]+") && !definitionPath.contains("..")) {
					return sourceProject + ".FlowEngine." + definitionPath;
				}
			}
		}
		return "";
	}

	private static boolean matchesFrontendType(JSONObject item, String expectedType) {
		for (var key : new String[] { "block", "classname", "id", "name" }) {
			if (expectedType.equals(normalizedFrontendType(item.optString(key, "")))) {
				return true;
			}
		}
		return false;
	}

	private static String normalizedFrontendType(String value) {
		var normalized = value == null ? "" : value.trim().replaceFirst("(?i)^frontendblock:", "");
		normalized = normalized.replaceFirst("^.*[.:/]", "");
		return normalized.replaceAll("[^A-Za-z0-9]", "").toLowerCase();
	}

	public static JSONObject outputSchema(DatabaseObject targetDbo) throws Exception {
		var root = flowAuthoringRoot(targetDbo);
		if (!(root instanceof Flow flow)) {
			return new JSONObject()
					.put("ok", false)
					.put("message", "No Flow output schema is available for this selection.");
		}
		return new FlowEngineBridge().outputSchema(flow, new JSONObject()
				.put("source", "effective")
				.put("detail", "full")
				.put("allowRequestableSchema", false));
	}

	public static JSONObject contextAction(DatabaseObject targetDbo, JSONObject action) throws Exception {
		var root = flowAuthoringRoot(targetDbo);
		if (root == null || action == null) {
			return new JSONObject()
					.put("ok", false)
					.put("message", "No Flow context action is available for this selection.");
		}
		if ("flow.cache.clear".equals(action.optString("id", ""))) {
			FlowEngineBridge.clearCaches();
			FlowEngineBridge.clearPersistedResponses();
		}
		var request = contextRequest(root, targetDbo).put("action", action);
		var response = root instanceof Flow flow
				? new FlowEngineBridge().contextAction(flow, request)
				: new FlowEngineBridge().contextAction((FlowEngine) root, request);
		var mutation = response.optJSONObject("mutation");
		var summary = "Flow context action " + action.optString("id", "") + ": target=" + flowMoveTargetSummary(targetDbo)
				+ " ok=" + response.optBoolean("ok", false) + " mutation=" + mutation;
		if ("frontbuilder.svelte.logs".equals(action.optString("id", ""))) {
			// the Build panel reads the frontbuilder logs every second
			Engine.logBeans.debug(summary);
		} else {
			Engine.logBeans.info(summary);
		}
		if (response.optBoolean("ok", false) && mutation != null) {
			var mutationResult = applyMutation(root, targetDbo, mutation);
			response.put("mutationResult", mutationResult);
			if (!mutationResult.optBoolean("ok", false)) {
				response.put("ok", false)
						.put("refresh", false)
						.put("message", flowErrorMessage(mutationResult));
				var error = mutationResult.optJSONObject("error");
				if (error != null) {
					response.put("error", error);
				}
			} else {
				response.put("changed", sourceMutationChanged(mutationResult))
						.put("refresh", true);
			}
		}
		if (response.optBoolean("refreshPalette", false) || response.optBoolean("refresh", false)) {
			clearCatalogCache(root);
		}
		return response;
	}

	private static JSONObject emptyContextMenu() throws Exception {
		return new JSONObject()
				.put("ok", true)
				.put("protocol", "flow.studio.menu.v1")
				.put("items", new JSONArray());
	}

	private static JSONObject contextRequest(DatabaseObject root, DatabaseObject targetDbo) throws Exception {
		var request = new JSONObject()
				.put("surface", "studio.treeview")
				.put("root", contextObject(root))
				.put("targetObject", contextObject(targetDbo));
		if (root instanceof Flow flow) {
			request.put("flowName", flow.getName());
			request.put("flowQName", flow.getFullQName());
		}
		return request;
	}

	private static JSONObject contextObject(DatabaseObject dbo) throws Exception {
		var object = new JSONObject();
		if (dbo == null) {
			return object;
		}
		object.put("name", dbo.getName())
				.put("qname", dbo.getFullQName())
				.put("className", dbo.getClass().getName())
				.put("simpleClassName", dbo.getClass().getSimpleName());
		if (dbo.getProject() != null) {
			object.put("project", dbo.getProject().getName())
					.put("projectDir", dbo.getProject().getDirPath());
		}
		if (dbo instanceof Flow) {
			object.put("kind", "flow");
		} else if (dbo instanceof FlowEngine) {
			object.put("kind", "engine");
		} else if (dbo instanceof FlowVirtualObject fvo) {
			object.put("kind", fvo.getVirtualKind())
					.put("type", fvo.getVirtualType())
					.put("path", fvo.getVirtualPath())
					.put("summary", fvo.getSummary());
			var value = fvo.getDefinitionValue();
			object.put("definition", value == null ? JSONObject.NULL : value);
			var info = fvo.getVirtualInfoObject();
			if (info != null) {
				object.put("info", info);
			}
		}
		return object;
	}

	public static boolean canAddBlock(DatabaseObject targetDbo, String position, String blockName) {
		var root = flowAuthoringRoot(targetDbo);
		if (root == null || !isWritablePaletteTarget(targetDbo) || blockName == null || blockName.isBlank()) {
			return false;
		}
		try {
			return insertionFor(root, targetDbo, position, blockName, new JSONObject()) != null;
		} catch (Exception e) {
			return false;
		}
	}

	public static boolean canAddBlockDefinition(DatabaseObject targetDbo, String runtime) {
		return isBlockDefinitionPaletteTarget(targetDbo) && ("flow".equals(runtime) || "rhino".equals(runtime));
	}

	public static boolean canAddTypeDefinition(DatabaseObject targetDbo) {
		return isTypeDefinitionPaletteTarget(targetDbo);
	}

	public static boolean canAddPropertyDefinition(DatabaseObject targetDbo) {
		return propertyDefinitionTarget(targetDbo) != null;
	}

	public static boolean canAddHelperDefinition(DatabaseObject targetDbo) {
		return helperDefinitionTarget(targetDbo) != null;
	}

	public static boolean canAddFrontendBlock(DatabaseObject targetDbo, String position, JSONObject data) {
		try {
			var insert = frontendInsertValue(data);
			if (frontendEngineMutationFor(targetDbo, insert) != null) {
				return frontendAcceptedPositionMatch(data, position)
						&& (data.optJSONObject("targetSlot") != null || frontendTargetKindsMatch(data, targetDbo));
			}
			var drop = frontendDrop(targetDbo, position, data);
			if (drop.refused() || (drop.slot() == null && !frontendTargetKindsMatch(data, targetDbo))) {
				return false;
			}
			if (!frontendAcceptedPositionMatch(data, position)) {
				return false;
			}
			return frontendMutationFor(targetDbo, position, drop.insert(), drop.slot()) != null;
		} catch (Exception e) {
			return false;
		}
	}

	public static boolean canShowFrontendBlocks(DatabaseObject targetDbo) {
		return isFrontendPaletteTarget(targetDbo);
	}

	private static String normalizedPalettePosition(JSONObject data, String requestedPosition) {
		var accepted = data == null ? null : data.optJSONArray("acceptedPositions");
		if (accepted == null || accepted.length() == 0) {
			return requestedPosition;
		}
		for (int i = 0; i < accepted.length(); i++) {
			if (requestedPosition.equals(accepted.optString(i))) {
				return requestedPosition;
			}
		}
		for (int i = 0; i < accepted.length(); i++) {
			if ("inside".equals(accepted.optString(i))) {
				return "inside";
			}
		}
		return null;
	}

	public static boolean canAddFromPalette(DatabaseObject targetDbo, String position, JSONObject transfer) {
		var data = transfer == null ? null : transfer.optJSONObject("data");
		if (data != null && (data.optJSONObject("authoringAction") != null
				|| data.optJSONObject("authoringMutation") != null)) {
			if (!(targetDbo instanceof FlowVirtualObject) && !(targetDbo instanceof Flow)) {
				return false;
			}
			var targetKinds = data.optJSONArray("targetKinds");
			// A provider-selected slot is authoritative. The action revalidates its
			// traits against the current tree; Java must not apply a second kind rule.
			var kindAccepted = data.optJSONObject("targetSlot") != null || targetKinds == null || targetKinds.length() == 0;
			// Same rule as the engine palette: a target kind names the node kind or type.
			for (int i = 0; !kindAccepted && i < targetKinds.length(); i++) {
				kindAccepted = targetDbo instanceof FlowVirtualObject target
						&& (target.getVirtualKind().equals(targetKinds.optString(i))
								|| target.getVirtualType().equals(targetKinds.optString(i)));
			}
			return kindAccepted && normalizedPalettePosition(data, position) != null;
		}
		var type = data == null ? "" : data.optString("type", "");
		if (targetDbo instanceof Project project) {
			return FRONTEND_BLOCK_TYPE.equals(type) && "inside".equals(position) && frontendTargetKindsMatch(data, project)
					&& canAddFrontend(project);
		}
		if (FLOW_BLOCK_TYPE.equals(type)) {
			return canAddBlock(targetDbo, position, data.optString("block", data.optString("classname", "")));
		}
		if (FLOW_BLOCK_DEFINITION_TYPE.equals(type)) {
			return canAddBlockDefinition(targetDbo, data.optString("runtime", "flow"));
		}
		if (FLOW_TYPE_DEFINITION_TYPE.equals(type)) {
			return canAddTypeDefinition(targetDbo);
		}
		if (FLOW_PROPERTY_DEFINITION_TYPE.equals(type)) {
			return canAddPropertyDefinition(targetDbo);
		}
		if (FLOW_HELPER_DEFINITION_TYPE.equals(type)) {
			return canAddHelperDefinition(targetDbo);
		}
		if (FRONTEND_BLOCK_TYPE.equals(type)) {
			return canAddFrontendBlock(targetDbo, position, data);
		}
		return false;
	}

	public static JSONArray paletteCategories(DatabaseObject targetDbo) throws Exception {
		var cacheKey = paletteCategoriesCacheKey(targetDbo);
		if (!cacheKey.isBlank()) {
			var cached = paletteCategoriesCache.get(cacheKey);
			if (cached != null) {
				return new JSONArray(cached);
			}
		}
		var categories = computePaletteCategories(targetDbo);
		// a probe of the disk cache answered without the palette (FlowEngineBridge.probing): nothing to keep
		if (!cacheKey.isBlank() && !FlowEngineBridge.probeAnswered()) {
			paletteCategoriesCache.put(cacheKey, categories.toString());
		}
		return categories;
	}

	private static File projectDescriptor(DatabaseObject dbo) {
		return new File(dbo.getProject().getDirFile(), "c8oProject.yaml");
	}

	/** @return what is still to do to see all the blocks of a palette, empty for nothing */
	public static String paletteNotice(DatabaseObject targetDbo) {
		if (!isFlowPaletteTarget(targetDbo) || targetDbo.getProject() == null) {
			return "";
		}
		var names = new TreeSet<String>();
		for (var reference : targetDbo.getProject().getReferenceList()) {
			if (reference instanceof ProjectSchemaReference projectReference) {
				var name = projectReference.getParser().getProjectName();
				if (name != null && !name.isBlank()
						&& new File(Engine.projectDir(name), FlowSourceLayout.current().root()).isDirectory()) {
					names.add(name);
				}
			}
		}
		if (names.isEmpty()) {
			return "";
		}
		try {
			// the engine reads the libraries of a project in its saved descriptor
			var saved = Pattern.compile("projectName:\\s*([A-Za-z0-9_.-]+)")
					.matcher(Files.readString(projectDescriptor(targetDbo).toPath()));
			while (saved.find()) {
				names.remove(saved.group(1));
			}
		} catch (IOException e) {
			// a project not saved yet: every reference is new
		}
		return names.isEmpty() ? "" : "Save the project to add the blocks of " + String.join(", ", names) + ".";
	}

	private static String paletteCategoriesCacheKey(DatabaseObject targetDbo) {
		var key = paletteKey(targetDbo);
		if (key.isBlank()) {
			return "";
		}
		// Engine code and library updates change what the palette offers without any
		// source mutation of this project: key the cache by the engine cache generation.
		// So does a library referenced by the project, once its descriptor is saved.
		var descriptor = projectDescriptor(targetDbo);
		key = key + "|" + FlowEngineBridge.cacheGeneration() + "|" + descriptor.lastModified() + "." + descriptor.length();
		if (targetDbo instanceof FlowVirtualObject fvo) {
			return key + "|" + fvo.getVirtualKind() + "|" + fvo.getVirtualPath();
		}
		return key + "|" + targetDbo.getClass().getName();
	}

	private static JSONArray computePaletteCategories(DatabaseObject targetDbo) throws Exception {
		var root = flowAuthoringRoot(targetDbo);
		var categories = new JSONArray();
		if (root == null) {
			return categories;
		}
		if (root instanceof Flow) {
			// An empty provider palette is authoritative, not a request for the raw catalog.
			var providerCategories = virtualAuthoringPaletteCategories(root, targetDbo);
			// Preserve the existing helper creation entry until its descriptor is migrated.
			if (isHelperDefinitionPaletteTarget(targetDbo)) providerCategories.put(helperDefinitionCategory(targetDbo));
			return providerCategories;
		}
		if (targetDbo instanceof FlowEngine flowEngine) {
			if (isBlockDefinitionPaletteTarget(targetDbo)) {
				categories.put(blockDefinitionCategory(targetDbo));
			}
			if (isTypeDefinitionPaletteTarget(targetDbo)) {
				categories.put(typeDefinitionCategory(targetDbo));
			}
			if (isPropertyDefinitionPaletteTarget(targetDbo)) {
				categories.put(propertyDefinitionCategory(targetDbo));
			}
			if (!hasConfiguredFrontendBuilder(flowEngine)) {
				categories.put(frontendBuilderBootstrapCategory(targetDbo));
			}
			return categories;
		}
		// Before any builder its Frontends folder has no builder palette to show: it offers the builder, as the engine does.
		if (root instanceof FlowEngine flowEngine && targetDbo instanceof FlowVirtualObject fvo
				&& "frontends".equals(fvo.getVirtualPath()) && !hasConfiguredFrontendBuilder(flowEngine)) {
			categories.put(frontendBuilderBootstrapCategory(targetDbo));
			return categories;
		}
		var virtualCategories = virtualAuthoringPaletteCategories(root, targetDbo);
		if (virtualCategories.length() > 0) {
			for (int i = 0; i < virtualCategories.length(); i++) {
				categories.put(virtualCategories.get(i));
			}
			return categories;
		}
		if (isFrontendPaletteTarget(targetDbo)) {
			var frontendCategories = frontendBlockCategories(root, targetDbo);
			for (int i = 0; i < frontendCategories.length(); i++) {
				categories.put(frontendCategories.get(i));
			}
			return categories;
		}

		var grouped = new LinkedHashMap<String, JSONObject>();
		if (isBlockDefinitionPaletteTarget(targetDbo)) {
			categories.put(blockDefinitionCategory(targetDbo));
		}
		if (isTypeDefinitionPaletteTarget(targetDbo)) {
			categories.put(typeDefinitionCategory(targetDbo));
		}
		if (isPropertyDefinitionPaletteTarget(targetDbo)) {
			categories.put(propertyDefinitionCategory(targetDbo));
		}
		if (categories.length() > 0) {
			return categories;
		}
		if (isHelperDefinitionPaletteTarget(targetDbo)) {
			categories.put(helperDefinitionCategory(targetDbo));
			if (!isWritablePaletteTarget(targetDbo)) {
				return categories;
			}
		}
		if (!isWritablePaletteTarget(targetDbo)) {
			return categories;
		}
		var blocks = catalog(root).optJSONArray("blocks");
		if (blocks != null) {
			for (int i = 0; i < blocks.length(); i++) {
				var block = blocks.optJSONObject(i);
				if (block != null) {
					var categoryName = blockCategoryName(block);
					var category = grouped.computeIfAbsent(categoryName, name -> {
						try {
							return new JSONObject()
									.put("type", "Category")
									.put("name", name)
									.put("items", new JSONArray());
						} catch (Exception e) {
							return new JSONObject();
						}
					});
					category.getJSONArray("items").put(paletteItem(block));
				}
			}
		}
		for (var category : grouped.values()) {
			if (category.optJSONArray("items") != null && category.getJSONArray("items").length() > 0) {
				categories.put(category);
			}
		}
		return categories;
	}

	private static boolean hasConfiguredFrontendBuilder(FlowEngine flowEngine) {
		var source = flowEngine.getEngineSource();
		var frontbuilderIndent = -1;
		for (var line : source.split("\\R")) {
			var comment = line.indexOf('#');
			var content = comment < 0 ? line : line.substring(0, comment);
			var trimmed = content.trim();
			if (trimmed.isEmpty()) {
				continue;
			}
			var indent = content.length() - content.stripLeading().length();
			if (frontbuilderIndent < 0) {
				if ("frontbuilder:".equals(trimmed)) {
					frontbuilderIndent = indent;
				} else if (trimmed.startsWith("frontbuilder:")) {
					var inlineValue = trimmed.substring("frontbuilder:".length()).trim();
					return !inlineValue.isEmpty() && !"{}".equals(inlineValue) && !"null".equals(inlineValue);
				}
				continue;
			}
			if (indent <= frontbuilderIndent) {
				return false;
			}
			if (trimmed.indexOf(':') > 0) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The palette of a project without frontend: the frontend itself, which brings the engine object that
	 * holds it. Null when the project already has one, or while the library that runs it is not loaded.
	 */
	public static JSONObject projectFrontendCategory(Project project) throws Exception {
		if (!canAddFrontend(project)) {
			return null;
		}
		var category = frontendBuilderBootstrapCategory(project).put("name", "Frontend");
		category.getJSONArray("items").getJSONObject(0)
				.put("name", "Svelte frontend")
				.put("description", "Adds a Svelte frontend to this project, ready for its first page.")
				.put("shortDescriptionHtml", "Adds a Svelte frontend to this project, ready for its first page.")
				.put("shortDescriptionText", "Adds a Svelte frontend to this project, ready for its first page.")
				.put("targetKinds", new JSONArray().put("project"));
		return category;
	}

	private static boolean canAddFrontend(Project project) {
		var flowEngine = project.getFlowEngine();
		return RequiredProjects.isLoaded("lib_flow_engine")
				&& (flowEngine == null || !hasConfiguredFrontendBuilder(flowEngine));
	}

	private static JSONObject addFrontend(Project project, JSONObject data) throws Exception {
		// of two adds at once, the second one finds the frontend of the first
		synchronized (project) {
			if (!canAddFrontend(project)) {
				return new JSONObject().put("done", false);
			}
			var flowEngine = project.getFlowEngine();
			if (flowEngine != null) {
				return addFrontendBlock(flowEngine, "inside", data);
			}
			var changed = project.hasChanged;
			var references = project.getReferenceList();
			flowEngine = new FlowEngine();
			flowEngine.bNew = true;
			project.add(flowEngine);
			var done = false;
			try {
				var result = addFrontendBlock(flowEngine, "inside", data);
				done = result.optBoolean("done");
				return result.put("parentId", project.getFullQName());
			} finally {
				if (!done) {
					project.remove(flowEngine);
					// the engine object brought the reference to its library
					for (var reference : project.getReferenceList()) {
						if (!references.contains(reference)) {
							project.remove(reference);
						}
					}
					project.hasChanged = changed;
				}
			}
		}
	}

	private static JSONObject frontendBuilderBootstrapCategory(DatabaseObject targetDbo) throws Exception {
		var descriptor = new JSONObject()
				.put("id", "frontbuilder.svelte.builder")
				.put("label", "Svelte builder")
				.put("category", "Svelte / Builders")
				.put("descriptorKind", "create")
				.put("createAction", true)
				.put("icon", "mdi:application-braces-outline")
				.put("description", "Adds the Svelte frontend builder configuration to this Flow engine.")
				.put("targetKinds", new JSONArray().put("flowEngine").put("frontends"))
				.put("acceptedPositions", new JSONArray().put("inside"))
				.put("insert", new JSONObject()
						.put("__engineMutationPath", "config.frontbuilder.svelte")
						.put("__engineMutationOp", "merge")
						.put("target", "svelte5")
						.put("resourceRoot", FlowSourceLayout.current().path("frontbuilder/svelte"))
						.put("privateDir", "_private/svelte")
						.put("modelPath", FlowSourceLayout.current().path("frontbuilder/svelte/model/SvelteFrontend/src/routes/+page.flow.svelte"))
						.put("buildOutput", "DisplayObjects/mobile"));
		return new JSONObject()
				.put("type", "Category")
				.put("name", "Frontend create actions - Svelte / Builders")
				.put("items", new JSONArray().put(frontendPaletteItem(targetDbo, descriptor)));
	}

	private static JSONArray virtualAuthoringPaletteCategories(DatabaseObject root, DatabaseObject targetDbo) throws Exception {
		var categories = new JSONArray();
		if (!(root instanceof Flow) && (!(root instanceof FlowEngine) || !(targetDbo instanceof FlowVirtualObject))) {
			return categories;
		}
		var focusPath = targetDbo instanceof FlowVirtualObject target ? target.getVirtualPath() : "";
		var options = new JSONObject()
				.put("surface", "virtual")
				.put("focusPath", focusPath)
				.put("position", "inside")
				.put("detail", "compact")
				.put("applyFallback", false);
		var bridge = new FlowEngineBridge();
		var started = System.nanoTime();
		var response = root instanceof Flow flow ? bridge.authoringPalette(flow, options)
				: bridge.authoringPalette((FlowEngine) root, options);
		performanceProfileAdd("palette.provider.virtual", System.nanoTime() - started);
		if (!response.optBoolean("ok", false)) {
			if (root instanceof Flow) throw new EngineException("Unable to compute authoring palette: " + response.opt("error"));
			return categories;
		}
		var items = response.optJSONArray("items");
		if (items == null) {
			return categories;
		}
		var grouped = new LinkedHashMap<String, JSONObject>();
		for (int i = 0; i < items.length(); i++) {
			var item = items.optJSONObject(i);
			if (item == null) {
				continue;
			}
			// The slot of an item is a slot of the palette node: a drop on another node resolves its own.
			if (item.optJSONObject("targetSlot") != null && !item.has("targetPath")) {
				item.put("targetPath", focusPath);
			}
			// A frontend block offered in an engine projection (the tree of a Catalog
			// component) is inserted into its source like in the Frontends tree.
			if (root instanceof FlowEngine && item.optJSONObject("insert") != null
					&& !item.has("authoringAction") && !item.has("authoringMutation")) {
				var category = item.optString("category", "Flow");
				item = frontendPaletteItem(targetDbo, item);
				item.put("category", category);
			}
			item.put("name", item.optString("label", item.optString("name", item.optString("id", "Flow item"))));
			// The palette documentation panel renders what the engine documented.
			var description = item.optString("description", "");
			if (!item.has("shortDescriptionHtml")) {
				item.put("shortDescriptionHtml", html(description)).put("shortDescriptionText", description);
			}
			var documentation = item.optJSONObject("documentation");
			var documentedProperties = documentation == null ? null : documentation.optJSONArray("properties");
			if (!item.has("propertiesDescriptionHtml")) {
				item.put("propertiesDescriptionHtml", documentedPropertiesHtml(documentedProperties));
			}
			var categoryName = item.optString("category", "Flow");
			var category = grouped.computeIfAbsent(categoryName, name -> {
				try {
					return new JSONObject().put("type", "Category").put("name", name).put("items", new JSONArray());
				} catch (Exception e) {
					return new JSONObject();
				}
			});
			category.getJSONArray("items").put(item);
		}
		for (var category : grouped.values()) {
			categories.put(category);
		}
		return categories;
	}

	private static String blockCategoryName(JSONObject block) {
		var provider = firstNonBlank(block, "provider", "origin");
		var namespace = firstNonBlank(block, "namespace");
		if (provider.isBlank()) {
			provider = "unknown";
		}
		return namespace.isBlank()
				? "Flow blocks - " + provider
				: "Flow blocks - " + provider + " / " + namespace;
	}

	private static JSONArray frontendBlockCategories(DatabaseObject root, DatabaseObject targetDbo) throws Exception {
		var categories = new JSONArray();
		var grouped = new LinkedHashMap<String, JSONObject>();
		if (!(root instanceof FlowEngine flowEngine)) {
			return categories;
		}
		var started = System.nanoTime();
		var palette = new FlowEngineBridge().authoringPalette(flowEngine, new JSONObject()
				.put("surface", "frontend")
				.put("focusPath", frontendFocusPath(targetDbo))
				.put("position", "inside")
				.put("detail", "compact")
				.put("pagePaletteAddTarget", true)
				.put("applyFallback", true));
		performanceProfileAdd("palette.provider.frontend", System.nanoTime() - started);
		if (!palette.optBoolean("ok", false)) {
			var error = palette.optJSONObject("error");
			if (targetDbo instanceof FlowEngine && error != null
					&& "AUTHORING_FOCUS_NOT_FOUND".equals(error.optString("code"))) {
				return categories;
			}
			throw new EngineException("Unable to compute frontend authoring palette: " + palette.opt("error"));
		}
		var focus = palette.optJSONObject("focus");
		var focusPath = focus == null ? "" : focus.optString("path", "");
		var focusSourcePath = focus == null ? "" : focus.optString("sourcePath", "");
		var addTargetPath = palette.optString("addTargetPath", "");
		var addTarget = addTargetPath.isBlank() ? null : currentProjectionRoot(targetDbo, "", addTargetPath);
		var items = palette.optJSONArray("items");
		if (items == null) {
			return categories;
		}
		for (int i = 0; i < items.length(); i++) {
			var block = items.optJSONObject(i);
			if (block == null) {
				continue;
			}
			if (!focusPath.isBlank()) {
				block = new JSONObject(block.toString()).put("targetPath", focusPath);
			}
			if (!focusSourcePath.isBlank()) {
				block.put("targetSourcePath", focusSourcePath);
			}
			var categoryName = frontendBlockCategoryName(block);
			var category = grouped.computeIfAbsent(categoryName, name -> {
				try {
					return new JSONObject()
							.put("type", "Category")
							.put("name", name)
							.put("items", new JSONArray());
				} catch (Exception e) {
					return new JSONObject();
				}
			});
			var item = frontendPaletteItem(targetDbo, block);
			var addTargetSlot = block.optJSONObject("addTargetSlot");
			if (addTarget != null && addTargetSlot != null) {
				item.put("addTarget", new JSONObject()
						.put("id", addTarget.getFullQName())
						.put("label", addTarget.toString())
						.put("path", addTargetPath)
						.put("slot", addTargetSlot));
			}
			category.getJSONArray("items").put(item);
		}
		for (var category : grouped.values()) {
			if (category.optJSONArray("items") != null && category.getJSONArray("items").length() > 0) {
				categories.put(category);
			}
		}
		return categories;
	}

	private static String frontendFocusPath(DatabaseObject targetDbo) {
		if (targetDbo instanceof FlowEngine) {
			return "frontends";
		}
		if (!(targetDbo instanceof FlowVirtualObject fvo)) {
			return "";
		}
		var path = fvo.getVirtualPath();
		return "frontends".equals(path) ? "frontends." + frontendBuilderName(targetDbo) : path;
	}

	static String frontendBlockCategoryName(JSONObject block) {
		if (block.optBoolean("createAction", false) || "create".equals(firstNonBlank(block, "descriptorKind"))) {
			var category = firstNonBlank(block, "category");
			return category.isBlank() ? "Frontend setup" : category;
		}
		var provider = firstNonBlank(block, "provider");
		var category = firstNonBlank(block, "category");
		return category.isBlank() ? humanizeProviderName(provider) : category;
	}

	private static String humanizeProviderName(String provider) {
		if (provider == null || provider.isBlank()) {
			return "Components";
		}
		var label = provider
				.replaceFirst("(?i)^lib[_-]flow[_-]frontend[_-]", "")
				.replaceFirst("(?i)^lib[_-]flow[_-]", "")
				.replaceFirst("(?i)[_-]svelte$", "")
				.replace('_', ' ')
				.replace('-', ' ')
				.trim();
		if (label.isBlank()) {
			return "Components";
		}
		return Character.toUpperCase(label.charAt(0)) + label.substring(1);
	}

	private static JSONArray frontendPaletteDescriptors(DatabaseObject root) throws Exception {
		var catalog = catalog(root);
		var descriptors = new JSONArray();
		appendObjects(descriptors, catalog.optJSONArray("frontendBlocks"));
		appendObjects(descriptors, catalog.optJSONArray("frontendCreateDescriptors"));
		return descriptors;
	}

	private static void appendObjects(JSONArray target, JSONArray source) {
		if (source == null) {
			return;
		}
		for (int i = 0; i < source.length(); i++) {
			var object = source.optJSONObject(i);
			if (object != null) {
				target.put(object);
			}
		}
	}

	private static boolean frontendBlockSupportsTarget(JSONObject block, DatabaseObject targetDbo) {
		if (!frontendTargetKindsMatch(block, targetDbo)) {
			return false;
		}
		return canAddFrontendBlock(targetDbo, "inside", block)
				|| canAddFrontendBlock(targetDbo, "before", block)
				|| canAddFrontendBlock(targetDbo, "after", block);
	}

	static JSONObject frontendPaletteItem(DatabaseObject targetDbo, JSONObject block) throws Exception {
		var blockId = firstNonBlank(block, "id", "name");
		var label = firstNonBlank(block, "label", "name", "id");
		var description = firstNonBlank(block, "description");
		var icon = frontendPaletteIcon(targetDbo, block);
		var insert = block.optJSONObject("insert") == null ? new JSONObject() : new JSONObject(block.getJSONObject("insert").toString());
		var targetSourcePath = firstNonBlank(block, "targetSourcePath");
		if (!targetSourcePath.isBlank() && firstNonBlank(insert, "__frontendSourcePath").isBlank()) {
			insert.put("__frontendSourcePath", targetSourcePath);
		}
		var propertyDefinitions = frontendPalettePropertyDefinitions(block);
		var declaredSourceProject = firstNonBlank(block, "provider", "origin");
		var sourcePath = firstNonBlank(block, "file", "sourcePath");
		var sourceRelativePathHint = firstNonBlank(block, "sourceRelativePath");
		var sourceDefinitionPath = firstNonBlank(block, "definitionPath");
		var sourceLocation = frontendPaletteSourceLocation(declaredSourceProject, sourceRelativePathHint, sourcePath);
		var sourceProject = sourceLocation.optString("project");
		var sourceRelativePath = sourceLocation.optString("relativePath");
		var item = new JSONObject()
				.put("type", FRONTEND_BLOCK_TYPE)
				.put("id", FRONTEND_BLOCK_ID_PREFIX + blockId)
				.put("name", label)
				.put("classname", blockId)
				.put("block", blockId)
				.put("description", description)
				.put("shortDescriptionHtml", html(description))
				.put("shortDescriptionText", description)
				.put("longDescriptionHtml", "")
					.put("longDescriptionText", "")
					.put("propertiesDescriptionHtml", propertiesDescription(propertyDefinitions))
					.put("icon", icon)
					.put("iconFile32", icon)
					.put("tooltip", blockId)
					.put("builtin", false)
					.put("additional", true)
					.put("canContainChildren", frontendBlockCanContainChildren(block))
					.put("insert", insert);
		if (!sourceProject.isBlank() && !sourceRelativePath.isBlank()) {
			item.put("provider", sourceProject)
					.put("sourceProject", sourceProject)
					.put("sourceRelativePath", sourceRelativePath)
					.put("sourceRuntime", firstNonBlank(block, "runtime"));
			if (!sourceDefinitionPath.isBlank()) {
				item.put("sourceDefinitionPath", sourceDefinitionPath);
			}
		}
		if (block.optBoolean("createAction", false) || "create".equals(firstNonBlank(block, "descriptorKind"))) {
			item.put("createAction", true);
		}
		if (block.optJSONArray("targetKinds") != null) {
			item.put("targetKinds", block.getJSONArray("targetKinds"));
		}
		if (block.optJSONArray("acceptedPositions") != null) {
			item.put("acceptedPositions", block.getJSONArray("acceptedPositions"));
		}
		if (block.optJSONObject("targetSlot") != null) {
			item.put("targetSlot", block.getJSONObject("targetSlot"));
		}
		if (block.optJSONArray("traits") != null) {
			item.put("traits", block.getJSONArray("traits"));
		}
		for (var capability : new String[] { "authoringAction", "authoringMutation" }) {
			if (block.optJSONObject(capability) != null) item.put(capability, block.getJSONObject(capability));
		}
		var targetPath = firstNonBlank(block, "targetPath");
		if (!targetPath.isBlank()) {
			item.put("targetPath", targetPath);
		}
		for (var key : new String[] { "iconFile32", "iconFile16", "iconFile" }) {
			var value = firstNonBlank(block, key);
			if (!value.isBlank()) {
				item.put(key, value);
			}
		}
		var iconify = firstNonBlank(block, "iconify", "icon");
		if (!iconify.isBlank()) {
			item.put("iconify", iconify);
		}
		return item;
	}

	static JSONObject frontendPalettePropertyDefinitions(JSONObject block) {
		var properties = block == null ? null : block.optJSONObject("properties");
		if (properties == null && block != null) {
			properties = block.optJSONObject("props");
		}
		return properties == null ? new JSONObject() : properties;
	}

	private static JSONObject frontendPaletteSourceLocation(String declaredProject, String sourceRelativePath,
			String sourcePath) {
		var projectDirs = new LinkedHashMap<String, String>();
		if (Engine.theApp != null && Engine.theApp.databaseObjectsManager != null) {
			if (declaredProject != null && !declaredProject.isBlank()) {
				var project = Engine.theApp.databaseObjectsManager.getLoadedProjectByName(declaredProject);
				if (project != null && project.getDirFile() != null) {
					projectDirs.put(declaredProject, project.getDirFile().getPath());
				}
			}
			for (var projectName : Engine.theApp.databaseObjectsManager.getAllProjectNamesList(false)) {
				var project = Engine.theApp.databaseObjectsManager.getLoadedProjectByName(projectName);
				if (project != null && project.getDirFile() != null) {
					projectDirs.putIfAbsent(projectName, project.getDirFile().getPath());
				}
			}
		}
		return resolvePaletteSourceLocation(projectDirs, declaredProject, sourceRelativePath, sourcePath);
	}

	static JSONObject resolvePaletteSourceLocation(Map<String, String> projectDirs, String declaredProject,
			String sourceRelativePath, String sourcePath) {
		var location = new JSONObject();
		if (projectDirs == null || projectDirs.isEmpty()) {
			return location;
		}
		var normalizedRelativePath = normalizeSourcePath(sourceRelativePath);
		var declaredRoot = projectDirs.get(declaredProject);
		if (declaredRoot != null && !declaredRoot.isBlank() && !normalizedRelativePath.isBlank()) {
			var candidate = new File(declaredRoot, normalizedRelativePath);
			var verifiedRelativePath = relativePaletteSourcePath(declaredRoot, candidate.getPath());
			if (normalizedRelativePath.equals(verifiedRelativePath)) {
				try {
					return location.put("project", declaredProject).put("relativePath", verifiedRelativePath);
				} catch (JSONException e) {
					return new JSONObject();
				}
			}
		}
		if (sourcePath == null || sourcePath.isBlank()) {
			return location;
		}
		var bestRootLength = -1;
		for (var entry : projectDirs.entrySet()) {
			var relativePath = relativePaletteSourcePath(entry.getValue(), sourcePath);
			if (relativePath.isBlank()) {
				continue;
			}
			var rootLength = new File(entry.getValue()).toPath().toAbsolutePath().normalize().getNameCount();
			if (rootLength <= bestRootLength) {
				continue;
			}
			bestRootLength = rootLength;
			try {
				location.put("project", entry.getKey()).put("relativePath", relativePath);
			} catch (JSONException e) {
				return new JSONObject();
			}
		}
		return location;
	}

	static String relativePaletteSourcePath(String projectDir, String sourcePath) {
		if (projectDir == null || projectDir.isBlank() || sourcePath == null || sourcePath.isBlank()) {
			return "";
		}
		try {
			var root = new File(projectDir).toPath().toAbsolutePath().normalize();
			var source = new File(sourcePath).toPath().toAbsolutePath().normalize();
			if (!source.startsWith(root)) {
				return "";
			}
			return normalizeSourcePath(root.relativize(source).toString());
		} catch (Exception e) {
			return "";
		}
	}

	/**
	 * Exposes the static container capability needed by Studio while an inserted
	 * frontend block is still only an optimistic tree node. This deliberately
	 * derives from the provider contract instead of component names.
	 */
	static boolean frontendBlockCanContainChildren(JSONObject block) {
		if (block == null) {
			return false;
		}
		var slots = block.optJSONObject("slots");
		if (slots != null && slots.length() > 0) {
			return true;
		}
		var traits = block.optJSONArray("traits");
		if (traits != null) {
			for (int i = 0; i < traits.length(); i++) {
				if ("ui.container".equals(traits.optString(i))) {
					return true;
				}
			}
		}
		return false;
	}

	public static boolean frontendBlockCanContainChildren(FlowVirtualObject block) {
		return block != null && ("frontendContainerBlock".equals(block.getVirtualKind())
				|| frontendBlockCanContainChildren(block.getDefinitionObject())
				|| frontendBlockCanContainChildren(block.getVirtualInfoObject()));
	}

	private static String frontendPaletteIcon(DatabaseObject targetDbo, JSONObject block) {
		var iconFile = firstNonBlank(block, "iconFile32", "iconFile16", "iconFile");
		if (!iconFile.isBlank()) {
			return iconFile;
		}
		var iconify = firstNonBlank(block, "iconify", "icon");
		return cachedIconPath(targetDbo, iconify, FLOW_VIRTUAL_ICON);
	}

	public static boolean isFlowPaletteData(JSONObject transfer) {
		var data = transfer == null ? null : transfer.optJSONObject("data");
		// Native palette entries also carry an id. Keep their creation on the
		// native bean/component path, independently of their Java class name.
		var type = data == null ? "" : data.optString("type", "");
		return "paletteData".equals(transfer == null ? "" : transfer.optString("type"))
				&& !"Dbo".equals(type) && !"Ion".equals(type)
				&& data != null && (!data.optString("id", "").isBlank()
						|| data.optJSONObject("authoringAction") != null
						|| data.optJSONObject("authoringMutation") != null);
	}

	public static JSONObject addBlock(DatabaseObject targetDbo, String position, String blockName) throws Exception {
		var transfer = new JSONObject()
				.put("type", "paletteData")
				.put("data", new JSONObject()
						.put("type", FLOW_BLOCK_TYPE)
						.put("block", blockName)
						.put("classname", blockName));
		return addFromPalette(targetDbo, position, transfer);
	}

	/**
	 * Whether the slot of a palette item applies to a drop: inside the node the palette was computed for.
	 * Dropped elsewhere, the provider resolves the slot of the node dropped on.
	 */
	private static boolean paletteSlotApplies(JSONObject data, String targetPath, String position) {
		return "inside".equals(position) && targetPath.equals(data.optString("targetPath", targetPath));
	}

	public static JSONObject addFromPalette(DatabaseObject targetDbo, String position, JSONObject transfer) throws Exception {
		return addFromPalette(targetDbo, position, transfer, new FlowEngineBridge());
	}

	static JSONObject addFromPalette(DatabaseObject targetDbo, String position, JSONObject transfer, FlowEngineBridge bridge) throws Exception {
		var root = flowAuthoringRoot(targetDbo);
		var data = transfer == null ? null : transfer.optJSONObject("data");
		if (targetDbo instanceof Project project && canAddFromPalette(project, position, transfer)) {
			return addFrontend(project, data);
		}
		if (root == null || data == null) {
			return new JSONObject().put("done", false);
		}
		var authoringAction = data.optJSONObject("authoringAction");
		var authoringMutation = data.optJSONObject("authoringMutation");
		if (authoringAction != null && root instanceof Flow flow) {
			if (!canAddFromPalette(targetDbo, position, transfer)) return new JSONObject().put("done", false);
			var path = targetDbo instanceof FlowVirtualObject target ? target.getVirtualPath() : "";
			var effectivePosition = normalizedPalettePosition(data, position);
			var action = new JSONObject(authoringAction.toString()).put("targetPath", path)
					.put("position", effectivePosition);
			var slot = data.optJSONObject("targetSlot");
			if (slot != null && paletteSlotApplies(data, path, effectivePosition)) action.put("targetSlotId", slot.optString("id"));
			var response = bridge.authoringMutate(flow,
					new JSONObject().put("surface", "virtual").put("includeTree", true).put("action", action));
			var done = response.optBoolean("ok", false);
			var result = new JSONObject().put("done", done).put("id", done ? flow.getFullQName() : "")
					.put("selectionMutationPath", response.optString("selectionMutationPath"))
					.put("selectionVirtualPath", response.optString("selectionVirtualPath"))
					.put("error", done ? JSONObject.NULL : response.opt("error"));
			var projectionPath = response.optString("selectionMutationPath", path);
			var tree = findTreeNode(response, projectionPath.split("[.\\[]", 2)[0]);
			if (tree == null) {
				// an entry of the header (flow.inputs.name): its node of the returned tree is named by a longer path
				tree = holdingTreeNode(response, projectionPath);
			}
			if (done && tree != null) {
				var projection = new FlowVirtualObject();
				projection.setParent(flow);
				projection.setVirtualPath(tree.optString("path"));
				if (projection.replaceProjectedTree(tree)) {
					result.put("projected", true).put("projectedRootPath", projection.getVirtualPath())
							.put("projectedTree", tree);
					withProjectedSelection(result, projection);
				}
			}
			return result;
		}
		if ((authoringAction != null || authoringMutation != null) && root instanceof FlowEngine flowEngine
				&& canAddFromPalette(targetDbo, position, transfer)) {
			var target = (FlowVirtualObject) targetDbo;
			var effectivePosition = normalizedPalettePosition(data, position);
			var topPath = target.getVirtualPath().split("[.\\[]", 2)[0];
			var projectionRoot = engineProjectionRoot(flowEngine, topPath);
			var request = new JSONObject().put("surface", authoringAction == null ? "virtual" : authoringAction.optString("surface", "virtual"))
					.put("includeTree", false);
			if (authoringAction != null) {
				// A frontend action goes where the frontend palette of its target was computed (frontendBlockCategories):
				// the builder for the Frontends folder, the nearest parent that takes it for a node that takes nothing.
				var frontend = "frontend".equals(request.optString("surface"));
				var targetPath = frontend ? frontendFocusPath(target) : target.getVirtualPath();
				var action = new JSONObject(authoringAction.toString())
						.put("targetPath", targetPath)
						.put("position", effectivePosition);
				var slot = data.optJSONObject("targetSlot");
				if (slot != null && paletteSlotApplies(data, targetPath, effectivePosition)) {
					action.put("targetSlotId", slot.optString("id"));
				}
				request.put("action", action).put("applyFallback", frontend);
			} else {
				request.put("mutation", authoringMutation);
			}
			var response = bridge.authoringMutate(flowEngine, request);
			var done = isSuccessResponse(response);
			var result = new JSONObject().put("done", done)
					.put("id", done ? flowEngine.getFullQName() : "")
					.put("selectionMutationPath", done ? response.optString("selectionMutationPath", "") : "")
					// a source just created is named by its node: its file alone may name its builder too
					.put("selectionVirtualPath", done ? response.optString("selectionVirtualPath", response.optString("selectionPath", "")) : "")
					.put("selectionSourcePath", done ? response.optString("selectionSourcePath", "") : "")
					.put("error", done ? JSONObject.NULL : response.opt("error"));
			return done ? withProjectedSelection(refreshEngineProjection(flowEngine, projectionRoot, result, topPath, "", bridge), projectionRoot) : result;
		}

		if (FLOW_BLOCK_DEFINITION_TYPE.equals(data.optString("type", ""))) {
			return addBlockDefinition(targetDbo, data.optString("runtime", "flow"));
		}
		if (FLOW_TYPE_DEFINITION_TYPE.equals(data.optString("type", ""))) {
			return addTypeDefinition(targetDbo);
		}
		if (FLOW_PROPERTY_DEFINITION_TYPE.equals(data.optString("type", ""))) {
			return addPropertyDefinition(targetDbo);
		}
		if (FLOW_HELPER_DEFINITION_TYPE.equals(data.optString("type", ""))) {
			return addHelperDefinition(targetDbo);
		}
		if (FRONTEND_BLOCK_TYPE.equals(data.optString("type", ""))) {
			return addFrontendBlock(targetDbo, position, data);
		}

		var blockName = data.optString("block", data.optString("classname", ""));
		if (blockName.isBlank()) {
			return new JSONObject().put("done", false);
		}

		var node = new JSONObject()
				.put("id", nextNodeId(root, blockName))
				.put("block", blockName);
		addDefaultProperties(root, blockName, node);
		var insertion = insertionFor(root, targetDbo, position, blockName, node);
		if (insertion == null) {
			return new JSONObject().put("done", false);
		}

		var response = applyMutation(root, targetDbo, insertion);
		var done = response.optBoolean("ok", false);
		return withProjectionMetadata(new JSONObject()
				.put("done", done)
				.put("id", done ? root.getFullQName() : "")
				.put("selectionId", done ? node.optString("id", "") : "")
				.put("error", done ? JSONObject.NULL : response.opt("error")), response);
	}

	private static JSONObject addBlockDefinition(DatabaseObject targetDbo, String runtime) throws Exception {
		var root = flowAuthoringRoot(targetDbo);
		if (!(root instanceof FlowEngine flowEngine) || !canAddBlockDefinition(targetDbo, runtime)) {
			return new JSONObject().put("done", false);
		}
		var projectionRoot = engineProjectionRoot(flowEngine, "catalog");
		var blockName = nextBlockName(flowEngine, runtime);
		var response = new FlowEngineBridge().createBlock(flowEngine, blockName, runtime);
		var done = isSuccessResponse(response);
		var result = new JSONObject()
				.put("done", done)
				.put("id", done ? flowEngine.getFullQName() : "")
				.put("error", done ? JSONObject.NULL : response.opt("error"));
		return done ? refreshEngineProjection(flowEngine, projectionRoot, result, "catalog", blockName) : result;
	}

	private static JSONObject addTypeDefinition(DatabaseObject targetDbo) throws Exception {
		var root = flowAuthoringRoot(targetDbo);
		if (!(root instanceof FlowEngine flowEngine) || !canAddTypeDefinition(targetDbo)) {
			return new JSONObject().put("done", false);
		}
		var projectionRoot = engineProjectionRoot(flowEngine, "catalog");
		var typeName = nextTypeName(flowEngine);
		var response = new FlowEngineBridge().createType(flowEngine, typeName);
		var done = isSuccessResponse(response);
		var result = new JSONObject()
				.put("done", done)
				.put("id", done ? flowEngine.getFullQName() : "")
				.put("error", done ? JSONObject.NULL : response.opt("error"));
		return done ? refreshEngineProjection(flowEngine, projectionRoot, result, "catalog", typeName) : result;
	}

	private static JSONObject addPropertyDefinition(DatabaseObject targetDbo) throws Exception {
		var target = propertyDefinitionTarget(targetDbo);
		var root = flowAuthoringRoot(target);
		if (!(root instanceof FlowEngine flowEngine) || target == null) {
			return new JSONObject().put("done", false);
		}
		var projectionRoot = engineProjectionRoot(flowEngine, "catalog");
		var name = nextPropertyName(target);
		var descriptor = new JSONObject()
				.put("label", name)
				.put("kind", "template")
				.put("type", "string")
				.put("description", "Block property \"" + name + "\".");
		var response = new FlowEngineBridge().applySourceMutation(flowEngine, sourcePath(target), new JSONObject()
				.put("op", "replace")
				.put("path", mutationPath(target) + "." + name)
				.put("value", descriptor));
		var done = isSuccessResponse(response);
		var result = new JSONObject()
				.put("done", done)
				.put("id", done ? flowEngine.getFullQName() : "")
				.put("error", done ? JSONObject.NULL : response.opt("error"));
		return done ? refreshEngineProjection(flowEngine, projectionRoot, result, "catalog", "") : result;
	}

	/** A helper as its source gives it once read: one parameter, returned. */
	static JSONObject newHelper(String name) throws JSONException {
		return new JSONObject()
				.put("name", name)
				.put("params", new JSONArray().put("value"))
				.put("props", new JSONObject()
						.put("value", new JSONObject()
								.put("description", "Helper argument value.")
								.put("kind", "expression")
								.put("type", "unknown")))
				.put("nodes", new JSONArray()
						.put(new JSONObject()
								.put("block", "return")
								.put("props", new JSONObject().put("value", "${input.value}"))));
	}

	private static JSONObject addHelperDefinition(DatabaseObject targetDbo) throws Exception {
		var target = helperDefinitionTarget(targetDbo);
		var root = flowAuthoringRoot(target);
		if (!(root instanceof Flow flow) || target == null) {
			return new JSONObject().put("done", false);
		}
		var name = nextHelperName(flow);
		var helper = newHelper(name);
		var response = applyMutation(flow, target, new JSONObject()
				.put("op", "append")
				.put("path", "helpers")
				.put("value", helper));
		var done = response.optBoolean("ok", false);
		if (done) {
			clearCatalogCache(flow);
		}
		return new JSONObject()
				.put("done", done)
				.put("id", done ? flow.getFullQName() : "")
				.put("error", done ? JSONObject.NULL : response.opt("error"));
	}

	private static JSONObject addFrontendBlock(DatabaseObject targetDbo, String position, JSONObject data) throws Exception {
		var root = flowAuthoringRoot(targetDbo);
		if (!(root instanceof FlowEngine flowEngine)) {
			return new JSONObject().put("done", false);
		}
		var insert = frontendInsertValue(data);
		var engineMutation = frontendEngineMutationFor(targetDbo, insert);
		if (engineMutation != null) {
			var projectionRoot = engineProjectionRoot(flowEngine, "frontends");
			var response = new FlowEngineBridge().applyMutation(flowEngine, engineMutation);
			var done = isSuccessResponse(response);
			var result = new JSONObject()
					.put("done", done)
					.put("id", done ? flowEngine.getFullQName() : "")
					.put("error", done ? JSONObject.NULL : response.opt("error"));
			if (!done) {
				return result;
			}
			refreshEngineProjection(flowEngine, projectionRoot, result, "frontends", "");
			// its palette offers the first page
			var builder = engineProjectionRoot(flowEngine, "frontends.svelte");
			return builder == null ? result : result.put("id", builder.getFullQName());
		}
		var mutation = frontendDropMutation(targetDbo, position, data);
		if (mutation == null) {
			flowStudioWarn("Flow frontend DnD palette insert rejected: target=" + flowMoveTargetSummary(targetDbo)
					+ " position=" + position + " data=" + data);
			return new JSONObject().put("done", false);
		}
		flowStudioInfo("Flow frontend DnD palette insert mutation: target=" + flowMoveTargetSummary(targetDbo)
				+ " position=" + position + " mutation=" + mutation);
		var selectionSourcePath = frontendMutationSourcePath(targetDbo, mutation);
		var selectionMutationPath = frontendSelectionMutationPath(targetDbo, selectionSourcePath, mutation);
		var selectionId = frontendMutationValueId(mutation);
		var projectionRoot = frontendProjectionRoot(targetDbo, selectionSourcePath);
		var response = applyFrontendMutation(flowEngine, targetDbo, mutation);
		var done = response.optBoolean("ok", false) && sourceMutationChanged(response);
		flowStudioInfo("Flow frontend DnD palette insert response: done=" + done
				+ " ok=" + response.optBoolean("ok", false)
				+ " changed=" + response.opt("changed")
				+ " debug=" + response.opt("debug")
				+ " error=" + response.opt("error"));
		var result = withProjectionMetadata(new JSONObject()
					.put("done", done)
					.put("id", done ? flowEngine.getFullQName() : "")
					.put("selectionSourcePath", done ? selectionSourcePath : "")
					.put("selectionMutationPath", done ? selectionMutationPath : "")
					.put("selectionId", done ? selectionId : "")
					.put("error", done ? JSONObject.NULL : response.has("error") ? response.opt("error")
							: "Frontend source mutation did not change the source."), response);
		return insertedNodeSelection(result, projectionRoot);
	}

	/**
	 * The selection of the node a palette insert added. The source mutation defaults its selection to the
	 * target (a property edit): the inserted node is known by its source address. Once the fresh projection
	 * replaced the in-memory one, it is found there, and its id and parent let the web Studio place and
	 * select it; otherwise the host resolves it in its refreshed tree.
	 */
	static JSONObject insertedNodeSelection(JSONObject result, FlowVirtualObject projectionRoot) throws JSONException {
		if (result.optString("selectionMutationPath", "").isBlank()) {
			return withProjectedSelection(result, projectionRoot);
		}
		result.put("selectionVirtualPath", "");
		return result.optBoolean("projected", false) ? withProjectedSelection(result, projectionRoot) : result;
	}

	private static String frontendMutationSourcePath(DatabaseObject targetDbo, JSONObject mutation) {
		var overrideSourcePath = mutation == null ? "" : mutation.optString("__sourcePath", "");
		if (!overrideSourcePath.isBlank()) {
			return overrideSourcePath;
		}
		return targetDbo instanceof FlowVirtualObject flowObject ? sourcePath(flowObject) : "";
	}

	private static String frontendSelectionMutationPath(DatabaseObject targetDbo, String sourcePath, JSONObject mutation) throws Exception {
		var op = mutation == null ? "" : mutation.optString("op", "");
		var path = mutation == null ? "" : mutation.optString("path", "");
		if (path.isBlank()) {
			return "";
		}
		if ("insert".equals(op)) {
			return path + "[" + Math.max(0, mutation.optInt("index", 0)) + "]";
		}
		if (!"append".equals(op)) {
			return "";
		}
		// An appended node lands after the items already projected under the same array,
		// so the new node gets selected (and offered for renaming) like an inserted one.
		// Count within the projected source that receives the node, not the whole engine tree.
		var root = targetDbo;
		while (root.getParent() instanceof FlowVirtualObject parent
				&& (sourcePath == null || sourcePath.isBlank() || sourcePath.equals(sourcePath(parent)))) {
			root = parent;
		}
		return path + "[" + countProjectedItems(root, sourcePath, path + "[") + "]";
	}

	private static int countProjectedItems(DatabaseObject parent, String sourcePath, String prefix) throws Exception {
		var count = 0;
		for (var child : parent.getDatabaseObjectChildren()) {
			if (!(child instanceof FlowVirtualObject object)) {
				continue;
			}
			var mutationPath = object.getSourceMutationPath();
			if ((sourcePath == null || sourcePath.isBlank() || sourcePath.equals(sourcePath(object)))
					&& mutationPath.startsWith(prefix) && mutationPath.indexOf(']', prefix.length()) == mutationPath.length() - 1) {
				count++;
			}
			count += countProjectedItems(object, sourcePath, prefix);
		}
		return count;
	}

	private static String frontendMutationValueId(JSONObject mutation) {
		var value = mutation == null ? null : mutation.optJSONObject("value");
		return value == null ? "" : value.optString("id", "");
	}

	private static JSONObject frontendInsertValue(JSONObject data) throws Exception {
		var insert = data == null ? null : data.optJSONObject("insert");
		if (insert == null) {
			insert = new JSONObject()
					.put("id", "widget")
					.put("kind", "text")
					.put("text", data == null ? "Widget" : data.optString("name", "Widget"));
		}
		return new JSONObject(insert.toString());
	}

	private static JSONObject frontendEngineMutationFor(DatabaseObject targetDbo, JSONObject insert) throws Exception {
		if (!(flowAuthoringRoot(targetDbo) instanceof FlowEngine)) {
			return null;
		}
		if (!(targetDbo instanceof FlowEngine)
				&& !(targetDbo instanceof FlowVirtualObject fvo
						&& ("frontends".equals(fvo.getVirtualType()) || "config".equals(fvo.getVirtualType())))) {
			return null;
		}
		var path = firstNonBlank(insert, "__engineMutationPath");
		if (path.isBlank()) {
			return null;
		}
		var op = firstNonBlank(insert, "__engineMutationOp");
		if (op.isBlank()) {
			op = "merge";
		}
		return new JSONObject()
				.put("op", op)
				.put("path", path)
				.put("value", cleanFrontendInsertValue(insert));
	}


	/**
	 * Where a palette block dropped on a node goes. A palette item carries the slot of the node its palette
	 * was computed for (its targetPath). Dropped on another node, in the tree or in the preview, the block
	 * goes to a slot of that node, resolved as the provider resolves the targets of a palette: inside, the
	 * first writable slot of the node that accepts the traits of the block; before or after, the slot of its
	 * semantic parent that holds it. A node without slot contract keeps the rules of its kind; a drop inside
	 * a node that takes the block nowhere is refused, and the host drops it after the node.
	 *
	 * @param slot the slot the block goes to, null for the rules of the kind of the node
	 * @param insert the value to insert, without the source of the palette node when it is not the target
	 * @param refused true when the node takes the block nowhere at this position
	 */
	record FrontendDrop(JSONObject slot, JSONObject insert, boolean refused) {
	}

	static FrontendDrop frontendDrop(DatabaseObject targetDbo, String position, JSONObject data) throws Exception {
		var insert = frontendInsertValue(data);
		var paletteSlot = data == null ? null : data.optJSONObject("targetSlot");
		if (paletteSlot == null || !(targetDbo instanceof FlowVirtualObject target)
				|| !firstNonBlank(insert, "__frontendMutationPath", "__engineMutationPath").isBlank()) {
			return new FrontendDrop(paletteSlot, insert, false);
		}
		position = position == null || position.isBlank() ? "inside" : position;
		if ("inside".equals(position) && target.getVirtualPath().equals(data.optString("targetPath", ""))) {
			return new FrontendDrop(paletteSlot, insert, false);
		}
		var traits = data.optJSONArray("traits");
		if (traits == null || traits.length() == 0) {
			// An item of a provider that does not tell the traits of its block was offered for the slot
			// of the palette node: the accepts of that slot stand for them.
			traits = paletteSlot.optJSONArray("accepts");
		}
		// The insert names the source of the palette node: the one of the node dropped on applies.
		var targetInsert = new JSONObject(insert.toString());
		targetInsert.remove("__frontendSourcePath");
		if ("inside".equals(position)) {
			var slots = frontendSlots(target);
			if (slots == null) {
				return new FrontendDrop(null, targetInsert, false);
			}
			for (var keys = slots.keys(); keys.hasNext();) {
				var slot = frontendDropSlot(target, String.valueOf(keys.next()), traits, position);
				if (slot != null) {
					return new FrontendDrop(slot, targetInsert, false);
				}
			}
			return new FrontendDrop(null, targetInsert, true);
		}
		var reference = frontendParentSlotReference(target);
		var owner = reference == null ? null : frontendSlotOwner(target, reference);
		if (owner == null) {
			// Without a semantic parent, the block goes beside the node as it always did.
			return new FrontendDrop(paletteSlot, insert, false);
		}
		var slot = sourceFlag(target, "readOnlyReference") ? null
				: frontendDropSlot(owner, reference.optString("slotId", ""), traits, position);
		var holds = slot != null && slot.optString("sourceMutationPath", "").equals(parentArrayPath(sourceMutationPath(target)));
		return holds ? new FrontendDrop(slot, targetInsert, false) : new FrontendDrop(null, targetInsert, true);
	}

	/** The source mutation of a palette block dropped on a node, null when the node does not take it there. */
	static JSONObject frontendDropMutation(DatabaseObject targetDbo, String position, JSONObject data) throws Exception {
		var drop = frontendDrop(targetDbo, position, data);
		return drop.refused() ? null : frontendMutationFor(targetDbo, position, drop.insert(), drop.slot());
	}

	/** The slot key of a node as the target of a block of these traits, null when it does not take it. */
	private static JSONObject frontendDropSlot(FlowVirtualObject node, String key, JSONArray traits, String position) throws JSONException {
		var slots = frontendSlots(node);
		var slot = slots == null ? null : slots.optJSONObject(key);
		var accepts = slot == null ? null : frontendSlotAccepts(node, key, 0);
		if (accepts == null || !intersects(accepts, traits) || slot.optBoolean("readOnlyReference", false)
				|| sourceFlag(node, "readOnlyReference") || (!"inside".equals(position) && sourceFlag(node, "readOnly"))) {
			return null;
		}
		var writable = slot.has("sourceWritable") && !slot.isNull("sourceWritable") && !"".equals(slot.optString("sourceWritable"))
				? Boolean.valueOf(slot.optBoolean("sourceWritable", false)) : sourceFlagValue(node, "sourceWritable");
		var mutationPath = slot.optString("sourceMutationPath", "");
		if ("inside".equals(position) && mutationPath.isBlank()) {
			mutationPath = sourceValue(node, "frontendInsertMutationPath");
			mutationPath = mutationPath.isBlank() ? sourceMutationPath(node) : mutationPath;
		}
		if (Boolean.FALSE.equals(writable) || mutationPath.isBlank()) {
			return null;
		}
		return new JSONObject()
				.put("id", slot.optString("id", key))
				.put("label", slot.optString("label", key))
				.put("accepts", accepts)
				.put("sourceMutationPath", mutationPath)
				.put("sourcePath", slot.optString("sourcePath", "").isBlank() ? sourcePath(node) : slot.optString("sourcePath"))
				.put("position", position)
				.put("mode", "inside".equals(position) ? "inside" : "sibling");
	}

	/** The slots a projected node declares, null when it has no slot contract. */
	private static JSONObject frontendSlots(FlowVirtualObject node) {
		var info = node.getVirtualInfoObject();
		if (info != null && info.optJSONObject("slots") != null) {
			return info.optJSONObject("slots");
		}
		var definition = node.getDefinitionObject();
		return definition == null ? null : definition.optJSONObject("slots");
	}

	private static JSONObject frontendParentSlotReference(FlowVirtualObject node) {
		var info = node.getVirtualInfoObject();
		return info == null ? null : info.optJSONObject("parentSlot");
	}

	/** The accepts of a slot, those of the slot holding its node when it inherits them; null when unresolved. */
	private static JSONArray frontendSlotAccepts(FlowVirtualObject node, String key, int depth) {
		var slots = frontendSlots(node);
		var slot = slots == null ? null : slots.optJSONObject(key);
		if (slot == null || depth > 32) {
			return null;
		}
		if (!"parentSlot".equals(slot.optString("acceptsFrom", ""))) {
			var accepts = slot.optJSONArray("accepts");
			return accepts == null ? new JSONArray() : accepts;
		}
		var reference = frontendParentSlotReference(node);
		var owner = reference == null ? null : frontendSlotOwner(node, reference);
		return owner == null ? null : frontendSlotAccepts(owner, reference.optString("slotId", ""), depth + 1);
	}

	/**
	 * The ancestor owning the slot a parentSlot reference names: by its source and mutation path when the
	 * reference names a source, as the provider does, else by its virtual path.
	 */
	private static FlowVirtualObject frontendSlotOwner(FlowVirtualObject node, JSONObject reference) {
		var ownerPath = reference.optString("ownerPath", "");
		var slotId = reference.optString("slotId", "");
		var sourceQualified = reference.has("sourcePath");
		var ownerSource = reference.optString("sourcePath", "");
		if (ownerPath.isBlank() || slotId.isBlank() || (sourceQualified && ownerSource.isBlank())) {
			return null;
		}
		for (var parent = node.getParent(); parent instanceof FlowVirtualObject owner; parent = owner.getParent()) {
			var slots = frontendSlots(owner);
			if (slots == null || slots.optJSONObject(slotId) == null) {
				continue;
			}
			if (sourceQualified ? ownerPath.equals(sourceMutationPath(owner)) && sameSourcePath(sourcePath(owner), ownerSource)
					: ownerPath.equals(owner.getVirtualPath())) {
				return owner;
			}
		}
		return null;
	}

	/** Whether two source paths name the same file, one of them possibly relative to the project. */
	private static boolean sameSourcePath(String left, String right) {
		left = normalizeSourcePath(left);
		right = normalizeSourcePath(right);
		return !left.isBlank() && !right.isBlank()
				&& (left.equals(right) || left.endsWith("/" + right) || right.endsWith("/" + left));
	}

	private static boolean intersects(JSONArray left, JSONArray right) {
		if (left == null || right == null) {
			return false;
		}
		var values = new HashSet<String>();
		for (int i = 0; i < left.length(); i++) {
			values.add(left.optString(i));
		}
		for (int i = 0; i < right.length(); i++) {
			if (values.contains(right.optString(i))) {
				return true;
			}
		}
		return false;
	}

	private static JSONObject frontendMutationFor(DatabaseObject targetDbo, String position, JSONObject insert) throws Exception {
		return frontendMutationFor(targetDbo, position, insert, null);
	}

	private static JSONObject frontendMutationFor(DatabaseObject targetDbo, String position, JSONObject insert, JSONObject targetSlot) throws Exception {
		if (!(targetDbo instanceof FlowVirtualObject fvo) || sourcePath(fvo).isBlank()) {
			return null;
		}
		var writable = targetSlot == null || !targetSlot.has("sourceWritable")
				? sourceFlag(fvo, "sourceWritable")
				: targetSlot.optBoolean("sourceWritable", sourceFlag(fvo, "sourceWritable"));
		if (!writable) {
			return null;
		}
		position = position == null || position.isBlank() ? "inside" : position;
		var cleanedInsert = cleanFrontendInsertValue(insert);
		var insertValue = frontendInsertNeedsGeneratedId(fvo, cleanedInsert) ? uniqueFrontendInsertValue(fvo, cleanedInsert) : cleanedInsert;
		var siblingInsertion = frontendSiblingInsertion(fvo, position);
		var insertSourcePath = firstNonBlank(insert, "__frontendSourcePath");
		if (siblingInsertion != null) {
			insertSourcePath = sourcePath(fvo);
		}
		if (insertSourcePath.isBlank()) {
			insertSourcePath = sourceValue(fvo, "frontendInsertSourcePath");
		}
		if (insertSourcePath.isBlank()) {
			insertSourcePath = sourcePath(fvo);
		}
		var insertMutationPath = firstNonBlank(insert, "__frontendMutationPath");
		if (siblingInsertion != null) {
			insertMutationPath = siblingInsertion.path;
		}
		if (insertMutationPath.isBlank() && targetSlot != null) {
			insertMutationPath = firstNonBlank(targetSlot, "sourceMutationPath");
		}
		if (insertMutationPath.isBlank()) {
			insertMutationPath = sourceValue(fvo, "frontendInsertMutationPath");
		}
		if (!insertSourcePath.isBlank() && !insertMutationPath.isBlank()) {
			if (insert.optBoolean("__frontendPropertyDefinition", false)) {
				var propertyName = uniqueFrontendPropertyName(fvo, firstNonBlank(insert, "name", "id"));
				var propertyValue = new JSONObject(insertValue.toString());
				propertyValue.remove("name");
				propertyValue.remove("id");
				return new JSONObject()
						.put("op", "replace")
						.put("path", insertMutationPath + "." + propertyName)
						.put("value", propertyValue)
						.put("__sourcePath", insertSourcePath);
			}
			if (siblingInsertion != null) {
				return new JSONObject()
						.put("op", "insert")
						.put("path", insertMutationPath)
						.put("index", siblingInsertion.index)
						.put("value", insertValue)
						.put("__sourcePath", insertSourcePath);
			}
			if (targetSlot != null && targetSlot.has("index")) {
				return new JSONObject()
						.put("op", "insert")
						.put("path", insertMutationPath)
						.put("index", Math.max(0, targetSlot.optInt("index", 0)))
						.put("value", insertValue)
						.put("__sourcePath", insertSourcePath);
			}
			return new JSONObject()
					.put("op", firstNonBlank(insert, "__frontendMutationOp").isBlank() ? "append" : firstNonBlank(insert, "__frontendMutationOp"))
					.put("path", insertMutationPath)
					.put("value", insertValue)
					.put("__sourcePath", insertSourcePath);
		}
		var referencedComponent = frontendReferencedComponent(fvo);
		if (referencedComponent != null && isSourceBackedTarget(referencedComponent)) {
			return new JSONObject()
					.put("op", "append")
					.put("path", mutationPath(referencedComponent) + ".widgets")
					.put("value", insertValue)
					.put("__sourcePath", sourcePath(referencedComponent));
		}
		if ("frontendComponent".equals(fvo.getVirtualKind()) && isSourceBackedTarget(fvo)) {
			return new JSONObject()
					.put("op", "append")
					.put("path", mutationPath(fvo) + ".widgets")
					.put("value", insertValue);
		}
		if ("frontendWidget".equals(fvo.getVirtualKind()) && isSourceBackedTarget(fvo)) {
			var arrayPath = parentArrayPath(mutationPath(fvo));
			if (arrayPath == null) {
				return null;
			}
			if ("inside".equals(position)) {
				position = "after";
			}
			var index = "before".equals(position) ? arrayIndex(mutationPath(fvo)) : arrayIndex(mutationPath(fvo)) + 1;
			return new JSONObject()
					.put("op", "insert")
					.put("path", arrayPath)
					.put("index", index)
					.put("value", insertValue);
		}
		return null;
	}

	private static String uniqueFrontendPropertyName(FlowVirtualObject target, String baseName) throws Exception {
		baseName = baseName == null || baseName.isBlank() ? "property" : baseName.trim();
		baseName = safeFileName(baseName).replace('-', '_');
		if (baseName.isBlank()) {
			baseName = "property";
		}
		var used = new HashSet<String>();
		var folder = "frontendBlockProperties".equals(target.getVirtualType()) ? target
				: target.getParent() instanceof FlowVirtualObject parent ? parent : target;
		for (var child : folder.getDatabaseObjectChildren()) {
			if (child instanceof FlowVirtualObject fvo) {
				var definition = fvo.getDefinitionObject();
				var name = definition == null ? "" : definition.optString("name", "");
				if (!name.isBlank()) {
					used.add(name);
				}
			}
		}
		var candidate = baseName;
		for (int i = 2; used.contains(candidate); i++) {
			candidate = baseName + i;
		}
		return candidate;
	}

	private static boolean frontendInsertNeedsGeneratedId(FlowVirtualObject target, JSONObject insert) {
		if (insert != null && insert.optBoolean("__frontendPropertyDefinition", false)) {
			return false;
		}
		var targetKind = target == null ? "" : target.getVirtualKind();
		if ("frontendColumns".equals(targetKind) || "frontendActionVariables".equals(targetKind)) {
			return false;
		}
		return insert != null && (insert.has("id") || insert.has("kind") || insert.has("tag"));
	}

	private static JSONObject cleanFrontendInsertValue(JSONObject insert) throws Exception {
		var value = new JSONObject(insert == null ? "{}" : insert.toString());
		var keys = new ArrayList<String>();
		for (var iterator = value.keys(); iterator.hasNext();) {
			keys.add(String.valueOf(iterator.next()));
		}
		for (var key : keys) {
			if (key.startsWith("__")) {
				value.remove(key);
			}
		}
		return value;
	}

	private static boolean frontendTargetKindsMatch(JSONObject data, DatabaseObject targetDbo) {
		var targetKinds = data == null ? null : data.optJSONArray("targetKinds");
		if (targetKinds == null || targetKinds.length() == 0) {
			return true;
		}
		var targetKind = "";
		var targetType = "";
		var acceptedKinds = new HashSet<String>();
		if (targetDbo instanceof FlowEngine) {
			targetKind = "flowEngine";
		} else if (targetDbo instanceof Project) {
			targetKind = "project";
		} else if (targetDbo instanceof FlowVirtualObject fvo) {
			targetKind = fvo.getVirtualKind();
			targetType = fvo.getVirtualType();
			if ("frontendBlockImplementation".equals(targetKind)) {
				acceptedKinds.add("frontendComponent");
				acceptedKinds.add("frontendWidget");
			}
		}
		if (!targetKind.isBlank()) {
			acceptedKinds.add(targetKind);
		}
		if (!targetType.isBlank()) {
			acceptedKinds.add(targetType);
		}
		for (int i = 0; i < targetKinds.length(); i++) {
			var expected = targetKinds.optString(i);
			if (acceptedKinds.contains(expected)) {
				return true;
			}
		}
		return false;
	}

	private static boolean frontendAcceptedPositionMatch(JSONObject data, String position) {
		var acceptedPositions = data == null ? null : data.optJSONArray("acceptedPositions");
		if (acceptedPositions == null || acceptedPositions.length() == 0) {
			return true;
		}
		position = position == null || position.isBlank() ? "inside" : position;
		var acceptsInside = false;
		for (int i = 0; i < acceptedPositions.length(); i++) {
			var accepted = acceptedPositions.optString(i);
			if (position.equals(accepted)) {
				return true;
			}
			acceptsInside |= "inside".equals(accepted);
		}
		return ("before".equals(position) || "after".equals(position)) && acceptsInside;
	}

	private static FlowVirtualObject frontendReferencedComponent(FlowVirtualObject target) throws Exception {
		var componentId = frontendReferencedComponentId(target);
		if (componentId == null || componentId.isBlank()) {
			return null;
		}
		DatabaseObject cursor = target;
		while (cursor != null) {
			var found = findFrontendComponent(cursor, componentId);
			if (found != null) {
				return found;
			}
			cursor = cursor.getParent();
		}
		return findFrontendComponent(flowAuthoringRoot(target), componentId);
	}

	private static FlowVirtualObject findFrontendComponent(DatabaseObject candidate, String componentId) throws Exception {
		if (candidate == null) {
			return null;
		}
		if (candidate instanceof FlowVirtualObject fvo && "frontendComponent".equals(fvo.getVirtualKind())) {
			var definition = fvo.getDefinitionObject();
			var id = definition == null ? "" : definition.optString("id", "");
			if (componentId.equals(id) || componentId.equals(fvo.getName()) || componentId.equals(fvo.getSummary())) {
				return fvo;
			}
		}
		for (var child : candidate.getDatabaseObjectChildren()) {
			var found = findFrontendComponent(child, componentId);
			if (found != null) {
				return found;
			}
		}
		return null;
	}


	private static String frontendReferencedComponentId(FlowVirtualObject target) {
		var definition = target.getDefinitionObject();
		if (definition == null) {
			return "";
		}
		return switch (target.getVirtualKind()) {
		case "frontendComponentRef" -> definition.optString("component", "");
		case "frontendRegion" -> firstString(definition.optJSONArray("components"));
		case "frontendPage" -> firstPageComponent(definition);
		default -> "";
		};
	}

	private static String firstPageComponent(JSONObject page) {
		var regions = page.optJSONObject("regions");
		if (regions != null) {
			var content = firstString(regions.optJSONArray("content"));
			if (!content.isBlank()) {
				return content;
			}
			var keys = regions.keys();
			while (keys.hasNext()) {
				var value = regions.opt(String.valueOf(keys.next()));
				if (value instanceof JSONArray array) {
					var first = firstString(array);
					if (!first.isBlank()) {
						return first;
					}
				}
			}
		}
		return firstString(page.optJSONArray("components"));
	}

	private static String firstString(JSONArray array) {
		return array == null || array.length() == 0 ? "" : array.optString(0, "");
	}

	private static JSONObject uniqueFrontendInsertValue(FlowVirtualObject target, JSONObject insert) throws Exception {
		var used = new HashSet<String>();
		var targetSourcePath = sourcePath(target);
		var projectionRoot = targetSourcePath.isBlank() ? null : frontendProjectionRoot(target, targetSourcePath);
		if (projectionRoot != null) {
			collectFrontendWidgetIds(projectionRoot, used);
		}
		var component = "frontendComponent".equals(target.getVirtualKind()) ? target : target.getParent();
		if (component instanceof FlowVirtualObject componentFvo) {
			collectFrontendWidgetIds(componentFvo, used);
		}
		var referencedComponent = frontendReferencedComponent(target);
		if (referencedComponent != null && referencedComponent != component) {
			collectFrontendWidgetIds(referencedComponent, used);
		}
		return uniqueFrontendInsertValue(insert, used);
	}

	static void collectFrontendWidgetIds(DatabaseObject candidate, Set<String> used) throws Exception {
		if (candidate == null || used == null) {
			return;
		}
		if (candidate instanceof FlowVirtualObject flowObject && "frontendWidget".equals(flowObject.getVirtualKind())) {
			var definition = flowObject.getDefinitionObject();
			var id = definition == null ? "" : definition.optString("id", "");
			if (!id.isBlank()) {
				used.add(id);
			}
		}
		for (var child : candidate.getDatabaseObjectChildren()) {
			collectFrontendWidgetIds(child, used);
		}
	}

	static JSONObject uniqueFrontendInsertValue(JSONObject insert, Set<String> used) throws Exception {
		var value = new JSONObject(insert.toString());
		var base = value.optString("id", value.optString("kind", "widget"));
		base = base.replaceAll("[^A-Za-z0-9_]", "_").replaceAll("_+", "_").replaceAll("^_+|_+$", "");
		if (base.isBlank()) {
			base = "widget";
		}
		var candidate = base;
		for (int i = 2; used.contains(candidate); i++) {
			candidate = base + i;
		}
		value.put("id", candidate);
		return value;
	}


	private static boolean isSuccessResponse(JSONObject response) {
		return response != null && !response.has("error") && (!response.has("ok") || response.optBoolean("ok", false));
	}

	public static JSONObject moveNode(DatabaseObject targetDbo, boolean up, int count) throws Exception {
		if (!(targetDbo instanceof FlowVirtualObject fvo) || !"node".equals(fvo.getVirtualKind())) {
			return new JSONObject().put("done", false);
		}
		var currentIndex = arrayIndex(mutationPath(fvo));
		var targetIndex = currentIndex + (up ? -Math.max(1, count) : Math.max(1, count));
		return moveNodeToIndex(fvo, targetIndex);
	}

	public static boolean canRemoveNode(DatabaseObject targetDbo) {
		return targetDbo instanceof FlowVirtualObject fvo && flowAuthoringRoot(fvo) != null && fvo.isDeletable();
	}

	public static JSONObject removeNode(DatabaseObject targetDbo) throws Exception {
		if (!(targetDbo instanceof FlowVirtualObject fvo) || !canRemoveNode(fvo)) {
			return new JSONObject()
					.put("done", false)
					.put("error", "The selected Flow item is not backed by a removable source entry.");
		}
		var root = flowAuthoringRoot(fvo);
		var removedId = fvo.getFullQName();
		var parent = fvo.getParent();
		var parentId = parent == null ? "" : parent.getFullQName();
		fvo.consumeLastSourceMutationResult();
		fvo.delete();
		if (parent != null) parent.hasChanged = true;
		var mutationResponse = fvo.consumeLastSourceMutationResult();
		clearCatalogCache(root, mutationResponse == null || !mutationResponse.optBoolean("projected", false));
		return withProjectionMetadata(new JSONObject()
				.put("done", true).put("id", removedId).put("parentId", parentId)
				.put("error", JSONObject.NULL), mutationResponse);
	}

	public static JSONObject moveNode(DatabaseObject sourceDbo, DatabaseObject targetDbo, boolean insertBefore) throws Exception {
		return moveNode(sourceDbo, targetDbo, insertBefore ? "before" : "after");
	}

	public static JSONObject moveNode(DatabaseObject sourceDbo, DatabaseObject targetDbo, String position) throws Exception {
		if (!(sourceDbo instanceof FlowVirtualObject source) || !(targetDbo instanceof FlowVirtualObject target)
				|| !canMoveNode(sourceDbo, targetDbo, position)) {
			flowStudioInfo("Flow frontend DnD move rejected: source=" + flowMoveTargetSummary(sourceDbo)
					+ " target=" + flowMoveTargetSummary(targetDbo) + " position=" + position);
			return new JSONObject().put("done", false);
		}
		if (flowAuthoringRoot(source) instanceof Flow flow) {
			return moveInFlow(flow, source, target, position);
		}
		position = normalizeMovePosition(position);
		if ("inside".equals(position)) {
			return moveNodeInside(source, target);
		}
		var sourceCollectionPath = parentCollectionPath(mutationPath(source));
		var targetCollectionPath = parentCollectionPath(mutationPath(target));
		if (sourceCollectionPath == null || targetCollectionPath == null) {
			return new JSONObject().put("done", false);
		}
		var sameCollection = sourceCollectionPath.equals(targetCollectionPath);
		var sourceIndex = collectionIndex(source);
		var targetIndex = collectionIndex(target);
		if (sameCollection && sourceIndex == targetIndex) {
			flowStudioInfo("Flow frontend DnD move no-op before mutation: source=" + flowMoveTargetSummary(source)
					+ " target=" + flowMoveTargetSummary(target) + " sourceIndex=" + sourceIndex
					+ " targetIndex=" + targetIndex);
			return new JSONObject().put("done", false);
		}
		var insertBefore = "before".equals(position);
		var insertIndex = targetIndex + (insertBefore ? 0 : 1);
		if (sameCollection && sourceIndex < targetIndex) {
			insertIndex--;
		}
		flowStudioInfo("Flow frontend DnD move request: source=" + flowMoveTargetSummary(source)
				+ " target=" + flowMoveTargetSummary(target) + " position=" + position
				+ " sourceIndex=" + sourceIndex + " targetIndex=" + targetIndex
				+ " targetCollectionPath=" + targetCollectionPath + " insertIndex=" + insertIndex);
		return moveNodeToCollectionIndex(source, targetCollectionPath, insertIndex);
	}

	private static JSONObject moveInFlow(Flow flow, FlowVirtualObject source, DatabaseObject target, String position)
			throws Exception {
		return transfer(flow, target, new JSONObject().put("move", true).put("sourcePath", source.getVirtualPath())
				.put("position", position), new FlowEngineBridge());
	}

	/** Pastes what was cut: it moves inside its source, and is copied to another one before it leaves its own. */
	public static JSONObject pasteCut(FlowVirtualObject source, DatabaseObject target, String position) throws Exception {
		var root = flowAuthoringRoot(source);
		if (root instanceof Flow flow && flow == flowAuthoringRoot(target)) {
			return moveInFlow(flow, source, target, "inside".equals(position) ? position : "auto");
		}
		if (canMoveNode(source, target)) {
			return moveNode(source, target, canMoveNode(source, target, "inside") ? "inside" : "after");
		}
		var pasted = pasteVirtualClipboard(target, virtualClipboard(source).toString(), position);
		if (pasted.optBoolean("done", false)) {
			var removed = removeNode(source);
			if (!removed.optBoolean("done", false)) {
				pasted.put("error", removed.opt("error"));
			}
		}
		return pasted;
	}

	/** Where the provider puts another object next to this one, the default place first. */
	public static JSONArray positions(DatabaseObject dbo) {
		var info = dbo instanceof FlowVirtualObject object ? object.getVirtualInfoObject() : null;
		var positions = info == null ? null : info.optJSONArray("positions");
		return positions == null ? new JSONArray() : positions;
	}

	public static boolean canMoveNode(DatabaseObject sourceDbo, DatabaseObject targetDbo) {
		return canMoveNode(sourceDbo, targetDbo, "before")
				|| canMoveNode(sourceDbo, targetDbo, "after")
				|| canMoveNode(sourceDbo, targetDbo, "inside");
	}

	public static boolean canMoveNode(DatabaseObject sourceDbo, DatabaseObject targetDbo, String position) {
		if (!(sourceDbo instanceof FlowVirtualObject source) || !(targetDbo instanceof FlowVirtualObject target)
				|| !compatibleMoveKinds(source, target) || flowAuthoringRoot(source) != flowAuthoringRoot(target)) {
			return false;
		}
		position = normalizeMovePosition(position);
		if ("inside".equals(position)) {
			return canMoveNodeInside(source, target);
		}
		var sourcePath = mutationPath(source);
		var targetPath = mutationPath(target);
		var sourceCollectionPath = parentCollectionPath(mutationPath(source));
		var targetCollectionPath = parentCollectionPath(mutationPath(target));
		if (sourceCollectionPath == null || targetCollectionPath == null
				|| targetCollectionPath.equals(sourcePath) || targetCollectionPath.startsWith(sourcePath + ".")) {
			return false;
		}
		if ("node".equals(source.getVirtualKind()) && !isSourceBackedTarget(source) && !isSourceBackedTarget(target)) {
			return true;
		}
		return isSourceBackedTarget(source)
				&& isSourceBackedTarget(target)
				&& sourcePath(source).equals(sourcePath(target));
	}

	private static String normalizeMovePosition(String position) {
		return position == null || position.isBlank() ? "inside" : position;
	}

	private static boolean canMoveNodeInside(FlowVirtualObject source, FlowVirtualObject target) {
		var sourcePath = mutationPath(source);
		var sourceCollectionPath = parentCollectionPath(sourcePath);
		var targetCollectionPath = moveInsideCollectionPath(target);
		if (sourcePath.isBlank() || sourceCollectionPath == null || targetCollectionPath == null || source == target
				|| targetCollectionPath.equals(sourcePath) || targetCollectionPath.startsWith(sourcePath + ".")) {
			return false;
		}
		if ("node".equals(source.getVirtualKind()) && !isSourceBackedTarget(source) && !isSourceBackedTarget(target)) {
			return true;
		}
		return isSourceBackedTarget(source)
				&& isSourceBackedTarget(target)
				&& sourcePath(source).equals(sourcePath(target));
	}

	private static JSONObject moveNodeInside(FlowVirtualObject source, FlowVirtualObject target) throws Exception {
		var root = flowAuthoringRoot(source);
		var sourcePath = mutationPath(source);
		var targetPath = moveInsideCollectionPath(target);
		if (root == null || sourcePath.isBlank() || targetPath == null || targetPath.isBlank()) {
			return new JSONObject().put("done", false);
		}

		var selectionSourcePath = sourcePath(source);
		var selectionId = flowVirtualObjectId(source);
		var projectionRoot = frontendProjectionRoot(source, selectionSourcePath);
		var mutation = new JSONObject()
				.put("op", "move")
				.put("from", sourcePath)
				.put("fromId", flowVirtualObjectId(source))
				.put("path", targetPath);
		flowStudioInfo("Flow frontend DnD move inside mutation: source=" + flowMoveTargetSummary(source)
				+ " target=" + flowMoveTargetSummary(target)
				+ " sourcePath=" + sourcePath + " targetPath=" + targetPath
				+ " mutation=" + mutation);
		var response = applyMutation(root, source, mutation);
		var done = response.optBoolean("ok", false) && sourceMutationChanged(response);
		flowStudioInfo("Flow frontend DnD move inside response: done=" + done
				+ " ok=" + response.optBoolean("ok", false)
				+ " changed=" + response.opt("changed")
				+ " debug=" + response.opt("debug")
				+ " error=" + response.opt("error"));
		return withProjectedSelection(withProjectionMetadata(new JSONObject()
				.put("done", done)
				.put("id", done ? root.getFullQName() : "")
				.put("selectionSourcePath", done ? selectionSourcePath : "")
				.put("selectionId", done ? selectionId : "")
				.put("error", done ? JSONObject.NULL : response.has("error") ? response.opt("error")
						: "Flow node move did not change the source."), response), projectionRoot);
	}

	private static String moveInsideCollectionPath(FlowVirtualObject target) {
		var path = mutationPath(target);
		if (path.isBlank()) {
			return null;
		}
		var root = flowAuthoringRoot(target);
		if (!(root instanceof Flow) && !sourceFlag(target, "sourceWritable")) {
			return null;
		}
		var kind = target.getVirtualKind();
		if ("blockImplementation".equals(kind) || "folder".equals(kind) || "slot".equals(kind)
				|| "frontendStructure".equals(kind) || "frontendSlot".equals(kind)
				|| "frontendEvents".equals(kind) || "frontendActionVariables".equals(kind)
				|| "frontendColumns".equals(kind) || "frontendDataBindings".equals(kind)) {
			return path;
		}
		var firstSlot = firstSourceSlotMutationPath(target);
		return firstSlot.isBlank() ? null : firstSlot;
	}

	private static String firstSourceSlotMutationPath(FlowVirtualObject target) {
		var info = target.getVirtualInfoObject();
		var path = firstSourceSlotMutationPath(info);
		if (!path.isBlank()) {
			return path;
		}
		return firstSourceSlotMutationPath(target.getDefinitionObject());
	}

	private static String firstSourceSlotMutationPath(JSONObject object) {
		if (object == null) {
			return "";
		}
		var slots = object.optJSONObject("slots");
		if (slots == null || slots.length() == 0) {
			return "";
		}
		for (var keys = slots.keys(); keys.hasNext();) {
			var slot = slots.optJSONObject(String.valueOf(keys.next()));
			var path = firstNonBlank(slot, "sourceMutationPath");
			if (!path.isBlank() && slot.optBoolean("sourceWritable", true)) {
				return path;
			}
		}
		return "";
	}

	private static boolean compatibleMoveKinds(FlowVirtualObject source, FlowVirtualObject target) {
		if (source.getVirtualKind().equals(target.getVirtualKind())) {
			return true;
		}
		if ("node".equals(source.getVirtualKind()) && ("slot".equals(target.getVirtualKind())
				|| "blockImplementation".equals(target.getVirtualKind()) || "folder".equals(target.getVirtualKind()))) {
			return true;
		}
		return isFrontendVirtualKind(source.getVirtualKind()) && isFrontendVirtualKind(target.getVirtualKind());
	}

	private static boolean isFrontendVirtualKind(String kind) {
		return kind != null && kind.startsWith("frontend");
	}

	private static boolean sameVirtualParent(FlowVirtualObject source, FlowVirtualObject target) {
		var sourceParent = source.getParent();
		var targetParent = target.getParent();
		if (sourceParent == targetParent) {
			return true;
		}
		if (!(sourceParent instanceof FlowVirtualObject sourceFvo)
				|| !(targetParent instanceof FlowVirtualObject targetFvo)
				|| !sourceFvo.getVirtualKind().equals(targetFvo.getVirtualKind())
				|| !sourceFvo.getVirtualPath().equals(targetFvo.getVirtualPath())) {
			return false;
		}
		var sourceParentPath = sourcePath(sourceFvo);
		var targetParentPath = sourcePath(targetFvo);
		return sourceParentPath.isBlank()
				? targetParentPath.isBlank()
				: sourceParentPath.equals(targetParentPath);
	}

	private static JSONObject moveNodeToIndex(FlowVirtualObject fvo, int targetIndex) throws Exception {
		var root = flowAuthoringRoot(fvo);
		var path = mutationPath(fvo);
		var collectionPath = parentCollectionPath(path);
		if (root == null || collectionPath == null) {
			return new JSONObject().put("done", false);
		}
		var parent = fvo.getParent();
		var siblingCount = parent == null ? 0 : parent.getDatabaseObjectChildren().size();
		var currentIndex = collectionIndex(fvo);
		targetIndex = Math.max(0, Math.min(siblingCount - 1, targetIndex));
		if (targetIndex == currentIndex) {
			flowStudioInfo("Flow frontend DnD move no-op after clamp: source=" + flowMoveTargetSummary(fvo)
					+ " currentIndex=" + currentIndex + " targetIndex=" + targetIndex
					+ " siblingCount=" + siblingCount);
			return new JSONObject().put("done", false);
		}

		return moveNodeToCollectionIndex(fvo, collectionPath, targetIndex);
	}

	private static JSONObject moveNodeToCollectionIndex(FlowVirtualObject fvo, String collectionPath, int targetIndex) throws Exception {
		var root = flowAuthoringRoot(fvo);
		var path = mutationPath(fvo);
		if (root == null || path.isBlank() || collectionPath == null || collectionPath.isBlank()) {
			return new JSONObject().put("done", false);
		}
		targetIndex = Math.max(0, targetIndex);
		var selectionSourcePath = sourcePath(fvo);
		var selectionId = flowVirtualObjectId(fvo);
		var selectionMutationPath = collectionPath + "[" + targetIndex + "]";
		var projectionRoot = frontendProjectionRoot(fvo, selectionSourcePath);
		var mutation = new JSONObject()
				.put("op", "move")
				.put("from", path)
				.put("fromId", flowVirtualObjectId(fvo))
				.put("path", collectionPath)
				.put("index", targetIndex);
		flowStudioInfo("Flow frontend DnD move mutation: source=" + flowMoveTargetSummary(fvo)
				+ " sourcePath=" + sourcePath(fvo) + " mutation=" + mutation);
		performanceProfileMark("move.prepareMutation");
		var response = applyMutation(root, fvo, mutation);
		performanceProfileMark("move.applyMutation");
		var done = response.optBoolean("ok", false) && sourceMutationChanged(response);
		flowStudioInfo("Flow frontend DnD move response: done=" + done
				+ " ok=" + response.optBoolean("ok", false)
				+ " changed=" + response.opt("changed")
				+ " debug=" + response.opt("debug")
				+ " error=" + response.opt("error"));
		return withProjectedSelection(withProjectionMetadata(new JSONObject()
				.put("done", done)
				.put("id", done ? root.getFullQName() : "")
				.put("selectionSourcePath", done ? selectionSourcePath : "")
				.put("selectionMutationPath", done ? selectionMutationPath : "")
				.put("selectionId", done ? selectionId : "")
				.put("error", done ? JSONObject.NULL : response.has("error") ? response.opt("error")
						: "Flow node move did not change the source."), response), projectionRoot);
	}

	private static String flowVirtualObjectId(FlowVirtualObject fvo) {
		if (fvo == null) {
			return "";
		}
		var definition = fvo.getDefinitionObject();
		if (definition != null) {
			var id = definition.optString("id", "");
			if (!id.isBlank()) {
				return id;
			}
		}
		return fvo.getName();
	}

	private static String flowMoveTargetSummary(DatabaseObject dbo) {
		if (!(dbo instanceof FlowVirtualObject fvo)) {
			return dbo == null ? "null" : dbo.getClass().getSimpleName() + ":" + dbo.getName();
		}
		return "{summary=" + fvo.getSummary()
				+ ", kind=" + fvo.getVirtualKind()
				+ ", type=" + fvo.getVirtualType()
				+ ", path=" + fvo.getVirtualPath()
				+ ", sourcePath=" + sourcePath(fvo)
				+ ", mutationPath=" + mutationPath(fvo) + "}";
	}

	private static JSONObject paletteItem(JSONObject block) throws Exception {
		var blockId = firstNonBlank(block, "blockId", "name");
		var name = firstNonBlank(block, "localName", "name");
		var shortDescription = firstNonBlank(block, "shortDescription", "description");
		var longDescription = firstNonBlank(block, "longDescription");
		// The public descriptor exposes the block contract under "properties"; "props" is
		// the legacy spelling still produced by older providers.
		var declaredProperties = block.optJSONObject("properties");
		var propertiesDescription = propertiesDescription(declaredProperties != null ? declaredProperties : block.optJSONObject("props"));
		if (propertiesDescription.isBlank()) {
			var keys = new java.util.ArrayList<String>();
			for (var it = block.keys(); it.hasNext();) {
				keys.add(String.valueOf(it.next()));
			}
			Engine.logBeans.info("Flow palette item without property documentation: " + blockId + " keys=" + keys);
		}
		var rawDescription = shortDescription;
		if (!longDescription.isBlank()) {
			rawDescription += "|" + longDescription;
		}
		var item = new JSONObject()
				.put("type", FLOW_BLOCK_TYPE)
				.put("id", FLOW_BLOCK_ID_PREFIX + blockId)
				.put("name", name)
				.put("classname", blockId)
				.put("block", blockId)
				.put("description", rawDescription)
				.put("shortDescriptionHtml", html(shortDescription))
				.put("shortDescriptionText", shortDescription)
				.put("longDescriptionHtml", html(longDescription))
				.put("longDescriptionText", longDescription)
				.put("propertiesDescriptionHtml", propertiesDescription)
				.put("icon", studioIcon(block))
				.put("tooltip", blockId)
				.put("builtin", "core".equals(block.optString("origin", "")))
				.put("additional", "project".equals(block.optString("origin", "")));
		var iconify = firstNonBlank(block, "iconify");
		if (!iconify.isBlank()) {
			item.put("iconify", iconify);
		}
		return item;
	}

	private static JSONObject blockDefinitionCategory(DatabaseObject targetDbo) throws Exception {
		return new JSONObject()
				.put("type", "Category")
				.put("name", "Flow block definitions")
				.put("items", new JSONArray()
						.put(blockDefinitionPaletteItem(targetDbo, "flow", "Flow block",
								"Composite block implemented with Flow nodes.", FLOW_ICON, "mdi:source-branch"))
						.put(blockDefinitionPaletteItem(targetDbo, "rhino", "JavaScript block",
								"Native block implemented with JavaScript on the Rhino runtime.", FLOW_SCRIPT_ICON, "mdi:language-javascript")));
	}

	private static JSONObject blockDefinitionPaletteItem(DatabaseObject targetDbo, String runtime, String name, String description, String iconPath, String iconify) throws Exception {
		var icon = cachedIconPath(targetDbo, iconify, iconPath);
		return new JSONObject()
				.put("type", FLOW_BLOCK_DEFINITION_TYPE)
				.put("id", FLOW_BLOCK_DEFINITION_ID_PREFIX + runtime)
				.put("name", name)
				.put("classname", name)
				.put("runtime", runtime)
				.put("description", description)
				.put("shortDescriptionHtml", html(description))
				.put("shortDescriptionText", description)
				.put("longDescriptionHtml", "")
				.put("longDescriptionText", "")
				.put("propertiesDescriptionHtml", "")
				.put("icon", icon)
				.put("iconFile32", icon)
				.put("iconify", iconify)
				.put("builtin", false)
				.put("additional", true);
	}

	private static JSONObject typeDefinitionCategory(DatabaseObject targetDbo) throws Exception {
		var icon = cachedIconPath(targetDbo, "mdi:form-textbox", FLOW_VIRTUAL_ICON);
		return new JSONObject()
				.put("type", "Category")
				.put("name", "Flow type definitions")
				.put("items", new JSONArray()
						.put(new JSONObject()
								.put("type", FLOW_TYPE_DEFINITION_TYPE)
								.put("id", FLOW_TYPE_DEFINITION_ID)
								.put("name", "Property type")
								.put("classname", "Property type")
								.put("description", "Project-local property type with an optional web editor.")
								.put("shortDescriptionHtml", html("Project-local property type with an optional web editor."))
								.put("shortDescriptionText", "Project-local property type with an optional web editor.")
								.put("longDescriptionHtml", "")
								.put("longDescriptionText", "")
								.put("propertiesDescriptionHtml", "")
								.put("icon", icon)
								.put("iconFile32", icon)
								.put("iconify", "mdi:form-textbox")
								.put("builtin", false)
								.put("additional", true)));
	}

	private static JSONObject propertyDefinitionCategory(DatabaseObject targetDbo) throws Exception {
		var icon = cachedIconPath(targetDbo, "mdi:form-textbox", FLOW_VIRTUAL_ICON);
		return new JSONObject()
				.put("type", "Category")
				.put("name", "Flow block properties")
				.put("items", new JSONArray()
						.put(new JSONObject()
								.put("type", FLOW_PROPERTY_DEFINITION_TYPE)
								.put("id", FLOW_PROPERTY_DEFINITION_ID)
								.put("name", "Block property")
								.put("classname", "Block property")
								.put("description", "Property exposed as block input.")
								.put("shortDescriptionHtml", html("Property exposed as block input."))
								.put("shortDescriptionText", "Property exposed as block input.")
								.put("longDescriptionHtml", "")
								.put("longDescriptionText", "")
								.put("propertiesDescriptionHtml", "")
								.put("icon", icon)
								.put("iconFile32", icon)
								.put("iconify", "mdi:form-textbox")
								.put("builtin", false)
								.put("additional", true)));
	}

	private static JSONObject helperDefinitionCategory(DatabaseObject targetDbo) throws Exception {
		var icon = cachedIconPath(targetDbo, "mdi:function-variant", FLOW_VIRTUAL_ICON);
		return new JSONObject()
				.put("type", "Category")
				.put("name", "Flow helper definitions")
				.put("items", new JSONArray()
						.put(new JSONObject()
								.put("type", FLOW_HELPER_DEFINITION_TYPE)
								.put("id", FLOW_HELPER_DEFINITION_ID)
								.put("name", "Helper function")
								.put("classname", "Helper function")
								.put("description", "Flow-local helper callable from this Flow.")
								.put("shortDescriptionHtml", html("Flow-local helper callable from this Flow."))
								.put("shortDescriptionText", "Flow-local helper callable from this Flow.")
								.put("longDescriptionHtml", "")
								.put("longDescriptionText", "")
								.put("propertiesDescriptionHtml", "")
								.put("icon", icon)
								.put("iconFile32", icon)
								.put("iconify", "mdi:function-variant")
								.put("builtin", false)
								.put("additional", true)));
	}

	private static String cachedIconPath(DatabaseObject targetDbo, String iconify, String fallback) {
		if (!isIconifyIcon(iconify)) {
			return fallback;
		}
		var root = flowAuthoringRoot(targetDbo);
		var engineQName = effectiveEngineQName(root);
		var dot = engineQName.indexOf('.');
		var projectName = dot == -1 ? engineQName : engineQName.substring(0, dot);
		var colon = iconify.indexOf(':');
		var provider = iconify.substring(0, colon);
		var name = iconify.substring(colon + 1);
		try {
			var project = Engine.theApp.databaseObjectsManager.getOriginalProjectByName(projectName, false);
			var base = new File(project.getDirPath(), FlowSourceLayout.current().path("icons/iconify/" + provider + "/" + name));
			for (var suffix : new String[] { "_32x32.png", "_16x16.png", ".png" }) {
				var file = new File(base.getAbsolutePath() + suffix);
				if (file.isFile()) {
					return file.getAbsolutePath();
				}
			}
		} catch (Exception e) {
		}
		return fallback;
	}

	private static String studioIcon(JSONObject object) {
		var iconFile = firstNonBlank(object, "iconFile32", "iconFile16", "iconFile");
		if (!iconFile.isBlank()) {
			return iconFile;
		}
		var icon = firstNonBlank(object, "icon");
		return icon.isBlank() || isIconifyIcon(icon) ? FLOW_ICON : icon;
	}

	private static boolean isIconifyIcon(String icon) {
		return icon != null && icon.matches("[A-Za-z][A-Za-z0-9_-]*:[A-Za-z0-9_.-]+");
	}

	private static String firstNonBlank(JSONObject object, String... keys) {
		if (object == null) {
			return "";
		}
		for (var key : keys) {
			var value = object.optString(key, "");
			if (!value.isBlank()) {
				return value;
			}
		}
		return "";
	}

	private static String documentedPropertiesHtml(JSONArray documentedProperties) {
		if (documentedProperties == null || documentedProperties.length() == 0) {
			return "";
		}
		var list = new StringBuilder();
		for (int i = 0; i < documentedProperties.length(); i++) {
			var property = documentedProperties.optJSONObject(i);
			if (property == null) {
				continue;
			}
			var label = firstNonBlank(property, "label", "name");
			var description = firstNonBlank(property, "description");
			list.append("<li><i>").append(html(label)).append("</i></br>")
					.append(html(description.isBlank() ? "Flow property \"" + label + "\"." : description)).append("</li>");
		}
		return list.length() == 0 ? "" : "<ul>" + list + "</ul>";
	}

	private static String propertiesDescription(JSONObject props) {
		if (props == null || props.length() == 0) {
			return "";
		}
		var list = new StringBuilder();
		for (var keys = props.keys(); keys.hasNext();) {
			var key = String.valueOf(keys.next());
			var property = props.optJSONObject(key);
			if (property == null || property.optBoolean("hidden", false)) {
				continue;
			}
			var label = firstNonBlank(property, "label");
			if (label.isBlank()) {
				label = key;
			}
			var description = firstNonBlank(property, "shortDescription", "description", "longDescription");
			if (description.isBlank()) {
				description = "Flow property \"" + key + "\".";
			}
			list.append("<li><i>")
					.append(html(label))
					.append("</i></br>")
					.append(html(description))
					.append("</li>");
		}
		return list.length() == 0 ? "" : "<ul>" + list + "</ul>";
	}

	// Used only in HTML text content (never inside attributes): escape the markup
	// characters and keep every other character (accents included) as is, in UTF-8.
	static String html(String text) {
		if (text == null || text.isEmpty()) {
			return "";
		}
		var out = new StringBuilder(text.length() + 16);
		for (int i = 0; i < text.length(); i++) {
			var c = text.charAt(i);
			switch (c) {
			case '<' -> out.append("&lt;");
			case '>' -> out.append("&gt;");
			case '&' -> out.append("&amp;");
			case '"' -> out.append("&quot;");
			case '\'' -> out.append("&#39;");
			default -> out.append(c);
			}
		}
		return out.toString();
	}

	private static void addDefaultProperties(DatabaseObject root, String blockName, JSONObject node) throws Exception {
		var block = blockDescriptor(root, blockName);
		if (block == null) {
			return;
		}
		copyDefaults(block.optJSONObject("defaults"), node);
		var props = block.optJSONObject("props");
		if (props == null) {
			return;
		}
		for (var keys = props.keys(); keys.hasNext();) {
			var key = String.valueOf(keys.next());
			var descriptor = props.optJSONObject(key);
			if (descriptor != null && descriptor.has("default") && !node.has(key)) {
				node.put(key, descriptor.opt("default"));
			}
		}
	}

	private static void copyDefaults(JSONObject defaults, JSONObject node) throws Exception {
		if (defaults == null) {
			return;
		}
		for (var keys = defaults.keys(); keys.hasNext();) {
			var key = String.valueOf(keys.next());
			if (!node.has(key)) {
				node.put(key, defaults.opt(key));
			}
		}
	}

	private static DatabaseObject flowAuthoringRoot(DatabaseObject dbo) {
		var current = dbo;
		while (current != null) {
			if (current instanceof Flow || current instanceof FlowEngine) {
				return current;
			}
			try {
				current = current.getParent();
			} catch (Exception e) {
				return null;
			}
		}
		return null;
	}

	private static boolean isWritablePaletteTarget(DatabaseObject targetDbo) {
		if (targetDbo instanceof Flow) {
			return true;
		}
		if (targetDbo instanceof FlowVirtualObject fvo) {
			var kind = fvo.getVirtualKind();
			if (isSourceBackedTarget(fvo)) {
				return "blockImplementation".equals(kind)
						|| "fragmentImplementation".equals(kind)
						|| "folder".equals(kind)
						|| "slot".equals(kind)
						|| "node".equals(kind);
			}
			if ("folder".equals(kind)) {
				return "flow".equals(fvo.getVirtualType());
			}
			return "slot".equals(kind) || "node".equals(kind);
		}
		return false;
	}

	private static boolean isFrontendPaletteTarget(DatabaseObject targetDbo) {
		var root = flowAuthoringRoot(targetDbo);
		if (!(root instanceof FlowEngine)) {
			return false;
		}
		if (targetDbo instanceof FlowEngine) {
			return true;
		}
		if (targetDbo instanceof FlowVirtualObject fvo) {
			var path = fvo.getVirtualPath();
			return "frontends".equals(path) || path.startsWith("frontends.");
		}
		return false;
	}

	private static boolean isConfigPaletteTarget(DatabaseObject targetDbo) {
		if (!(flowAuthoringRoot(targetDbo) instanceof FlowEngine)) {
			return false;
		}
		return targetDbo instanceof FlowVirtualObject fvo && "config".equals(fvo.getVirtualType())
				&& ("scope".equals(fvo.getVirtualKind()) || "object".equals(fvo.getVirtualKind()));
	}

	private static String frontendBuilderName(DatabaseObject targetDbo) {
		if (targetDbo instanceof FlowVirtualObject fvo) {
			var path = fvo.getVirtualPath();
			var parts = path.split("\\.");
			if (parts.length >= 2 && "frontends".equals(parts[0]) && !parts[1].isBlank()) {
				return parts[1];
			}
			var info = fvo.getVirtualInfoObject();
			if (info != null) {
				var builder = info.optString("frontendBuilder", "");
				if (!builder.isBlank()) {
					return builder;
				}
			}
		}
		return "svelte";
	}

	private static boolean isBlockDefinitionPaletteTarget(DatabaseObject targetDbo) {
		var root = flowAuthoringRoot(targetDbo);
		if (!(root instanceof FlowEngine flowEngine)) {
			return false;
		}
		if (targetDbo instanceof FlowEngine) {
			return true;
		}
		if (targetDbo instanceof FlowVirtualObject fvo) {
			var path = fvo.getVirtualPath();
			var projectName = flowEngine.getProject() == null ? "" : flowEngine.getProject().getName();
			var projectProviderPath = projectName.isBlank() ? "" : "catalog.blocks." + projectName;
			if ("catalog".equals(path)
					|| "catalog.blocks".equals(path)
					|| "catalog.blocks.project".equals(path)
					|| (!projectProviderPath.isBlank() && projectProviderPath.equals(path))) {
				return true;
			}
			return !projectProviderPath.isBlank()
					&& path.startsWith(projectProviderPath + ".")
					&& "folder".equals(fvo.getVirtualKind())
					&& "namespace".equals(fvo.getVirtualType());
		}
		return false;
	}

	private static boolean isTypeDefinitionPaletteTarget(DatabaseObject targetDbo) {
		var root = flowAuthoringRoot(targetDbo);
		if (!(root instanceof FlowEngine)) {
			return false;
		}
		if (targetDbo instanceof FlowEngine) {
			return true;
		}
		if (targetDbo instanceof FlowVirtualObject fvo) {
			var path = fvo.getVirtualPath();
			return "catalog".equals(path) || "catalog.types".equals(path);
		}
		return false;
	}

	private static boolean isPropertyDefinitionPaletteTarget(DatabaseObject targetDbo) {
		return propertyDefinitionTarget(targetDbo) != null;
	}

	private static boolean isHelperDefinitionPaletteTarget(DatabaseObject targetDbo) {
		return helperDefinitionTarget(targetDbo) != null;
	}

	private static FlowVirtualObject propertyDefinitionTarget(DatabaseObject targetDbo) {
		if (!(flowAuthoringRoot(targetDbo) instanceof FlowEngine)) {
			return null;
		}
		if (targetDbo instanceof FlowVirtualObject fvo) {
			if ("blockProperty".equals(fvo.getVirtualKind())) {
				var parent = fvo.getParent();
				return parent instanceof FlowVirtualObject parentFvo ? propertyDefinitionTarget(parentFvo) : null;
			}
			if ("folder".equals(fvo.getVirtualKind()) && "blockProperties".equals(fvo.getVirtualType()) && isSourceBackedTarget(fvo)) {
				return fvo;
			}
		}
		return null;
	}

	private static DatabaseObject helperDefinitionTarget(DatabaseObject targetDbo) {
		var root = flowAuthoringRoot(targetDbo);
		if (!(root instanceof Flow)) {
			return null;
		}
		if (targetDbo instanceof Flow) {
			return targetDbo;
		}
		if (targetDbo instanceof FlowVirtualObject fvo) {
			if ("helper".equals(fvo.getVirtualKind())) {
				var parent = fvo.getParent();
				return parent instanceof FlowVirtualObject parentFvo ? helperDefinitionTarget(parentFvo) : null;
			}
			if ("folder".equals(fvo.getVirtualKind()) && "helpers".equals(fvo.getVirtualType())) {
				return fvo;
			}
		}
		return null;
	}

	private static String effectiveEngineQName(DatabaseObject root) {
		if (root instanceof FlowEngine flowEngine) {
			var engineQName = flowEngine.getEngineQName();
			return engineQName == null || engineQName.isBlank() ? FlowEngineBridge.DEFAULT_ENGINE_QNAME : engineQName;
		}
		if (root != null && root.getProject() != null && root.getProject().getFlowEngine() != null) {
			var engineQName = root.getProject().getFlowEngine().getEngineQName();
			return engineQName == null || engineQName.isBlank() ? FlowEngineBridge.DEFAULT_ENGINE_QNAME : engineQName;
		}
		return FlowEngineBridge.DEFAULT_ENGINE_QNAME;
	}

	private static JSONObject insertionFor(DatabaseObject root, DatabaseObject targetDbo, String position, String blockName, JSONObject node) throws Exception {
		position = position == null || position.isBlank() ? "inside" : position;
		if (targetDbo instanceof Flow) {
			return mutationForArray("nodes", position.equals("first") ? 0 : -1, node);
		}
		if (!(targetDbo instanceof FlowVirtualObject fvo)) {
			return null;
		}

		var path = mutationPath(fvo);
		if (path.isBlank() || !isSourceBackedTarget(fvo) && path.startsWith("catalog")) {
			return null;
		}
		if ("inside".equals(position)) {
			if ("blockImplementation".equals(fvo.getVirtualKind()) || "folder".equals(fvo.getVirtualKind()) || "slot".equals(fvo.getVirtualKind())) {
				return mutationForArray(path, -1, node);
			}
			if ("node".equals(fvo.getVirtualKind())) {
				return mutationForNodeSlot(root, fvo, blockName, node);
			}
			return null;
		}
		var arrayPath = parentArrayPath(path);
		if (arrayPath == null) {
			return null;
		}
		var index = switch (position) {
		case "first" -> 0;
		case "before" -> arrayIndex(path);
		default -> arrayIndex(path) + 1;
		};
		return mutationForArray(arrayPath, index, node);
	}

	private static JSONObject mutationForNodeSlot(DatabaseObject root, FlowVirtualObject fvo, String blockName, JSONObject node) throws Exception {
		var slot = firstSlotName(root, fvo.getVirtualType());
		if (slot == null || slot.isBlank()) {
			return null;
		}
		var slotPath = mutationPath(fvo) + "." + slot;
		var definition = fvo.getDefinitionObject();
		var current = definition == null ? null : definition.optJSONArray(slot);
		if (current == null) {
			return new JSONObject()
					.put("op", "replace")
					.put("path", slotPath)
					.put("value", new JSONArray().put(node));
		}
		return mutationForArray(slotPath, -1, node);
	}

	private static String firstSlotName(DatabaseObject root, String blockName) throws Exception {
		var block = blockDescriptor(root, blockName);
		if (block != null) {
			var slots = block.optJSONArray("slots");
			if (slots == null) {
				slots = block.optJSONArray("children");
			}
			if (slots != null && slots.length() > 0) {
				var slot = slots.opt(0);
				if (slot instanceof JSONObject json) {
					return json.optString("name", "nodes");
				}
				return String.valueOf(slot);
			}
		}
		return null;
	}

	private static JSONObject blockDescriptor(DatabaseObject root, String blockName) throws Exception {
		var blocks = catalog(root).optJSONArray("blocks");
		if (blocks != null) {
			for (int i = 0; i < blocks.length(); i++) {
				var block = blocks.optJSONObject(i);
				if (block != null && blockName.equals(firstNonBlank(block, "blockId", "name"))) {
					return block;
				}
			}
		}
		return null;
	}

	/**
	 * The blocks a FlowScript of the project of an object calls, for its code editor: what the catalog the palette
	 * and its documentation are made from says of each block.
	 * @param dbo a Flow, or an object of the FlowEngine of its project
	 */
	public static JSONArray scriptBlocks(DatabaseObject dbo) throws Exception {
		var root = flowAuthoringRoot(dbo);
		if (root == null) {
			return new JSONArray();
		}
		// the catalog of the project is the one of each of its Flows, without the helpers of that Flow
		var flowEngine = root.getProject() == null ? null : root.getProject().getFlowEngine();
		return scriptBlocks(catalog(flowEngine != null ? flowEngine : root).optJSONArray("blocks"));
	}

	/**
	 * @param catalogBlocks the blocks of a catalog
	 * @return what the call of each block is written from: its "id", its "description" and "longDescription", its
	 *  "properties" that are not hidden, its "outputs" and its "slots", as the catalog describes them. The helpers
	 *  of a Flow are not listed: its source declares them.
	 */
	static JSONArray scriptBlocks(JSONArray catalogBlocks) throws JSONException {
		var blocks = new JSONArray();
		for (int i = 0; catalogBlocks != null && i < catalogBlocks.length(); i++) {
			var block = catalogBlocks.optJSONObject(i);
			var id = firstNonBlank(block, "blockId", "name");
			if (id.isBlank() || "helper".equals(block.optString("origin", ""))) {
				continue;
			}
			var scriptBlock = new JSONObject().put("id", id);
			for (var key : new String[] { "description", "longDescription" }) {
				var text = firstNonBlank(block, key);
				if (!text.isBlank()) {
					scriptBlock.put(key, text);
				}
			}
			// as for the palette: "props" is the legacy spelling of "properties"
			var declared = block.optJSONObject("properties") != null ? block.optJSONObject("properties") : block.optJSONObject("props");
			var properties = new JSONObject();
			if (declared != null) {
				for (var names = declared.keys(); names.hasNext();) {
					var name = String.valueOf(names.next());
					var property = declared.optJSONObject(name);
					if (property != null && !property.optBoolean("hidden", false)) {
						properties.put(name, property);
					}
				}
			}
			scriptBlock.put("properties", properties);
			if (block.optJSONObject("outputs") != null) {
				scriptBlock.put("outputs", block.optJSONObject("outputs"));
			}
			if (block.optJSONArray("slots") != null && block.optJSONArray("slots").length() > 0) {
				scriptBlock.put("slots", block.optJSONArray("slots"));
			}
			blocks.put(scriptBlock);
		}
		return blocks;
	}

	private static JSONObject catalog(DatabaseObject root) throws Exception {
		var key = paletteKey(root);
		var cached = catalogCache.get(key);
		if (cached != null) {
			return cached;
		}
		var catalog = root instanceof Flow flow
				? new FlowEngineBridge().catalog(flow, false, false)
				: new FlowEngineBridge().catalog((FlowEngine) root, false, false);
		catalogCache.put(key, catalog);
		return catalog;
	}

	// One routing rule for every Studio intention (menu, property, rename, DnD, delete).
	// The bridge routes by owner and by the projection flags the engine produced,
	// never by what a source contains:
	//   - an executable Flow owns its nodes: the mutation goes to that Flow's draft;
	//   - a FlowEngine object with a writable source goes to the source service;
	//   - any other FlowEngine object mutates the engine definition.
	public static JSONObject applyProjectedMutation(DatabaseObject root, DatabaseObject targetDbo, JSONObject mutation) throws Exception {
		return applyProjectedMutation(root, targetDbo, mutation, new FlowEngineBridge());
	}

	static JSONObject applyProjectedMutation(DatabaseObject root, DatabaseObject targetDbo, JSONObject mutation,
			FlowEngineBridge bridge) throws Exception {
		FlowVirtualObject projection = targetDbo instanceof FlowVirtualObject virtual ? virtual : null;
		while (projection != null && projection.getParent() instanceof FlowVirtualObject parent) {
			projection = parent;
		}
		if (root instanceof FlowEngine flowEngine) {
			// A provider may rename a resource (several files), rather than an AST
			// field in one text source. Java only routes the declared source target.
			if (mutation != null && "sources".equals(mutation.optString("target"))) {
				var response = bridge.authoringMutate(flowEngine, new JSONObject()
						.put("mutation", cleanFrontendMutation(mutation)).put("includeTree", false));
				if (isSuccessResponse(response) && sourceMutationChanged(response)) {
					response = refreshEngineProjection(flowEngine, projection, response,
							projection == null ? "" : projection.getVirtualPath(), "", bridge);
					// A source plan can change several documents. One sync with the
					// owner's complete working copy is sufficient, independent of kind.
					var changes = response.optJSONObject("sourceChanges");
					if (changes != null) {
						for (var keys = changes.keys(); keys.hasNext();) {
							var path = keys.next().toString();
							if (isFrontendSourcePath(path)) {
								afterSourceMutation(flowEngine, path, response.optBoolean("projected"));
								break;
							}
						}
					}
				}
				return completeProjectedMutation(root, targetDbo, projection, mutation, response);
			}
			var overrideSourcePath = mutation == null ? "" : mutation.optString("__sourcePath", "");
			if (!overrideSourcePath.isBlank()) {
				return completeProjectedMutation(root, targetDbo, projection, mutation,
						applyProjectedSourceMutation(flowEngine, targetDbo, overrideSourcePath, mutation, bridge));
			}
			if (targetDbo instanceof FlowVirtualObject fvo) {
				var sourcePath = sourcePath(fvo);
				if (!sourcePath.isBlank() && sourceFlag(fvo, "sourceWritable")) {
					return completeProjectedMutation(root, targetDbo, projection, mutation,
							applyProjectedSourceMutation(flowEngine, targetDbo, sourcePath, mutation, bridge));
				}
			}
		}
		var response = applyOwnerMutation(root, mutation, true,
				projection == null ? "" : projection.getVirtualPath(), bridge);
		if (isSuccessResponse(response) && sourceMutationChanged(response)) clearCatalogCache(root, false);
		return completeProjectedMutation(root, targetDbo, projection, mutation, response);
	}

	/** One host result for menus, rename and authoring, using the returned projection only. */
	private static JSONObject completeProjectedMutation(DatabaseObject owner, DatabaseObject target,
			FlowVirtualObject previousRoot, JSONObject mutation, JSONObject response) throws Exception {
		var done = isSuccessResponse(response);
		response.put("done", done);
		if (!done || previousRoot == null) return response;
		var rootPath = response.optString("projectedRootPath", previousRoot.getVirtualPath());
		var projected = response.optJSONObject("projectedTree");
		if (projected == null) projected = findTreeNode(response, rootPath);
		if (projected == null) return response;
		var projection = new FlowVirtualObject();
		DatabaseObject projectionParent = owner;
		// A returned projection can start below the owner (for example a page
		// below several folders). Keep that ancestor chain when building QNames.
		for (var ancestor = target; ancestor instanceof FlowVirtualObject virtual; ancestor = ancestor.getParent()) {
			if (rootPath.equals(virtual.getVirtualPath())) {
				projectionParent = ancestor.getParent();
				break;
			}
		}
		projection.setVirtualPath(rootPath);
		if (!projection.replaceProjectedTree(projected)) return response;
		// Attach only after materializing: this is a snapshot of an existing
		// child, not a new DBO whose name should be made unique among siblings.
		projection.setParent(projectionParent);
		response.put("projected", true).put("projectedRootPath", rootPath)
				.put("projectedSourcePath", response.optString("projectedSourcePath", previousRoot.getSourcePath()))
				.put("projectedTree", projected);
		if (response.optString("selectionMutationPath").isBlank() && mutation != null) {
			response.put("selectionMutationPath", mutation.optString("selectionMutationPath", ""));
		}
		if (response.optString("selectionVirtualPath").isBlank()
				&& response.optString("selectionSourcePath").isBlank()
				&& response.optString("selectionMutationPath").isBlank()
				&& response.optString("selectionId").isBlank() && mutation != null
				&& "move".equals(mutation.optString("op")) && !mutation.optString("fromId").isBlank()) {
			// a moved node keeps its identity, not its paths: its former paths now address another node
			response.put("selectionId", mutation.optString("fromId"));
		} else if (response.optString("selectionVirtualPath").isBlank()
				&& response.optString("selectionSourcePath").isBlank()
				&& response.optString("selectionMutationPath").isBlank()
				&& response.optString("selectionId").isBlank() && target instanceof FlowVirtualObject virtual) {
			response.put("selectionVirtualPath", virtual.getVirtualPath());
			// Display paths may depend on an edited identifier. The descriptor's
			// source address still identifies the same object after a property edit.
			response.put("selectionMutationPath", sourceMutationPath(virtual));
		}
		return withProjectedSelection(response, projection);
	}

	// Mutation addressed to the owner itself (Flow draft or FlowEngine definition).
	public static JSONObject applyOwnerMutation(DatabaseObject root, JSONObject mutation, boolean includeTree, String projectionPath) throws Exception {
		return applyOwnerMutation(root, mutation, includeTree, projectionPath, new FlowEngineBridge());
	}

	private static JSONObject applyOwnerMutation(DatabaseObject root, JSONObject mutation, boolean includeTree,
			String projectionPath, FlowEngineBridge bridge) throws Exception {
		if (root instanceof Flow flow) {
			return bridge.applyMutation(flow, mutation, includeTree);
		}
		if (root instanceof FlowEngine flowEngine) {
			return bridge.applyMutation(flowEngine, mutation, includeTree, projectionPath == null ? "" : projectionPath);
		}
		throw new EngineException("No Flow authoring root owns this object.");
	}

	private static JSONObject applyMutation(DatabaseObject root, DatabaseObject targetDbo, JSONObject mutation) throws Exception {
		return applyProjectedMutation(root, targetDbo, mutation);
	}

	private static JSONObject applyFrontendMutation(FlowEngine flowEngine, DatabaseObject targetDbo, JSONObject mutation) throws Exception {
		return applyProjectedMutation(flowEngine, targetDbo, mutation);
	}

	public static JSONObject applyProjectedSourceMutation(FlowEngine flowEngine, DatabaseObject targetDbo,
			String sourcePath, JSONObject mutation) throws Exception {
		return applyProjectedSourceMutation(flowEngine, targetDbo, sourcePath, mutation, new FlowEngineBridge());
	}

	static JSONObject applyProjectedSourceMutation(FlowEngine flowEngine, DatabaseObject targetDbo,
			String sourcePath, JSONObject mutation, FlowEngineBridge bridge) throws Exception {
		var cleanMutation = cleanFrontendMutation(mutation);
		var projectionRoot = frontendProjectionRoot(targetDbo, sourcePath);
		var requestableRevision = flowEngine.requestableRevision();
		var projectionSnapshot = projectionRoot == null ? null : flowEngine.snapshotFlowVirtualChildrenCache();
		performanceProfileMark("sourceMutation.resolveProjection");
		var response = bridge.applySourceMutation(flowEngine, sourcePath, cleanMutation,
				projectionRoot == null ? "" : projectionRoot.getVirtualPath());
		performanceProfileMark("sourceMutation.bridge");
		if (response.optBoolean("ok", false) && sourceMutationChanged(response)) {
			var projectionApplied = applyFrontendProjection(projectionRoot, sourcePath, response);
			if (projectionApplied) {
				projectionApplied = flowEngine.restoreFlowVirtualChildrenCache(projectionSnapshot, requestableRevision);
			}
			performanceProfileMark("sourceMutation.applyProjection");
			afterSourceMutation(flowEngine, sourcePath, projectionApplied);
			performanceProfileMark("sourceMutation.afterMutation");
		} else if (response.optBoolean("ok", false)) {
			flowStudioWarn("Flow frontend source mutation made no changes: sourcePath=" + sourcePath
					+ " mutation=" + cleanMutation + " debug=" + response.opt("debug"));
		}
		return response;
	}

	private static FlowVirtualObject frontendProjectionRoot(DatabaseObject targetDbo, String sourcePath) {
		for (var current = targetDbo; current instanceof FlowVirtualObject fvo; current = current.getParent()) {
			if (sourcePath.equals(sourcePath(fvo)) && "frontAst".equals(sourceMutationPath(fvo))) {
				return fvo;
			}
		}
		return null;
	}

	private static boolean applyFrontendProjection(FlowVirtualObject projectionRoot, String sourcePath, JSONObject response) {
		if (projectionRoot == null || response == null) {
			return false;
		}
		var tree = response.optJSONObject("authoringTree");
		var children = tree == null || !tree.optBoolean("ok", false) ? null : tree.optJSONArray("children");
		var projected = children == null || children.length() != 1 ? null : children.optJSONObject(0);
		if (projected == null || !projectionRoot.replaceProjectedTree(projected)) {
			flowStudioWarn("Flow frontend source projection could not replace the in-memory root: sourcePath="
					+ sourcePath + " rootPath=" + projectionRoot.getVirtualPath());
			return false;
		}
		try {
			response.put("projected", true)
					.put("projectedRootPath", projectionRoot.getVirtualPath())
					.put("projectedSourcePath", sourcePath)
					.put("projectedTree", projected);
		} catch (JSONException e) {
			flowStudioWarn("Unable to expose Flow frontend projection metadata.", e);
		}
		return true;
	}

	private static JSONObject withProjectionMetadata(JSONObject result, JSONObject response) throws JSONException {
		return result
				.put("projected", response != null && response.optBoolean("projected", false))
				.put("projectedRootPath", response == null ? "" : response.optString("projectedRootPath", ""))
				.put("projectedSourcePath", response == null ? "" : response.optString("projectedSourcePath", ""))
				.put("projectedTree", response == null ? null : response.optJSONObject("projectedTree"))
				.put("selectionVirtualPath", response == null ? "" : response.optString("selectionVirtualPath", ""));
	}

	private static JSONObject withProjectedSelection(JSONObject result, FlowVirtualObject projectionRoot) {
		if (result == null || projectionRoot == null || !result.optBoolean("done", false)) {
			return result;
		}
		try {
			var selected = findProjectedSelection(projectionRoot,
					result.optString("selectionSourcePath", result.optString("projectedSourcePath", "")),
					result.optString("selectionMutationPath", ""), result.optString("selectionId", ""),
					result.optString("selectionVirtualPath", ""));
			if (selected == null) {
				return result;
			}
			result.put("id", selected.getFullQName())
					.put("selectionVirtualPath", selected.getVirtualPath());
			if (selected.getParent() != null) {
				result.put("parentId", selected.getParent().getFullQName());
			}
		} catch (Exception e) {
			flowStudioWarn("Unable to resolve the projected Flow selection.", e);
		}
		return result;
	}

	private static FlowVirtualObject findProjectedSelection(DatabaseObject root, String sourcePath,
			String mutationPath, String id, String virtualPath) {
		var selected = virtualPath.isBlank() ? null : findProjectedSelectionMatch(root, sourcePath, "", "", virtualPath);
		if (selected == null && !mutationPath.isBlank()) {
			selected = findProjectedSelectionMatch(root, sourcePath, mutationPath, "", "");
		}
		if (selected == null && !id.isBlank()) {
			selected = findProjectedSelectionMatch(root, sourcePath, "", id, "");
		}
		if (selected == null && virtualPath.isBlank() && mutationPath.isBlank() && id.isBlank() && !sourcePath.isBlank()) {
			selected = findProjectedSelectionMatch(root, sourcePath, "", "", "");
		}
		return selected;
	}

	private static FlowVirtualObject findProjectedSelectionMatch(DatabaseObject candidate, String sourcePath,
			String mutationPath, String id, String virtualPath) {
		if (candidate instanceof FlowVirtualObject flowObject
				&& matchesProjectedSelection(flowObject, sourcePath, mutationPath, id, virtualPath)) {
			return flowObject;
		}
		try {
			for (var child : candidate.getDatabaseObjectChildren()) {
				var selected = findProjectedSelectionMatch(child, sourcePath, mutationPath, id, virtualPath);
				if (selected != null) {
					return selected;
				}
			}
		} catch (Exception e) {
			flowStudioWarn("Unable to inspect a projected Flow selection candidate.", e);
		}
		return null;
	}

	static boolean matchesProjectedSelection(FlowVirtualObject candidate, String sourcePath,
			String mutationPath, String id, String virtualPath) {
		if (candidate == null) {
			return false;
		}
		if (virtualPath != null && !virtualPath.isBlank()) {
			return virtualPath.equals(candidate.getVirtualPath());
		}
		var sourceMatches = sourcePath == null || sourcePath.isBlank() || sourcePath.equals(sourcePath(candidate));
		if (!sourceMatches) {
			return false;
		}
		if (mutationPath != null && !mutationPath.isBlank()) {
			return mutationPath.equals(sourceMutationPath(candidate));
		}
		if (id == null || id.isBlank()) {
			return sourcePath != null && !sourcePath.isBlank();
		}
		var definition = candidate.getDefinitionObject();
		return definition != null && id.equals(definition.optString("id", ""));
	}

	/** Resolves a current projection, never the detached virtual bean held by a viewer. */
	public static FlowVirtualObject currentProjectionRoot(DatabaseObject owner, String sourcePath, String virtualPath)
			throws EngineException {
		if (owner == null || virtualPath == null || virtualPath.isBlank()) {
			return null;
		}
		if (owner instanceof FlowVirtualObject candidate && virtualPath.equals(candidate.getVirtualPath())
				&& (sourcePath == null || sourcePath.isBlank() || sourcePath.equals(candidate.getSourcePath()))) {
			return candidate;
		}
		try {
			for (var child : owner.getDatabaseObjectChildren()) {
				var found = currentProjectionRoot(child, sourcePath, virtualPath);
				if (found != null) {
					return found;
				}
			}
		} catch (Exception e) {
			throw new EngineException("Unable to resolve current Flow projection: " + virtualPath, e);
		}
		return null;
	}

	private static FlowVirtualObject engineProjectionRoot(FlowEngine flowEngine, String virtualPath) {
		if (flowEngine == null || virtualPath == null || virtualPath.isBlank()) {
			return null;
		}
		try {
			for (var child : flowEngine.getDatabaseObjectChildren()) {
				var found = engineProjectionRoot(child, virtualPath);
				if (found != null) {
					return found;
				}
			}
		} catch (Exception e) {
			flowStudioWarn("Unable to capture Flow engine projection root: " + virtualPath, e);
		}
		return null;
	}

	private static FlowVirtualObject engineProjectionRoot(DatabaseObject candidate, String virtualPath) {
		if (candidate instanceof FlowVirtualObject flowObject && virtualPath.equals(flowObject.getVirtualPath())) {
			return flowObject;
		}
		try {
			for (var child : candidate.getDatabaseObjectChildren()) {
				var found = engineProjectionRoot(child, virtualPath);
				if (found != null) {
					return found;
				}
			}
		} catch (Exception e) {
		}
		return null;
	}

	private static JSONObject refreshEngineProjection(FlowEngine flowEngine, FlowVirtualObject projectionRoot,
			JSONObject result, String virtualPath, String selectionType) throws Exception {
		return refreshEngineProjection(flowEngine, projectionRoot, result, virtualPath, selectionType, new FlowEngineBridge());
	}

	private static JSONObject refreshEngineProjection(FlowEngine flowEngine, FlowVirtualObject projectionRoot,
			JSONObject result, String virtualPath, String selectionType, FlowEngineBridge bridge) throws Exception {
		clearCatalogCache(flowEngine);
		if (projectionRoot == null) {
			return result;
		}
		var tree = bridge.describeTree(flowEngine);
		var projected = findTreeNode(tree, virtualPath);
		if (projected == null || !projectionRoot.replaceProjectedTree(projected)) {
			flowStudioWarn("Flow engine projection could not replace the in-memory root: " + virtualPath);
			return result;
		}
		result
				.put("projected", true)
				.put("projectedRootPath", virtualPath)
				.put("projectedTree", projected)
				.put("projectedSourcePath", "");
		var selection = findTreeNodeByType(projected, selectionType);
		if (selection != null) {
			result.put("selectionVirtualPath", selection.optString("path", ""));
		}
		return result;
	}

	private static JSONObject findTreeNodeByType(JSONObject tree, String type) {
		if (tree == null || type == null || type.isBlank()) {
			return null;
		}
		if (type.equals(tree.optString("type", ""))) {
			return tree;
		}
		var children = tree.optJSONArray("children");
		if (children == null) {
			return null;
		}
		for (int i = 0; i < children.length(); i++) {
			var found = findTreeNodeByType(children.optJSONObject(i), type);
			if (found != null) {
				return found;
			}
		}
		return null;
	}

	private static JSONObject findTreeNode(JSONObject tree, String virtualPath) {
		if (tree == null || virtualPath == null || virtualPath.isBlank()) {
			return null;
		}
		if (virtualPath.equals(tree.optString("path", ""))) {
			return tree;
		}
		var children = tree.optJSONArray("children");
		if (children == null) {
			return null;
		}
		for (int i = 0; i < children.length(); i++) {
			var found = findTreeNode(children.optJSONObject(i), virtualPath);
			if (found != null) {
				return found;
			}
		}
		return null;
	}

	/** The first-level node of a returned tree that holds a mutation path: the one with the longest path leading to it. */
	private static JSONObject holdingTreeNode(JSONObject tree, String mutationPath) {
		var children = tree == null ? null : tree.optJSONArray("children");
		JSONObject found = null;
		for (int i = 0; children != null && i < children.length(); i++) {
			var child = children.optJSONObject(i);
			var path = child == null ? "" : child.optString("path", "");
			if (!path.isEmpty() && (mutationPath.equals(path) || mutationPath.startsWith(path + ".") || mutationPath.startsWith(path + "["))
					&& (found == null || path.length() > found.optString("path", "").length())) {
				found = child;
			}
		}
		return found;
	}

	private static JSONObject cleanFrontendMutation(JSONObject mutation) throws Exception {
		var clean = new JSONObject(mutation.toString());
		clean.remove("__sourcePath");
		return clean;
	}

	private static boolean sourceMutationChanged(JSONObject response) {
		return response == null || !response.has("changed") || response.optBoolean("changed", true);
	}

	public static void afterSourceMutation(FlowEngine flowEngine, String sourcePath) {
		afterSourceMutation(flowEngine, sourcePath, false);
	}

	private static void afterSourceMutation(FlowEngine flowEngine, String sourcePath, boolean projectionApplied) {
		afterSourceMutations(flowEngine, java.util.Collections.singletonList(sourcePath), projectionApplied);
	}

	/** A source-state replacement is one notification, even when a move changed many files. */
	public static void afterSourceMutations(FlowEngine flowEngine, Collection<String> sourcePaths) {
		afterSourceMutations(flowEngine, sourcePaths, false);
	}

	private static void afterSourceMutations(FlowEngine flowEngine, Collection<String> sourcePaths, boolean projectionApplied) {
		if (sourcePaths == null || sourcePaths.isEmpty()) return;
		clearCatalogCache(flowEngine, !projectionApplied);
		performanceProfileMark("sourceMutation.clearCatalog");
		if (flowEngine == null || sourcePaths.stream().noneMatch(FlowStudioSupport::isFrontendSourcePath)) {
			return;
		}
		for (var target : frontendDevSyncTargets(flowEngine)) {
			clearCatalogCache(target, !projectionApplied);
			performanceProfileMark("sourceMutation.resolveDevTarget");
			syncFrontendDevSource(flowEngine, target, sourcePaths);
		}
	}

	/**
	 * After a source written by a provider (FlowEngineBridge.notifySourceMutation: the Flow MCP, a block): the catalogs
	 * follow at once, the development viewers of the frontend on a background thread. Their synchronization takes the
	 * frontend authoring lock of the server, which the Studio holds while it describes its tree: on the thread of the
	 * write, a code-set of a page with reveal waited more than 300 s for its answer while the Studio was busy.
	 */
	public static void afterSourceMutationInBackground(FlowEngine flowEngine, String sourcePath) {
		if (sourcePath == null) return;
		clearCatalogCache(flowEngine, true);
		if (flowEngine == null || !isFrontendSourcePath(sourcePath)) {
			return;
		}
		for (var target : frontendDevSyncTargets(flowEngine)) {
			clearCatalogCache(target, true);
		}
		frontendDevSyncs.submit(flowEngine, sourcePath);
	}

	private static final FrontendDevSyncQueue<FlowEngine> frontendDevSyncs = new FrontendDevSyncQueue<>(
			"Flow frontend dev sync",
			(flowEngine, sourcePaths) -> {
				for (var target : frontendDevSyncTargets(flowEngine)) {
					syncFrontendDevSource(flowEngine, target, sourcePaths);
				}
			},
			(flowEngine, e) -> flowStudioWarn("Unable to update Flow frontend dev source after mutation.", e));

	private static void syncFrontendDevSource(FlowEngine flowEngine, FlowEngine target, Collection<String> sourcePaths) {
		var sourcePath = sourcePaths.iterator().next();
		try {
			var response = new FlowEngineBridge().contextAction(target, FlowEngineBridge.sourceWorkingCopies(target, flowEngine)
					.put("sourcePath", sourcePath)
					.put("sourcePaths", new JSONArray(sourcePaths))
					.put("action", new JSONObject()
							.put("id", "frontbuilder.svelte.dev.sync")
							.put("payload", new JSONObject()
									.put("sourcePath", sourcePath))));
			performanceProfileMark("sourceMutation.devSync");
			var browser = response.optJSONObject("browser");
			if (browser != null) {
				FlowEngineBridge.notifyStudioBrowser(browser.toString());
			}
			var project = target.getProject() == null ? "" : target.getProject().getName();
			if (response.optBoolean("generated", false)) {
				flowStudioInfo("Flow frontend dev source regenerated after mutation: project=" + project
						+ " sourcePath=" + sourcePath + " details=" + response.opt("details"));
			} else if (!response.optBoolean("ok", true)) {
				flowStudioWarn("Flow frontend dev source regeneration failed after mutation: project=" + project
						+ " sourcePath=" + sourcePath + " response=" + response);
			}
		} catch (Exception e) {
			flowStudioWarn("Unable to update Flow frontend dev source after mutation: " + e.getMessage());
		}
	}

	private static ArrayList<FlowEngine> frontendDevSyncTargets(FlowEngine source) {
		var targets = new ArrayList<FlowEngine>();
		targets.add(source);
		var sourceProject = source.getProject();
		if (sourceProject == null || Engine.theApp == null || Engine.theApp.databaseObjectsManager == null) {
			return targets;
		}
		var sourceName = sourceProject.getName();
		for (var projectName : Engine.theApp.databaseObjectsManager.getAllProjectNamesList(false)) {
			var project = Engine.theApp.databaseObjectsManager.getLoadedProjectByName(projectName);
			if (project == null || project == sourceProject || project.getFlowEngine() == null) {
				continue;
			}
			if (referencesProject(project, sourceName, new HashSet<>())) {
				targets.add(project.getFlowEngine());
			}
		}
		return targets;
	}

	private static boolean referencesProject(Project project, String sourceName, Set<String> visited) {
		if (project == null || !visited.add(project.getName())) {
			return false;
		}
		for (var reference : project.getReferenceList()) {
			if (!(reference instanceof ProjectSchemaReference projectReference)) {
				continue;
			}
			var referencedName = projectReference.getParser().getProjectName();
			if (referencedName == null || referencedName.isBlank()) {
				continue;
			}
			if (sourceName.equals(referencedName)) {
				return true;
			}
			var referenced = Engine.theApp.databaseObjectsManager.getLoadedProjectByName(referencedName);
			if (referencesProject(referenced, sourceName, visited)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isFrontendSourcePath(String sourcePath) {
		return FlowSourceLayout.current().isFrontendDocument(sourcePath);
	}

	private static void flowStudioInfo(String message) {
		var log = Engine.logStudio == null ? Engine.logBeans : Engine.logStudio;
		log.info(message);
	}

	private static void flowStudioWarn(String message) {
		var log = Engine.logStudio == null ? Engine.logBeans : Engine.logStudio;
		log.warn(message);
	}

	private static void flowStudioWarn(String message, Throwable e) {
		var log = Engine.logStudio == null ? Engine.logBeans : Engine.logStudio;
		log.warn(message, e);
	}

	private static String flowErrorMessage(JSONObject response) {
		var error = response == null ? null : response.optJSONObject("error");
		if (error == null) {
			return response == null ? "" : response.optString("message", response.optString("code", "Unknown error"));
		}
		var message = error.optString("message", "");
		return message.isBlank() ? error.optString("code", "Unknown error") : message;
	}

	/** Whether an object is written in the source of a page or of a component. */
	public static boolean isSourceBackedTarget(FlowVirtualObject fvo) {
		var sourcePath = sourcePath(fvo);
		var sourceMutationPath = sourceMutationPath(fvo);
		return !sourcePath.isBlank() && !sourceMutationPath.isBlank() && sourceFlag(fvo, "sourceWritable");
	}

	private static String mutationPath(FlowVirtualObject fvo) {
		var sourceMutationPath = sourceMutationPath(fvo);
		return sourceMutationPath.isBlank() ? fvo.getVirtualPath() : sourceMutationPath;
	}

	private static String sourcePath(FlowVirtualObject fvo) {
		return sourceValue(fvo, "sourcePath");
	}

	private static String sourceMutationPath(FlowVirtualObject fvo) {
		return sourceValue(fvo, "sourceMutationPath");
	}

	private static String sourceRelativePath(FlowVirtualObject fvo) {
		var relativePath = sourceValue(fvo, "sourceRelativePath");
		if (!relativePath.isBlank()) {
			return normalizeSourcePath(relativePath);
		}
		var sourcePath = sourcePath(fvo);
		Project project = fvo.getProject();
		if (sourcePath.isBlank() || project == null || project.getDirFile() == null) {
			return "";
		}
		try {
			return normalizeSourcePath(project.getDirFile().toPath().toAbsolutePath().normalize()
					.relativize(new File(sourcePath).toPath().toAbsolutePath().normalize()).toString());
		} catch (Exception e) {
			return "";
		}
	}

	private static String normalizeSourcePath(String path) {
		var normalized = path == null ? "" : path.replace('\\', '/').trim();
		while (normalized.startsWith("./")) {
			normalized = normalized.substring(2);
		}
		return normalized;
	}

	private static boolean sourceFlag(FlowVirtualObject fvo, String key) {
		var value = sourceFlagValue(fvo, key);
		return value != null && value;
	}

	private static Boolean sourceFlagValue(FlowVirtualObject fvo, String key) {
		var info = fvo.getVirtualInfoObject();
		var definition = fvo.getDefinitionObject();
		if (info != null && info.has(key)) {
			return info.optBoolean(key, false);
		}
		if (definition != null && definition.has(key)) {
			return definition.optBoolean(key, false);
		}
		return null;
	}

	private static String sourceValue(FlowVirtualObject fvo, String key) {
		var info = fvo.getVirtualInfoObject();
		var value = info == null ? "" : info.optString(key, "");
		if (!value.isBlank()) {
			return value;
		}
		var definition = fvo.getDefinitionObject();
		return definition == null ? "" : definition.optString(key, "");
	}

	private static JSONObject mutationForArray(String path, int index, JSONObject node) throws Exception {
		var mutation = new JSONObject()
				.put("path", path)
				.put("value", node);
		if (index < 0) {
			return mutation.put("op", "append");
		}
		return mutation.put("op", "insert").put("index", index);
	}

	private static String parentArrayPath(String path) {
		var index = path.lastIndexOf('[');
		return index <= 0 ? null : path.substring(0, index);
	}

	private static FrontendSiblingInsertion frontendSiblingInsertion(FlowVirtualObject fvo, String position) {
		if (!"before".equals(position) && !"after".equals(position)) {
			return null;
		}
		var path = mutationPath(fvo);
		var arrayPath = parentArrayPath(path);
		if (arrayPath == null) {
			return null;
		}
		var index = "before".equals(position) ? arrayIndex(path) : arrayIndex(path) + 1;
		return new FrontendSiblingInsertion(arrayPath, index);
	}

	private static class FrontendSiblingInsertion {
		private final String path;
		private final int index;

		private FrontendSiblingInsertion(String path, int index) {
			this.path = path;
			this.index = Math.max(0, index);
		}
	}

	private static String parentCollectionPath(String path) {
		var arrayPath = parentArrayPath(path);
		if (arrayPath != null) {
			return arrayPath;
		}
		var index = path.lastIndexOf('.');
		return index <= 0 ? null : path.substring(0, index);
	}

	private static int collectionIndex(FlowVirtualObject fvo) {
		var path = mutationPath(fvo);
		if (parentArrayPath(path) != null) {
			return arrayIndex(path);
		}
		var parent = fvo.getParent();
		if (parent == null) {
			return 0;
		}
		try {
			var children = parent.getDatabaseObjectChildren();
			for (var i = 0; i < children.size(); i++) {
				var child = children.get(i);
				if (child instanceof FlowVirtualObject other
						&& other.getVirtualPath().equals(fvo.getVirtualPath())
						&& other.getVirtualKind().equals(fvo.getVirtualKind())
						&& other.getVirtualType().equals(fvo.getVirtualType())) {
					return i;
				}
			}
		} catch (Exception e) {
			Engine.logStudio.trace("Unable to compute Flow virtual collection index", e);
		}
		return 0;
	}

	private static int arrayIndex(String path) {
		var start = path.lastIndexOf('[');
		var end = path.lastIndexOf(']');
		if (start < 0 || end <= start) {
			return 0;
		}
		try {
			return Integer.parseInt(path.substring(start + 1, end));
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	private static String nextNodeId(DatabaseObject root, String blockName) {
		var base = blockName.replaceAll("[^A-Za-z0-9]+", "_").replaceAll("_+", "_");
		base = base.replaceAll("^_+|_+$", "");
		if (base.isBlank()) {
			base = "node";
		}
		var used = new HashSet<String>();
		try {
			collectNodeIds(root.getDatabaseObjectChildren(), used);
		} catch (Exception e) {
		}
		var candidate = base;
		for (int i = 2; used.contains(candidate); i++) {
			candidate = base + i;
		}
		return candidate;
	}

	private static String nextBlockName(DatabaseObject root, String runtime) throws Exception {
		var base = "project." + ("rhino".equals(runtime) ? "rhinoBlock" : "flowBlock");
		var used = new HashSet<String>();
		var blocks = catalog(root).optJSONArray("blocks");
		if (blocks != null) {
			for (int i = 0; i < blocks.length(); i++) {
				var block = blocks.optJSONObject(i);
				if (block != null) {
					var name = firstNonBlank(block, "blockId", "name");
					if (!name.isBlank()) {
						used.add(name);
					}
				}
			}
		}
		var candidate = base;
		for (int i = 2; used.contains(candidate); i++) {
			candidate = base + i;
		}
		return candidate;
	}


	private static String safeFileName(String value) {
		var safe = value == null ? "" : value.replaceAll("[^A-Za-z0-9_-]+", "_").replaceAll("_+", "_");
		safe = safe.replaceAll("^_+|_+$", "");
		return safe.isBlank() ? "project" : safe;
	}

	private static String nextTypeName(DatabaseObject root) throws Exception {
		var base = "project.customType";
		var used = new HashSet<String>();
		var types = catalog(root).optJSONArray("types");
		if (types != null) {
			for (int i = 0; i < types.length(); i++) {
				var type = types.optJSONObject(i);
				if (type != null) {
					var name = type.optString("name", "");
					if (!name.isBlank()) {
						used.add(name);
					}
				}
			}
		}
		var candidate = base;
		for (int i = 2; used.contains(candidate); i++) {
			candidate = base + i;
		}
		return candidate;
	}

	private static String nextPropertyName(FlowVirtualObject target) {
		var used = new HashSet<String>();
		try {
			for (var child : target.getDatabaseObjectChildren()) {
				if (child instanceof FlowVirtualObject fvo && "blockProperty".equals(fvo.getVirtualKind())) {
					used.add(fvo.getVirtualType());
				}
			}
		} catch (Exception e) {
		}
		var base = "property";
		var candidate = base;
		for (int i = 2; used.contains(candidate); i++) {
			candidate = base + i;
		}
		return candidate;
	}

	private static String nextHelperName(DatabaseObject root) {
		var used = new HashSet<String>();
		try {
			collectHelperNames(root.getDatabaseObjectChildren(), used);
		} catch (Exception e) {
		}
		var base = "helper";
		var candidate = base;
		for (int i = 2; used.contains(candidate); i++) {
			candidate = base + i;
		}
		return candidate;
	}

	private static void collectHelperNames(Iterable<DatabaseObject> children, Set<String> used) {
		for (var child : children) {
			if (child instanceof FlowVirtualObject fvo && "helper".equals(fvo.getVirtualKind())) {
				var type = fvo.getVirtualType();
				if (type != null && !type.isBlank()) {
					used.add(type);
				}
			}
			try {
				collectHelperNames(child.getDatabaseObjectChildren(), used);
			} catch (Exception e) {
			}
		}
	}

	private static void collectNodeIds(Iterable<DatabaseObject> children, Set<String> used) {
		for (var child : children) {
			if (child instanceof FlowVirtualObject fvo) {
				var definition = fvo.getDefinitionObject();
				if ("node".equals(fvo.getVirtualKind()) && definition != null) {
					var id = definition.optString("id", "");
					if (!id.isBlank()) {
						used.add(id);
					}
				}
			}
			try {
				collectNodeIds(child.getDatabaseObjectChildren(), used);
			} catch (Exception e) {
			}
		}
	}
}
