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

package com.twinsoft.convertigo.eclipse.views.projectexplorer.model;

import java.io.File;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IResourceChangeEvent;
import org.eclipse.core.resources.IResourceChangeListener;
import org.eclipse.core.resources.IResourceDelta;
import org.eclipse.core.resources.IResourceDeltaVisitor;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.Adapters;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.Path;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.notifications.NotificationPopup;
import org.eclipse.jface.viewers.ICellEditorValidator;
import org.eclipse.jface.viewers.Viewer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Cursor;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.MessageBox;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.IEditorReference;
import org.eclipse.ui.IViewReference;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.part.FileEditorInput;
import org.eclipse.ui.texteditor.ITextEditor;

import com.twinsoft.convertigo.beans.BeansDefaultValues;
import com.twinsoft.convertigo.beans.connectors.CouchDbConnector;
import com.twinsoft.convertigo.beans.core.Connector;
import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.Reference;
import com.twinsoft.convertigo.beans.core.RequestableStep;
import com.twinsoft.convertigo.beans.core.Sequence;
import com.twinsoft.convertigo.beans.core.Step;
import com.twinsoft.convertigo.beans.core.StepWithExpressions;
import com.twinsoft.convertigo.beans.core.Transaction;
import com.twinsoft.convertigo.beans.couchdb.JsonIndex;
import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.beans.flow.FlowEngine;
import com.twinsoft.convertigo.beans.flow.FlowTreeRefreshQueue;
import com.twinsoft.convertigo.beans.flow.FlowWorkingCopies;
import com.twinsoft.convertigo.beans.references.ProjectSchemaReference;
import com.twinsoft.convertigo.beans.steps.SequenceStep;
import com.twinsoft.convertigo.beans.steps.TransactionStep;
import com.twinsoft.convertigo.eclipse.ConvertigoPlugin;
import com.twinsoft.convertigo.eclipse.dialogs.ButtonSpec;
import com.twinsoft.convertigo.eclipse.dialogs.CustomDialog;
import com.twinsoft.convertigo.eclipse.editors.connector.ConnectorEditor;
import com.twinsoft.convertigo.eclipse.editors.connector.ConnectorEditorInput;
import com.twinsoft.convertigo.eclipse.editors.jscript.JScriptEditorInput;
import com.twinsoft.convertigo.eclipse.editors.sequence.SequenceEditor;
import com.twinsoft.convertigo.eclipse.editors.sequence.SequenceEditorInput;
import com.twinsoft.convertigo.eclipse.editors.text.TraceFileEditorInput;
import com.twinsoft.convertigo.eclipse.property_editors.validators.NamespaceUriValidator;
import com.twinsoft.convertigo.eclipse.views.projectexplorer.ProjectExplorerView;
import com.twinsoft.convertigo.eclipse.views.projectexplorer.TreeObjectEvent;
import com.twinsoft.convertigo.eclipse.views.projectexplorer.TreeParent;
import com.twinsoft.convertigo.eclipse.views.sourcepicker.SourcePickerView;
import com.twinsoft.convertigo.engine.ConvertigoException;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineEvent;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.ReadmeBuilder;
import com.twinsoft.convertigo.engine.ReadmeBuilder.MarkdownType;
import com.twinsoft.convertigo.engine.flow.FlowEngineBridge;
import com.twinsoft.convertigo.engine.flow.FlowSourceLayout;
import com.twinsoft.convertigo.engine.flow.FlowSourceLayout.ChangeKind;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;
import com.twinsoft.convertigo.engine.mobile.MobileBuilder;
import com.twinsoft.convertigo.engine.providers.couchdb.CouchDbManager;
import com.twinsoft.convertigo.engine.util.CarUtils;
import com.twinsoft.convertigo.engine.util.GenericUtils;
import com.twinsoft.convertigo.engine.util.ProjectUrlParser;
import com.twinsoft.convertigo.engine.util.RequiredProjects;
import com.twinsoft.convertigo.engine.util.YamlConverter;


public class ProjectTreeObject extends DatabaseObjectTreeObject implements IEditableTreeObject, IResourceChangeListener {
	private IProject iProject = null;
	// One refresh of the Flow virtual tree at a time per project, the source changes received meanwhile merged
	private final FlowTreeRefreshQueue flowTreeRefreshQueue = new FlowTreeRefreshQueue(Engine::execute, this::refreshFlowVirtualTreePass);
	private boolean isCheckMissingProjects = false;
	// Whether the last save asked was refused or failed: the project then stays open with its changes
	private boolean saveFailed = false;

	public ProjectTreeObject(Viewer viewer, Project object) {
		this(viewer, object, false);
	}

	private ProjectTreeObject(Viewer viewer, Project object, boolean inherited) {
		super(viewer, object, inherited);
		ResourcesPlugin.getWorkspace().addResourceChangeListener(this);
	}

	@Override
	public Project getObject() {
		return (Project) super.getObject();
	}

	/** Also what the web Studio or a tool changed in this engine: it marks the object, not the project. */
	@Override
	public boolean hasChanged() {
		return getObject().hasUnsavedChanges();
	}

	public boolean getModified() {
		return hasChanged();
	}

	@Override
	public void update() {
		// does nothing
	}

	@Override
	public DatabaseObjectTreeObject getOwnerDatabaseObjectTreeObject() {
		return this;
	}
	
	@Override
	public void hasBeenModified(boolean bModified) {
		if (bModified && !isInherited) {
			markAsChanged(true);
		}
	}
	
	/** @param interactive false for a reload or a close the user did not ask for: it asks to save only if a window of the Studio is active */
	public boolean close(boolean interactive) {
		if (!saveBeforeClose(interactive)) {
			return false;
		}
		unload();
		return true;
	}

	/** @return <code>false</code> if the save asked was refused or failed: closing the project would lose its changes */
	public boolean saveBeforeClose(boolean interactive) {
		Engine.logStudio.info("Closing ProjectTree: " + this);
		
		// close opened editors
		closeAllEditors();
		
		// save project and copy temporary files to project files
		saveFailed = false;
		if (interactive || Display.getDefault().getActiveShell() != null) {
			save(true);
		}
		return !saveFailed;
	}

	/** Releases the project, without asking to save it: {@link #saveBeforeClose(boolean)} did. */
	public void unload() {
		ResourcesPlugin.getWorkspace().removeResourceChangeListener(this);

		// clear Source picker view if needed
		clearSourcePickerView();
		
		Engine.execute(() -> {
			Engine.theApp.databaseObjectsManager.clearCache(getObject());
			if (RequiredProjects.isRequired(getName())) {
				// the beans of this library project are no longer offered
				ConvertigoPlugin.asyncExec(() -> ConvertigoPlugin.getDefault().refreshPaletteView());
			}
		});
	}

	private void clearSourcePickerView() {
		try {
			if (ConvertigoPlugin.getDefault().isShuttingDown()) {
				return;
			}
			IWorkbenchPage activePage = PlatformUI
					.getWorkbench()
					.getActiveWorkbenchWindow()
					.getActivePage();
			
			if (activePage != null) {
				IViewReference viewReference = activePage.findViewReference("com.twinsoft.convertigo.eclipse.views.sourcepicker.SourcePickerView");
				if (viewReference != null && viewReference.getPart(false) instanceof SourcePickerView spv) {
					DatabaseObject dbo = (DatabaseObject)spv.getObject();
					boolean bClose = true;
					try {
						bClose = dbo.getProject().equals(getObject());
					} catch (Exception e) {}
					if (bClose) {
						spv.close();
					}
				}
			}
		}
		catch (Exception e) {}
	}

	@Override
	protected void rename_(String newName, boolean bDialog) throws ConvertigoException, CoreException {
		Project project = getObject();
		String oldName = project.getName();
		
		// First verify if an object with the same name exists
		if (Engine.theApp.databaseObjectsManager.existsProject(newName)) {
			throw new ConvertigoException("The project \"" + newName + "\" already exist!");
		}
		
		// save only objects which have changed
		save(bDialog);
		
		Engine.theApp.databaseObjectsManager.renameProject(project, newName, true);
		
		// delete old resources plugin
		ConvertigoPlugin.getDefault().deleteProjectPluginResource(oldName);
		// create new resources plugin
		ConvertigoPlugin.getDefault().createProjectPluginResource(newName, project.getDirPath());
	}
	
	/* (non-Javadoc)
	 * @see com.twinsoft.convertigo.eclipse.views.projectexplorer.DatabaseObjectTreeObject#rename(java.lang.String, java.lang.Boolean)
	 */
	@Override
	public boolean rename(String newName, boolean bDialog) {
		try {
			Project.checkName(newName);
		} catch (Exception e) {
			Engine.logStudio.error("Failed to rename to \"" + newName + "\": " + e.getMessage());
			if (bDialog) {
				MessageBox messageBox = new MessageBox(Display.getDefault().getActiveShell(), SWT.ICON_ERROR | SWT.OK);
				messageBox.setMessage(e.getMessage());
				messageBox.open();
			}
			return false;
		}
		closeAllEditors();
		MobileBuilder.releaseBuilder(getObject());
		boolean renamed = super.rename(newName, bDialog);
		if (!renamed) {MobileBuilder.initBuilder(getObject());}
		return renamed;
	}

	public void generateReadme() {
		Display display = Display.getDefault();
		Cursor waitCursor = new Cursor(display, SWT.CURSOR_WAIT);
		
		Shell shell = display.getActiveShell();
		if (shell != null) {
			shell.setCursor(waitCursor);
			
			try {
				Project project = getObject();
				String projectName = project.getName();
				
				if (hasChanged() && !save(true)) {
					return;
				}
				
				CustomDialog customDialog = new CustomDialog(
						null,
						"Readme generation",
						"Do you want to automatically update the Readme file on project's save ?",
						470, 150,
						new ButtonSpec("Always", true),  // 0
						new ButtonSpec("Never", false)); // 1
				
				String autoUpdate = ConvertigoPlugin.getProperty(ConvertigoPlugin.PREFERENCE_AUTO_UPDATE_README);
				int update = autoUpdate.isEmpty() ? customDialog.open() : (autoUpdate.equalsIgnoreCase("true") ? 0 : 1);
				if (autoUpdate.isEmpty()) {
					ConvertigoPlugin.setProperty(ConvertigoPlugin.PREFERENCE_AUTO_UPDATE_README, update == 0 ? "true" : "false");
				}
				
				int response = SWT.YES;
				
				File mdFile = new File(project.getDirPath(),"readme.md");
				if (mdFile.exists() && update == 1) {
					MessageBox messageBox = new MessageBox(shell,SWT.YES | SWT.NO | SWT.ICON_QUESTION | SWT.APPLICATION_MODAL);
					messageBox.setMessage("The project already has a \"readme.md\" file.\nDo you want to overwrite it now?");
					response = messageBox.open();
				}
				
				if (response == SWT.YES) {
					ConvertigoPlugin.logInfo("Generating readme.md file for project \""+ projectName +"\"");
					ReadmeBuilder.process(project, MarkdownType.Readme);
					ConvertigoPlugin.logInfo("Project readme.md file updated");
					
					IProject iProject = getIProject();
					iProject.refreshLocal(IResource.DEPTH_ONE, null);
				}
			} catch (Exception e) {
				ConvertigoPlugin.logException(e, "Unable to generate the readme.md file for project!");
				ConvertigoPlugin.logInfo("Project readme.md NOT generated!");
			} finally {
				shell.setCursor(null);
				waitCursor.dispose();
			}
		}
	}
	
	/**
	 * Saves a project.
	 *
	 * @return <code>false</code> if the save process has been canceled by user.
	 */
	public boolean save(boolean bDialog) {
		boolean ret = false;
		saveFailed = false;
		
		Display display = Display.getDefault();
		Cursor waitCursor = new Cursor(display, SWT.CURSOR_WAIT);
		
		// no window is active just after a question, or behind another application: the project is saved all the same
		Shell activeShell = display.getActiveShell();
		Shell parentShell = activeShell != null ? activeShell : ConvertigoPlugin.getMainShell();
		Shell shell = parentShell != null ? parentShell : new Shell(display);
		try {
			shell.setCursor(waitCursor);
			
			try {
				if (hasChanged()) {
					Project project = getObject();
					String projectName = project.getName();
					
					int response = SWT.YES;
					if (bDialog) {
						MessageBox messageBox = new MessageBox(shell,SWT.YES | SWT.NO | SWT.ICON_QUESTION | SWT.APPLICATION_MODAL);
						messageBox.setMessage("The project \"" + projectName + "\" has not been saved. Do you want to save your work now?");
						response = messageBox.open();
					}
					
					if (response == SWT.YES) {
						ConvertigoPlugin.logInfo("Saving the project '" + projectName + "'");

						Engine.theApp.databaseObjectsManager.exportProject(project);
						
						clearSavedTreeState(this);
						ConvertigoPlugin.logInfo("Project '" + projectName + "' saved!");
						
						IProject iProject = getIProject();
						iProject.refreshLocal(IResource.DEPTH_ONE, null);
						iProject.getFolder("_c8oProject").refreshLocal(IResource.DEPTH_INFINITE, null);
						
						// generate project.md file if needed
						ReadmeBuilder.process(project, MarkdownType.Project);
						ConvertigoPlugin.logInfo("For project '" + projectName + " : project.md file updated");
						
						// generate readme.md file if needed
						String autoUpdate = ConvertigoPlugin.getProperty(ConvertigoPlugin.PREFERENCE_AUTO_UPDATE_README);
						if (autoUpdate.equalsIgnoreCase("true")) {
							ReadmeBuilder.process(project, MarkdownType.Readme);
							ConvertigoPlugin.logInfo("For project '" + projectName + " : readme.md file updated");
						}
						
						ret = true;
					}
				}
			} catch (Exception e) {
				saveFailed = true;
				ConvertigoPlugin.logException(e, "Unable to save the project!");
				ConvertigoPlugin.logInfo("Project NOT saved!");
			} finally {
				shell.setCursor(null);
				waitCursor.dispose();
			}
		} finally {
			if (parentShell == null) {
				shell.dispose();
			}
		}
		
		return ret;
	}

	public void resourceChanged(IResourceChangeEvent event) {
		//we are only interested in POST_CHANGE events
		if (event.getType() != IResourceChangeEvent.POST_CHANGE) {
			return;
		}
		
//		final ProjectTreeObject projectTreeObject = this;
		final String projectName = getName();
		if (projectName == null) return;
		IPath path = new Path(projectName);
		IResourceDelta projectDelta = event.getDelta().findMember(path);
		if (projectDelta == null) {
			return;
		}

		var flowSourceNames = new HashSet<String>();
		var flowRuntimeSourceChanged = new boolean[] { false };
		var flowCatalogSourceChanged = new boolean[] { false };
		var flowFrontendSourceChanged = new boolean[] { false };
		
		IResourceDeltaVisitor visitor = new IResourceDeltaVisitor() {
			public boolean visit(IResourceDelta delta) {
				// only interested in project resource additions, removals or content changes
				if (delta.getKind() != IResourceDelta.ADDED
						&& delta.getKind() != IResourceDelta.REMOVED
						&& delta.getKind() != IResourceDelta.CHANGED) {
					return true;
				}
				// for existing files, ignore metadata-only changes
				if (delta.getKind() == IResourceDelta.CHANGED && (delta.getFlags() & IResourceDelta.CONTENT) == 0) {
					return true;
				}
				
				IResource resource = delta.getResource();
				var projectRelativePath = resource.getProjectRelativePath().toString();
				var changeKind = FlowSourceLayout.current().changeKind(projectRelativePath);
				if (changeKind == ChangeKind.ICON) {
					return true;
				}
				if (changeKind == ChangeKind.FLOW) {
					var name = resource.getName();
					if (resource.getType() == IResource.FILE && name.endsWith(".flow.js")) {
						flowSourceNames.add(name.substring(0, name.length() - ".flow.js".length()));
					}
					return true;
				}
				if (changeKind != ChangeKind.OUTSIDE) {
					if (changeKind == ChangeKind.RUNTIME) {
						flowRuntimeSourceChanged[0] = true;
					} else if (changeKind == ChangeKind.FRONTEND) {
						flowFrontendSourceChanged[0] = true;
					} else {
						flowCatalogSourceChanged[0] = true;
					}
					return true;
				}
				
				//only interested in files
				if (resource.getType() == IResource.FILE) {
					if ("xsd".equalsIgnoreCase(resource.getFileExtension())) {
//						Project project = getObject();
//						project.setXsdDirty(true);
//						TreeObjectEvent treeObjectEvent1 = new TreeObjectEvent(projectTreeObject, "schemaType", null, null, 0);
//						ConvertigoPlugin.projectManager.getProjectExplorerView().fireTreeObjectPropertyChanged(treeObjectEvent1);
//						TreeObjectEvent treeObjectEvent2 = new TreeObjectEvent(projectTreeObject, "xsdFile", null, null, 0);
//						ConvertigoPlugin.projectManager.getProjectExplorerView().fireTreeObjectPropertyChanged(treeObjectEvent2);
					}
				}
				return true;
			}
		};
		try {
			projectDelta.accept(visitor);
		} catch (CoreException e) {
			
		}
		refreshFlowVirtualTree(flowSourceNames, flowRuntimeSourceChanged[0],
				flowCatalogSourceChanged[0], flowFrontendSourceChanged[0]);
	}

	private void refreshFlowVirtualTree(Set<String> flowSourceNames, boolean flowRuntimeSourceChanged,
			boolean flowCatalogSourceChanged, boolean flowFrontendSourceChanged) {
		refreshFlowVirtualTree(flowSourceNames, flowRuntimeSourceChanged,
				flowCatalogSourceChanged, flowFrontendSourceChanged, "");
	}

	private void refreshFlowVirtualTree(Set<String> flowSourceNames, boolean flowRuntimeSourceChanged,
			boolean flowCatalogSourceChanged, boolean flowFrontendSourceChanged, String revealSourcePath) {
		flowTreeRefreshQueue.submit(new FlowTreeRefreshQueue.Changes(flowSourceNames, flowRuntimeSourceChanged,
				flowCatalogSourceChanged, flowFrontendSourceChanged, revealSourcePath));
	}

	/**
	 * Reloads the tree of an object of the project that a writer saved outside the Project Explorer (a Flow added or
	 * updated, its inputs synchronized, sources written or removed), as ProjectExplorerView.reloadDatabaseObject did
	 * on the UI thread, but through the queue of the refreshes of the project: the projections the reload reads are
	 * made off the UI thread, the writes received meanwhile are merged into one pass, and the UI thread only updates
	 * its tree.
	 *
	 * @param written the object saved: the project when objects were added (its whole tree is reloaded), one of its
	 *        Flows, or null when only sources were written
	 * @param engineSources the kind of the sources written that the tree of the Flow engine shows, which is then
	 *        reloaded, as FlowSourceLayout.ChangeKind names it: "frontend" (pages, layouts, components: the caches of
	 *        the project frontend are invalidated), "catalog" (the data caches of every project), "runtime" (every
	 *        cache); null or empty for none
	 * @param refreshResources whether the resources of the project are refreshed first, off the UI thread (files
	 *        written outside the workspace)
	 * @param aroundReload given the reload, runs it on the UI thread (a writer noting the changed flag the reload
	 *        raises); the reload runs once, and still runs if the hook fails; null runs it as is
	 * @return whether the reload is queued; false for an object of another kind or of another project, for another
	 *         kind of sources, or for nothing to reload, which the caller handles itself
	 */
	public boolean reloadWrittenObject(DatabaseObject written, String engineSources, boolean refreshResources,
			Consumer<Runnable> aroundReload) {
		var runtime = false;
		var catalog = false;
		var frontend = false;
		switch (engineSources == null ? "" : engineSources.trim().toLowerCase(Locale.ROOT)) {
		case "" -> {
		}
		case "runtime" -> runtime = true;
		case "catalog" -> catalog = true;
		case "frontend" -> frontend = true;
		default -> {
			return false;
		}
		}
		Set<String> writtenFlowNames = Set.of();
		var writtenProject = false;
		if (written instanceof Project project) {
			if (!getName().equals(project.getName())) {
				return false;
			}
			writtenProject = true;
		} else if (written instanceof Flow flow) {
			var flowProject = flow.getProject();
			if (flowProject == null || !getName().equals(flowProject.getName())) {
				return false;
			}
			writtenFlowNames = Set.of(flow.getName());
		} else if (written != null) {
			return false;
		}
		var changes = new FlowTreeRefreshQueue.Changes(Set.of(), runtime, catalog, frontend, "", writtenFlowNames,
				writtenProject, refreshResources, aroundReload);
		if (changes.isEmpty()) {
			return false;
		}
		flowTreeRefreshQueue.submit(changes);
		return true;
	}

	/**
	 * One pass of the queue: the resources are refreshed, the caches invalidated and the trees projected here, off
	 * the UI thread; the UI thread then only compares and updates its tree, the Flow engine and the Flows answering
	 * their projection from their caches. The next pass starts once the UI part is over.
	 */
	private void refreshFlowVirtualTreePass(FlowTreeRefreshQueue.Changes changes, Runnable done) {
		var handedToUi = false;
		try {
			var project = getObject();
			if (changes.resources()) {
				// the changes of the resources come back through resourceChanged, as the next pass
				refreshResources();
			}
			if (changes.sourcesChanged()) {
				if (changes.runtime()) {
					FlowEngineBridge.clearCaches();
				} else if (changes.catalog() || !changes.flowNames().isEmpty()) {
					FlowEngineBridge.invalidateDataCaches();
				} else {
					// pages, layouts, components: the authoring answers of the project, read by their content, not the
					// data of every project, refreshed for each page an agent writes
					FlowEngineBridge.invalidateProjectFrontendCaches(project.getDirPath());
				}
				FlowStudioSupport.clearCatalogCache(project);
			}
			// every cache is cleared before the first projection: clearing the catalog of a Flow also drops the
			// projection of the Flow engine, which the UI thread would then make again in its reload
			var flows = new ArrayList<Flow>();
			for (var flowName : changes.flowNames()) {
				try {
					if (project.getSequenceByName(flowName) instanceof Flow flow) {
						FlowStudioSupport.clearCatalogCache(flow);
						flows.add(flow);
					}
				} catch (Exception e) {
				}
			}
			var writtenFlows = new ArrayList<Flow>();
			for (var flowName : changes.writtenFlowNames()) {
				try {
					if (project.getSequenceByName(flowName) instanceof Flow flow) {
						writtenFlows.add(flow);
					}
				} catch (Exception e) {
				}
			}
			var flowEngine = changes.engineTree() || changes.writtenProject() ? project.getFlowEngine() : null;
			if (flowEngine != null) {
				flowEngine.getFlowVirtualChildren();
			}
			var projected = new ArrayList<Flow>(flows);
			projected.addAll(writtenFlows);
			if (changes.writtenProject()) {
				// the reload of the whole project reads the tree of each of its Flows
				for (var sequence : project.getSequencesList()) {
					if (sequence instanceof Flow flow) {
						projected.add(flow);
					}
				}
			}
			for (var flow : projected) {
				try {
					flow.getFlowVirtualChildren();
				} catch (Exception e) {
				}
			}
			ConvertigoPlugin.asyncExec(() -> {
				try {
					var explorerView = getProjectExplorerView();
					var failure = FlowTreeRefreshQueue.reloadAround(changes.aroundReload(),
							() -> reloadFlowTrees(explorerView, project, flowEngine, flows, writtenFlows,
									changes.writtenProject()));
					if (failure != null) {
						ConvertigoPlugin.logException(failure, "Unable to refresh the tree of project \"" + getName() + "\".", false);
					}
					if (!changes.revealSourcePath().isBlank()) {
						explorerView.selectFlowAuthoringSource(getName(), changes.revealSourcePath());
					}
				} catch (Exception e) {
					ConvertigoPlugin.logException(e, "Unable to refresh Flow virtual tree for project \"" + getName() + "\".");
				} finally {
					done.run();
				}
			});
			handedToUi = true;
		} catch (Exception e) {
			ConvertigoPlugin.logException(e, "Unable to invalidate Flow runtime caches for project \"" + getName() + "\".");
		} finally {
			if (!handedToUi) {
				done.run();
			}
		}
	}

	/**
	 * The UI part of a pass, its projections read from the caches the pass filled. A written object is reloaded as
	 * ProjectExplorerView.reloadDatabaseObject does, its changed flag first, then refreshed; the whole project when
	 * objects were added or removed (a written Flow without a tree object yet), its reload holding the others.
	 */
	private void reloadFlowTrees(ProjectExplorerView explorerView, Project project, FlowEngine flowEngine,
			List<Flow> flows, List<Flow> writtenFlows, boolean writtenProject) {
		var projectTree = writtenProject;
		for (var flow : writtenFlows) {
			projectTree |= !(explorerView.findTreeObjectByUserObject(flow) instanceof DatabaseObjectTreeObject);
		}
		if (projectTree) {
			reloadObjectTree(explorerView, project);
			return;
		}
		if (flowEngine != null) {
			try {
				var treeObject = explorerView.findTreeObjectByUserObject(flowEngine);
				if (treeObject != null) {
					explorerView.reloadTreeObject(treeObject);
				}
			} catch (Exception e) {
				ConvertigoPlugin.logException(e, "Unable to refresh Flow virtual tree for project \"" + getName() + "\".");
			}
		}
		for (var flow : flows) {
			if (writtenFlows.contains(flow)) {
				continue;
			}
			try {
				var treeObject = explorerView.findTreeObjectByUserObject(flow);
				if (treeObject != null) {
					explorerView.reloadTreeObject(treeObject);
				}
			} catch (Exception e) {
			}
		}
		for (var flow : writtenFlows) {
			reloadObjectTree(explorerView, flow);
		}
	}

	private void reloadObjectTree(ProjectExplorerView explorerView, DatabaseObject databaseObject) {
		try {
			if (explorerView.findTreeObjectByUserObject(databaseObject) instanceof DatabaseObjectTreeObject treeObject) {
				treeObject.hasBeenModified(databaseObject.hasChanged);
				explorerView.reloadTreeObject(treeObject);
				explorerView.refreshTreeObject(treeObject);
			}
		} catch (Exception e) {
			ConvertigoPlugin.logException(e, "Unable to refresh the tree of \"" + databaseObject.getQName() + "\".", false);
		}
	}

	/** The files of the project written outside the workspace become its resources. */
	private void refreshResources() {
		try {
			var iProject = getIProject();
			if (iProject != null) {
				iProject.refreshLocal(IResource.DEPTH_INFINITE, null);
			}
		} catch (Exception e) {
			ConvertigoPlugin.logException(e, "Unable to refresh the resources of project \"" + getName() + "\".", false);
		}
	}

	public void refreshFlowVirtualTree(String sourcePath) {
		refreshFlowVirtualTree(sourcePath, false);
	}

	public void refreshFlowVirtualTree(String sourcePath, boolean reveal) {
		var path = sourcePath == null ? "" : sourcePath.replace('\\', '/');
		var flowSourceNames = new HashSet<String>();
		var changeKind = FlowSourceLayout.current().changeKind(path);
		if (changeKind == ChangeKind.FLOW && path.endsWith(".flow.js")) {
			var name = new File(path).getName();
			flowSourceNames.add(name.substring(0, name.length() - ".flow.js".length()));
		}
		var frontendSource = changeKind == ChangeKind.FRONTEND;
		refreshFlowVirtualTree(flowSourceNames, changeKind == ChangeKind.RUNTIME,
				changeKind == ChangeKind.CATALOG, frontendSource,
				reveal && frontendSource ? path : "");
	}

	@Override
	public void treeObjectAdded(TreeObjectEvent treeObjectEvent) {
		super.treeObjectAdded(treeObjectEvent);
		
		TreeObject treeObject = (TreeObject) treeObjectEvent.getSource();
		if (treeObject instanceof DatabaseObjectTreeObject) {
			DatabaseObject databaseObject = (DatabaseObject) treeObject.getObject();
			
			if (databaseObject instanceof CouchDbConnector) {
				CouchDbConnector couchDbConnector = (CouchDbConnector) databaseObject;
				if (couchDbConnector.bNew) {
					Engine.execute(() -> {
						CouchDbManager.syncDocument(couchDbConnector);
					});
				}
			}
			
			if (databaseObject instanceof JsonIndex) {
				JsonIndex jsonIndex = (JsonIndex) databaseObject;
				if (jsonIndex.bNew && jsonIndex.getConnector() != null) {
					Engine.execute(() -> {
						CouchDbManager.syncDocument(jsonIndex.getConnector());
					});
				}
			}
			
			if (this.equals(treeObject.getProjectTreeObject())) {
				boolean isCopy = treeObjectEvent.oldValue != null;
				if (!isCopy) {
					checkMissingProjects();
				}
				
				Engine.theApp.schemaManager.clearCache(getName());
			}
		}
	}
	
	@Override
	public void treeObjectRemoved(TreeObjectEvent treeObjectEvent) {
		super.treeObjectRemoved(treeObjectEvent);
		
		TreeObject treeObject = (TreeObject) treeObjectEvent.getSource();
		if (!(treeObject.equals(this)) && (treeObject.getParents().contains(this))) {
			if (treeObject instanceof DatabaseObjectTreeObject) {
				DatabaseObject databaseObject = (DatabaseObject)treeObject.getObject();
				String dboName = databaseObject.getName();
				
				// Case of a connector deletion
				if (databaseObject instanceof Connector) {
					// connector in this project
					if (treeObject.getProjectTreeObject().equals(this)) {
						String path = Project.XSD_FOLDER_NAME +"/"
									+ Project.XSD_INTERNAL_FOLDER_NAME;
						
						IFolder parentFolder = getProjectTreeObject().getFolder(path);
						IFolder folder = parentFolder.getFolder(dboName);
						if (folder.exists()) {
							IPath folderPath = folder.getLocation().makeAbsolute();
							try {
								// delete folder
								folder.delete(true, null);
								
								// refresh folder
								parentFolder.refreshLocal(IResource.DEPTH_ONE, null);
							} catch (Exception e) {
								ConvertigoPlugin.logWarning(e, "Could not delete folder \""+ folderPath +"\"!");
							}
						}
					}
				}
				// Case of a transaction deletion
				else if (databaseObject instanceof Transaction) {
					// transaction in this project
					if (treeObject.getProjectTreeObject().equals(this)) {
						String path = Project.XSD_FOLDER_NAME +"/"
									+ Project.XSD_INTERNAL_FOLDER_NAME;
						
						ConnectorTreeObject cto = ((TransactionTreeObject)treeObject).getConnectorTreeObject();
						IFolder parentFolder = getProjectTreeObject().getFolder(path).getFolder(cto.getName());
						IFile file = parentFolder.getFile(dboName+".xsd");
						if (file.exists()) {
							IPath filePath = file.getLocation().makeAbsolute();
							try {
								// delete file
								file.delete(true, null);
								
								// refresh folder
								parentFolder.refreshLocal(IResource.DEPTH_ONE, null);
							} catch (Exception e) {
								ConvertigoPlugin.logWarning(e, "Could not delete file \""+ filePath +"\"!");
							}
						}
					}
				}
				else if (databaseObject instanceof ProjectSchemaReference) {
					checkMissingProjects(false);
				}
				
				// Clear schema cache
				if (this.equals(treeObject.getProjectTreeObject())) {
					Engine.theApp.schemaManager.clearCache(getName());
				}
			}
		}
	}

	@Override
	public void treeObjectPropertyChanged(TreeObjectEvent treeObjectEvent) {
		super.treeObjectPropertyChanged(treeObjectEvent);
		
		TreeObject treeObject = (TreeObject)treeObjectEvent.getSource();
		if (treeObject instanceof DatabaseObjectTreeObject) {
			DatabaseObject databaseObject = (DatabaseObject)treeObject.getObject();
			String propertyName = treeObjectEvent.propertyName;
			propertyName = ((propertyName == null) ? "":propertyName);
			
			// Case of a bean name has changed
			if (propertyName.equals("name")) {
				handlesBeanNameChanged(treeObjectEvent);
			}
			// Case wsdlStyle of this project has changed
			else if (propertyName.equals("wsdlStyle")) {
				if (databaseObject.equals(getObject())) {
					//TODO: remove this property
				}
			}
			// Case schemaElementForm of this project has changed
			else if (propertyName.equals("schemaElementForm")) {
				if (databaseObject.equals(getObject())) {
					updateTransactionSchemas();
				}
			}
			// Case namespaceUri of a project has changed
			else if (propertyName.equals("namespaceUri")) {
				if (databaseObject.equals(getObject())) {
					updateTransactionSchemas();
				}
			}
			// Case of a requestable changed its WS exposition
			else if (propertyName.equals("accessibility")) {
				// Nothing to do
			}
			
			if (this.equals(treeObject.getProjectTreeObject())) {
				if ((databaseObject instanceof RequestableStep && propertyName.startsWith("source"))
						|| (databaseObject instanceof ProjectSchemaReference && propertyName.equals("projectName"))
						|| (treeObject instanceof INamedSourceSelectorTreeObject && 
								((INamedSourceSelectorTreeObject)treeObject).getNamedSourceSelector().isNamedSource(propertyName))
				) {
					checkMissingProjects();
				}
			}
			
			// Clear schema cache
			if (this.equals(treeObject.getProjectTreeObject())) {
				Engine.theApp.schemaManager.clearCache(getName());
			}	
		}
	}
	
	private void updateTransactionSchemas() {
		for (Connector connector: getObject().getConnectorsList()) {
			for (Transaction transaction: connector.getTransactionsList()) {
				synchronized (transaction) {
					transaction.updateSchemaToFile();
				}
			}
		}
		Engine.theApp.schemaManager.clearCache(getName());
	}
	
	private void handlesBeanNameChanged(TreeObjectEvent treeObjectEvent) {
		DatabaseObjectTreeObject treeObject = (DatabaseObjectTreeObject) treeObjectEvent.getSource();
		DatabaseObject databaseObject = (DatabaseObject) treeObject.getObject();
		
		if (!databaseObject.getProject().equals(getObject())) {
			Engine.theApp.schemaManager.clearCache(getName());
		}
	}
	
	public void launchEditor(String editorType) {
	}
	
	public List<String> getMissingTargetProjectList() {
		List<String> missingList = new ArrayList<String>();
		Project p = getObject();
		for (Sequence s: p.getSequencesList()) {
			checkForImports(missingList, s.getSteps());
		}
		return missingList;
	}

	private void checkForImports(List<String> missingList, List<Step> steps) {
		String targetProjectName;
		for (Step step: steps) {
			if (step instanceof StepWithExpressions) {
				checkForImports(missingList, ((StepWithExpressions)step).getSteps());
			}
			else {
				if (step instanceof TransactionStep) {
					TransactionStep transactionStep = ((TransactionStep)step);
					targetProjectName = transactionStep.getProjectName();
					if (!targetProjectName.equals(getName())) {
						try {
							transactionStep.getSequence().getLoadedProject(targetProjectName);
						} catch (EngineException e) {
							if (!missingList.contains(targetProjectName))
								missingList.add(targetProjectName);
						}
					}
				}
				else if (step instanceof SequenceStep) {
					SequenceStep sequenceStep = ((SequenceStep)step);
					targetProjectName = sequenceStep.getProjectName();
					if (!targetProjectName.equals(getName())) {
						try {
							sequenceStep.getSequence().getLoadedProject(targetProjectName);
						} catch (EngineException e) {
							if (!missingList.contains(targetProjectName))
								missingList.add(targetProjectName);
						}
					}
				}
			}
		}
	}
	
	public void openConnectorEditor(Connector connector) {
		IWorkbenchPage activePage = PlatformUI
										.getWorkbench()
										.getActiveWorkbenchWindow()
										.getActivePage();
		if (activePage != null) {
			if (connector != null) {
				try {
					activePage.openEditor(new ConnectorEditorInput(connector),
							"com.twinsoft.convertigo.eclipse.editors.connector.ConnectorEditor");
				}
				catch(PartInitException e) {
					ConvertigoPlugin.logException(e, "Error while loading the connector editor '" + connector.getName() + "'");
				}
			}
		}
	}
	
	public ConnectorEditor getConnectorEditor(Connector connector) {
		ConnectorEditor connectorEditor = null;
		IWorkbenchPage activePage = PlatformUI
										.getWorkbench()
										.getActiveWorkbenchWindow()
										.getActivePage();
		if (activePage != null) {
			if (connector != null) {
				IEditorReference[] editorRefs = activePage.getEditorReferences();
				for (int i=0;i<editorRefs.length;i++) {
					IEditorReference editorRef = (IEditorReference)editorRefs[i];
					try {
						IEditorInput editorInput = editorRef.getEditorInput();
						if ((editorInput != null) && (editorInput instanceof ConnectorEditorInput)) {
							if (((ConnectorEditorInput)editorInput).is(connector)) {
								connectorEditor = (ConnectorEditor)editorRef.getEditor(true);
								break;
							}
						}
					}
					catch(PartInitException e) {
						ConvertigoPlugin.logException(e, "Error while retrieving the connector editor '" + editorRef.getName() + "'");
					}
				}
			}
		}
		return connectorEditor;
	}

	public SequenceEditor getSequenceEditor(Sequence sequence) {
		SequenceEditor sequenceEditor = null;
		IWorkbenchPage activePage = PlatformUI
										.getWorkbench()
										.getActiveWorkbenchWindow()
										.getActivePage();
		if (activePage != null) {
			if (sequence != null) {
				IEditorReference[] editorRefs = activePage.getEditorReferences();
				for (int i=0;i<editorRefs.length;i++) {
					IEditorReference editorRef = (IEditorReference)editorRefs[i];
					try {
						IEditorInput editorInput = editorRef.getEditorInput();
						if ((editorInput != null) && (editorInput instanceof SequenceEditorInput)) {
							if (((SequenceEditorInput)editorInput).is(sequence)) {
								sequenceEditor = (SequenceEditor)editorRef.getEditor(true);
								break;
							}
						}
					}
					catch(PartInitException e) {
						ConvertigoPlugin.logException(e, "Error while retrieving the sequence editor '" + editorRef.getName() + "'");
					}
				}
			}
		}
		return sequenceEditor;
	}

	public void closeAllEditors() {
		closeAllEditors(true);
	}

	private static final Semaphore unsavedCopies = new Semaphore(Integer.MAX_VALUE);

	/** Waits for the end of the copies of {@link #keepUnsavedChanges()} in progress, 30 seconds at most. */
	public static void awaitUnsavedCopies() {
		try {
			if (unsavedCopies.tryAcquire(Integer.MAX_VALUE, 30, TimeUnit.SECONDS)) {
				unsavedCopies.release(Integer.MAX_VALUE);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	/**
	 * The Engine replaced this project, by a deployment or a service: keep its unsaved changes in a folder and tell
	 * where, without a dialog that would hold the one who deploys.
	 */
	public void keepUnsavedChanges() {
		Project project = getObject();
		boolean changed = hasChanged();
		boolean[] allKept = { true };
		Map<String, String> texts = new HashMap<>();
		IWorkbenchWindow window = PlatformUI.getWorkbench().getActiveWorkbenchWindow();
		IWorkbenchPage page = window != null ? window.getActivePage() : null;
		if (page != null) {
			for (var editor : page.getDirtyEditors()) {
				if (editor.getEditorInput() instanceof FileEditorInput input
						&& input.getFile().getFullPath().segment(0).equals(project.getName())) {
					String file = input.getFile().getProjectRelativePath().toString();
					try {
						texts.put(file, Adapters.adapt(editor, ITextEditor.class).getDocumentProvider().getDocument(input).get());
					} catch (Exception e) {
						allKept[0] = false;
						ConvertigoPlugin.logException(e, "Unable to keep the unsaved text of " + file, false);
					}
				}
			}
		}
		// the sources of the Flows not saved yet are not in the project itself
		Map<String, String> sources = new HashMap<>();
		try {
			sources.putAll(FlowWorkingCopies.of(project));
		} catch (Exception e) {
			allKept[0] = false;
			ConvertigoPlugin.logException(e, "Unable to keep the unsaved Flow sources of " + project.getName(), false);
		}
		if (!changed && sources.isEmpty() && texts.isEmpty() && allKept[0]) {
			return;
		}
		String folder = DatabaseObjectsManager.UNSAVED_FOLDER + "/" + new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
		// not in the UI thread, a big project takes seconds: nothing else uses its replaced objects any more
		unsavedCopies.acquireUninterruptibly();
		Engine.execute(() -> {
			try {
				File dir = new File(project.getDirFile(), folder);
				try {
					if (changed || !sources.isEmpty()) {
						// not an export, which would also write the files of the project just deployed
						dir.mkdirs();
						YamlConverter.writeYaml(BeansDefaultValues.shrinkProject(CarUtils.exportProjectDocument(project)),
								new File(dir, "c8oProject.yaml"), new File(dir, "_c8oProject"));
					}
				} catch (Exception e) {
					allKept[0] = false;
					ConvertigoPlugin.logException(e, "Unable to keep the unsaved project " + project.getName(), false);
				}
				try {
					FlowWorkingCopies.write(sources, new File(dir, "editors"));
				} catch (Exception e) {
					allKept[0] = false;
					ConvertigoPlugin.logException(e, "Unable to keep the unsaved Flow sources of " + project.getName(), false);
				}
				for (var text : texts.entrySet()) {
					try {
						var file = dir.toPath().resolve("editors/" + text.getKey());
						Files.createDirectories(file.getParent());
						Files.writeString(file, text.getValue());
					} catch (Exception e) {
						allKept[0] = false;
						ConvertigoPlugin.logException(e, "Unable to keep the unsaved text of " + text.getKey(), false);
					}
				}
				String title = "Project \"" + project.getName() + "\" replaced";
				String message = "Your unsaved changes " + (allKept[0] ? "are" : "could not all be") + " kept in its folder\n" + folder;
				ConvertigoPlugin.logWarning(null, title + ". " + message, false);
				ConvertigoPlugin.asyncExec(() -> NotificationPopup.forDisplay(Display.getDefault()).title(title, true).text(message).delay(0).open());
			} finally {
				unsavedCopies.release();
			}
		});
	}

	@Override
	public void closeAllEditors(boolean save) {
		Project project = getObject();
		IWorkbenchWindow workbenchWindow = PlatformUI.getWorkbench().getActiveWorkbenchWindow();
		IWorkbenchPage activePage = workbenchWindow != null ? workbenchWindow.getActivePage() : null;
		
		if (activePage != null) {
			IEditorReference[] editorRefs = activePage.getEditorReferences();
			for (int i=0;i<editorRefs.length;i++) {
				IEditorReference editorRef = (IEditorReference)editorRefs[i];
				try {
					IEditorInput editorInput = editorRef.getEditorInput();
					if (editorInput != null) {
						// close connector editor
						if (editorInput instanceof ConnectorEditorInput) {
							if (((ConnectorEditorInput)editorInput).is(project)) {
								closeEditor(activePage, editorRef, save);
							}
						}
						// close sequence editors
						else if (editorInput instanceof SequenceEditorInput) {
							if (((SequenceEditorInput) editorInput).is(project)) {
								closeEditor(activePage, editorRef, save);
							}
						}
						// close js editors
						else if (editorInput instanceof JScriptEditorInput) {
							DatabaseObject dbo = ((JScriptEditorInput) editorInput).getJScriptContainer().getDatabaseObject();
							if (dbo != null && project.equals(dbo.getProject())) {
								closeEditor(activePage, editorRef, save);
							}
						}						
						// close trace editors
						else if (editorInput instanceof TraceFileEditorInput) {
							if (((TraceFileEditorInput)editorInput).getConnector().getProject().equals(project)) {
								closeEditor(activePage, editorRef, save);
							}
						}
						// close other file editors
						else if (editorInput instanceof FileEditorInput) {
							IPath fullpath = ((FileEditorInput)editorInput).getFile().getFullPath();
							if (fullpath.toString().replaceFirst("/(.*?)/.*", "$1").equals(project.getName())) {
								closeEditor(activePage, editorRef, save);
							}
						}
						else if (editorInput instanceof com.twinsoft.convertigo.eclipse.editors.mobile.ApplicationComponentEditorInput) {
							com.twinsoft.convertigo.eclipse.editors.mobile.ApplicationComponentEditorInput acei = GenericUtils.cast(editorInput);
							if (acei.getApplication().getProject().equals(project)) {
								closeEditor(activePage, editorRef, save);
							}
						}
						else if (editorInput instanceof com.twinsoft.convertigo.eclipse.editors.ngx.ApplicationComponentEditorInput) {
							com.twinsoft.convertigo.eclipse.editors.ngx.ApplicationComponentEditorInput acei = GenericUtils.cast(editorInput);
							if (acei.getApplication().getProject().equals(project)) {
								closeEditor(activePage, editorRef, save);
							}
						}
					}
				}
				catch(PartInitException e) {
					ConvertigoPlugin.logException(e, "Error while retrieving the editor '" + editorRef.getName() + "'");
				}
			}
		}
	}
	
	private boolean closeEditor(IWorkbenchPage activePage, IEditorReference editorRef, boolean save) {
		if ((activePage != null) && (editorRef != null)) {
			try {
				return activePage.closeEditor(editorRef.getEditor(false), save);
			}
			catch (Exception e) {
				return false;
			}
		}
		return true;
	}
	
	
	
	public void closeConnectorEditors(Connector connector) {
		IWorkbenchPage activePage = PlatformUI
										.getWorkbench()
										.getActiveWorkbenchWindow()
										.getActivePage();
		if (activePage != null) {
			if (connector != null) {
				IEditorReference[] editorRefs = activePage.getEditorReferences();
				for (int i=0;i<editorRefs.length;i++) {
					IEditorReference editorRef = (IEditorReference)editorRefs[i];
					try {
						IEditorInput editorInput = editorRef.getEditorInput();
						if ((editorInput != null) && (editorInput instanceof ConnectorEditorInput)) {
							if (((ConnectorEditorInput)editorInput).is(connector)) {
								activePage.closeEditor(editorRef.getEditor(false),true);
								break;
							}
						}
					}
					catch(PartInitException e) {
						ConvertigoPlugin.logException(e, "Error while retrieving the connector editor '" + editorRef.getName() + "'");
					}
				}
			}
		}
	}

	public void closeSequenceEditors(Sequence sequence) {
		IWorkbenchPage activePage = PlatformUI
										.getWorkbench()
										.getActiveWorkbenchWindow()
										.getActivePage();
		if (activePage != null) {
			if (sequence != null) {
				IEditorReference[] editorRefs = activePage.getEditorReferences();
				for (int i=0;i<editorRefs.length;i++) {
					IEditorReference editorRef = (IEditorReference)editorRefs[i];
					try {
						IEditorInput editorInput = editorRef.getEditorInput();
						if ((editorInput != null) && (editorInput instanceof SequenceEditorInput)) {
							if (((SequenceEditorInput)editorInput).is(sequence)) {
								activePage.closeEditor(editorRef.getEditor(false),true);
								break;
							}
						}
					}
					catch(PartInitException e) {
						ConvertigoPlugin.logException(e, "Error while retrieving the sequence editor '" + editorRef.getName() + "'");
					}
				}
			}
		}
	}
	
	public IProject getIProject() {
		if(iProject==null || !(getName()!=iProject.getName())){
			try{
				iProject = ConvertigoPlugin.getDefault().getProjectPluginResource(getName());
			}catch (Exception e) {
				ConvertigoPlugin.logException(e, "Error in getProject");
			}
		}
		return iProject;
	}
	
	public IFile getFile(String name) {
		return getIProject().getFile(name);
	}
	
	public IFolder getFolder(String name) {
		return getIProject().getFolder(name);
	}
	
	@Override
	protected ICellEditorValidator getValidator(String propertyName) {
		if ("namespaceUri".equals(propertyName))
			return new NamespaceUriValidator();
		return super.getValidator(propertyName);
	} 
	
	public void checkMissingProjects() {
		checkMissingProjects(true);
	}
	
	private void checkMissingProjects(final boolean doReload) {
		synchronized (this) {
			if (isCheckMissingProjects) {
				return;
			}
			isCheckMissingProjects = true;
		}

		final Project project = getObject();
		Job.create("Check missing project for " + project.getName(), (monitor) -> {
			try {
				final Set<String> missingProjects = project.getMissingProjects().keySet();
				final Set<String> missingProjectReferences = project.getMissingProjectReferences().keySet();

				if (!missingProjects.isEmpty() || !missingProjectReferences.isEmpty()) {
					List<String> allProjects = Engine.theApp.databaseObjectsManager.getAllProjectNamesList(true);
					for (Iterator<String> i = missingProjects.iterator() ; i.hasNext(); ) {
						String targetProjectName = i.next();
						if (allProjects.contains(targetProjectName)) {
							Display.getDefault().syncExec(() -> {
								try {
									ProjectExplorerView pev = getProjectExplorerView();
									TreeObject obj = pev.getProjectRootObject(targetProjectName);
									if (obj != null && obj instanceof UnloadedProjectTreeObject) {
										// opened for a project that needs it, maybe loaded from outside: no dialog
										pev.loadProject(((UnloadedProjectTreeObject) obj), false, false);
										i.remove();
									}
								} catch (Exception e) {
									Engine.logStudio.warn("Failed to open \"" + targetProjectName + "\"", e);
								}
							});
						}
					}

					Map<String, ProjectUrlParser> refToImport = new HashMap<>();
					for (Reference ref: project.getReferenceList()) {
						if (ref instanceof ProjectSchemaReference) {
							ProjectSchemaReference prjRef = (ProjectSchemaReference) ref;
							if (missingProjects.contains(prjRef.getParser().getProjectName()) && prjRef.getParser().isValid()) {
								refToImport.put(prjRef.getParser().getProjectName(), prjRef.getParser());
							}
						}
					}

					if (!refToImport.isEmpty()) {
						Engine.execute(() -> {
							boolean loaded = false;
							for (ProjectUrlParser parser: refToImport.values()) {
								try {
									loaded |= Engine.theApp.referencedProjectManager.importProject(parser) != null;
								} catch (Exception e) {
									Engine.logStudio.warn("Failed to load '" + parser.getProjectName() + "'", e);
								}
							}
							if (loaded) {
								Engine.theApp.fireMigrationFinished(new EngineEvent(""));
							}
						});
						return;
					}

					String message = "For \"" + project.getName() + "\" project :\n";

					for (String targetProjectName: missingProjects) {
						message += "  > The project \"" + targetProjectName + "\" is missing\n";
					}

					for (String targetProjectName: missingProjectReferences) {
						message += "  > The reference to project \"" + targetProjectName + "\" is missing\n";
					}

					message += "\nPlease create missing reference(s) and import missing project(s), or correct your project.";

					if (!missingProjectReferences.isEmpty()) {
						final String msg = message;
						final String warn = message;
						Display.getDefault().syncExec(() -> {
							CustomDialog customDialog = new CustomDialog(
									null,
									"Project references",
									msg + "\n\nDo you want to automatically add reference objects ?",
									670, 250,
									new ButtonSpec("Always", true),
									new ButtonSpec("Never", false));
							
							String autoCreate = ConvertigoPlugin.getProperty(ConvertigoPlugin.PREFERENCE_AUTO_CREATE_PROJECT_REFERENCE);
							int response = autoCreate.isEmpty() ? customDialog.open() : (autoCreate.equalsIgnoreCase("true") ? 0 : 1);
							
							ConvertigoPlugin.setProperty(ConvertigoPlugin.PREFERENCE_AUTO_CREATE_PROJECT_REFERENCE, response == 0 ? "true" : "false");
							if (response == 0) {
								for (String targetProjectName: missingProjectReferences) {
									try {
										ProjectSchemaReference reference = new ProjectSchemaReference();
										String projectName = targetProjectName;
										reference.setName(targetProjectName + "_reference");
										projectName = ProjectUrlParser.getUrl(projectName);
										reference.setProjectName(projectName);
										reference.hasChanged = true;
										project.add(reference);
									} catch (Exception e) {
										ConvertigoPlugin.logException(e, "failed to add a reference to '" + targetProjectName + "'");
									}
								}
								
								try {
									if (doReload || autoCreate.isEmpty()) {
										ProjectExplorerView pev = getProjectExplorerView();
										pev.reloadTreeObject(ProjectTreeObject.this);
									}
								} catch (Exception e) {
									e.printStackTrace();
								}
								
								hasBeenModified(true);
							} else {
								Engine.logBeans.warn(warn);
							}
						});
					} else if (!missingProjects.isEmpty()) {
						ConvertigoPlugin.warningMessageBox(message);
					}
				}
			} finally {
				isCheckMissingProjects = false;
			}
		}).schedule(5000);
	}

	/** Clear displayed projections too: they are not necessarily visited by XML export. */
	private static void clearSavedTreeState(TreeObject node) {
		if (node instanceof DatabaseObjectTreeObject databaseTreeObject) {
			databaseTreeObject.markAsChanged(false);
		}
		if (node instanceof TreeParent parent) {
			for (var child : parent.getChildren()) {
				clearSavedTreeState(child);
			}
		}
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	public Object getAdapter(Class adapter) {
		Object obj = super.getAdapter(adapter);
		
		if (obj == null) {
			obj = getIProject();
			if (obj != null && !adapter.isAssignableFrom(IProject.class)) {
				obj = ((IProject) obj).getAdapter(adapter);
			}
		}
		
		return obj;
	}

	@Override
	public void setParent(TreeParent parent) {
		super.setParent(parent);
		if (parent == null) {
			Engine.execute(() -> {
				try {
					Thread.sleep(5000);
				} catch (InterruptedException e) {
				}
				setObject(null);
			});
		}
	}
}
