/*
 * Copyright (c) 2001-2026 Convertigo SA.
 * 
 * This program  is free software; you  can redistribute it and/or
 * Modify  it under the terms of the GNU Affero General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 */

package com.twinsoft.convertigo.engine.admin.services.studio.sourcepicker;

import jakarta.servlet.http.HttpServletRequest;

import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.studio.SourcePickerModel;

@ServiceDefinition(
		name = "Evaluate",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_VIEW },
		parameters = {
				@ServiceParameterDefinition(
						name = "id",
						description = "the id of the object with the source",
						required = true
					),
				@ServiceParameterDefinition(
						name = "sourcePriority",
						description = "the priority of the step chosen as the source"
					),
				@ServiceParameterDefinition(
						name = "xpath",
						description = "the XPath to evaluate"
					)
		},
		returnValue = "the evaluated source",
		description = "Evaluates an XPath on a step source."
	)
public class Evaluate extends JSonService {
	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {
		String id = request.getParameter("id");
		if (id == null) {
			throw new ServiceException("missing id parameter");
		}
		String sourcePriority = request.getParameter("sourcePriority");
		String xpath = request.getParameter("xpath");
		Get.putModel(response, SourcePickerModel.evaluate(id, sourcePriority, xpath));
	}
}
