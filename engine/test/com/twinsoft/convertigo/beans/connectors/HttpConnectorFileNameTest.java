/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation; either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details: <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.beans.connectors;

import static org.junit.Assert.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

import org.apache.commons.httpclient.methods.multipart.Part;
import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.variables.RequestableHttpVariable;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.FilePropertyManager;
import com.twinsoft.convertigo.engine.enums.DoFileUploadMode;

/** Name of a file in the multipart request that sends it. */
public class HttpConnectorFileNameTest {
	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private Engine previous;
	private Logger previousBeans;
	private Logger previousEngine;

	@Before
	public void setUp() {
		previous = Engine.theApp;
		previousBeans = Engine.logBeans;
		previousEngine = Engine.logEngine;
		Engine.logBeans = Engine.logEngine = Logger.getLogger("http-file-name-test");
		Engine.theApp = new Engine();
		Engine.theApp.filePropertyManager = new FilePropertyManager();
	}

	@After
	public void tearDown() {
		Engine.theApp = previous;
		Engine.logBeans = previousBeans;
		Engine.logEngine = previousEngine;
	}

	@Test
	public void simpleNameIsSentAsIs() throws Exception {
		assertEquals("filename=\"my report-1.txt\"; filename*=UTF-8''my%20report-1.txt", sent("my report-1.txt"));
	}

	@Test
	public void accentedNameHasAnAsciiForm() throws Exception {
		assertEquals("filename=\"file__.txt\"; filename*=UTF-8''file%C3%A0%C3%A9.txt", sent("file\u00e0\u00e9.txt"));
	}

	@Test
	public void quoteBackslashAndControlCharacterAreReplaced() throws Exception {
		org.junit.Assume.assumeFalse("Windows refuses these names", Engine.isWindows());
		assertEquals("filename=\"a_b.txt\"; filename*=UTF-8''a%22b.txt", sent("a\"b.txt"));
		assertEquals("filename=\"a_b.txt\"; filename*=UTF-8''a%5Cb.txt", sent("a\\b.txt"));
		assertEquals("filename=\"a_b.txt\"; filename*=UTF-8''a%09b.txt", sent("a\tb.txt"));
	}

	/** what follows the name of the field in the header of the part */
	private String sent(String name) throws Exception {
		File file = new File(folder.getRoot(), name);
		file.createNewFile();
		var connector = new HttpConnector() {
			@Override
			public Project getProject() {
				return new Project();
			}
		};
		var variable = new RequestableHttpVariable();
		variable.setHttpName("file");
		variable.setDoFileUploadMode(DoFileUploadMode.multipartFormData);
		variable.setDoFileUploadContentType("text/plain");
		List<Part> parts = new ArrayList<>();
		var add = HttpConnector.class.getDeclaredMethod("addFormDataPart", List.class, RequestableHttpVariable.class, Object.class);
		add.setAccessible(true);
		add.invoke(connector, parts, variable, file.getPath());
		var out = new ByteArrayOutputStream();
		Part.sendParts(out, parts.toArray(Part[]::new));
		String start = "Content-Disposition: form-data; name=\"file\"; ";
		String text = out.toString("US-ASCII");
		int i = text.indexOf(start) + start.length();
		return text.substring(i, text.indexOf("\r\n", i));
	}
}
