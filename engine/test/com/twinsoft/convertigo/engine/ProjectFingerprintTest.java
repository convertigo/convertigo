/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ProjectFingerprintTest {
	@Rule public TemporaryFolder folder = new TemporaryFolder();

	private static final FileTime TIME = FileTime.fromMillis(1_700_000_000_000L);

	private Path project(String name) throws Exception {
		Path dir = folder.getRoot().toPath().resolve(name).resolve("Project");
		write(dir.resolve("c8oProject.yaml"), "convertigo: 8.5.0\n↓Project [core.Project]: \n");
		write(dir.resolve("_c8oProject/mobilePages/Page.yaml"), "↓Text [ngx.components.UIText]: \n  textValue: plain:hello\n");
		write(dir.resolve("_c8oProject/mobileApplication.yaml"), "↓Page: 🗏 mobilePages/Page.yaml\n");
		write(dir.resolve("_private/ionic/src/app/app.component.ts"), "generated\n");
		return dir;
	}

	private static void write(Path file, String content) throws Exception {
		Files.createDirectories(file.getParent());
		Files.writeString(file, content, StandardCharsets.UTF_8);
		Files.setLastModifiedTime(file, TIME);
	}

	private static String fingerprint(Path dir) throws Exception {
		return ProjectFingerprint.of(dir.toFile());
	}

	@Test public void unchangedFilesKeepTheFingerprint() throws Exception {
		Path dir = project("a");
		assertEquals(fingerprint(dir), fingerprint(dir));
		// the same files elsewhere: the folder is no part of the fingerprint, the CLI compares it on its own
		assertEquals(fingerprint(dir), fingerprint(project("b")));
	}

	@Test public void editedYamlChangesTheFingerprint() throws Exception {
		Path dir = project("a");
		String before = fingerprint(dir);
		Path page = dir.resolve("_c8oProject/mobilePages/Page.yaml");
		// same size, other time
		Files.setLastModifiedTime(page, FileTime.fromMillis(TIME.toMillis() + 1));
		String touched = fingerprint(dir);
		assertNotEquals(before, touched);
		// other size, same time
		write(page, "↓Text [ngx.components.UIText]: \n  textValue: plain:hello world\n");
		assertNotEquals(before, fingerprint(dir));
		assertNotEquals(touched, fingerprint(dir));
		// the project file too
		write(dir.resolve("c8oProject.yaml"), "convertigo: 8.5.1\n↓Project [core.Project]: \n");
		assertNotEquals(before, fingerprint(dir));
	}

	@Test public void addedRemovedOrRenamedFilesChangeTheFingerprint() throws Exception {
		Path dir = project("a");
		String before = fingerprint(dir);
		Path added = dir.resolve("_c8oProject/mobilePages/Other.yaml");
		write(added, "x\n");
		String withAdded = fingerprint(dir);
		assertNotEquals(before, withAdded);
		Files.delete(added);
		assertEquals(before, fingerprint(dir));
		Path page = dir.resolve("_c8oProject/mobilePages/Page.yaml");
		Files.move(page, dir.resolve("_c8oProject/mobilePages/Renamed.yaml"));
		assertNotEquals(before, fingerprint(dir));
	}

	@Test public void filesOutsideTheProjectDefinitionAreIgnored() throws Exception {
		Path dir = project("a");
		String before = fingerprint(dir);
		write(dir.resolve("_private/ionic/src/app/app.component.ts"), "generated again, longer\n");
		write(dir.resolve("DisplayObjects/mobile/index.html"), "built\n");
		assertEquals(before, fingerprint(dir));
	}

	@Test public void folderWithoutProjectIsMissing() throws Exception {
		File empty = folder.newFolder("empty");
		assertEquals("missing", ProjectFingerprint.of(empty));
		assertEquals("missing", ProjectFingerprint.of(new File(empty, "nowhere")));
	}
}
