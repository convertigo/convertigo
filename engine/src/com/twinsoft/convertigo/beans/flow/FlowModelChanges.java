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

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.apache.commons.io.FileUtils;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.flow.FlowEngineBridge;

/**
 * The entity model of a project is written to its file by each change of the Studio, without a working copy. The
 * undo history of the web Studio takes its text with each state, and gives a former one back only when the Studio
 * itself made the changes between the two: what an editor, an agent or git wrote is never undone.
 */
public final class FlowModelChanges {
	private static final String MODEL = "_flow/data/model.yaml";
	private static final int MAX_CHANGES = 200;
	/** By model file: each text the Studio read or wrote, with the ones a single change of the Studio leads to. */
	private static final Map<String, Map<String, Set<String>>> changes = new LinkedHashMap<>();

	private FlowModelChanges() {
	}

	/** @return the text of the entity model, empty without one */
	public static String text(Project project) throws EngineException {
		var file = new File(project.getDirFile(), MODEL);
		try {
			return file.isFile() ? FileUtils.readFileToString(file, StandardCharsets.UTF_8) : "";
		} catch (IOException e) {
			throw new EngineException("Unable to read the entity model \"" + file + "\".", e);
		}
	}

	/** Records a change the Studio wrote. */
	public static void written(Project project, String before, String after) {
		synchronized (changes) {
			var texts = changes.computeIfAbsent(new File(project.getDirFile(), MODEL).getAbsolutePath(), k -> new LinkedHashMap<>());
			texts.computeIfAbsent(before, k -> new LinkedHashSet<>()).add(after);
			texts.computeIfAbsent(after, k -> new LinkedHashSet<>()).add(before);
			while (texts.size() > MAX_CHANGES) {
				var oldest = texts.keySet().iterator().next();
				texts.remove(oldest);
				texts.values().forEach(next -> next.remove(oldest));
			}
		}
	}

	/** @return whether changes of the Studio alone, or their undo, lead from a text to the other one */
	public static boolean madeByStudio(Project project, String from, String to) {
		synchronized (changes) {
			var texts = changes.get(new File(project.getDirFile(), MODEL).getAbsolutePath());
			if (texts == null || !texts.containsKey(from)) {
				return from.equals(to);
			}
			var seen = new HashSet<String>(Set.of(from));
			var next = new ArrayDeque<String>(seen);
			while (!next.isEmpty()) {
				var text = next.poll();
				if (text.equals(to)) {
					return true;
				}
				for (var other : texts.getOrDefault(text, Set.of())) {
					if (seen.add(other)) {
						next.add(other);
					}
				}
			}
			return false;
		}
	}

	/**
	 * Gives the entity model the text of another state of the undo history, checked as any change of the model: the
	 * one the database can no longer follow is refused with its reason, and nothing is undone.
	 */
	public static void restore(Project project, FlowEngineBridge bridge, String from, String to) throws EngineException {
		if (from.equals(to) || !madeByStudio(project, from, to)) {
			return;
		}
		try {
			var response = bridge.applyMutation(project.getFlowEngine(), new JSONObject().put("op", "restoreText")
					.put("path", "entities").put("value", to).put("expected", from), false);
			if (!response.optBoolean("ok", false)) {
				var error = response.optJSONObject("error");
				throw new EngineException("The change of the data model cannot be undone or redone: "
						+ (error == null ? "unknown error" : error.optString("message")));
			}
		} catch (org.codehaus.jettison.json.JSONException e) {
			throw new EngineException("Unable to restore the entity model.", e);
		}
	}
}
