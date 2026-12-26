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
 * MERCHANTABILITY  or  FITNESS  FOR  A  PARTICULAR  PURPOSE.  See
 * the GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public
 * License along with this program;
 * if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.engine.util;

import static org.junit.Assert.*;

import java.io.*;
import java.nio.file.*;
import java.security.KeyStore;

import org.apache.log4j.Logger;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.engine.*;

/** Files as Windows handles them: cmd.exe, open files, long paths, refused names. */
public class WindowsFilesTest {
	@Rule public TemporaryFolder folder = new TemporaryFolder();

	@Before public void setUp() {
		Engine.logEngine = Logger.getLogger("windows-files-test");
		Engine.logCertificateManager = Logger.getLogger("windows-files-test");
	}

	private static void fill(File dir, int files) throws IOException {
		dir.mkdirs();
		for (int i = 0; i < files; i++) Files.writeString(new File(dir, "f" + i).toPath(), "x");
	}

	/** cmd.exe takes the "&" for the end of the command, here after "R" */
	@Test public void aLargeFolderUnderANameWithAnAmpersandIsRemovedAlone() throws Exception {
		var neighbour = new File(folder.getRoot(), "R");
		fill(neighbour, 3);
		var large = new File(folder.getRoot(), "R&D/large");
		fill(large, 1100);
		FileUtils.deleteDirectory(large);
		assertFalse("the folder is removed", large.exists());
		assertTrue("the neighbour R is kept", new File(neighbour, "f0").exists());
	}

	/** cmd.exe replaces the name by the value of the variable, here Windows_NT */
	@Test public void aLargeFolderNamedAsAVariableIsRemovedAlone() throws Exception {
		var neighbour = new File(folder.getRoot(), "Windows_NT/large");
		fill(neighbour, 3);
		var large = new File(folder.getRoot(), "%OS%/large");
		fill(large, 1100);
		FileUtils.deleteDirectory(large);
		assertFalse("the folder is removed", large.exists());
		assertTrue("the neighbour is kept", new File(neighbour, "f0").exists());
	}

	@Test public void aLargeFolderWithReadOnlyFilesIsRemoved() throws Exception {
		var large = new File(folder.getRoot(), "repository");
		fill(large, 1100);
		// as the objects of a Git repository
		assertTrue(new File(large, "f7").setReadOnly());
		FileUtils.deleteDirectory(large);
		assertFalse(large.exists());
	}

	@Test public void aFileInUseIsToldAndTheOthersAreRemoved() throws Exception {
		Assume.assumeTrue("an open file can be removed elsewhere", Engine.isWindows());
		var dir = new File(folder.getRoot(), "used");
		fill(dir, 5);
		try (var used = new FileInputStream(new File(dir, "f2"))) {
			assertThrows(IOException.class, () -> FileUtils.deleteDirectory(dir));
			assertArrayEquals(new String[] {"f2"}, dir.list());
		}
		FileUtils.deleteDirectory(dir);
		assertFalse(dir.exists());
	}

	@Test public void aLargeFolderWithSpacesAndAccentsIsRemoved() throws Exception {
		var large = new File(folder.getRoot(), "Projets \u00e9t\u00e9 & co (1)/gros dossier");
		fill(large, 1100);
		FileUtils.deleteDirectory(large);
		assertFalse(large.exists());
	}

	@Test public void aLargeFolderWithPathsOverTheLimitIsRemoved() throws Exception {
		var large = new File(folder.getRoot(), "long");
		var deep = large;
		for (int i = 0; i < 12; i++) deep = new File(deep, "un-nom-de-dossier-assez-long-" + i);
		fill(deep, 1100);
		assertTrue(deep.getPath().length() > 300);
		// the folder to remove has itself a long path
		FileUtils.deleteDirectory(deep);
		assertFalse(deep.exists());
		assertTrue(deep.getParentFile().exists());
		fill(deep, 1100);
		FileUtils.deleteDirectory(large);
		assertFalse(large.exists());
	}

	@Test public void aJunctionIsRemovedWithoutItsTarget() throws Exception {
		Assume.assumeTrue("junctions are of Windows", Engine.isWindows());
		var target = new File(folder.getRoot(), "target");
		fill(target, 3);
		for (int count : new int[] {5, 1100}) {
			var dir = new File(folder.getRoot(), "junction" + count);
			fill(dir, count);
			assertEquals(0, new ProcessBuilder("cmd.exe", "/C", "mklink", "/J", new File(dir, "j").getPath(), target.getPath())
					.redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor());
			FileUtils.deleteDirectory(dir);
			assertFalse(dir.exists());
			assertTrue("target kept, " + count, new File(target, "f0").exists());
		}
		var junction = new File(folder.getRoot(), "itself");
		assertEquals(0, new ProcessBuilder("cmd.exe", "/C", "mklink", "/J", junction.getPath(), target.getPath())
				.redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor());
		FileUtils.deleteDirectory(junction);
		assertFalse(junction.exists());
		assertTrue("target kept", new File(target, "f0").exists());
	}

	/** the removal of the link itself is refused by its read-only parent: its target must be left as it is */
	@Test public void aLinkThatCannotBeRemovedKeepsItsTarget() throws Exception {
		Assume.assumeFalse("Windows has no read-only folder", Engine.isWindows());
		var target = new File(folder.getRoot(), "neighbour");
		fill(target, 3);
		var parent = folder.newFolder("parent");
		var link = new File(parent, "link");
		Files.createSymbolicLink(link.toPath(), target.toPath());
		var logger = Engine.logDatabaseObjectManager;
		var name = System.getProperty("os.name");
		Engine.logDatabaseObjectManager = Logger.getLogger("windows-files-test");
		assertTrue(parent.setWritable(false, false));
		System.setProperty("os.name", "Windows");
		try {
			var removed = FileUtils.deleteQuietly(link);
			assertEquals("target kept by deleteQuietly", 3, target.list().length);
			assertEquals(removed, !Files.isSymbolicLink(link.toPath()));
			if (!removed) {
				assertThrows(Exception.class, () -> DatabaseObjectsManager.deleteDir(link));
				assertEquals("target kept by deleteDir", 3, target.list().length);
			}
		} finally {
			System.setProperty("os.name", name);
			parent.setWritable(true, false);
			Engine.logDatabaseObjectManager = logger;
		}
	}

	@Test public void aCheckedCertificateCanBeRemoved() throws Exception {
		var file = new File(folder.getRoot(), "client.p12");
		var store = KeyStore.getInstance("pkcs12");
		store.load(null, null);
		try (var out = new FileOutputStream(file)) { store.store(out, "secret".toCharArray()); }
		assertTrue(CertificateManager.checkCertificatePassword("client", file.getPath(), "secret"));
		assertTrue("as the Remove service", file.delete());
	}

	@Test public void anArchiveKeepsAccentsSpacesAndLongPaths() throws Exception {
		var project = new File(folder.getRoot(), "Projet \u00e9");
		var deep = new File(project, "DisplayObjects");
		for (int i = 0; i < 9; i++) deep = new File(deep, "un nom de dossier \u00e9t\u00e9 " + i + " assez long");
		deep.mkdirs();
		Files.writeString(new File(deep, "\u00e0 \u65e5\u672c & 100%.txt").toPath(), "ok");
		assertTrue(deep.getPath().length() > 300);
		var car = new File(folder.getRoot(), "Projet \u00e9.car");
		ZipUtils.makeZip(car.getPath(), project.getPath(), "P");
		var out = new File(folder.getRoot(), "sortie \u00e9");
		ZipUtils.expandZip(car.getPath(), out.getPath(), "P");
		var back = new File(out, project.toPath().relativize(deep.toPath()) + "/\u00e0 \u65e5\u672c & 100%.txt");
		assertEquals("ok", Files.readString(back.toPath()));
	}

	/** names that macOS and Linux accept: the other files of the project must be there */
	@Test public void anEntryWithANameWindowsRefusesIsSkippedAlone() throws Exception {
		for (var name : new String[] {"a:b.txt", "what?.txt", "a|b.txt", "D:\\out.txt"}) {
			var car = new File(folder.getRoot(), "names.car");
			try (var zip = new java.util.zip.ZipOutputStream(new FileOutputStream(car))) {
				for (var entry : new String[] {"P/before.txt", "P/" + name, "P/after.txt"}) {
					zip.putNextEntry(new java.util.zip.ZipEntry(entry));
					zip.write(1);
				}
			}
			var out = folder.newFolder();
			ZipUtils.expandZip(car.getPath(), out.getPath(), "P");
			assertTrue(name, new File(out, "after.txt").exists());
		}
	}
}
