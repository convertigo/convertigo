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
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;

/**
 * The Flow sources of a project changed and not saved: the working copies of its files, as the frontend
 * sources, its Engine source and the sources of its Flows. They live beside the objects of the project,
 * not in their XML: a state of the project that must come back whole, as a state of the undo history of
 * the web Studio, takes them with its XML and gives them back once its XML is restored.
 */
public final class FlowWorkingCopies {
	private static final String FILE = "file:";
	private static final String REMOVED_FILE = "removed-file:";
	private static final String ENGINE = "engine";
	private static final String FLOW = "flow:";

	private FlowWorkingCopies() {
	}

	/** Checks the working copies that a direct write to this file would bypass. */
	public static boolean hasWorkingCopy(Project project, File file) throws EngineException, IOException {
		var path = file.getCanonicalFile();
		var engine = project.getFlowEngine();
		var engineSource = engine != null && engine.isEngineSourceDirty() ? engine.getEngineSourceFile() : null;
		if (engine != null && (engine.isSourceDirty(path.getPath())
				|| engineSource != null && path.equals(engineSource.getCanonicalFile()))) {
			return true;
		}
		for (var sequence : project.getSequencesList()) {
			if (sequence instanceof Flow flow && flow.isFlowSourceDirty()) {
				var source = flow.getFlowSourceFile();
				if (source != null && path.equals(source.getCanonicalFile())) {
					return true;
				}
			}
		}
		return false;
	}

	/** The effective file view, including the sources still carried by their owner beans. */
	public static FlowEngine.SourceChanges sourceChanges(FlowEngine owner) throws EngineException {
		var writes = new LinkedHashMap<String, String>();
		var removals = new TreeSet<String>();
		var project = owner == null ? null : owner.getProject();
		if (owner != null) {
			var changes = owner.getSourceChanges();
			writes.putAll(changes.writes()); removals.addAll(changes.removals());
			if (project != null && owner.isEngineSourceDirty()) addSource(writes, removals, owner.getEngineSourceFile(), owner.getEngineSource());
		}
		if (project != null) {
			removals.removeAll(flowSourcePaths(project));
			for (var sequence : project.getSequencesList()) {
				if (sequence instanceof Flow flow && flow.isFlowSourceDirty()) {
					addSource(writes, removals, flow.getFlowSourceFile(), flow.getFlowSource());
				}
			}
		}
		return new FlowEngine.SourceChanges(Map.copyOf(writes), Set.copyOf(removals));
	}

	/** Gives new texts to sources of a project: a Flow keeps its own working copy, the Flow engine those of the other files. */
	public static void apply(FlowEngine owner, Map<String, String> writes, java.util.Collection<String> removals) throws EngineException {
		var files = new LinkedHashMap<>(writes);
		var flows = new LinkedHashMap<Flow, String>();
		var project = owner.getProject();
		if (project != null) {
			for (var sequence : project.getSequencesList()) {
				if (sequence instanceof Flow flow) {
					try {
						var source = files.remove(flow.getFlowSourceFile().getCanonicalPath());
						if (source != null) flows.put(flow, source);
					} catch (java.io.IOException e) { throw new EngineException("Unable to resolve a Flow source.", e); }
				}
			}
		}
		if (!files.isEmpty() || !removals.isEmpty()) owner.applySourceChanges(files, removals);
		flows.forEach(Flow::setFlowSource);
	}

	/** @return the files the Flows of a project write themselves */
	static Set<String> flowSourcePaths(Project project) throws EngineException {
		var paths = new TreeSet<String>();
		if (project != null) {
			for (var sequence : project.getSequencesList()) {
				var file = sequence instanceof Flow flow ? flow.getFlowSourceFile() : null;
				try {
					if (file != null) paths.add(file.getCanonicalPath());
				} catch (java.io.IOException e) { throw new EngineException("Unable to resolve a Flow source.", e); }
			}
		}
		return paths;
	}

	private static void addSource(Map<String, String> writes, Set<String> removals, File file, String source)
			throws EngineException {
		try {
			String path = file.getCanonicalPath();
			if (removals.contains(path) || writes.containsKey(path) && !Objects.equals(writes.get(path), source)) {
				throw new EngineException("Conflicting Flow working copies for source \"" + path + "\".");
			}
			writes.put(path, source);
		} catch (java.io.IOException e) { throw new EngineException("Unable to resolve a Flow working copy.", e); }
	}

	/**
	 * @return the working copies of the project, by kind and name (a file by its path in the project,
	 *         a removed one with its text at that time),
	 *         sorted, so that two states compare; those it had when it was unloaded, if it is
	 */
	public static Map<String, String> of(Project project) throws EngineException {
		var copies = new TreeMap<String, String>();
		var flowEngine = project.getFlowEngine();
		if (flowEngine != null) {
			var root = rootPath(project);
			var written = new LinkedHashMap<String, String>();
			var removed = new LinkedHashMap<String, String>();
			flowEngine.collectSources(written, removed);
			for (var entry : written.entrySet()) {
				copies.put(FILE + entry.getKey().substring(root.length() + 1).replace(File.separatorChar, '/'), entry.getValue());
			}
			for (var entry : removed.entrySet()) {
				copies.put(REMOVED_FILE + entry.getKey().substring(root.length() + 1).replace(File.separatorChar, '/'), entry.getValue());
			}
			if (flowEngine.isEngineSourceDirty()) {
				copies.put(ENGINE, flowEngine.getEngineSource());
			}
		}
		for (var sequence : project.getSequencesList()) {
			if (sequence instanceof Flow flow && flow.isFlowSourceDirty()) {
				copies.put(FLOW + flow.getName(), flow.getFlowSource());
			}
		}
		return copies;
	}

	/** @return the texts the saved files of some working copies have now, null for one without a file */
	public static Map<String, String> savedTexts(Project project, Set<String> keys) throws EngineException {
		var texts = new TreeMap<String, String>();
		var flowEngine = project.getFlowEngine();
		try {
			for (var key : keys) {
				if (key.startsWith(FLOW)) {
					for (var sequence : project.getSequencesList()) {
						if (sequence instanceof Flow flow && flow.getName().equals(key.substring(FLOW.length()))) {
							texts.put(key, flow.getSavedFlowSource());
						}
					}
				} else if (!key.equals(ENGINE) || flowEngine != null) {
					var file = key.equals(ENGINE) ? flowEngine.getEngineSourceFile() : file(project, key);
					texts.put(key.startsWith(REMOVED_FILE) ? FILE + key.substring(REMOVED_FILE.length()) : key,
							file != null && file.isFile() ? Files.readString(file.toPath()) : null);
				}
			}
		} catch (IOException e) { throw new EngineException("Unable to read a saved Flow source.", e); }
		return texts;
	}

	/**
	 * @param copies the working copies of a former state of the project
	 * @param saved the saved texts it had of the sources that were changed since
	 * @param known whether a source had a text in the states of the project: a file saved with another one was
	 *  written outside them, and stays as it is
	 * @return the working copies that give this state back over the files as they are now saved
	 */
	public static Map<String, String> unsaved(Project project, Map<String, String> copies, Map<String, String> saved,
			java.util.function.BiPredicate<String, String> known) throws EngineException {
		var kept = texts(copies);
		var texts = new TreeMap<>(saved);
		texts.putAll(kept);
		var now = savedTexts(project, texts.keySet());
		var current = texts(of(project));
		var unsaved = new TreeMap<String, String>();
		texts.forEach((key, text) -> {
			if (Objects.equals(text, now.get(key)) || !known.test(key, now.get(key))
					&& !(kept.containsKey(key) && current.containsKey(key))) {
				return;
			}
			if (text != null) {
				unsaved.put(key, text);
			} else if (key.startsWith(FILE)) {
				unsaved.put(REMOVED_FILE + key.substring(FILE.length()), now.get(key));
			}
		});
		return ofFlows(project, unsaved);
	}

	/** @return the texts some working copies give to their sources, null for a removed file */
	public static Map<String, String> texts(Map<String, String> copies) {
		var texts = new TreeMap<String, String>();
		copies.forEach((key, text) -> {
			var removed = key.startsWith(REMOVED_FILE);
			texts.put(removed ? FILE + key.substring(REMOVED_FILE.length()) : key, removed ? null : text);
		});
		return texts;
	}

	/** A Flow of the project, as one that was deleted, takes back the source of its file itself. */
	private static Map<String, String> ofFlows(Project project, Map<String, String> copies) throws EngineException {
		var result = new TreeMap<>(copies);
		for (var sequence : project.getSequencesList()) {
			var source = sequence instanceof Flow flow ? flow.getFlowSourceFile() : null;
			if (source != null) {
				var path = project.getDirFile().toPath().relativize(source.toPath()).toString().replace(File.separatorChar, '/');
				var text = result.remove(FILE + path);
				if (text != null) {
					result.putIfAbsent(FLOW + sequence.getName(), text);
				}
			}
		}
		return result;
	}

	/** Writes in a folder the texts of the working copies of a project about to be lost, by kind as a Flow can have the name of a file. */
	public static void write(Map<String, String> copies, File folder) throws IOException {
		for (var copy : copies.entrySet()) {
			if (!copy.getKey().startsWith(REMOVED_FILE)) {
				var file = folder.toPath().resolve(copy.getKey().replaceFirst(":", "/"));
				Files.createDirectories(file.getParent());
				Files.writeString(file, copy.getValue());
			}
		}
	}

	/**
	 * Gives back to a project loaded again, whose working copies were dropped with its previous objects,
	 * those of one of its states; the development viewer follows each frontend source that changes.
	 * @param previous the working copies of the project before it was loaded again
	 */
	public static void restore(Project project, Map<String, String> state, Map<String, String> previous)
			throws EngineException {
		var copies = ofFlows(project, state);
		var flowEngine = project.getFlowEngine();
		var files = new LinkedHashMap<String, String>();
		var removals = new TreeMap<String, String>();
		for (var entry : copies.entrySet()) {
			var key = entry.getKey();
			if (key.startsWith(FILE)) {
				files.put(file(project, key).getPath(), entry.getValue());
			} else if (key.startsWith(REMOVED_FILE)) {
				removals.put(file(project, key).getPath(), entry.getValue());
			} else if (key.equals(ENGINE) && flowEngine != null) {
				// the saved source is read first: a copy equal to it is not a change
				flowEngine.getEngineSource();
				flowEngine.setEngineSource(entry.getValue());
			} else if (key.startsWith(FLOW)) {
				var name = key.substring(FLOW.length());
				for (var sequence : project.getSequencesList()) {
					if (sequence instanceof Flow flow && flow.getName().equals(name)) {
						flow.setFlowSource(entry.getValue());
					}
				}
			}
		}
		if (flowEngine == null) {
			return;
		}
		if (!files.isEmpty() || !removals.isEmpty()) {
			flowEngine.restoreSourceChanges(files, removals);
		}
		var changed = new TreeSet<>(FlowEngine.takeDiscardedSourcePaths(project));
		for (var map : List.of(copies, previous)) {
			for (var key : map.keySet()) {
				if ((key.startsWith(FILE) || key.startsWith(REMOVED_FILE))
						&& !Objects.equals(copies.get(key), previous.get(key))) {
					changed.add(file(project, key).getPath());
				}
			}
		}
		FlowStudioSupport.afterSourceMutations(flowEngine, changed);
	}

	/**
	 * Brings the working copies of a project, not loaded again, to those of one of its states whose XML is
	 * the one of the project: the objects and their caches stay, only the sources that differ change, and the
	 * development viewer follows each frontend source that changes, as after a change of the web Studio.
	 */
	public static void replace(Project project, Map<String, String> copies) throws EngineException {
		var current = of(project);
		var flowEngine = project.getFlowEngine();
		var files = new LinkedHashMap<String, String>();
		var removals = new TreeMap<String, String>();
		var changed = new TreeSet<String>();
		if (flowEngine != null) {
			var keys = new TreeSet<String>(current.keySet());
			keys.addAll(copies.keySet());
			for (var key : keys) {
				if ((!key.startsWith(FILE) && !key.startsWith(REMOVED_FILE)) || Objects.equals(current.get(key), copies.get(key))) {
					continue;
				}
				var path = file(project, key).getPath();
				changed.add(path);
				// back to the saved file first, so that a write and a removal of one path never conflict
				flowEngine.discardSource(path);
				if (key.startsWith(FILE) && copies.containsKey(key)) {
					files.put(path, copies.get(key));
				} else if (key.startsWith(REMOVED_FILE) && copies.containsKey(key)) {
					removals.put(path, copies.get(key));
				}
			}
			if (!files.isEmpty() || !removals.isEmpty()) {
				flowEngine.restoreSourceChanges(files, removals);
			}
			if (!Objects.equals(current.get(ENGINE), copies.get(ENGINE))) {
				flowEngine.discardEngineSource();
				if (copies.containsKey(ENGINE)) {
					// the saved source is read first: a copy equal to it is not a change
					flowEngine.getEngineSource();
					flowEngine.setEngineSource(copies.get(ENGINE));
				}
			}
		}
		for (var sequence : project.getSequencesList()) {
			if (sequence instanceof Flow flow) {
				var key = FLOW + flow.getName();
				if (copies.containsKey(key)) {
					flow.setFlowSource(copies.get(key));
				} else {
					flow.discardFlowSource();
				}
			}
		}
		if (flowEngine != null && !changed.isEmpty()) {
			FlowStudioSupport.afterSourceMutations(flowEngine, changed);
		}
	}

	/** Called only after a saved project has finished loading, not before history restores its sources. */
	public static void projectLoaded(Project project) {
		var paths = FlowEngine.takeDiscardedSourcePaths(project);
		if (!paths.isEmpty()) {
			FlowStudioSupport.afterSourceMutations(project.getFlowEngine(), paths);
		}
	}

	private static File file(Project project, String key) {
		return new File(project.getDirFile(), key.substring(key.startsWith(REMOVED_FILE) ? REMOVED_FILE.length() : FILE.length()));
	}

	private static String rootPath(Project project) {
		try {
			return project.getDirFile().getCanonicalPath();
		} catch (Exception e) {
			return project.getDirFile().getAbsolutePath();
		}
	}
}
