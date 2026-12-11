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

package com.twinsoft.convertigo.eclipse;

import java.beans.BeanInfo;
import java.io.File;
import java.util.Locale;
import java.util.Set;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.swt.graphics.Image;
import org.eclipse.ui.IMemento;
import org.eclipse.ui.navigator.ICommonContentExtensionSite;
import org.eclipse.ui.navigator.ICommonLabelProvider;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.util.CachedIntrospector;

/**
 * Draws the projects, the folders and the common files of the Project Explorer of Eclipse
 * with the flat icons of the Studio, like the files of the web Studio. It only gives the images:
 * the texts and the decorations (Git, problems) stay those of Eclipse.
 */
public class ProjectExplorerIcons extends LabelProvider implements ICommonLabelProvider {

	private static final Set<String> code = Set.of("js", "mjs", "cjs", "ts", "tsx", "jsx", "java", "json", "html", "htm",
			"css", "scss", "less", "xml", "xsd", "xsl", "xslt", "wsdl", "svelte", "vue", "py", "sh", "bat", "cmd", "sql",
			"yaml", "yml", "properties", "gradle");
	private static final Set<String> images = Set.of("png", "jpg", "jpeg", "gif", "svg", "webp", "ico", "bmp", "icns");
	private static final Set<String> archives = Set.of("zip", "jar", "car", "war", "gz", "tgz", "tar", "7z");

	@Override
	public Image getImage(Object element) {
		try {
			var plugin = ConvertigoPlugin.getDefault();
			if (element instanceof IFolder) {
				return plugin.getStudioIcon("icons/tree/folder.svg");
			}
			if (element instanceof IFile file) {
				var extension = file.getFileExtension() == null ? "" : file.getFileExtension().toLowerCase(Locale.ROOT);
				var name = code.contains(extension) ? "file_code" : images.contains(extension) ? "file_image"
						: archives.contains(extension) ? "file_archive" : "file";
				return plugin.getStudioIcon("icons/tree/" + name + ".svg");
			}
			if (element instanceof IProject project) {
				if (isConvertigoProject(project)) {
					return project.isOpen() ? plugin.getBeanIcon(CachedIntrospector.getBeanInfo(Project.class), BeanInfo.ICON_COLOR_16x16)
							: plugin.getStudioIcon("icons/tree/project_closed.svg");
				}
				// another Eclipse project: the folder of the Studio, open or closed like the project
				return plugin.getStudioIcon(project.isOpen() ? "icons/tree/folder_neutral.svg" : "icons/tree/folder.svg");
			}
		} catch (Exception e) {
			ConvertigoPlugin.logWarning(e, "Cannot draw the icon of " + element + " in the Project Explorer");
		}
		// the icon of Eclipse
		return null;
	}

	private static boolean isConvertigoProject(IProject project) {
		if (project.isOpen()) {
			return project.getFile("c8oProject.yaml").exists();
		}
		IPath location = project.getLocation();
		return location != null && new File(location.toFile(), "c8oProject.yaml").isFile();
	}

	/** The text of Eclipse */
	@Override
	public String getText(Object element) {
		return null;
	}

	@Override
	public String getDescription(Object element) {
		return null;
	}

	@Override
	public void init(ICommonContentExtensionSite config) {
	}

	@Override
	public void restoreState(IMemento memento) {
	}

	@Override
	public void saveState(IMemento memento) {
	}

	/** The content of the Project Explorer stays that of Eclipse: this extension only gives icons. */
	public static class NoContent implements ITreeContentProvider {
		private static final Object[] none = new Object[0];

		@Override
		public Object[] getElements(Object inputElement) {
			return none;
		}

		@Override
		public Object[] getChildren(Object parentElement) {
			return none;
		}

		@Override
		public Object getParent(Object element) {
			return null;
		}

		@Override
		public boolean hasChildren(Object element) {
			return false;
		}
	}
}
