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

import java.beans.IntrospectionException;
import java.io.File;
import java.io.FileWriter;
import java.io.FilenameFilter;
import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.apache.commons.lang3.StringUtils;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import com.twinsoft.convertigo.beans.BeansDefaultValues;
import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.TestCase;
import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.ProjectLibraries;
import com.twinsoft.convertigo.engine.enums.ArchiveExportOption;
import com.twinsoft.convertigo.engine.helpers.WalkHelper;

public class CarUtils {

	public static File makeArchive(String projectName, Set<ArchiveExportOption> archiveExportOptions) throws EngineException {
		Project project = Engine.theApp.databaseObjectsManager.getProjectByName(projectName);
		return makeArchive(project, archiveExportOptions);
	}

	public static File makeArchive(Project project, Set<ArchiveExportOption> archiveExportOptions) throws EngineException {
		return makeArchive(Engine.PROJECTS_PATH, project, archiveExportOptions);
	}

	public static File makeArchive(String dir, Project project) throws EngineException {
		return makeArchive(new File(dir, project.getName() + ".car"), project, ArchiveExportOption.all);
	}

	public static File makeArchive(String dir, Project project, Set<ArchiveExportOption> archiveExportOptions) throws EngineException {
		return makeArchive(new File(dir, project.getName() + ".car"), project, archiveExportOptions);
	}

	public static synchronized File makeArchive(File file, Project project, Set<ArchiveExportOption> archiveExportOptions) throws EngineException {
		Set<File> undeployedFiles = getUndeployedFiles(project.getName());
		String projectName = project.getName();
		String dirPath = project.getDirPath();
		File projectDir = new File(dirPath);
		File skipTestCase = null;
		try {
			if (!archiveExportOptions.contains(ArchiveExportOption.includeTestCase)) {
				skipTestCase = new File(projectDir, "_private/noTestCase/c8oProject.yaml");
				CarUtils.exportProject(project, skipTestCase.getAbsolutePath(), false);
			}
			for (ArchiveExportOption opt: ArchiveExportOption.values()) {
				if (!archiveExportOptions.contains(opt)) {
					for (File dir: opt.dirs(projectDir)) {
						undeployedFiles.add(dir);
					}
				}
			}
			// the classes compiled from libs/src are those of the current libraries, never a former build folder
			undeployedFiles.add(new File(projectDir, "libs/build"));
			FileUtils.deleteQuietly(file);
			File f = ZipUtils.makeZip(file.getAbsolutePath(), dirPath, projectName, undeployedFiles);
			addCompiledSources(f, project);
			addDeclaredJars(f, project);
			
			if (skipTestCase != null) {
				Map<String, String> zip_properties = new HashMap<>();
				zip_properties.put("create", "false");
				zip_properties.put("encoding", "UTF-8");
				URI zip_disk = URI.create("jar:" + f.toURI());
				try (FileSystem zipfs = FileSystems.newFileSystem(zip_disk, zip_properties)) {
					Path addNewFile = skipTestCase.getParentFile().toPath();
					// missing when the project has nothing but its YAML files, which the archive does not have yet
					Files.createDirectories(zipfs.getPath(projectName));
					try (var walk = Files.walk(addNewFile)) {
						walk.forEach(p -> {
							try {
								String relat = addNewFile.relativize(p).toString();
								if (!relat.isEmpty()) {
									Files.copy(p, zipfs.getPath(projectName, relat));
								}
							} catch (IOException e) {
								Engine.logEngine.debug("(CarUtils) failed to copy project without TestCase: " + e);
							}
						});
					}
				}
			}
			return f;
		} catch(Exception e) {
			throw new EngineException("Unable to make the archive file for the project \"" + projectName + "\".", e);
		} finally {
			if (skipTestCase != null) {
				FileUtils.deleteQuietly(skipTestCase.getParentFile());
			}
		}
	}

	/**
	 * Adds the classes compiled from the libs/src folder of the project to the archive, in libs/build with the fingerprint
	 * of their sources: a server that does not build uses them.
	 */
	private static void addCompiledSources(File archive, Project project) throws IOException {
		if (!new File(project.getDirPath(), "libs/src").isDirectory()) {
			return;
		}
		var compiled = ProjectLibraries.compiledSources(project);
		if (compiled == null) {
			Engine.logEngine.warn("(CarUtils) the archive of the project " + project.getName() + " has no classes of libs/src,"
					+ " which did not compile: a server that does not build will use the project without them");
			return;
		}
		Map<String, String> zip_properties = new HashMap<>();
		zip_properties.put("create", "false");
		zip_properties.put("encoding", "UTF-8");
		try (FileSystem zipfs = FileSystems.newFileSystem(URI.create("jar:" + archive.toURI()), zip_properties)) {
			Path build = zipfs.getPath(project.getName(), "libs", "build");
			Path classes = compiled[0].toPath();
			try (var files = Files.walk(classes)) {
				for (Path p : (Iterable<Path>) files::iterator) {
					Path target = build.resolve("classes");
					String relative = classes.relativize(p).toString().replace(File.separatorChar, '/');
					if (!relative.isEmpty()) {
						target = target.resolve(relative);
					}
					if (Files.isDirectory(p)) {
						Files.createDirectories(target);
					} else {
						Files.copy(p, target);
					}
				}
			}
			Files.writeString(build.resolve("src.sha256"), ProjectLibraries.sourcesFingerprint(compiled[1]));
		}
	}

	/**
	 * Adds the jars the libs/jars.yaml of the project declares, as its current libraries resolved them, to the archive in
	 * libs/build/lib: a server that does not download uses them.
	 */
	private static void addDeclaredJars(File archive, Project project) throws IOException {
		var jars = ProjectLibraries.declaredJars(project);
		if (jars.isEmpty()) {
			return;
		}
		Map<String, String> zip_properties = new HashMap<>();
		zip_properties.put("create", "false");
		zip_properties.put("encoding", "UTF-8");
		try (FileSystem zipfs = FileSystems.newFileSystem(URI.create("jar:" + archive.toURI()), zip_properties)) {
			Path lib = zipfs.getPath(project.getName(), "libs", "build", "lib");
			Files.createDirectories(lib);
			for (var jar : jars) {
				Files.copy(jar.toPath(), lib.resolve(jar.getName()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
		}
	}

	private static Set<File> getUndeployedFiles(String projectName){
		final Set<File> undeployedFiles = new HashSet<File>();
		
		File projectDir = new File(Engine.projectDir(projectName));
		
		// Private - Data directories
		File privateDir = new File(projectDir, "_private");
		undeployedFiles.add(privateDir);
		File dataDir = new File(projectDir, "_data");
		undeployedFiles.add(dataDir);
		File carFile = new File(projectDir, projectName + ".car");
		undeployedFiles.add(carFile);
		File buildDir = new File(projectDir, "build");
		undeployedFiles.add(buildDir);

		// UrlMapper - JsonSchema directories
		File oas2Dir = new File(projectDir, "oas2");
		undeployedFiles.add(oas2Dir);
		File oas3Dir = new File(projectDir, "oas3");
		undeployedFiles.add(oas3Dir);
		
		new FileWalker(){

			@Override
			public void walk(File file) {
				String filename = file.getName(); 
				// Eclipse metadata belongs to the local workspace, including nested projects.
				if (filename.equals(".project") || filename.equals(".settings") || filename.equals(".svn") || filename.equals(".git") || filename.equals(".gradle") || filename.equals("CVS") || filename.equals("node_modules")) {
					undeployedFiles.add(file);
				} else {
					super.walk(file);
				}
			}
			
		}.walk(projectDir);
		
		return undeployedFiles;
	}

	/** The YAML format a write of the files of a project gives them. */
	public enum ExportFormat {
		/** the format the project was read with: its migration as it loads, which is not a save */
		KEPT,
		/**
		 * standard YAML for a project read in it or whose beans require engine {@value YamlConverter#STANDARD_MIN_VERSION}
		 * or later, else the format the project was read with ({@link YamlConverter#savedFormat}): a save or an export
		 */
		SAVED,
		/** standard YAML: the explicit conversion */
		STANDARD
	}

	/** A bounded diagnostic without serialized property values or a stack trace. */
	public static String exportErrorMessage(Throwable error) {
		Throwable root = org.apache.commons.lang3.exception.ExceptionUtils.getRootCause(error);
		root = root == null ? error : root;
		String message = root.getClass().getSimpleName();
		if (root instanceof java.nio.file.FileSystemException || root instanceof java.io.FileNotFoundException) {
			message += ": " + root.getMessage();
		}
		return org.apache.commons.lang3.StringUtils.abbreviate(message, 1024);
	}

	/** Saves or exports a project; it switches to standard YAML once its beans require engine 8.5.0. */
	public static void exportProject(Project project, String fileName) throws EngineException {
		exportProject(project, fileName, ExportFormat.SAVED);
	}

	/**
	 * @param format the format of the files written; the project takes it when they are its own files, only once they
	 *        are written: a failed write leaves its format and minimum version as they were
	 */
	public static void exportProject(Project project, String fileName, ExportFormat format) throws EngineException {
		exportProject(project, fileName, true, format);
	}

	private static void exportProject(Project project, String fileName, boolean includeTestCases) throws EngineException {
		exportProject(project, fileName, includeTestCases, ExportFormat.SAVED);
	}

	private static void exportProject(Project project, String fileName, boolean includeTestCases, ExportFormat format) throws EngineException {
		boolean projectSave = new File(fileName).getParentFile().equals(project.getDirFile());
		// its own files, whatever the path names them: the project takes the format written, an export elsewhere not
		boolean projectFiles = projectSave || isProjectDirectory(project, new File(fileName).getParentFile());
		com.twinsoft.convertigo.engine.tags.TagManager.ProjectWriter writer = () -> {
			persistFlowSources(project);
			Document document = exportProject(project, includeTestCases, false);
			if (format == ExportFormat.STANDARD) {
				YamlConverter.setFormat(document, YamlConverter.Format.STANDARD);
			}
			try {
				exportYAMLProject(project, fileName, document, format != ExportFormat.KEPT);
				// the sources written: their format is the project's, even if a later sidecar save fails
				if (projectFiles) {
					project.setYamlFormat(YamlConverter.getFormat(document));
				}
			} catch (Exception e) {
				// the format the write chose: a standard write restores the previous files, without an XML fallback
				if (YamlConverter.getFormat(document) == YamlConverter.Format.STANDARD) {
					throw new EngineException("Unable to save the standard YAML project", e);
				}
				var xmlFilename = project.getName() + ".xml";
				Engine.theApp.showErrorMessage("Failed to fully export the project as YAML to '" + fileName + "'.\nExporting in the XML '" + xmlFilename + "' instead.\nXML can be imported after fixing errors below.\n" + e.getMessage());
				Engine.logEngine.error("(CarUtils) Failed to fully export the project as YAML to '" + fileName + "', exporting in the XML '" + xmlFilename + "' instead. XML can be imported after fixing errors below.", e);
				exportXMLProject(new File(new File(fileName).getParentFile(), xmlFilename).getAbsolutePath(), document);
				throw new EngineException("YAML save failed; recovery XML written to " + xmlFilename, e);
			}
		};
		if (projectSave) {
			com.twinsoft.convertigo.engine.tags.TagManager.get().save(project,
					project.getDirFile().toPath().resolve("_c8oProject/tags.json"), writer);
			try {
				new WalkHelper() {
					@Override protected void walk(DatabaseObject dbo) throws Exception {
						super.walk(dbo);
						dbo.hasChanged = false;
						dbo.bNew = false;
					}
				}.init(project);
			} catch (Exception e) {
				project.hasChanged = true;
				throw new EngineException("Unable to finish project save", e);
			}
		} else {
			try { writer.write(); }
			catch (Exception e) { throw new EngineException("Unable to export project", e); }
		}
	}

	private static boolean isProjectDirectory(Project project, File directory) {
		try {
			return directory != null && directory.getCanonicalFile().equals(project.getDirFile().getCanonicalFile());
		} catch (IOException e) {
			return false;
		}
	}

	/**
	 * Explicit opt-in; a failed save must not silently switch the in-memory format. Engine callers convert through
	 * DatabaseObjectsManager.convertProjectToStandardYaml, which tells the rest of the engine as a save does.
	 */
	public static void convertToStandardYaml(Project project) throws EngineException {
		convertToStandardYaml(project, new File(project.getDirFile(), "c8oProject.yaml").getAbsolutePath());
	}

	/** @param fileName the project file, as {@link #exportProject(Project, String)} saves it */
	public static void convertToStandardYaml(Project project, String fileName) throws EngineException {
		exportProject(project, fileName, ExportFormat.STANDARD);
	}

	private static void persistFlowSources(Project project) throws EngineException {
		if (project.getFlowEngine() != null) {
			project.getFlowEngine().checkRemovedSources();
		}
		for (var sequence : project.getSequencesList()) {
			if (sequence instanceof Flow flow) {
				flow.saveFlowSourceFile();
			}
		}
		var flowEngine = project.getFlowEngine();
		if (flowEngine != null) {
			flowEngine.saveSources();
		}
	}
	
	/**
	 * @param savedFormat whether the format follows the rule of a save ({@link YamlConverter#savedFormat}) instead of
	 *        staying the document's; the format chosen is set on the document before the files are written
	 */
	private static void exportYAMLProject(Project project, String fileName, Document document, boolean savedFormat) throws Exception {
		Document shrink = BeansDefaultValues.shrinkProject(document);
		NodeList nl = shrink.getDocumentElement().getElementsByTagName("bean");
		String minVersion = ((Element) nl.item(0)).getTextContent();
		if (savedFormat) {
			// the minimum the beans require: the standard floor of 8.5.0 changes nothing once they require it
			var format = YamlConverter.savedFormat(YamlConverter.getFormat(shrink), minVersion);
			YamlConverter.setFormat(shrink, format);
			YamlConverter.setFormat(document, format);
		}
		File projectDir = new File(fileName).getParentFile();
		YamlConverter.writeYaml(shrink, new File(projectDir, "c8oProject.yaml"), new File(projectDir, "_c8oProject"));
		project.setMinVersion(minVersion);
		if (fileName.endsWith(".xml")) {
			new File(fileName).delete();
		}
	}
	
	private static void exportXMLProject(String fileName, Document document) throws EngineException {
		try {
			Transformer transformer = TransformerFactory.newInstance().newTransformer();
			
			File file = new File(fileName);
			if (!file.exists()) {
				file.getParentFile().mkdirs();
			}
			
			boolean isCR = FileUtils.isCRLF();
			
			Writer writer = isCR ? new StringWriter() : new FileWriter(fileName, StandardCharsets.UTF_8);
			transformer.transform(new DOMSource(document), new StreamResult(writer));
			
			if (isCR) {
				String content = FileUtils.CrlfToLf(writer.toString());
				writer = new FileWriter(fileName, StandardCharsets.UTF_8);
				writer.write(content);
			}
			
			writer.close();
		} catch (Exception e) {
			throw new EngineException("(CarUtils) exportProject failed", e);
		}
	}
	
	/**
	 * @return the XML of the project as it is loaded, with its test cases, without writing its files: a state
	 *         the Studio undoes to or compares; its objects stay changed, not saved
	 */
	public static Document exportProjectDocument(Project project) throws EngineException {
		return exportProject(project, true, false);
	}

	private static Document exportProject(Project project, final boolean includeTestCases) 
			throws EngineException {
		return exportProject(project, includeTestCases, true);
	}

	/**
	 * @param saved whether the export saves the project, its objects being no longer changed
	 */
	private static Document exportProject(Project project, final boolean includeTestCases, final boolean saved)
			throws EngineException {
		try {
			final Document document = XMLUtils.getDefaultDocumentBuilder().newDocument();
			YamlConverter.setFormat(document, project.getYamlFormat());
			//            ProcessingInstruction pi = document.createProcessingInstruction("xml", "version=\"1.0\" encoding=\"UTF-8\"");
			//            document.appendChild(pi);
			final Element rootElement = document.createElement("convertigo");
			
			rootElement.setAttribute("version", com.twinsoft.convertigo.engine.Version.fullProductVersion);
			rootElement.setAttribute("engine", com.twinsoft.convertigo.engine.Version.version);
			rootElement.setAttribute("beans", com.twinsoft.convertigo.beans.Version.version);
			String studioVersion = "";
			try {
				Class<?> c = Class.forName("com.twinsoft.convertigo.eclipse.Version");
				studioVersion = (String)c.getDeclaredField("version").get(null);
			} catch (Exception e) {
			} catch (Throwable th) {
			}
			
			rootElement.setAttribute("studio", studioVersion);
			document.appendChild(rootElement);
			
			new WalkHelper() {
				protected Element parentElement = rootElement;
				
				@Override
				protected void walk(DatabaseObject databaseObject) throws Exception {
					Element parentElement = this.parentElement;
					
					Element element = parentElement;
					// the object is held by a serialization with options, as the properties the web Studio shows:
					// the export waits for it instead of taking its options
					synchronized (databaseObject) {
						element = databaseObject.toXml(document);
					}
					String name = " : " + databaseObject.getName();
					try {
						name = CachedIntrospector.getBeanInfo(databaseObject.getClass()).getBeanDescriptor().getDisplayName() + name;
					} catch (IntrospectionException e) {
						name = databaseObject.getClass().getSimpleName() + name;
					}
					Integer depth = (Integer) document.getUserData("depth");
					if (depth == null) {
						depth = 0;
					}
					
					String openpad = StringUtils.repeat("   ", depth);
					String closepad = StringUtils.repeat("   ", depth);
					parentElement.appendChild(document.createTextNode("\n"));
					parentElement.appendChild(document.createComment(StringUtils.rightPad(openpad + "<" + name + ">", 150)));
					
					if (databaseObject instanceof TestCase) {
						if (includeTestCases) {
							parentElement.appendChild(element);
						}
					} else {
						parentElement.appendChild(element);
					}
					
					document.setUserData("depth", depth + 1, null);
					
					this.parentElement = element;
					super.walk(databaseObject);
					
					element.appendChild(document.createTextNode("\n"));
					element.appendChild(document.createComment(StringUtils.rightPad(closepad + "</" + name + ">", 150)));
					document.setUserData("depth", depth, null);
					
					if (saved) {
						databaseObject.hasChanged = false;
						databaseObject.bNew = false;
					}
					
					this.parentElement = parentElement;
				}				
				
			}.init(project);
			
			return document;
		} catch(Exception e) {
			throw new EngineException("Unable to export the project \"" + project.getName() + "\".", e);
		}
	}
	
	/*
	 * Returns an ArrayList of abstract pathnames denoting the files and directories
	 * in the directory denoted by this abstract pathname
	 * that satisfy the specified suffix
	 */
	static ArrayList<File> deepListFiles(String sDir, String suffix) {
		final String _suffix = suffix;
		File[] all, files;
		File f, dir;
		
		dir = new File(sDir);
		
		all = dir.listFiles();
		
		files = dir.listFiles(new FilenameFilter() {
			public boolean accept(File dir, String name) {
				File file = new File(dir, name);
				return (file.getName().endsWith(_suffix));
			}
		});
		
		ArrayList<File> list = null, deep = null;
		if (files != null) {
			list = new ArrayList<File>(Arrays.asList(files));
		}
		
		if ((list != null) && (all != null)) {
			for (int i=0; i<all.length; i++) {
				f = all[i];
				if (f.isDirectory() && !list.contains(f)) {
					deep = deepListFiles(f.getAbsolutePath(), suffix);
					if (deep != null) {
						list.addAll(deep);
					}
				}
			}
		}
		
		return list;
	}
}
