/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.beans.ngx.components;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.util.XMLUtils;

/** A page cannot take a name that TypeScript refuses for its class. */
public class PageComponentNameTest {
	private Engine previousApp;
	private Logger previousEngineLogger;
	private Logger previousBeansLogger;

	@Before
	public void setUp() throws Exception {
		previousApp = Engine.theApp;
		previousEngineLogger = Engine.logEngine;
		previousBeansLogger = Engine.logBeans;
		Engine.logEngine = Engine.logBeans = Logger.getLogger("page-component-name-test");
		EnginePropertiesManager.initProperties();
		Engine.theApp = new Engine();
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager();
	}

	@After
	public void tearDown() {
		Engine.theApp = previousApp;
		Engine.logEngine = previousEngineLogger;
		Engine.logBeans = previousBeansLogger;
	}

	private static List<DatabaseObject> pages() {
		return List.of(new PageComponent(), new com.twinsoft.convertigo.beans.mobile.components.PageComponent());
	}

	@Test
	public void aReservedWordIsRefused() throws Exception {
		for (var page : pages()) {
			page.setName("Home");
			for (var name : List.of("import", "class", "new", "string", "await", "eval", "arguments")) {
				var error = assertThrows(name, EngineException.class, () -> page.setName(name));
				assertTrue(error.getMessage(), error.getMessage().contains("\"" + name + "\""));
				assertEquals("Home", page.getName());
			}
		}
	}

	@Test
	public void theNameIsCheckedAsItIsKept() throws Exception {
		for (var page : pages()) {
			page.setName("Home");
			for (var name : List.of(" import ", "imp\u00f4rt", "\u00e9val")) {
				var error = assertThrows(name, EngineException.class, () -> page.setName(name));
				assertTrue(error.getMessage(), error.getMessage().contains("Page\""));
				assertEquals("Home", page.getName());
			}
			for (var name : new String[] { null, "" }) {
				assertThrows(EngineException.class, () -> page.setName(name));
			}
		}
	}

	@Test
	public void theOtherNamesAreAccepted() throws Exception {
		for (var page : pages()) {
			for (var name : List.of("Import", "importPage", "type", "get", "home", "Login")) {
				page.setName(name);
				assertEquals(name, page.getName());
			}
		}
	}

	@Test
	public void aProjectThatAlreadyHasSuchAPageStillLoads() throws Exception {
		for (var page : pages()) {
			var loaded = read(page);
			loaded.setName("import"); // as when it is added to its application
			loaded.isImporting = false;
			assertEquals("import", loaded.getName());
			loaded.setName("import");
			assertThrows(EngineException.class, () -> loaded.setName("class"));
			assertEquals("import", loaded.getName());
			loaded.setName("ImportPage");
			assertEquals("ImportPage", loaded.getName());
			assertThrows(EngineException.class, () -> loaded.setName("import"));
		}
	}

	@Test
	public void suchAPageCannotBePasted() throws Exception {
		for (var page : pages()) {
			var pasted = read(page);
			pasted.bNew = true;
			assertThrows(EngineException.class, () -> pasted.setName("import"));
			pasted.setName("import1");
			assertEquals("import1", pasted.getName());
		}
	}

	/** Reads the page from the XML of a project where its name is a reserved word. */
	private static DatabaseObject read(DatabaseObject page) throws Exception {
		page.setName("Home");
		var document = XMLUtils.getDefaultDocumentBuilder().newDocument();
		var element = page.toXml(document);
		document.appendChild(element);
		var properties = element.getElementsByTagName("property");
		for (int i = properties.getLength() - 1; i >= 0; i--) {
			var property = (Element) properties.item(i);
			if ("name".equals(property.getAttribute("name"))) {
				((Element) property.getElementsByTagName("java.lang.String").item(0)).setAttribute("value", "import");
			} else {
				property.getParentNode().removeChild(property);
			}
		}
		return DatabaseObject.read(element);
	}
}
