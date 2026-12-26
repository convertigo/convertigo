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

package com.twinsoft.convertigo.engine;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.io.StringReader;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.SortedSet;
import java.util.StringTokenizer;
import java.util.TreeSet;

import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.io.FileUtils;
import org.apache.log4j.MDC;
import org.apache.log4j.PropertyConfigurator;
import org.apache.log4j.helpers.OptionConverter;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.ThreadContext;
import org.apache.logging.log4j.core.Filter;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;
import org.apache.logging.log4j.core.impl.ThrowableProxy;
import org.apache.logging.log4j.core.time.Instant;
import org.apache.logging.log4j.message.Message;
import org.apache.logging.log4j.message.SimpleMessage;
import org.apache.logging.log4j.util.ReadOnlyStringMap;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.events.PropertyChangeEvent;
import com.twinsoft.convertigo.engine.events.PropertyChangeEventListener;
import com.twinsoft.convertigo.engine.flow.FlowEngineBridge;
import com.twinsoft.convertigo.engine.sessions.SessionStoreMode;
import com.twinsoft.convertigo.engine.sessions.RedisStartupFallback;
import com.twinsoft.convertigo.engine.sessions.RedisTopology;
import com.twinsoft.convertigo.engine.sync.SharedWorkspaceSyncManager;
import com.twinsoft.convertigo.engine.util.Crypto2;
import com.twinsoft.convertigo.engine.util.GenericUtils;
import com.twinsoft.convertigo.engine.util.JsonLogLayout;
import com.twinsoft.convertigo.engine.util.PropertiesUtils;
import com.twinsoft.convertigo.engine.util.RecursionGuard;
import com.twinsoft.convertigo.engine.util.RequiredProjects;

public class EnginePropertiesManager {
	private enum Visibility { VISIBLE, HIDDEN, HIDDEN_CLOUD, HIDDEN_SERVER };

	private @Retention(RetentionPolicy.RUNTIME)
	@interface CategoryOptions {
		Visibility visibility() default Visibility.VISIBLE;
		Role[] viewRoles() default {};
		Role[] configRoles() default {};
	}

	private @Retention(RetentionPolicy.RUNTIME)
	@interface PropertyOptions {
		Visibility visibility() default Visibility.VISIBLE;
		boolean advance() default false;
		Class<? extends ComboEnum> combo() default EmptyCombo.class;
		PropertyType propertyType() default PropertyType.Text;
		boolean ciphered() default false;
		/** the project a property requires, as a bean of database_objects.xml: listed only while it is loaded */
		String requires() default "";
	}

	/**
	 * The propertEnginePropertiesManagerr the Convertigo engine.
	 */
	public static final String PROPERTIES_FILE_NAME = "/engine.properties";

	private static final String SYSTEM_PROP_PREFIX = "convertigo.engine.";

	private static String STUDIO_APPLICATION_SERVER_CONVERTIGO_URL = null;

	public interface ComboEnum {
		String getDisplay();
		String getValue();
	}

	private enum EmptyCombo implements ComboEnum {
		;

		public String getDisplay() {
			return null;
		}

		public String getValue() {
			return null;
		}
	}
	
	private enum RootLogLevels implements ComboEnum {
		FATAL,
		ERROR,
		WARN,
		INFO,
		DEBUG,
		TRACE;

		public String getDisplay() {
			return name();
		}

		public String getValue() {
			return name();
		}
	}
	
	private enum LogLevels implements ComboEnum {
		INHERITED ("", "Inherited from root logger"),
		FATAL,
		ERROR,
		WARN,
		INFO,
		DEBUG,
		TRACE;

		final String display;
		final String value;

		LogLevels(String value, String display) {
			this.display = display;
			this.value = value;
		}

		LogLevels() {
			this.display = name();
			this.value = name();
		}

		public String getDisplay() {
			return display;
		}

		public String getValue() {
			return value;
		}
	}

	/** the scope of an optimization: the native sequences and their calls, every requestable, or none */
	private enum NativeScope implements ComboEnum {
		native_ ("native", "native: the native sequences and their calls"),
		all ("all", "all: every requestable"),
		off ("false", "false: none, as before");

		final String display;
		final String value;

		NativeScope(String value, String display) {
			this.display = display;
			this.value = value;
		}

		public String getDisplay() {
			return display;
		}

		public String getValue() {
			return value;
		}
	}

	/** the format of the standard console output */
	private enum LogStdoutFormat implements ComboEnum {
		text ("text", "text: the lines of engine.log"),
		json ("json", "json: one JSON object per line"),
		json_ecs ("json-ecs", "json-ecs: one JSON object per line with the Elastic Common Schema fields");

		final String display;
		final String value;

		LogStdoutFormat(String value, String display) {
			this.display = display;
			this.value = value;
		}

		public String getDisplay() {
			return display;
		}

		public String getValue() {
			return value;
		}
	}

	/** the preparation in the background of the runtimes of the projects, before their first requests */
	private enum RuntimeWarmup implements ComboEnum {
		auto ("auto", "auto: on a server, not in the Studio"),
		on ("on", "on: also in the Studio"),
		off ("off", "off: never, prepared by their first requests as before");

		final String display;
		final String value;

		RuntimeWarmup(String value, String display) {
			this.display = display;
			this.value = value;
		}

		public String getDisplay() {
			return display;
		}

		public String getValue() {
			return value;
		}
	}

	/** the watchdog that stops the processes of the engine when it dies abruptly */
	private enum ProcessReaperMode implements ComboEnum {
		auto ("auto", "auto: except in a container whose main process is the engine, which stops with it"),
		on ("on", "on: always"),
		off ("off", "off: never, the next start of the engine stops what a dead engine left");

		final String display;
		final String value;

		ProcessReaperMode(String value, String display) {
			this.display = display;
			this.value = value;
		}

		public String getDisplay() {
			return display;
		}

		public String getValue() {
			return value;
		}
	}

	/** the disk cache of the classes generated for the JavaScript code of the files of projects */
	private enum BytecodeCache implements ComboEnum {
		auto ("auto", "auto: in a running engine, as long as loading the classes saves at least a quarter of compiling them"),
		on ("on", "on: always"),
		off ("off", "off: never, compiled at each start as before");

		final String display;
		final String value;

		BytecodeCache(String value, String display) {
			this.display = display;
			this.value = value;
		}

		public String getDisplay() {
			return display;
		}

		public String getValue() {
			return value;
		}
	}

	/** the disk cache of the authoring responses of the runtime providers */
	private enum AuthoringCache implements ComboEnum {
		auto ("auto", "auto: in a running engine"),
		on ("on", "on: always"),
		off ("off", "off: never, computed again after each start as before");

		final String display;
		final String value;

		AuthoringCache(String value, String display) {
			this.display = display;
			this.value = value;
		}

		public String getDisplay() {
			return display;
		}

		public String getValue() {
			return value;
		}
	}

	/** the preparation in the background of the authoring responses of the runtime providers */
	private enum AuthoringWarmup implements ComboEnum {
		auto ("auto", "auto: on a server with the web Studio enabled, not in the Studio"),
		on ("on", "on: also in the Studio"),
		off ("off", "off: never, computed by the first calls of the Studio as before");

		final String display;
		final String value;

		AuthoringWarmup(String value, String display) {
			this.display = display;
			this.value = value;
		}

		public String getDisplay() {
			return display;
		}

		public String getValue() {
			return value;
		}
	}

	private enum XsltEngine implements ComboEnum {
		xalan_xslt ("xalan/xslt", "Java Xalan"),
		xalan_xsltc ("xalan/xsltc", "Java Xalan (XSLTC)");

		final String display;
		final String value;

		XsltEngine(String value, String display) {
			this.display = display;
			this.value = value;
		}

		public String getDisplay() {
			return display;
		}

		public String getValue() {
			return value;
		}
	}

	private enum RedisSslVerificationMode implements ComboEnum {
		DEFAULT("", "Default (STRICT - certificate and hostname)"),
		STRICT("STRICT", "STRICT - certificate and hostname"),
		CA_ONLY("CA_ONLY", "CA_ONLY - certificate only, ignore hostname"),
		NONE("NONE", "NONE - no certificate verification");

		final String display;
		final String value;

		RedisSslVerificationMode(String value, String display) {
			this.display = display;
			this.value = value;
		}

		public String getDisplay() {
			return display;
		}

		public String getValue() {
			return value;
		}
	}

	private enum RedisSslStoreType implements ComboEnum {
		DEFAULT("", "Default"),
		PKCS12("PKCS12", "PKCS12 - PKCS#12 store"),
		JKS("JKS", "JKS - Java KeyStore"),
		PEM("PEM", "PEM - certificate/key files");

		final String display;
		final String value;

		RedisSslStoreType(String value, String display) {
			this.display = display;
			this.value = value;
		}

		public String getDisplay() {
			return display;
		}

		public String getValue() {
			return value;
		}
	}

	/** The web Studio on a server (web_studio). */
	public enum WebStudio implements ComboEnum {
		disabled ("disabled"),
		enabled ("enabled: edit the projects from the administration console");

		final String display;

		WebStudio(String display) {
			this.display = display;
		}

		public String getDisplay() {
			return display;
		}

		public String getValue() {
			return name();
		}
	}

	/** What a server builds (server_build), each level allowing those before it. */
	public enum ServerBuild implements ComboEnum {
		none ("nothing"),
		sources ("the Java sources of the projects (libs/src) and the jars they declare (libs/jars.yaml)"),
		studio ("the Java sources and the builds started by an administrator (nodejs, npm)"),
		all ("all, also the applications deployed without their build");

		final String display;

		ServerBuild(String display) {
			this.display = display;
		}

		public String getDisplay() {
			return display;
		}

		public String getValue() {
			return name();
		}

		/** @return whether this level allows what the given one allows */
		public boolean allows(ServerBuild level) {
			return compareTo(level) >= 0;
		}
	}

	public enum ProxyMode implements ComboEnum {
		off ("disabled"),
		auto ("automatic"),
		manual ("manual");

		final String display;
		final String value;

		ProxyMode(String display) {
			this.display = display;
			this.value = name();
		}

		public String getDisplay() {
			return display;
		}

		public String getValue() {
			return value;
		}
	}

	public enum ProxyMethod implements ComboEnum {
		anonymous ("anonymous"),
		basic ("basic"),
		ntlm ("NTLM");

		final String display;
		final String value;

		ProxyMethod(String display) {
			this.display = display;
			this.value = name();
		}

		public String getDisplay() {
			return display;
		}

		public String getValue() {
			return value;
		}
	}

	public enum PropertyType { Text, PasswordHash, PasswordPlain, Boolean, Combo, Array };

	public enum PropertyCategory {
		Main ("Main Parameters"),
		@CategoryOptions(visibility = Visibility.HIDDEN_CLOUD)
		Session ("Session Management"),
		Account ("Accounts and Security"),
		@CategoryOptions(viewRoles = {Role.LOGS_VIEW, Role.LOGS_CONFIG}, configRoles = {Role.LOGS_CONFIG})
		Logs ("Logs"),
		@CategoryOptions(viewRoles = {Role.LOGS_VIEW, Role.LOGS_CONFIG}, configRoles = {Role.LOGS_CONFIG})
		Context ("Real-time Activity Monitoring"),
		XmlGeneration ("XML Generation"),
		HttpClient ("HTTP Client"),
		Network ("Network"),
		Proxy ("Proxy"),
		@CategoryOptions(viewRoles = {Role.CERTIFICATE_VIEW, Role.CERTIFICATE_CONFIG}, configRoles = {Role.CERTIFICATE_CONFIG})
		Ssl ("SSL"),
		@CategoryOptions(viewRoles = {Role.CACHE_VIEW, Role.CACHE_CONFIG}, configRoles = {Role.CACHE_CONFIG})
		Cache ("Cache"),
		@CategoryOptions(visibility = Visibility.HIDDEN)
		Carioca ("Legacy Carioca Portal"),
		@CategoryOptions(visibility = Visibility.HIDDEN_CLOUD)
		Analytics ("Analytics"),
		Notifications ("Notifications"),
		MobileBuilder ("Mobile Builder"),
		@CategoryOptions(visibility = Visibility.HIDDEN_CLOUD)
		FullSync ("FullSync")
		;

		final String displayName;

		PropertyCategory(String displayName) {
			this.displayName = displayName;
		}

		public String getDisplayName() {
			return displayName;
		}

		public boolean isVisible() {
			CategoryOptions categoryOptions = GenericUtils.getAnnotation(CategoryOptions.class, this);
			if (categoryOptions != null) {
				Visibility visibility = categoryOptions.visibility();
				switch (visibility) {
				case VISIBLE: return true;
				case HIDDEN_CLOUD: return !Engine.isCloudMode();
				case HIDDEN: return false;
				case HIDDEN_SERVER: return !Engine.isEngineMode();
				}
			}
			return true;
		}

		public Role[] viewRoles() {
			CategoryOptions categoryOptions = GenericUtils.getAnnotation(CategoryOptions.class, this);
			Role[] roles = categoryOptions == null ? new Role[0] : categoryOptions.viewRoles();
			return joinRoles(new Role[] {Role.CONFIG_VIEW, Role.CONFIG_CONFIG}, roles);
		}

		public Role[] configRoles() {
			CategoryOptions categoryOptions = GenericUtils.getAnnotation(CategoryOptions.class, this);
			Role[] roles = categoryOptions == null ? new Role[0] : categoryOptions.configRoles();
			return joinRoles(new Role[] {Role.CONFIG_CONFIG}, roles);
		}

		private static Role[] joinRoles(Role[]... roleArrays) {
			int size = 0;
			for (Role[] roles : roleArrays) {
				size += roles.length;
			}
			Role[] joined = Arrays.copyOf(roleArrays[0], size);
			int offset = roleArrays[0].length;
			for (int i = 1; i < roleArrays.length; i++) {
				System.arraycopy(roleArrays[i], 0, joined, offset, roleArrays[i].length);
				offset += roleArrays[i].length;
			}
			return joined;
		}

		public static PropertyCategory[] getSortedValues() {
			PropertyCategory[] properties = values();
			Arrays.sort(properties, PropertyByNameComparator.INSTANCE);
			return properties;
		}

		private static class PropertyByNameComparator implements Comparator<PropertyCategory> {

			public static final Comparator<PropertyCategory> INSTANCE = new PropertyByNameComparator();

			public int compare(PropertyCategory enum1, PropertyCategory enum2) {	 
				if (enum1.equals(Main)) {
					return -1;
				}
				if (enum2.equals(Main)) {
					return 1;
				}
				return enum1.getDisplayName().compareTo(enum2.getDisplayName());
			}

		}
	};

	/**
	 * The engine properties. The description of a property is its label in the Configuration page of the
	 * Administration Console and in the preferences of the Studio.
	 * <p>
	 * When you add a property, or change its behavior, its default value or its description, update its
	 * documentation in convertigo-doc (https://github.com/convertigo/convertigo-doc): the Configuration chapter of
	 * operating-guide/using-convertigo-administration-console/index.md and, for a setting that matters on a
	 * production server, operating-guide/production-deployment-recommendations/index.md.
	 */
	@PropertyOptions
	public enum PropertyName {
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean, visibility = Visibility.HIDDEN)
		TIMING_TRACE_ALLOCATIONS ("timing.trace.allocations", "false", "Attribute allocations by node and boundary (diagnostic)", PropertyCategory.Main),
		@PropertyOptions(requires = FlowEngineBridge.ENGINE_PROJECT)
		JAVASCRIPT_RUNTIME_POOL_SIZE ("javascript.runtime_pool_size", "0", "Maximum retained isolated runtimes per provider (0: 8 in Studio, 128 on server; maximum 256)", PropertyCategory.Main),
		@PropertyOptions(requires = FlowEngineBridge.ENGINE_PROJECT)
		JAVASCRIPT_RUNTIME_IDLE_SECONDS ("javascript.runtime_idle_seconds", "300", "Discard idle execution runtimes on subsequent pool access after this delay (seconds)", PropertyCategory.Main),
		@PropertyOptions(propertyType = PropertyType.Boolean, requires = FlowEngineBridge.ENGINE_PROJECT)
		JAVASCRIPT_RUNTIME_REENTRANT ("javascript.runtime_reentrant", "true", "Reuse a compatible caller runtime for nested execution on the same thread and project generation", PropertyCategory.Main),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = RuntimeWarmup.class, requires = FlowEngineBridge.ENGINE_PROJECT)
		JAVASCRIPT_RUNTIME_WARMUP ("javascript.runtime_warmup", "auto", "Prepare in the background, once the projects are loaded at the start of the engine and when a project is loaded again (deployed, imported, reloaded) for it and the projects referencing it, the runtimes of their requestables run by a runtime provider: blocks, modules and the execution plan of each requestable, compiled as their first requests would, so that these requests do not wait for them. Nothing is executed. One thread of low priority, stopped with the engine. auto: on a server, not in the Studio; on: also in the Studio; off: never", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		NPM_ALLOW_ALL_SCRIPTS ("npm.allow_all_scripts", "true", "Let npm (npm 11 and later) run dependency install scripts as npm 10 did when the project has no script policy. The engine and Studio keep an existing npm_config_dangerously_allow_all_scripts environment setting", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Combo, combo = ProcessReaperMode.class)
		PROCESS_REAPER ("process_reaper", "auto", "Stop the processes the engine launched (builds, development servers, PouchDB server, Process execute steps) when the engine dies abruptly, with a small watchdog process started with the first of them. auto: except in a container whose main process is the engine, which stops with it; on: always; off: never, the next start of the engine stops them", PropertyCategory.Main),
		/** MAIN */
		@PropertyOptions(visibility = Visibility.HIDDEN_CLOUD)
		APPLICATION_SERVER_CONVERTIGO_URL ("application_server.convertigo.url", "http://localhost:" + (Engine.isStudioMode() ? "1" : "2")+ "8080/convertigo", "Convertigo Server local URL", PropertyCategory.Main),
		@PropertyOptions(visibility = Visibility.HIDDEN_CLOUD)
		APPLICATION_SERVER_CONVERTIGO_ENDPOINT ("application_server.convertigo.endpoint", "", "Convertigo Server endpoint URL", PropertyCategory.Main),
		DOCUMENT_THREADING_MAX_WORKER_THREADS ("document.threading.max_worker_threads", "1000", "Maximum number of worker threads", PropertyCategory.Main),
		CONVERTIGO_MAX_CONTEXTS ("convertigo.max_context", "1500", "Maximum number of contexts", PropertyCategory.Main),
		GIT_CONTAINER ("convertigo.git.container", new File(Engine.USER_WORKSPACE_PATH, "git").getAbsolutePath(), "Git container (autoimport)", PropertyCategory.Main),
		@PropertyOptions(propertyType = PropertyType.Boolean)
		XSRF_ADMIN ("convertigo.xsrf.admin", "true", "Enable XSRF protection for Administration Console", PropertyCategory.Main),
		@PropertyOptions(propertyType = PropertyType.Boolean)
		XSRF_API ("convertigo.xsrf.projects", "false", "Enable XSRF protection for projects", PropertyCategory.Main),

		/** MAIN ADVANCE */
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		CONVERTIGO_PRODUCT_VERSION_CHECK ("convertigo.product_version_check", "true", "Product version check", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		HIDE_PRODUCT_VERSION_IN_API_SPECS ("hide_product_version_in_api_specs", "false", "Hide product version in generated API specifications", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		ALLOW_XML_PROJECT_LOADING ("allow_xml_project_loading", "false", "Allow loading projects stored in the legacy XML format; when disabled only the YAML project format (c8oProject.yaml) is accepted", PropertyCategory.Main),
		JAVASCRIPT_DEBUGGER_PAUSE_TIMEOUT ("javascript.debugger.pause_timeout", "120", "Maximum JavaScript debugger pause in seconds (1 to 3600)", PropertyCategory.Main),
		@PropertyOptions(propertyType = PropertyType.Boolean)
		JAVASCRIPT_DEBUGGER ("javascript.debugger", "false", "Allow administrator JavaScript debug sessions on this server", PropertyCategory.Main),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = WebStudio.class, visibility = Visibility.HIDDEN)
		WEB_STUDIO ("web_studio", "disabled", "Web Studio in the administration console, to edit projects on this server (always enabled in the Studio)", PropertyCategory.Main),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = ServerBuild.class)
		SERVER_BUILD ("server_build", "none", "What this server builds: the Java sources and declared jars of the projects, also the builds started by an administrator (nodejs, npm), also the applications deployed without their build (always all in the Studio)", PropertyCategory.Main),
		// Retained to read existing configurations; timeouts always cancel cooperatively.
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean, visibility = Visibility.HIDDEN)
		DOCUMENT_THREADING_USE_STOP_METHOD ("document.threading.use_stop_method", "false", "Obsolete: request timeouts use cooperative interruption", PropertyCategory.Main),
		@PropertyOptions(advance = true)
		POOL_MANAGER_TIMEOUT ("pool.manager.timeout", "-1", "Time allowed for pool management task in seconds (-1 for disable)", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean, visibility = Visibility.HIDDEN_CLOUD)
		PROJECTS_DATA_COMPATIBILITY_MODE ("projects_data.compatibility_mode", "false", "Enable the compatibility mode for projects data (required for JSP usage); engine restart required", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		SEQUENCE_STEPS_USE_SAME_JSESSION ("sequence.steps.use_same_jsession", "true", "Use same JSESSIONID for sequences and steps", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		SOAP_REQUEST_ADD_XML_ENCODING_CHARSET ("soap.request.add_xml_encoding_charset", "false", "Add XML encoding charset for SOAP requests", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		THROW_HTTP_500 ("throw_http_500", "false", "Throw HTTP 500 in case of unrecoverable servlet error", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		THROW_HTTP_500_SOAP_FAULT ("throw_http_500.soap_fault", "true", "Throw HTTP 500 in case of SOAP fault", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		HIDING_ERROR_INFORMATION ("hiding_error_information", "false", "Hide all error information: errors are returned to clients without any detail and XML responses without the product comment; the 'Show error' properties are then ignored", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		SHOW_ERROR_REQUESTABLE_INFORMATION ("show_error_requestable_information", "true", "Show error requestable information: the project, connector, transaction and sequence names of the failed requestable", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		SHOW_ERROR_CONTEXT_INFORMATION ("show_error_context_information", "false", "Show error context information: the text values stored in the context of the failed request", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		SHOW_ERROR_TYPE ("show_error_type", "true", "Show error type: 'c8o' for an engine error, 'project' for an error raised by the project", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		SHOW_ERROR_CODE ("show_error_code", "true", "Show error code: the code set by an Error structure step of the project, -1 otherwise", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		SHOW_ERROR_MESSAGE ("show_error_message", "true", "Show error message: the message of the error", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		SHOW_ERROR_DETAIL ("show_error_detail", "true", "Show error detail: the details of the error, such as those set by an Error structure step", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		SHOW_ERROR_EXCEPTION ("show_error_exception", "false", "Show error exception: the Java class of the exception", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		SHOW_ERROR_STACKTRACE ("show_error_stacktrace", "false", "Show error stacktrace: the Java stack trace of the exception", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean, visibility = Visibility.HIDDEN)
		UPDATE_STEPS ("update.steps", "false", "Update steps", PropertyCategory.Main),
		@PropertyOptions(advance = true, visibility = Visibility.HIDDEN)
		CRYPTO_PASSPHRASE ("crypto.passphrase", "A8dkLmsdfkKze0e34FGh", "Cryptographic services passphrase", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		ZIP_BACKUP_OLD_PROJECT ("project.zip_backup_old", "false", "Automatically performs a dated zip backup of replaced projects", PropertyCategory.Main),
		@PropertyOptions(advance = true)
		CORS_POLICY ("cors.policy", "=Origin", "CORS Policy\n• empty: disallow all\n• '=Origin': use client 'Origin' header\n• 'url1#url2#url3': allow if 'Origin' one of 'url'", PropertyCategory.Main),
		@PropertyOptions(advance = true, visibility = Visibility.HIDDEN_CLOUD)
		DELEGATE_URL ("delegate.url", "", "Delegate URL for extra functionality", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean, visibility = Visibility.HIDDEN_CLOUD)
		AUTO_GC ("auto.gc", "false", "Automatically GC on low usage (every 10 min)", PropertyCategory.Main),
		@PropertyOptions(advance = true, visibility = Visibility.HIDDEN_CLOUD)
		LOCAL_WORK_DIRECTORY ("local_work.directory", "", "Local working directory: fast storage, not shared between instances, content reused when still valid (empty: project folders); engine restart required", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Combo, combo = NativeScope.class, visibility = Visibility.HIDDEN)
		JAVASCRIPT_SHARED_CLASS_CACHE ("javascript.shared_class_cache", "native", "Share between the requests the JavaScript description of the Java classes used by the scripts, instead of building it again for each requestable. native: for the native sequences and their calls; all (or true): for every requestable; false: built for each requestable, as before", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Combo, combo = NativeScope.class, visibility = Visibility.HIDDEN)
		ENGINE_COPY_ON_DEMAND ("engine.copy_on_demand", "native", "Copy for a request only the sequence, connector and transaction it uses, instead of all the sequences and connectors of the project and all the transactions of the connector. native: for the native sequences and their calls; all (or true): for every request; false: all of them, as before", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Combo, combo = NativeScope.class, visibility = Visibility.HIDDEN)
		CLASSLOADER_LOOKUP_CACHE ("classloader.lookup_cache", "native", "Remember the classes the class loaders of the projects found or did not find, instead of looking them up again in each request. native: for the lookups of the native sequences and their calls; all (or true): for every lookup; false: looked up each time, as before", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean, visibility = Visibility.HIDDEN)
		REQUESTABLE_NATIVE_JSON ("requestable.native_json", "true", "Enable native JSON requestable results", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean, visibility = Visibility.HIDDEN)
		NATIVE_INLINE_CALLS ("native.inline_calls", "true", "Run the native calls of a native sequence (sub-sequences and transactions called with __nativeCall) in the thread of the caller instead of a new requestable thread (false: a requestable thread for each call, as before)", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean, visibility = Visibility.HIDDEN)
		TIMING_TRACE ("timing.trace", "false", "Log the start and the duration of each request, requestable, HTTP call and CouchDB transaction (cems.Engine, WARN), to break down the time of a request", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean, visibility = Visibility.HIDDEN)
		XML_COUNT_DOCUMENTS ("xml.count_documents", "false", "Count the XML documents, document builders and factories each request creates and the documents it serializes, and log them at the end of the request (cems.Engine, WARN)", PropertyCategory.Main),

		STACK_LIMIT_PROTECTION ("stack.limit.protection", "1000", "Stack limit protection — maximum recursion depth for protected engine operations, counting the root as level 1. Zero or a negative value disables this limit", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Combo, combo = NativeScope.class, visibility = Visibility.HIDDEN)
		JAVASCRIPT_SHARED_SCOPE ("javascript.shared_scope", "native", "native: the native sequences (Sequence.nativeExecution) and their calls run their JavaScript in a light scope over one sealed scope of the standard objects, instead of building the standard objects again for each request; all: every requestable does (its scripts then cannot change the standard objects); false: none", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Combo, combo = BytecodeCache.class)
		JAVASCRIPT_BYTECODE_CACHE ("javascript.bytecode_cache", "auto", "Keep on disk the classes generated for the JavaScript code of the files of projects, in their _private folder (moved to the local working directory when configured), to load them at the next start instead of compiling them again. auto: in a running engine, turned off for the run when loading does not save at least a quarter of the compilation; on: always; off: never", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Combo, combo = AuthoringCache.class, requires = FlowEngineBridge.ENGINE_PROJECT)
		JAVASCRIPT_AUTHORING_CACHE ("javascript.authoring_cache", "auto", "Keep on disk, in the local working directory when configured (else in the workspace), the authoring responses of the runtime providers that the Studio asks first (project trees, palettes, catalogs), keyed by the version of the engine, the provider, the request and the state of the files of the project and of the projects it uses, so that they are not computed again after a restart. Bounded to 256 MB, the entries read least recently removed first; a response showing the value of a secret global symbol is never written. auto: in a running engine; on: always; off: never", PropertyCategory.Main),
		@PropertyOptions(advance = true, propertyType = PropertyType.Combo, combo = AuthoringWarmup.class, requires = FlowEngineBridge.ENGINE_PROJECT)
		JAVASCRIPT_AUTHORING_WARMUP ("javascript.authoring_warmup", "auto", "Prepare in the background, from the first call of the web Studio after a start, the authoring responses of the runtime providers missing from the disk cache (javascript.authoring_cache): the tree of each loaded project, then the palettes of the projects opened in the Studio. One thread of low priority, waiting for the Studio calls in progress, stopped with the engine. auto: on a server with the web Studio enabled, not in the Studio; on: also in the Studio; off: never", PropertyCategory.Main),

		/** ACCOUNTS */
		@PropertyOptions(visibility = Visibility.HIDDEN_CLOUD)
		ADMIN_USERNAME ("admin.username", "admin", "Admin username", PropertyCategory.Account),
		@PropertyOptions(visibility = Visibility.HIDDEN_CLOUD, propertyType = PropertyType.PasswordHash)
		ADMIN_PASSWORD ("admin.password", encodeValue(PropertyType.PasswordHash, "admin"), "Admin password", PropertyCategory.Account),
		@PropertyOptions(propertyType = PropertyType.Boolean)
		ANONYMOUS_DASHBOARD ("anonymous.dashboard", Engine.isStudioMode() ? "true" : "false", "Allow anonymous access to /dashboard", PropertyCategory.Account),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		SECURITY_FILTER ("security.filter", "false", "Security Filter", PropertyCategory.Account),
		@PropertyOptions(advance = true)
		USER_PASSWORD_REGEX ("user.password.regexp", "^(?=.*\\d)(?=.*[a-z])(?=.*[A-Z])[\\w~@#$%^&*+=`|{}:;!.?\\\"()\\[\\]-]{8,20}$", "RegularExpression used to validate password change for Admin accounts.", PropertyCategory.Account),
		@PropertyOptions(advance = true)
		USER_PASSWORD_INSTRUCTION ("user.password.instruction", "must respect at least 1 lowercase, 1 uppercase, 1 digit and between 8-20 characters.", "Instruction in case of RegularExpression failure for password change.", PropertyCategory.Account),

		/** LOGS */
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean, visibility = Visibility.HIDDEN_CLOUD)
		LOG_FILE_ENABLE("log.file.enable", "true", "Log into files", PropertyCategory.Logs),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean, visibility = Visibility.HIDDEN_CLOUD)
		LOG_STDOUT_ENABLE("log.stdout.enable", "false", "Log into the standard console output", PropertyCategory.Logs),
		@PropertyOptions(advance = true, propertyType = PropertyType.Combo, combo = LogStdoutFormat.class, visibility = Visibility.HIDDEN_CLOUD)
		LOG_STDOUT_FORMAT("log.stdout.format", LogStdoutFormat.text.getValue(), "Format of the standard console output: text (the lines of engine.log), json (one JSON object per line, with the contextual parameters as fields) or json-ecs (the same with the Elastic Common Schema fields); engine.log keeps its format", PropertyCategory.Logs),
		@PropertyOptions(advance = true)
		LOG4J_MESSAGE_TRUNCATE("log4j.message.truncate", "" + DEFAULT_LOG_MESSAGE_MAX_LENGTH, "Maximum number of characters per log message before truncation (-1 means unlimited)", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = RootLogLevels.class)
		LOG4J_LOGGER_CEMS ("log4j.logger.cems", RootLogLevels.INFO.getValue(), "Root logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_ADMIN ("log4j.logger.cems.Admin", LogLevels.WARN.getValue(), "Admin logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = RootLogLevels.class)
		LOG4J_LOGGER_CEMS_CONTEXT_AUDIT ("log4j.logger.cems.Context.Audit", RootLogLevels.INFO.getValue(), "Audit context logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_BEANS ("log4j.logger.cems.Beans", LogLevels.INHERITED.getValue(), "Beans logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_BILLERS ("log4j.logger.cems.Billers", LogLevels.WARN.getValue(), "Billers logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_CACHEMANAGER ("log4j.logger.cems.CacheManager", LogLevels.WARN.getValue(), "Cache manager logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_CERTIFICATEMANAGER ("log4j.logger.cems.CertificateManager", LogLevels.WARN.getValue(), "Certificate manager logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_CONTEXT ("log4j.logger.cems.Context", LogLevels.INHERITED.getValue(), "Context logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_CONTEXTMANAGER ("log4j.logger.cems.ContextManager", LogLevels.WARN.getValue(), "Context manager logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_CDBMANAGER ("log4j.logger.cems.CouchDbManager", LogLevels.WARN.getValue(), "Couch DB manager output logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_DATABASEOBJECTMANAGER ("log4j.logger.cems.DatabaseObjectManager", LogLevels.WARN.getValue(), "Database objects manager logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_DEVICES ("log4j.logger.cems.Devices", LogLevels.INFO.getValue(), "Devices output logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_EMULATORS ("log4j.logger.cems.Emulators", LogLevels.INFO.getValue(), "Emulators output logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_ENGINE ("log4j.logger.cems.Engine", LogLevels.INHERITED.getValue(), "Engine logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_JOBMANAGER ("log4j.logger.cems.JobManager", LogLevels.WARN.getValue(), "Job manager logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_PROXYMANAGER ("log4j.logger.cems.ProxyManager", LogLevels.INFO.getValue(), "Proxy manager logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_REDIS ("log4j.logger.cems.Redis", LogLevels.WARN.getValue(), "Redis session/store logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_SCHEDULER ("log4j.logger.cems.Scheduler", LogLevels.INFO.getValue(), "Scheduler output logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_SECURITYFILTER ("log4j.logger.cems.SecurityFilter", LogLevels.WARN.getValue(), "Security filter output logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_SECURITYTOKENMANAGER ("log4j.logger.cems.SecurityTokenManager", LogLevels.INFO.getValue(), "Security token manager output logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_SITECLIPPER ("log4j.logger.cems.SiteClipper", LogLevels.INFO.getValue(), "Site clipper output logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_STATISTICS ("log4j.logger.cems.Statistics", LogLevels.INFO.getValue(), "Statistics logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class, visibility = Visibility.HIDDEN_SERVER)
		// INFO in the Electron Studio, whose Studio log keeps the output of the builds the agents of the Assistant read
		LOG4J_LOGGER_CEMS_STUDIO ("log4j.logger.cems.Studio", Engine.isDesktopStudio() && !Engine.isStudioMode() ? LogLevels.INFO.getValue() : LogLevels.WARN.getValue(), "Studio logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_TRACEPLAYERMANAGER ("log4j.logger.cems.TracePlayerManager", LogLevels.WARN.getValue(), "Trace player manager logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_USAGEMONITOR ("log4j.logger.cems.UsageMonitor", LogLevels.WARN.getValue(), "Usage monitor logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_CONTEXT_USER ("log4j.logger.cems.Context.User", LogLevels.INHERITED.getValue(), "User context logger", PropertyCategory.Logs),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = LogLevels.class)
		LOG4J_LOGGER_CEMS_USER ("log4j.logger.cems.User", LogLevels.INFO.getValue(), "User output logger", PropertyCategory.Logs),

		/** LOGS ADVANCE */
		@PropertyOptions(advance = true, visibility = Visibility.HIDDEN)
		LOG_EXPLICIT_VARIABLES ("log.explicit_variables", "contextid,project,sequence,connector,transaction,user,clientip,clienthostname", "Explicit variables", PropertyCategory.Logs),
		// New appender for the Audit logger.
		LOG4J_APPENDER_AUDITAPPENDER ("log4j.appender.AuditAppender", "org.apache.log4j.RollingFileAppender", "Audit appender", PropertyCategory.Logs),
		@PropertyOptions(visibility = Visibility.HIDDEN_CLOUD)
		LOG4J_APPENDER_AUDITAPPENDER_FILE ("log4j.appender.AuditAppender.File","${log.directory}/audit.log", "Audit appender file", PropertyCategory.Logs),
		@PropertyOptions(advance = true, visibility = Visibility.HIDDEN_CLOUD)
		LOG4J_APPENDER_AUDITAPPENDER_LAYOUT ("log4j.appender.AuditAppender.layout","org.apache.log4j.PatternLayout", "Audit appender layout", PropertyCategory.Logs),
		@PropertyOptions(advance = true, visibility = Visibility.HIDDEN)
		LOG4J_APPENDER_AUDITAPPENDER_LAYOUT_CONVERSIONPATTERN ("log4j.appender.AuditAppender.layout.ConversionPattern", "!%c{1} | %d | %-5p | %m%n", "Audit appender layout conversion pattern", PropertyCategory.Logs),
		@PropertyOptions(advance = true)
		LOG4J_APPENDER_AUDITAPPENDER_MAXBACKUPINDEX ("log4j.appender.AuditAppender.MaxBackupIndex", "25", "Audit appender max backup index", PropertyCategory.Logs),
		@PropertyOptions(advance = true)
		LOG4J_APPENDER_AUDITAPPENDER_MAXFILESIZE ("log4j.appender.AuditAppender.MaxFileSize", "10MB", "Audit appender max file size", PropertyCategory.Logs),
		@PropertyOptions(advance = true, visibility = Visibility.HIDDEN_CLOUD)
		LOG4J_APPENDER_CEMSAPPENDER ("log4j.appender.CemsAppender", "org.apache.log4j.RollingFileAppender", "Default appender", PropertyCategory.Logs),
		@PropertyOptions(advance = true)
		LOG4J_APPENDER_CEMSAPPENDER_ENCODING ("log4j.appender.CemsAppender.Encoding","UTF-8", "Default appender encoding (requires JVM restart)", PropertyCategory.Logs),
		@PropertyOptions(visibility = Visibility.HIDDEN_CLOUD)
		LOG4J_APPENDER_CEMSAPPENDER_FILE ("log4j.appender.CemsAppender.File","${log.directory}/engine.log", "Default appender file", PropertyCategory.Logs),
		@PropertyOptions(advance = true, visibility = Visibility.HIDDEN_CLOUD)
		LOG4J_APPENDER_CEMSAPPENDER_LAYOUT ("log4j.appender.CemsAppender.layout","org.apache.log4j.PatternLayout", "Default appender layout", PropertyCategory.Logs),
		@PropertyOptions(advance = true, visibility = Visibility.HIDDEN)
		LOG4J_APPENDER_CEMSAPPENDER_LAYOUT_CONVERSIONPATTERN ("log4j.appender.CemsAppender.layout.ConversionPattern", "!%-28c{1} | %d | %-5p | %-32t | %X{ContextualParameters}%m%n", "Default appender layout conversion pattern", PropertyCategory.Logs),
		@PropertyOptions(advance = true)
		LOG4J_APPENDER_CEMSAPPENDER_MAXBACKUPINDEX ("log4j.appender.CemsAppender.MaxBackupIndex", "25", "Default appender max backup index", PropertyCategory.Logs),
		@PropertyOptions(advance = true)
		LOG4J_APPENDER_CEMSAPPENDER_MAXFILESIZE ("log4j.appender.CemsAppender.MaxFileSize", "10MB", "Default appender max file size", PropertyCategory.Logs),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		LOG4J_ADDITIVITY_CEMS ("log4j.additivity.cems", "false", "Root logger additivity", PropertyCategory.Logs),
		@PropertyOptions(advance = true, visibility = Visibility.HIDDEN)
		LOG_START_OF_LINE_CHARACTER ("log.start_of_line_character", "!", "Start-of-line character", PropertyCategory.Logs),

		/** SESSION */
		@PropertyOptions(propertyType = PropertyType.Combo, combo = SessionStoreMode.class)
		SESSION_STORE_MODE("session.store.mode", SessionStoreMode.tomcat.name(), "Server-side store for session data (tomcat, redis)", PropertyCategory.Session),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		SESSION_SHARED_WORKSPACE_SYNC_ENABLED("session.shared_workspace.sync.enabled", "false", "Enable runtime synchronization between instances sharing the same workspace", PropertyCategory.Session),
		@PropertyOptions(advance = true, propertyType = PropertyType.Combo, combo = RedisTopology.class)
		SESSION_REDIS_TOPOLOGY("session.redis.topology", RedisTopology.single.name(), "Redis topology for sessions and contexts (single, sentinel)", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_REDIS_SENTINEL_MASTER("session.redis.sentinel.master", "", "Redis Sentinel monitored master name (required in sentinel mode)", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_REDIS_SENTINEL_NODES("session.redis.sentinel.nodes", "", "Redis Sentinel seed nodes: comma-separated host:port addresses (required in sentinel mode)", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_REDIS_SENTINEL_USERNAME("session.redis.sentinel.username", "", "Redis Sentinel ACL username (optional, distinct from the Redis data username)", PropertyCategory.Session),
		@PropertyOptions(advance = true, propertyType = PropertyType.PasswordPlain, ciphered = true)
		SESSION_REDIS_SENTINEL_PASSWORD("session.redis.sentinel.password", "", "Redis Sentinel password (optional; when empty, the Redis data password is used if Sentinel requires authentication)", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_REDIS_HOST("session.redis.host", "localhost", "Redis hostname used by the session manager in single mode", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_REDIS_PORT("session.redis.port", "6379", "Redis port used by the session manager in single mode", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_REDIS_USERNAME("session.redis.username", "", "Redis username (optional)", PropertyCategory.Session),
		@PropertyOptions(advance = true, propertyType = PropertyType.PasswordPlain, ciphered = true)
		SESSION_REDIS_PASSWORD("session.redis.password", "", "Redis password (optional)", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_REDIS_DATABASE("session.redis.database", "0", "Redis logical database index", PropertyCategory.Session),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		SESSION_REDIS_SSL("session.redis.ssl", "false", "Enable SSL/TLS for Redis data nodes and Sentinel connections", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_REDIS_SSL_TRUSTSTORE("session.redis.ssl.truststore", "", "Redis SSL server truststore path", PropertyCategory.Session),
		@PropertyOptions(advance = true, propertyType = PropertyType.PasswordPlain, ciphered = true)
		SESSION_REDIS_SSL_TRUSTSTORE_PASSWORD("session.redis.ssl.truststore.password", "", "Redis SSL server truststore password", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_REDIS_SSL_KEYSTORE("session.redis.ssl.keystore", "", "Redis SSL client keystore path", PropertyCategory.Session),
		@PropertyOptions(advance = true, propertyType = PropertyType.PasswordPlain, ciphered = true)
		SESSION_REDIS_SSL_KEYSTORE_PASSWORD("session.redis.ssl.keystore.password", "", "Redis SSL client keystore password", PropertyCategory.Session),
		@PropertyOptions(advance = true, propertyType = PropertyType.Combo, combo = RedisSslStoreType.class)
		SESSION_REDIS_SSL_KEYSTORE_TYPE("session.redis.ssl.keystore.type", "", "Redis SSL client keystore type", PropertyCategory.Session),
		@PropertyOptions(advance = true, propertyType = PropertyType.Combo, combo = RedisSslVerificationMode.class)
		SESSION_REDIS_SSL_VERIFICATION_MODE("session.redis.ssl.verification.mode", "", "Redis SSL server certificate verification mode", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_REDIS_SSL_PROTOCOLS("session.redis.ssl.protocols", "", "Redis SSL/TLS protocol versions (for example: TLSv1.3,TLSv1.2)", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_REDIS_TIMEOUT("session.redis.timeout", "5000", "Redis command timeout in milliseconds", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_REDIS_CONNECTION_POOL_SIZE("session.redis.connection.pool.size", "128", "Redis data connection pool size", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_REDIS_CONNECTION_MINIMUM_IDLE_SIZE("session.redis.connection.minimum.idle.size", "32", "Redis data connection minimum idle size", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_REDIS_PREFIX("session.redis.prefix", "convertigo:session", "Redis key prefix for stored sessions", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_COOKIE_NAME("session.cookie.name", "JSESSIONID", "Name of the HTTP cookie carrying the session token", PropertyCategory.Session),
		SESSION_REDIS_DEFAULT_TTL("session.redis.default.ttl", "1800", "Default session TTL in seconds when no timeout is specified", PropertyCategory.Session),
		@PropertyOptions(advance = true, propertyType = PropertyType.Combo, combo = RedisStartupFallback.class)
		SESSION_REDIS_STARTUP_FALLBACK("session.redis.startup.fallback", RedisStartupFallback.none.name(), "When Redis is unreachable at startup: none (retry until reachable, not ready meanwhile) or tomcat (local sessions until restart)", PropertyCategory.Session),
		@PropertyOptions(advance = true)
		SESSION_REDIS_READINESS_GRACE("session.redis.readiness.grace", "60", "Seconds Redis can be unreachable, once connected, before the supervision reports the session store as KO", PropertyCategory.Session),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		SESSION_FORWARD_TRUST_ALL_SSL("session.forward.ssl.trust_all", "false", "Disable SSL certificate validation for internal admin forwarding", PropertyCategory.Session),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		SESSION_REDIS_PIN_ON_SERIALIZATION_FAILURE("session.redis.pin_on_serialization_failure", "false", "Keep on its instance a session attribute or a context value that fails its Redis serialization, and pin its session to that instance", PropertyCategory.Session),

		/** NETWORK */
		@PropertyOptions(propertyType = PropertyType.Boolean)
		NET_GZIP ("net.gzip", "true", "Enable negotiated HTTP compression for most text responses (gzip, br, zstd depending on Accept-Encoding)", PropertyCategory.Network),
		NET_MAX_AGE ("net.max-age", "60", "Browser and shared cache lifetime in seconds for non-fingerprinted static resources; application HTML and fingerprinted assets use automatic policies", PropertyCategory.Network),
		@PropertyOptions(propertyType = PropertyType.Boolean)
		NET_REVERSE_DNS ("net.reverse_dns", "false", "Use DNS reverse search for finding host names", PropertyCategory.Network),
		FILE_UPLOAD_MAX_REQUEST_SIZE ("net.upload.max_request_size", "-1", "Maximum allowed size of a complete multipart request (in bytes). Value -1 indicates no limit.", PropertyCategory.Network),
		FILE_UPLOAD_MAX_FILE_SIZE ("net.upload.max_file_size", "10485760", "Maximum allowed size of a single uploaded file (in bytes).", PropertyCategory.Network),
		ADMIN_UPLOAD_MAX_SIZE ("net.upload.admin.max_size", "-1", "Maximum total size of the files of one administration upload: project archives, bundles, imports (in bytes). Value -1 indicates no limit: the reverse proxy or ingress in front of Convertigo limits the requests. Also applies to the administration requests forwarded to another instance.", PropertyCategory.Network),

		/** HTTPCLIENT */
		HTTP_CLIENT_MAX_TOTAL_CONNECTIONS ("http_client.max_total_connections", "100", "Maximal number of HTTP connections (from 1 to 65535)", PropertyCategory.HttpClient),
		HTTP_CLIENT_MAX_CONNECTIONS_PER_HOST ("http_client.max_connections_per_host", "50", "Maximal number of HTTP connections per host (from 1 to 255)", PropertyCategory.HttpClient),

		/** CONNECTORS MONITORING */
		@PropertyOptions(propertyType = PropertyType.Boolean, visibility = Visibility.HIDDEN_CLOUD)
		CONNECTORS_MONITORING ("connectors.monitoring", "false", "Display running connectors in monitor of Legacy connectors", PropertyCategory.Context),
		@PropertyOptions(propertyType = PropertyType.Boolean)
		DOCUMENT_LOG_SCREEN_DUMPS ("document.log.screen_dumps", "false", "Trace in logs the screen dumps of the running Legacy connectors", PropertyCategory.Context),

		/** XML GENERATION */
		@PropertyOptions(propertyType = PropertyType.Boolean)
		DOCUMENT_INCLUDE_STATISTICS ("document.include_statistics", "false", "Insert statistics in the generated document", PropertyCategory.XmlGeneration),

		/** XML GENERATION ADVANCE */
		@PropertyOptions(advance = true, propertyType = PropertyType.Combo, combo = XsltEngine.class, visibility = Visibility.HIDDEN)
		DOCUMENT_XSLT_ENGINE ("document.xslt_engine", XsltEngine.xalan_xsltc.getValue(), "XSLT engine", PropertyCategory.XmlGeneration),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		DOCUMENT_NAMESPACE_AWARE("document.namespace.aware", "false", "Set namespace aware", PropertyCategory.XmlGeneration),
		@PropertyOptions(advance = true)
		DOCUMENT_FROMSCHEMA_DEPTH("document.fromschema.depth","100","Maximum number of elements for XML sample generation based on schema",PropertyCategory.XmlGeneration),

		/** PROXY */
		@PropertyOptions(propertyType = PropertyType.Combo, combo = ProxyMode.class)
		PROXY_SETTINGS_MODE ("htmlProxy.mode", ProxyMode.off.getValue(), "Proxy mode", PropertyCategory.Proxy),
		PROXY_SETTINGS_PORT ("htmlProxy.port", "8080", "Proxy port", PropertyCategory.Proxy),
		PROXY_SETTINGS_HOST ("htmlProxy.host", "localhost", "Proxy host", PropertyCategory.Proxy),
		PROXY_SETTINGS_BY_PASS_DOMAINS ("htmlProxy.bpdomains", "localhost,127.0.0.1", "Do not apply proxy settings on", PropertyCategory.Proxy),
		PROXY_SETTINGS_AUTO ("htmlProxy.auto", "", "Autoconfiguration proxy url", PropertyCategory.Proxy),
		@PropertyOptions(propertyType = PropertyType.Combo, combo = ProxyMethod.class)
		PROXY_SETTINGS_METHOD ("htmlProxy.method", ProxyMethod.anonymous.getValue(), "Proxy authentication method", PropertyCategory.Proxy),
		PROXY_SETTINGS_USER ("htmlProxy.user", "", "Username", PropertyCategory.Proxy),
		@PropertyOptions(propertyType = PropertyType.PasswordPlain, ciphered = true)
		PROXY_SETTINGS_PASSWORD ("htmlProxy.password", "", "Password", PropertyCategory.Proxy),

		/** SSL */
		@PropertyOptions(propertyType = PropertyType.Boolean)
		SSL_DEBUG ("ssl.debug", "false", "SSL debug output (requires JVM restart); only available for HTTP connectors", PropertyCategory.Ssl),
		@PropertyOptions(propertyType = PropertyType.Array)
		SSL_ISSUERS ("ssl.issuers", "", "SSL issuers", PropertyCategory.Ssl),

		/** CACHE */
		@PropertyOptions(visibility = Visibility.HIDDEN_CLOUD)
		CACHE_MANAGER_CLASS ("cache_manager.class", "com.twinsoft.convertigo.engine.cache.FileCacheManager", "Cache manager class", PropertyCategory.Cache),
		@PropertyOptions(visibility = Visibility.HIDDEN_CLOUD)
		CACHE_MANAGER_FILECACHE_DIRECTORY ("cache_manager.filecache.directory", "${user.workspace}/cache", "File cache directory", PropertyCategory.Cache),
		CACHE_MANAGER_SCAN_DELAY ("cache_manager.scan_delay", "60", "Cache scan delay (in seconds)", PropertyCategory.Cache),
		@PropertyOptions(advance = true, propertyType = PropertyType.Boolean)
		CACHE_MANAGER_USE_WEAK ("cache_manager.weak", "false", "Allow to cache responses in memory until the next GC", PropertyCategory.Cache),
		@PropertyOptions(advance = false, propertyType = PropertyType.Boolean)
		DISABLE_CACHE ("disable.cache", "false", "Disable Cache", PropertyCategory.Cache),

		/** CARIOCA */
		CARIOCA_DEFAULT_USER_NAME ("carioca.default.user.name", "admin", "Default user name", PropertyCategory.Carioca),
		@PropertyOptions(propertyType = PropertyType.PasswordPlain)
		CARIOCA_DEFAULT_USER_PASSWORD ("carioca.default.user.password", "admin", "Default user password", PropertyCategory.Carioca),
		CARIOCA_SESSION_KEY_LIFE_TIME ("carioca.session_key.life_time", "60", "Default session key life time (in seconds)", PropertyCategory.Carioca),
		CARIOCA_URL ("carioca.url", "${user.workspace}/minime", "Carioca access URL", PropertyCategory.Carioca),

		/** ANALYTICS */
		@PropertyOptions(propertyType = PropertyType.Boolean)
		ANALYTICS_PERSISTENCE_ENABLED ("billing.enabled", "false", "Enable persistence analytics (JDBC)", PropertyCategory.Analytics),
		@PropertyOptions(propertyType = PropertyType.Boolean)
		ANALYTICS_GOOGLE_ENABLED ("billing.google.enabled", "false", "Enable google analytics", PropertyCategory.Analytics),

		/** ANALYTICS ADVANCE */
		@PropertyOptions(advance = true)
		ANALYTICS_PERSISTENCE_DIALECT ("billing.persistence.dialect", "org.hibernate.dialect.MySQLDialect", "Persistence SQL Dialect", PropertyCategory.Analytics),
		@PropertyOptions(advance = true)
		ANALYTICS_PERSISTENCE_JDBC_DRIVER ("billing.persistence.jdbc.driver", "org.mariadb.jdbc.Driver", "Persistence JDBC driver", PropertyCategory.Analytics),
		@PropertyOptions(advance = true, propertyType = PropertyType.PasswordPlain, ciphered = true)
		ANALYTICS_PERSISTENCE_JDBC_PASSWORD ("billing.persistence.jdbc.password", "", "Persistence JDBC password", PropertyCategory.Analytics),
		@PropertyOptions(advance = true)
		ANALYTICS_PERSISTENCE_JDBC_URL ("billing.persistence.jdbc.url", "jdbc:mariadb://localhost:3306/c8oAnalytics", "Persistence JDBC URL", PropertyCategory.Analytics),
		@PropertyOptions(advance = true)
		ANALYTICS_PERSISTENCE_JDBC_USERNAME ("billing.persistence.jdbc.username", "", "Persistence JDBC username", PropertyCategory.Analytics),
		@PropertyOptions(advance = true)
		ANALYTICS_PERSISTENCE_MAX_RETRY ("billing.persistence.jdbc.maxretry", "2", "JDBC max retry on connection failed", PropertyCategory.Analytics),
		@PropertyOptions(advance = true)
		ANALYTICS_GOOGLE_ID ("billing.google.analytics.measurement_id", "", "Google Analytics Measurement ID", PropertyCategory.Analytics),
		@PropertyOptions(advance = true)
		ANALYTICS_GOOGLE_SECRET ("billing.google.analytics.api_secret", "", "Google Analytics API Secret", PropertyCategory.Analytics),
		@PropertyOptions(advance = true, visibility = Visibility.HIDDEN)
		ANALYTICS_OLD_GOOGLE_ID ("billing.google.analytics.id", "", "Google Old Analytics ID", PropertyCategory.Analytics),
		@PropertyOptions(advance = true, visibility = Visibility.HIDDEN)
		ANALYTICS_QUEUE_CAPACITY ("billing.queue.capacity", "100000", "Maximum number of analytics tickets waiting for each ticket manager: beyond, a ticket is dropped and counted", PropertyCategory.Analytics),


		/** NOTIFICATIONS */
		@PropertyOptions(propertyType = PropertyType.Boolean)
		NOTIFICATIONS_NOTIFY_PROJECT_DEPLOYMENT ("notifications.notify.project_deployment", "false", "Notify project deployment", PropertyCategory.Notifications),
		@PropertyOptions(advance = true)
		NOTIFICATIONS_TARGET_EMAIL ("notifications.target_email", "", "Target email", PropertyCategory.Notifications),
		@PropertyOptions(advance = true)
		NOTIFICATIONS_SENDER_EMAIL ("notifications.sender_email", "noreply@convertigo.com", "Sender email", PropertyCategory.Notifications),
		@PropertyOptions(advance = true)
		NOTIFICATIONS_SUBJECT_PREFIX ("notifications.subject_prefix", "[convertigo]", "Subject prefix", PropertyCategory.Notifications),
		@PropertyOptions(advance = true)
		NOTIFICATIONS_PROJECT_URL_PREFIX ("notifications.project_url_prefix", "", "Project URL prefix", PropertyCategory.Notifications),
		@PropertyOptions(advance = true)
		NOTIFICATIONS_SMTP_HOST ("notifications.smtp.host", "", "SMTP host", PropertyCategory.Notifications),
		@PropertyOptions(advance = true)
		NOTIFICATIONS_SMTP_PORT ("notifications.smtp.port", "465", "SMTP port", PropertyCategory.Notifications),
		@PropertyOptions(advance = true)
		NOTIFICATIONS_SMTP_USER ("notifications.smtp.user", "", "SMTP user", PropertyCategory.Notifications),
		@PropertyOptions(advance = true, propertyType = PropertyType.PasswordPlain, ciphered = true)
		NOTIFICATIONS_SMTP_PASSWORD ("notifications.smtp.password", "", "SMTP password", PropertyCategory.Notifications),

		/** MOBILE BUILDER */
		@PropertyOptions(propertyType = PropertyType.PasswordPlain, ciphered = true)
		MOBILE_BUILDER_AUTHENTICATION_TOKEN ("mobile.builder.auth_token", "", "Mobile builder authentication token", PropertyCategory.MobileBuilder),

		//ANDROID
		MOBILE_BUILDER_ANDROID_CERTIFICATE_TITLE ("mobile.builder.android_certificate_title", "", "Android certificate title", PropertyCategory.MobileBuilder),
		@PropertyOptions(propertyType = PropertyType.PasswordPlain, ciphered = true)
		MOBILE_BUILDER_ANDROID_CERTIFICATE_PW ("mobile.builder.android_certificate_pw", "", "Android certificate password", PropertyCategory.MobileBuilder),
		@PropertyOptions(propertyType = PropertyType.PasswordPlain, ciphered = true)
		MOBILE_BUILDER_ANDROID_KEYSTORE_PW ("mobile.builder.android_keystore_pw", "", "Android keyStore password", PropertyCategory.MobileBuilder),

		//iOS
		MOBILE_BUILDER_IOS_CERTIFICATE_TITLE ("mobile.builder.ios_certificate_title", "", "iOS certificate title", PropertyCategory.MobileBuilder),
		@PropertyOptions(propertyType = PropertyType.PasswordPlain, ciphered = true)
		MOBILE_BUILDER_IOS_CERTIFICATE_PW ("mobile.builder.ios_certificate_pw", "", "iOS certificate password", PropertyCategory.MobileBuilder),

		@PropertyOptions(advance = true)
		MOBILE_BUILDER_PLATFORM_URL ("mobile.builder.platform_url", "https://build.convertigo.net/cmb/PhoneGapBuilder", "Mobile builder platform URL", PropertyCategory.MobileBuilder),

		/** FULL SYNC */
		@PropertyOptions(propertyType = PropertyType.Boolean, visibility = Visibility.HIDDEN_CLOUD)
		// PouchDB in a desktop Studio, Eclipse or Electron, as long as its configuration does not choose a CouchDB
		FULLSYNC_USE_POUCHDB ("fullsync.pouchdb", Engine.isDesktopStudio() ? "true" : " false", "Use PouchDB for FullSync (prefer CouchDB for production)", PropertyCategory.FullSync),
		FULLSYNC_COUCH_URL ("fullsync.couch.url", "http://127.0.0.1:5984", "Couch DB URL for FullSync", PropertyCategory.FullSync),
		FULLSYNC_COUCH_USERNAME ("fullsync.couch.username", "", "Couch DB username for FullSync", PropertyCategory.FullSync),
		@PropertyOptions(propertyType = PropertyType.PasswordPlain, ciphered = true)
		FULLSYNC_COUCH_PASSWORD ("fullsync.couch.password", "", "Couch DB password for FullSync", PropertyCategory.FullSync),
		@PropertyOptions(advance = true, visibility = Visibility.HIDDEN_CLOUD)
		FULLSYNC_COUCH_PREFIX ("fullsync.couch.prefix", "", "Couch DB prefix for all FullSync databases", PropertyCategory.FullSync),

		/* End of configuration keys definition */;

		final String key;
		final String defaultValue;
		final String description;
		final PropertyCategory category;

		PropertyName(String key, String defaultValue, String description, PropertyCategory category) {
			this.key = key;
			this.defaultValue = defaultValue;
			this.description = description;
			this.category = category;
		}

		@Override
		public String toString() {
			return key;
		}

		private PropertyOptions getOptions () {
			PropertyOptions options = GenericUtils.getAnnotation(PropertyOptions.class, this);
			if (options == null) {
				options = getClass().getAnnotation(PropertyOptions.class);
			}
			return options;
		}

		public String getKey() {
			return key;
		}

		public String getDefaultValue() {
			return defaultValue;
		}

		public String getDescription() {
			return description;
		}

		public PropertyCategory getCategory() {
			return category;
		}

		public boolean isAdvance() {
			return getOptions().advance();
		}

		public boolean isCiphered() {
			return getOptions().ciphered();
		}

		public PropertyType getType() {
			return getOptions().propertyType();
		}

		public ComboEnum[] getCombo() {
			return getOptions().combo().getEnumConstants();
		}

		/** hidden in every mode: not listed, only set by engine.properties or -D */
		public boolean isHidden() {
			PropertyOptions propertyOptions = GenericUtils.getAnnotation(PropertyOptions.class, this);
			return propertyOptions != null && propertyOptions.visibility() == Visibility.HIDDEN;
		}

		/**
		 * the hidden properties of the native fast paths and of the traces are not written as commented defaults
		 * either; the other properties keep their commented default line, so an existing engine.properties is
		 * written as before
		 */
		public boolean isWithoutCommentedDefault() {
			// no switch: its synthetic map would call values() while this enum may still be initializing
			return this == JAVASCRIPT_SHARED_CLASS_CACHE || this == ENGINE_COPY_ON_DEMAND || this == CLASSLOADER_LOOKUP_CACHE
					|| this == TIMING_TRACE_ALLOCATIONS || this == REQUESTABLE_NATIVE_JSON || this == NATIVE_INLINE_CALLS || this == JAVASCRIPT_SHARED_SCOPE || this == TIMING_TRACE
					|| this == XML_COUNT_DOCUMENTS;
		}

		public boolean isVisible() {
			PropertyOptions propertyOptions = GenericUtils.getAnnotation(PropertyOptions.class, this);
			if (propertyOptions != null) {
				if (!propertyOptions.requires().isEmpty() && !RequiredProjects.isLoaded(propertyOptions.requires())) {
					return false;
				}
				Visibility visibility = propertyOptions.visibility();
				switch (visibility) {
				case VISIBLE: return true;
				case HIDDEN_CLOUD: return !Engine.isCloudMode();
				case HIDDEN: return false;
				case HIDDEN_SERVER: return !Engine.isEngineMode();
				}
			}
			return true;
		}
	};

	private static Properties properties;
	private static Properties system_properties = null;

	/**
	 * A property of the optimizations (javascript.shared_class_cache, engine.copy_on_demand, classloader.lookup_cache,
	 * javascript.shared_scope): native applies it to the native requestables only, all or true to all of them.
	 */
	public static boolean isOnFor(PropertyName propertyName, boolean nativeRequestable) {
		String value = getProperty(propertyName);
		if ("native".equals(value)) {
			return nativeRequestable;
		}
		return "all".equals(value) || "true".equals(value);
	}

	public static String getProperty(PropertyName property) {
		return getProperty(property, true);
	}

	public static boolean checkProperty(PropertyName property, String value) {
		String current_value = getProperty(property);
		String val = encodeValue(property.getType(), value);
		if (current_value.equals(val)) {
			return true;
		}
		val = encodeValueOld(property.getType(), value);
		return current_value.equals(val);
	}

	public static long getPropertyAsLong(PropertyName property) {
		try {
			return Long.parseLong(getProperty(property, true));
		} catch (Exception e) {
			return Long.parseLong(property.getDefaultValue());
		}
	}

	static int getPropertyAsInt(PropertyName property) {
		try {
			return Integer.parseInt(getProperty(property, true));
		} catch (Exception e) {
			return Integer.parseInt(property.getDefaultValue());
		}
	}

	private static volatile boolean allocationTraceEnabled;

	/** A diagnostic request guard must not resolve properties or allocate on each call. */
	public static boolean isAllocationTraceEnabled() { return allocationTraceEnabled; }

	private static void refreshAllocationTraceEnabled() {
		try {
			allocationTraceEnabled = properties != null && getPropertyAsBoolean(PropertyName.TIMING_TRACE_ALLOCATIONS);
		} catch (RuntimeException e) {
			allocationTraceEnabled = false;
		}
	}

	public static boolean getPropertyAsBoolean(PropertyName property) {
		return "true".equals(getProperty(property, true));
	}

	public static String getOriginalProperty(PropertyName property) {
		return getProperty(property, false);
	}

	private static String getProperty(PropertyName property, boolean bSubstitute) {
		if (property == null) {
			throw new IllegalArgumentException("Null property key");
		}

		if (properties == null) {
			throw new IllegalStateException("Not initialized EnginePropertiesManager");
		}

		String result = getConfiguredValue(property);

		if (result == null && property == PropertyName.FILE_UPLOAD_MAX_FILE_SIZE) {
			// both upload limits used to be stored under the net.upload.max_request_size key: a configuration
			// that only sets this key keeps applying its value to each uploaded file
			result = getConfiguredValue(PropertyName.FILE_UPLOAD_MAX_REQUEST_SIZE);
		}

		if (result == null) {
			result = property.getDefaultValue();
		}

		if (bSubstitute && property == PropertyName.APPLICATION_SERVER_CONVERTIGO_URL && STUDIO_APPLICATION_SERVER_CONVERTIGO_URL != null && !STUDIO_APPLICATION_SERVER_CONVERTIGO_URL.equals(result)) {
			Engine.logStudio.warn("Studio is currently listening on: " + STUDIO_APPLICATION_SERVER_CONVERTIGO_URL
					+ "\n                      instead of: " + result);
			return STUDIO_APPLICATION_SERVER_CONVERTIGO_URL;
		}

		if (result == null) {
			throw new IllegalArgumentException("Unknown property key: " + property);
		}

		// Substitute parameter value if needed
		if (bSubstitute) result = OptionConverter.substVars(result, properties);

		// Migration -> 3.1
		if (property.equals(PropertyName.DOCUMENT_XSLT_ENGINE) && (result != null) && result.equals("xalan")) result = "xalan/xsltc";

		return result;
	}

	/** The value set by a system property or by the configuration file, or null. */
	private static String getConfiguredValue(PropertyName property) {
		String result = system_properties.getProperty(SYSTEM_PROP_PREFIX + property);
		if (result == null) {
			result = properties.getProperty(property.key);
		}
		return result;
	}

	public static String[] getOriginalPropertyAsStringArray(PropertyName property) {
		return getPropertyAsStringArray(property, false);
	}

	static String[] getPropertyAsStringArray(PropertyName property) {
		return getPropertyAsStringArray(property, true);
	}

	private static String[] getPropertyAsStringArray(PropertyName property, boolean bSubstitute) {
		if (property.getType() != PropertyType.Array) {
			throw new IllegalArgumentException("The requested property is not of type Array: " + property);
		}

		String array = getProperty(property, bSubstitute);
		StringTokenizer st = new StringTokenizer(array, ";", false);
		String[] propertyAsStringArray = new String[st.countTokens()];
		int i = 0;
		while (st.hasMoreTokens()) {
			String item = st.nextToken();
			item = item.replaceAll("\\[\\[pv\\]\\]", ";");
			propertyAsStringArray[i] = item;
			i++;
		}

		return propertyAsStringArray;
	}

	public static void setPropertyFromStringArray(PropertyName property, String[] values) {
		if (property.getType() != PropertyType.Array) {
			throw new IllegalArgumentException("The requested property is not of type Array: " + property);
		}

		String propertyAsString = "";
		for (String item : values) {
			item = item.replaceAll(";", "[[pv]]");
			propertyAsString += item + ";";
		}

		setProperty(property, propertyAsString);
	}

	public static void setProperty(PropertyName property, String value) {
		if (property == PropertyName.FILE_UPLOAD_MAX_REQUEST_SIZE && getConfiguredValue(PropertyName.FILE_UPLOAD_MAX_FILE_SIZE) == null) {
			// changing the request limit keeps the current limit of each uploaded file
			setProperty(PropertyName.FILE_UPLOAD_MAX_FILE_SIZE, getOriginalProperty(PropertyName.FILE_UPLOAD_MAX_FILE_SIZE), true);
		}
		setProperty(property, value, false);
	}

	private static void setProperty(PropertyName property, String value, boolean alreadyStoredValue) {
		String exvalue;

		if (!alreadyStoredValue) {
			value = encodeValue(property.getType(), value);
		}

		if (system_properties.containsKey(SYSTEM_PROP_PREFIX + property.getKey())) {
			exvalue = (String) system_properties.put(SYSTEM_PROP_PREFIX + property.getKey(), value);
		} else {
			if (properties == null) {
				throw new IllegalStateException("Not initialized EnginePropertiesManager");
			}
			exvalue = (String) properties.put(property.getKey(), value);
		}
		refreshAllocationTraceEnabled();
		RecursionGuard.applyLimitToJettison();
		if (!value.equals(exvalue) && Engine.isStarted) {
			if (property == PropertyName.CONVERTIGO_PRODUCT_VERSION_CHECK) {
				if ("false".equals(value)) {
					Engine.logEngine.warn("The product version check will be ignored!");
				}
				else {
					Engine.logEngine.info("The product version check will be done!");
				}
			}
			Engine.theApp.eventManager.dispatchEvent(new PropertyChangeEvent(property, value), PropertyChangeEventListener.class);
		}
	}

	public static boolean hasSystemPropertyOverride(PropertyName property) {
		return System.getProperty(SYSTEM_PROP_PREFIX + property.getKey()) != null;
	}

	/**
	 * @return whether the property is set by the server with -Dconvertigo.engine.&lt;key&gt; and cannot be changed by
	 *         the administration console: the properties that allow the web Studio and the builds, which a server can
	 *         impose
	 */
	public static boolean isLockedBySystemProperty(PropertyName property) {
		return (property == PropertyName.WEB_STUDIO || property == PropertyName.SERVER_BUILD)
				&& hasSystemPropertyOverride(property);
	}

	static <E extends ComboEnum> E getPropertyAsEnum(PropertyName property) {
		if (property.getType() != PropertyType.Combo) {
			throw new IllegalArgumentException("The requested property is not of type Combo: " + property);
		}
		String stringValue = getProperty(property);
		try {
			E value = GenericUtils.cast(property.getOptions().combo().getMethod("valueOf", String.class).invoke(null, stringValue));
			return value;
		} catch (Exception e) {
			throw new RuntimeException("Unable to retrieve the Enum value", e);
		}
	}

	private static void copySystemProperties(){
		if (system_properties == null) {
			Properties sys_prop = System.getProperties();
			system_properties = new Properties();
			for (String name : GenericUtils.<Collection<String>> cast(sys_prop.keySet())) {
				if (name.startsWith("convertigo.")) {
					system_properties.setProperty(name, sys_prop.getProperty(name));
				}
			}
		}
	}

	static {
		copySystemProperties();
	}

	public static synchronized void initProperties() throws EngineException {
		properties = new Properties();
		refreshAllocationTraceEnabled();
		RecursionGuard.applyLimitToJettison();
	}

	public static synchronized void loadProperties() throws EngineException {
		loadProperties(true);

		if (Boolean.parseBoolean(EnginePropertiesManager.getProperty(PropertyName.SSL_DEBUG))) {
			System.setProperty("javax.net.debug", "all");
			System.out.println("(EnginePropertyManager) Enabling SSL debug mode");
		}
	}

	public static synchronized void loadProperties(boolean configureLog4J) throws EngineException {
		if (properties != null) return;

		String enginePropertiesFile = Engine.CONFIGURATION_PATH + PROPERTIES_FILE_NAME;
		try {
			EnginePropertiesManager.initProperties();

			System.out.println("Loading Convertigo engine properties from " + enginePropertiesFile);

			try {
				PropertiesUtils.load(properties, enginePropertiesFile);
			}
			catch(FileNotFoundException e) {
				String message = "Unable to find the Convertigo engine configuration file '" + enginePropertiesFile + "'. Creating a new one...";
				if (Engine.logEngine != null) Engine.logEngine.warn(message);
				else System.out.println(message);
			}

			// Decipher the ciphered properties
			for (PropertyName property : PropertyName.values()) {
				String key = property.getKey();

				// Ciphered property?
				if (property.isCiphered() && properties.containsKey(key)) {
					properties.setProperty(key, decipherPropertyValue(key, properties.getProperty(key)));
				}
			}

			// Add special properties needed for substitution
			properties.put("user.workspace", Engine.USER_WORKSPACE_PATH);
			System.out.println("  Adding user workspace path: " + Engine.USER_WORKSPACE_PATH);

			properties.put("log.directory", Engine.USER_WORKSPACE_PATH + "/logs");

			File logEngine = new File(getProperty(PropertyName.LOG4J_APPENDER_CEMSAPPENDER_FILE)).getAbsoluteFile();

			Engine.LOG_PATH = logEngine.getParent();
			Engine.LOG_ENGINE_NAME = logEngine.getName();

			String logDirectory = Engine.LOG_PATH;
			System.out.println("  Adding log directory: " + logDirectory);

			String webappPath = Engine.WEBAPP_PATH;
			properties.put("convertigo.webapp_path", webappPath);
			System.out.println("  Adding webapp path: " + webappPath);

			refreshAllocationTraceEnabled();
			RecursionGuard.applyLimitToJettison();
			System.out.println("Properties loaded!");

			if (configureLog4J) {
				configureLog4J();
			}
		}
		catch(IOException e) {
			properties = null;
			allocationTraceEnabled = false;
			throw new EngineException("Unable to load the Convertigo engine configuration file '" + PROPERTIES_FILE_NAME + "'.", e);
		}
	}

	public static synchronized void saveProperties() throws IOException, EngineException {
		saveProperties(true);
	}

	public static synchronized void saveProperties(boolean configureLog4J) throws IOException, EngineException {
		String enginePropertiesPath = Engine.CONFIGURATION_PATH + PROPERTIES_FILE_NAME;
		File enginePropertiesFile = new File(enginePropertiesPath);
		try {
			if (Engine.logEngine == null)
				System.out.println("Saving Convertigo engine properties to " + enginePropertiesPath);
			else
				Engine.logEngine.debug("Saving Convertigo engine properties to " + enginePropertiesPath);

			try {
				FileUtils.copyFile(enginePropertiesFile, new File(enginePropertiesPath + ".bak"));	
			} catch (Exception e) {}

			var content = new ByteArrayOutputStream();
			saveProperties(content, "Convertigo Engine configuration file");
			SharedWorkspaceSyncManager.writeConfigurationFile(enginePropertiesFile, content.toByteArray());

			if (Engine.logEngine == null) {
				System.out.println("Convertigo engine properties saved!");
			}
			else {
				Engine.logEngine.debug("Convertigo engine properties saved!");
			}

			if (configureLog4J) {
				configureLog4J();
			}
		}
		catch(IOException e) {
			//properties = null; // Why ??    Part of fix for Ticket #2072
			throw new EngineException("Unable to save the Convertigo engine configuration file '" + enginePropertiesPath + "'.", e);
		}
	}

	/**
	 * Before a change of the properties: another instance sharing the workspace may have saved the file since it was
	 * read here, and saving from memory would drop its changes. Keep the lock of this class until the save.
	 */
	public static synchronized void syncSharedPropertiesFromFile() throws IOException {
		if (SharedWorkspaceSyncManager.isEnabled()) {
			syncPropertiesFromFile();
		}
	}

	public static synchronized List<PropertyName> syncPropertiesFromFile() throws IOException {
		Properties reloadedProperties = new Properties();
		String enginePropertiesFile = Engine.CONFIGURATION_PATH + PROPERTIES_FILE_NAME;
		SharedWorkspaceSyncManager.refreshConfigurationFile(new File(enginePropertiesFile));
		try {
			PropertiesUtils.load(reloadedProperties, enginePropertiesFile);
		} catch (FileNotFoundException e) {
			// Missing file means defaults apply. A file that is there and cannot be opened is not missing: the
			// properties are kept, rather than reset and then saved so by the change that follows.
			if (!Files.notExists(Path.of(enginePropertiesFile))) {
				throw e;
			}
		}
		return syncProperties(reloadedProperties);
	}

	static synchronized List<PropertyName> syncProperties(String sProperties) throws IOException {
		Properties reloadedProperties = new Properties();
		if (sProperties != null && !sProperties.isBlank()) {
			PropertiesUtils.load(reloadedProperties, new StringReader(sProperties));
		}
		return syncProperties(reloadedProperties);
	}

	private static List<PropertyName> syncProperties(Properties reloadedProperties) throws IOException {
		if (properties == null) {
			throw new IllegalStateException("Not initialized EnginePropertiesManager");
		}

		decodeCipheredProperties(reloadedProperties);

		List<PropertyName> changedProperties = new ArrayList<>();
		boolean shouldReconfigureLog4J = false;

		for (PropertyName property : PropertyName.values()) {
			if (hasSystemPropertyOverride(property)) {
				continue;
			}

			String desiredValue = reloadedProperties.getProperty(property.getKey());
			boolean changed;
			if (desiredValue != null) {
				String currentValue = getOriginalProperty(property);
				changed = !desiredValue.equals(currentValue);
				setProperty(property, desiredValue, true);
			} else {
				changed = clearProperty(property);
			}
			if (changed) {
				changedProperties.add(property);
				shouldReconfigureLog4J |= property.getKey().startsWith("log4j.") || property.getKey().startsWith("log.");
			}
		}

		if (shouldReconfigureLog4J) {
			configureLog4J();
		}

		return changedProperties;
	}

	private static final java.util.regex.Pattern CIPHERED_VALUE = java.util.regex.Pattern.compile("[xyz]?[0-9a-fA-F]+");

	/**
	 * Deciphers the stored value of a ciphered property. A value that cannot be deciphered (written as plain text by
	 * hand, by a deployment tool, or by a version where the property was not ciphered yet) is used as plain text.
	 */
	static String decipherPropertyValue(String key, String value) {
		if (value == null || value.isEmpty()) {
			return value;
		}
		// a ciphered value is hexadecimal, optionally after a marker: anything else is not passed to the decoder,
		// which logs the values it gets
		if (CIPHERED_VALUE.matcher(value).matches()) {
			try {
				String decipheredValue = Crypto2.decodeFromHexString3(value);
				if (decipheredValue != null) {
					return decipheredValue;
				}
			} catch (Exception e) {
				// the message of the exception contains the value: never log it
			}
		}
		String message = "The value of the property '" + key + "' is not ciphered: it is used as plain text. "
				+ "Save the configuration from the administration console to store it ciphered.";
		if (Engine.logEngine != null) Engine.logEngine.warn(message);
		else System.out.println(message);
		return value;
	}

	private static void decodeCipheredProperties(Properties reloadedProperties) throws IOException {
		for (PropertyName property : PropertyName.values()) {
			String key = property.getKey();
			if (property.isCiphered() && reloadedProperties.containsKey(key)) {
				reloadedProperties.setProperty(key, decipherPropertyValue(key, reloadedProperties.getProperty(key)));
			}
		}
	}

	private static boolean clearProperty(PropertyName property) {
		if (properties == null) {
			throw new IllegalStateException("Not initialized EnginePropertiesManager");
		}
		String defaultValue = property.getDefaultValue();
		String exvalue = (String) properties.remove(property.getKey());
		refreshAllocationTraceEnabled();
		RecursionGuard.applyLimitToJettison();
		boolean changed = exvalue != null && !defaultValue.equals(exvalue);
		if (changed && Engine.isStarted) {
			Engine.theApp.eventManager.dispatchEvent(new PropertyChangeEvent(property, defaultValue), PropertyChangeEventListener.class);
		}
		return changed;
	}

	private static void saveProperties(OutputStream outputStream, String comments) throws IOException, EngineException {
		Properties modifiedProperties = new Properties();
		for (PropertyName property : PropertyName.values()) {
			String propertyValue = getOriginalProperty(property);
			// the file limit is saved with a configured request limit, so that it is not taken from it when reloaded
			boolean explicit = property == PropertyName.FILE_UPLOAD_MAX_FILE_SIZE
					&& getConfiguredValue(PropertyName.FILE_UPLOAD_MAX_REQUEST_SIZE) != null;
			if (explicit || !property.getDefaultValue().equals(propertyValue)) {
				if (property.isCiphered()) {
					propertyValue = Crypto2.encodeToHexString(propertyValue);
				}
				modifiedProperties.put(property.getKey(), propertyValue);
			} else {
				if (!property.isCiphered() && !property.getKey().contains(".pass") && !property.isWithoutCommentedDefault()) {
					outputStream.write(("#" + property.getKey() + "=" + property.getDefaultValue() + "\r\n").getBytes("UTF-8"));
				}
			}
		}
		PropertiesUtils.store(modifiedProperties, outputStream, comments);
	}

	static String getPropertiesAsString(String title, Properties propertiesToGet) {
		if (propertiesToGet == null) {
			if (properties == null) {
				throw new IllegalStateException("Not initialized EnginePropertiesManager");
			}
			propertiesToGet = properties;
		}

		var logProperties = new java.util.HashMap<String, PropertyName>();
		for (var property : PropertyName.values()) {
			logProperties.put(property.getKey(), property);
			logProperties.put(SYSTEM_PROP_PREFIX + property.getKey(), property);
		}
		List<String> vProperties = new ArrayList<String>(propertiesToGet.size());
		for (Object propKey : propertiesToGet.keySet()) {
			String propValue = propertiesToGet.getProperty((String) propKey);
			var property = logProperties.get(propKey);
			if (property != null) {
				propValue = getPropertyValueForLogging(property, propValue);
			}
			vProperties.add(propKey + "=" + propValue);
		}

		Collections.sort(vProperties);

		String msg = title + "\n";
		for (String line : vProperties) {
			msg += line + "\n";
		}

		return msg;
	}

	/** Never include configured passwords in startup dumps or configuration-update logs. */
	public static String getPropertyValueForLogging(PropertyName property, String value) {
		if (property.isCiphered() || property.getType() == PropertyType.PasswordPlain
				|| property.getType() == PropertyType.PasswordHash) {
			return value == null || value.isEmpty() ? "(empty)" : "(hidden)";
		}
		return value;
	}

	// Limit message size before appenders to avoid multi-megabyte log entries.
	private static final int DEFAULT_LOG_MESSAGE_MAX_LENGTH = 16383;
	private static final String MDC_TRUNCATE_KEY = "truncate.in.progress";

	private static final Filter filterLog4J = new AbstractFilter() {
		@Override
		public Result filter(LogEvent event) {
			int maxLength = getLogTruncateLimit();
			if (Boolean.TRUE.equals(MDC.get("nolog"))) {
				return Result.DENY;
			}

			if (maxLength < 0 || Boolean.TRUE.equals(MDC.get(MDC_TRUNCATE_KEY))) {
				return Result.NEUTRAL;
			}

			String formatted = getFormattedMessage(event);
			if (formatted == null || formatted.length() <= maxLength) {
				return Result.NEUTRAL;
			}

			handleOversizedEvent(event, formatted, maxLength);
			return Result.DENY;
		}
	};

	private static String getFormattedMessage(LogEvent event) {
		if (event == null) {
			return null;
		}

		Message message = event.getMessage();
		if (message == null) {
			return null;
		}

		try {
			return message.getFormattedMessage();
		} catch (Exception e) {
			return null;
		}
	}

	private static void handleOversizedEvent(LogEvent event, String formattedMessage, int maxLength) {
		var mLen = formattedMessage.length();
		var suffix = " [cut.../" + mLen + "]";
		var sLen = suffix.length();
		int end = Math.max(0, maxLength - sLen);
		var truncated = end >= mLen ? formattedMessage :
			((end > 0 ? formattedMessage.substring(0, end) : "") + suffix);

		MDC.put(MDC_TRUNCATE_KEY, Boolean.TRUE);
		try {
			var context = (LoggerContext) LogManager.getContext(false);
			var configuration = context.getConfiguration();
			var loggerName = event.getLoggerName();
			var loggerConfig = configuration.getLoggerConfig(loggerName != null ? loggerName : LoggerConfig.ROOT);
			loggerConfig.log(new TruncatedLogEvent(event, truncated));
		} catch (Exception e) {
			// Best effort: swallow to avoid breaking logging in case of unexpected failures.
		} finally {
			MDC.remove(MDC_TRUNCATE_KEY);
		}
	}

	private static int getLogTruncateLimit() {
		try {
			return getPropertyAsInt(PropertyName.LOG4J_MESSAGE_TRUNCATE);
		} catch (Exception e) {
			return DEFAULT_LOG_MESSAGE_MAX_LENGTH;
		}
	}

	private static final class TruncatedLogEvent implements LogEvent {
		private static final long serialVersionUID = 1L;

		private final LogEvent delegate;
		private final Message truncatedMessage;

		TruncatedLogEvent(LogEvent delegate, String truncatedPayload) {
			this.delegate = delegate;
			this.truncatedMessage = new SimpleMessage(truncatedPayload);
		}

		@Override
		public LogEvent toImmutable() {
			LogEvent immutable = delegate.toImmutable();
			if (immutable instanceof Log4jLogEvent) {
				return ((Log4jLogEvent) immutable).asBuilder()
					.setMessage(truncatedMessage)
					.build();
			}
			return new Log4jLogEvent.Builder(immutable)
				.setMessage(truncatedMessage)
				.build();
		}

		@SuppressWarnings("deprecation")
		@Override
		public Map<String, String> getContextMap() {
			return delegate.getContextMap();
		}

		@Override
		public ReadOnlyStringMap getContextData() {
			return delegate.getContextData();
		}

		@Override
		public ThreadContext.ContextStack getContextStack() {
			return delegate.getContextStack();
		}

		@Override
		public String getLoggerFqcn() {
			return delegate.getLoggerFqcn();
		}

		@Override
		public Level getLevel() {
			return delegate.getLevel();
		}

		@Override
		public String getLoggerName() {
			return delegate.getLoggerName();
		}

		@Override
		public Marker getMarker() {
			return delegate.getMarker();
		}

		@Override
		public Message getMessage() {
			return truncatedMessage;
		}

		@Override
		public long getTimeMillis() {
			return delegate.getTimeMillis();
		}

		@Override
		public Instant getInstant() {
			return delegate.getInstant();
		}

		@Override
		public StackTraceElement getSource() {
			return delegate.getSource();
		}

		@Override
		public String getThreadName() {
			return delegate.getThreadName();
		}

		@Override
		public long getThreadId() {
			return delegate.getThreadId();
		}

		@Override
		public int getThreadPriority() {
			return delegate.getThreadPriority();
		}

		@Override
		public Throwable getThrown() {
			return delegate.getThrown();
		}

		@SuppressWarnings("deprecation")
		@Override
		public ThrowableProxy getThrownProxy() {
			return delegate.getThrownProxy();
		}

		@Override
		public boolean isEndOfBatch() {
			return delegate.isEndOfBatch();
		}

		@Override
		public void setEndOfBatch(boolean endOfBatch) {
			delegate.setEndOfBatch(endOfBatch);
		}

		@Override
		public boolean isIncludeLocation() {
			return delegate.isIncludeLocation();
		}

		@Override
		public void setIncludeLocation(boolean locationRequired) {
			delegate.setIncludeLocation(locationRequired);
		}

		@Override
		public long getNanoTime() {
			return delegate.getNanoTime();
		}
	}

	private static void configureLog4J() {
		File logEngine = new File(getProperty(PropertyName.LOG4J_APPENDER_CEMSAPPENDER_FILE)).getAbsoluteFile();
		Engine.LOG_PATH = logEngine.getParent();
		Engine.LOG_ENGINE_NAME = logEngine.getName();

		Properties log4jProperties = new Properties();
		for (PropertyName propertyName : PropertyName.values()) {
			String sPropertyName = propertyName.toString();
			if (sPropertyName.startsWith("log4j.")) {
				String sPropertyValue = getProperty(propertyName);
				// Resolve engine first: default audit follows its directory even when -Dlog.directory differs.
				// Keep custom audit paths and do not substitute the engine path a second time.
				if (propertyName == PropertyName.LOG4J_APPENDER_AUDITAPPENDER_FILE
						&& propertyName.getDefaultValue().equals(getOriginalProperty(propertyName))) {
					sPropertyValue = new File(Engine.LOG_PATH, "audit.log").getPath();
				}
				if (propertyName == PropertyName.LOG4J_LOGGER_CEMS || propertyName == PropertyName.LOG4J_LOGGER_CEMS_CONTEXT_AUDIT) {
					if (sPropertyValue.isEmpty()) {
						sPropertyValue = LogLevels.INFO.getValue();
					}
					int id = sPropertyValue.indexOf(",");
					if (id > -1) {
						sPropertyValue = sPropertyValue.substring(0, id);
						setProperty(propertyName, sPropertyValue);
					}
					sPropertyValue += propertyName == PropertyName.LOG4J_LOGGER_CEMS ? ", CemsAppender" : ", AuditAppender";
				}
				log4jProperties.setProperty(sPropertyName, sPropertyValue);
			}
		}

		log4jProperties.put("log.directory", Engine.LOG_PATH);

		SortedSet<String> sortedKey = new TreeSet<String>(GenericUtils.<Collection<String>>cast(log4jProperties.keySet()));
		for (String key: sortedKey) {
			if (key.startsWith("log4j.logger.cems.") && "".equals(log4jProperties.get(key))) {
				String v = log4jProperties.getProperty(key.replaceAll("\\.[^.]*$", ""), "INFO");
				v = v.replaceAll(",.*", "");
				log4jProperties.put(key, v);
			}
		}
		
		if (!getPropertyAsBoolean(PropertyName.LOG_FILE_ENABLE)) {
			log4jProperties.put(PropertyName.LOG4J_LOGGER_CEMS.getKey(), getProperty(PropertyName.LOG4J_LOGGER_CEMS));
		}
		
		if (getPropertyAsBoolean(PropertyName.LOG_STDOUT_ENABLE)) {
			addStdoutAppender(log4jProperties, getProperty(PropertyName.LOG_STDOUT_FORMAT),
					getProperty(PropertyName.LOG4J_APPENDER_CEMSAPPENDER_LAYOUT_CONVERSIONPATTERN));
		}
		
		PropertyConfigurator.configure(log4jProperties);
        LoggerContext context = (LoggerContext) LogManager.getContext(false);
        Configuration config = context.getConfiguration();
        LoggerConfig loggerConfig = config.getLoggerConfig("cems");
        loggerConfig.addFilter(filterLog4J);

		if (Engine.logEngine != null) {
			Engine.logEngine.debug(getPropertiesAsString("Log4J properties:", log4jProperties));
		}
		else {
			System.out.println(getPropertiesAsString("Log4J properties:", log4jProperties));
		}
	}

	/**
	 * The stdout appender of the cems logger: the pattern of engine.log, or one JSON object per line in one of the
	 * JsonLogLayout formats. Only the layout of this appender changes with the format; the JSON lines are flushed one
	 * by one for the log collectors.
	 */
	static void addStdoutAppender(Properties log4jProperties, String format, String conversionPattern) {
		log4jProperties.put("log4j.appender.stdout", "org.apache.log4j.ConsoleAppender");
		log4jProperties.put("log4j.appender.stdout.target", "System.out");
		var jsonFormat = JsonLogLayout.Format.of(format);
		if (jsonFormat != null) {
			log4jProperties.put("log4j.appender.stdout.layout", jsonFormat.bridge().getName());
			log4jProperties.put("log4j.appender.stdout.ImmediateFlush", "true");
		} else {
			log4jProperties.put("log4j.appender.stdout.layout", "org.apache.log4j.PatternLayout");
			log4jProperties.put("log4j.appender.stdout.layout.ConversionPattern", conversionPattern);
		}
		log4jProperties.put(PropertyName.LOG4J_LOGGER_CEMS.getKey(), log4jProperties.get(PropertyName.LOG4J_LOGGER_CEMS.getKey()) + ", stdout");
	}

	public static void unload() {
		properties = null;
		allocationTraceEnabled = false;
	}

	private static String encodeValue(PropertyType propertyType, String value) {
		switch (propertyType) {
		case PasswordHash:
			value = DigestUtils.sha512Hex(value);
			break;
		default:
			break;
		}
		return value;
	}

	private static String encodeValueOld(PropertyType propertyType, String value) {
		switch (propertyType) {
		case PasswordHash:
			value = "" + value.hashCode();
			break;
		default:
			break;
		}
		return value;
	}

	public static void setStudioApplicationServerConvertigoUrl(String studioApplicationServerConvertigoUrl) {
		String cls = Thread.currentThread().getStackTrace()[2].getClassName();
		if ("com.twinsoft.convertigo.eclipse.EmbeddedTomcat".equals(cls) && STUDIO_APPLICATION_SERVER_CONVERTIGO_URL == null) {
			STUDIO_APPLICATION_SERVER_CONVERTIGO_URL = studioApplicationServerConvertigoUrl;
		}
	}
}
