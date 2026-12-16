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

package com.twinsoft.convertigo.eclipse.views.propertysheet;

import org.eclipse.core.runtime.IAdapterFactory;
import org.eclipse.core.runtime.Platform;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Listener;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.ui.views.properties.IPropertySheetPage;
import org.eclipse.ui.views.properties.PropertySheet;
import org.eclipse.ui.views.properties.PropertySheetPage;

/**
 * On macOS, keeps the Value column of the Properties view inside the visible width.
 * <p>
 * The default page sizes its columns once. When the Value column overflows, both scroll bars
 * show and the macOS scroll view then reports a client area that includes them: the cell
 * editors (combo arrow, "..." button) end under the vertical scroll bar, out of reach.
 * The Properties view asks the adapter manager for its default page, so this factory gives
 * it a page that fits the Value column on every resize, leaving room for the vertical bar.
 */
public class PropertySheetPageAdapterFactory implements IAdapterFactory {

	public static void register() {
		if ("cocoa".equals(SWT.getPlatform())) {
			Platform.getAdapterManager().registerAdapters(new PropertySheetPageAdapterFactory(), PropertySheet.class);
		}
	}

	@Override
	public <T> T getAdapter(Object adaptableObject, Class<T> adapterType) {
		return adapterType == IPropertySheetPage.class ? adapterType.cast(new FittedPropertySheetPage()) : null;
	}

	@Override
	public Class<?>[] getAdapterList() {
		return new Class<?>[] { IPropertySheetPage.class };
	}

	private static class FittedPropertySheetPage extends PropertySheetPage {

		@Override
		public void createControl(Composite parent) {
			super.createControl(parent);
			if (getControl() instanceof Tree tree && tree.getColumnCount() == 2) {
				Listener fit = e -> {
					// the trim always counts the vertical bar, shown or not, overlay or not
					int width = tree.getSize().x - tree.computeTrim(0, 0, 0, 0).width - tree.getColumn(0).getWidth() - 4;
					if (width > 0 && width != tree.getColumn(1).getWidth()) {
						tree.getColumn(1).setWidth(width);
					}
				};
				tree.addListener(SWT.Resize, fit);
				tree.getColumn(0).addListener(SWT.Resize, fit);
				// the Studio widens the Value column when the view is activated
				tree.getColumn(1).addListener(SWT.Resize, fit);
			}
		}
	}
}
