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

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.util.XMLUtils;
import com.twinsoft.convertigo.engine.util.XMLUtils.XmlToJsonDepthException;

/** JSON body of an HTTP transaction built from a DOM variable. */
public class HttpConnectorJsonBodyTest {
	private Logger previousLogger;
	private String previousLimit;

	@Before
	public void setUp() throws Exception {
		EnginePropertiesManager.initProperties();
		previousLogger = Engine.logBeans;
		Engine.logBeans = Engine.logEngine = Logger.getLogger("http-json-body-test");
		previousLimit = EnginePropertiesManager.getProperty(PropertyName.STACK_LIMIT_PROTECTION);
		EnginePropertiesManager.setProperty(PropertyName.STACK_LIMIT_PROTECTION, "12");
	}

	@After
	public void tearDown() {
		EnginePropertiesManager.setProperty(PropertyName.STACK_LIMIT_PROTECTION, previousLimit);
		Engine.logBeans = Engine.logEngine = previousLogger;
	}

	@Test
	public void bodyWithinTheLimitIsSentAsJson() throws Exception {
		var body = HttpConnector.toJsonBody(nested(12), false);
		assertTrue(body, body.startsWith("{") && body.contains("\"nested text\""));
	}

	@Test
	public void bodyDeeperThanTheLimitStopsTheTransaction() throws Exception {
		var error = assertThrows(EngineException.class, () -> HttpConnector.toJsonBody(nested(13), false));
		assertTrue(error.getCause() instanceof XmlToJsonDepthException);
		assertTrue(error.getMessage(), error.getMessage().contains(PropertyName.STACK_LIMIT_PROTECTION.getKey()));
	}

	private static Element nested(int depth) throws Exception {
		Document doc = XMLUtils.getDefaultDocumentBuilder().newDocument();
		Element body = doc.createElement("body");
		doc.appendChild(body);
		Element parent = body;
		for (int i = 1; i < depth; i++) {
			Element child = doc.createElement("level");
			child.setAttribute("type", "object");
			parent.appendChild(child);
			parent = child;
		}
		parent.setAttribute("type", "string");
		parent.setTextContent("nested text");
		return body;
	}
}
