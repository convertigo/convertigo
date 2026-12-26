package com.twinsoft.convertigo.engine.util;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.apache.log4j.Logger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.engine.Engine;

public class YamlConverterTest {
	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	@Test
	public void projectExportReplacesYamlSourcesAndKeepsOtherProjectDocuments() throws Exception {
		Engine.logEngine = Logger.getLogger("yaml-test");
		var project = folder.newFolder("Demo").toPath();
		var sources = project.resolve("_c8oProject");
		Files.createDirectories(sources.resolve("sequences"));
		// A document of a newer Studio, as the tags of the project, is not a source of this writer.
		var tags = sources.resolve("tags.json");
		var tagsContent = "{\n  \"schemaVersion\": 1\n}\n".getBytes(StandardCharsets.UTF_8);
		Files.write(tags, tagsContent);
		var obsolete = sources.resolve("sequences/Removed.yaml");
		Files.writeString(obsolete, "obsolete");
		var document = XMLUtils.parseDOMFromString("<convertigo>"
				+ "<bean yaml_key=\"Demo [core.Project]\">"
				+ "<bean yaml_key=\"Main [sequences.GenericSequence]\" yaml_file=\"sequences/Main.yaml\" comment=\"main\"/>"
				+ "</bean></convertigo>");

		YamlConverter.writeYaml(document, project.resolve("c8oProject.yaml").toFile(), sources.toFile());

		assertTrue(Files.isRegularFile(project.resolve("c8oProject.yaml")));
		assertTrue(Files.readString(sources.resolve("sequences/Main.yaml")).contains("main"));
		assertFalse("an obsolete YAML source must be removed", Files.exists(obsolete));
		assertArrayEquals("another project document must be kept unchanged", tagsContent, Files.readAllBytes(tags));
	}

	@Test
	public void attributesOfSeveralLinesAreReadBack() throws Exception {
		var project = folder.newFolder("Attributes").toPath();
		var yaml = project.resolve("c8oProject.yaml").toFile();
		var sources = Files.createDirectories(project.resolve("_c8oProject")).toFile();
		for (String file : new String[] {"", " yaml_file=\"sequences/Main.yaml\""}) {
			var document = XMLUtils.parseDOMFromString("<convertigo><bean yaml_key=\"Main [sequences.GenericSequence]\"" + file
					+ " note=\"a&#10;b\"><first hint=\"c&#10; d\" other=\"e\">f&#10;g</first><second hint=\"&#10;h\"/></bean></convertigo>");

			YamlConverter.writeYaml(document, yaml, sources);

			var bean = (Element) YamlConverter.readYaml(yaml).getDocumentElement().getFirstChild();
			assertEquals("a\nb", lf(bean.getAttribute("note")));
			var first = (Element) bean.getFirstChild();
			assertEquals("c\n d", lf(first.getAttribute("hint")));
			assertEquals("e", first.getAttribute("other"));
			assertEquals("f\ng", lf(first.getTextContent()));
			assertEquals("\nh", lf(((Element) first.getNextSibling()).getAttribute("hint")));
		}
	}

	/** The legacy YAML can give the line ends of the system. */
	private static String lf(String text) {
		return text.replace(System.lineSeparator(), "\n");
	}
}
