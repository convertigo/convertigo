/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program  is free software; you  can redistribute it and/or
 * Modify  it  under the  terms of the  GNU  Affero General Public
 * License  as published by  the Free Software Foundation;  either
 * version  3  of  the  License,  or  (at your option)  any  later
 * version.
 *
 * This program is distributed  in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public
 * License along with this program;
 * if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.engine.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class NpmInstallStateTest {
	@Rule
	public TemporaryFolder tmp = new TemporaryFolder();

	private File ionic;

	private static void write(File file, String content) throws Exception {
		file.getParentFile().mkdirs();
		Files.writeString(file.toPath(), content, StandardCharsets.UTF_8);
	}

	/** an application with two dependencies, installed as package-lock.json says */
	@Before
	public void installed() throws Exception {
		ionic = tmp.newFolder("ionic");
		write(new File(ionic, "package.json"), "{\"dependencies\":{\"a\":\"^1.0.0\",\"@s/b\":\"2.0.0\"},\"devDependencies\":{\"c\":\"3\"}}");
		write(new File(ionic, "package-lock.json"), "{\"packages\":{\"node_modules/a\":{\"version\":\"1.2.0\"},"
				+ "\"node_modules/@s/b\":{\"version\":\"2.0.0\"},\"node_modules/c\":{\"version\":\"3.1.0\"}}}");
		write(new File(ionic, "version.json"), "{\"nodeJsVersion\":\"v24.22.1\"}");
		write(new File(ionic, "node_modules/a/package.json"), "{\"version\":\"1.2.0\"}");
		write(new File(ionic, "node_modules/@s/b/package.json"), "{\"version\":\"2.0.0\"}");
		write(new File(ionic, "node_modules/c/package.json"), "{\"version\":\"3.1.0\"}");
		write(new File(ionic, "node_modules/.package-lock.json"), "{}");
	}

	@Test
	public void noRecordAsksAnInstall() {
		var reasons = NpmInstallState.reasonsToInstall(ionic);
		assertEquals(1, reasons.size());
		assertTrue(reasons.get(0).contains("no record"));
	}

	@Test
	public void recordedInstallAsksNothing() {
		NpmInstallState.markInstalled(ionic);
		assertTrue(NpmInstallState.reasonsToInstall(ionic).isEmpty());
	}

	@Test
	public void changedInputsAskAnInstall() throws Exception {
		NpmInstallState.markInstalled(ionic);
		write(new File(ionic, "version.json"), "{\"nodeJsVersion\":\"v26.13.1\"}");
		assertFalse(NpmInstallState.reasonsToInstall(ionic).isEmpty());
		NpmInstallState.markInstalled(ionic);
		write(new File(ionic, "patches/x+1.0.0.patch"), "diff");
		assertFalse(NpmInstallState.reasonsToInstall(ionic).isEmpty());
	}

	@Test
	public void missingOrOtherVersionAsksAnInstall() throws Exception {
		NpmInstallState.markInstalled(ionic);
		new File(ionic, "node_modules/@s/b/package.json").delete();
		assertTrue(NpmInstallState.reasonsToInstall(ionic).contains("missing package @s/b"));
		write(new File(ionic, "node_modules/@s/b/package.json"), "{\"version\":\"2.0.0\"}");
		write(new File(ionic, "node_modules/c/package.json"), "{\"version\":\"3.0.0\"}");
		assertTrue(NpmInstallState.reasonsToInstall(ionic).contains("package c is 3.0.0 instead of 3.1.0"));
	}

	@Test
	public void incompleteInstallAsksAnInstall() throws Exception {
		NpmInstallState.markInstalled(ionic);
		new File(ionic, "node_modules/.package-lock.json").delete();
		assertFalse(NpmInstallState.reasonsToInstall(ionic).isEmpty());
	}

	@Test
	public void forgottenRecordAsksAnInstall() {
		NpmInstallState.markInstalled(ionic);
		NpmInstallState.forget(ionic);
		assertFalse(NpmInstallState.reasonsToInstall(ionic).isEmpty());
	}
}
