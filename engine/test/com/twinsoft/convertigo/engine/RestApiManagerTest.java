/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.UrlMapper;

/** The projects published by the REST service can change while a request looks for its operation. */
public class RestApiManagerTest {

	@Test
	public void aProjectCanBeDeployedDuringARequest() throws Exception {
		var manager = RestApiManager.getInstance();
		var first = project("First");
		var second = project("Second");
		manager.putUrlMapper(first);
		manager.putUrlMapper(second);

		var read = new ArrayList<UrlMapper>();
		for (var urlMapper : manager.getUrlMappers()) {
			if (read.isEmpty()) {
				manager.removeUrlMapper("First");
				manager.putUrlMapper(project("Third"));
			}
			read.add(urlMapper);
		}
		assertEquals(List.of(first.getUrlMapper(), second.getUrlMapper()), read);
		assertEquals(2, manager.getUrlMappers().size());
	}

	private static Project project(String name) throws Exception {
		var project = new Project();
		project.setName(name);
		project.addUrlMapper(new UrlMapper());
		return project;
	}
}
