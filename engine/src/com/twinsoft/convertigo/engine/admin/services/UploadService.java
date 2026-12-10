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

package com.twinsoft.convertigo.engine.admin.services;

import java.io.File;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import org.apache.commons.fileupload.FileItem;
import org.apache.commons.fileupload.FileItemFactory;
import org.apache.commons.fileupload.disk.DiskFileItemFactory;
import org.apache.commons.fileupload.servlet.ServletFileUpload;
import org.w3c.dom.Document;

import com.twinsoft.convertigo.engine.util.AdminUploadLimits;
import com.twinsoft.convertigo.engine.util.GenericUtils;
import com.twinsoft.convertigo.engine.util.JakartaServletFileUploadSupport;

public abstract class UploadService extends XmlService {

	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
		// Check that we have a file upload request
		boolean isMultipart = JakartaServletFileUploadSupport.isMultipartContent(request);

		if (!isMultipart)
			throw new IllegalArgumentException("Not multipart content!");

		FileItemFactory factory = new DiskFileItemFactory();

		// Create a new file upload handler
		ServletFileUpload upload = new ServletFileUpload(factory);
		AdminUploadLimits.configure(upload, AdminUploadLimits.filesBytes());

		// Parse the request
		List<FileItem> items = AdminUploadLimits.parse(upload, request);

		// Process the uploaded items
		try {
			handleFormFields(request);
			// the text parts are options, read before the files whatever their order
			for (FileItem item : items) {
				if (item.isFormField()) {
					handleFormField(item);
				}
			}
			for (FileItem item : items) {
				if (!item.isFormField()) {
					doUpload(request, document, item);
				}
			}
		} finally {
			// temporary files of the items not moved by doUpload
			for (FileItem item : items) {
				item.delete();
			}
		}
	}

	protected void handleFormFields(HttpServletRequest request) {
	}

	/** A text part sent with the files, ignored unless the service reads it as an option. */
	protected void handleFormField(FileItem field) throws Exception {
	}

	protected void doUpload(HttpServletRequest request, Document document, FileItem item) throws Exception {
		File fullFile = new File(item.getName());
		File savedFile = new File(getRepository(), fullFile.getName());
		item.write(savedFile);
	}

	protected abstract String getRepository();

}
