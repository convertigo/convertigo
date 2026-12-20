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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.UnsupportedSigningFormatException;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.GpgConfig;
import org.eclipse.jgit.lib.GpgConfig.GpgFormat;
import org.eclipse.jgit.lib.GpgSignature;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.Signer;
import org.eclipse.jgit.lib.Signers;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class SourceControlInitialCommitTest {
	private static final String FILE = "c8oProject.yaml";

	@Rule
	public TemporaryFolder temporaryFolder = new TemporaryFolder();

	private Git git;

	/**
	 * A new repository with a file to commit. Its own configuration tells whether Git signs the commits, in
	 * openpgp, and who commits: the configuration of the machine has no say.
	 */
	private Git aNewRepository(boolean signsCommits) throws Exception {
		var directory = temporaryFolder.newFolder();
		Files.writeString(directory.toPath().resolve(FILE), "a project\n");
		git = Git.init().setDirectory(directory).call();
		var config = git.getRepository().getConfig();
		config.setBoolean("commit", null, "gpgsign", signsCommits);
		config.setString("gpg", null, "format", "openpgp");
		config.setString("user", null, "name", "A developer");
		config.setString("user", null, "email", "developer@example.com");
		config.save();
		return git;
	}

	/** A signer of openpgp signatures: it signs with the given text, or fails as one that cannot use its key. */
	private static void anOpenpgpSigner(String signature) {
		Signers.set(GpgFormat.OPENPGP, new Signer() {
			@Override
			public GpgSignature sign(Repository repository, GpgConfig config, byte[] data, PersonIdent committer, String signingKey,
					CredentialsProvider credentialsProvider) throws UnsupportedSigningFormatException {
				if (signature == null) {
					throw new UnsupportedSigningFormatException("The key cannot sign.");
				}
				return new GpgSignature(signature.getBytes(StandardCharsets.US_ASCII));
			}

			@Override
			public boolean canLocateSigningKey(Repository repository, GpgConfig config, PersonIdent committer, String signingKey,
					CredentialsProvider credentialsProvider) {
				return signature != null;
			}
		});
	}

	private RevCommit head() throws Exception {
		var repository = git.getRepository();
		var head = repository.resolve(Constants.HEAD);
		return head == null ? null : repository.parseCommit(head);
	}

	/** The first commit of the repository, with its file and nothing left to commit. */
	private RevCommit theInitialCommit() throws Exception {
		var commit = head();
		assertNotNull("the first commit is made", commit);
		assertEquals("Initial commit", commit.getFullMessage());
		assertEquals(0, commit.getParentCount());
		try (var file = TreeWalk.forPath(git.getRepository(), FILE, commit.getTree())) {
			assertNotNull("the file of the project is committed", file);
		}
		assertTrue("nothing is left to commit", git.status().call().isClean());
		return commit;
	}

	@After
	public void close() {
		Signers.set(GpgFormat.OPENPGP, null);
		if (git != null) {
			git.close();
		}
	}

	@Test
	public void theFirstCommitIsMadeUnsignedWhenGitSignsTheCommitsAndNoSignerIsAvailable() throws Exception {
		aNewRepository(true);
		// any other commit still fails for the signer it lacks
		var refused = assertThrows(UnsupportedSigningFormatException.class, () -> git.commit().setMessage("Another commit").call());
		assertTrue(refused.getMessage(), refused.getMessage().contains("openpgp"));
		assertNull("no commit yet", head());

		SourceControl.initialCommit(git);

		assertNull("not signed", theInitialCommit().getRawGpgSignature());
	}

	@Test
	public void theFirstCommitIsMadeAsBeforeWhenGitDoesNotSignTheCommits() throws Exception {
		aNewRepository(false);

		SourceControl.initialCommit(git);

		assertNull("not signed", theInitialCommit().getRawGpgSignature());
	}

	@Test
	public void theFirstCommitStaysSignedWhenASignerIsAvailable() throws Exception {
		aNewRepository(true);
		anOpenpgpSigner("-----BEGIN PGP SIGNATURE-----\n\nc2lnbmVk\n-----END PGP SIGNATURE-----");

		SourceControl.initialCommit(git);

		var signature = theInitialCommit().getRawGpgSignature();
		assertNotNull("signed", signature);
		assertTrue(new String(signature, StandardCharsets.US_ASCII).contains("c2lnbmVk"));
	}

	@Test
	public void theFirstCommitStillFailsWhenTheSignerAvailableFails() throws Exception {
		aNewRepository(true);
		anOpenpgpSigner(null);

		var refused = assertThrows(UnsupportedSigningFormatException.class, () -> SourceControl.initialCommit(git));

		assertEquals("The key cannot sign.", refused.getMessage());
		assertNull("no commit is made unsigned in its place", head());
	}
}
