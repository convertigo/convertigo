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

package com.twinsoft.convertigo.engine.admin.services.certificates;

import java.io.File;

import jakarta.servlet.http.HttpServletRequest;

import org.w3c.dom.Document;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.admin.services.XmlService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.util.ServiceUtils;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;

@ServiceDefinition(
		name = "Remove",
		roles = { Role.WEB_ADMIN, Role.CERTIFICATE_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "certificateName",
						description = "the file name of the certificate",
						required = true
					)
		},
		returnValue = "the result of the removal",
		description = "Removes a certificate file and its configuration."
	)
public class Remove extends XmlService {
	
	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
		String certificateName = request.getParameter("certificateName");
		File certificatesDir = new File(Engine.CERTIFICATES_PATH).getCanonicalFile();
		File toRemove = new File(certificatesDir, certificateName == null ? "" : certificateName).getCanonicalFile();
		// The certificate must be a file located directly in the certificate
		// directory: reject any name that escapes it (path separators, traversal,
		// absolute or drive/UNC paths, symlink escapes).
		if (certificateName == null || certificateName.isBlank()
				|| !certificatesDir.equals(toRemove.getParentFile())) {
			throw new EngineException("Invalid certificate name \"" + certificateName
					+ "\": it must be a file located directly in the certificate directory");
		}
		if (toRemove.delete()) {
			ServiceUtils.addMessage(document, "The certificate \"" + certificateName + "\" has been successfully removed", "message");
		} else {
			ServiceUtils.addMessage(document, "The certificate \"" + certificateName + "\" could not be removed", "message");
		}
	}
		
}	