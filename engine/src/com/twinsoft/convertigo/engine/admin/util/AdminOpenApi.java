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

package com.twinsoft.convertigo.engine.admin.util;

import java.io.File;
import java.io.IOException;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.ProductVersion;
import com.twinsoft.convertigo.engine.admin.services.DownloadService;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.Service;
import com.twinsoft.convertigo.engine.admin.services.TextService;
import com.twinsoft.convertigo.engine.admin.services.UploadService;
import com.twinsoft.convertigo.engine.admin.services.WebSocketService;
import com.twinsoft.convertigo.engine.admin.services.XmlService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.In;
import com.twinsoft.convertigo.engine.util.OpenApiUtils;

import io.swagger.v3.core.util.Json;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.BinarySchema;
import io.swagger.v3.oas.models.media.BooleanSchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.NumberSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import io.swagger.v3.oas.models.tags.Tag;

/**
 * Builds the OpenAPI description of the admin services from their {@link ServiceDefinition}.
 * <p>
 * The service name in the URL is the class path under the services package, like the
 * {@link com.twinsoft.convertigo.engine.admin.AdminServlet} resolves it.
 */
public class AdminOpenApi {
	public static final String SERVICES_PACKAGE = "com.twinsoft.convertigo.engine.admin.services";

	static final String SESSION = "session";
	static final String XSRF = "xsrf";
	static final String XML = "text/xml";
	static final String JSON = "text/javascript";
	static final String FORM = "application/x-www-form-urlencoded";
	static final String MULTIPART = "multipart/form-data";

	/** Folder of the response examples, next to this class: one file per example, listed in index.tsv. */
	static final String EXAMPLES = "openapi-examples/";

	private static final String XML_HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>";

	/**
	 * An example of the 200 response of a service, a line of <code>openapi-examples/index.tsv</code>.
	 *
	 * @param service the service name
	 * @param file the file of the example in the examples folder, or <code>-</code> when the service has no example
	 * @param summary the summary of the example when the service has several, or the reason why the service has no example
	 * @param origin where the example comes from: captured on a test engine, or built from the code
	 */
	public record ResponseExample(String service, String file, String summary, String origin) {

		/** @return true when the service has no example, {@link #summary()} giving the reason */
		public boolean exempt() {
			return "-".equals(file);
		}

		/** @return the name of the example among the examples of the service: its file name without the service name and the extension */
		public String key() {
			var key = file.substring(0, file.lastIndexOf('.'));
			return key.startsWith(service + ".") ? key.substring(service.length() + 1) : key;
		}

		/** @return the body of the example */
		public String text() throws IOException {
			return readExample(file);
		}
	}

	private static final Map<String, String> TAGS = new LinkedHashMap<>();
	static {
		TAGS.put("engine", "Login, status, monitoring, start and stop of the engine");
		TAGS.put("projects", "Deployment, export and reload of the projects");
		TAGS.put("global_symbols", "Global symbols");
		TAGS.put("configuration", "Engine properties");
		TAGS.put("roles", "Dedicated user accounts and their roles");
		TAGS.put("logs", "Engine logs");
		TAGS.put("connections", "Contexts and sessions in progress");
		TAGS.put("cache", "Cache of the responses");
		TAGS.put("certificates", "Client certificates");
		TAGS.put("certificates.mappings", "Mappings between client certificates and projects");
		TAGS.put("keys", "License keys");
		TAGS.put("scheduler", "Scheduled jobs");
		TAGS.put("trace", "Trace players");
		TAGS.put("events", "Admin events");
		TAGS.put("processes", "Processes started by the engine");
		TAGS.put("user", "Current user, for the client SDKs");
		TAGS.put("utils", "Utilities");
		TAGS.put("database_objects", "Project objects, for the former console");
		TAGS.put("mobiles", "Mobile builds");
	}

	private static final String DESCRIPTION = """
			Administration API of the Convertigo server, also used by its administration console.

			**Calls.** `POST <server>/convertigo/admin/services/<category>.<Service>`. GET works the same way, with the parameters in the query string. Parameters travel in a URL-encoded form body or in the query string. An upload is a `multipart/form-data` body, with its options in the query string. A few services read an XML body.

			**Session.** Log in with `engine.Authenticate` (`authType=login`). The server answers with a session cookie (`JSESSIONID` by default): send it back with every later call, for instance with a cookie jar. Log out with `authType=logout`.

			**XSRF token.** Optional, for the clients that run in a browser. Send the header `X-XSRF-Token: Fetch` with the login call: the `X-XSRF-Token` header of the response carries the token of the session. Once a client has asked for the token, every later call of its session must send it in the `X-XSRF-Token` header: a call without it, or with `Fetch` again, is refused. The administration console always asks for it.

			**Roles.** `x-roles` lists the roles accepted by a service: the session needs one of them. The administrator account holds `WEB_ADMIN` and `TEST_PLATFORM`. Dedicated accounts with narrower roles (`MONITOR_AGENT`, `MANAGER`, `PROJECTS_VIEW`, `PROJECTS_CONFIG`...) are created with `roles.Add`.

			**Responses.** Each service has a fixed format: XML (`text/xml`, root element `<admin service="...">`), JSON (served as `text/javascript`), plain text or a file. Always read the body: a refused login and the failures of `global_symbols.*` and `roles.*` answer HTTP 200 with an error in the body.

			**Errors.** An exception, an unknown service, a missing role, or a missing or wrong XSRF token once the session has one, answer HTTP 500 with an XML `<error>` document, even for a JSON service. When `hiding_error_information` is `true`, the errors raised before the service runs answer HTTP 200 with an empty body. An upload over `net.upload.admin.max_size` answers 413. An unavailable Redis session store answers 503 with a `Retry-After` header.

			**Cluster.** With the Redis session store, the header `X-C8O-Instance: <id>` sends the call to one instance. `engine.ListInstances` gives the ids. An unknown or unreachable instance answers HTTP 502 with a JSON body and the `X-C8O-Instance-Unreachable` header.
			""";

	/**
	 * @param serverUrl the URL of the admin services, for instance <code>/convertigo/admin/services</code>
	 * @param version the version shown in the description, or an empty string
	 * @param include the service names to describe
	 */
	public static OpenAPI build(String serverUrl, String version, Predicate<String> include) throws IOException {
		var openApi = new OpenAPI();
		openApi.setOpenapi("3.0.3");
		openApi.setInfo(new Info()
				.title("Convertigo administration API")
				.version(version)
				.description(DESCRIPTION)
				.license(new License().name("AGPL-3.0 or commercial").url("https://www.convertigo.com/")));
		openApi.addServersItem(new Server().url(serverUrl).description("Admin services of the Convertigo server"));

		var components = new Components();
		components.addSecuritySchemes(SESSION, new SecurityScheme()
				.type(SecurityScheme.Type.APIKEY)
				.in(SecurityScheme.In.COOKIE)
				.name("JSESSIONID")
				.description("Session cookie set by `engine.Authenticate`, required by every service that needs a login. Its name is `JSESSIONID` unless `session.cookie.name` changes it."));
		components.addSecuritySchemes(XSRF, new SecurityScheme()
				.type(SecurityScheme.Type.APIKEY)
				.in(SecurityScheme.In.HEADER)
				.name("X-XSRF-Token")
				.description("Optional, for the clients that run in a browser. Send `Fetch` with the login call, then the value of the `X-XSRF-Token` response header with every later call. "
						+ "Once a client has asked for the token, every later call of its session must send it."));
		components.addResponses("Error", new ApiResponse()
				.description("Failure: exception, unknown service, missing role, or missing or wrong XSRF token once the session has one. The body is an XML error document, for every service. "
						+ "`<exception>` and `<stacktrace>` come with the errors raised by an exception.")
				.content(new Content().addMediaType(XML, errorMediaType())));
		components.addResponses("TooLarge", new ApiResponse()
				.description("The uploaded files exceed `net.upload.admin.max_size`.")
				.content(new Content().addMediaType(XML, new MediaType().schema(errorSchema(
						"The upload (2147483648 bytes) exceeds the administration upload limit (1073741824 bytes of files, engine property net.upload.admin.max_size)",
						"org.apache.commons.fileupload.FileUploadBase$SizeLimitExceededException")))));
		openApi.setComponents(components);
		// the session cookie is required; the XSRF token is optional, until the client asks for it
		openApi.addSecurityItem(new SecurityRequirement().addList(SESSION));
		openApi.addSecurityItem(new SecurityRequirement().addList(SESSION).addList(XSRF));

		var paths = new Paths();
		var tags = new TreeSet<String>();
		var examples = responseExamples();
		for (var entry : serviceClasses().entrySet()) {
			var name = entry.getKey();
			if (include.test(name)) {
				paths.addPathItem("/" + name, pathItem(name, entry.getValue(), examples.get(name)));
				tags.add(tag(name));
			}
		}
		openApi.setPaths(paths);
		for (var tag : TAGS.keySet()) {
			if (tags.remove(tag)) {
				openApi.addTagsItem(new Tag().name(tag).description(TAGS.get(tag)));
			}
		}
		for (var tag : tags) {
			openApi.addTagsItem(new Tag().name(tag).description(tag.startsWith("studio.") ? "Web Studio" : null));
		}
		return openApi;
	}

	/**
	 * @return the examples of the 200 responses by service name, read from <code>openapi-examples/index.tsv</code>
	 */
	public static Map<String, List<ResponseExample>> responseExamples() throws IOException {
		var examples = new TreeMap<String, List<ResponseExample>>();
		for (var line : readExample("index.tsv").split("\n")) {
			if (line.isBlank() || line.startsWith("#")) {
				continue;
			}
			var columns = line.split("\t", -1);
			if (columns.length != 4) {
				throw new IOException("Expected 4 columns in " + EXAMPLES + "index.tsv: " + line);
			}
			examples.computeIfAbsent(columns[0], k -> new ArrayList<>()).add(new ResponseExample(columns[0], columns[1], columns[2], columns[3]));
		}
		return examples;
	}

	static String readExample(String file) throws IOException {
		try (var in = AdminOpenApi.class.getResourceAsStream(EXAMPLES + file)) {
			if (in == null) {
				throw new IOException("Missing resource " + EXAMPLES + file);
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	public static String toYaml(OpenAPI openApi) {
		return OpenApiUtils.prettyPrintYaml(openApi);
	}

	public static String toJson(OpenAPI openApi) {
		return OpenApiUtils.prettyPrintJson(openApi);
	}

	/**
	 * @return the annotated service classes by service name, sorted by name
	 */
	public static Map<String, Class<?>> serviceClasses() throws IOException {
		var classNames = new TreeSet<String>();
		var folder = SERVICES_PACKAGE.replace('.', '/');
		var classLoader = AdminOpenApi.class.getClassLoader();
		for (var url : Collections.list(classLoader.getResources(folder))) {
			if ("jar".equals(url.getProtocol())) {
				var connection = (JarURLConnection) url.openConnection();
				connection.setUseCaches(false);
				try (JarFile jar = connection.getJarFile()) {
					for (JarEntry jarEntry : Collections.list(jar.entries())) {
						addClassName(classNames, jarEntry.getName(), folder);
					}
				}
			} else if ("file".equals(url.getProtocol())) {
				Path root = toPath(url);
				try (Stream<Path> files = Files.walk(root)) {
					files.forEach(file -> addClassName(classNames, folder + "/" + root.relativize(file).toString().replace(File.separatorChar, '/'), folder));
				}
			}
		}
		var services = new TreeMap<String, Class<?>>();
		for (var className : classNames) {
			try {
				var serviceClass = Class.forName(className, false, classLoader);
				if (serviceClass.getAnnotation(ServiceDefinition.class) != null) {
					services.put(className.substring(SERVICES_PACKAGE.length() + 1), serviceClass);
				}
			} catch (ClassNotFoundException | LinkageError e) {
				// not a loadable service
			}
		}
		return services;
	}

	private static Path toPath(URL url) throws IOException {
		try {
			return Path.of(url.toURI());
		} catch (URISyntaxException e) {
			throw new IOException(e);
		}
	}

	private static void addClassName(TreeSet<String> classNames, String entry, String folder) {
		if (entry.startsWith(folder + "/") && entry.endsWith(".class") && !entry.contains("$")) {
			classNames.add(entry.substring(0, entry.length() - 6).replace('/', '.'));
		}
	}

	/**
	 * @return true for a service of the web Studio, that the server serves only when it enables the web Studio
	 */
	public static boolean isWebStudio(String name) {
		if (!name.startsWith("studio.")) {
			return false;
		}
		try {
			var definition = Class.forName(SERVICES_PACKAGE + "." + name, false, AdminOpenApi.class.getClassLoader())
					.getAnnotation(ServiceDefinition.class);
			return definition == null || !definition.available_without_web_studio();
		} catch (ClassNotFoundException e) {
			return true;
		}
	}

	static String tag(String name) {
		return name.substring(0, name.lastIndexOf('.'));
	}

	static PathItem pathItem(String name, Class<?> serviceClass, List<ResponseExample> examples) throws IOException {
		var definition = serviceClass.getAnnotation(ServiceDefinition.class);
		var operation = new Operation()
				.operationId(name)
				.addTagsItem(tag(name))
				.summary(definition.description().isEmpty() ? null : definition.description())
				.description(description(definition, serviceClass));
		operation.addExtension("x-roles", Arrays.stream(definition.roles()).map(Role::name).toList());
		if (serviceClass.isAnnotationPresent(Deprecated.class)) {
			operation.setDeprecated(true);
		}

		boolean anonymous = Arrays.asList(definition.roles()).contains(Role.ANONYMOUS);
		boolean xsrf = isXsrfChecked(serviceClass) && !definition.allow_cors();
		if (anonymous) {
			operation.setSecurity(new ArrayList<>());
		} else if (!xsrf) {
			operation.addSecurityItem(new SecurityRequirement().addList(SESSION));
		}
		if (!anonymous && !isXsrfChecked(serviceClass)) {
			operation.addExtension("x-xsrf-check", false);
		}
		if (definition.cloud_forbidden()) {
			operation.addExtension("x-cloud-forbidden", true);
		}
		if (!definition.admin()) {
			operation.addExtension("x-also-at", "/convertigo/services/" + name);
		}

		var form = new ObjectSchema();
		var multipart = new ObjectSchema();
		RequestBody body = null;
		for (var parameter : definition.parameters()) {
			switch (parameter.in()) {
			case FORM -> addProperty(form, parameter);
			case MULTIPART -> addProperty(multipart, parameter);
			case QUERY, HEADER -> operation.addParametersItem(new Parameter()
					.name(parameter.name())
					.in(parameter.in() == In.QUERY ? "query" : "header")
					.required(parameter.required() ? true : null)
					.description(parameterDescription(parameter))
					.schema(schema(parameter)));
			case BODY -> {
				var mediaType = new MediaType().schema(new StringSchema());
				if (!parameter.example().isEmpty()) {
					mediaType.setExample(parameter.example());
				}
				body = new RequestBody()
						.required(parameter.required() ? true : null)
						.description(parameterDescription(parameter))
						.content(new Content().addMediaType(
								parameter.type() == ServiceParameterDefinition.Type.JSON ? "application/json" : "application/xml", mediaType));
			}
			}
		}
		if (body == null && multipart.getProperties() != null) {
			// as for a form, the body is optional when none of its parts is required
			body = new RequestBody().required(multipart.getRequired() != null ? true : null).content(new Content().addMediaType(MULTIPART, new MediaType().schema(multipart)));
		} else if (body == null && form.getProperties() != null) {
			body = new RequestBody().required(form.getRequired() != null ? true : null).content(new Content().addMediaType(FORM, new MediaType().schema(form)));
		}
		operation.setRequestBody(body);

		var responses = new ApiResponses();
		if (WebSocketService.class.isAssignableFrom(serviceClass)) {
			responses.addApiResponse("101", new ApiResponse().description("WebSocket connection"));
		} else {
			var contentType = contentType(definition, serviceClass);
			var mediaType = new MediaType().schema(responseSchema(name, definition, serviceClass));
			addExamples(mediaType, contentType, examples);
			responses.addApiResponse("200", new ApiResponse()
					.description(definition.returnValue().isEmpty() ? "Success" : definition.returnValue())
					.content(new Content().addMediaType(contentType, mediaType)));
		}
		if (UploadService.class.isAssignableFrom(serviceClass) || multipart.getProperties() != null) {
			responses.addApiResponse("413", new ApiResponse().$ref("#/components/responses/TooLarge"));
		}
		responses.addApiResponse("500", new ApiResponse().$ref("#/components/responses/Error"));
		operation.setResponses(responses);

		var pathItem = new PathItem();
		if (WebSocketService.class.isAssignableFrom(serviceClass)) {
			pathItem.setGet(operation);
		} else {
			pathItem.setPost(operation);
		}
		return pathItem;
	}

	private static boolean isXsrfChecked(Class<?> serviceClass) {
		try {
			return ((Service) serviceClass.getConstructor().newInstance()).isXsrfCheck();
		} catch (Throwable e) {
			return true;
		}
	}

	private static String description(ServiceDefinition definition, Class<?> serviceClass) {
		var roles = Arrays.stream(definition.roles()).map(Role::name).toList();
		var sb = new StringBuilder();
		if (roles.contains(Role.ANONYMOUS.name())) {
			sb.append("**No authentication.**");
		} else {
			sb.append("**Roles:** ").append(String.join(", ", roles)).append('.');
			if (!isXsrfChecked(serviceClass)) {
				sb.append(" Never checks the XSRF token.");
			}
		}
		if (definition.cloud_forbidden()) {
			sb.append(" Not available in the cloud.");
		}
		if (UploadService.class.isAssignableFrom(serviceClass)) {
			sb.append("\n\nThe file goes in a `multipart/form-data` body, its options in the query string.");
		}
		if (JSonService.class.isAssignableFrom(serviceClass) && JSON.equals(contentType(definition, serviceClass))) {
			sb.append("\n\nThe JSON response is served as `text/javascript`.");
		}
		return sb.toString();
	}

	private static String contentType(ServiceDefinition definition, Class<?> serviceClass) {
		if (!definition.returnContentType().isEmpty()) {
			return definition.returnContentType();
		}
		if (XmlService.class.isAssignableFrom(serviceClass)) {
			return XML;
		}
		if (JSonService.class.isAssignableFrom(serviceClass)) {
			return JSON;
		}
		if (TextService.class.isAssignableFrom(serviceClass)) {
			return "text/plain";
		}
		return "application/octet-stream";
	}

	private static Schema<?> responseSchema(String name, ServiceDefinition definition, Class<?> serviceClass) {
		if (JSonService.class.isAssignableFrom(serviceClass)) {
			return new ObjectSchema();
		}
		if (DownloadService.class.isAssignableFrom(serviceClass)) {
			return new BinarySchema();
		}
		if (XmlService.class.isAssignableFrom(serviceClass) && XML.equals(contentType(definition, serviceClass))) {
			// a named root lets the viewers show the response: <admin service="...">
			return new ObjectSchema()
					.xml(new io.swagger.v3.oas.models.media.XML().name("admin"))
					.addProperty("service", new StringSchema().example(name).xml(new io.swagger.v3.oas.models.media.XML().attribute(true)));
		}
		return new StringSchema();
	}

	/**
	 * Sets the examples of a 200 response: a single example, or a list the viewers show in a menu.
	 * A JSON example is set as a JSON value, the other examples as text.
	 */
	private static void addExamples(MediaType mediaType, String contentType, List<ResponseExample> examples) throws IOException {
		if (examples == null || examples.stream().anyMatch(ResponseExample::exempt)) {
			return;
		}
		if (mediaType.getSchema() instanceof BinarySchema) {
			// a file service that answers text, like an export
			mediaType.setSchema(new StringSchema());
		}
		boolean json = contentType.contains("javascript") || contentType.contains("json");
		if (examples.size() == 1) {
			mediaType.setExample(exampleValue(examples.get(0), json));
		} else {
			for (var example : examples) {
				mediaType.addExamples(example.key(), new Example().summary(example.summary()).value(exampleValue(example, json)));
			}
		}
	}

	private static Object exampleValue(ResponseExample example, boolean json) throws IOException {
		var text = example.text();
		return json && example.file().endsWith(".json") ? Json.mapper().readTree(text) : text;
	}

	/**
	 * @return the XML error document of the services, with a missing role and an exception as examples
	 */
	private static MediaType errorMediaType() {
		var schema = errorSchema("Authentication failure: user has not sufficient rights!", "java.lang.IllegalArgumentException");
		schema.addProperty("stacktrace", new StringSchema());
		return new MediaType().schema(schema)
				.addExamples("missingRole", new Example().summary("Missing role").value(XML_HEAD + """
						<error>
						    <message>Authentication failure: user has not sufficient rights!</message>
						</error>
						"""))
				.addExamples("exception", new Example().summary("Exception").value(XML_HEAD + """
						<error>
						    <message>The parameter 'context' is required!</message>
						    <exception>java.lang.IllegalArgumentException</exception>
						    <stacktrace><![CDATA[java.lang.IllegalArgumentException: The parameter 'context' is required!
						    at com.twinsoft.convertigo.engine.admin.util.ServiceUtils.getRequiredParameter(ServiceUtils.java:66)
						    ...]]></stacktrace>
						</error>
						"""));
	}

	private static Schema<?> errorSchema(String message, String exception) {
		return new ObjectSchema()
				.xml(new io.swagger.v3.oas.models.media.XML().name("error"))
				.addProperty("message", new StringSchema().example(message))
				.addProperty("exception", new StringSchema().example(exception));
	}

	private static void addProperty(ObjectSchema object, ServiceParameterDefinition parameter) {
		var schema = schema(parameter);
		schema.setDescription(parameterDescription(parameter));
		object.addProperty(parameter.name(), schema);
		if (parameter.required()) {
			object.addRequiredItem(parameter.name());
		}
	}

	private static Schema<?> schema(ServiceParameterDefinition parameter) {
		Schema<?> schema = switch (parameter.type()) {
		case BOOLEAN -> new BooleanSchema();
		case INTEGER -> new IntegerSchema();
		case NUMBER -> new NumberSchema();
		case FILE -> new BinarySchema();
		default -> new StringSchema();
		};
		if (parameter.values().length > 0) {
			var values = new StringSchema();
			values.setEnum(List.of(parameter.values()));
			schema = values;
		}
		if (!parameter.example().isEmpty() && parameter.in() != In.BODY) {
			schema.setExample(parameter.example());
		}
		if (parameter.multiple()) {
			return new ArraySchema().items(schema);
		}
		return schema;
	}

	private static String parameterDescription(ServiceParameterDefinition parameter) {
		var sb = new StringBuilder(parameter.description());
		switch (parameter.type()) {
		case JSON -> sb.append(" (JSON)");
		case DATE -> sb.append(" (format `yyyy-MM-dd HH:mm:ss,SSS`)");
		default -> {}
		}
		var name = parameter.name();
		if (name.endsWith("{i}")) {
			var prefix = name.substring(0, name.length() - 3);
			sb.append(". Indexed: `").append(prefix).append("0`, `").append(prefix).append("1`... until the first missing index");
		} else if (name.endsWith("*")) {
			sb.append(". Any parameter starting with `").append(name, 0, name.length() - 1).append('`');
		}
		if (parameter.multiple()) {
			sb.append(". Repeat the parameter for several values");
		}
		return sb.toString();
	}

	/**
	 * Writes the description of the admin services to a file.
	 * <p>
	 * Arguments: the output file (.yaml or .json), the server URL, the version (empty for the product version), then options:
	 * <code>--exclude=&lt;prefix&gt;</code> skips the services starting with this prefix (repeatable).
	 */
	public static void main(String[] args) throws Exception {
		var output = Path.of(args[0]);
		var serverUrl = args.length > 1 ? args[1] : "/convertigo/admin/services";
		var version = args.length > 2 && !args[2].isEmpty() ? args[2] : ProductVersion.productVersion;
		var excludes = new ArrayList<String>();
		for (int i = 3; i < args.length; i++) {
			if (args[i].startsWith("--exclude=")) {
				excludes.add(args[i].substring(10));
			}
		}
		var openApi = build(serverUrl, version, name -> excludes.stream().noneMatch(name::startsWith));
		var text = output.toString().endsWith(".json") ? toJson(openApi) : toYaml(openApi);
		if (output.getParent() != null) {
			Files.createDirectories(output.getParent());
		}
		Files.writeString(output, text);
		System.out.println(openApi.getPaths().size() + " services written to " + output);
	}
}
