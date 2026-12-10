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

package com.twinsoft.convertigo.engine.util;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;

import org.apache.commons.codec.digest.DigestUtils;

import com.twinsoft.convertigo.engine.Engine;

/**
 * Makes a file of a shared workspace visible and up to date before reading it.
 * <p>
 * On some shared storages, such as NFS with the default client options or s3fs, a file created by another
 * instance can be reported missing for a while: the client keeps in cache that the name was missing. Listing the
 * directory asks the storage for its entries again. A file replaced by another instance can also show its previous
 * state for a while: it is checked again until it is as expected.
 * <p>
 * When the file is already visible and as expected, the check costs a single file status (and a read of the file
 * when a SHA-256 is expected): nothing more is done on a storage where the files are visible at once. Otherwise,
 * the directories from the nearest existing ancestor down to the file are listed, then the file is checked again,
 * until it is visible and as expected or until the timeout. Each attempt lists the whole directory of the file, which
 * costs more on a directory of thousands of files (s3fs especially), and reads the whole file when a SHA-256 is
 * expected: better avoided on large files.
 * <p>
 * From a JavaScript step of a sequence, before reading a file written by another instance:
 * <pre>
 * var SharedFileUtils = com.twinsoft.convertigo.engine.util.SharedFileUtils;
 * if (!SharedFileUtils.awaitVisible(path)) {
 *     // still missing after the default timeout
 * }
 * // or wait for the version written by the other instance, when its SHA-256 is known
 * SharedFileUtils.awaitVisible(path, 0, -1, sha256, 5000);
 * </pre>
 */
public final class SharedFileUtils {
	/** Default maximal wait, in milliseconds. */
	public static final long DEFAULT_TIMEOUT = 3000L;

	private static final long FIRST_PAUSE = 50L;
	private static final long MAX_PAUSE = 500L;

	private SharedFileUtils() {
	}

	/**
	 * Waits until the file is visible, at most {@link #DEFAULT_TIMEOUT} milliseconds.
	 *
	 * @param path the absolute path of the file
	 * @return true if the file is visible
	 */
	public static boolean awaitVisible(String path) {
		return awaitVisible(path, 0L, -1L, null, DEFAULT_TIMEOUT);
	}

	/**
	 * Waits until the file is visible.
	 *
	 * @param path the absolute path of the file
	 * @param timeout the maximal wait in milliseconds; with 0, the directories are listed and the file checked again
	 * once, without waiting
	 * @return true if the file is visible
	 */
	public static boolean awaitVisible(String path, long timeout) {
		return awaitVisible(path, 0L, -1L, null, timeout);
	}

	/**
	 * Waits until the file is visible and as expected.
	 *
	 * @param path the absolute path of the file
	 * @param minLastModified the minimal last modification time, in milliseconds since the epoch, or 0 for any; the
	 * time is set by the instance that wrote the file, with its own clock
	 * @param size the expected size in bytes, or -1 for any
	 * @param sha256 the expected SHA-256 of the content in hexadecimal, as returned by {@link #sha256(String)}, or
	 * null for any
	 * @param timeout the maximal wait in milliseconds; with 0, the directories are listed and the file checked again
	 * once, without waiting
	 * @return true if the file is visible and as expected
	 */
	public static boolean awaitVisible(String path, long minLastModified, long size, String sha256, long timeout) {
		var file = Path.of(path).toAbsolutePath();
		if (matches(file, minLastModified, size, sha256)) {
			return true;
		}

		var start = System.nanoTime();
		var pause = FIRST_PAUSE;
		boolean matches;
		while (true) {
			refresh(file);
			matches = matches(file, minLastModified, size, sha256);
			var remaining = timeout - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
			if (matches || remaining <= 0) {
				break;
			}
			try {
				Thread.sleep(Math.min(pause, remaining));
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			}
			pause = Math.min(pause * 2, MAX_PAUSE);
		}

		if (Engine.logEngine != null) {
			var elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
			if (matches) {
				Engine.logEngine.debug("Shared file " + file + " visible after " + elapsed + " ms");
			} else if (timeout > 0) {
				Engine.logEngine.warn("Shared file " + file + " still " + (Files.exists(file) ? "not as expected" : "missing") + " after " + elapsed + " ms");
			} else {
				Engine.logEngine.debug("Shared file " + file + " " + (Files.exists(file) ? "not as expected" : "missing"));
			}
		}
		return matches;
	}

	/**
	 * Returns the SHA-256 of the content of a file, as expected by
	 * {@link #awaitVisible(String, long, long, String, long)}.
	 *
	 * @param path the absolute path of the file
	 * @return the SHA-256 in lowercase hexadecimal, or null if the file is missing
	 * @throws IOException if the file cannot be read
	 */
	public static String sha256(String path) throws IOException {
		return sha256(Path.of(path));
	}

	private static String sha256(Path file) throws IOException {
		try (InputStream input = Files.newInputStream(file)) {
			return DigestUtils.sha256Hex(input);
		} catch (NoSuchFileException e) {
			return null;
		}
	}

	private static boolean matches(Path file, long minLastModified, long size, String sha256) {
		try {
			var attributes = Files.readAttributes(file, BasicFileAttributes.class);
			return (minLastModified <= 0 || attributes.lastModifiedTime().toMillis() >= minLastModified)
					&& (size < 0 || attributes.size() == size)
					&& (sha256 == null || sha256.equalsIgnoreCase(sha256(file)));
		} catch (IOException e) {
			return false;
		}
	}

	/**
	 * Lists the directories from the nearest existing ancestor down to the file: the storage client then asks the
	 * storage for the names it had cached as missing.
	 */
	private static void refresh(Path file) {
		var missing = new ArrayDeque<Path>();
		var directory = file.getParent();
		while (directory != null && !Files.isDirectory(directory)) {
			missing.push(directory);
			directory = directory.getParent();
		}
		while (directory != null) {
			refreshDirectory(directory);
			directory = missing.poll();
			if (directory != null && !Files.isDirectory(directory)) {
				break;
			}
		}
	}

	/**
	 * Lists a directory, so that the files just created there by another instance are seen: the storage client then
	 * asks the storage for the names it had cached as missing. A directory that cannot be listed is ignored.
	 *
	 * @param path the absolute path of the directory
	 */
	public static void refreshDirectory(String path) {
		refreshDirectory(Path.of(path));
	}

	private static void refreshDirectory(Path directory) {
		try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
			for (var iterator = entries.iterator(); iterator.hasNext(); iterator.next()) {
			}
		} catch (Exception e) {
			// the next check tells whether the file is visible
		}
	}
}
