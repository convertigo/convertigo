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

package com.twinsoft.convertigo.engine.admin.services.engine;

import jakarta.servlet.http.HttpServletRequest;

import org.w3c.dom.Document;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.XmlService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;

@ServiceDefinition(
		name = "Stop",
		roles = { Role.WEB_ADMIN, Role.MANAGER, Role.HOME_CONFIG },
		parameters = {},
		returnValue = "the stop status",
		description = "Stops the engine."
	)
public class Stop extends XmlService{

	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
		if (Engine.isDesktopStudio()) {
			// as in the Eclipse Studio: the engine of a Studio stops with it, its unsaved changes and builds with it
			throw new ServiceException("The engine of the Studio stops with the Studio");
		}
		Engine.stop();
		Engine.logAdmin.info("Engine stopped");
	}

}
