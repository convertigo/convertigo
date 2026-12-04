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
import jakarta.servlet.http.HttpServletResponse;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.ProductVersion;
import com.twinsoft.convertigo.engine.admin.services.DownloadService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.util.AdminOpenApi;
import com.twinsoft.convertigo.engine.enums.MimeType;

@ServiceDefinition(
		name = "OpenApi",
		roles = { Role.AUTHENTICATED },
		parameters = {
				@ServiceParameterDefinition(
						name = "format",
						description = "the format of the description",
						values = { "yaml", "json" }
					)
		},
		returnValue = "the OpenAPI 3 description of the admin services of this server",
		returnContentType = "application/x-yaml",
		description = "Describes the admin services in OpenAPI 3."
	)
public class OpenApi extends DownloadService {

	@Override
	protected void writeResponseResult(HttpServletRequest request, HttpServletResponse response) throws Exception {
		var version = EnginePropertiesManager.getPropertyAsBoolean(PropertyName.HIDE_PRODUCT_VERSION_IN_API_SPECS) ? ""
				: ProductVersion.productVersion;
		var webStudio = Engine.isWebStudioAllowed();
		var openApi = AdminOpenApi.build(request.getContextPath() + "/admin/services", version,
				name -> webStudio || !AdminOpenApi.isWebStudio(name));
		var json = "json".equals(request.getParameter("format"));
		response.setContentType(json ? MimeType.Json.value() : MimeType.Yaml.value());
		response.setCharacterEncoding("UTF-8");
		response.getWriter().write(json ? AdminOpenApi.toJson(openApi) : AdminOpenApi.toYaml(openApi));
	}
}
