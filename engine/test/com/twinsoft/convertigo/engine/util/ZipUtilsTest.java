package com.twinsoft.convertigo.engine.util;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.log4j.Logger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.engine.Engine;

public class ZipUtilsTest {
	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	@Test
	public void preservesProjectStateForCaseVariantsOfExcludedFolders() throws Exception {
		Engine.logEngine = Logger.getLogger("zip-test");
		var archive = folder.newFile("variants.car").toPath();
		var target = folder.newFolder("variants-target").toPath();
		try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
			for (String name : new String[] {"Demo/_Private/new.txt", "Demo/_DATA/new.txt", "Demo/normal.txt"}) {
				zip.putNextEntry(new ZipEntry(name));
				zip.write(new byte[] {1});
				zip.closeEntry();
			}
		}
		ZipUtils.expandZip(archive.toString(), target.toString(), "Demo");
		assertFalse(Files.exists(target.resolve("_Private")));
		assertFalse(Files.exists(target.resolve("_DATA")));
		assertTrue(Files.exists(target.resolve("normal.txt")));
	}

	@Test
	public void flushesBinaryEntriesAcrossOutputBufferBoundaries() throws Exception {
		Engine.logEngine = Logger.getLogger("zip-test");
		var archive = folder.newFile("binary.car").toPath();
		var target = folder.newFolder("binary-target").toPath();
		var content = new byte[150_001];
		new java.util.Random(42).nextBytes(content);
		try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
			zip.putNextEntry(new ZipEntry("Demo/content.bin"));
			zip.write(content);
			zip.closeEntry();
			zip.putNextEntry(new ZipEntry("Demo/empty.bin"));
			zip.closeEntry();
		}
		ZipUtils.expandZip(archive.toString(), target.toString(), "Demo");
		assertArrayEquals(content, Files.readAllBytes(target.resolve("content.bin")));
		assertEquals(0, Files.size(target.resolve("empty.bin")));
	}

	@Test
	public void extractsSharedDirectoriesAndReplacesExistingFiles() throws Exception {
		Engine.logEngine = Logger.getLogger("zip-test");
		var archive = folder.newFile("project.car").toPath();
		var target = folder.newFolder("target").toPath();
		try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
			for (String name : new String[] { "a.txt", "b.txt" }) {
				zip.putNextEntry(new ZipEntry("Demo/nested/" + name));
				zip.write(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
				zip.closeEntry();
			}
		}
		for (int pass = 0; pass < 2; pass++) {
			ZipUtils.expandZip(archive.toString(), target.toString(), "Demo");
			assertEquals("a.txt", Files.readString(target.resolve("nested/a.txt")));
			assertEquals("b.txt", Files.readString(target.resolve("nested/b.txt")));
			Files.writeString(target.resolve("nested/a.txt"), "old content");
		}
	}

	@Test
	public void skipsEntriesThatClimbOutOfTheTargetDirectory() throws Exception {
		var target = folder.newFolder("climb", "target").toPath();
		expand(target, "Demo/kept.txt", "Demo/../escaped.txt", "Demo/nested/../../../escaped-deep.txt");
		assertEquals("Demo/kept.txt", Files.readString(target.resolve("kept.txt")));
		assertFalse(Files.exists(target.resolveSibling("escaped.txt")));
		assertFalse(Files.exists(target.getParent().resolveSibling("escaped-deep.txt")));
	}

	@Test
	public void keepsAnAbsoluteEntryNameInsideTheTargetDirectory() throws Exception {
		var outside = folder.newFolder("absolute-outside").toPath().resolve("absolute.txt");
		var target = folder.newFolder("absolute-target").toPath();
		// without the letter of a Windows drive
		var name = "/" + outside.getRoot().relativize(outside).toString().replace('\\', '/');
		expand(target, "Demo/kept.txt", "Demo/" + name);
		assertEquals("Demo/kept.txt", Files.readString(target.resolve("kept.txt")));
		assertFalse(Files.exists(outside));
		assertTrue(Files.isRegularFile(Path.of(target + name)));
	}

	@Test
	public void skipsEntriesWrittenThroughALinkToAnOutsideDirectory() throws Exception {
		var outside = folder.newFolder("link-outside").toPath();
		var target = folder.newFolder("link-target").toPath();
		Files.createSymbolicLink(target.resolve("linked"), outside);
		expand(target, "Demo/kept.txt", "Demo/linked/escaped.txt");
		assertEquals("Demo/kept.txt", Files.readString(target.resolve("kept.txt")));
		assertFalse(Files.exists(outside.resolve("escaped.txt")));
	}

	private void expand(Path target, String... entries) throws Exception {
		Engine.logEngine = Logger.getLogger("zip-test");
		var archive = Files.createTempFile(folder.getRoot().toPath(), "traversal-", ".car");
		try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
			for (String entry : entries) {
				zip.putNextEntry(new ZipEntry(entry));
				zip.write(entry.getBytes(java.nio.charset.StandardCharsets.UTF_8));
				zip.closeEntry();
			}
		}
		ZipUtils.expandZip(archive.toString(), target.toString(), "Demo");
	}

	@Test
	public void preservesProjectStateWhenApplyingPrefixedEntries() throws Exception {
		var target = folder.newFolder("state-target").toPath();
		Files.createDirectory(target.resolve("_private"));
		Files.createDirectory(target.resolve("_data"));
		Files.writeString(target.resolve("_private/state.txt"), "keep private state");
		Files.writeString(target.resolve("_data/state.txt"), "keep data state");
		expand(target, "Demo/_private/state.txt", "Demo/_data/state.txt",
				"Demo/./_private/added.txt", "Demo/public/../_data/added.txt", "Demo/_private-assets/kept.txt");
		assertEquals("keep private state", Files.readString(target.resolve("_private/state.txt")));
		assertEquals("keep data state", Files.readString(target.resolve("_data/state.txt")));
		assertFalse(Files.exists(target.resolve("_private/added.txt")));
		assertFalse(Files.exists(target.resolve("_data/added.txt")));
		assertTrue(Files.isRegularFile(target.resolve("_private-assets/kept.txt")));
	}

	@Test
	public void appliesProjectStateExclusionsWithoutAnArchivePrefix() throws Exception {
		Engine.logEngine = Logger.getLogger("zip-test");
		var archive = folder.newFile("flat.car").toPath();
		var target = folder.newFolder("flat-target").toPath();
		try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
			for (var name : new String[] { "_private/state.txt", "_data/state.txt", "assets/kept.txt" }) {
				zip.putNextEntry(new ZipEntry(name));
				zip.write(new byte[] { 1 });
				zip.closeEntry();
			}
		}
		ZipUtils.expandZip(archive.toString(), target.toString());
		assertFalse(Files.exists(target.resolve("_private")));
		assertFalse(Files.exists(target.resolve("_data")));
		assertTrue(Files.isRegularFile(target.resolve("assets/kept.txt")));
	}

	@Test
	public void preservesProjectStateReachedThroughAnExistingAlias() throws Exception {
		var target = folder.newFolder("state-alias-target").toPath();
		Files.createDirectory(target.resolve("_private"));
		Files.createSymbolicLink(target.resolve("state-alias"), target.resolve("_private"));
		expand(target, "Demo/state-alias/added.txt", "Demo/kept.txt");
		assertFalse(Files.exists(target.resolve("_private/added.txt")));
		assertTrue(Files.isRegularFile(target.resolve("kept.txt")));
	}

	@Test
	public void findsYamlDescriptorAfterUnrelatedEntries() throws Exception {
		checkArchive("MyProject", "other/readme.txt", "MyProject/assets/payload.bin", "MyProject/c8oProject.yaml");
	}

	@Test
	public void preservesLegacyXmlDescriptorAndArchiveOrder() throws Exception {
		checkArchive("Legacy", "wrong/another.xml", "Legacy/Legacy.xml", "Later/c8oProject.yaml");
	}

	@Test
	public void prefersTheRootDescriptorToTheOnesOfInnerFolders() throws Exception {
		// a project shipping a sample project, listed before its own descriptor (as '_' sorts before 'c')
		checkArchive("MyLib", "MyLib/_flow/resources/samples/Sample/c8oProject.yaml", "MyLib/_flow/engine.yaml",
				"MyLib/c8oProject.yaml", "MyLib/resources/Other/Other.xml");
	}

	@Test
	public void keepsAnInnerDescriptorWhenItIsTheOnlyOne() throws Exception {
		checkArchive("repo/projects/Inner", "repo/readme.md", "repo/projects/Inner/c8oProject.yaml");
	}

	@Test
	public void ignoresArchiveFilenameAndAcceptsUnicodeProjectNames() throws Exception {
		checkArchive("Démo", "Démo/c8oProject.yaml");
	}

	@Test
	public void reportsMissingDescriptorAsAnIoException() throws Exception {
		checkArchive(null, "project/readme.txt");
		checkArchive(null);
	}

	private void checkArchive(String expected, String... entries) throws Exception {
		Engine.logEngine = Logger.getLogger("zip-test");
		Path file = Files.createTempFile("unrelated-name-", ".car");
		try {
			try (var zip = new ZipOutputStream(Files.newOutputStream(file))) {
				for (String entry : entries) {
					zip.putNextEntry(new ZipEntry(entry));
					zip.write(new byte[8192]);
					zip.closeEntry();
				}
			}
			if (expected == null) {
				assertThrows(IOException.class, () -> ZipUtils.getProjectName(file.toString()));
			} else {
				assertEquals(expected, ZipUtils.getProjectName(file.toString()));
			}
		} finally {
			Files.deleteIfExists(file);
		}
	}
}
