/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program  is free software; you  can redistribute it and/or
 * Modify  it  under the  terms of the  GNU  Affero General Public
 * License  as published by  the Free Software Foundation;  either
 * version  3  of  the  License,  or  (at your option)  any  later
 * version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY;  without even the implied warranty of
 * MERCHANTABILITY  or  FITNESS  FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public
 * License along with this program;
 * if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.engine;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/**
 * The fingerprint of the content a project is loaded from: its c8oProject.yaml and the files of its _c8oProject
 * folder, each by its path, size and modification time. Two loads of the same folder whose files did not change have
 * the same fingerprint; any added, removed, renamed or written file changes it.
 */
public final class ProjectFingerprint {
	public static final String PROJECT_FILE = "c8oProject.yaml";
	public static final String PROJECT_FOLDER = "_c8oProject";

	private ProjectFingerprint() {
	}

	/** @return the fingerprint of the project folder, "missing" if it holds no c8oProject.yaml */
	public static String of(File projectDir) throws IOException {
		Path root = projectDir.toPath();
		Path projectFile = root.resolve(PROJECT_FILE);
		if (!Files.isRegularFile(projectFile)) {
			return "missing";
		}
		// sorted: the order a folder lists its files in is no part of its content
		Map<String, String> entries = new TreeMap<>();
		add(entries, root, projectFile, Files.readAttributes(projectFile, BasicFileAttributes.class));
		Path folder = root.resolve(PROJECT_FOLDER);
		if (Files.isDirectory(folder)) {
			Files.walkFileTree(folder, new SimpleFileVisitor<Path>() {
				@Override
				public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
					add(entries, root, file, attrs);
					return FileVisitResult.CONTINUE;
				}
			});
		}
		MessageDigest digest;
		try {
			digest = MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IOException(e);
		}
		for (var entry: entries.entrySet()) {
			digest.update(entry.getKey().getBytes(StandardCharsets.UTF_8));
			digest.update((byte) 0);
			digest.update(entry.getValue().getBytes(StandardCharsets.UTF_8));
			digest.update((byte) '\n');
		}
		StringBuilder sb = new StringBuilder(entries.size() + ":");
		for (byte b: digest.digest()) {
			sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
		}
		return sb.toString();
	}

	private static void add(Map<String, String> entries, Path root, Path file, BasicFileAttributes attrs) {
		if (attrs.isDirectory()) {
			return;
		}
		String path = root.relativize(file).toString().replace(File.separatorChar, '/');
		entries.put(path, attrs.size() + "/" + attrs.lastModifiedTime().to(TimeUnit.NANOSECONDS));
	}
}
