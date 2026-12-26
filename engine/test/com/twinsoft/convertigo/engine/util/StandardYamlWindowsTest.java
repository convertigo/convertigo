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

import java.io.File;
import java.nio.file.*;

import org.apache.log4j.Logger;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.engine.*;

public class StandardYamlWindowsTest {
	@Rule public TemporaryFolder folder = new TemporaryFolder();

	@Before public void setUp() { Engine.logEngine = Logger.getLogger("standard-yaml-windows-test"); }

	/** the same legacy project, converted on Windows or elsewhere, must give the same standard YAML */
	@Test public void aLegacyTextOfSeveralLinesStaysABlockOnceConverted() throws Exception {
		var project = folder.newFolder("P");
		var yaml = new File(project, "c8oProject.yaml");
		var sources = Files.createDirectories(project.toPath().resolve("_c8oProject")).toFile();
		var document = XMLUtils.parseDOMFromString(
				"<convertigo convertigo=\"8.5.0.m006\"><bean yaml_key=\"P [core.Project]\"><bean yaml_key=\"Main [sequences.GenericSequence]\"><expression>var a = 1;&#10;if (a) {&#10;\tlog.info(a);&#10;}</expression></bean></bean></convertigo>");
		YamlConverter.setFormat(document, YamlConverter.Format.LEGACY);
		YamlConverter.writeYaml(document, yaml, sources);
		var loaded = YamlConverter.readYaml(yaml);
		loaded.getDocumentElement().setAttribute("convertigo", "8.5.0.m006");
		YamlConverter.setFormat(loaded, YamlConverter.Format.STANDARD);
		YamlConverter.writeYaml(loaded, yaml, sources);
		assertEquals("the value is the same in the standard file", "var a = 1;\nif (a) {\n\tlog.info(a);\n}",
				YamlConverter.readYaml(yaml).getElementsByTagName("expression").item(0).getTextContent());
	}

	/** git gives CRLF files with core.autocrlf=true, the default of Git for Windows */
	@Test public void aStandardProjectCheckedOutWithCrlfIsTheSame() throws Exception {
		var project = folder.newFolder("Q");
		var yaml = new File(project, "c8oProject.yaml");
		var sources = Files.createDirectories(project.toPath().resolve("_c8oProject")).toFile();
		var document = XMLUtils.parseDOMFromString(
				"<convertigo convertigo=\"8.5.0.m006\"><bean yaml_key=\"P [core.Project]\"><bean yaml_key=\"Main [sequences.GenericSequence]\"><expression>var a = 1;&#10;log.info(a);</expression></bean></bean></convertigo>");
		YamlConverter.setFormat(document, YamlConverter.Format.STANDARD);
		YamlConverter.writeYaml(document, yaml, sources);
		Files.writeString(yaml.toPath(), Files.readString(yaml.toPath()).replace("\n", "\r\n"));
		var text = ((Element) YamlConverter.readYaml(yaml).getElementsByTagName("expression").item(0)).getTextContent();
		assertEquals("var a = 1;\nlog.info(a);", text);
	}

	/** a reader of the engine (FileInputStream), an antivirus or an editor has the file open */
	@Test public void aProjectFileOpenedByAReaderIsSaved() throws Exception {
		var project = folder.newFolder("O");
		var yaml = new File(project, "c8oProject.yaml");
		var sources = Files.createDirectories(project.toPath().resolve("_c8oProject")).toFile();
		var document = XMLUtils.parseDOMFromString("<convertigo convertigo=\"8.5.0.m006\"><bean yaml_key=\"P [core.Project]\"><bean yaml_key=\"Main [sequences.GenericSequence]\"><a>1</a></bean></bean></convertigo>");
		YamlConverter.setFormat(document, YamlConverter.Format.STANDARD);
		YamlConverter.writeYaml(document, yaml, sources);
		((Element) document.getElementsByTagName("a").item(0)).setTextContent("2");
		var in = new java.io.FileInputStream(yaml);
		var closer = new Thread(() -> { try { Thread.sleep(150); in.close(); } catch (Exception e) { } });
		closer.start();
		try { YamlConverter.writeYaml(document, yaml, sources); } finally { closer.join(); }
	}
}
