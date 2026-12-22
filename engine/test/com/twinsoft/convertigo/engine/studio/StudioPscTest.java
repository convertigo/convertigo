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

package com.twinsoft.convertigo.engine.studio;

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.studio.StudioPsc.PscException;

/** What makes the PSC of a workspace valid: the Studio opens its registration wizard until it is. */
public class StudioPscTest {
	private final String workspace = Engine.USER_WORKSPACE_PATH;

	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	@Before
	public void newWorkspace() {
		Engine.USER_WORKSPACE_PATH = folder.getRoot().getPath();
	}

	@After
	public void restoreWorkspace() {
		Engine.USER_WORKSPACE_PATH = workspace;
	}

	@Test
	public void aNewWorkspaceHasNoValidPsc() {
		assertThrows(PscException.class, StudioPsc::decode);
	}

	@Test
	public void anEmptyOrAlteredFileIsNotAValidPsc() throws Exception {
		Files.createDirectories(StudioPsc.file().toPath().getParent());
		for (String content : new String[] { "", "not a PSC", StudioPsc.makeAnonymous().substring(2) }) {
			Files.writeString(StudioPsc.file().toPath(), content);
			assertThrows(content, PscException.class, StudioPsc::decode);
		}
	}

	@Test
	public void theNextStartReadsTheSavedPsc() throws Exception {
		StudioPsc.save(StudioPsc.makeAnonymous());
		assertTrue(StudioPsc.isAnonymous(StudioPsc.decode()));
	}
}
