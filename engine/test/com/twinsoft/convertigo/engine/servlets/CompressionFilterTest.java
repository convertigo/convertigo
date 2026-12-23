/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.servlets;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import org.junit.Test;

import com.twinsoft.convertigo.engine.servlets.CompressionFilter.CompressionEncoding;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;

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
		public boolean isReady() {
			return true;
		}

		@Override
		public void setWriteListener(WriteListener listener) {
		}
	}
}
