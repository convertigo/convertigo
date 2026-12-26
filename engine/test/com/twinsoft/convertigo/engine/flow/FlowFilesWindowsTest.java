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

package com.twinsoft.convertigo.engine.flow;

import static org.junit.Assert.*;

import java.nio.file.*;

import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class FlowFilesWindowsTest {
	@Rule public TemporaryFolder folder = new TemporaryFolder();

	/** the path is escaped once in JSON, twice in an "info" text */
	@Test public void anIconFileRemovedSinceIsSeen() throws Exception {
		var icon = folder.getRoot().toPath().resolve("x_16x16.png");
		Files.writeString(icon, "png");
		var plain = new org.codehaus.jettison.json.JSONObject().put("iconFile", icon.toString()).toString();
		var nested = new org.codehaus.jettison.json.JSONObject().put("info", plain).toString();
		assertTrue(FlowEngineBridge.iconFilesExist(plain));
		assertTrue(FlowEngineBridge.iconFilesExist(nested));
		Files.delete(icon);
		assertFalse(FlowEngineBridge.iconFilesExist(plain));
		assertFalse(FlowEngineBridge.iconFilesExist(nested));
	}

	private long walk(int loops) throws Exception {
		var root = folder.newFolder().toPath();
		Files.createDirectories(root.resolve("_flow/blocks/proof"));
		for (int i = 0; i < loops; i++) Files.createSymbolicLink(root.resolve("_flow/blocks/proof/loop" + i), root.resolve("_flow/blocks"));
		var text = new java.util.concurrent.atomic.AtomicReference<String>();
		var walker = new Thread(() -> text.set(fingerprint(root)));
		walker.setDaemon(true);
		walker.start();
		walker.join(20000);
		assertFalse("the walk ends", walker.isAlive());
		return text.get().lines().count();
	}

	private static String fingerprint(Path root) { return new FlowSourceFingerprint(root.toFile()).entry("_flow").text(); }

	@Test public void aLoopOfLinksEnds() throws Exception { assertTrue(walk(1) < 20); }
	@Test public void twoLoopsOfLinksEnd() throws Exception { assertTrue(walk(2) < 20); }
}
