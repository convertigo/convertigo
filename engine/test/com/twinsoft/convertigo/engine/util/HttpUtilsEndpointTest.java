/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.util;

import static org.junit.Assert.assertEquals;

import java.lang.reflect.Proxy;

import jakarta.servlet.http.HttpServletRequest;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;

/** The address of a request is built with one value of the endpoint, whatever the other requests do meanwhile. */
public class HttpUtilsEndpointTest {
	private Logger previousEngineLogger;

	@Before
	public void setUp() throws Exception {
		previousEngineLogger = Engine.logEngine;
		Engine.logEngine = Logger.getLogger("http-utils-endpoint-test");
		EnginePropertiesManager.initProperties();
	}

	@After
	public void tearDown() throws Exception {
		EnginePropertiesManager.initProperties();
		Engine.logEngine = previousEngineLogger;
	}

	@Test
	public void theEndpointReadByARequestDoesNotChange() {
		endpoint("https://first.example/one");
		// another request reads the endpoint between two steps of this one
		var request = request(() -> {
			endpoint("https://second.example/two");
			assertEquals("/two/admin/", HttpUtils.originalRequestURI(request(() -> { })));
		});
		assertEquals("/one/admin/", HttpUtils.originalRequestURI(request));
	}

	@Test
	public void theWholeAddressComesFromOneEndpoint() {
		endpoint("https://first.example/one");
		var request = request(() -> {
			endpoint("http://second.example/two");
			assertEquals("http://second.example/two/admin/", HttpUtils.originalRequestURL(request(() -> { })));
		});
		assertEquals("https://first.example/one/admin/", HttpUtils.originalRequestURL(request));
		assertEquals("http://second.example/two/admin/", HttpUtils.originalRequestURL(request(() -> { })));
	}

	private static void endpoint(String url) {
		EnginePropertiesManager.setProperty(PropertyName.APPLICATION_SERVER_CONVERTIGO_ENDPOINT, url);
	}

	private static HttpServletRequest request(Runnable meanwhile) {
		return (HttpServletRequest) Proxy.newProxyInstance(HttpUtilsEndpointTest.class.getClassLoader(),
				new Class<?>[] { HttpServletRequest.class }, (proxy, method, args) -> switch (method.getName()) {
				case "getContextPath" -> "/convertigo";
				case "getRequestURI" -> {
					meanwhile.run();
					yield "/convertigo/admin/";
				}
				default -> null;
				});
	}
}
