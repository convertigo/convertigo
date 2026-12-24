/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */

package com.twinsoft.convertigo.engine.admin.services.studio.git;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.nio.file.Files;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.engine.admin.services.ServiceException;

/** An action on a stash is refused once another stash took its place in the list. */
public class SourceControlStashTest {
	@Rule
	public TemporaryFolder temporaryFolder = new TemporaryFolder();

	private static RevCommit stash(Git git, String content) throws Exception {
		Files.writeString(git.getRepository().getWorkTree().toPath().resolve("file"), content);
		return git.stashCreate().call();
	}

	@Test
	public void aStashIsFoundByItsPlaceOnlyWhileItIsTheOneShown() throws Exception {
		try (var git = Git.init().setDirectory(temporaryFolder.newFolder()).call()) {
			var config = git.getRepository().getConfig();
			config.setBoolean("commit", null, "gpgsign", false);
			config.setString("user", null, "name", "A developer");
			config.setString("user", null, "email", "developer@example.com");
			config.save();
			Files.writeString(git.getRepository().getWorkTree().toPath().resolve("file"), "committed");
			git.add().addFilepattern(".").call();
			git.commit().setMessage("Initial commit").call();

			var first = stash(git, "first");
			var shown = first.abbreviate(7).name();
			assertEquals(first, SourceControl.stash(git, 0, shown));

			// another stash is made elsewhere: the first one is now the second of the list
			var second = stash(git, "second");
			assertThrows(ServiceException.class, () -> SourceControl.stash(git, 0, shown));
			assertEquals(first, SourceControl.stash(git, 1, shown));
			assertEquals("without an id, by its place only", second, SourceControl.stash(git, 0, null));
		}
	}
}
