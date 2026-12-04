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

package com.twinsoft.convertigo.engine.admin.services.global_symbols;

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
		name = "Add",
		roles = { Role.WEB_ADMIN, Role.SYMBOLS_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "symbolName",
						description = "the symbol name",
						required = true
					),
				@ServiceParameterDefinition(
						name = "symbolValue",
						description = "the symbol value",
						required = true
					)
		},
		returnValue = "the response state and message",
		description = "Adds a global symbol."
	)
public class Add extends XmlService {

	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
		String symbolName = request.getParameter("symbolName");
		String symbolValue = request.getParameter("symbolValue");
		
		Element root = document.getDocumentElement();
		Element response = document.createElement("response");

		try {
			Engine.theApp.databaseObjectsManager.symbolsAdd(symbolName, symbolValue);
			SharedWorkspaceSyncManager.markSymbolsChanged();
			response.setAttribute("state", "success");
			response.setAttribute("message","Global symbol '" + symbolName + "' have been successfully declared!");
		} catch (Exception e) {
			Engine.logAdmin.error("Error during adding the global symbol!\n" + e.getMessage());
			
			response.setAttribute("state", "error");
			response.setAttribute("message","Error during adding the global symbol!\n" + e.getMessage());
		}
		root.appendChild(response);		
	}
}
