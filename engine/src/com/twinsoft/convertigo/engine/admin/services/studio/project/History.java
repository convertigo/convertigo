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

package com.twinsoft.convertigo.engine.admin.services.studio.project;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.lang.ref.WeakReference;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import javax.xml.transform.OutputKeys;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import jakarta.servlet.http.HttpServletRequest;

import org.apache.commons.codec.digest.DigestUtils;
import org.codehaus.jettison.json.JSONObject;
import org.w3c.dom.Document;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.flow.FlowModelChanges;
import com.twinsoft.convertigo.beans.flow.FlowWorkingCopies;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.flow.FlowEngineBridge;
import com.twinsoft.convertigo.engine.util.CarUtils;
import com.twinsoft.convertigo.engine.util.XMLUtils;

/**
 * Keeps the states of a project after each change of the web Studio, to undo and redo them.
 * The history of a project is dropped when the engine loads it again (reload, close, rename).
 */
@ServiceDefinition(
		name = "History",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "project",
						description = "the name of the project",
						required = true
					),
				@ServiceParameterDefinition(
						name = "action",
						description = "the history action, state by default",
						values = { "state", "baseline", "snapshot", "undo", "redo", "clear" }
					)
		},
		returnValue = "the state of the history of the project",
		description = "Undoes, redoes or records the states of a project changed in the web Studio."
	)
public class History extends JSonService {
	private static final int MAX_STATES = 50;
	private static final long MAX_BYTES = 64L * 1024 * 1024;
	private static final Map<String, ProjectHistory> histories = new ConcurrentHashMap<>();

	/**
	 * @param xmlHash the hash of the XML alone: two states with the same one differ only by their Flow sources
	 * @param flowSources the Flow sources changed and not saved, which are not in the XML of the project
	 * @param savedSources the saved texts of the sources changed in this state or in one undone since: once
	 *  they are saved again, the states before find their text here
	 * @param model the last change of the entity model the state follows, which the Studio writes at once to its files
	 */
	private record State(String hash, String xmlHash, byte[] xml, Map<String, String> flowSources,
			Map<String, String> savedSources, int model) {
		private long size() {
			long size = xml.length;
			for (var sources : List.of(flowSources, savedSources)) {
				for (var entry : sources.entrySet()) {
					size += 2L * (entry.getKey().length() + (entry.getValue() == null ? 0 : entry.getValue().length()));
				}
			}
			return size;
		}
	}

	private static class ProjectHistory {
		private final Deque<State> undo = new ArrayDeque<>();
		private final Deque<State> redo = new ArrayDeque<>();
		private final Set<String> known = new HashSet<>();
		private WeakReference<Project> project = new WeakReference<>(null);

		private boolean follows(Project project) {
			return this.project.get() == project;
		}

		private void reset(Project project) {
			undo.clear();
			redo.clear();
			known.clear();
			this.project = new WeakReference<>(project);
		}

		/**
		 * The project restored in the state of the top of the history, whose export is the one the next
		 * changes are compared to: a loaded project and a restored one write some values differently, as
		 * the data of the NGX components.
		 */
		private void restored(Project project, Map<String, String> savedSources) throws Exception {
			this.project = new WeakReference<>(project);
			undo.pop();
			var state = export(project);
			know(state);
			var saved = new TreeMap<>(state.savedSources);
			saved.putAll(savedSources);
			undo.push(new State(state.hash, state.xmlHash, state.xml, state.flowSources, saved, state.model));
		}

		/** Remembers the texts of a state, also once the state is undone or forgotten. */
		private void know(State state) {
			for (var texts : List.of(state.savedSources, FlowWorkingCopies.texts(state.flowSources))) {
				texts.forEach((key, text) -> known.add(textId(key, text)));
			}
		}

		/** Whether a source ever had this text here: another one was written outside the Studio. */
		private boolean knows(String key, String text) {
			return known.contains(textId(key, text));
		}

		private static String textId(String key, String text) {
			return key + '\n' + (text == null ? "" : DigestUtils.sha256Hex(text));
		}

		private boolean push(State state) {
			know(state);
			var top = undo.peek();
			if (top != null && top.model == state.model && top.hash.equals(state.hash)) {
				return false;
			}
			undo.push(state);
			long bytes = 0;
			int count = 0;
			for (Iterator<State> it = undo.iterator(); it.hasNext();) {
				var s = it.next();
				bytes += s.size();
				if (++count > MAX_STATES || (count > 2 && bytes > MAX_BYTES)) {
					it.remove();
				}
			}
			return true;
		}
	}

	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {
		var projectName = request.getParameter("project");
		var action = request.getParameter("action");
		if (projectName == null || projectName.isBlank()) {
			throw new ServiceException("missing project parameter");
		}
		var manager = Engine.theApp.databaseObjectsManager;
		var project = manager.getOriginalProjectByName(projectName);
		if (project == null) {
			throw new ServiceException("The project " + projectName + " is not opened.");
		}
		var history = histories.computeIfAbsent(projectName, k -> new ProjectHistory());
		boolean done = false;
		synchronized (history) {
			if (!history.follows(project)) {
				history.reset(project);
			}
			switch (action == null ? "state" : action) {
			case "baseline":
				if (history.undo.isEmpty()) {
					done = history.push(export(project));
				}
				break;
			case "snapshot":
				if (history.undo.isEmpty()) {
					// the first change of a project not followed yet: its previous state is lost
					done = history.push(export(project));
				} else if (history.push(export(project))) {
					history.redo.clear();
					done = true;
				}
				break;
			case "undo":
				if (history.push(export(project))) {
					history.redo.clear();
				}
				var current = history.undo.peek();
				var saved = new TreeMap<>(current.savedSources);
				while (!done && history.undo.size() > 1) {
					var previous = history.undo.stream().skip(1).findFirst().get();
					// the text of the oldest state is the one the states before had
					saved.putAll(previous.savedSources);
					if (previous.model == current.model && previous.xmlHash.equals(current.xmlHash)
							&& FlowWorkingCopies.unsaved(project, previous.flowSources, saved, history::knows).equals(current.flowSources)) {
						// the state just saved: nothing to undo in it
						history.undo.pop();
						continue;
					}
					// first, as it can be refused
					FlowModelChanges.restore(project, new FlowEngineBridge(), previous.model);
					history.undo.pop();
					history.redo.push(current);
					project = restore(project, current, previous, FlowWorkingCopies.unsaved(project, previous.flowSources, saved, history::knows));
					history.restored(project, saved);
					done = true;
				}
				if (!done) {
					history.undo.clear();
					history.undo.push(current);
				}
				break;
			case "redo":
				if (history.push(export(project))) {
					history.redo.clear();
				} else if (!history.redo.isEmpty()) {
					var from = history.undo.peek();
					FlowModelChanges.restore(project, new FlowEngineBridge(), history.redo.peek().model);
					var state = history.redo.pop();
					history.undo.push(state);
					project = restore(project, from, state, state.flowSources);
					history.restored(project, state.savedSources);
					done = true;
				}
				break;
			case "clear":
				history.reset(project);
				break;
			case "state":
				break;
			default:
				throw new ServiceException("unknown action " + action);
			}
			response.put("done", done);
			response.put("canUndo", history.undo.size() > 1);
			response.put("canRedo", !history.redo.isEmpty());
		}
	}

	private static State export(Project project) throws Exception {
		var document = CarUtils.exportProjectDocument(project);
		var flowSources = FlowWorkingCopies.of(project);
		var digest = MessageDigest.getInstance("SHA-256");
		var bytes = new ByteArrayOutputStream();
		try (var gzip = new GZIPOutputStream(bytes); var out = new DigestOutputStream(gzip, digest)) {
			var transformer = XMLUtils.getNewTransformer();
			transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
			transformer.setOutputProperty(OutputKeys.INDENT, "no");
			transformer.transform(new DOMSource(document), new StreamResult(out));
		}
		var xmlHash = HexFormat.of().formatHex(((MessageDigest) digest.clone()).digest());
		// a change of a Flow source not saved makes a state too
		for (var entry : flowSources.entrySet()) {
			digest.update(entry.getKey().getBytes(StandardCharsets.UTF_8));
			digest.update((byte) 0);
			digest.update(entry.getValue().getBytes(StandardCharsets.UTF_8));
			digest.update((byte) 0);
		}
		return new State(HexFormat.of().formatHex(digest.digest()), xmlHash, bytes.toByteArray(), flowSources,
				FlowWorkingCopies.savedTexts(project, flowSources.keySet()),
				FlowModelChanges.current(project));
	}

	/**
	 * Brings the project from a state to another one. When only their Flow sources differ, as after a change
	 * of a frontend or of a Flow source, the project keeps its objects and their caches and takes the sources
	 * of the state; otherwise it is loaded again in the state, with the Flow sources the state had not saved:
	 * the project loaded again drops those of its previous objects.
	 */
	private static Project restore(Project current, State from, State state, Map<String, String> flowSources) throws Exception {
		if (from != null && from.xmlHash.equals(state.xmlHash)) {
			FlowWorkingCopies.replace(current, flowSources);
			return current;
		}
		Document document;
		try (var in = new GZIPInputStream(new ByteArrayInputStream(state.xml))) {
			document = XMLUtils.getDefaultDocumentBuilder().parse(in);
		}
		var previous = FlowWorkingCopies.of(current);
		var project = Engine.theApp.databaseObjectsManager.restoreProject(current.getName(), document);
		FlowWorkingCopies.restore(project, flowSources, previous);
		return project;
	}
}
