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

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import org.eclipse.core.runtime.FileLocator;
import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.Path;
import org.eclipse.core.runtime.Platform;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.MApplicationElement;
import org.eclipse.e4.ui.model.application.ui.MElementContainer;
import org.eclipse.e4.ui.model.application.ui.MUIElement;
import org.eclipse.e4.ui.model.application.ui.MUILabel;
import org.eclipse.e4.ui.model.application.ui.advanced.MPerspective;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.menu.MHandledItem;
import org.eclipse.e4.ui.model.application.ui.menu.MToolControl;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.jface.action.ActionContributionItem;
import org.eclipse.jface.action.IAction;
import org.eclipse.jface.action.IContributionManager;
import org.eclipse.jface.action.SubContributionItem;
import org.eclipse.jface.action.ToolBarContributionItem;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;
import org.eclipse.ui.IViewPart;
import org.eclipse.ui.IViewReference;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchPart;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.internal.WorkbenchWindow;
import org.eclipse.ui.menus.CommandContributionItem;
import org.eclipse.ui.part.WorkbenchPart;

import com.twinsoft.convertigo.eclipse.swt.SwtUtils;

/**
 * Draws the common Eclipse views, the perspectives of the perspective switcher, the common
 * commands of the menus and toolbars and the actions of the most visible Eclipse views with icons
 * in the style of the Studio ones, generated in icons/eclipse, in their dark variant with the dark
 * theme. With the dark theme, it also draws the actions of the Studio declared in plugin.xml,
 * which Eclipse draws with the icon of the light theme, in their dark variant when it exists.
 * <p>
 * A command keeps its icon where it is not listed here, in a dialog or a wizard for instance.
 */
public class EclipseIcons {
	private static final Map<String, String> viewIcons = Map.ofEntries(
			Map.entry("org.eclipse.ui.navigator.ProjectExplorer", "project_explorer"),
			Map.entry("org.eclipse.ui.views.PropertySheet", "properties"),
			Map.entry("org.eclipse.ui.console.ConsoleView", "console"),
			Map.entry("org.eclipse.egit.ui.RepositoriesView", "git_repositories"),
			Map.entry("org.eclipse.egit.ui.StagingView", "git_staging"),
			Map.entry("org.eclipse.team.ui.GenericHistoryView", "history"),
			Map.entry("org.eclipse.search.ui.views.SearchView", "search_results"),
			Map.entry("org.eclipse.pde.runtime.LogView", "error_log"),
			Map.entry("org.eclipse.ui.views.ProblemView", "problems"),
			Map.entry("org.eclipse.ui.views.AllMarkersView", "problems"),
			Map.entry("org.eclipse.ui.views.ContentOutline", "outline"),
			Map.entry("org.eclipse.ui.views.ProgressView", "progress"),
			Map.entry("org.eclipse.ui.views.TaskList", "tasks"),
			Map.entry("org.eclipse.mylyn.tasks.ui.views.tasks", "tasks"),
			Map.entry("org.eclipse.ui.views.BookmarkView", "bookmarks"),
			Map.entry("org.eclipse.ui.browser.view", "browser"),
			Map.entry("org.eclipse.team.sync.views.SynchronizeView", "synchronize"),
			Map.entry("org.eclipse.terminal.view.ui.TerminalsView", "terminal"),
			Map.entry("org.eclipse.debug.ui.DebugView", "debug"),
			Map.entry("org.eclipse.debug.ui.BreakpointView", "breakpoints"),
			Map.entry("org.eclipse.debug.ui.VariableView", "variables"),
			Map.entry("org.eclipse.debug.ui.ExpressionView", "expressions"));

	/** The icons of the perspectives of the perspective switcher, by perspective id. */
	private static final Map<String, String> perspectiveIcons = Map.of(
			"org.eclipse.debug.ui.DebugPerspective", "debug",
			"org.eclipse.team.ui.TeamSynchronizingPerspective", "synchronize",
			"org.eclipse.ui.resourcePerspective", "project_explorer",
			"org.eclipse.egit.ui.GitRepositoryExploring", "git_repositories",
			"org.eclipse.wst.xml.ui.perspective", "xml",
			"org.eclipse.jdt.ui.JavaPerspective", "java");

	/** The key of the data of a button of the window which records the path of the icon it shows. */
	private static final String iconKey = EclipseIcons.class.getName();

	/** The icons of the commands, by command id, for the menus and toolbars of the workbench and of the views. */
	private static final Map<String, String> commandIcons = Map.ofEntries(
			Map.entry("org.eclipse.ui.newWizard", "new"),
			Map.entry("newWizardDropDown", "new"),
			Map.entry("org.eclipse.ui.file.save", "save"),
			Map.entry("org.eclipse.ui.file.saveAll", "save_all"),
			Map.entry("org.eclipse.ui.file.saveAs", "save_as"),
			Map.entry("org.eclipse.ui.file.print", "print"),
			Map.entry("org.eclipse.ui.file.refresh", "refresh"),
			Map.entry("org.eclipse.ui.file.import", "import"),
			Map.entry("org.eclipse.ui.file.export", "export"),
			Map.entry("org.eclipse.ui.edit.undo", "undo"),
			Map.entry("org.eclipse.ui.edit.redo", "redo"),
			Map.entry("org.eclipse.ui.edit.cut", "cut"),
			Map.entry("org.eclipse.ui.edit.copy", "copy"),
			Map.entry("org.eclipse.ui.edit.paste", "paste"),
			Map.entry("org.eclipse.ui.edit.delete", "delete"),
			Map.entry("org.eclipse.search.ui.openSearchDialog", "search"),
			Map.entry("org.eclipse.search.OpenSearchDialogPage", "search"),
			Map.entry("org.eclipse.ui.navigate.backwardHistory", "back"),
			Map.entry("org.eclipse.ui.navigate.forwardHistory", "forward"),
			Map.entry("org.eclipse.ui.edit.text.gotoLastEditPosition", "last_edit"),
			Map.entry("org.eclipse.ui.edit.text.gotoNextEditPosition", "next_edit"),
			Map.entry("org.eclipse.ui.navigate.next", "next"),
			Map.entry("org.eclipse.ui.navigate.previous", "previous"),
			Map.entry("org.eclipse.ui.navigate.collapseAll", "collapse_all"),
			Map.entry("org.eclipse.ui.navigate.expandAll", "expand_all"),
			Map.entry("org.eclipse.mylyn.tasks.ui.command.openTask", "open_task"),
			Map.entry("org.eclipse.terminal.view.ui.command.launchToolbar", "terminal"),
			Map.entry("org.eclipse.ui.window.quickAccess", "quick_access"),
			Map.entry("org.eclipse.ui.views.properties.NewPropertySheetCommand", "properties_new"));

	/** The icons of the actions of the toolbars of Eclipse views, by action id or class, for each view. */
	private static final Map<String, Map<String, String>> viewActionIcons = Map.of(
			"org.eclipse.ui.views.PropertySheet", Map.of(
					"categories", "categories",
					"filter", "advanced",
					"defaults", "defaults",
					"org.eclipse.ui.views.properties.PinPropertySheetAction", "pin"),
			"org.eclipse.ui.console.ConsoleView", Map.of(
					"org.eclipse.ui.console.actions.ClearOutputAction", "clear",
					"org.eclipse.ui.internal.console.ScrollLockAction", "scroll_lock",
					"org.eclipse.ui.internal.console.WordWrapAction", "word_wrap",
					"org.eclipse.ui.internal.console.PinConsoleAction", "pin",
					"org.eclipse.ui.internal.console.ConsoleDropDownAction", "console_select",
					"org.eclipse.ui.internal.console.OpenConsoleAction", "console_open"),
			"org.eclipse.ui.navigator.ProjectExplorer", Map.of(
					"org.eclipse.ui.internal.navigator.actions.CollapseAllAction", "collapse_all",
					"org.eclipse.ui.internal.navigator.actions.LinkEditorAction", "link_editor",
					"org.eclipse.ui.internal.navigator.filters.SelectFiltersAction", "advanced"));

	/** The icons of the actions of the Studio declared in plugin.xml, by action id. */
	private static Map<String, String> studioActionIcons;

	/** The command items of the menus whose icon is set, and the Eclipse views whose toolbar is followed. */
	private static final Set<Object> applied = Collections.newSetFromMap(new WeakHashMap<>());

	private EclipseIcons() {
	}

	/** The path of an icon of icons/eclipse, in its dark variant with the dark theme. */
	private static String path(String name) {
		var path = "icons/eclipse/" + name + ".svg";
		return SwtUtils.isDark() ? SwtUtils.getDarkPath(path) : path;
	}

	private static ImageDescriptor descriptor(String path) {
		var url = FileLocator.find(ConvertigoPlugin.getDefault().getBundle(), new Path(path), null);
		return url == null ? null : ImageDescriptor.createFromURL(url);
	}

	private static synchronized Map<String, String> studioActionIcons() {
		if (studioActionIcons == null) {
			var icons = new HashMap<String, String>();
			var bundle = ConvertigoPlugin.getDefault().getBundle().getSymbolicName();
			for (var point: List.of("org.eclipse.ui.popupMenus", "org.eclipse.ui.viewActions", "org.eclipse.ui.actionSets")) {
				for (var element: Platform.getExtensionRegistry().getConfigurationElementsFor(point)) {
					if (bundle.equals(element.getContributor().getName())) {
						collectActionIcons(element, icons);
					}
				}
			}
			studioActionIcons = icons;
		}
		return studioActionIcons;
	}

	private static void collectActionIcons(IConfigurationElement element, Map<String, String> icons) {
		var id = element.getAttribute("id");
		var icon = element.getAttribute("icon");
		if ("action".equals(element.getName()) && id != null && icon != null) {
			icons.put(id, icon);
		}
		for (var child: element.getChildren()) {
			collectActionIcons(child, icons);
		}
	}

	/** The path of the icon of an action: the one of an Eclipse command, or the dark variant of a Studio action. */
	private static String path(IAction action, Map<String, String> viewActions) {
		var icon = viewActions == null ? null : get(viewActions, action.getActionDefinitionId(), action.getId(), action.getClass().getName());
		if (icon == null) {
			icon = get(commandIcons, action.getActionDefinitionId(), action.getId());
		}
		if (icon != null) {
			return path(icon);
		}
		var studioIcon = SwtUtils.isDark() && action.getId() != null ? studioActionIcons().get(action.getId()) : null;
		return studioIcon == null ? null : SwtUtils.getDarkPath(studioIcon);
	}

	/**
	 * Sets the icons of the views declared in the workbench model, which tabs not opened yet and
	 * the Show View menu use, of the commands of the model and of the menus and toolbars of the
	 * window, then of its opened views.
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
					label.setIconURI(prefix + path(icon));
				}
			};
			application.getDescriptors().forEach(update);
			modelService.findElements(application, null, MPart.class, null, EModelService.ANYWHERE).forEach(update);
			var flags = EModelService.ANYWHERE | EModelService.IN_MAIN_MENU | EModelService.IN_PART | EModelService.IN_TRIM;
			for (var item: modelService.findElements(application, null, MHandledItem.class, null, flags)) {
				applyCommand(item, prefix);
			}
			// items added later to the menus and toolbars are copies of the contributions
			application.getMenuContributions().forEach(contribution -> applyAll(contribution, prefix));
			application.getToolBarContributions().forEach(contribution -> applyAll(contribution, prefix));
			// after the perspective switcher adds the button of a perspective being opened
			Display.getCurrent().asyncExec(() -> applyTrim(application, modelService));
		} catch (Exception e) {
			ConvertigoPlugin.logDebug("Could not set the icons of the views and commands in the model: " + e);
		}
		try {
			if (window instanceof WorkbenchWindow workbenchWindow) {
				applyItems(workbenchWindow.getMenuManager(), null);
				applyItems(workbenchWindow.getCoolBarManager2(), null);
			}
		} catch (Exception e) {
			ConvertigoPlugin.logDebug("Could not set the icons of the menus and toolbars: " + e);
		}
		for (var page: window.getPages()) {
			for (var reference: page.getViewReferences()) {
				apply(reference.getPart(false));
			}
		}
	}

	/**
	 * Sets the icons of the buttons of the perspective switcher and of the quick access field,
	 * which Eclipse draws from the declaration of the perspectives and from the command images.
	 */
	private static void applyTrim(MApplication application, EModelService modelService) {
		try {
			var flags = EModelService.ANYWHERE | EModelService.IN_TRIM;
			for (var control: modelService.findElements(application, null, MToolControl.class, null, flags)) {
				var id = control.getElementId();
				if (!"PerspectiveSwitcher".equals(id) && !"SearchField".equals(id)) {
					continue;
				}
				for (var item: toolItems(control.getWidget())) {
					String icon = null;
					if (item.getData() instanceof MPerspective perspective) {
						icon = perspectiveIcons.get(perspective.getElementId());
					} else if ((item.getStyle() & SWT.SEPARATOR) == 0 && item.getImage() != null) {
						icon = "PerspectiveSwitcher".equals(id) ? "open_perspective" : "quick_access";
					}
					if (icon != null) {
						setImage(item, icon);
					}
				}
			}
		} catch (Exception e) {
			ConvertigoPlugin.logDebug("Could not set the icons of the perspective switcher: " + e);
		}
	}

	private static List<ToolItem> toolItems(Object widget) {
		var items = new ArrayList<ToolItem>();
		if (widget instanceof ToolBar toolBar && !toolBar.isDisposed()) {
			items.addAll(List.of(toolBar.getItems()));
		} else if (widget instanceof Composite composite && !composite.isDisposed()) {
			for (var child: composite.getChildren()) {
				items.addAll(toolItems(child));
			}
		}
		return items;
	}

	/**
	 * Sets the icon of a button of the window, with an image of its own like the one Eclipse
	 * created for it and disposes with the button.
	 */
	private static void setImage(ToolItem item, String icon) {
		var path = path(icon);
		if (item.isDisposed() || path.equals(item.getData(iconKey))) {
			return;
		}
		var descriptor = descriptor(path);
		var image = descriptor == null ? null : descriptor.createImage(false);
		if (image == null) {
			return;
		}
		var previous = item.getImage();
		item.setImage(image);
		item.setData(iconKey, path);
		item.addDisposeListener(e -> image.dispose());
		if (previous != null && previous != image) {
			previous.dispose();
		}
	}

	/** Sets the icon of a command item of the model. */
	private static void applyCommand(MHandledItem item, String prefix) {
		var command = item.getCommand();
		var icon = command == null ? null : commandIcons.get(command.getElementId());
		if (icon != null) {
			var uri = prefix + path(icon);
			if (!uri.equals(item.getIconURI())) {
				// the disabled icon is drawn from the icon, like the ones of the Studio
				item.getTransientData().remove("e4_disabled_icon_image_key");
				item.setIconURI(uri);
			}
		}
	}

	private static void applyAll(MUIElement element, String prefix) {
		if (element instanceof MHandledItem item) {
			applyCommand(item, prefix);
		}
		if (element instanceof MElementContainer<?> container) {
			for (var child: container.getChildren()) {
				applyAll(child, prefix);
			}
		}
	}

	/**
	 * Sets the icons of the items of a menu or a toolbar and of its submenus, by command id, then
	 * by action id or class among the ones of the view when the toolbar is the one of a view.
	 */
	private static void applyItems(IContributionManager manager, String viewId) {
		var actions = viewId == null ? null : viewActionIcons.get(viewId);
		for (var item: manager.getItems()) {
			if (item instanceof SubContributionItem sub) {
				item = sub.getInnerItem();
			}
			if (item instanceof ToolBarContributionItem toolBar) {
				applyItems(toolBar.getToolBarManager(), viewId);
			} else if (item instanceof IContributionManager subManager) {
				applyItems(subManager, viewId);
			} else if (item instanceof ActionContributionItem actionItem) {
				var action = actionItem.getAction();
				var path = path(action, actions);
				var descriptor = path == null ? null : descriptor(path);
				if (descriptor != null && !descriptor.equals(action.getImageDescriptor())) {
					action.setImageDescriptor(descriptor);
					action.setDisabledImageDescriptor(null);
				}
			} else if (item instanceof CommandContributionItem commandItem) {
				applyCommand(commandItem);
			}
		}
	}

	/** The value of the first key found in the map. */
	private static String get(Map<String, String> map, String... keys) {
		for (var key: keys) {
			var value = key == null ? null : map.get(key);
			if (value != null) {
				return value;
			}
		}
		return null;
	}

	/** Sets the icon of a command item of a menu, which has no setter: Eclipse keeps it where this fails. */
	private static void applyCommand(CommandContributionItem item) {
		if (applied.contains(item)) {
			return;
		}
		try {
			var command = item.getCommand();
			var icon = command == null ? null : commandIcons.get(command.getId());
			var descriptor = icon == null ? null : descriptor(path(icon));
			if (descriptor != null) {
				var setIcon = CommandContributionItem.class.getDeclaredMethod("setIcon", ImageDescriptor.class);
				var setDisabledIcon = CommandContributionItem.class.getDeclaredMethod("setDisabledIcon", ImageDescriptor.class);
				setIcon.setAccessible(true);
				setDisabledIcon.setAccessible(true);
				setDisabledIcon.invoke(item, (ImageDescriptor) null);
				// updates the item
				setIcon.invoke(item, descriptor);
				applied.add(item);
			}
		} catch (Exception e) {
			ConvertigoPlugin.logDebug("Could not set the icon of the menu item " + item.getId() + ": " + e);
		}
	}

	/**
	 * Sets the icons of a context menu of the Studio, when it is about to show: to call after
	 * registerContextMenu, which adds the actions of plugin.xml to the menu.
	 */
	public static void applyMenu(IContributionManager menu) {
		if (SwtUtils.isDark()) {
			applyItems(menu, null);
		}
	}

	/**
	 * Sets the icons of the toolbars of the opened views of a page, which views like Properties and
	 * Console fill again when they show the page of another part or console.
	 */
	public static void applyToolBars(IWorkbenchPage page) {
		try {
			for (var reference: page == null ? new IViewReference[0] : page.getViewReferences()) {
				if (reference.getPart(false) instanceof IViewPart view && viewActionIcons.containsKey(view.getSite().getId())) {
					applyItems(view.getViewSite().getActionBars().getToolBarManager(), view.getSite().getId());
				}
			}
		} catch (Exception e) {
			ConvertigoPlugin.logDebug("Could not set the icons of the toolbars of the views: " + e);
		}
	}

	/**
	 * Sets the icon of a common Eclipse view, which tab shows its title image, taken from its
	 * declaration, and the icons of its toolbar.
	 */
	public static void apply(IWorkbenchPart part) {
		try {
			if (part instanceof IViewPart view && SwtUtils.isDark()
					&& ConvertigoPlugin.getDefault().getBundle().getSymbolicName().equals(view.getSite().getPluginId())) {
				// the actions of plugin.xml of a view of the Studio
				applyItems(view.getViewSite().getActionBars().getToolBarManager(), null);
				applyItems(view.getViewSite().getActionBars().getMenuManager(), null);
			}
			if (part != null && viewActionIcons.containsKey(part.getSite().getId()) && applied.add(part)) {
				// the Console view shows the page of another console without part activation
				var display = part.getSite().getShell().getDisplay();
				part.addPropertyListener((source, property) -> display.asyncExec(() -> applyToolBars(part.getSite().getPage())));
			}
		} catch (Exception e) {
			ConvertigoPlugin.logDebug("Could not set the icons of the view " + part.getSite().getId() + ": " + e);
		}
		var icon = part == null ? null : viewIcons.get(part.getSite().getId());
		if (icon == null || !(part instanceof WorkbenchPart)) {
			return;
		}
		try {
			Image image = ConvertigoPlugin.getDefault().getStudioIcon("icons/eclipse/" + icon + ".svg");
			if (image != null && image != part.getTitleImage()) {
				var setTitleImage = WorkbenchPart.class.getDeclaredMethod("setTitleImage", Image.class);
				setTitleImage.setAccessible(true);
				setTitleImage.invoke(part, image);
			}
		} catch (Exception e) {
			ConvertigoPlugin.logDebug("Could not set the icon of the view " + part.getSite().getId() + ": " + e);
		}
		applyToolBars(part.getSite().getPage());
	}
}
