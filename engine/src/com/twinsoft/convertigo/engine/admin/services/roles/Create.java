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

package com.twinsoft.convertigo.engine.admin.services.roles;

import jakarta.servlet.http.HttpServletRequest;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.XmlService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.sync.SharedWorkspaceSyncManager;

@ServiceDefinition(
		name = "Create",
		roles = { Role.WEB_ADMIN },
		parameters = {
				@ServiceParameterDefinition(
						name = "projectName",
						description = "the project name",
						required = true
					)
		},
		returnValue = "the response state and message",
		description = "Same as global_symbols.Create, which replaces it: to be removed, see https://github.com/convertigo/convertigo/issues/1321."
	)
@Deprecated
public class Create extends XmlService {

	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
		Element root = document.getDocumentElement();
		String projectName = request.getParameter("projectName");
		Element response = document.createElement("response");

		try {
			Engine.theApp.databaseObjectsManager.symbolsCreateUndefined(projectName);
			SharedWorkspaceSyncManager.markSymbolsChanged();
			response.setAttribute("state", "success");
			response.setAttribute("message","Global symbols have been successfully declared!");
		} catch (Exception e) {
			Engine.logAdmin.error("Error during saving the global symbols file!\n"+e.getMessage());
			
			response.setAttribute("state", "error");
			response.setAttribute("message","Error during saving the global symbols file!");
			Element stackTrace = document.createElement("stackTrace");
			stackTrace.setTextContent(e.getMessage());
			root.appendChild(stackTrace);
		}
		root.appendChild(response);		
	}
}
