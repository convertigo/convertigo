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

import java.io.File;

import org.apache.commons.io.FileUtils;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.debug.core.DebugPlugin;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.KeyAdapter;
import org.eclipse.swt.events.KeyEvent;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.IPartListener;
import org.eclipse.ui.IWorkbenchPart;
import org.eclipse.ui.console.ConsolePlugin;
import org.eclipse.ui.console.IConsole;
import org.eclipse.ui.console.MessageConsole;
import org.eclipse.ui.internal.console.ConsoleView;
import org.eclipse.ui.part.EditorPart;
import org.eclipse.ui.part.FileInPlaceEditorInput;
import org.eclipse.ui.views.properties.PropertySheet;

import com.twinsoft.convertigo.eclipse.editors.connector.ConnectorEditor;
import com.twinsoft.convertigo.eclipse.editors.jscript.JScriptEditorInput;
import com.twinsoft.convertigo.eclipse.editors.sequence.SequenceEditor;
import com.twinsoft.convertigo.eclipse.swt.SwtUtils;
import com.twinsoft.convertigo.eclipse.views.projectexplorer.ProjectExplorerView;
import com.twinsoft.convertigo.eclipse.views.sourcepicker.SourcePickerView;
import com.twinsoft.convertigo.engine.mobile.MobileBuilder;
import com.twinsoft.convertigo.engine.util.GenericUtils;


@SuppressWarnings("restriction")
class ConvertigoPartListener implements IPartListener {

	/**
	 * The Convertigo listener for Parts events.
	 */
	public ConvertigoPartListener() {
	}

	/* (non-Javadoc)
	 * @see org.eclipse.ui.IPartListener#partActivated(org.eclipse.ui.IWorkbenchPart)
	 */
	public void partActivated(IWorkbenchPart part) {
		// views like Properties and Console fill their toolbar again for the activated part
		var page = part.getSite().getPage();
		part.getSite().getShell().getDisplay().asyncExec(() -> EclipseIcons.applyToolBars(page));
		if (part instanceof PropertySheet) {
			PropertySheet view = (PropertySheet)part;
			if (view != null) {
				if (view.getCurrentPage().getControl() instanceof Tree) {
					Tree tree = (Tree) view.getCurrentPage().getControl();
					if (tree != null) {
						if (SwtUtils.isDark()) {
							tree.setLinesVisible(false);
						}
						try {
							tree.getColumn(1).setWidth(tree.getBounds().width);
						} catch (Exception e) {

						}
					}
				}
			}
		}
	}

	/* (non-Javadoc)
	 * @see org.eclipse.ui.IPartListener#partBroughtToTop(org.eclipse.ui.IWorkbenchPart)
	 */
	public void partBroughtToTop(IWorkbenchPart part) {
	}

	/* (non-Javadoc)
	 * @see org.eclipse.ui.IPartListener#partClosed(org.eclipse.ui.IWorkbenchPart)
	 */
	public void partClosed(IWorkbenchPart part) {
		if (part instanceof ConnectorEditor) {
			((ConnectorEditor)part).close();// close editor properly
		}
		if (part instanceof SequenceEditor) {
			((SequenceEditor)part).close();// close editor properly
		}
		if (part instanceof ProjectExplorerView) {
			((ProjectExplorerView)part).close(true);// close view properly
		}
		if (part instanceof SourcePickerView) {
			((SourcePickerView)part).close();// close view properly
		}
		if (part instanceof ConsoleView) {
			ConvertigoPlugin convertigoPlugin = ConvertigoPlugin.getDefault();

			boolean shuttingDown = convertigoPlugin.isShuttingDown();
			if (shuttingDown) {
				IConsole[] tabConsoles = ConsolePlugin.getDefault().getConsoleManager().getConsoles();
				String openedConsoles = "";

				for (IConsole console : tabConsoles) {
					if (console instanceof MessageConsole) {
						if ((console.equals(convertigoPlugin.engineConsole)) && (openedConsoles.indexOf("engine") == -1))
							openedConsoles += (openedConsoles.equals("") ? "":",") + "engine";
						else if ((console.equals(convertigoPlugin.stdoutConsole)) && (openedConsoles.indexOf("stdout") == -1))
							openedConsoles += (openedConsoles.equals("") ? "":",") + "stdout";
					}
				}

				ConvertigoPlugin.setProperty(ConvertigoPlugin.PREFERENCE_OPENED_CONSOLES, openedConsoles);
			}
		}

		if (part instanceof EditorPart) {
			IResource toDelete = null;
			IEditorInput input = ((EditorPart)part).getEditorInput();
			if (input instanceof com.twinsoft.convertigo.eclipse.editors.mobile.ApplicationComponentEditorInput) {
				try {
					com.twinsoft.convertigo.eclipse.editors.mobile.ApplicationComponentEditorInput acei = GenericUtils.cast(input);
					MobileBuilder mb = acei.getApplication().getProject().getMobileBuilder();
					mb.removeMobileEventListener((com.twinsoft.convertigo.eclipse.editors.mobile.ApplicationComponentEditor)part);
					mb.setAutoBuild(true);
				} catch (Exception e) {
					e.printStackTrace();
				}
			} else if (input instanceof com.twinsoft.convertigo.eclipse.editors.ngx.ApplicationComponentEditorInput) {
				try {
					com.twinsoft.convertigo.eclipse.editors.ngx.ApplicationComponentEditorInput acei = GenericUtils.cast(input);
					MobileBuilder mb = acei.getApplication().getProject().getMobileBuilder();
					mb.removeMobileEventListener((com.twinsoft.convertigo.eclipse.editors.ngx.ApplicationComponentEditor)part);
					mb.setAutoBuild(true);
				} catch (Exception e) {
					e.printStackTrace();
				}
			} else if (input instanceof JScriptEditorInput) {
				try {
					IFile file = ((JScriptEditorInput) input).getFile();
					// Breakpoint markers live on this file: keep it while one is set, so the breakpoint
					// still stops the requests and shows again when the editor reopens.
					if (!hasBreakpoint(file)) {
						toDelete = file.getParent();
						toDelete.refreshLocal(IResource.DEPTH_ONE, null);
					}
				} catch (Exception e) {
				}
			} else if (input instanceof FileInPlaceEditorInput) {
				try {
					IFile file = ((FileInPlaceEditorInput) input).getFile();
					String path = file.getProjectRelativePath().toString();
					if (path.startsWith("_private/editor/")) {
						toDelete = file.getParent();
						toDelete.refreshLocal(IResource.DEPTH_ONE, null);
					}
				} catch (Exception e) {
					e.printStackTrace();
				}
			} else if (input instanceof com.twinsoft.convertigo.eclipse.editors.mobile.ComponentFileEditorInput) {
				deleteComponentFile(((com.twinsoft.convertigo.eclipse.editors.mobile.ComponentFileEditorInput) input).getFile());
			} else if (input instanceof com.twinsoft.convertigo.eclipse.editors.ngx.ComponentFileEditorInput) {
				deleteComponentFile(((com.twinsoft.convertigo.eclipse.editors.ngx.ComponentFileEditorInput) input).getFile());
			}
			if (toDelete != null) {
				try {
					toDelete.delete(true, null);
				} catch (Exception e) {
					IResource r = toDelete;
					com.twinsoft.convertigo.engine.Engine.execute(() -> {
						int retry = 5;
						do {
							try {
								Thread.sleep(1000);
							} catch (InterruptedException e1) {}
							try {
								r.delete(true, null);
								return;
							} catch (Exception ex) {
							}
						} while (r.exists() && retry-- > 0);
					});
				}

			}
		}
	}

	private static boolean hasBreakpoint(IFile file) {
		for (var breakpoint : DebugPlugin.getDefault().getBreakpointManager().getBreakpoints()) {
			if (breakpoint.getMarker() != null && file.equals(breakpoint.getMarker().getResource())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The editor of a component file is not disposed yet: removed from the workspace now, its file would give its
	 * document another URI, under which the language servers connect it again and never disconnect it. The file
	 * is deleted from the disk now, and from the workspace once the editor is disposed.
	 */
	private static void deleteComponentFile(IFile resource) {
		File file = resource.getLocation() == null ? null : resource.getLocation().toFile();
		if (file != null && !FileUtils.deleteQuietly(file) && file.exists()) {
			com.twinsoft.convertigo.engine.Engine.execute(() -> {
				int retry = 5;
				do {
					try {
						Thread.sleep(1000);
					} catch (InterruptedException e1) {}
				} while (!FileUtils.deleteQuietly(file) && file.exists() && retry-- > 0);
				refreshLater(resource);
			});
		}
		refreshLater(resource);
	}

	private static void refreshLater(IResource resource) {
		ConvertigoPlugin.asyncExec(() -> {
			try {
				resource.refreshLocal(IResource.DEPTH_ZERO, null);
			} catch (CoreException e) {
			}
		});
	}

	/* (non-Javadoc)
	 * @see org.eclipse.ui.IPartListener#partDeactivated(org.eclipse.ui.IWorkbenchPart)
	 */
	public void partDeactivated(IWorkbenchPart part) {
	}

	/* (non-Javadoc)
	 * @see org.eclipse.ui.IPartListener#partOpened(org.eclipse.ui.IWorkbenchPart)
	 */
	public void partOpened(IWorkbenchPart part) {
		EclipseIcons.apply(part);
		if (part instanceof PropertySheet) {
			PropertySheet view = (PropertySheet)part;
			if (view != null) {
				if (view.getCurrentPage().getControl() instanceof Tree) {
					Tree tree = (Tree) view.getCurrentPage().getControl();
					if (tree != null) {
						if (SwtUtils.isDark()) {
							tree.setLinesVisible(false);
						}
						try {
							tree.getColumn(1).setWidth(tree.getBounds().width);
						} catch (Exception e) {
						}
						tree.addKeyListener(new KeyAdapter() {

							@Override
							public void keyReleased(KeyEvent event) {
								boolean bCtrl = (((event.stateMask & SWT.CONTROL) != 0) || ((event.stateMask & SWT.CTRL) != 0));
								int keyCode = event.keyCode;
								char c = event.character;
								if (bCtrl) {
									if ((c == 's') || (keyCode == 115)) {
										ProjectExplorerView projectExplorerView = ConvertigoPlugin.getDefault().getProjectExplorerView();
										if (projectExplorerView != null) {
											projectExplorerView.projectExplorerSaveAllAction.run();
										}
									}
								}
							}

						});
					}
				}
			}
		}
		if (part instanceof EditorPart) {
			IEditorInput input = ((EditorPart)part).getEditorInput();
			if (input instanceof com.twinsoft.convertigo.eclipse.editors.mobile.ApplicationComponentEditorInput) {
				try {
					com.twinsoft.convertigo.eclipse.editors.mobile.ApplicationComponentEditorInput acei = GenericUtils.cast(input);
					MobileBuilder mb = acei.getApplication().getProject().getMobileBuilder();
					mb.addMobileEventListener((com.twinsoft.convertigo.eclipse.editors.mobile.ApplicationComponentEditor)part);
					mb.setAutoBuild(true);
				} catch (Exception e) {
					e.printStackTrace();
				}
			}
			if (input instanceof com.twinsoft.convertigo.eclipse.editors.ngx.ApplicationComponentEditorInput) {
				try {
					com.twinsoft.convertigo.eclipse.editors.ngx.ApplicationComponentEditorInput acei = GenericUtils.cast(input);
					MobileBuilder mb = acei.getApplication().getProject().getMobileBuilder();
					mb.addMobileEventListener((com.twinsoft.convertigo.eclipse.editors.ngx.ApplicationComponentEditor)part);
					mb.setAutoBuild(true);
				} catch (Exception e) {
					e.printStackTrace();
				}
			}
		}
	}

}
