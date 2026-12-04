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
 * MERCHANTABILITY  or  FITNESS  FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public
 * License along with this program;
 * if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.engine.admin.services.studio.dbo;

import java.util.ArrayList;

import jakarta.servlet.http.HttpServletRequest;

import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;

@ServiceDefinition(
		name = "Remove",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "id",
						description = "the id of the object to remove",
						required = true
					),
				@ServiceParameterDefinition(
						name = "check",
						description = "true to only list what the removal can remove too",
						type = Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "folders",
						description = "the JSON array of the folders to remove too",
						type = Type.JSON
					),
				@ServiceParameterDefinition(
						name = "dropDatabase",
						description = "true to drop the database of the object too",
						type = Type.BOOLEAN
					)
		},
		returnValue = "the result of the removal",
		description = "Removes a database object of a project."
	)
public class Remove extends JSonService {

	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {

		// id the id of the bean in tree
		var id = request.getParameter("id");
		if (id == null) {
			throw new ServiceException("missing id parameter");
		}

		DatabaseObject dbo = DboUtils.findDbo(id);
		if (dbo == null) {
			response.put("done", false);
			return;
		}
		if ("true".equals(request.getParameter("check"))) {
			// what the deletion can remove too, which the Studio asks, as the Eclipse Studio does
			DboUtils.copyResult(DboRemoval.check(dbo), response);
			response.put("done", false);
			return;
		}
		// the folders and the database the user chose to remove too
		var chosen = new JSONArray(request.getParameter("folders") == null ? "[]" : request.getParameter("folders"));
		var folders = new ArrayList<String>();
		for (int i = 0; i < chosen.length(); i++) {
			folders.add(chosen.getString(i));
		}
		DboUtils.copyResult(DboRemoval.remove(dbo, folders, "true".equals(request.getParameter("dropDatabase"))), response);
	}
}
