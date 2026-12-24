/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.servlets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiFunction;
import java.util.zip.GZIPOutputStream;

import org.apache.log4j.Logger;
import org.junit.Test;

import com.aayushatharva.brotli4j.encoder.BrotliOutputStream;
import com.aayushatharva.brotli4j.encoder.Encoder;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.servlets.CompressionFilter.CompressionEncoding;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

public class CompressionFilterTest {
	private final CompressionFilter filter = new CompressionFilter();

	@Test
	public void includesModernApplicationTextAssets() {
		assertTrue(filter.isCompressionCandidate("/projects/sample/DisplayObjects/mobile/chunk.mjs"));
		assertTrue(filter.isCompressionCandidate("/projects/sample/DisplayObjects/mobile/icon.svg"));
		assertTrue(filter.isCompressionCandidate("/projects/sample/DisplayObjects/mobile/manifest.webmanifest"));
		assertTrue(filter.isCompressionCandidate("/projects/sample/DisplayObjects/mobile/route-without-extension"));
	}

	@Test
	public void excludesAlreadyCompressedAndDownloadResponses() {
		assertFalse(filter.isCompressionCandidate("/projects/sample/DisplayObjects/mobile/font.woff2"));
		assertFalse(filter.isCompressionCandidate("/projects/sample/DisplayObjects/mobile/icon.png"));
		assertFalse(filter.isCompressionCandidate("/admin/services/projects.Export"));
	}

	@Test
	public void excludesTheDevelopmentServerOfAnApplication() {
		assertFalse(filter.isCompressionCandidate("/projects/sample/DisplayObjects/dev47447/"));
		assertFalse(filter.isCompressionCandidate("/projects/sample/DisplayObjects/dev47447/main.js"));
	}

	@Test
	public void flushSendsEachPartOfTheResponse() throws Exception {
		for (var encoding : CompressionEncoding.values()) {
			encoding.checkAvailability();
			var client = new ByteArrayOutputStream();
			try (var stream = filter.new CompressionServletOutputStream(new BufferedResponse(client), encoding)) {
				for (var i = 0; i < 3; i++) {
					var before = client.size();
					stream.write(("data: event " + i + "\n\n").getBytes());
					stream.flush();
					assertTrue(encoding + " event " + i, client.size() > before);
				}
			}
		}
	}

	/** The default level of the library, the highest, takes seconds of CPU for a response of a few megabytes. */
	@Test
	public void compressesTheResponsesWithAFastBrotliLevel() throws Exception {
		CompressionEncoding.br.checkAvailability();
		var body = new StringBuilder();
		for (var i = 0; i < 500; i++) {
			body.append("{\"id\":").append(i).append(",\"ref\":\"").append(Integer.toHexString(i * 0x9E3779B1)).append("\"},");
		}
		var expected = new ByteArrayOutputStream();
		try (var stream = new BrotliOutputStream(expected, Encoder.Parameters.create(5))) {
			stream.write(body.toString().getBytes());
		}
		var client = new ByteArrayOutputStream();
		try (var stream = CompressionEncoding.br.wrap(client)) {
			stream.write(body.toString().getBytes());
		}
		assertArrayEquals(expected.toByteArray(), client.toByteArray());
	}

	@Test
	public void keepsTheBodyAndTheLengthOfAResponseAlreadyEncoded() throws Exception {
		Engine.logEngine = Logger.getLogger("compression-filter-test");
		EnginePropertiesManager.initProperties();
		var encoded = new ByteArrayOutputStream();
		try (var gzip = new GZIPOutputStream(encoded)) {
			gzip.write("{\"value\":1}".repeat(100).getBytes());
		}
		for (var accepted : new String[] { "gzip", "br", "zstd", "gzip, br, zstd" }) {
			var headers = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
			var client = new ByteArrayOutputStream();
			filter.doFilter(request(accepted), response(headers, client), (request, response) -> {
				((HttpServletResponse) response).setHeader("Content-Type", "application/json");
				((HttpServletResponse) response).setHeader("Content-Encoding", "gzip");
				response.setContentLength(encoded.size());
				response.getOutputStream().write(encoded.toByteArray());
			});
			assertEquals("gzip", headers.get("Content-Encoding"));
			assertEquals(String.valueOf(encoded.size()), headers.get("Content-Length"));
			assertArrayEquals(accepted, encoded.toByteArray(), client.toByteArray());

			headers.clear();
			client.reset();
			filter.doFilter(request(accepted), response(headers, client), (request, response) -> {
				((HttpServletResponse) response).setHeader("Content-Type", "application/json");
				response.getOutputStream().write("{\"value\":1}".repeat(100).getBytes());
			});
			assertEquals(accepted.endsWith("zstd") ? "zstd" : accepted, headers.get("Content-Encoding"));
			assertTrue(client.size() < 100);
		}
	}

	private static HttpServletRequest request(String acceptEncoding) {
		return proxy(HttpServletRequest.class, (name, args) -> switch (name) {
			case "getRequestURI" -> "/convertigo/projects/sample/.json";
			case "getContextPath" -> "/convertigo";
			case "getHeader" -> "Accept-Encoding".equalsIgnoreCase((String) args[0]) ? acceptEncoding : null;
			default -> null;
		});
	}

	private static HttpServletResponse response(Map<String, String> headers, ByteArrayOutputStream client) {
		var output = new BufferedResponse(client);
		return proxy(HttpServletResponse.class, (name, args) -> switch (name) {
			case "setHeader", "addHeader" -> headers.put((String) args[0], (String) args[1]);
			case "containsHeader" -> headers.containsKey(args[0]);
			case "getHeader" -> headers.get(args[0]);
			case "getHeaders" -> List.of();
			case "getOutputStream" -> output;
			default -> null;
		});
	}

	private static <T> T proxy(Class<T> type, BiFunction<String, Object[], Object> calls) {
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
			var result = calls.apply(method.getName(), args);
			return method.getReturnType() == void.class ? null : result;
		}));
	}

	private static class BufferedResponse extends ServletOutputStream {
		private final BufferedOutputStream buffer;

		BufferedResponse(ByteArrayOutputStream client) {
			buffer = new BufferedOutputStream(client);
		}

		@Override
		public void write(int b) throws IOException {
			buffer.write(b);
		}

		@Override
		public void flush() throws IOException {
			buffer.flush();
		}

		@Override
		public void close() throws IOException {
			flush();
		}

		@Override
		public boolean isReady() {
			return true;
		}

		@Override
		public void setWriteListener(WriteListener listener) {
		}
	}
}
