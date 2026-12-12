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

import java.util.List;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.engine.Engine;

/**
 * The components, the events and the styles of a page are ordered in one list, and shown in their folders: a
 * component of the page moves one step among the components, whatever is between them in the list, as it does
 * inside another component.
 */
public class PageComponentOrderTest {
	private Logger previousEngineLogger;
	private Logger previousBeansLogger;

	@Before
	public void setUp() {
		previousEngineLogger = Engine.logEngine;
		previousBeansLogger = Engine.logBeans;
		Engine.logEngine = Engine.logBeans = Logger.getLogger("page-component-order-test");
	}

	@After
	public void tearDown() {
		Engine.logEngine = previousEngineLogger;
		Engine.logBeans = previousBeansLogger;
	}

	@Test
	public void aComponentOfAPageMovesAmongTheComponents() throws Exception {
		var page = new PageComponent();
		add(page, new UIElement(), "Header");
		add(page, new UIElement(), "Content");
		var event = add(page, new UIPageEvent(), "Event");
		var added = add(page, new UIElement(), "Added");
		assertEquals(List.of("Header", "Content", "Event", "Added"), names(page.getUIComponentList()));

		page.increasePriority(added);
		assertEquals(List.of("Header", "Added", "Content", "Event"), names(page.getUIComponentList()));
		page.increasePriority(added);
		assertEquals(List.of("Added", "Header", "Content", "Event"), names(page.getUIComponentList()));
		// already the first component
		page.increasePriority(added);
		assertEquals(List.of("Added", "Header", "Content", "Event"), names(page.getUIComponentList()));

		page.decreasePriority(added);
		page.decreasePriority(added);
		assertEquals(List.of("Header", "Content", "Added", "Event"), names(page.getUIComponentList()));
		// already the last component, although the event follows it in the list
		page.decreasePriority(added);
		assertEquals(List.of("Header", "Content", "Added", "Event"), names(page.getUIComponentList()));

		// the only event of the page has nowhere to move
		page.increasePriority(event);
		page.decreasePriority(event);
		assertEquals(List.of("Header", "Content", "Added", "Event"), names(page.getUIComponentList()));
	}

	@Test
	public void aComponentOfAMobilePageMovesAmongTheComponents() throws Exception {
		var page = new com.twinsoft.convertigo.beans.mobile.components.PageComponent();
		// as while a project is loaded: the page has no project here to tell that its template changed
		page.isImporting = true;
		add(page, new com.twinsoft.convertigo.beans.mobile.components.UIElement(), "Header");
		add(page, new com.twinsoft.convertigo.beans.mobile.components.UIElement(), "Content");
		add(page, new com.twinsoft.convertigo.beans.mobile.components.UIPageEvent(), "Event");
		var added = add(page, new com.twinsoft.convertigo.beans.mobile.components.UIElement(), "Added");
		assertEquals(List.of("Header", "Content", "Event", "Added"), names(page.getUIComponentList()));

		page.increasePriority(added);
		assertEquals(List.of("Header", "Added", "Content", "Event"), names(page.getUIComponentList()));
		page.decreasePriority(added);
		assertEquals(List.of("Header", "Content", "Added", "Event"), names(page.getUIComponentList()));
		page.decreasePriority(added);
		assertEquals(List.of("Header", "Content", "Added", "Event"), names(page.getUIComponentList()));
	}

	private static <T extends DatabaseObject> T add(DatabaseObject page, T child, String name) throws Exception {
		child.setName(name);
		page.add(child);
		return child;
	}

	private static List<String> names(List<? extends DatabaseObject> children) {
		return children.stream().map(DatabaseObject::getName).toList();
	}
}
