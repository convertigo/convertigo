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

package com.twinsoft.convertigo.eclipse.preferences;

import java.io.File;

import org.eclipse.jface.preference.BooleanFieldEditor;
import org.eclipse.jface.preference.IntegerFieldEditor;
import org.eclipse.jface.preference.PreferencePage;
import org.eclipse.jface.preference.StringFieldEditor;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Group;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;

import com.twinsoft.convertigo.eclipse.ConvertigoPlugin;
import com.twinsoft.convertigo.eclipse.ExperimentalFeatures;
import com.twinsoft.convertigo.eclipse.views.assistant.AssistantView;
import com.twinsoft.convertigo.eclipse.views.marketplace.MarketplaceView;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.StudioPreferences;
import com.twinsoft.convertigo.engine.flow.FlowEngineBridge;
import com.twinsoft.convertigo.engine.util.RequiredProjects;
import org.eclipse.swt.widgets.Button;

public class StudioPreferencePage extends PreferencePage implements IWorkbenchPreferencePage {

	private ComboFieldEditor comboLevel = null;
	private BooleanFieldEditor cbHighlight = null;
	private BooleanFieldEditor cbIgnoreNews = null;
	private BooleanFieldEditor cbShowEngineOnConsole = null;
	private BooleanFieldEditor cbEngineLoadAllProjects = null;
	private BooleanFieldEditor cbAutoOpenDefaultConnector;
	private BooleanFieldEditor cbAutoCreateProjectReference = null;
	private BooleanFieldEditor cbAutoCreateProjectGitRepository = null;
	private BooleanFieldEditor cbAutoUpdateReadme = null;
	private BooleanFieldEditor cbBrowserOffscreen = null;
	private BooleanFieldEditor cbExperimentalFeatures = null;
	private Button cbAutoBuildProdWhileEditing = null;
//	private BooleanFieldEditor cbUseSystemFlowViewer = null;
	private IntegerFieldEditor intTracePlayerPort = null;
	private StringFieldEditor localBuildAdditionalPath = null;
	private StringFieldEditor localBuildFolder = null;
	private StringFieldEditor mobileBuilderThreshold = null;
	private StringFieldEditor assistantUrl = null;
	private StringFieldEditor marketplaceUrl = null;
	
	public StudioPreferencePage() {
		super();
		setDescription("Studio Settings");
	}
	
	public void init(IWorkbench workbench) {
		//Initialize the preference store we wish to use
		setPreferenceStore(ConvertigoPlugin.getDefault().getPreferenceStore());
	}
	
	protected Control createContents(Composite parent) {
		Composite top = new Composite(parent, SWT.NONE);
		top.setLayout(new GridLayout(1, false));
		
		// General options
		Group groupGeneral = new Group(top, SWT.SHADOW_IN);
		groupGeneral.setText("General options");
		groupGeneral.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
	
		intTracePlayerPort = new IntegerFieldEditor(
				ConvertigoPlugin.PREFERENCE_TRACEPLAYER_PORT,
				"Trace player listening port", groupGeneral);
		intTracePlayerPort.setPage(this);
		intTracePlayerPort.setPreferenceStore(getPreferenceStore());
		intTracePlayerPort.load();
		
		cbHighlight = new BooleanFieldEditor(
				ConvertigoPlugin.PREFERENCE_TREE_HIGHLIGHT_DETECTED,
				"Highlight detected objects in tree", groupGeneral);
		cbHighlight.setPage(this);
		cbHighlight.setPreferenceStore(getPreferenceStore());
		cbHighlight.load();
				
		cbIgnoreNews = new BooleanFieldEditor(
				ConvertigoPlugin.PREFERENCE_IGNORE_NEWS,
				"Automatically dismiss the splashscreen", groupGeneral);
		cbIgnoreNews.setPage(this);
		cbIgnoreNews.setPreferenceStore(getPreferenceStore());
		cbIgnoreNews.load();

		cbBrowserOffscreen = new BooleanFieldEditor(
				ConvertigoPlugin.PREFERENCE_BROWSER_OFFSCREEN,
				"Offscreen render for browsers (solve blank browser in VM)", groupGeneral);
		cbBrowserOffscreen.setPage(this);
		cbBrowserOffscreen.setPreferenceStore(getPreferenceStore());
		cbBrowserOffscreen.load();

		cbShowEngineOnConsole = new BooleanFieldEditor(
				ConvertigoPlugin.PREFERENCE_SHOW_ENGINE_INTO_CONSOLE,
				"Show Engine logs into Console view", groupGeneral);
		cbShowEngineOnConsole.setPage(this);
		cbShowEngineOnConsole.setPreferenceStore(getPreferenceStore());
		cbShowEngineOnConsole.load();

		cbEngineLoadAllProjects = new BooleanFieldEditor(
				ConvertigoPlugin.PREFERENCE_ENGINE_LOAD_ALL_PROJECTS,
				"Engine loads all projects even if closed", groupGeneral);
		cbEngineLoadAllProjects.setPage(this);
		cbEngineLoadAllProjects.setPreferenceStore(getPreferenceStore());
		cbEngineLoadAllProjects.load();

		cbAutoOpenDefaultConnector = new BooleanFieldEditor(
				ConvertigoPlugin.PREFERENCE_AUTO_OPEN_DEFAULT_CONNECTOR,
				"Auto open editor of a default connector", groupGeneral);
		cbAutoOpenDefaultConnector.setPage(this);
		cbAutoOpenDefaultConnector.setPreferenceStore(getPreferenceStore());
		cbAutoOpenDefaultConnector.load();

		cbAutoCreateProjectReference = new BooleanFieldEditor(
				ConvertigoPlugin.PREFERENCE_AUTO_CREATE_PROJECT_REFERENCE,
				"Auto create missing project reference", groupGeneral);
		cbAutoCreateProjectReference.setPage(this);
		cbAutoCreateProjectReference.setPreferenceStore(getPreferenceStore());
		cbAutoCreateProjectReference.load();
		
		cbAutoCreateProjectGitRepository = new BooleanFieldEditor(
				ConvertigoPlugin.PREFERENCE_AUTO_CREATE_PROJECT_GIT_REPOSITORY,
				"Auto create project Git repository", groupGeneral);
		cbAutoCreateProjectGitRepository.setPage(this);
		cbAutoCreateProjectGitRepository.setPreferenceStore(getPreferenceStore());
		cbAutoCreateProjectGitRepository.load();
		
		cbAutoUpdateReadme = new BooleanFieldEditor(
				ConvertigoPlugin.PREFERENCE_AUTO_UPDATE_README,
				"Auto update Readme on save", groupGeneral);
		cbAutoUpdateReadme.setPage(this);
		cbAutoUpdateReadme.setPreferenceStore(getPreferenceStore());
		cbAutoUpdateReadme.load();
		// without this library, no application is built while editing: the option would change nothing
		if (RequiredProjects.isLoaded(FlowEngineBridge.ENGINE_PROJECT)) {
			cbAutoBuildProdWhileEditing = new Button(groupGeneral, SWT.CHECK);
			cbAutoBuildProdWhileEditing.setText("Build the production app while editing (when dev mode is running)");
			cbAutoBuildProdWhileEditing.setSelection(StudioPreferences.autoBuildProdWhileEditing());
		}

		cbExperimentalFeatures = new BooleanFieldEditor(
				ConvertigoPlugin.PREFERENCE_EXPERIMENTAL_FEATURES,
				"Show new experimental features (web Studio, native JSON sequences, native JSON steps, JSON path sources)", groupGeneral);
		cbExperimentalFeatures.setPage(this);
		cbExperimentalFeatures.setPreferenceStore(getPreferenceStore());
		cbExperimentalFeatures.load();
		
		// Diagnostics
		Group groupDiagnostics = new Group(top, SWT.SHADOW_IN);
		groupDiagnostics.setText("Diagnostics");

		comboLevel = new ComboFieldEditor(
							ConvertigoPlugin.PREFERENCE_LOG_LEVEL,
							"Trace level", 
							new String[][] {
								{ "Errors", "0" },
								{ "Exceptions", "1" },
								{ "Warnings", "2" },
								{ "Messages", "3" },
								{ "Debug", "4" },
								{ "Debug+", "5" },
								{ "Debug++", "6" }
							},
							groupDiagnostics);
		
		comboLevel.setPage(this);
		comboLevel.setPreferenceStore(getPreferenceStore());
		comboLevel.load();

		Group groupLocalBuild = new Group(top, SWT.SHADOW_IN);
		groupLocalBuild.setText("Local Build");
		groupLocalBuild.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
		localBuildAdditionalPath = new StringFieldEditor(
				ConvertigoPlugin.PREFERENCE_LOCAL_BUILD_ADDITIONAL_PATH,
				"Additional PATH (folders separated by '" + File.pathSeparator + "')", groupLocalBuild);
		localBuildAdditionalPath.setPage(this);
		localBuildAdditionalPath.setPreferenceStore(getPreferenceStore());
		localBuildAdditionalPath.load();
		

		localBuildFolder = new StringFieldEditor(
				ConvertigoPlugin.PREFERENCE_LOCAL_BUILD_FOLDER,
				"Local Build Folder (where cordova will build applications)", groupLocalBuild);
		localBuildFolder.setPage(this);
		localBuildFolder.setPreferenceStore(getPreferenceStore());
		localBuildFolder.load();
		
		mobileBuilderThreshold = new StringFieldEditor(
				ConvertigoPlugin.PREFERENCE_MOBILE_BUILDER_THRESHOLD,
				"Mobile Builder Threshold (in ms, delay before compilation starts when an application is modified)", groupLocalBuild);
		mobileBuilderThreshold.setPage(this);
		mobileBuilderThreshold.setPreferenceStore(getPreferenceStore());
		mobileBuilderThreshold.load();
		if (mobileBuilderThreshold.getStringValue().isEmpty()) {
			mobileBuilderThreshold.setStringValue(Integer.toString(ConvertigoPlugin.getMobileBuilderThreshold()));
		}
		mobileBuilderThreshold.setEmptyStringAllowed(false);
		

		
		assistantUrl = new StringFieldEditor(
				ConvertigoPlugin.PREFERENCE_ASSISTANT_URL,
				"Assistant View URL (absolute or relative to Convertigo URL; save empty to restore the default value)", groupLocalBuild);
		assistantUrl.setPage(this);
		assistantUrl.setPreferenceStore(getPreferenceStore());
		assistantUrl.load();
		if (assistantUrl.getStringValue().isEmpty()) {
			assistantUrl.setStringValue(AssistantView.STARTUP_URL);
		}

		marketplaceUrl = new StringFieldEditor(
				ConvertigoPlugin.PREFERENCE_MARKETPLACE_URL,
				"Marketplace View URL (absolute or relative to Convertigo URL; save empty to restore the default value)", groupLocalBuild);
		marketplaceUrl.setPage(this);
		marketplaceUrl.setPreferenceStore(getPreferenceStore());
		marketplaceUrl.load();
		if (marketplaceUrl.getStringValue().isEmpty()) {
			marketplaceUrl.setStringValue(MarketplaceView.STARTUP_URL);
		}
		
		/*
		Group groupSystemProject = new Group(top, SWT.SHADOW_IN);
		groupSystemProject.setText("System projects");
		groupSystemProject.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
		
		cbUseSystemFlowViewer = new BooleanFieldEditor(
				ConvertigoPlugin.PREFERENCE_USE_SYSTEM_FLOWVIEWER,
				"Use System FlowViewer", groupSystemProject);
		cbUseSystemFlowViewer.setPage(this);
		cbUseSystemFlowViewer.setPreferenceStore(getPreferenceStore());
		getPreferenceStore().setDefault(ConvertigoPlugin.PREFERENCE_USE_SYSTEM_FLOWVIEWER, true);
		cbUseSystemFlowViewer.load();
		*/
		BooleanFieldEditor btest = new BooleanFieldEditor("", "", groupLocalBuild);
		btest.getDescriptionControl(groupLocalBuild).setVisible(false);
		
		return top;
	}

	/* (non-Javadoc)
	 * @see org.eclipse.jface.preference.PreferencePage#performDefaults()
	 */
	@Override
	protected void performDefaults() {
		comboLevel.loadDefault();
		cbHighlight.loadDefault();
		intTracePlayerPort.loadDefault();
		cbIgnoreNews.loadDefault();
		cbShowEngineOnConsole.loadDefault();
		cbEngineLoadAllProjects.loadDefault();
		cbAutoOpenDefaultConnector.loadDefault();
		cbAutoCreateProjectReference.loadDefault();
		cbAutoCreateProjectGitRepository.loadDefault();
		cbAutoUpdateReadme.loadDefault();
		if (cbAutoBuildProdWhileEditing != null) {
			cbAutoBuildProdWhileEditing.setSelection(StudioPreferences.DEFAULT_AUTO_BUILD_PROD_WHILE_EDITING);
		}
		cbBrowserOffscreen.loadDefault();
		localBuildAdditionalPath.loadDefault();
		localBuildFolder.loadDefault();
		mobileBuilderThreshold.loadDefault();
		assistantUrl.loadDefault();
		marketplaceUrl.loadDefault();
//		cbUseSystemFlowViewer.loadDefault();
		
		super.performDefaults();
	}

	/* (non-Javadoc)
	 * @see org.eclipse.jface.preference.PreferencePage#performOk()
	 */
	@Override
	public boolean performOk() {
		ConvertigoPlugin.setLogLevel(Integer.valueOf(comboLevel.getValue(), 10));
		ConvertigoPlugin.setHighlightDetectedObject(cbHighlight.getBooleanValue());
		ConvertigoPlugin.setAutoOpenDefaultConnector(cbAutoOpenDefaultConnector.getBooleanValue());
		ConvertigoPlugin.setShowEngineIntoConsole(cbShowEngineOnConsole.getBooleanValue());
		try {
			int ms = Integer.valueOf(mobileBuilderThreshold.getStringValue()).intValue();
			ConvertigoPlugin.setMobileBuilderThreshold(ms);
			mobileBuilderThreshold.store();
		} catch(NumberFormatException e) {
			mobileBuilderThreshold.setStringValue(Integer.toString(ConvertigoPlugin.getMobileBuilderThreshold()));
			Engine.logStudio.warn("Unable to retrieve the mobile builder threshold option; using default (200).");
		}
		
		comboLevel.store();
		cbHighlight.store();
		intTracePlayerPort.store();
		cbIgnoreNews.store();
		cbShowEngineOnConsole.store();
		cbEngineLoadAllProjects.store();
		cbAutoOpenDefaultConnector.store();
		cbAutoCreateProjectReference.store();
		cbAutoUpdateReadme.store();
		if (cbAutoBuildProdWhileEditing != null) {
			try {
				StudioPreferences.setAutoBuildProdWhileEditing(cbAutoBuildProdWhileEditing.getSelection());
			} catch (Exception e) {
				Engine.logStudio.warn("Unable to save the workspace Studio preferences", e);
				return false;
			}
		}
		cbAutoCreateProjectGitRepository.store();
		cbBrowserOffscreen.store();
		boolean experimentalChanged = cbExperimentalFeatures.getBooleanValue() != ExperimentalFeatures.isShown();
		cbExperimentalFeatures.store();
		if (experimentalChanged) {
			ExperimentalFeatures.changed();
		}
		localBuildAdditionalPath.store();
		localBuildFolder.store();
		assistantUrl.store();
		marketplaceUrl.store();
//		cbUseSystemFlowViewer.store();
		
		return super.performOk();
	}
}
