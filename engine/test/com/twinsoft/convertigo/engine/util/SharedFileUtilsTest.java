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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.Comparator;

import org.apache.commons.codec.digest.DigestUtils;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * A file of a shared workspace written by another instance: visible at once, visible later, or never.
 */
public class SharedFileUtilsTest {
	private Path root;

	@Before
	public void setUp() throws Exception {
		root = Files.createTempDirectory("convertigo-shared-file-test-");
	}

	@After
	public void tearDown() throws Exception {
		try (var paths = Files.walk(root)) {
			for (var path : paths.sorted(Comparator.reverseOrder()).toList()) {
				Files.deleteIfExists(path);
			}
		}
	}

	@Test
	public void visibleFileReturnsAtOnce() throws Exception {
		var file = Files.writeString(root.resolve("visible.txt"), "content");
		var start = System.currentTimeMillis();
		assertTrue(SharedFileUtils.awaitVisible(file.toString()));
		assertTrue(SharedFileUtils.awaitVisible(file.toString(), 0, "content".length(), sha256("content"), 3000));
		assertTrue(System.currentTimeMillis() - start < 500);
	}

	@Test
	public void fileCreatedLaterInNewDirectoriesBecomesVisible() throws Exception {
		var file = root.resolve("a/b/late.txt");
		var writer = writeLater(file, "late", 300);
		var start = System.currentTimeMillis();
		assertTrue(SharedFileUtils.awaitVisible(file.toString(), 3000));
		var elapsed = System.currentTimeMillis() - start;
		writer.join();
		assertTrue("waited " + elapsed + " ms", elapsed >= 250 && elapsed < 2500);
	}

	@Test
	public void missingFileIsReportedAfterTheTimeout() throws Exception {
		var file = root.resolve("missing/never.txt").toString();
		var start = System.currentTimeMillis();
		assertFalse(SharedFileUtils.awaitVisible(file, 400));
		var elapsed = System.currentTimeMillis() - start;
		assertTrue("waited " + elapsed + " ms", elapsed >= 400 && elapsed < 2000);

		start = System.currentTimeMillis();
		assertFalse(SharedFileUtils.awaitVisible(file, 0));
		assertTrue(System.currentTimeMillis() - start < 300);
	}

	@Test
	public void previousContentIsWaitedUntilTheExpectedOne() throws Exception {
		var file = Files.writeString(root.resolve("replaced.txt"), "previous version");
		var expected = sha256("expected version");
		assertFalse(SharedFileUtils.awaitVisible(file.toString(), 0, -1, expected, 200));

		var writer = writeLater(file, "expected version", 300);
		assertTrue(SharedFileUtils.awaitVisible(file.toString(), 0, -1, expected, 3000));
		writer.join();
		assertEquals(expected, SharedFileUtils.sha256(file.toString()));
	}

	@Test
	public void lastModifiedAndSizeAreChecked() throws Exception {
		var file = Files.writeString(root.resolve("dated.txt"), "12345");
		var now = System.currentTimeMillis();
		Files.setLastModifiedTime(file, FileTime.fromMillis(now - 60000));
		assertFalse(SharedFileUtils.awaitVisible(file.toString(), now - 1000, -1, null, 0));
		Files.setLastModifiedTime(file, FileTime.fromMillis(now));
		assertTrue(SharedFileUtils.awaitVisible(file.toString(), now - 1000, -1, null, 0));
		assertTrue(SharedFileUtils.awaitVisible(file.toString(), 0, 5, null, 0));
		assertFalse(SharedFileUtils.awaitVisible(file.toString(), 0, 6, null, 0));
	}

	@Test
	public void sha256OfMissingFileIsNull() throws Exception {
		assertNull(SharedFileUtils.sha256(root.resolve("none.txt").toString()));
	}

	private static String sha256(String content) {
		return DigestUtils.sha256Hex(content);
	}

	/** Another instance writing the file aside then moving it in place, after a delay. */
	private static Thread writeLater(Path file, String content, long delay) {
		var thread = new Thread(() -> {
			try {
				Thread.sleep(delay);
				Files.createDirectories(file.getParent());
				var tmp = Files.writeString(file.resolveSibling(file.getFileName() + ".tmp"), content);
				Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		});
		thread.start();
		return thread;
	}
}
