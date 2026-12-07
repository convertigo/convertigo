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

package com.twinsoft.convertigo.eclipse.popup.actions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Cursor;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.IViewActionDelegate;
import org.eclipse.ui.IViewPart;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.IContainerOrdered;
import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.beans.flow.FlowEngine;
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.eclipse.ConvertigoPlugin;
import com.twinsoft.convertigo.eclipse.views.projectexplorer.ProjectExplorerView;
import com.twinsoft.convertigo.eclipse.views.projectexplorer.TreeObjectEvent;
import com.twinsoft.convertigo.eclipse.views.projectexplorer.TreeParent;
import com.twinsoft.convertigo.eclipse.views.projectexplorer.model.DatabaseObjectTreeObject;
import com.twinsoft.convertigo.eclipse.views.projectexplorer.model.FolderTreeObject;
import com.twinsoft.convertigo.eclipse.views.projectexplorer.model.PropertyTableColumnTreeObject;
import com.twinsoft.convertigo.eclipse.views.projectexplorer.model.PropertyTableRowTreeObject;
import com.twinsoft.convertigo.eclipse.views.projectexplorer.model.PropertyTableTreeObject;
import com.twinsoft.convertigo.eclipse.views.projectexplorer.model.TreeObject;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;

public class DatabaseObjectDecreasePriorityAction extends MyAbstractAction implements IViewActionDelegate {

	private List<TreeParent> treeNodesToUpdate;
	private int counter = 1;

	public DatabaseObjectDecreasePriorityAction() {
		super();
	}

	public DatabaseObjectDecreasePriorityAction(int counter) {
		super();
		this.counter = counter;
	}

	@Override
	public void run() {
		Display display = Display.getDefault();
		Cursor waitCursor = new Cursor(display, SWT.CURSOR_WAIT);

		Shell shell = getParentShell();
		shell.setCursor(waitCursor);

		try {
			treeNodesToUpdate = new ArrayList<TreeParent>();

			ProjectExplorerView explorerView = getProjectExplorerView();
			if (explorerView != null) {
				TreeObject[] treeObjects = explorerView.getSelectedTreeObjects();
				if (treeObjects != null) {
					String[] selectedPaths = new String[treeObjects.length];
					// Decrease priority
					TreeObject treeObject = null;
					for (int i = treeObjects.length-1 ; i>=0  ; i--) {
						treeObject = treeObjects[i];
						selectedPaths[i] = treeObject.getPath();
						decreasePriority(treeObject);
					}

					// Updating the tree and the properties panel
					Enumeration<TreeParent> enumeration = Collections.enumeration(treeNodesToUpdate);
					TreeParent parentTreeObject = null;
					while (enumeration.hasMoreElements()) {
						parentTreeObject = enumeration.nextElement();
						explorerView.reloadTreeObject(parentTreeObject);
					}

					// Restore selection
					TreeObjectEvent treeObjectEvent;
					for (int i=0; i<selectedPaths.length; i++) {
						String previousPath = selectedPaths[i];
						treeObject = explorerView.findTreeObjectByPath(parentTreeObject, previousPath);
						if (treeObject != null) {
							treeObjects[i] = treeObject;
							treeObjectEvent = new TreeObjectEvent(treeObject);
							explorerView.fireTreeObjectPropertyChanged(treeObjectEvent);
						}
					}
					explorerView.setSelectedTreeObjects(treeObjects);
				}
			}
		}
		catch (Throwable e) {
			ConvertigoPlugin.logException(e, "Unable to decrease priority!");
		}
		finally {
			shell.setCursor(null);
			waitCursor.dispose();
		}
	}

	private void decreasePriority(TreeObject treeObject) throws Exception {
		int count = counter;
		if (treeObject instanceof DatabaseObjectTreeObject) {
			DatabaseObject databaseObject = (DatabaseObject) treeObject.getObject();
			if (databaseObject instanceof FlowVirtualObject) {
				var response = FlowStudioSupport.moveNode(databaseObject, false, count);
				if (response.optBoolean("done", false)) {
					var parentTreeObject = flowTreeObject((DatabaseObjectTreeObject) treeObject);
					if (parentTreeObject != null && !treeNodesToUpdate.contains(parentTreeObject)) {
						treeNodesToUpdate.add(parentTreeObject);
					}
				}
				return;
			}
			DatabaseObject parent = databaseObject.getParent();

			if (parent != null && parent instanceof IContainerOrdered) {
				IContainerOrdered containerOrdered = (IContainerOrdered) parent;

				while (count-- > 0) {
					containerOrdered.decreasePriority(databaseObject);
				}

				if (parent.hasChanged) {
					DatabaseObjectTreeObject parentTreeObject = null;
					TreeParent treeParent = treeObject.getParent();

					if (treeParent instanceof FolderTreeObject) {
						parentTreeObject = (DatabaseObjectTreeObject) treeParent.getParent();
					} else {
						parentTreeObject = (DatabaseObjectTreeObject) treeParent;
					}

					if (!treeNodesToUpdate.contains(parentTreeObject)) {
						treeNodesToUpdate.add(parentTreeObject);
					}
				}
			}
		}
		else {
			DatabaseObjectTreeObject databaseObjectTreeObject = null;
			if (treeObject instanceof PropertyTableRowTreeObject) {
				PropertyTableTreeObject propertyTableTreeObject = (PropertyTableTreeObject)treeObject.getParent();
				while (count-->0) {
					if ((treeObject = propertyTableTreeObject.moveRow((PropertyTableRowTreeObject)treeObject, false)) != null) {
						databaseObjectTreeObject = (DatabaseObjectTreeObject)propertyTableTreeObject.getParent();
					}
				}
			}
			else if (treeObject instanceof PropertyTableColumnTreeObject) {
				PropertyTableRowTreeObject propertyTableRowTreeObject = (PropertyTableRowTreeObject)treeObject.getParent();
				PropertyTableTreeObject propertyTableTreeObject = (PropertyTableTreeObject)propertyTableRowTreeObject.getParent();
				while (count-->0) {
					if ((treeObject = propertyTableRowTreeObject.moveColumn((PropertyTableColumnTreeObject)treeObject, false)) != null) {
						databaseObjectTreeObject = (DatabaseObjectTreeObject)propertyTableTreeObject.getParent();
					}
				}
			}

			if (databaseObjectTreeObject != null) {
				if (databaseObjectTreeObject.hasChanged()) {
					DatabaseObjectTreeObject parentTreeObject = null;
					TreeParent treeParent = databaseObjectTreeObject.getParent();
					if (treeParent instanceof FolderTreeObject)
						parentTreeObject = (DatabaseObjectTreeObject)treeParent.getParent();
					else
						parentTreeObject = (DatabaseObjectTreeObject)treeParent;

					if (!treeNodesToUpdate.contains(parentTreeObject)) {
						treeNodesToUpdate.add(parentTreeObject);
					}
				}
			}
		}
	}

	private TreeParent flowTreeObject(DatabaseObjectTreeObject treeObject) {
		var current = treeObject;
		while (current != null) {
			var dbo = current.getObject();
			if (dbo instanceof Flow || dbo instanceof FlowEngine) {
				return current;
			}
			if (!(dbo instanceof FlowVirtualObject)) {
				break;
			}
			current = current.getParentDatabaseObjectTreeObject();
		}
		return treeObject.getParent();
	}

	public void init(IViewPart view) {
		// TODO Auto-generated method stub

	}

	@Override
	protected boolean canImpactMobileBuilder(TreeObject ob) {
		return true;
	}
}
