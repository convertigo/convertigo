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

package com.twinsoft.convertigo.engine.admin.services.configuration;

import java.security.InvalidParameterException;

import jakarta.servlet.http.HttpServletRequest;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager;
import com.twinsoft.convertigo.engine.AuthenticationException;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.admin.services.XmlService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.In;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.admin.util.ServiceUtils;
import com.twinsoft.convertigo.engine.servlets.SecurityFilter;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.sync.SharedWorkspaceSyncManager;
import com.twinsoft.convertigo.engine.util.XMLUtils;

@ServiceDefinition(
		name = "Update",
		roles = { Role.WEB_ADMIN, Role.CONFIG_CONFIG, Role.LOGS_CONFIG, Role.CACHE_CONFIG, Role.CERTIFICATE_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "configuration",
						description = "the properties to update. A key is the property name listed by configuration.List, not its dotted key",
						type = ServiceParameterDefinition.Type.XML,
						in = ServiceParameterDefinition.In.BODY,
						required = true,
						example = "<configuration><property key=\"LOG4J_LOGGER_CEMS\" value=\"INFO\"/></configuration>"
					)
		},
		returnValue = "the update status",
		description = "Updates engine properties and saves them at once."
	)
public class Update extends XmlService {

	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
		Element rootElement = document.getDocumentElement();

		Document post = null;

		post = XMLUtils.parseDOM(request.getInputStream());

		NodeList nl = post.getElementsByTagName("property");
		
		Role[] roles = Engine.authenticatedSessionManager.getRoles(request.getSession());
		
		for (int i = 0; i < nl.getLength(); i++) {
			String propKey = ((Element) nl.item(i)).getAttribute("key");
			PropertyName property = PropertyName.valueOf(propKey);
			if (property.isVisible()) {
				if (!AuthenticatedSessionManager.hasRole(roles, Role.WEB_ADMIN)
					&& !AuthenticatedSessionManager.hasRole(roles, property.getCategory().configRoles())) {
					throw new AuthenticationException("Authentication failure: user has not sufficient rights!");
				}
				if (property == PropertyName.ADMIN_PASSWORD && !AuthenticatedSessionManager.hasRole(roles, Role.WEB_ADMIN)) {
					throw new AuthenticationException("Authentication failure: only WEB_ADMIN can update the admin password!");
				}
			}
			if (EnginePropertiesManager.isLockedBySystemProperty(property)
					&& !EnginePropertiesManager.getProperty(property).equalsIgnoreCase(((Element) nl.item(i)).getAttribute("value"))) {
				throw new InvalidParameterException("'" + property.getDescription() + "' is set by the server (-Dconvertigo.engine." + property.getKey() + ") and cannot be changed here.");
			}
			if (property == PropertyName.SECURITY_FILTER) {
				if (!SecurityFilter.isAccept(request)) {
					throw new InvalidParameterException("Turn on '" + property.getDescription() + "' will block you current session, not allowed.");
				}
			}
		}
		
		synchronized (EnginePropertiesManager.class) {
			EnginePropertiesManager.syncSharedPropertiesFromFile();
			for (int i = 0; i < nl.getLength(); i++) {
				Element entry = (Element) nl.item(i);
				if (PropertyName.ADMIN_PASSWORD.name().equals(entry.getAttribute("key"))) {
					AuthenticatedSessionManager.validatePassword(entry.getAttribute("value"));
				}
			}
			for (int i = 0; i < nl.getLength(); i++) {
				String propKey = ((Element) nl.item(i)).getAttribute("key");
				PropertyName property = PropertyName.valueOf(propKey);
				if (property.isVisible()) {
					String propValue = ((Element) nl.item(i)).getAttribute("value");
					EnginePropertiesManager.setProperty(property, propValue);
					Engine.logAdmin.info("The engine property '" + propKey + "' has been updated to '"
							+ EnginePropertiesManager.getPropertyValueForLogging(property, propValue) + "'");
				}
			}

			EnginePropertiesManager.saveProperties();
		}
		SharedWorkspaceSyncManager.markPropertiesChanged();
		// the applications not built as the builds were not allowed
		com.twinsoft.convertigo.engine.ApplicationBuilds.buildsAllowed();

		Element update = document.createElement("update");
		update.setAttribute("status", "ok");
		rootElement.appendChild(update);
		ServiceUtils.addMessage(document, "Configuration updated and saved", "success");
	}
}
