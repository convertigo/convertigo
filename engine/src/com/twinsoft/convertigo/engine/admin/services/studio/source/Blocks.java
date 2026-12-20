/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */

package com.twinsoft.convertigo.engine.admin.services.studio.source;

import jakarta.servlet.http.HttpServletRequest;

import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.studio.Utils;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;

/**
 * The blocks the FlowScript of a Flow calls, which the code editor of the Studio completes and documents: the
 * blocks of the catalog of its project, the one its palette lists, with their properties, their output and their
 * slots. They change with the blocks of the project and of the projects it references, not with the Flow: the
 * editor reads them once, then asks with the revision it has and gets them again only when they changed.
 * <ul>
 * <li>id: the id of the Flow</li>
 * <li>revision: the revision of the blocks the editor has, if any</li>
 * </ul>
 */
@ServiceDefinition(
		name = "Blocks",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_VIEW },
		parameters = {
				@ServiceParameterDefinition(
						name = "id",
						description = "the id of the Flow",
						required = true
					),
				@ServiceParameterDefinition(
						name = "revision",
						description = "the revision of the blocks already read: they are answered only when they changed",
						required = false
					)
		},
		returnValue = "the blocks and their revision",
		description = "Returns the blocks the code editor of the Studio knows for the source of a Flow."
	)
public class Blocks extends JSonService {

	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {
		var id = request.getParameter("id");
		if (id == null || id.isBlank()) {
			throw new ServiceException("missing id parameter");
		}
		if (!(Utils.getDbo(id) instanceof Flow flow)) {
			throw new ServiceException("The selected object is not a Flow.");
		}
		put(response, FlowStudioSupport.scriptBlocks(flow), request.getParameter("revision"));
	}

	/**
	 * Puts the "revision" of the blocks, and the "blocks" unless they are the ones of the known revision.
	 */
	static void put(JSONObject response, JSONArray blocks, String knownRevision) throws Exception {
		var revision = Get.sha256(blocks.toString());
		response.put("revision", revision);
		if (!revision.equals(knownRevision)) {
			response.put("blocks", blocks);
		}
	}
}
