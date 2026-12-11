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

import java.util.Map;
import java.util.function.Consumer;

import org.eclipse.core.runtime.FileLocator;
import org.eclipse.core.runtime.Path;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.MApplicationElement;
import org.eclipse.e4.ui.model.application.ui.MUILabel;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.jface.action.ActionContributionItem;
import org.eclipse.jface.action.ToolBarContributionItem;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.swt.graphics.Image;
import org.eclipse.ui.IWorkbenchActionConstants;
import org.eclipse.ui.IWorkbenchPart;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.actions.ActionFactory;
import org.eclipse.ui.internal.WorkbenchWindow;
import org.eclipse.ui.part.WorkbenchPart;

/**
 * Draws the Eclipse views of the Convertigo perspective, Save and Save All with
 * icons in the style of the Studio ones, generated in icons/eclipse.
 */
public class EclipseIcons {
	private static final Map<String, String> viewIcons = Map.of(
			"org.eclipse.ui.navigator.ProjectExplorer", "icons/eclipse/project_explorer.svg",
			"org.eclipse.ui.views.PropertySheet", "icons/eclipse/properties.svg",
			"org.eclipse.ui.console.ConsoleView", "icons/eclipse/console.svg",
			"org.eclipse.egit.ui.RepositoriesView", "icons/eclipse/git_repositories.svg",
			"org.eclipse.egit.ui.StagingView", "icons/eclipse/git_staging.svg");

	private static final Map<String, String> actionIcons = Map.of(
			ActionFactory.SAVE.getId(), "icons/eclipse/save.svg",
			ActionFactory.SAVE_ALL.getId(), "icons/eclipse/save_all.svg");

	private EclipseIcons() {
	}

	/**
	 * Sets the icons of Save and Save All of the window, of its opened views, and of the views
	 * declared in the workbench model, which tabs not opened yet and the Show View menu use.
	 */
	public static void apply(IWorkbenchWindow window) {
		if (window == null) {
			return;
		}
		try {
			var application = window.getWorkbench().getService(MApplication.class);
			var modelService = window.getWorkbench().getService(EModelService.class);
			var prefix = "platform:/plugin/" + ConvertigoPlugin.getDefault().getBundle().getSymbolicName() + "/";
			Consumer<MApplicationElement> update = element -> {
				var icon = viewIcons.get(element.getElementId());
				if (icon != null && element instanceof MUILabel label) {
					label.setIconURI(prefix + icon);
				}
			};
			application.getDescriptors().forEach(update);
			modelService.findElements(application, null, MPart.class, null, EModelService.ANYWHERE).forEach(update);
		} catch (Exception e) {
			ConvertigoPlugin.logDebug("Could not set the icons of the views in the model: " + e);
		}
		try {
			if (window instanceof WorkbenchWindow workbenchWindow
					&& workbenchWindow.getCoolBarManager2().find(IWorkbenchActionConstants.TOOLBAR_FILE) instanceof ToolBarContributionItem toolBar) {
				for (var entry: actionIcons.entrySet()) {
					var url = FileLocator.find(ConvertigoPlugin.getDefault().getBundle(), new Path(entry.getValue()), null);
					if (url != null && toolBar.getToolBarManager().find(entry.getKey()) instanceof ActionContributionItem item) {
						item.getAction().setImageDescriptor(ImageDescriptor.createFromURL(url));
						item.getAction().setDisabledImageDescriptor(null);
					}
				}
			}
		} catch (Exception e) {
			ConvertigoPlugin.logDebug("Could not set the icons of Save and Save All: " + e);
		}
		for (var page: window.getPages()) {
			for (var reference: page.getViewReferences()) {
				apply(reference.getPart(false));
			}
		}
	}

	/**
	 * Sets the icon of an Eclipse view of the Convertigo perspective: the tab of a view
	 * shows its title image, which the view takes from its declaration.
	 */
	public static void apply(IWorkbenchPart part) {
		var icon = part == null ? null : viewIcons.get(part.getSite().getId());
		if (icon == null || !(part instanceof WorkbenchPart)) {
			return;
		}
		try {
			Image image = ConvertigoPlugin.getDefault().getStudioIcon(icon);
			if (image != null && image != part.getTitleImage()) {
				var setTitleImage = WorkbenchPart.class.getDeclaredMethod("setTitleImage", Image.class);
				setTitleImage.setAccessible(true);
				setTitleImage.invoke(part, image);
			}
		} catch (Exception e) {
			ConvertigoPlugin.logDebug("Could not set the icon of the view " + part.getSite().getId() + ": " + e);
		}
	}
}
