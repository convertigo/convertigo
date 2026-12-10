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

package com.twinsoft.convertigo.engine.util;

import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.twinsoft.convertigo.engine.Engine;

/** The deployment of an archive by the Studio, on a server that deploys after the upload or on an older one. */
public class RemoteAdminDeployTest {
	@Rule public TemporaryFolder folder = new TemporaryFolder();

	private HttpServer server;
	private String deployAnswer;
	private final Deque<Answer> statusAnswers = new ArrayDeque<>();
	private final List<String> requests = new ArrayList<>();
	private File archive;

	private record Answer(int code, String body) {}

	@BeforeClass public static void loggers() {
		if (Engine.logEngine == null) Engine.logEngine = Logger.getLogger("cems.Engine");
	}

	@Before public void start() throws IOException {
		RemoteAdmin.deploymentPollMs = 20;
		RemoteAdmin.deploymentUnreachableMs = 180_000;
		archive = folder.newFile("sample.car");
		Files.writeString(archive.toPath(), "archive");
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/admin/services/projects.Deploy", this::handle);
		server.start();
	}

	@After public void stop() {
		server.stop(0);
	}

	private synchronized void handle(HttpExchange exchange) throws IOException {
		var query = exchange.getRequestURI().getRawQuery();
		requests.add(exchange.getRequestMethod() + " " + query);
		exchange.getRequestBody().readAllBytes();
		Answer answer;
		if (query != null && query.startsWith("status=")) {
			answer = statusAnswers.size() > 1 ? statusAnswers.poll() : statusAnswers.peek();
		} else {
			answer = new Answer(200, deployAnswer);
		}
		var body = answer.body().getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", answer.code() == 200 ? "text/xml" : "text/html");
		exchange.sendResponseHeaders(answer.code(), body.length);
		exchange.getResponseBody().write(body);
		exchange.close();
	}

	private void deploy() throws Exception {
		new RemoteAdmin("127.0.0.1:" + server.getAddress().getPort(), false, false).deployArchive(archive, false);
	}

	private static Answer deployment(String state, String content) {
		return new Answer(200, "<admin service=\"projects.Deploy\"><deployment id=\"8a1d2c4e-0000-4000-8000-000000000001\" state=\""
				+ state + "\"" + content + "</deployment></admin>");
	}

	private synchronized List<String> statusRequests() {
		return requests.stream().filter(request -> request.startsWith("GET status=")).toList();
	}

	@Test public void asksAnOlderServerToDeployAndKeepsItsAnswer() throws Exception {
		deployAnswer = "<admin service=\"projects.Deploy\"><message>The project sample has been successfully deployed</message></admin>";
		deploy();
		assertEquals(List.of("POST bAssembleXsl=false&async=true"), requests);
	}

	@Test public void followsTheDeploymentStartedAfterTheUploadUntilItSucceeds() throws Exception {
		deployAnswer = "<admin service=\"projects.Deploy\"><deployment id=\"8a1d2c4e-0000-4000-8000-000000000001\" state=\"preparing\" attached=\"false\"/></admin>";
		statusAnswers.add(deployment("running", ">"));
		statusAnswers.add(deployment("running", ">"));
		statusAnswers.add(deployment("succeeded", "><project name=\"sample\" version=\"\" status=\"deployed\"/>"));
		deploy();
		assertEquals(3, statusRequests().size());
		assertEquals("GET status=8a1d2c4e-0000-4000-8000-000000000001", statusRequests().get(0));
	}

	@Test public void reportsTheFailureOfTheDeploymentWithItsProjects() throws Exception {
		deployAnswer = "<admin service=\"projects.Deploy\"><deployment id=\"8a1d2c4e-0000-4000-8000-000000000001\" state=\"running\" attached=\"true\"/></admin>";
		statusAnswers.add(deployment("failed", " reason=\"The project sample is already being deployed (deployment other)\">"
				+ "<project name=\"sample\" version=\"\" status=\"failed\" detail=\"locked\"/>"));
		try {
			deploy();
			fail("The failed deployment must be reported");
		} catch (RemoteAdminException failure) {
			assertTrue(failure.getMessage(), failure.getMessage().startsWith("The deployment 8a1d2c4e-0000-4000-8000-000000000001 has failed: The project sample is already being deployed"));
			assertTrue(failure.getMessage(), failure.getMessage().contains("\n- sample: failed (locked)"));
		}
	}

	@Test public void reportsAnInterruptedDeployment() throws Exception {
		deployAnswer = "<admin service=\"projects.Deploy\"><deployment id=\"8a1d2c4e-0000-4000-8000-000000000001\" state=\"running\" attached=\"false\"/></admin>";
		statusAnswers.add(deployment("interrupted", " reason=\"The instance deploying the archives has stopped\">"));
		try {
			deploy();
			fail("The interrupted deployment must be reported");
		} catch (RemoteAdminException failure) {
			assertTrue(failure.getMessage(), failure.getMessage().contains("has interrupted: The instance deploying the archives has stopped"));
		}
	}

	@Test public void retriesWhenTheStateIsTemporarilyUnavailable() throws Exception {
		deployAnswer = "<admin service=\"projects.Deploy\"><deployment id=\"8a1d2c4e-0000-4000-8000-000000000001\" state=\"running\" attached=\"false\"/></admin>";
		statusAnswers.add(new Answer(502, "<html><body>Bad gateway</body></html>"));
		statusAnswers.add(new Answer(200, "not xml"));
		statusAnswers.add(deployment("succeeded", ">"));
		deploy();
		assertEquals(3, statusRequests().size());
	}

	@Test public void stopsFollowingWhenTheStateStaysUnavailable() throws Exception {
		RemoteAdmin.deploymentUnreachableMs = 200;
		deployAnswer = "<admin service=\"projects.Deploy\"><deployment id=\"8a1d2c4e-0000-4000-8000-000000000001\" state=\"running\" attached=\"false\"/></admin>";
		statusAnswers.add(new Answer(503, "unavailable"));
		try {
			deploy();
			fail("A deployment whose state stays unavailable must be reported");
		} catch (RemoteAdminException failure) {
			assertTrue(failure.getMessage(), failure.getMessage().startsWith("Unable to get the state of the deployment 8a1d2c4e-0000-4000-8000-000000000001"));
		}
	}

	private synchronized int requestCount() {
		return requests.size();
	}

	/** Records the steps told during a deployment, the upload with the number of requests already received. */
	private List<String> deployTellingSteps() throws Exception {
		var steps = new ArrayList<String>();
		new RemoteAdmin("127.0.0.1:" + server.getAddress().getPort(), false, false).deployArchive(archive, false, new RemoteAdmin.DeploymentListener() {
			@Override public void uploading() {
				steps.add("uploading after " + requestCount() + " request");
			}

			@Override public void deploying(String state, String project) {
				steps.add(state + (project == null ? "" : " " + project));
			}
		});
		return steps;
	}

	@Test public void tellsTheStepsOfTheDeploymentOnceEach() throws Exception {
		deployAnswer = "<admin service=\"projects.Deploy\"><deployment id=\"8a1d2c4e-0000-4000-8000-000000000001\" state=\"preparing\" attached=\"false\"/></admin>";
		statusAnswers.add(deployment("running", "><project name=\"sample\" version=\"\" status=\"pending\"/>"));
		statusAnswers.add(deployment("running", "><project name=\"sample\" version=\"\" status=\"installing\"/>"));
		statusAnswers.add(new Answer(502, "<html><body>Bad gateway</body></html>"));
		statusAnswers.add(deployment("running", "><project name=\"sample\" version=\"\" status=\"installing\"/>"));
		statusAnswers.add(deployment("succeeded", "><project name=\"sample\" version=\"\" status=\"deployed\"/>"));
		assertEquals(List.of("uploading after 0 request", "preparing", "running", "running sample", "succeeded"), deployTellingSteps());
		assertEquals(5, statusRequests().size());
	}

	@Test public void tellsTheProjectBeingDeployedAmongSeveral() throws Exception {
		deployAnswer = "<admin service=\"projects.Deploy\"><deployment id=\"8a1d2c4e-0000-4000-8000-000000000001\" state=\"running\" attached=\"false\"/></admin>";
		statusAnswers.add(deployment("running", "><project name=\"first\" version=\"\" status=\"deployed\"/>"
				+ "<project name=\"second\" version=\"\" status=\"loading\"/><project name=\"third\" version=\"\" status=\"pending\"/>"));
		statusAnswers.add(deployment("failed", " reason=\"third failed\"><project name=\"first\" version=\"\" status=\"deployed\"/>"
				+ "<project name=\"second\" version=\"\" status=\"deployed\"/><project name=\"third\" version=\"\" status=\"failed\"/>"));
		var steps = new ArrayList<String>();
		try {
			new RemoteAdmin("127.0.0.1:" + server.getAddress().getPort(), false, false).deployArchive(archive, false, new RemoteAdmin.DeploymentListener() {
				@Override public void deploying(String state, String project) {
					steps.add(state + (project == null ? "" : " " + project));
				}
			});
			fail("The failed deployment must be reported");
		} catch (RemoteAdminException failure) {
			assertTrue(failure.getMessage(), failure.getMessage().contains("has failed: third failed"));
		}
		assertEquals(List.of("running", "running second", "failed"), steps);
	}

	@Test public void tellsOnlyTheUploadToAnOlderServer() throws Exception {
		deployAnswer = "<admin service=\"projects.Deploy\"><message>The project sample has been successfully deployed</message></admin>";
		assertEquals(List.of("uploading after 0 request"), deployTellingSteps());
	}

	private static Answer error(String message) {
		return new Answer(200, "<admin service=\"projects.Deploy\"><error><message>" + message + "</message>"
				+ "<exception>java.lang.IllegalArgumentException</exception><stacktrace/></error></admin>");
	}

	@Test public void retriesAnErrorAnswer() throws Exception {
		deployAnswer = "<admin service=\"projects.Deploy\"><deployment id=\"8a1d2c4e-0000-4000-8000-000000000001\" state=\"running\" attached=\"false\"/></admin>";
		statusAnswers.add(error("Authentication failure: user has not sufficient rights!"));
		statusAnswers.add(error("Unknown deployment 8a1d2c4e-0000-4000-8000-000000000001"));
		statusAnswers.add(deployment("succeeded", ">"));
		deploy();
		assertEquals(3, statusRequests().size());
	}

	@Test public void reportsAnErrorAnswerThatLasts() throws Exception {
		RemoteAdmin.deploymentUnreachableMs = 200;
		deployAnswer = "<admin service=\"projects.Deploy\"><deployment id=\"8a1d2c4e-0000-4000-8000-000000000001\" state=\"running\" attached=\"false\"/></admin>";
		statusAnswers.add(error("Unknown deployment 8a1d2c4e-0000-4000-8000-000000000001"));
		try {
			deploy();
			fail("An error answer that lasts must be reported");
		} catch (RemoteAdminException failure) {
			assertTrue(failure.getMessage(), failure.getMessage().startsWith("Unable to get the state of the deployment 8a1d2c4e-0000-4000-8000-000000000001"));
			assertTrue(failure.getMessage(), failure.getMessage().endsWith("Unknown deployment 8a1d2c4e-0000-4000-8000-000000000001"));
		}
		assertTrue(statusRequests().size() > 1);
	}
}
