/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */

package com.twinsoft.convertigo.engine.admin.services.studio.source;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletRequest;

import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.beans.flow.FlowEngine;
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.studio.Utils;
import com.twinsoft.convertigo.engine.flow.FlowEngineBridge;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;

@ServiceDefinition(
		name = "Get",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_VIEW },
		parameters = {
				@ServiceParameterDefinition(
						name = "id",
						description = "the id of the source, an object or a project file",
						required = true
					)
		},
		returnValue = "the content and the revision of the source",
		description = "Returns the source the Studio edits for an object or a project file."
	)
public class Get extends JSonService {

	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {
		var id = request.getParameter("id");
		if (id == null || id.isBlank()) {
			throw new ServiceException("missing id parameter");
		}
		if (ProjectFiles.isFileId(id)) {
			// a text file of a project, which the Studio edits and saves with studio.source.Set
			var file = ProjectFiles.resolve(id);
			if (!ProjectFiles.isText(file)) {
				throw new ServiceException("The file " + file.getName() + " is not a text file the Studio can edit.");
			}
			var content = Files.readString(file.toPath(), StandardCharsets.UTF_8);
			response.put("id", id);
			response.put("content", content);
			response.put("revision", sha256(content));
			response.put("fileName", file.getName());
			response.put("relativePath", id.substring(id.indexOf('/') + 1).replaceFirst("^/+", ""));
			response.put("language", ProjectFiles.language(file));
			response.put("readOnly", false);
			return;
		}
		if (NgxCodes.isCodeId(id)) {
			// the code of an NGX custom action, custom component or style
			var dbo = NgxCodes.target(id);
			response.put("id", id);
			response.put("content", NgxCodes.read(dbo));
			response.put("revision", NgxCodes.revision(dbo));
			response.put("fileName", NgxCodes.fileName(dbo));
			response.put("relativePath", NgxCodes.fileName(dbo));
			response.put("language", NgxCodes.language(dbo));
			response.put("readOnly", false);
			return;
		}
		if (NgxClasses.isClassId(id)) {
			// the TypeScript class of an NGX component, whose code between markers the Studio saves
			var dbo = NgxClasses.target(id);
			var file = NgxClasses.generate(dbo);
			response.put("id", id);
			response.put("content", NgxClasses.read(dbo, file));
			response.put("revision", NgxClasses.revision(dbo));
			response.put("fileName", file.getName().replace(".temp.ts", ".ts"));
			response.put("relativePath", dbo.getName() + ".ts");
			response.put("language", "typescript");
			response.put("readOnly", false);
			return;
		}
		var source = sourceDocument(Utils.getDbo(id));
		response.put("id", id);
		response.put("content", source.content());
		response.put("revision", source.revision());
		response.put("fileName", source.file().getName());
		response.put("relativePath", source.relativePath());
		response.put("language", language(source.file()));
		response.put("readOnly", !source.writable());
		if (source.flow() != null) {
			putFlowCheck(response, source.flow(), source.content());
		}
	}

	/**
	 * Puts the check of the FlowScript of a Flow, as the code-check of the Flow MCP gives it: "valid", and the
	 * "diagnostics" the code editor shows on their lines. A check that cannot run puts nothing.
	 */
	static void putFlowCheck(JSONObject response, Flow flow, String content) {
		try {
			var result = new FlowEngineBridge().flowCodeCheck(flow, content);
			var error = result.optJSONObject("error");
			var report = error != null ? error.optJSONObject("details") : result;
			var diagnostics = report == null ? null : report.optJSONArray("diagnostics");
			fileLines(diagnostics, content);
			var check = new JSONObject()
					.put("valid", result.optBoolean("ok", false))
					.put("diagnostics", diagnostics == null ? new JSONArray() : diagnostics)
					.put("diagnosticCount", report == null ? 0 : report.optInt("diagnosticCount", diagnostics == null ? 0 : diagnostics.length()));
			if (error != null) {
				check.put("message", error.optString("message", ""));
			}
			response.put("check", check);
		} catch (Exception e) {
			Engine.logStudio.debug("Unable to check the FlowScript of " + flow.getQName(), e);
		}
	}

	static SourceDocument sourceDocument(DatabaseObject dbo) throws Exception {
		if (dbo instanceof Flow flow) {
			// the FlowScript of a Flow, whose working copy the Flow keeps until the project Save
			var file = flow.getFlowSourceFile();
			if (file == null) {
				throw new ServiceException("The selected Flow has no source file.");
			}
			var content = flow.getFlowSource();
			var root = flow.getProject().getDirFile().getCanonicalPath();
			var path = file.getCanonicalPath();
			var relativePath = path.startsWith(root + File.separator) ? path.substring(root.length() + 1).replace('\\', '/') : file.getName();
			return new SourceDocument(file, relativePath, content, sha256(content), null, flow);
		}
		if (!(dbo instanceof FlowVirtualObject flowObject)) {
			throw new ServiceException("The selected object has no Flow source document.");
		}
		var sourcePath = flowObject.getSourcePath();
		if (sourcePath == null || sourcePath.isBlank()) {
			throw new ServiceException("The selected Flow object has no source document.");
		}
		var file = new File(sourcePath).getCanonicalFile();
		// A writable source is read through its FlowEngine: an unsaved working copy wins.
		var flowEngine = flowObject.isWritableSourceObject() ? owningFlowEngine(flowObject) : null;
		var available = flowEngine == null ? file.isFile() : flowEngine.hasSource(file.getPath());
		if (!available || !isSupportedSource(file)) {
			throw new ServiceException("The selected Flow source is not an editable code document.");
		}
		var content = flowEngine != null ? flowEngine.getSource(file.getPath()) : Files.readString(file.toPath(), StandardCharsets.UTF_8);
		var info = flowObject.getVirtualInfoObject();
		var relativePath = info == null ? "" : info.optString("sourceRelativePath", "");
		if (relativePath.isBlank()) {
			relativePath = file.getName();
		}
		return new SourceDocument(file, relativePath, content, sha256(content), flowEngine, null);
	}

	/**
	 * @return whether the code of the object is a source document, which the Studio opens in its code editor
	 *  instead of a property: the FlowScript of a Flow, the file of a block or of its implementation, the file
	 *  of a frontend page, of a route layout or of a UI block (not of what they contain, edited in the tree)
	 */
	public static boolean hasSourceDocument(DatabaseObject dbo) {
		if (dbo instanceof Flow flow) {
			return flow.getFlowSourceFile() != null;
		}
		if (!(dbo instanceof FlowVirtualObject flowObject)) {
			return false;
		}
		var kind = flowObject.getVirtualKind();
		var sourcePath = flowObject.getSourcePath();
		return ("block".equals(kind) || "frontendBlock".equals(kind) || isFrontendSourceOwner(flowObject)
				|| FlowStudioSupport.isCodeSourceObject(flowObject))
				&& sourcePath != null && !sourcePath.isBlank() && isSupportedSource(new File(sourcePath));
	}

	/** @return whether the object is the one of a frontend file: a page, a route layout or a UI block, which its source describes */
	static boolean isFrontendSourceOwner(DatabaseObject dbo) {
		return dbo instanceof FlowVirtualObject flowObject
				&& java.util.List.of("frontendPage", "frontendRouteLayout", "frontendComponent").contains(flowObject.getVirtualKind());
	}

	/**
	 * FlowScript diagnostics number the lines from the function of the Flow: gives them the lines of its file,
	 * the editor shows, keeping theirs as "flowLine".
	 */
	static void fileLines(JSONArray diagnostics, String content) throws Exception {
		var matcher = FLOW_FUNCTION.matcher(content == null ? "" : content);
		if (diagnostics == null || !matcher.find()) {
			return;
		}
		var functionLine = content.substring(0, matcher.start()).split("\n", -1).length;
		for (int i = 0; i < diagnostics.length(); i++) {
			var diagnostic = diagnostics.optJSONObject(i);
			if (diagnostic != null && diagnostic.has("line")) {
				var line = diagnostic.optInt("line", 0);
				diagnostic.put("flowLine", line);
				diagnostic.put("line", Math.max(1, functionLine + line - 1));
			}
		}
	}

	private static final Pattern FLOW_FUNCTION = Pattern.compile("^[ \\t]*(?:export\\s+)?(?:async\\s+)?function\\s", Pattern.MULTILINE);

	static FlowEngine owningFlowEngine(FlowVirtualObject flowObject) {
		var project = flowObject.getProject();
		return project == null ? null : project.getFlowEngine();
	}

	private static boolean isSupportedSource(File file) {
		var name = file.getName().toLowerCase();
		return name.endsWith(".flow.svelte") || name.endsWith(".flow.css")
				|| name.endsWith(".svelte") || name.endsWith(".svelte.js")
				|| name.endsWith(".svelte.ts") || name.endsWith(".js");
	}

	private static String language(File file) {
		var name = file.getName().toLowerCase();
		if (name.endsWith(".css")) {
			return "css";
		}
		if (name.endsWith(".ts")) {
			return "typescript";
		}
		if (name.endsWith(".js")) {
			return "javascript";
		}
		return "html";
	}

	static String sha256(String content) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
				.digest(content.getBytes(StandardCharsets.UTF_8)));
	}

	/**
	 * @param flowEngine the FlowEngine keeping the working copy of a Flow item source
	 * @param flow the Flow whose FlowScript it is, which keeps its own working copy
	 */
	static record SourceDocument(File file, String relativePath, String content, String revision, FlowEngine flowEngine, Flow flow) {
		boolean writable() {
			return flowEngine != null || flow != null;
		}
	}
}
