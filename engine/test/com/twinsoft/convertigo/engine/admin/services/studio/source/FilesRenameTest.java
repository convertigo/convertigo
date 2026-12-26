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

package com.twinsoft.convertigo.engine.admin.services.studio.source;

import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;

import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class FilesRenameTest {
	@Rule public TemporaryFolder folder = new TemporaryFolder();

	@Test public void aNameThatOnlyDiffersByItsCaseIsFree() throws Exception {
		var file = folder.newFile("Map.txt");
		var renamed = new File(folder.getRoot(), "map.txt");
		Assume.assumeTrue("the system has two names", renamed.exists());
		assertTrue(Files.onlyCaseChanges(file, renamed));
		assertFalse("its own name", Files.onlyCaseChanges(file, file));
	}

	@Test public void anotherEntryIsNeverReplaced() throws Exception {
		var file = folder.newFile("Map.txt");
		assertFalse(Files.onlyCaseChanges(file, folder.newFile("Other.txt")));
		var link = new File(folder.getRoot(), "Linked.txt");
		try {
			java.nio.file.Files.createLink(link.toPath(), file.toPath());
		} catch (IOException | UnsupportedOperationException e) {
			Assume.assumeNoException("the disk has no hard link", e);
		}
		assertFalse("two names of the same file", Files.onlyCaseChanges(file, link));
	}
}
