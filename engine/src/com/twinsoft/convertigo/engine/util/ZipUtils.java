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

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.FilenameFilter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import org.apache.commons.io.IOUtils;

import com.twinsoft.convertigo.engine.Engine;

public class ZipUtils {
	private static final Pattern reProjectFromCAR = Pattern.compile("(.*?)/(?:\\1\\.xml|c8oProject\\.yaml)");
	
	public static File makeZip(String archiveFileName, String sDir, String sRelativeDir) throws Exception {
		return makeZip(archiveFileName, sDir, sRelativeDir, null);
	}
    
	public static File makeZip(String archiveFileName, String sDir, String sRelativeDir, Set<File> excludedFiles) throws Exception {
		File file = new File(archiveFileName);
		try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(file))) {
			ZipOutputStream zos = new ZipOutputStream(bos, Charset.forName("UTF-8"));
			ZipUtils.putEntries(zos, sDir, sRelativeDir, excludedFiles == null ? Collections.<File>emptySet() : excludedFiles);
			// without any entry too: a file of 0 bytes is not an archive
			zos.close();
			return file;
		}
	}
    
	private static int putEntries(ZipOutputStream zos, String sDir, String sRelativeDir, final Set<File> excludedFiles) throws Exception {
		Engine.logEngine.trace("==========================================================");
		Engine.logEngine.trace("sDir=" + sDir);
		Engine.logEngine.trace("sRelativeDir=" + sRelativeDir);
		Engine.logEngine.trace("excludedFiles=" + excludedFiles);
    	
		File dir = new File(sDir);
		String[] files = dir.list(new FilenameFilter() {
			public boolean accept(File dir, String name) {
				File file = new File(dir, name);
				return (!excludedFiles.contains(file));
			}
		});

		Engine.logEngine.trace("files=" + files);

		int nbe = 0;
		for (String file : files) {
			String sDirEntry = sDir + "/" + file;
			String sRelativeDirEntry = sRelativeDir != null ? (sRelativeDir + "/" + file) :  file;

			File f = new File(sDirEntry);
			if (!f.isDirectory()) {
				Engine.logEngine.trace("+ " + sDirEntry);
				InputStream fi = new FileInputStream(f);
				
				try {
					ZipEntry entry = new ZipEntry(sRelativeDirEntry);
					entry.setTime(f.lastModified());
					zos.putNextEntry(entry);
					IOUtils.copy(fi, zos);
					nbe++;
				}
				finally {
					fi.close();
				}
			}
			else {
				nbe += putEntries(zos, sDirEntry, sRelativeDirEntry, excludedFiles);
			}
		}
		return nbe;
	}

	public static void expandZip(String zipFileName, String rootDir) throws FileNotFoundException, IOException {
		expandZip(zipFileName, rootDir, null);
	}

	public static void expandZip(String zipFileName, String rootDir, String prefixDir) throws FileNotFoundException, IOException {
		Engine.logEngine.debug("Expanding the zip file " + zipFileName);

		// Creating the root directory
		File ftmp = new File(rootDir);
		if (!ftmp.exists()) {
			ftmp.mkdirs();
			Engine.logEngine.debug("Root directory created");
		}
		var extractionRoot = realPath(ftmp);
		Set<File> directories = new HashSet<>();
		
		if (prefixDir != null && !prefixDir.endsWith("/")) {
			prefixDir = prefixDir + "/";
		}
		
		ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zipFileName)));
		
		try {
			ZipEntry entry;
			
			while ((entry = zis.getNextEntry()) != null) {
				// Ignoring directories
				if (entry.isDirectory()) {
					
				} else {
					
					String entryName = entry.getName();
					Engine.logEngine.debug("+ Analyzing the entry: " + entryName);
					
					try {
						// Ignore entry if does not belong to the project directory
						if ((prefixDir == null) || entryName.startsWith(prefixDir)) {
							if (prefixDir != null) {
								entryName = entryName.substring(prefixDir.length());
							}
							Engine.logEngine.debug("  The entry is accepted");
							File file = new File(rootDir + "/" + entryName);

							// Reject entries that would be written outside the
							// extraction root.
							var targetPath = realPath(file);
							if (!targetPath.startsWith(extractionRoot)) {
								Engine.logEngine.warn("Skipping ZIP entry outside the target directory: " + entryName);
								continue;
							}

							// Apply project state exclusions to the resolved path, after removing the archive prefix.
							var relativePath = extractionRoot.relativize(targetPath);
							var firstPart = java.text.Normalizer.normalize(relativePath.getName(0).toString(), java.text.Normalizer.Form.NFC)
								.toLowerCase(java.util.Locale.ROOT);
							if (firstPart.equals("_private") || firstPart.equals("_data")) {
								continue;
							}

							// Creating the directory if needed
							ftmp = file.getParentFile();
							if (!directories.contains(ftmp)) {
								if (!ftmp.exists()) {
									ftmp.mkdirs();
									Engine.logEngine.debug("  Directory created");
								}
								if (ftmp.isDirectory()) {
									directories.add(ftmp);
								}
							}

							// Writing the files to the disk
							// Inflater reads can be short; batch writes to shared filesystems.
							BufferedOutputStream fos = new BufferedOutputStream(new FileOutputStream(file), 64 * 1024);
							try {
								IOUtils.copy(zis, fos);
							} finally {
								fos.close();
							}
							file.setLastModified(entry.getTime());
							Engine.logEngine.debug("  File written to: " + rootDir + "/" + entryName);

						}
					} catch(IOException e) {
						Engine.logEngine.error("Unable to expand the ZIP entry \"" + entryName + "\": " + e.getMessage(), e);
					}
				}
			}
		} finally {
			zis.close();
		}
	}
    
    
	/**
	 * Returns the canonical path of a file, with the links of its existing folders followed: on Windows, getCanonicalFile
	 * does not follow them for a file that does not exist yet.
	 */
	private static java.nio.file.Path realPath(File file) throws IOException {
		var path = file.getCanonicalFile().toPath();
		for (var parent = path; parent != null; parent = parent.getParent()) {
			if (java.nio.file.Files.exists(parent)) {
				return parent.toRealPath().resolve(parent.relativize(path));
			}
		}
		return path;
	}

	/**
	 * Returns the name of the project of the archive: the folder of its project descriptor closest to the root, the
	 * descriptors of inner folders being files of that project (a sample shipped by the project for instance).
	 * @param path the archive path
	 * @return the project name
	 * @throws IOException if the archive cannot be read or contains no project descriptor
	 */
	public static String getProjectName(String path) throws IOException {
		Engine.logEngine.trace("PATH: " + path);
		// Only entry names are needed: don't inflate any file.
		try (ZipFile zip = new ZipFile(path)) {
			Matcher matcher = reProjectFromCAR.matcher("");
			String projectName = null;
			int depth = Integer.MAX_VALUE;
			var entries = zip.entries();
			while (entries.hasMoreElements()) {
				if (matcher.reset(entries.nextElement().getName()).matches()) {
					String folder = matcher.group(1);
					int folderDepth = (int) folder.chars().filter(c -> c == '/').count();
					if (folderDepth < depth) {
						projectName = folder;
						depth = folderDepth;
						if (depth == 0) {
							break;
						}
					}
				}
			}
			if (projectName != null) {
				return projectName;
			}
		}
		throw new IOException("No project descriptor found in archive: " + path);
	}

 	/*** Added by julienda - 10/09/2012
 	 * Return the archive name corresponding of the project name
 	 * @param supposedProject: the (supposed) project
 	 * @return the path of the real archive name
 	 * @throws IOException */
 	public static String getArchiveName(String supposedProject) throws IOException {
 		
 		//Get the project directory path
 		String pathProjects = new File (supposedProject).getParent();
 		//Get the supposed project name without ".car"
 		String supposedProjectName = new File (supposedProject).getName();
 		supposedProjectName = supposedProjectName.substring(0, supposedProjectName.length()-4);
 		
 		File projectPath = new File(pathProjects); 	String realArchiveFile =  null;
 		
 		Engine.logEngine.trace("ZipUtils.getArchiveName() - projectPath: "+projectPath);
 				
 		int i = 0;
 		
 		//Create a list with the (path) files of the project directory 
 		String [] listfiles = projectPath.list(); 
 		
 		while((i < listfiles.length)){ 
 			
 			//If the file is an archive
 			if(listfiles[i].endsWith(".car") == true){
 				Engine.logEngine.trace("ZipUtils.getArchiveName() - listfiles["+i+"]: "+listfiles[i]);
 				Engine.logEngine.trace("ZipUtils.getArchiveName() - supposedProjectName: "+supposedProjectName);
 				Engine.logEngine.trace("ZipUtils.getArchiveName() - listfiles PATH: "+new File(projectPath, listfiles[i]));
 				
 				//If the project name is equals to the (supposed) project name
 				if(getProjectName(new File(projectPath, listfiles[i]).getPath()).equals(supposedProjectName)){
 					return new File(projectPath, listfiles[i]).getName();
 				}
 				Engine.logEngine.trace("ZipUtils.getArchiveName() - realArchiveFile: "+realArchiveFile);
 			}
 			i++;
 		}
 		
 		throw new FileNotFoundException("Supposed project "+supposedProject+" not found!");
 	}
}
