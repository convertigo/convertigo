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

import org.eclipse.ui.IPerspectiveDescriptor;
import org.eclipse.ui.IPerspectiveListener;
import org.eclipse.ui.IViewReference;
import org.eclipse.ui.IWorkbenchCommandConstants;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.internal.WorkbenchPage;
import org.eclipse.ui.internal.e4.compatibility.ModeledPageLayout;

class ConvertigoPerspectiveListener implements IPerspectiveListener {

	/** The build of the workspace by the Eclipse IDE has no meaning for Convertigo projects */
	private static final String HIDDEN_BUILD_ALL = ModeledPageLayout.HIDDEN_TOOLBAR_PREFIX + IWorkbenchCommandConstants.PROJECT_BUILD_ALL;

	/**
	 * Hides the Build All button of the Eclipse IDE in the Convertigo and Tigo perspectives,
	 * like Window &gt; Perspective &gt; Customize Perspective does, also for a perspective of an older workspace.
	 */
	static void hideIdeItems(IWorkbenchPage page) {
		IPerspectiveDescriptor descriptor = page == null ? null : page.getPerspective();
		if (page instanceof WorkbenchPage workbenchPage && descriptor != null
				&& (ConvertigoPlugin.PLUGIN_PERSPECTIVE_ID.equals(descriptor.getId()) || TigoPerspective.ID.equals(descriptor.getId()))
				&& workbenchPage.getCurrentPerspective() != null
				&& !workbenchPage.getHiddenItems().contains(HIDDEN_BUILD_ALL + ",")) {
			workbenchPage.addHiddenItems(workbenchPage.getCurrentPerspective(), HIDDEN_BUILD_ALL);
			workbenchPage.resetToolBarLayout();
		}
	}

	public void perspectiveActivated(IWorkbenchPage page, IPerspectiveDescriptor perspective) {

		ConvertigoPlugin.logDebug3("IWorkbenchPage perspectiveActivated : " + page.getLabel() + "("
				+ page.toString() + ")");
		// the action sets of the perspective add their items to the menus and toolbars
		EclipseIcons.apply(page.getWorkbenchWindow());
		hideIdeItems(page);
		if (!perspective.getId().equalsIgnoreCase(ConvertigoPlugin.PLUGIN_PERSPECTIVE_ID)) {
		} else {
		}
	}

	public void perspectiveChanged(IWorkbenchPage page, IPerspectiveDescriptor perspective, String changeId) {
		ConvertigoPlugin.logDebug3("IWorkbenchPage perspectiveChanged : " + page.getLabel() + "("
				+ perspective.getLabel() + " - " + changeId + ")");
		// a reset of the perspective comes back to its layout
		hideIdeItems(page);

		IViewReference introView = page.findViewReference("org.eclipse.ui.internal.introview");
		// Maximize the intro view if present
		if (introView != null) {
			page.setPartState(introView, IWorkbenchPage.STATE_MAXIMIZED);
		}
	}

}
