/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.admin.services.database_objects;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.junit.BeforeClass;
import org.junit.Test;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.Engine;

/**
 * database_objects.GetIcon answers the PNG icon of a bean with its content type.
 */
public class GetIconContentTypeTest {
	private static final byte[] PNG_SIGNATURE = { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n' };

	@BeforeClass public static void configure() {
		Engine.logAdmin = org.apache.log4j.Logger.getLogger("get-icon-content-type-test");
	}

	@Test public void smallIconIsPng() throws Exception {
		assertPngIcon(null);
	}

	@Test public void largeIconIsPng() throws Exception {
		assertPngIcon("true");
	}

	private static void assertPngIcon(String large) throws Exception {
		var headers = new HashMap<String, String>();
		var body = new ByteArrayOutputStream();
		var parameters = new HashMap<String, String>();
		parameters.put("className", Project.class.getName());
		parameters.put("large", large);

		new GetIcon().writeResponseResult(request(parameters), response(headers, body));

		assertEquals("image/png", headers.get("Content-Type"));
		assertArrayEquals(PNG_SIGNATURE, Arrays.copyOf(body.toByteArray(), PNG_SIGNATURE.length));
	}

	private static HttpServletRequest request(Map<String, String> parameters) {
		return (HttpServletRequest) Proxy.newProxyInstance(GetIconContentTypeTest.class.getClassLoader(),
				new Class<?>[] { HttpServletRequest.class }, (proxy, method, args) -> switch (method.getName()) {
					case "getParameter" -> parameters.get(args[0]);
					case "hashCode" -> System.identityHashCode(proxy);
					case "equals" -> proxy == args[0];
					default -> null;
				});
	}

	private static HttpServletResponse response(Map<String, String> headers, ByteArrayOutputStream body) {
		var output = new ServletOutputStream() {
			@Override public void write(int b) { body.write(b); }
			@Override public boolean isReady() { return true; }
			@Override public void setWriteListener(WriteListener listener) { }
		};
		return (HttpServletResponse) Proxy.newProxyInstance(GetIconContentTypeTest.class.getClassLoader(),
				new Class<?>[] { HttpServletResponse.class }, (proxy, method, args) -> switch (method.getName()) {
					case "setContentType" -> { headers.put("Content-Type", (String) args[0]); yield null; }
					case "getOutputStream" -> output;
					case "isCommitted" -> false;
					case "hashCode" -> System.identityHashCode(proxy);
					case "equals" -> proxy == args[0];
					default -> null;
				});
	}
}
