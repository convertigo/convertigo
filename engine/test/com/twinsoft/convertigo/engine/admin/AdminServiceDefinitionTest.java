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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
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

import org.junit.Test;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.engine.OpenApi;
import com.twinsoft.convertigo.engine.admin.util.AdminOpenApi;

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
}
