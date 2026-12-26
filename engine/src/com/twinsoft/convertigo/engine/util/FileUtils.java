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

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileFilter;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.net.MalformedURLException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.twinsoft.convertigo.engine.Engine;


@SuppressWarnings("deprecation")
public class FileUtils extends org.apache.commons.io.FileUtils {
	private static final int BUFFER_SIZE = 4096;
	public static final boolean isCaseSensitive = !Engine.isWindows();
	private static final int ASYNC_DELETE_RETRY_DELAY = 2000;
	private static final int ASYNC_DELETE_MAX_RETRIES = 5;
	// a tree of at most this number of entries is removed in Java, faster than by starting a process
	private static final int DELETE_IN_JAVA_MAX_ENTRIES = 1000;
	private static final Object asyncDeleteMutex = new Object();
	private static final Queue<File> asyncDeleteQueue = new ConcurrentLinkedQueue<>();
	private static Thread asyncDeleteThread;

	private static Pattern CrlfPattern = Pattern.compile("\\r\\n");
	public static final String UTF8_BOM = new String(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, StandardCharsets.UTF_8);

	public static void mergeDirectories(File srcDir, File destDir) throws IOException {
		mergeDirectories(srcDir, destDir, true);
	}

	public static void mergeDirectories(File srcDir, File destDir, boolean preserveFileDate) throws IOException {
		File[] files = srcDir.listFiles();
		if (files == null) { // null if security restricted
			throw new IOException("Failed to list contents of " + srcDir);
		}
		if (destDir.exists()) {
			if (destDir.isDirectory() == false) {
				throw new IOException("Destination '" + destDir + "' exists but is not a directory");
			}
		} else {
			if (destDir.mkdirs() == false) {
				throw new IOException("Destination '" + destDir + "' directory cannot be created");
			}
			String message = "> Directory '" + destDir + "' created";
			if (Engine.logEngine != null) {
				Engine.logEngine.info(message);
			} else {
				System.out.println(message);
			}
		}
		if (destDir.canWrite() == false) {
			throw new IOException("Destination '" + destDir + "' cannot be written to");
		}
		for (File file : files) {
			File copiedFile = new File(destDir, file.getName());
			if (file.isDirectory()) {
				mergeDirectories(file, copiedFile, preserveFileDate);
			} else {
				if (!copiedFile.exists()) {
					FileUtils.copyFile(file, copiedFile, preserveFileDate);
					String message = "+ File '" + file + "' copied from " + srcDir;
					System.out.println(message);
					if (Engine.logEngine != null) {
						Engine.logEngine.info(message);
					}
				}
			}
		}
	}

	public static boolean isCRLF() {
		return System.getProperty("line.separator").contains("\r\n");
	}

	public static String CrlfToLf(String content) {
		return CrlfPattern.matcher(content).replaceAll("\n");
	}

	public static void saveProperties(Map<String, String> map, File file, String encoding) throws IOException {
		PrintStream ps = new PrintStream(file, encoding);
		for (Entry<String, String> entry : map.entrySet()) {
			ps.println(entry.getKey());
			ps.println(entry.getValue());
			ps.println();
		}
		ps.close();
	}

	public static void loadProperties(Map<String, String> map, File file, String encoding) throws IOException {
		BufferedReader br = null;
		try {
			br = new BufferedReader(new InputStreamReader(new FileInputStream(file), encoding));
			String key = null;
			String line;
			int cpt = 1;
			while ((line = br.readLine()) != null) {
				if (line.length() != 0) {
					if (cpt % 3 == 1) {
						key = line;
					} else if (cpt % 3 == 2) {
						map.put(key, line);
					} else {
						throw new IOException("The line number " + cpt + " must be empty (" + line + ")");
					}
				} else {
					if (cpt % 3 != 0) {
						throw new IOException("The line number " + cpt + " must not be empty (last key =" + key + ")");
					}
				}
				cpt++;
			}
		} finally {
			if (br != null) br.close();
		}
	}

	public static String toUriString(File file) throws MalformedURLException {
		String fileUrl = file.toURI().toURL().toString();
		return fileUrl;
	}

	public static String createTmpFileWithUTF8Data(String parentPath, String childPath, String content) throws FileNotFoundException, IOException {
		File tempEditorFile = new File(parentPath, childPath);
		try (OutputStreamWriter osw = new OutputStreamWriter(new FileOutputStream(tempEditorFile), StandardCharsets.UTF_8)) {
			osw.append(content);
		}
		return tempEditorFile.getName();
	}

	public static boolean createFolderIfNotExist(String parent, String child) {
		File privateFolder = new File(parent, child);
		if (!privateFolder.exists()) {
			return privateFolder.mkdir();
		}
		return false;
	}

	public static void deleteDirectory(File dir) throws IOException {
		if (dir.exists()) {
			if (dir.isDirectory()) {
				if (Engine.isWindows()) {
					deleteWindowsDirectory(dir);
					return;
				}
				// the external command is kept for large trees, as the node_modules of a build
				if (deleteSmallDirectory(dir, DELETE_IN_JAVA_MAX_ENTRIES)) {
					return;
				}
				int code = -1;
				ProcessBuilder pb;
				try {
					pb = new ProcessBuilder("rm", "-rf", dir.getCanonicalPath());
					code = pb.inheritIO().start().waitFor();
				} catch (Exception e) {
				}

				if (code == -1) {
					try {
						Thread.sleep(500);
						pb = new ProcessBuilder("rm", "-rf", dir.getCanonicalPath());
						code = pb.inheritIO().start().waitFor();
					} catch (Exception e) {
					}
				}

				if (code != 0 || dir.exists()) {
					// the entries of a read-only folder cannot be removed, as a folder copied from an archive or a
					// package: the folders become writable first, else each attempt fails again on the whole tree
					makeFoldersWritable(dir);
					org.apache.commons.io.FileUtils.deleteDirectory(dir);
				}
				if (dir.exists()) {
					org.apache.commons.io.FileUtils.forceDelete(dir);
				}
			}
		}
	}

	/**
	 * Replaces a file by a temporary one of the same folder, at once. On Windows, a file cannot be replaced while a program
	 * reads it (the engine, an antivirus, an indexer): it is tried again for half a second.
	 */
	public static void replaceFile(Path temporary, Path target) throws IOException {
		for (int i = 0;; i++) {
			try {
				try {
					Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
				} catch (AtomicMoveNotSupportedException e) {
					Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
				}
				return;
			} catch (AccessDeniedException e) {
				if (i == 10 || File.separatorChar != '\\') {
					throw e;
				}
				try {
					Thread.sleep(50);
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					throw e;
				}
			}
		}
	}

	private static void makeFoldersWritable(File dir) {
		try (var paths = Files.walk(dir.toPath())) {
			paths.filter(Files::isDirectory).forEach(path -> path.toFile().setWritable(true, true));
		} catch (Exception e) {
			// best effort: the deletion tells what remains
		}
	}

	public static boolean deleteQuietly(File f) {
		if (f != null && f.isDirectory()) {
			try {
				FileUtils.deleteDirectory(f);
				return true;
			} catch (Exception e) {
				if (Engine.isWindows()) {
					// Commons IO would clean the target of a link or a junction that cannot be removed
					return false;
				}
			}
		}
		return org.apache.commons.io.FileUtils.deleteQuietly(f);
	}

	/**
	 * Removes in Java a tree of at most maxEntries entries, as the upload folder of a request. Returns false when the
	 * tree is larger, cannot be listed, holds a folder that is not a plain one (a junction), or an entry cannot be
	 * removed: nothing is removed in the first cases, and the caller removes what remains another way.
	 */
	static boolean deleteSmallDirectory(File dir, int maxEntries) {
		// the entries of a folder are listed before it, in their removal order; links are not followed
		var entries = new ArrayList<Path>();
		try {
			// the canonical path, as the external command
			var root = dir.getCanonicalFile().toPath();
			Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
				@Override
				public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attrs) throws IOException {
					if (attrs.isOther()) {
						throw new IOException("Not a plain folder: " + path);
					}
					return FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) throws IOException {
					return add(path);
				}

				@Override
				public FileVisitResult postVisitDirectory(Path path, IOException e) throws IOException {
					if (e != null) {
						throw e;
					}
					return add(path);
				}

				private FileVisitResult add(Path path) throws IOException {
					if (entries.size() >= maxEntries) {
						throw new IOException("More than " + maxEntries + " entries: " + root);
					}
					entries.add(path);
					return FileVisitResult.CONTINUE;
				}
			});
			for (var path : entries) {
				try {
					Files.deleteIfExists(path);
				} catch (AccessDeniedException e) {
					// a read-only entry (Windows) or an entry of a read-only folder of the tree: made writable first
					if (!path.equals(root)) {
						path.getParent().toFile().setWritable(true, true);
					}
					if (!Files.isSymbolicLink(path)) {
						path.toFile().setWritable(true, true);
					}
					Files.deleteIfExists(path);
				}
			}
			return true;
		} catch (IOException e) {
			return false;
		}
	}

	/**
	 * Removes a folder of Windows in Java: cmd.exe replaces the %NAME% of a path by the value of a variable and takes
	 * its "&" for the end of a command, another folder would then be removed. Links and junctions are removed, not
	 * followed. What cannot be removed is tried once more, as a file held for an instant by an antivirus.
	 */
	private static void deleteWindowsDirectory(File dir) throws IOException {
		var root = dir.getAbsoluteFile().toPath();
		var failure = deleteTree(root);
		if (failure != null) {
			try {
				Thread.sleep(500);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw failure;
			}
			failure = deleteTree(root);
			if (failure != null) {
				throw failure;
			}
		}
	}

	/** Removes all that can be, and returns the first failure or null. */
	private static IOException deleteTree(Path root) throws IOException {
		var failure = new IOException[1];
		Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
			@Override
			public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attrs) {
				if (attrs.isOther()) {
					// a junction is removed as an empty folder, a folder of a cloud drive is visited
					try {
						Files.delete(path);
						return FileVisitResult.SKIP_SUBTREE;
					} catch (DirectoryNotEmptyException e) {
						return FileVisitResult.CONTINUE;
					} catch (IOException e) {
						return failed(e, FileVisitResult.SKIP_SUBTREE);
					}
				}
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) {
				return delete(path);
			}

			@Override
			public FileVisitResult visitFileFailed(Path path, IOException e) {
				return failed(e, FileVisitResult.CONTINUE);
			}

			@Override
			public FileVisitResult postVisitDirectory(Path path, IOException e) {
				return e == null ? delete(path) : failed(e, FileVisitResult.CONTINUE);
			}

			private FileVisitResult delete(Path path) {
				try {
					try {
						Files.deleteIfExists(path);
					} catch (AccessDeniedException e) {
						// a read-only entry
						Files.setAttribute(path, "dos:readonly", false, LinkOption.NOFOLLOW_LINKS);
						Files.deleteIfExists(path);
					}
				} catch (IOException e) {
					return failed(e, FileVisitResult.CONTINUE);
				}
				return FileVisitResult.CONTINUE;
			}

			private FileVisitResult failed(IOException e, FileVisitResult result) {
				if (failure[0] == null && !(e instanceof NoSuchFileException)) {
					failure[0] = e;
				}
				return result;
			}
		});
		return failure[0];
	}

	public static void deleteAsync(File file) {
		if (file == null) {
			return;
		}

		try {
			file = file.getCanonicalFile();
		} catch (IOException e) {
			file = file.getAbsoluteFile();
		}

		asyncDeleteQueue.offer(file);
		Engine.logEngine.info("Queued asynchronous deletion for \"" + file.getAbsolutePath() + "\"");
		checkAsyncDelete();
	}

	public static void destroyDeleteAsync() {
		synchronized (asyncDeleteMutex) {
			asyncDeleteQueue.clear();
			if (asyncDeleteThread != null) {
				asyncDeleteThread.interrupt();
				asyncDeleteThread = null;
			}
		}
	}

	private static void checkAsyncDelete() {
		synchronized (asyncDeleteMutex) {
			if (asyncDeleteThread != null) {
				return;
			}
			asyncDeleteThread = new Thread(FileUtils::runAsyncDelete);
			asyncDeleteThread.setName("ConvertigoAsyncDelete");
			asyncDeleteThread.setDaemon(true);
			asyncDeleteThread.start();
		}
	}

	private static void runAsyncDelete() {
		Log4jHelper.mdcClear();
		var retry = ASYNC_DELETE_MAX_RETRIES;
		var exhausted = false;
		try {
			File file;
			while ((file = asyncDeleteQueue.peek()) != null) {
				try {
					hardDelete(file);
					asyncDeleteQueue.poll();
					retry = ASYNC_DELETE_MAX_RETRIES;
				} catch (Exception e) {
					asyncDeleteQueue.poll();
					asyncDeleteQueue.offer(file);
					if (--retry <= 0) {
						exhausted = true;
						Engine.logEngine.warn("Asynchronous deletion exhausted retries for \"" + file.getAbsolutePath() + "\"", e);
						return;
					}
					Engine.logEngine.debug("Retrying asynchronous deletion for \"" + file.getAbsolutePath() + "\" (" + retry + " retries left)", e);
					Thread.sleep(ASYNC_DELETE_RETRY_DELAY);
				}
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} finally {
			synchronized (asyncDeleteMutex) {
				asyncDeleteThread = null;
			}
			if (!exhausted && !asyncDeleteQueue.isEmpty()) {
				checkAsyncDelete();
			}
		}
	}

	private static void hardDelete(File file) throws IOException {
		if (file == null || !file.exists()) {
			return;
		}
		if (file.isDirectory()) {
			deleteDirectory(file);
			if (file.exists()) {
				throw new IOException("Unable to delete the directory \"" + file.getAbsolutePath() + "\".");
			}
			return;
		}
		if (!file.delete() && file.exists()) {
			throw new IOException("Unable to delete the file \"" + file.getAbsolutePath() + "\".");
		}
	}

	private static final Pattern incrementFilenamePattern = Pattern.compile("(.*?)(?:(_)(\\d+))?(?:(\\.\\w*?)(\\d+)?)?$");
	public static File incrementFilename(File file) {
		while (file.exists()) {
			String filename = file.getName();
			Matcher matcher = incrementFilenamePattern.matcher(filename);
			if (matcher.matches()) {
				filename = matcher.group(1);
				if (matcher.group(5) != null) {
					String cpt = org.apache.commons.lang3.StringUtils.leftPad(Integer.toString(Integer.parseInt(matcher.group(5)) + 1), matcher.group(5).length(), '0');
					if (matcher.group(2) != null) {
						filename += matcher.group(2) + matcher.group(3);
					}
					filename += matcher.group(4) + cpt;
				} else {
					if (matcher.group(3) != null) {
						String cpt = org.apache.commons.lang3.StringUtils.leftPad(Integer.toString(Integer.parseInt(matcher.group(3)) + 1), matcher.group(3).length(), '0');
						filename += matcher.group(2) + cpt;
					} else {
						filename += "_1";
					}
					if (matcher.group(4) != null) {
						filename += matcher.group(4);
					}
				}
			} else {
				break;
			}

			file = new File(file.getParentFile(), filename);
		}
		return file;
	}

	public static String removeBOM(String str) {
		if (str != null && str.startsWith(UTF8_BOM)) {
			str = str.substring(1);
		}
		return str;
	}

	public static FileInputStream newFileInputStreamSkipBOM(File file) throws IOException {
		FileInputStream fis = new FileInputStream(file);
		try {
			byte[] buf = new byte[3];
			if (fis.read(buf) == buf.length && new String(buf, StandardCharsets.UTF_8).equals(UTF8_BOM)) {
				return fis;
			}
		} catch (Exception e) {
		}
		try {
			fis.close();
		} catch (Exception e) {
		}
		fis = new FileInputStream(file);
		return fis;
	}

	public static boolean fileExistsWithExactCase(File file) {
		if (!file.exists()) {
			return false;
		}
		if (isCaseSensitive) {
			return true;
		}
		
		var parent = file.getParentFile();
		if (parent == null) {
			return false;
		}

		var targetName = file.getName();
		var files = parent.list();
		if (files == null) {
			return false;
		}

		for (var name : files) {
			if (name.equals(targetName)) {
				return true;
			}
		}
		return false;
	}
	
	public static boolean areFilesIdentical(File file, String newContent, Charset charset) throws IOException {
		if (file == null || !fileExistsWithExactCase(file)) {
			return false;
		}
		
		try (var fileStream = new BufferedInputStream(new FileInputStream(file));
				InputStream contentStream = new ByteArrayInputStream(newContent.getBytes(charset))) {

			byte[] fileBuffer = new byte[BUFFER_SIZE];
			byte[] contentBuffer = new byte[BUFFER_SIZE];

			int fileRead, contentRead;
			while ((fileRead = fileStream.read(fileBuffer)) != -1) {
				contentRead = contentStream.read(contentBuffer);

				if (contentRead != fileRead || Arrays.compare(fileBuffer, 0, fileRead, contentBuffer, 0, contentRead) != 0) {
					return false;
				}
			}
			return contentStream.read() == -1;
		}
	}

	public static void writeFile(File file, String content, Charset charset) throws IOException {
		if (areFilesIdentical(file, content, charset)) {
			return;
		}
		Files.createDirectories(file.toPath().getParent());
		if (!isCaseSensitive) {
			FileUtils.deleteQuietly(file);
		}
		Files.writeString(file.toPath(), content, charset);
	}

	public static Set<File> indexExistingFiles(File rootDir) {
		if (rootDir == null) {
			return null;
		}
		var files = new HashSet<File>();
		if (rootDir.exists() && rootDir.isDirectory()) {
			try (var paths = Files.walk(rootDir.toPath())) {
				paths.filter(Files::isRegularFile).map(Path::toFile).forEach(files::add);
			} catch (IOException e) {
				e.printStackTrace();
			}
		}
		return files;
	}
	
	public static boolean checkSameFiles(File srcFile, File destFile, boolean lazy) throws IOException {
		if (srcFile.exists() && destFile.exists()) {
			var last = srcFile.lastModified();
			if (lazy && last == destFile.lastModified() && srcFile.length() == destFile.length()) {
				return true;
			}
			if (Files.mismatch(srcFile.toPath(), destFile.toPath()) == -1) {
				if (destFile.lastModified() != last) {
					destFile.setLastModified(last);
				}
				return true;
			}
		}
		return false;
	}

	public static boolean copyFileIfNeeded(File srcFile, File destFile, Set<File> existingFiles) throws IOException {
		if (existingFiles != null) {
			existingFiles.remove(destFile);
		}
		if (checkSameFiles(srcFile, destFile, false)) {
			return false;
		}

		Files.copy(srcFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
		return true;
	}


	public static boolean copyDirectoryOptimized(File srcDir, File destDir, Set<File> existingFiles) throws IOException {
		return copyDirectoryOptimized(srcDir, destDir, p -> true, existingFiles);
	}

	public static boolean copyDirectoryOptimized(File srcDir, File destDir, FileFilter filter, Set<File> existingFiles) throws IOException {
		if (!srcDir.exists()) {
			return false;
		}

		destDir.mkdirs();

		var files = srcDir.listFiles(filter);
		if (files == null || files.length == 0) {
			return false;
		}
		
		var copied = false;
		for (var srcFile : files) {
			var destFile = new File(destDir, srcFile.getName());

			if (srcFile.isDirectory()) {
				copied |= copyDirectoryOptimized(srcFile, destFile, filter, existingFiles);
			} else {
				copied |= copyFileIfNeeded(srcFile, destFile, existingFiles);
			}
		}
		return copied;
	}

	public static boolean deleteWithParents(File file) {
		if (file.delete()) {
			return deleteWithParents(file.getParentFile());
		}
		return false;
	}

	public static void deleteFiles(Set<File> existingFiles) {
		if (existingFiles != null) {
			for (var file : existingFiles) {
				deleteWithParents(file);
			}
		}
	}
}
