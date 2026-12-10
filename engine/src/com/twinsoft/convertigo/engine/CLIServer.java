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

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.TreeSet;

import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.mobile.MobileBuilder;

/**
 * The server mode of the CLI (cli --serve): a JVM that loads the CLI engine once and then serves the requests it
 * reads, one JSON object per line, each answered by one JSON object on one line:
 * <ul>
 * <li>{"cmd":"generate","project":"/path/of/Project","mode":"production"} generates the mobilebuilder code of the
 * project in that folder, as cli -g does; the optional "gitContainer" is the one of cli -gc. Answers
 * {"ok":true,"ms":…,"project":"Project","read":[names of the projects read from their files]} or
 * {"ok":false,"error":"…"}. The projects stay loaded for the next requests: a project is read again when its files
 * changed (c8oProject.yaml and _c8oProject), when it is now read from another folder, or when it references a
 * project read again.</li>
 * <li>{"cmd":"quit"} answers {"ok":true} and stops.</li>
 * </ul>
 * An "id" given in a request is given back in its answer. The requests run one after the other.
 */
public class CLIServer {
	private final CLI cli;

	private CLIServer(CLI cli) {
		this.cli = cli;
	}

	/** Serves the requests read from in until a quit or its end. */
	public static void serve(CLI cli, BufferedReader in, PrintStream answers) throws IOException {
		CLIServer server = new CLIServer(cli);
		try {
			cli.checkInit();
		} catch (Exception e) {
			answers.println(error(e));
			answers.flush();
			return;
		}
		Engine.logConvertigo.info("CLI server ready: one JSON request per line");
		String line;
		while ((line = in.readLine()) != null) {
			if (line.isBlank()) {
				continue;
			}
			JSONObject answer;
			boolean quit = false;
			Object id = null;
			try {
				JSONObject request = new JSONObject(line);
				id = request.opt("id");
				String cmd = request.optString("cmd", "");
				switch (cmd) {
				case "generate":
					answer = server.generate(request);
					break;
				case "quit":
					answer = new JSONObject().put("ok", true);
					quit = true;
					break;
				default:
					answer = error("Unknown cmd '" + cmd + "': generate or quit");
				}
			} catch (Throwable t) {
				Engine.logConvertigo.error("Request failed: " + line, t);
				answer = error(t);
			}
			try {
				if (id != null) {
					answer.put("id", id);
				}
			} catch (Exception e) {
			}
			answers.println(answer.toString());
			answers.flush();
			if (quit) {
				break;
			}
		}
	}

	private JSONObject generate(JSONObject request) throws Exception {
		long start = System.nanoTime();
		String path = request.optString("project", "");
		if (path.isEmpty()) {
			return error("The generate cmd needs the \"project\" folder");
		}
		File projectDir = new File(path).getCanonicalFile();
		String mode = request.optString("mode", "production");
		String gitContainer = request.has("gitContainer") ? request.getString("gitContainer") : null;

		Map<Project, Boolean> before = new IdentityHashMap<>();
		for (Project p: Engine.theApp.databaseObjectsManager.getLoadedProjects()) {
			before.put(p, true);
		}

		Project project = null;
		try {
			project = cli.loadProject(projectDir, null, null, gitContainer);
			cli.generateMobileBuilder(project, mode);
		} catch (Throwable t) {
			// a builder the failure left initialized would skip the next generation
			for (Project p: Engine.theApp.databaseObjectsManager.getLoadedProjects()) {
				if (p.isMobileBuilderInitialized()) {
					MobileBuilder.releaseBuilder(p, true);
				}
			}
			if (project != null) {
				cli.forgetLoadedProject(project.getName());
			}
			throw t;
		}

		TreeSet<String> read = new TreeSet<>();
		for (Project p: Engine.theApp.databaseObjectsManager.getLoadedProjects()) {
			if (!before.containsKey(p)) {
				read.add(p.getName());
			}
		}
		return new JSONObject()
				.put("ok", true)
				.put("ms", (System.nanoTime() - start) / 1000000)
				.put("project", project.getName())
				.put("read", new JSONArray(read));
	}

	private static JSONObject error(Throwable t) {
		String message = t.getMessage();
		return error(message == null ? t.toString() : message);
	}

	private static JSONObject error(String message) {
		try {
			return new JSONObject().put("ok", false).put("error", message);
		} catch (Exception e) {
			throw new RuntimeException(e);
		}
	}
}
