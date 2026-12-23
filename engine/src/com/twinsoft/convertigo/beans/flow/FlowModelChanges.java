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

package com.twinsoft.convertigo.beans.flow;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONException;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.flow.FlowEngineBridge;

/**
 * The changes of the entity model of a project made by the Studio, which each writes to the files at once, without a
 * working copy: the model, and the sources that name a renamed field. The undo history of the web Studio takes with
 * each state the change it follows, and comes back by giving the files their former texts. A file written since by
 * an editor, an agent, git or a save is never overwritten: the undo is refused instead.
 */
public final class FlowModelChanges {
	private static final int MAX_CHANGES = 200;

	/** texts: the files as this change found and left them, [{path, before, after}]; none for the state before the first one */
	private record Change(int id, Change previous, JSONArray texts) {
	}

	private static final class Log {
		private int last;
		private Change current = new Change(0, null, null);
		private final Map<Integer, Change> changes = new HashMap<>(Map.of(0, current));
	}

	private static final Map<String, Log> logs = new HashMap<>();

	private FlowModelChanges() {
	}

	private static Log log(Project project) {
		return logs.computeIfAbsent(project.getDirFile().getAbsolutePath(), k -> new Log());
	}

	/** @return the last change of the entity model the project follows, 0 before the first one */
	public static int current(Project project) {
		synchronized (logs) {
			return log(project).current.id;
		}
	}

	/** Records the files a change of the Studio wrote. */
	public static void written(Project project, JSONArray texts) {
		synchronized (logs) {
			var log = log(project);
			log.current = new Change(++log.last, log.current, texts);
			log.changes.put(log.last, log.current);
			// a forgotten change is not undone any more
			log.changes.remove(log.last - MAX_CHANGES);
		}
	}

	/**
	 * Brings the files of the entity model from the change the project follows to the one of another state of the
	 * undo history. The provider checks the model as after any change: the one the database can no longer follow is
	 * refused with its reason.
	 */
	public static void restore(Project project, FlowEngineBridge bridge, int id) throws EngineException {
		synchronized (logs) {
			var log = log(project);
			var target = log.changes.get(id);
			if (target == log.current) {
				return;
			}
			var undone = target == null ? null : between(log.current, target);
			var redone = target == null ? null : between(target, log.current);
			if (undone == null) {
				throw new EngineException("This change of the data model is too old to be undone or redone.");
			}
			try {
				// one restoration for all the changes: each of them, or none
				var files = new LinkedHashMap<String, JSONObject>();
				for (var change : undone) {
					follow(files, change.texts, "after", "before");
				}
				for (var change : redone.reversed()) {
					follow(files, change.texts, "before", "after");
				}
				var response = bridge.restoreModel(project.getFlowEngine(), new JSONArray(files.values()));
				if (!response.optBoolean("ok", false)) {
					var error = response.optJSONObject("error");
					throw new EngineException(error == null ? "Unable to restore the entity model." : error.optString("message"));
				}
				log.current = target;
			} catch (JSONException e) {
				throw new EngineException("Unable to restore the entity model.", e);
			}
		}
	}

	/** @return the changes from one, included, back to the last one it shares with another; null when one is forgotten */
	private static List<Change> between(Change from, Change other) {
		var shared = new ArrayDeque<Change>();
		for (var change = other; change != null; change = change.previous) {
			shared.add(change);
		}
		var changes = new ArrayList<Change>();
		for (var change = from; change != null; change = change.previous) {
			if (shared.contains(change)) {
				return changes;
			}
			changes.add(change);
		}
		return null;
	}

	/** Adds a step to the files to give back: [{path, expected, value}], one for each file whatever its steps. */
	private static void follow(Map<String, JSONObject> files, JSONArray texts, String from, String to) throws EngineException, JSONException {
		for (var i = 0; i < texts.length(); i++) {
			var text = texts.getJSONObject(i);
			var path = text.getString("path");
			var file = files.computeIfAbsent(path, k -> new JSONObject());
			if (!file.has("path")) {
				file.put("path", path).put("expected", text.getString(from));
			} else if (!file.getString("value").equals(text.getString(from))) {
				throw new EngineException(path + " changed between these changes of the data model, which are not undone nor redone.");
			}
			file.put("value", text.getString(to));
		}
	}
}
