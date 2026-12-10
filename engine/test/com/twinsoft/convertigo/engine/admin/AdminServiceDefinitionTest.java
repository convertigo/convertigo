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

package com.twinsoft.convertigo.engine.admin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.Test;
import org.xml.sax.InputSource;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.engine.OpenApi;
import com.twinsoft.convertigo.engine.admin.util.AdminOpenApi;
import com.twinsoft.convertigo.engine.admin.util.AdminOpenApi.ResponseExample;

import io.swagger.v3.core.util.Json;
import io.swagger.v3.oas.models.media.BinarySchema;
import io.swagger.v3.parser.OpenAPIV3Parser;

/**
 * Each admin service declares, in its {@link ServiceDefinition}, the parameters its source reads.
 */
public class AdminServiceDefinitionTest {
	private static final Path SOURCES = Path.of("src", AdminOpenApi.SERVICES_PACKAGE.split("\\."));
	private static final Pattern COMMENTS = Pattern.compile("//[^\\n]*|/\\*.*?\\*/", Pattern.DOTALL);
	private static final Pattern PARAMETER = Pattern.compile(
			"\\.getParameter(?:Values)?\\(\\s*\"([^\"]+)\"\\s*\\)"
			+ "|ServiceUtils\\.get(?:Required)?Parameter\\(\\s*\\w+\\s*,\\s*\"([^\"]+)\"");
	private static final Pattern INDEXED = Pattern.compile("\\.getParameter\\(\\s*\"([^\"]+)\"\\s*\\+");
	private static final Path EXAMPLES = SOURCES.resolveSibling("util").resolve("openapi-examples");

	private static TreeMap<String, String> sources() throws IOException {
		var sources = new TreeMap<String, String>();
		try (Stream<Path> files = Files.walk(SOURCES)) {
			for (var file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
				var source = COMMENTS.matcher(Files.readString(file)).replaceAll("");
				if (source.contains("@ServiceDefinition")) {
					var name = SOURCES.relativize(file).toString().replace(file.getFileSystem().getSeparator(), ".");
					sources.put(name.substring(0, name.length() - 5), source);
				}
			}
		}
		return sources;
	}

	static Set<String> readParameters(String source) {
		var names = new LinkedHashSet<String>();
		var matcher = PARAMETER.matcher(source);
		while (matcher.find()) {
			names.add(matcher.group(1) != null ? matcher.group(1) : matcher.group(2));
		}
		matcher = INDEXED.matcher(source);
		while (matcher.find()) {
			names.add(matcher.group(1) + "{i}");
		}
		return names;
	}

	private static ServiceDefinition definition(String name) throws ClassNotFoundException {
		var serviceClass = Class.forName(AdminOpenApi.SERVICES_PACKAGE + "." + name, false, AdminServiceDefinitionTest.class.getClassLoader());
		return serviceClass.getAnnotation(ServiceDefinition.class);
	}

	@Test
	public void readParametersAreDeclared() throws Exception {
		var sources = sources();
		assertTrue("services found in " + SOURCES.toAbsolutePath(), sources.size() > 100);
		List<String> failures = new ArrayList<>();
		for (var entry : sources.entrySet()) {
			var definition = definition(entry.getKey());
			var declared = Stream.of(definition.parameters()).map(ServiceParameterDefinition::name).collect(Collectors.toSet());
			for (var read : readParameters(entry.getValue())) {
				if (!declared.contains(read)) {
					failures.add(entry.getKey() + " reads '" + read + "' without declaring it in @ServiceDefinition");
				}
			}
		}
		assertEquals(String.join("\n", failures), 0, failures.size());
	}

	@Test
	public void namesMatchTheClasses() throws Exception {
		List<String> failures = new ArrayList<>();
		for (var name : sources().keySet()) {
			var definition = definition(name);
			var simpleName = name.substring(name.lastIndexOf('.') + 1);
			if (!simpleName.equals(definition.name())) {
				failures.add(name + " is named '" + definition.name() + "'");
			}
		}
		assertEquals(String.join("\n", failures), 0, failures.size());
	}

	@Test
	public void openApiDescribesEveryService() throws Exception {
		var services = AdminOpenApi.serviceClasses();
		assertEquals(sources().keySet(), services.keySet());
		var openApi = AdminOpenApi.build("/convertigo/admin/services", "test", name -> true);
		assertEquals(services.size(), openApi.getPaths().size());
		var result = new OpenAPIV3Parser().readContents(AdminOpenApi.toYaml(openApi));
		assertNotNull(result.getOpenAPI());
		assertEquals(String.valueOf(result.getMessages()), 0, result.getMessages().size());
		assertNotNull(result.getOpenAPI().getPaths().get("/projects.Deploy").getPost().getRequestBody().getContent().get("multipart/form-data"));
	}

	@Test
	public void deploymentStatusIsRequestedWithoutArchive() throws Exception {
		var paths = AdminOpenApi.build("/convertigo/admin/services", "test", name -> true).getPaths();
		for (var name : List.of("/projects.Deploy", "/projects.DeployBundle")) {
			var operation = paths.get(name).getPost();
			assertNull(name, operation.getRequestBody().getRequired());
			assertNull(name, operation.getRequestBody().getContent().get("multipart/form-data").getSchema().getRequired());
			assertTrue(name, operation.getParameters().stream().anyMatch(parameter -> "status".equals(parameter.getName())));
		}
		// an upload that always needs its file keeps a required body
		var importRoles = paths.get("/roles.Import").getPost().getRequestBody();
		assertEquals(Boolean.TRUE, importRoles.getRequired());
		assertEquals(List.of("file"), importRoles.getContent().get("multipart/form-data").getSchema().getRequired());
	}

	@Test
	public void openApiNeedsAnAdministrationSession() throws Exception {
		var definition = OpenApi.class.getAnnotation(ServiceDefinition.class);
		assertEquals(List.of(Role.AUTHENTICATED), List.of(definition.roles()));
		assertTrue(new OpenApi().isXsrfCheck());
		var operation = AdminOpenApi.build("/convertigo/admin/services", "test", name -> true).getPaths().get("/engine.OpenApi").getPost();
		assertNull(operation.getSecurity());
		assertEquals(List.of("AUTHENTICATED"), operation.getExtensions().get("x-roles"));
	}

	@Test
	public void deprecatedServicesAreMarked() throws Exception {
		var paths = AdminOpenApi.build("/convertigo/admin/services", "test", name -> true).getPaths();
		assertEquals(Boolean.TRUE, paths.get("/roles.Create").getPost().getDeprecated());
		assertNull(paths.get("/global_symbols.Create").getPost().getDeprecated());
	}

	@Test
	public void everyResponseHasAnExample() throws Exception {
		var examples = AdminOpenApi.responseExamples();
		// the services of the web Studio are described only when it is enabled, without example
		var openApi = AdminOpenApi.build("/convertigo/admin/services", "test", name -> !AdminOpenApi.isWebStudio(name));
		List<String> failures = new ArrayList<>();
		for (var path : openApi.getPaths().entrySet()) {
			var name = path.getKey().substring(1);
			var operation = path.getValue().getPost() != null ? path.getValue().getPost() : path.getValue().getGet();
			var first = operation.getResponses().keySet().iterator().next();
			if (!"200".equals(first) && !"101".equals(first)) {
				failures.add(name + " shows the response " + first + " first");
			}
			var ok = operation.getResponses().get("200");
			if (ok == null) {
				continue;
			}
			boolean exempt = examples.getOrDefault(name, List.of()).stream().anyMatch(ResponseExample::exempt);
			for (var media : ok.getContent().entrySet()) {
				var type = media.getKey();
				var mediaType = media.getValue();
				boolean file = mediaType.getSchema() instanceof BinarySchema && !type.startsWith("text/") && !type.contains("xml") && !type.contains("json");
				boolean example = mediaType.getExample() != null || (mediaType.getExamples() != null && !mediaType.getExamples().isEmpty());
				if (!file && !exempt && !example) {
					failures.add(name + " has no example of its " + type + " response: add one to openapi-examples, or exempt the service in its index.tsv with the reason");
				}
			}
		}
		assertEquals(String.join("\n", failures), 0, failures.size());
	}

	@Test
	public void examplesMatchTheirServices() throws Exception {
		var services = AdminOpenApi.serviceClasses();
		var examples = AdminOpenApi.responseExamples();
		var factory = DocumentBuilderFactory.newInstance();
		factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		List<String> failures = new ArrayList<>();
		Set<String> files = new LinkedHashSet<>();
		for (var entry : examples.entrySet()) {
			var name = entry.getKey();
			if (!services.containsKey(name)) {
				failures.add(name + " of index.tsv is not a service");
				continue;
			}
			for (var example : entry.getValue()) {
				if (example.exempt()) {
					if (example.summary().isBlank() || entry.getValue().size() > 1) {
						failures.add(name + " is exempt without a reason, or with examples");
					}
					continue;
				}
				files.add(example.file());
				if (!example.file().startsWith(name + ".") || example.origin().isBlank()
						|| (entry.getValue().size() > 1 && example.summary().isBlank())) {
					failures.add(example.file() + " needs the service name, an origin, and a summary when the service has several examples");
				}
				var text = example.text();
				try {
					if (example.file().endsWith(".json")) {
						Json.mapper().readTree(text);
					} else if (example.file().endsWith(".xml")) {
						factory.newDocumentBuilder().parse(new InputSource(new StringReader(text)));
						if (!text.startsWith("<?xml") || (text.contains("<admin ") && !text.contains("<admin service=\"" + name + "\""))) {
							failures.add(example.file() + " is not the XML response of " + name);
						}
					}
				} catch (Exception e) {
					failures.add(example.file() + " cannot be parsed: " + e.getMessage());
				}
			}
		}
		try (Stream<Path> folder = Files.list(EXAMPLES)) {
			for (var file : folder.map(f -> f.getFileName().toString()).sorted().toList()) {
				if (!file.equals("index.tsv") && !files.contains(file)) {
					failures.add(file + " is not listed in index.tsv");
				}
			}
		}
		assertEquals(String.join("\n", failures), 0, failures.size());
	}

	@Test
	public void errorExamplesAreGeneric() throws Exception {
		var error = AdminOpenApi.build("/convertigo/admin/services", "test", name -> true)
				.getComponents().getResponses().get("Error").getContent().get("text/xml");
		assertEquals(List.of("missingRole", "exception"), List.copyOf(error.getExamples().keySet()));
		for (var example : error.getExamples().values()) {
			var text = (String) example.getValue();
			assertTrue(text, text.startsWith("<?xml") && text.contains("<error>"));
			assertFalse(text, text.contains("XSRF"));
		}
	}
}
