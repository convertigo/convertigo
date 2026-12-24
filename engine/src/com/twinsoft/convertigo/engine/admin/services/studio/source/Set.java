/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */

package com.twinsoft.convertigo.engine.admin.services.studio.source;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.Callable;

import jakarta.servlet.http.HttpServletRequest;

import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.flow.FlowEngine;
import com.twinsoft.convertigo.beans.flow.FlowWorkingCopies;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.studio.Utils;
import com.twinsoft.convertigo.engine.flow.FlowEngineBridge;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;

/**
 * Saves a source the Studio edits, as studio.source.Get gave it, only if it did not change since it was
 * read:
 * <ul>
 * <li>a text file of a project, whose id is "Project/relative/path";</li>
 * <li>an edited Flow source, stored as a working copy of its FlowEngine: the project Save writes it;</li>
 * <li>the FlowScript of a Flow, stored as the working copy of the Flow: the project Save writes it.</li>
 * </ul>
 * Parameters: id, content, and revision, the one studio.source.Get gave when the source was read.
 */
@ServiceDefinition(
		name = "Set",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "id",
						description = "the id of the source",
						required = true
					),
				@ServiceParameterDefinition(
						name = "content",
						description = "the new content of the source",
						required = true
					),
				@ServiceParameterDefinition(
						name = "revision",
						description = "the revision of the source when it was read, to detect a concurrent change"
					)
		},
		returnValue = "the result of the save",
		description = "Saves a source the Studio edits, if it did not change since it was read."
	)
public class Set extends JSonService {

	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {
		try (var editor = com.twinsoft.convertigo.engine.debug.JavascriptDebugger.participantEditor(request)) {
			setSource(request,response);
		}
	}

	private void setSource(HttpServletRequest request, JSONObject response) throws Exception {
		var id = request.getParameter("id");
		var content = request.getParameter("content");
		if (id == null || id.isBlank() || content == null) {
			throw new ServiceException("missing id or content parameter");
		}
		if (NgxCodes.isCodeId(id)) {
			var dbo = NgxCodes.target(id);
			var revision = request.getParameter("revision");
			if (revision != null && !revision.isEmpty() && !revision.equals(NgxCodes.revision(dbo))) {
				throw new ServiceException("The code of " + dbo.getName() + " changed since it was opened: open it again before saving.");
			}
			NgxCodes.save(dbo, content);
			response.put("done", true);
			response.put("id", id);
			response.put("revision", NgxCodes.revision(dbo));
			response.put("changed", true);
			return;
		}
		if (NgxClasses.isClassId(id)) {
			var dbo = NgxClasses.target(id);
			var revision = request.getParameter("revision");
			if (revision != null && !revision.isEmpty() && !revision.equals(NgxClasses.revision(dbo))) {
				throw new ServiceException("The class of " + dbo.getName() + " changed since it was opened: open it again before saving.");
			}
			NgxClasses.save(dbo, content);
			response.put("done", true);
			response.put("id", id);
			response.put("revision", NgxClasses.revision(dbo));
			response.put("changed", true);
			return;
		}
		var revision = request.getParameter("revision");
		if (ProjectFiles.isFileId(id)) {
			var file = ProjectFiles.resolve(id);
			if (!ProjectFiles.isText(file)) {
				throw new ServiceException("The file " + file.getName() + " is not a text file the Studio can edit.");
			}
			var current = Get.sha256(Files.readString(file.toPath(), StandardCharsets.UTF_8));
			if (revision != null && !revision.isEmpty() && !revision.equals(current)) {
				throw new ServiceException("The file " + file.getName() + " changed since it was opened: open it again before saving.");
			}
			// found before the write: another session that closes it meanwhile, or its load, cannot fail a file saved
			var project = com.twinsoft.convertigo.engine.Engine.theApp.databaseObjectsManager.getOriginalProjectByName(id.split("/", 2)[0]);
			if (project != null && FlowWorkingCopies.hasWorkingCopy(project, file)) {
				throw new ServiceException("The file " + file.getName() + " has unsaved changes and must be saved in its own editor first."
						+ " Use Save project, then reopen the file in Files.");
			}
			Files.writeString(file.toPath(), content, StandardCharsets.UTF_8);
			// a source of the project written: its caches here and on the other instances of a shared workspace
			FlowEngineBridge.sourceFilesWritten(project, java.util.List.of(file));
			if (project != null && project.getFlowEngine() != null) {
				// the tree shows what the files of the FlowEngine describe
				response.put("requestableProjectionId", project.getName());
			}
			response.put("done", true);
			response.put("id", id);
			response.put("revision", Get.sha256(content));
			return;
		}
		var dbo = Utils.getDbo(id);
		var source = Get.sourceDocument(dbo);
		if (!source.writable()) {
			throw new ServiceException("The selected Flow source is read-only.");
		}
		if (revision != null && !revision.isBlank() && !revision.equals(source.revision())) {
			throw new ServiceException("The source changed since it was opened; reopen it before saving.");
		}
		if (source.flow() != null) {
			// the FlowScript of a Flow: its working copy, which its inputs and accessibility follow
			if (!content.equals(source.content())) {
				source.flow().setFlowSource(content);
				FlowEngineBridge.invalidateProjectDataCaches(source.flow().getProject().getDirFile().getPath());
			}
			var applied = source.flow().getFlowSource();
			response.put("id", id);
			response.put("revision", Get.sha256(applied));
			response.put("dirty", source.flow().isFlowSourceDirty());
			if (!applied.equals(content)) {
				response.put("content", applied);
			}
			// kept as the working copy even when invalid, as the Flow MCP keeps it: the editor shows why
			Get.putFlowCheck(response, source.flow(), applied);
			return;
		}
		var path = source.file().getPath();
		if (!content.equals(source.content())) {
			applyWorkingCopy(source, content, dbo, () -> Utils.getDbo(id), () -> new FlowEngineBridge().describeTree(source.flowEngine()));
		}
		response.put("id", id);
		response.put("revision", Get.sha256(content));
		response.put("dirty", source.flowEngine().isSourceDirty(path));
		// the lines of the content applied that its object, in the tree it describes now, has to fix
		if (Get.isFrontendSourceOwner(dbo)) {
			Get.putFrontendCheck(response, Utils.getDbo(id));
		}
	}

	/**
	 * Makes the content the working copy of a source of a FlowEngine, unsaved until the project Save. A frontend
	 * page, a route layout or a UI block is in the tree only while its source describes it: a content that no
	 * longer does (a syntax error, no root component) is refused with what its provider reports, instead of a tree
	 * without the object and a code editor that cannot apply the correction. A content that is refused, or that
	 * could not be checked, leaves the working copy it replaced, and only an accepted one reaches the viewers of
	 * the frontend.
	 * @param reopen the object of the source in the tree of the new working copy, null when it has none
	 * @param describe that tree as the FlowEngine describes it, which tells why
	 */
	static void applyWorkingCopy(Get.SourceDocument source, String content, DatabaseObject dbo,
			Callable<DatabaseObject> reopen, Callable<JSONObject> describe) throws Exception {
		var flowEngine = source.flowEngine();
		var path = source.file().getPath();
		try {
			workingCopy(flowEngine, path, content);
			if (Get.isFrontendSourceOwner(dbo) && !Get.hasSourceDocument(reopen.call())) {
				var reason = "";
				try {
					reason = refusalReason(describe.call(), source.relativePath());
				} catch (Exception e) {
					// refused without its reason
				}
				throw new ServiceException(source.file().getName() + " was not applied: "
						+ (reason.isEmpty() ? "it would no longer describe the object it was opened from." : reason));
			}
		} catch (Exception e) {
			// not applied: the working copy it replaced is back, unless the source was written again meanwhile
			if (flowEngine.hasSource(path) && content.equals(flowEngine.getSource(path))) {
				workingCopy(flowEngine, path, source.content());
			}
			throw e;
		}
		FlowStudioSupport.afterSourceMutation(flowEngine, path);
	}

	/** The content as the working copy of the source, which the caches of its project no longer answer for. */
	private static void workingCopy(FlowEngine flowEngine, String path, String content) throws Exception {
		flowEngine.setSource(path, content);
		FlowEngineBridge.invalidateProjectDataCaches(flowEngine.getProject().getDirFile().getPath());
		FlowStudioSupport.clearCatalogCache(flowEngine);
	}

	/**
	 * @return the first error on a frontend source in a described tree, on one line: a diagnostic of the file with
	 *  its position, else the error of the object left in its place; empty when the tree does not tell
	 */
	static String refusalReason(JSONObject node, String relativePath) {
		if (node == null) {
			return "";
		}
		var diagnostics = node.optJSONArray("diagnostics");
		for (int i = 0; diagnostics != null && i < diagnostics.length(); i++) {
			var diagnostic = diagnostics.optJSONObject(i);
			if (diagnostic != null && "error".equals(diagnostic.optString("level"))
					&& diagnostic.optString("sourcePath").replace('\\', '/').endsWith(relativePath)) {
				var line = diagnostic.optInt("line", 0);
				return firstLine(diagnostic.optString("message"))
						+ (line > 0 ? " (line " + line + ", column " + diagnostic.optInt("column", 0) + ")" : "");
			}
		}
		// the definition of a projected object is its JSON text
		var definition = node.optString("definition");
		if (definition.contains("\"error\"")) {
			try {
				var error = new JSONObject(definition).optString("error").replace('\\', '/');
				var at = error.indexOf(relativePath);
				if (at >= 0) {
					return firstLine(relativePath.substring(relativePath.lastIndexOf('/') + 1) + error.substring(at + relativePath.length()));
				}
			} catch (Exception e) {
				// not the error of this file
			}
		}
		var children = node.optJSONArray("children");
		for (int i = 0; children != null && i < children.length(); i++) {
			var reason = refusalReason(children.optJSONObject(i), relativePath);
			if (!reason.isEmpty()) {
				return reason;
			}
		}
		return "";
	}

	private static String firstLine(String text) {
		var end = text.indexOf('\n');
		return (end < 0 ? text : text.substring(0, end)).strip();
	}
}
