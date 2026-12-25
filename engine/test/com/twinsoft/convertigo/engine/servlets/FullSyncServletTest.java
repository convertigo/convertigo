package com.twinsoft.convertigo.engine.servlets;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.apache.log4j.Logger;
import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.sun.net.httpserver.HttpServer;
import com.twinsoft.convertigo.beans.connectors.FullSyncConnector;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.SessionKey;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.enums.FullSyncAnonymousReplication;
import com.twinsoft.convertigo.engine.enums.FullSyncReplicationAccess;
import com.twinsoft.convertigo.engine.enums.SessionAttribute;
import com.twinsoft.convertigo.engine.providers.couchdb.CouchDbManager;
import com.twinsoft.convertigo.engine.providers.couchdb.FullSyncClient;
import com.twinsoft.convertigo.engine.requesters.HttpSessionListener;
import com.twinsoft.convertigo.engine.util.HttpUtils;

/** The FullSync servlet in front of a small CouchDB made for the test. */
public class FullSyncServletTest {
	private Engine previous;
	private boolean previousStudio;
	private HttpServer couch;
	private FullSyncClient client;
	private final FullSyncConnector connector = new FullSyncConnector();
	private final Map<String, JSONObject> documents = new HashMap<>();
	private final List<String> writes = Collections.synchronizedList(new ArrayList<>());
	private final Map<String, Object> attributes = new HashMap<>();
	private final HttpSession session = session();

	@Before public void setup() throws Exception {
		previous = Engine.theApp;
		previousStudio = Engine.isStudioMode();
		Engine.logEngine = Engine.logAdmin = Engine.logBeans = Engine.logContext = Engine.logCouchDbManager
				= Engine.logDatabaseObjectManager = Logger.getLogger("fullsync-servlet-test");
		EnginePropertiesManager.initProperties();
		Engine.authenticatedSessionManager = new AuthenticatedSessionManager();
		couch = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		couch.createContext("/", exchange -> {
			var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			var path = exchange.getRequestURI().getPath();
			int status = 200;
			String answer = "{\"rows\":[]}";
			try {
				if (path.equals("/")) {
					answer = "{\"couchdb\":\"Welcome\",\"version\":\"3.5.0\"}";
				} else if (path.startsWith("/db/") && exchange.getRequestMethod().equals("PUT")) {
					writes.add(body);
					status = 201;
					answer = "{\"ok\":true,\"id\":\"" + path.substring(4) + "\",\"rev\":\"1-a\"}";
				} else if (path.equals("/db/_revs_diff")) {
					answer = body.contains("new") ? "{\"new\":{\"missing\":[\"1-a\"]}}" : "{}";
				} else if (path.equals("/db/_all_docs") && body.contains("keys")) {
					var rows = new JSONArray();
					var keys = new JSONObject(body).getJSONArray("keys");
					for (int i = 0; i < keys.length(); i++) {
						rows.put(new JSONObject().put("id", keys.get(i)).put("doc", documents.get(keys.getString(i))));
					}
					answer = new JSONObject().put("rows", rows).toString();
				}
			} catch (Exception e) {
				status = 500;
			}
			var bytes = answer.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().set("Content-Type", "application/json");
			exchange.sendResponseHeaders(status, bytes.length);
			exchange.getResponseBody().write(bytes);
			exchange.close();
		});
		couch.start();
		var url = "http://127.0.0.1:" + couch.getAddress().getPort();
		var project = new Project();
		project.setName("Synchronized");
		connector.setName("db");
		connector.setAnonymousReplication(FullSyncAnonymousReplication.allow);
		project.add(connector);
		Engine.theApp = new Engine();
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager() {
			@Override public List<String> getAllProjectNamesList() { return List.of("Synchronized"); }
			@Override public Project getOriginalProjectByName(String name) { return project; }
		};
		Engine.theApp.httpClient4 = HttpUtils.makeHttpClient(false);
		Engine.setStudioMode();
		client = new FullSyncClient(url, null, null);
		Engine.theApp.couchDbManager = new CouchDbManager() {
			@Override public String getFullSyncUrl() { return url; }
			@Override public FullSyncClient getFullSyncClient() {
				if (client == null) throw new IllegalStateException("internal detail");
				return client;
			}
		};
		SessionAttribute.sessionListener.set(session, new HttpSessionListener());
	}

	@After public void restore() throws Exception {
		couch.stop(0);
		var mode = Engine.class.getDeclaredField("bStudioMode");
		mode.setAccessible(true);
		mode.setBoolean(null, previousStudio);
		Engine.theApp = previous;
	}

	@Test public void aSessionKeepsItsOwnAccessOnceItsAdministratorIsGone() throws Exception {
		Engine.authenticatedSessionManager.addAuthenticatedSession(session, new Role[] { Role.WEB_ADMIN });
		assertEquals(200, call("GET", "/db/_all_docs", Map.of(), null).status);
		session.removeAttribute(SessionKey.ADMIN_ROLES.toString());
		var answer = call("GET", "/db/_all_docs", Map.of(), null);
		assertEquals(200, answer.status);
		assertEquals("{\"rows\":[]}", answer.text());
		assertEquals(403, call("GET", "/_all_dbs", Map.of(), null).status);
	}

	@Test public void aRequestOfTheConsoleWithoutAdministratorIsRefused() throws Exception {
		assertRefused(403, call("GET", "/db/_all_docs", Map.of("Referer", "http://localhost/convertigo/admin/_utils/"), null));
	}

	@Test public void aWriteOfAnAnonymousSessionIsRefused() throws Exception {
		assertRefused(403, call("POST", "/db/_bulk_docs", Map.of(), "{\"new_edits\":false,\"docs\":[{\"_id\":\"d\",\"_rev\":\"1-a\"}]}"));
	}

	@Test public void couchbaseLiteSendsTheWriteOfAnAnonymousSessionAgain() throws Exception {
		// after 403 it ends a continuous push, after 500 it tries again: the user may be logged in by then
		for (var agent : List.of("CouchbaseLite/1.4 (Android)", "CouchbaseLite/1.4.4 (iOS)")) {
			assertRefused(500, call("POST", "/db/_bulk_docs", Map.of("User-Agent", agent), "{\"new_edits\":false,\"docs\":[{\"_id\":\"d\",\"_rev\":\"1-a\"}]}"));
		}
		assertRefused(403, call("GET", "/_all_dbs", Map.of("User-Agent", "CouchbaseLite/1.4 (Android)"), null));
	}

	@Test public void couchbaseLiteStartsThePushOfAnAnonymousSessionAgain() throws Exception {
		// it does not send again a document refused with its attachments, only the push that begins with this request
		var changes = "{\"new\":[\"1-a\"]}";
		var known = "{\"known\":[\"1-a\"]}";
		for (var agent : List.of("CouchbaseLite/1.4 (Android)", "CouchbaseLite/1.4.4 (iOS)")) {
			var headers = Map.of("User-Agent", agent);
			assertRefused(500, call("POST", "/db/_revs_diff", headers, changes));
			// nothing to write: a session that only reads goes on
			var answer = call("POST", "/db/_revs_diff", headers, known);
			assertEquals(200, answer.status);
			assertEquals("{}", answer.text());
		}
		assertEquals(200, call("POST", "/db/_revs_diff", Map.of(), changes).status);
		// a login would not make a read-only database writable: nothing to try again
		connector.setReplicationAccess(FullSyncReplicationAccess.pullOnly);
		assertEquals(200, call("POST", "/db/_revs_diff", Map.of("User-Agent", "CouchbaseLite/1.4 (Android)"), changes).status);
		connector.setReplicationAccess(FullSyncReplicationAccess.allow);
		authenticate("alice");
		var answer = call("POST", "/db/_revs_diff", Map.of("User-Agent", "CouchbaseLite/1.4 (Android)"), changes);
		assertEquals(200, answer.status);
		assertEquals("{\"new\":{\"missing\":[\"1-a\"]}}", answer.text());
	}

	@Test public void anUnexpectedErrorIsNotASuccess() throws Exception {
		couch.stop(0);
		assertRefused(500, call("GET", "/db/_all_docs", Map.of(), null));
		client = null;
		assertRefused(500, call("GET", "/db/_all_docs", Map.of(), null));
	}

	@Test public void aDocumentPushedWithItsAttachmentsIsWrittenForItsOwner() throws Exception {
		authenticate("alice");
		// Android announces no length, iOS starts with an empty line and gives the length of each part
		for (var ios : new boolean[] { false, true }) {
			writes.clear();
			var answer = push("/db/a%20b?new_edits=false", "{\"_id\":\"a b\",\"_rev\":\"1-a\",\"~c8oAcl\":\"bob\",\"t\":\"\u00c3\u00a9\"}", ios);
			assertEquals(201, answer.status);
			assertTrue(answer.text().contains("\"ok\":true"));
			assertEquals(1, writes.size());
			var boundary = writes.get(0).substring(0, writes.get(0).indexOf("\r\n"));
			assertFalse(boundary.contains("0B7E-r"));
			var parts = writes.get(0).split("(\r\n)?" + boundary + "(--)?\r\n");
			var document = parts[1].substring(parts[1].indexOf("\r\n\r\n") + 4);
			assertEquals("alice", new JSONObject(document).getString("~c8oAcl"));
			assertEquals("\u00e9", new JSONObject(document).getString("t"));
			if (ios) assertTrue(parts[1].contains("Content-Length: " + document.getBytes(StandardCharsets.UTF_8).length + "\r\n"));
			assertTrue(parts[2], parts[2].endsWith("\r\n\r\n{\"a\": 1}\r\n--0B7E-r2"));
			assertEquals(3, parts.length);
		}
	}

	@Test public void aDocumentPushedAloneHasTheChecksOfBulkDocs() throws Exception {
		var document = "{\"_id\":\"d\",\"_rev\":\"2-b\"}";
		assertRefused(403, push("/db/d?new_edits=false", document, false));
		authenticate("bob");
		documents.put("d", new JSONObject("{\"_id\":\"d\",\"~c8oAcl\":\"alice\"}"));
		assertRefused(403, push("/db/d?new_edits=false", document, false));
		assertRefused(403, push("/db/other?new_edits=false", document, false));
		assertRefused(403, push("/db/d?new_edits=false", "{\"_rev\":\"2-b\"}", false));
		assertRefused(403, push("/db/d?new_edits=false", "not a document", false));
		authenticate("alice");
		assertRefused(403, push("/db/d", document, false));
		assertRefused(403, call("PUT", "/db/d?new_edits=false", Map.of("Content-Type", "application/json"), document));
		connector.setReplicationAccess(FullSyncReplicationAccess.pullOnly);
		assertRefused(403, push("/db/d?new_edits=false", document, false));
		connector.setReplicationAccess(FullSyncReplicationAccess.allow);
		assertEquals(201, push("/db/d?new_edits=false", document, false).status);
	}

	@Test public void aDocumentPushedAloneComesWithTheAttachmentsItAnnounces() throws Exception {
		authenticate("alice");
		for (var attachments : List.of("{}", "{\"a.json\":{\"follows\":true},\"b\":{\"follows\":true}}", "{\"a.json\":{\"follows\":true,\"stub\":true}}",
				"{\"a.json\":{\"follows\":\"true\"}}", "{\"a.json\":{\"stub\":true}}", "[]")) {
			assertRefused(403, push("/db/d?new_edits=false", "{\"_id\":\"d\",\"_rev\":\"1-a\",\"_attachments\":" + attachments + "}", false));
		}
		// a document without attachment goes through _bulk_docs
		assertRefused(403, call("PUT", "/db/d?new_edits=false", Map.of("Content-Type", "multipart/related; boundary=b"),
				"--b\r\nContent-Type: application/json\r\n\r\n{\"_id\":\"d\",\"_rev\":\"1-a\"}\r\n--b--\r\n"));
		assertEquals(201, push("/db/d?new_edits=false", "{\"_id\":\"d\",\"_rev\":\"1-a\",\"_attachments\":{\"a.json\":{\"follows\":true},\"b\":{\"stub\":true}}}", false).status);
	}

	private void authenticate(String user) {
		SessionAttribute.authenticatedUser.set(session, user);
	}

	private Response push(String path, String document, boolean ios) throws Exception {
		if (document.startsWith("{") && !document.contains("_attachments")) {
			document = "{\"_attachments\":{\"a.json\":{\"follows\":true}}," + document.substring(1);
		}
		var body = (ios ? "\r\n" : "") + "--0B7E-r\r\nContent-Type: application/json\r\n" + (ios ? "Content-Length: " + document.length() + "\r\n" : "") + "\r\n" + document
				+ "\r\n--0B7E-r\r\nContent-Disposition: attachment; filename=\"a.json\"\r\nContent-Type: application/json\r\n\r\n{\"a\": 1}\r\n--0B7E-r2\r\n--0B7E-r--\r\n";
		var headers = new HashMap<>(Map.of("Content-Type", ios ? "multipart/related; boundary=\"0B7E-r\"" : "multipart/related; boundary=0B7E-r"));
		if (ios) headers.put("Content-Length", Integer.toString(body.length()));
		return call("PUT", path, headers, body);
	}

	private void assertRefused(int status, Response answer) {
		assertEquals(status, answer.status);
		assertEquals("", answer.text());
		assertTrue(writes.isEmpty());
	}

	private static class Response extends GenericServletMultipartTest.Response {
		int status = 200;
		@Override public HttpServletResponse proxy() {
			var response = super.proxy();
			return (HttpServletResponse) Proxy.newProxyInstance(getClass().getClassLoader(),
					new Class<?>[] { HttpServletResponse.class }, (proxy, method, args) -> {
				if (method.getName().equals("setStatus")) {
					status = (int) args[0];
					return null;
				}
				return method.getName().equals("isCommitted") ? (Object) false : method.invoke(response, args);
			});
		}
	}

	private Response call(String method, String path, Map<String, String> requestHeaders, String body) throws Exception {
		var headers = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
		headers.putAll(requestHeaders);
		var bytes = new ByteArrayInputStream((body == null ? "" : body).getBytes(StandardCharsets.ISO_8859_1));
		var input = new ServletInputStream() {
			@Override public int read() { return bytes.read(); }
			@Override public boolean isFinished() { return bytes.available() == 0; }
			@Override public boolean isReady() { return true; }
			@Override public void setReadListener(ReadListener listener) { }
		};
		int query = path.indexOf('?');
		var request = (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { HttpServletRequest.class }, (proxy, called, args) -> switch (called.getName()) {
			case "getMethod" -> method;
			case "getRequestURI" -> "/convertigo/fullsync" + (query < 0 ? path : path.substring(0, query));
			case "getQueryString" -> query < 0 ? null : path.substring(query + 1);
			case "getContextPath" -> "/convertigo";
			case "getServletPath" -> "/fullsync";
			case "getSession" -> session;
			case "getRemoteAddr", "getRemoteHost" -> "127.0.0.1";
			case "getHeader" -> headers.get(args[0]);
			case "getIntHeader" -> Integer.parseInt(headers.getOrDefault(args[0], "-1"));
			case "getHeaderNames" -> Collections.enumeration(headers.keySet());
			case "getHeaders" -> Collections.enumeration(headers.containsKey(args[0]) ? List.of(headers.get(args[0])) : List.of());
			case "getContentType" -> headers.get("Content-Type");
			case "getInputStream" -> input;
			case "hashCode" -> System.identityHashCode(proxy);
			case "equals" -> proxy == args[0];
			default -> null;
		});
		var response = new Response();
		new FullSyncServlet().service(request, response.proxy());
		return response;
	}

	private HttpSession session() {
		return (HttpSession) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { HttpSession.class }, (proxy, method, args) -> switch (method.getName()) {
			case "getId" -> "fullsync-servlet-test";
			case "getAttribute" -> attributes.get(args[0]);
			case "getAttributeNames" -> Collections.enumeration(new ArrayList<>(attributes.keySet()));
			case "setAttribute" -> { attributes.put((String) args[0], args[1]); yield null; }
			case "removeAttribute" -> { attributes.remove(args[0]); yield null; }
			case "isNew" -> false;
			case "getMaxInactiveInterval" -> 1800;
			case "getCreationTime", "getLastAccessedTime" -> 0L;
			case "hashCode" -> System.identityHashCode(proxy);
			case "equals" -> proxy == args[0];
			default -> null;
		});
	}
}
