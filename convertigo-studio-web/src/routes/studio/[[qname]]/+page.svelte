<script>
	import { subscribeAdminEvents } from '#lib/admin/adminEvents.js';
	import Projects from '#lib/common/Projects.svelte.js';
	import TestPlatform from '#lib/common/TestPlatform.svelte.js';
	import { followView } from '#lib/studio/agentActivity.js';
	import { agentFollow, connectAgentFollow } from '#lib/studio/agentFollow.svelte.js';
	import {
		blockDefinitionForInstance,
		blockDefinitionSourceId,
		findBlockDefinition,
		flowTypeDisplayName,
		isFrontendBlockDefinitionSourceId,
		objectPropertyValue,
		propertyDocumentationFromDefinition,
		propertyDocumentationFromProperties
	} from '#lib/studio/blockDefinition.js';
	import {
		isProjectClosed,
		refreshClosedProjects,
		setProjectsClosed
	} from '#lib/studio/closedProjects.svelte.js';
	import { implicitTransactionId } from '#lib/studio/defaultTransaction.js';
	import { dialogBackdrop } from '#lib/studio/dialogBackdrop.js';
	import {
		areEquivalentDboObjectIds,
		inferMovedObjectId,
		parentObjectId,
		performDboDrop,
		shouldStartInlineRename
	} from '#lib/studio/dnd.js';
	import StudioDock from '#lib/studio/dock/StudioDock.svelte';
	import { isEditorTargetOf } from '#lib/studio/editorTarget.js';
	import {
		experimentalFeatures,
		syncExperimentalFeatures
	} from '#lib/studio/experimentalFeatures.svelte.js';
	import { additionsBySource } from '#lib/studio/fieldAdditions.js';
	import { flowImplementationRoot } from '#lib/studio/flow/flowRoot.js';
	import FlowViewer from '#lib/studio/flow/FlowViewer.svelte';
	import {
		contextAuthoringMutation,
		isFrontendAuthoringNodeId
	} from '#lib/studio/flowAuthoring.js';
	import {
		frontendDevTarget,
		frontendLaunchAfter,
		frontendPreviewState,
		servesFrontend,
		startsFrontend
	} from '#lib/studio/frontendLaunch.js';
	import { frontendPrivateCalls, latestPrivateCalls } from '#lib/studio/frontendPrivateCalls.js';
	import { loadPaletteContext, parentPaletteId } from '#lib/studio/paletteContext.js';
	import { projectFileFolders } from '#lib/studio/projectFileFolders.js';
	import { mustConfirmProjectReload, projectReloadQuestion } from '#lib/studio/projectReload.js';
	import { convertProjectYaml } from '#lib/studio/projectYaml.js';
	import { settlePropertyApply } from '#lib/studio/propertyApply.svelte.js';
	import {
		findPrimaryEditorProperty,
		isCodeEditorProperty,
		togglePropertyPickerTarget
	} from '#lib/studio/propertyEditors.js';
	import { loadRegistration, registration } from '#lib/studio/registration.svelte.js';
	import {
		decodeStudioSelectionId,
		studioSelectionIdFromUrl,
		studioSelectionUrl
	} from '#lib/studio/routeSelection.js';
	import {
		applySourcePickerDrop,
		sourceDefinitionFromPayload
	} from '#lib/studio/sourcePickerDnd.js';
	import StudioAboutDialog from '#lib/studio/StudioAboutDialog.svelte';
	import StudioActivityBar from '#lib/studio/StudioActivityBar.svelte';
	import StudioAddFileDialog from '#lib/studio/StudioAddFileDialog.svelte';
	import StudioAgentScreen from '#lib/studio/StudioAgentScreen.svelte';
	import StudioArchiveDialog from '#lib/studio/StudioArchiveDialog.svelte';
	import StudioAssistantPanel from '#lib/studio/StudioAssistantPanel.svelte';
	import { studioBuilderFailure } from '#lib/studio/studioBuilder.js';
	import {
		canReadSystemClipboard,
		hasStudioClipboard,
		pasteStudioClipboard,
		putInStudioClipboard,
		studioClipboardContent
	} from '#lib/studio/studioClipboard.svelte.js';
	import StudioCopybookDialog from '#lib/studio/StudioCopybookDialog.svelte';
	import StudioCouchViewDialog from '#lib/studio/StudioCouchViewDialog.svelte';
	import StudioDebugPanel from '#lib/studio/StudioDebugPanel.svelte';
	import StudioDeleteProjectDialog from '#lib/studio/StudioDeleteProjectDialog.svelte';
	import StudioDeployDialog from '#lib/studio/StudioDeployDialog.svelte';
	import StudioDocPanel from '#lib/studio/StudioDocPanel.svelte';
	import StudioEditorPanel from '#lib/studio/StudioEditorPanel.svelte';
	import StudioEmptyState from '#lib/studio/StudioEmptyState.svelte';
	import StudioExecutionPanel from '#lib/studio/StudioExecutionPanel.svelte';
	import StudioFieldAdditions from '#lib/studio/StudioFieldAdditions.svelte';
	import { flowBrowserPreview, flowSourceReveal } from '#lib/studio/studioFlowEvents.js';
	import StudioHandlersDialog from '#lib/studio/StudioHandlersDialog.svelte';
	import StudioIconButton from '#lib/studio/StudioIconButton.svelte';
	import StudioJsonPickerDialog from '#lib/studio/StudioJsonPickerDialog.svelte';
	import StudioLogsPanel from '#lib/studio/StudioLogsPanel.svelte';
	import StudioMarketplace from '#lib/studio/StudioMarketplace.svelte';
	import { createStudioMutationEventTracker } from '#lib/studio/studioMutationEvents.js';
	import StudioNewProjectDialog from '#lib/studio/StudioNewProjectDialog.svelte';
	import StudioPalettePanel from '#lib/studio/StudioPalettePanel.svelte';
	import {
		saveStudioPreferences,
		studioPreferences
	} from '#lib/studio/studioPreferences.svelte.js';
	import StudioPreferencesDialog from '#lib/studio/StudioPreferencesDialog.svelte';
	import StudioPreviewPanel from '#lib/studio/StudioPreviewPanel.svelte';
	import StudioProjectBuilderPanel from '#lib/studio/StudioProjectBuilderPanel.svelte';
	import { studioPrompt } from '#lib/studio/studioPrompt.svelte.js';
	import StudioPromptDialog from '#lib/studio/StudioPromptDialog.svelte';
	import StudioPropertiesPanel from '#lib/studio/StudioPropertiesPanel.svelte';
	import StudioReferencesPanel from '#lib/studio/StudioReferencesPanel.svelte';
	import StudioRegistrationDialog from '#lib/studio/StudioRegistrationDialog.svelte';
	import StudioRenameUsages from '#lib/studio/StudioRenameUsages.svelte';
	import {
		followsAgent,
		isEditableElement,
		STUDIO_REVEAL_TOPIC,
		studioRevealTarget
	} from '#lib/studio/studioReveal.js';
	import StudioSapDesignDialog from '#lib/studio/StudioSapDesignDialog.svelte';
	import StudioSchemaPanel from '#lib/studio/StudioSchemaPanel.svelte';
	import StudioSearchPanel from '#lib/studio/StudioSearchPanel.svelte';
	import StudioSharedComponentDialog from '#lib/studio/StudioSharedComponentDialog.svelte';
	import StudioShell from '#lib/studio/StudioShell.svelte';
	import StudioSourceControlPanel from '#lib/studio/StudioSourceControlPanel.svelte';
	import StudioSqlDesignDialog from '#lib/studio/StudioSqlDesignDialog.svelte';
	import StudioStatisticsDialog from '#lib/studio/StudioStatisticsDialog.svelte';
	import StudioStepsFromXmlDialog from '#lib/studio/StudioStepsFromXmlDialog.svelte';
	import StudioTopbar from '#lib/studio/StudioTopbar.svelte';
	import StudioTranslationsDialog from '#lib/studio/StudioTranslationsDialog.svelte';
	import StudioTreePanel from '#lib/studio/StudioTreePanel.svelte';
	import StudioTutorials from '#lib/studio/StudioTutorials.svelte';
	import StudioVariablesDialog from '#lib/studio/StudioVariablesDialog.svelte';
	import StudioWsImportDialog from '#lib/studio/StudioWsImportDialog.svelte';
	import {
		scheduleTreeDiffRefresh,
		setTreeDiffEnabled,
		treeDiff
	} from '#lib/studio/treeDiff.svelte.js';
	import { scheduleTreeMergeRefresh } from '#lib/studio/treeMerge.svelte.js';
	import {
		clearTreeSelection,
		treeSelection,
		treeSelectionOf
	} from '#lib/studio/treeSelection.svelte.js';
	import { copyText } from '#lib/utils/copyText.js';
	import { draggedData } from '#lib/utils/dndStore.js';
	import Ico from '#lib/utils/Ico.svelte';
	import { resolve } from '#lib/utils/route.js';
	import {
		call,
		checkArray,
		getStudioContextMenu,
		getUrl,
		removeDbo,
		runStudioContextAction,
		saveDboProject,
		toaster
	} from '#lib/utils/service.js';
	import { browser } from '$app/env';
	import { goto } from '$app/navigation';
	import { page } from '$app/state';
	import { onMount, tick, untrack } from 'svelte';
	import { SvelteMap, SvelteSet } from 'svelte/reactivity';
	import { get } from 'svelte/store';

	/** @typedef {'execution' | 'code' | 'flow' | 'doc'} WorkPanel */
	/**
	 * @typedef {import('#lib/studio/renameUsages.js').RenameRequest} RenameRequest
	 */
	/**
	 * @typedef {Object} PaletteItem
	 * @property {string=} id
	 * @property {string=} name
	 * @property {string=} classname
	 * @property {string=} description
	 * @property {string=} shortDescriptionHtml
	 * @property {string=} longDescriptionText
	 * @property {string=} longDescriptionHtml
	 * @property {string=} shortDescriptionText
	 * @property {string=} propertiesDescriptionHtml
	 * @property {{ label: string, description: string }[]=} propertyDocumentation
	 * @property {string=} icon
	 * @property {string=} instanceName
	 * @property {string=} flowType
	 * @property {string=} category
	 * @property {string=} provider
	 * @property {string=} sourceProject
	 * @property {string=} sourceRelativePath
	 * @property {string=} sourceRuntime
	 * @property {boolean=} isBlockDefinition
	 * @property {boolean=} builtin
	 * @property {boolean=} additional
	 */

	const STUDIO_BASE = resolve('/studio/');
	const STUDIO_LAYOUT_STORAGE_KEY = 'convertigo.studio.layout.v1';
	const initialSelectedId = routeSelectionId();
	const localMutationEvents = createStudioMutationEventTracker();
	const SIDE_PANEL_IDS = ['palette', 'properties'];
	/** @type {{ id: WorkPanel, label: string, icon: string }[]} */
	const WORK_VIEWS = [
		{ id: 'execution', label: 'Execution', icon: 'mdi:play-circle-outline' },
		{ id: 'code', label: 'Code', icon: 'mdi:code-tags' },
		{ id: 'flow', label: 'Graph', icon: 'mdi:source-branch' },
		{ id: 'doc', label: 'Doc', icon: 'mdi:book-open-variant' }
	];
	const DOCK_LEFT_VIEWS = ['projects', 'search', 'git'];
	const DOCK_BOTTOM_VIEWS = ['logs', 'references', 'schema', 'build', 'debug'];
	/** the desktop Studio shows the screen of the browser of the agents, beside the preview of the application */
	const AGENT_SCREEN =
		typeof window !== 'undefined' &&
		Boolean(/** @type {any} */ (window).convertigoStudio?.agentScreen);

	/**
	 * The layout of the views of each profile before it is changed, as the perspectives of the Eclipse
	 * Studio: the projects on the left, the work area in the middle, the tools on the right and the logs,
	 * hidden at first, under them.
	 * @type {Record<string, import('#lib/studio/dock/dockTypes.js').DockLayout>}
	 */
	const DOCK_LAYOUTS = {
		backend: {
			areas: {
				left: DOCK_LEFT_VIEWS,
				center: ['execution', 'code', 'flow', 'doc'],
				right: ['palette', 'properties'],
				bottom: DOCK_BOTTOM_VIEWS
			},
			active: ['properties'],
			closed: ['search', 'git'],
			sizes: { left: 304, right: 360, bottom: 260 },
			hidden: ['bottom']
		},
		frontend: {
			areas: {
				left: DOCK_LEFT_VIEWS,
				center: ['frontend', 'code', 'doc'],
				right: ['palette', 'properties'],
				bottom: DOCK_BOTTOM_VIEWS
			},
			active: ['properties'],
			closed: ['search', 'git'],
			sizes: { left: 304, right: 360, bottom: 260 },
			hidden: ['bottom']
		},
		vibe: {
			areas: {
				left: DOCK_LEFT_VIEWS,
				center: ['frontend', ...(AGENT_SCREEN ? ['agent'] : []), 'execution'],
				right: ['assistant'],
				bottom: DOCK_BOTTOM_VIEWS
			},
			closed: ['search', 'git'],
			sizes: { left: 304, right: 440, bottom: 260 },
			hidden: ['bottom']
		}
	};

	/**
	 * @typedef {Object} EditorTarget
	 * @property {string} id
	 * @property {string=} propertyName
	 * @property {string=} displayName
	 * @property {string=} editorClass
	 * @property {any=} value
	 * @property {boolean=} persisted whether the value is the one the engine now holds
	 * @property {boolean=} sourceDocument
	 * @property {number=} serial
	 * @property {number=} line a line to show, as a line a search found
	 * @property {string=} file the file a read-only object is written in
	 * @property {string=} path the entry of the object in this file
	 */
	/**
	 * @typedef {Object} SourcePropertyCandidate
	 * @property {string=} name
	 * @property {string=} displayName
	 * @property {string=} kind
	 */
	/**
	 * @typedef {Object} SourceChoice
	 * @property {string} targetId
	 * @property {import('#lib/studio/sourcePickerDnd.js').SourcePickerDragPayload} payload
	 * @property {SourcePropertyCandidate[]} candidates
	 * @property {boolean} busy
	 * @property {string=} error
	 */

	const profiles = [
		{
			id: 'backend',
			label: 'Backend',
			icon: 'mdi:source-branch',
			description: 'Tree, palette, flow, properties'
		},
		{
			id: 'frontend',
			label: 'Frontend',
			icon: 'mdi:smartphone-link',
			description: 'Tree, preview, properties'
		},
		{
			id: 'vibe',
			label: 'Vibe',
			icon: 'mdi:robot-outline',
			description: 'Assistant and live result'
		}
	];
	const PROFILE_IDS = profiles.map(({ id }) => id);

	let profile = $state('backend');
	let selectedId = $state(initialSelectedId);
	/** @type {{ id: string, label: string, objectName?: string, icon?: string, iconify?: string, classname?: string, source?: boolean, sourceFile?: string, sourceFilePath?: string, sourceLine?: number, flowType?: string }[]} the nodes from the project to the selection, as the tree names them */
	let selectedTrail = $state([]);
	/** the side view shown last, which the activity bar shows again */
	let activeSidePanel = $state('properties');
	/** @type {any} the dock, which lays out the views */
	let dock = $state();
	/** the views in the layout, and the visible ones */
	let dockOpen = $state(/** @type {Record<string, boolean>} */ ({}));
	let dockVisible = $state(/** @type {Record<string, boolean>} */ ({}));
	let dockMenuOpen = $state(false);
	/** whether the application of the selected project does not build, which the Build view tells */
	let buildFailed = $state(false);
	/** what the builder of the application does, which the preview shows */
	let buildActivity = $state({ phase: '', progress: -1, result: '', serial: 0 });
	let frontendDeviceId = $state('none');
	let frontendLandscape = $state(false);
	/** @type {{ projectName: string, url: string, mode: 'production' | 'development' }} */
	let frontendPreview = $state({ projectName: '', url: '', mode: 'production' });
	/**
	 * the project whose application the preview and the Build view show: the last one executed or shown,
	 * as the application editor of the Eclipse Studio stays open while other projects are selected
	 */
	let applicationProject = $state('');
	let frontendPreviewSerial = $state(0);
	/** the selected component of an NGX application, as the preview finds its elements */
	let ngxReference = $state(
		/** @type {{ id: string, classes: string[], segment: string } | null} */ (null)
	);
	/** the palette item or the tree object dragged over the preview of an NGX application */
	let ngxDropPayload = /** @type {any} */ (null);
	/** a test case to run in the execution panel, as the "Run" of a test case of the Eclipse Studio */
	let executionRunTestcase = $state('');
	/** asks the builder to show or start the development server of an NGX application */
	/** @type {number | { at: number, install?: string, attach?: boolean }} */
	let builderServeRequest = $state(0);
	/** a production build asked before an export or a deployment, whose dialog comes back once built */
	let builderBuildRequest = $state(0);
	/** @type {{ projectName: string, mode: 'export' | 'deploy' } | null} */
	let archiveAfterBuild = $state(null);
	let frontendPreviewBusy = $state(false);
	let studioReady = $state(false);
	const reconciledFrontendProjects = new SvelteSet();
	/**
	 * what is known of the launch of the application of a project by its frontend builder, by project: the
	 * preview tells it rather than a project without frontend application
	 * @type {SvelteMap<string, import('#lib/studio/frontendLaunch.js').FrontendLaunch>}
	 */
	const frontendLaunches = new SvelteMap();
	/**
	 * the private requestables the application of a project calls, as its frontend builder told them at the
	 * last refresh of the project: its preview tells them
	 * @type {import('#lib/studio/frontendPrivateCalls.js').PrivateCallsTold}
	 */
	let applicationPrivateCalls = $state({ projectName: '', calls: [] });
	/** @type {{ projectName: string, sourcePath: string } | null} */
	let pendingStudioNavigation = null;
	let frontendTheme = $state(
		/** @type {{ projectName: string, context: any }} */ ({
			projectName: '',
			context: null
		})
	);
	/** @type {import('#lib/studio/flowAuthoring.js').FlowAuthoringReference | null} */
	let frontendAuthoringReference = $state(null);
	/** @type {'browse' | 'select'} */
	let frontendAuthoringMode = $state('browse');
	let frontendAuthoringSerial = 0;
	/** whether a view of the bottom panel shows */
	let logsPanelOpen = $derived(DOCK_BOTTOM_VIEWS.some((id) => dockVisible[id]));
	/** @type {EditorTarget | null} */
	let editorTarget = $state(null);
	/** @type {any} the versions of a file the code editor compares, asked by the source control */
	let comparison = $state.raw(null);
	let debugTarget = $state(/** @type {{source: any, frame: any, serial: number} | null} */ (null));
	/** @type {EditorTarget | null} */
	let pickerTarget = $state(null);
	/** @type {{ id: string, propertyName: string, serial: number } | null} */
	let pickerRequest = $state(null);
	/** @type {SourceChoice | null} */
	let sourceChoice = $state(null);
	/** @type {{ request: RenameRequest, resolve: (update: string | null) => void } | null} */
	let renameChoice = $state(null);
	/**
	 * The lines a context action would add to the sources, shown before it writes them
	 * @type {{ nodeId: string, action: any, additions: import('#lib/studio/fieldAdditions.js').FieldAdditions } | null}
	 */
	let additionsChoice = $state.raw(null);
	let additionsBusy = $state(false);
	let newProjectOpen = $state(false);
	let deployProjectName = $state('');
	/** the project whose version and archive options are asked before its export or deployment */
	let archiveRequest = $state(
		/** @type {{ projectName: string, mode: 'export' | 'deploy' } | null} */ (null)
	);
	let wsImportProjectName = $state('');
	/** the kind of web service a reference of the palette imports */
	let wsImportType = $state(/** @type {'rest' | 'soap'} */ ('rest'));
	/** The transaction whose variables the variables dialog chooses */
	let variablesTargetId = $state('');
	/** The NGX application whose translations files the translations dialog writes */
	let translationsTargetId = $state('');
	/** The sequence or step receiving the steps of the steps from XML dialog */
	let stepsFromXmlTargetId = $state('');
	/** @type {'xml' | 'xsd'} */
	let stepsFromXmlMode = $state('xml');
	/** The NGX component the shared component dialog extracts */
	let sharedComponentTargetId = $state('');
	let handlersTargetId = $state('');
	/** the JSON step whose JSON picker shows, as Show in JSON Picker of the Eclipse Studio */
	let jsonPickerTargetId = $state('');
	let copybookTargetId = $state('');
	let sqlDesignTargetId = $state('');
	let sapDesignTargetId = $state('');
	/** the view of a design document to run, as the Execute actions of a view in Eclipse */
	let couchViewRequest = $state(/** @type {{ id: string, reduce: boolean } | null} */ (null));
	let statisticsProjectName = $state('');
	let aboutOpen = $state(false);
	let preferencesOpen = $state(false);
	/** the project whose deletion is asked, as the Eclipse Studio asks it */
	let deleteProjectName = $state('');
	let addFileProjectName = $state('');
	/** the lib_* projects hidden from the tree, as the "Toggle libs" of the Eclipse Studio */
	let hideLibs = $state(false);
	/** the closed projects hidden from the tree, as the "Toggle closed" of the Eclipse Studio */
	let hideClosed = $state(false);
	let marketplaceOpen = $state(false);
	let tutorialsOpen = $state(false);
	/** @type {PaletteItem | null} */
	let selectedPaletteItem = $state(null);
	let paletteRevealRequest = $state({ key: '', contextId: '', serial: 0 });
	/** @type {PaletteItem | null} */
	let selectedTreeDocItem = $state(null);
	let selectedTreeDocLoading = $state(false);
	let selectedTreeDocError = $state('');
	let selectedTreeDocRequestKey = '';
	let selectedTreeDocSerial = 0;
	let selectionMetaSerial = 0;
	let urlSyncReady = $state(false);
	let lastRouteSelectionId = initialSelectedId;
	let pendingRouteSelectionId = '';
	let treeRefreshSerial = $state(0);
	let flowRefreshSerial = $state(0);
	let propertiesRefreshSerial = $state(0);
	/** the step the execution view selects (paused step, native step): the code view does not replace it */
	let executionSelectedId = '';
	let renameTargetId = $state('');
	/** the object just added, while its first name is typed: nothing refers to it yet */
	let addedObjectId = '';
	$effect(() => {
		if (!renameTargetId) {
			addedObjectId = '';
		}
	});
	let paletteSelectionContext = initialSelectedId;
	let mutationRefreshSerial = 0;
	let studioMutationSerial = $state(0);
	/** @type {import('#lib/studio/dnd.js').DboDropResult | null} */
	let lastStudioMutation = $state(null);
	let projectActionBusy = $state('');
	let dirtyProjectNames = $state.raw(new SvelteSet());
	/** @type {Record<string, any> | null} */
	let treeTagChange = $state.raw(null);
	/** @type {Record<string, any> | null} */
	let propertiesTagChange = $state.raw(null);
	/** @type {Record<string, { canUndo: boolean, canRedo: boolean }>} what the history of each project can undo */
	let projectHistories = $state({});
	/** @type {Map<string, ReturnType<typeof setTimeout>>} */
	const projectSnapshotTimers = new Map();
	let projectHistoryBusy = $state(false);
	const isMacPlatform =
		typeof navigator !== 'undefined' && /Mac|iPhone|iPad/.test(navigator.platform);
	/** @type {{ projectName: string, serial: number } | null} the project an undo or a redo replaced */
	let historyReload = $state(null);
	let executionFallbackKey = '';
	/** @type {{ kind: 'transaction', connectorName?: string, requestable: any } | null} */
	let executionFallbackTarget = $state(null);
	/** @type {ReturnType<typeof setTimeout> | undefined} the refresh of the tree after a change of another project */
	let otherProjectRefreshTimer;
	let projectChangeRefreshTimer;
	let projectChangeRefreshPending = false;
	let projectChangeRefreshRunning = false;
	let localTreeMutationDepth = 0;
	let projectChangeDeferredByMutation = false;
	let localTreeMutationHandled = false;

	/** the selected object, for the views: a closed project shows nothing, until it is opened again */
	let viewSelectedId = $derived(
		isProjectClosed(parseSelection(selectedId).projectName) ? '' : selectedId
	);
	let selectedContext = $derived(parseSelection(viewSelectedId));
	$effect(() => {
		// another object selected elsewhere ends the selection of several objects
		const id = selectedId;
		untrack(() => {
			if (treeSelection.ids.length && !treeSelection.ids.includes(id)) {
				clearTreeSelection();
			}
		});
	});
	let selectedProjectName = $derived(selectedContext.projectName);
	let selectedProject = $derived(
		Projects.projects.find(({ name }) => name === selectedProjectName) ?? null
	);
	let assistantAgentProfile = $derived(
		selectedProject?.ref?.includes('lib_flow_engine') ? 'flow' : 'generalist'
	);
	let project = $derived.by(() => (selectedProjectName ? TestPlatform(selectedProjectName) : null));
	let sequences = $derived.by(() => {
		const list = project?.sequence?.filter((sequence) => sequence.name) ?? [];
		const selectedSequence = selectedContext.sequenceName;
		if (selectedSequence && !list.some((sequence) => sequence.name === selectedSequence)) {
			return [...list, { name: selectedSequence, variable: [], testcase: [] }];
		}
		return list;
	});
	let primaryExecutionTarget = $derived(resolveExecutionTarget(project, selectedContext));
	let executionTarget = $derived(primaryExecutionTarget ?? executionFallbackTarget);
	let selectedSequenceName = $derived(selectedContext.sequenceName || sequences[0]?.name || '');
	let selectedProjectDirty = $derived(
		Boolean(selectedProjectName && dirtyProjectNames.has(selectedProjectName))
	);
	let selectedProjectHistory = $derived(projectHistories[selectedProjectName] ?? null);
	$effect(() => {
		// the state of the project when it is selected is the first one an undo comes back to
		const projectName = selectedProjectName;
		if (projectName && !isProjectClosed(projectName)) {
			untrack(() => void callProjectHistory(projectName, 'baseline'));
		}
	});
	let selectedFlowSequenceName = $derived(selectedContext.sequenceName || '');
	/** the Flow implementation of a block holding the selection, whose graph the Flow view shows as a sequence */
	let selectedFlowRoot = $derived(flowImplementationRoot(selectedTrail));
	let flowReady = $derived(
		Boolean(
			selectedProjectName && (selectedFlowRoot || (selectedFlowSequenceName && sequences.length))
		)
	);
	let showStudioWork = $derived(profile === 'backend');
	let showVibe = $derived(profile === 'vibe');
	/** the project of the preview and the Build view, the selected one until an application is shown */
	let applicationProjectName = $derived(
		applicationProject &&
			!isProjectClosed(applicationProject) &&
			Projects.projects.some((project) => project?.name === applicationProject)
			? applicationProject
			: selectedProjectName
	);
	let frontendPreviewUrl = $derived(
		frontendPreview.projectName === applicationProjectName ? frontendPreview.url : ''
	);
	/** @type {'production' | 'development'} */
	let frontendPreviewMode = $derived(
		frontendPreview.projectName === applicationProjectName && frontendPreview.mode === 'development'
			? 'development'
			: 'production'
	);
	/** what the preview tells of the launch of the application of its project */
	let frontendLaunch = $derived(frontendLaunches.get(applicationProjectName));
	/** whether the preview shows the application of its project, rather than what is known of its launch */
	let applicationShown = $derived(
		studioReady &&
			Boolean(dockOpen.frontend) &&
			frontendPreviewShows(applicationProjectName) === 'application'
	);
	let frontendThemeContext = $derived(
		frontendTheme.projectName === applicationProjectName ? frontendTheme.context : null
	);
	// the Flow of the selected sequence, in the Backend profile or wherever the Flow view is laid out, as when the
	// Studio follows an agent of the Assistant in the Vibe profile
	let showFlowOverview = $derived(flowReady && (showStudioWork || Boolean(dockOpen.flow)));
	/** whether the Studio shows the objects an agent of the Assistant reveals, as it creates or changes them */
	let followingAgent = $derived(followsAgent(studioPreferences.followAgent, profile));
	let showPalette = $derived(showStudioWork || profile === 'frontend');
	let sideViews = $derived([
		...(showPalette ? [{ id: 'palette', label: 'Palette', icon: 'mdi:palette-outline' }] : []),
		{ id: 'properties', label: 'Properties', icon: 'mdi:tune-vertical-variant' }
	]);
	// the view of the left column, and the view of the bottom panel, shown last
	let leftView = $state(/** @type {'projects' | 'search' | 'git'} */ ('projects'));
	let bottomView = $state(
		/** @type {'logs' | 'references' | 'schema' | 'build' | 'debug'} */ ('logs')
	);
	$effect(() => {
		// the views shown last, which the activity bar and the logs button show again
		const left = DOCK_LEFT_VIEWS.find((id) => dockVisible[id]);
		const side = SIDE_PANEL_IDS.find((id) => dockVisible[id]);
		const bottom = DOCK_BOTTOM_VIEWS.find((id) => dockVisible[id]);
		untrack(() => {
			if (left) leftView = /** @type {'projects' | 'search' | 'git'} */ (left);
			if (side) activeSidePanel = side;
			if (bottom) bottomView = /** @type {typeof bottomView} */ (bottom);
		});
	});
	/** the sides of the Studio hidden, which the top bar shows again */
	let collapsedPanels = $derived({
		tree: !DOCK_LEFT_VIEWS.some((id) => dockVisible[id]),
		tools: showVibe ? !dockVisible.assistant : !SIDE_PANEL_IDS.some((id) => dockVisible[id])
	});
	const BOTTOM_VIEWS = [
		{ id: 'logs', label: 'Logs', icon: 'mdi:file-document-box-outline' },
		{ id: 'references', label: 'References', icon: 'mdi:link-variant' },
		{ id: 'schema', label: 'Schema', icon: 'mdi:file-code-outline' },
		{ id: 'build', label: 'Build', icon: 'mdi:wrench' },
		{ id: 'debug', label: 'Backend Debug', icon: 'mdi:bug-outline' }
	];
	let activityItems = $derived([
		{
			id: 'tree',
			label: dockVisible.projects ? 'Hide projects' : 'Show projects',
			icon: 'mdi:file-tree-outline',
			active: Boolean(dockVisible.projects)
		},
		{
			id: 'search',
			label: dockVisible.search ? 'Hide search' : 'Search',
			icon: 'mdi:magnify',
			active: Boolean(dockVisible.search)
		},
		{
			id: 'git',
			label: dockVisible.git ? 'Hide source control' : 'Source control',
			icon: 'mdi:source-branch',
			active: Boolean(dockVisible.git)
		},
		{
			id: 'marketplace',
			label: 'Marketplace',
			icon: 'mdi:store-outline',
			active: marketplaceOpen
		},
		{
			id: 'tutorials',
			label: 'Tutorials',
			icon: 'mdi:school-outline',
			active: tutorialsOpen
		},
		...(showVibe
			? [
					{
						id: 'assistant',
						label: dockVisible.assistant ? 'Hide assistant' : 'Show assistant',
						icon: 'mdi:robot-outline',
						active: Boolean(dockVisible.assistant)
					}
				]
			: sideViews.map((item) => ({
					...item,
					active: Boolean(dockVisible[item.id])
				})))
	]);
	let activityFooterItems = $derived([
		{
			id: 'logs',
			label: logsPanelOpen ? 'Hide the panel' : 'Show the logs, references and schema',
			icon: 'mdi:dock-bottom',
			active: logsPanelOpen
		},
		{
			id: 'layout',
			label: 'Views and layout',
			icon: 'mdi:view-dashboard-edit-outline',
			active: dockMenuOpen
		},
		{
			id: 'preferences',
			label: 'Studio preferences',
			icon: 'mdi:cog-outline',
			active: preferencesOpen
		},
		{ id: 'about', label: 'About Convertigo', icon: 'mdi:help-circle-outline', active: aboutOpen },
		{ id: 'admin', label: 'Admin console', icon: 'mdi:lock-outline', href: resolve('/admin/') }
	]);
	let selectedDocItem = $derived(selectedPaletteItem ?? selectedTreeDocItem);
	let selectedDocLoading = $derived(!selectedPaletteItem && selectedTreeDocLoading);
	let selectedDocError = $derived(!selectedPaletteItem ? selectedTreeDocError : '');
	let codeEditorActive = $derived(Boolean(dockVisible.code));
	let breadcrumbs = $derived(
		trailBreadcrumb(selectedTrail, selectedId) ?? buildBreadcrumb(selectedId)
	);
	/** what the properties edit and the documentation describes: the selected object, by its name and its kind */
	let selectedObjectIdentity = $derived(
		objectIdentity(selectedTrail, selectedId, selectedTreeDocItem)
	);
	let selectedDocIdentity = $derived(docIdentity(selectedTreeDocItem, selectedObjectIdentity));

	$effect(() => {
		const id = selectedId;
		const currentProfile = profile;
		const serial = ++selectionMetaSerial;
		if (currentProfile === 'frontend') {
			return;
		}
		if (!isStepSelection(id)) {
			return;
		}
		if (id === executionSelectedId) {
			// a step the execution selects, as the paused step of a debugged sequence, keeps the execution shown
			executionSelectedId = '';
			return;
		}
		void loadSelectionEditorMeta(id, serial);
	});

	$effect(() => {
		const projectName = selectedProjectName;
		const connectorName = selectedContext.connectorName;
		const transactionName = selectedContext.transactionName;
		const primaryTarget = primaryExecutionTarget;
		if (!connectorName || !transactionName || primaryTarget) {
			executionFallbackTarget = null;
			executionFallbackKey = '';
			return;
		}
		if (!projectName) {
			return;
		}
		const key = `${projectName}.${connectorName}.${transactionName}`;
		if (key === executionFallbackKey) {
			return;
		}
		executionFallbackKey = key;
		executionFallbackTarget = null;
		void loadExecutionFallback(key, projectName, connectorName, transactionName);
	});

	onMount(() => {
		restoreStudioLayoutPreferences();
		// the experimental features of the preference, for the calls of this session
		void syncExperimentalFeatures();
		// a desktop Studio without its PSC asks for it at start, as the Convertigo Setup wizard of the Eclipse Studio
		void loadRegistration().then((state) => {
			if (state?.desktop && !state.registered) {
				registration.open = true;
			}
		});
		studioReady = true;
		urlSyncReady = true;
		clearStudioRouteHash();
		/** @param {Event} event the reference of the palette, imported as the Eclipse Studio does */
		const onWsImport = (event) => {
			const detail = /** @type {CustomEvent} */ (event).detail ?? {};
			wsImportType = detail.type === 'soap' ? 'soap' : 'rest';
			wsImportProjectName =
				parseSelection(String(detail.target ?? '')).projectName || selectedProjectName;
		};
		window.addEventListener('convertigo:ws-import', onWsImport);
		const unsubscribeAdminEvents = subscribeAdminEvents(
			[
				'projects.changed',
				'admin.resync.required',
				'flow.browser.open',
				'flow.source.changed',
				STUDIO_REVEAL_TOPIC
			],
			handleAdminEvent
		);
		// the user working in the Studio, whom the reveals of an agent wait for; the Assistant and the preview are
		// frames of their own, whose events do not come here
		/** @param {Event} event */
		const onUserActivity = (event) => {
			if (event.type === 'pointerdown') userPointerHeld = true;
			else if (event.type === 'pointerup' || event.type === 'pointercancel')
				userPointerHeld = false;
			agentReveal.activity(event);
		};
		const userActivityEvents = ['pointerdown', 'pointerup', 'pointercancel', 'keydown', 'wheel'];
		for (const type of userActivityEvents) {
			window.addEventListener(type, onUserActivity, { capture: true, passive: true });
		}
		return () => {
			window.removeEventListener('convertigo:ws-import', onWsImport);
			for (const type of userActivityEvents) {
				window.removeEventListener(type, onUserActivity, { capture: true });
			}
			agentReveal.dispose();
			unsubscribeAdminEvents();
			clearTimeout(projectChangeRefreshTimer);
			clearTimeout(otherProjectRefreshTimer);
			localMutationEvents.clear();
		};
	});

	$effect(() => {
		// the properties show the experimental ones or not, as the preference changes
		if (experimentalFeatures.serial > 0) {
			untrack(() => {
				propertiesRefreshSerial += 1;
			});
		}
	});

	$effect(() => {
		const projectName = applicationProjectName;
		const currentProfile = profile;
		const selection =
			parseSelection(selectedId).projectName === projectName ? selectedId : projectName;
		if (
			!studioReady ||
			!projectName ||
			!['frontend', 'vibe'].includes(currentProfile) ||
			reconciledFrontendProjects.has(projectName)
		) {
			return;
		}
		reconciledFrontendProjects.add(projectName);
		void reconcileFrontendPreview(projectName, selection);
		// the development server of an NGX application running, as after a reload of the Studio, shows again,
		// unless the application is asked to be served
		untrack(() => {
			if (!builderServeRequest) {
				builderServeRequest = { at: Date.now(), attach: true };
			}
		});
	});

	$effect(() => {
		// before the preview tells a project has no frontend application, its frontend builder is looked for: a
		// change may have given it one to run, as a builder or its first page added from the palette. A failed
		// launch is looked at again the same way: its server may serve since, as one started from elsewhere
		void flowRefreshSerial;
		const projectName = applicationProjectName;
		if (
			!studioReady ||
			!dockOpen.frontend ||
			!['none', 'failed'].includes(frontendPreviewShows(projectName))
		) {
			return;
		}
		untrack(() => {
			// a development server that runs is shown, a stopped one is told as such with a way to run it
			void openFrontendDevelopmentPreview(
				projectName,
				parseSelection(selectedId).projectName === projectName ? selectedId : projectName,
				false
			);
		});
	});

	$effect(() => {
		// the private requestables the shown application calls are asked when it shows and at each refresh of its
		// project, as a page or the accessibility of a requestable may have changed, and never in between
		void flowRefreshSerial;
		const projectName = applicationShown ? applicationProjectName : '';
		untrack(() =>
			readApplicationPrivateCalls(projectName).then((told) => {
				if (told) {
					applicationPrivateCalls = told;
				}
			})
		);
	});

	$effect(() => {
		const routeId = routeSelectionId();
		if (routeId === lastRouteSelectionId) {
			return;
		}
		if (pendingRouteSelectionId && routeId !== pendingRouteSelectionId) {
			return;
		}
		lastRouteSelectionId = routeId;
		if (pendingRouteSelectionId === routeId) {
			pendingRouteSelectionId = '';
		}
		selectedId = routeId;
	});

	$effect(() => {
		if (!urlSyncReady) {
			return;
		}
		const nextId = selectedId.trim();
		const currentId = routeSelectionId();
		if (nextId === currentId) {
			pendingRouteSelectionId = '';
			lastRouteSelectionId = currentId;
			return;
		}
		if (pendingRouteSelectionId === nextId) {
			return;
		}
		pendingRouteSelectionId = nextId;
		goto(selectionUrl(nextId), { shallow: true, replace: true, state: page.state });
		lastRouteSelectionId = nextId;
		pendingRouteSelectionId = '';
	});

	$effect(() => {
		const currentSelection = selectedId;
		if (currentSelection === paletteSelectionContext) {
			return;
		}
		paletteSelectionContext = currentSelection;
		selectedPaletteItem = null;
		paletteRevealRequest = {
			key: '',
			contextId: '',
			serial: paletteRevealRequest.serial
		};
		clearSelectedTreeDocumentation();
	});

	$effect(() => {
		const id = selectedId;
		const previewVisible = Boolean(dockOpen.frontend);
		const serial = ++frontendAuthoringSerial;
		if (!previewVisible || !id || id === 'ROOT') {
			frontendAuthoringReference = null;
			return;
		}
		void loadFrontendAuthoringReference(id, serial);
	});

	$effect(() => {
		const id = selectedId;
		const docVisible = Boolean(dockVisible.doc);
		if (!docVisible || selectedPaletteItem) {
			return;
		}
		if (!id || id === 'ROOT') {
			clearSelectedTreeDocumentation();
			return;
		}
		if (selectedTreeDocRequestKey === id) {
			return;
		}
		selectedTreeDocRequestKey = id;
		const serial = ++selectedTreeDocSerial;
		void loadSelectedTreeDocumentation(id, serial);
	});

	/**
	 * @returns {string}
	 */
	function routeSelectionId() {
		if (browser) {
			return studioSelectionIdFromUrl(STUDIO_BASE, new URL(window.location.href));
		}
		return decodeStudioSelectionId(page.params.qname ?? '');
	}

	/**
	 * @param {string} id
	 * @returns {string}
	 */
	function selectionUrl(id) {
		return studioSelectionUrl(
			STUDIO_BASE,
			id,
			new URL(browser ? window.location.href : page.url.href)
		);
	}

	/**
	 * @param {ReturnType<typeof import('#lib/admin/adminEvents.js').parseAdminEvent>} event
	 */
	function handleAdminEvent(event) {
		if (!event) {
			return;
		}
		const revealTarget = studioRevealTarget(event);
		if (revealTarget) {
			agentReveal.receive(revealTarget);
			return;
		}
		const browserPreview = flowBrowserPreview(event);
		if (browserPreview) {
			frontendPreview = { ...browserPreview, url: studioPreviewUrl(browserPreview.url) };
			dismissFrontendLaunchFailure(browserPreview.projectName);
			showApplication(browserPreview.projectName);
			if (profile !== 'vibe') {
				setProfile('frontend');
			}
			dock?.show('frontend');
			if (browserPreview.projectName !== selectedProjectName) {
				scheduleStudioNavigation(browserPreview.projectName);
			}
			return;
		}
		const sourceReveal = flowSourceReveal(event);
		if (sourceReveal) {
			scheduleStudioNavigation(sourceReveal.projectName, sourceReveal.sourcePath);
			return;
		}
		if (!['projects.changed', 'admin.resync.required'].includes(event.topic)) return;
		if (event.payload.reason === 'project.tagsChanged') {
			for (const name of event.payload.dirtyProjects ?? [])
				markProjectDirty(name, { snapshot: false });
			treeTagChange = { ...event.payload, serial: Date.now() };
			propertiesTagChange = treeTagChange;
			return;
		}
		const eventProject = String(event.payload.project ?? '');
		if (['project.replaced', 'project.unloaded'].includes(event.payload.reason)) {
			clearProjectDirty(eventProject);
			toaster.warning({
				title: `Project "${eventProject}" ${event.payload.reason.slice(8)}`,
				description: `Your unsaved changes ${event.payload.kept ? 'are' : 'could not all be'} kept in its folder\n${event.payload.folder}`,
				duration: Infinity
			});
		}
		if (eventProject && eventProject !== selectedProjectName) {
			// a change of another project, as an agent of the Assistant makes one: the tree shows it, the
			// selection stays
			if (!localMutationEvents.consume(event)) {
				clearTimeout(otherProjectRefreshTimer);
				otherProjectRefreshTimer = setTimeout(async () => {
					// a project the tree does not list yet, as an agent creates one: the projects of the
					// engine first, as the tree lists them
					if (!(Projects.projects ?? []).some((project) => project?.name === eventProject)) {
						await Projects.refresh();
					}
					refreshStudioViews();
				}, 300);
			}
			return;
		}
		if (localMutationEvents.consume(event)) {
			return;
		}
		projectChangeRefreshPending = true;
		clearTimeout(projectChangeRefreshTimer);
		if (localTreeMutationDepth > 0) {
			projectChangeDeferredByMutation = true;
			return;
		}
		projectChangeRefreshTimer = setTimeout(flushProjectChangeRefresh, 120);
	}

	/** whether a button of the pointer is held in the Studio, as for a drag */
	let userPointerHeld = false;
	/**
	 * The objects an agent of the Assistant reveals: its activity feed and the objects lit at once, the views going to
	 * them at a pace the user can follow, pausing while the user works in the Studio
	 */
	const agentReveal = connectAgentFollow({
		apply: (target) => applyAgentReveal(target),
		isBusy: () => studioUserBusy(),
		readTree: (parameters) => call('studio.treeview.Get', parameters)
	});

	$effect(() => {
		// the reveals waiting are forgotten once the Studio stops following the agent
		agentReveal.setEnabled(followingAgent);
		// the selected project, the context of the Assistant, read for what the agent creates in it
		if (followingAgent) agentReveal.prepare(selectedProjectName);
	});

	/**
	 * @returns {boolean} whether the user works in the Studio, which the reveals of an agent do not disturb: a
	 *          field typed in, a button of the pointer held, a dialog waiting for an answer
	 */
	function studioUserBusy() {
		if (userPointerHeld) {
			return true;
		}
		if (isEditableElement(document.activeElement)) {
			return true;
		}
		// a closed dialog may stay in the page, hidden
		return Array.from(
			document.querySelectorAll('.studio-dialog, [role="dialog"][aria-modal="true"]')
		).some((dialog) => dialog.getClientRects().length > 0);
	}

	/**
	 * Shows an object an agent of the Assistant creates or changes, as the reveal mode of the Assistant shows it in
	 * the Project Explorer of the Eclipse Studio: selected in the tree, opened down to it, in the Flow of its sequence
	 * or the preview of its NGX application on its page. The focus stays where the user left it, as in the chat.
	 * @param {import('#lib/studio/studioReveal.js').StudioRevealTarget} target
	 */
	async function applyAgentReveal(target) {
		if (!followingAgent) {
			return;
		}
		const { projectName, id } = target;
		// a project the agent has just created: the tree lists it first
		if (!(Projects.projects ?? []).some((project) => project?.name === projectName)) {
			await Projects.refresh();
		}
		const focused = document.activeElement;
		// the view of the kind of the object, as a perspective of the Eclipse Studio
		const view = followView(target);
		if (view === 'frontend') {
			showApplication(projectName);
		}
		selectedId = id;
		// the branches down to the object, which the agent may have just created, are read again, as the sequences of
		// its project and its properties
		refreshStudioViews();
		propertiesRefreshSerial += 1;
		void refreshStudioProject(id);
		if (view) {
			dock?.show(view);
		}
		if (view === 'frontend') {
			followApplicationPreview(projectName, id, target.kind === 'ngx.application');
		}
		await tick();
		if (
			focused instanceof HTMLElement &&
			focused !== document.body &&
			focused.isConnected &&
			document.activeElement !== focused
		) {
			focused.focus({ preventScroll: true });
		}
	}

	/**
	 * The preview of an NGX application an agent works on shows its development server, the one the agent starts
	 * or the one running, as the Vibe profile shows it once the application is chosen.
	 * @param {string} projectName
	 * @param {string} selection
	 * @param {boolean} attach whether the development server is shown again, even when the preview shows it
	 */
	function followApplicationPreview(projectName, selection, attach) {
		if (!reconciledFrontendProjects.has(projectName)) {
			reconciledFrontendProjects.add(projectName);
			void reconcileFrontendPreview(projectName, selection);
			attach = true;
		}
		if ((attach || frontendPreviewMode !== 'development') && !builderServeRequest) {
			builderServeRequest = { at: Date.now(), attach: true };
		}
	}

	/**
	 * Explicit Flow actions may target a project other than the one currently
	 * selected in Studio. Coalesce its source reveal and viewer-open events so
	 * the more precise source selection wins regardless of event order.
	 *
	 * @param {string} projectName
	 * @param {string=} sourcePath
	 */
	function scheduleStudioNavigation(projectName, sourcePath = '') {
		if (!projectName) {
			return;
		}
		const previousSourcePath =
			pendingStudioNavigation?.projectName === projectName
				? pendingStudioNavigation.sourcePath
				: '';
		pendingStudioNavigation = {
			projectName,
			sourcePath: sourcePath || previousSourcePath
		};
		projectChangeRefreshPending = true;
		clearTimeout(projectChangeRefreshTimer);
		projectChangeRefreshTimer = setTimeout(flushProjectChangeRefresh, 120);
	}

	/**
	 * A local tree mutation already refreshes its exact parents. Its own SSE event
	 * may arrive before the mutation response; defer that event so it cannot tear
	 * down the tree while a precise DnD operation is still completing.
	 *
	 * @param {boolean} busy
	 * @param {boolean=} handled
	 */
	function onStudioMutationBusyChange(busy, handled = false) {
		if (busy) {
			localTreeMutationDepth += 1;
			return;
		}
		localTreeMutationHandled ||= handled;
		localTreeMutationDepth = Math.max(0, localTreeMutationDepth - 1);
		if (localTreeMutationDepth > 0) {
			return;
		}
		if (!projectChangeDeferredByMutation) {
			localTreeMutationHandled = false;
			return;
		}
		projectChangeDeferredByMutation = false;
		clearTimeout(projectChangeRefreshTimer);
		if (localTreeMutationHandled) {
			projectChangeRefreshPending = false;
		} else if (projectChangeRefreshPending) {
			projectChangeRefreshTimer = setTimeout(flushProjectChangeRefresh, 120);
		}
		localTreeMutationHandled = false;
	}

	async function flushProjectChangeRefresh() {
		if (projectChangeRefreshRunning || !projectChangeRefreshPending) {
			return;
		}
		projectChangeRefreshPending = false;
		projectChangeRefreshRunning = true;
		try {
			const navigation = pendingStudioNavigation;
			pendingStudioNavigation = null;
			const projectName = navigation?.projectName || selectedProjectName;
			if (!projectName) {
				return;
			}
			if (!Projects.projects.some((project) => project?.name === projectName)) {
				await Projects.refresh();
			}
			if (projectName !== selectedProjectName) {
				selectedId = projectName;
			}
			await refreshStudioProject(projectName);
			const sourcePath = navigation?.sourcePath || '';
			if (sourcePath) {
				const response = await call('studio.treeview.Authoring', {
					project: projectName,
					sourcePath
				});
				const id = String(response?.id ?? '');
				if (id) selectedId = id;
			}
			propertiesRefreshSerial += 1;
			refreshStudioViews();
			// a change made outside the Studio, as by the assistant, can be undone too
			scheduleProjectSnapshot(projectName);
		} finally {
			projectChangeRefreshRunning = false;
			if (projectChangeRefreshPending) {
				projectChangeRefreshTimer = setTimeout(flushProjectChangeRefresh, 120);
			}
		}
	}

	/**
	 * @param {string} id
	 * @returns {{ projectName: string, sequenceName: string, connectorName: string, transactionName: string }}
	 */
	function parseSelection(id) {
		if (!id || id === 'ROOT') {
			return { projectName: '', sequenceName: '', connectorName: '', transactionName: '' };
		}
		const segments = id.split('.');
		// the name of a project stops at the first separator: the files of a project are "Project//path"
		const projectName = segments[0]?.replace(/[:/].*/, '') ?? '';
		const byType = Object.fromEntries(
			segments
				.map((segment) => segment.match(/^([^:]+):(.*)$/))
				.filter(Boolean)
				.map((match) => [match?.[1], match?.[2] ?? ''])
		);
		return {
			projectName,
			sequenceName: byType.sq ?? '',
			connectorName: byType.cn ?? '',
			transactionName: byType.tr ?? ''
		};
	}

	/**
	 * @param {any} project
	 * @param {{ sequenceName: string, connectorName: string, transactionName: string }} context
	 * @returns {{ kind: 'sequence' | 'transaction', connectorName?: string, requestable: any } | null}
	 */
	function resolveExecutionTarget(project, context) {
		if (!project) {
			return null;
		}
		if (context.connectorName) {
			if (!context.transactionName) {
				return null;
			}
			return findConnectorRequestable(project, context);
		}
		if (!context.sequenceName) {
			return null;
		}
		const sequence = (project.sequence ?? []).find(
			(item) => item?.name === context.sequenceName
		) ?? {
			name: context.sequenceName,
			variable: [],
			testcase: []
		};
		return { kind: 'sequence', requestable: normalizeRequestable(sequence) };
	}

	/**
	 * @param {any} projectData
	 * @param {{ connectorName: string, transactionName: string }} context
	 * @returns {{ kind: 'transaction', connectorName?: string, requestable: any } | null}
	 */
	function findConnectorRequestable(projectData, context) {
		const connector = checkArray(projectData?.connector).find(
			(item) => item?.name === context.connectorName
		);
		const transactions = checkArray(connector?.transaction).filter(
			(transaction) => transaction?.name
		);
		const requestable =
			transactions.find((transaction) => transaction.name === context.transactionName) ??
			transactions[0] ??
			null;
		if (!requestable) {
			return null;
		}
		return {
			kind: 'transaction',
			connectorName: connector?.name,
			requestable: normalizeRequestable(requestable)
		};
	}

	/**
	 * @param {any} requestable
	 * @returns {any}
	 */
	function normalizeRequestable(requestable) {
		return {
			...requestable,
			variable: checkArray(requestable.variable).map((variable) => ({
				...variable,
				send: 'false'
			})),
			testcase: checkArray(requestable.testcase).map((testcase) => ({
				...testcase,
				variable: checkArray(testcase.variable).map((variable) => ({
					...variable,
					send: 'false'
				}))
			}))
		};
	}

	/**
	 * @param {string} key
	 * @param {string} projectName
	 * @param {string} connectorName
	 * @param {string} transactionName
	 */
	async function loadExecutionFallback(key, projectName, connectorName, transactionName) {
		const lang = navigator.languages?.[0] ?? navigator.language ?? 'en';
		const response = await call('projects.GetTestPlatform', { projectName, lang });
		if (key !== executionFallbackKey) {
			return;
		}
		executionFallbackTarget = findConnectorRequestable(response?.admin?.project, {
			connectorName,
			transactionName
		});
	}

	/**
	 * The breadcrumb of the selection with the names of its objects, as "Catalog > Blocks > baserow > get"
	 * instead of the parts of its id; null until the tree has loaded the selected node.
	 * @param {{ id: string, label: string, objectName?: string }[]} trail
	 * @param {string} id
	 * @returns {{ id: string, label: string, title: string }[] | null}
	 */
	function trailBreadcrumb(trail, id) {
		const last = trail?.at(-1);
		if (!last || !id || !areEquivalentDboObjectIds(last.id, id)) {
			return null;
		}
		// an object is named by its name, as in its qname; its summary, which the tree shows, is told on hover
		return trail.map((node) => ({
			id: node.id,
			label: node.objectName || node.label,
			title: node.label
		}));
	}

	/** the kinds of the Flow items of a catalog, by the prefix of their id */
	const CATALOG_KINDS = { block: 'Block', namespace: 'Block namespace', provider: 'Block library' };

	/**
	 * The selected object as the tree names it, a block of a catalog by its name in a Flow
	 * ("baserow.get"), and what it is: the block an item of a Flow uses, its kind, or the block of a
	 * catalog it is part of, as its implementation.
	 * @param {{ id: string, label: string, objectName?: string, icon?: string, iconify?: string, classname?: string, flowType?: string }[]} trail
	 * @param {string} id
	 * @param {any} docItem the documentation of the selection
	 * @returns {any}
	 */
	function objectIdentity(trail, id, docItem) {
		const node = trail?.at(-1);
		if (!node || !id || !areEquivalentDboObjectIds(node.id, id)) {
			return docItem;
		}
		const catalogKind = (index) =>
			String(trail[index]?.id ?? '')
				.split('.')
				.at(-1)
				?.match(/^(block|namespace|provider)_/)?.[1] ?? '';
		// a block of a catalog is named as a Flow calls it, "namespace.block"
		const blockName = (index) =>
			catalogKind(index) === 'block' && catalogKind(index - 1) === 'namespace'
				? `${trail[index - 1].label}.${trail[index].label}`
				: '';
		const last = trail.length - 1;
		const name = blockName(last) || node.objectName || node.label;
		const ownerIndex = trail.findLastIndex((_, index) => index < last && blockName(index));
		const classname = String(node.classname ?? docItem?.classname ?? '');
		const className = classname.split('.').at(-1) ?? '';
		const virtual = className === 'FlowVirtualObject';
		const kind =
			(docItem?.isBlockDefinition && docItem?.name) ||
			CATALOG_KINDS[catalogKind(last)] ||
			flowTypeDisplayName(docItem?.flowType || node.flowType) ||
			(ownerIndex >= 0 ? blockName(ownerIndex) : '') ||
			(className && !virtual ? flowTypeDisplayName(className) : '') ||
			(docItem?.name !== 'Flow virtual object' ? String(docItem?.name ?? '') : '');
		// the block of the palette is told with its category, where the palette shows it
		const category = docItem?.isBlockDefinition ? String(docItem.category ?? '') : '';
		return {
			id,
			name,
			// the summary of the object, which the tree shows, when it is not its name
			summary: node.label && node.label !== name ? node.label : '',
			instanceName: kind && kind !== name ? [kind, category].filter(Boolean).join(' · ') : '',
			classname: virtual ? '' : classname,
			iconUrl:
				typeof node.icon === 'string' && node.icon.includes('?') ? `${getUrl()}${node.icon}` : '',
			iconify: node.iconify ?? ''
		};
	}

	/**
	 * The documentation is the one of the block of the object: named as in the palette, under its category.
	 * @param {PaletteItem | null} docItem
	 * @param {any} identity
	 */
	function docIdentity(docItem, identity) {
		if (!docItem?.isBlockDefinition || !identity) {
			return identity;
		}
		return {
			...identity,
			name: docItem.name || identity.name,
			instanceName: docItem.category || identity.name
		};
	}

	/**
	 * @param {string} id
	 * @returns {{ id: string, label: string, title: string }[]}
	 */
	function buildBreadcrumb(id) {
		if (!id || id === 'ROOT') {
			return [];
		}
		if (id.includes('/')) {
			// a file of a project, "Project//folder/file": the project, then the folders and the file
			const projectName = id.slice(0, id.indexOf('/'));
			const parts = id.slice(projectName.length).replace(/^\/+/, '').split('/').filter(Boolean);
			return [
				{ id: projectName, label: projectName, title: projectName },
				...parts.map((part, index) => ({
					id: `${projectName}//${parts.slice(0, index + 1).join('/')}`,
					label: part,
					title: parts.slice(0, index + 1).join('/')
				}))
			];
		}
		return id.split('.').reduce((items, segment) => {
			const previous = items[items.length - 1];
			const itemId = previous ? `${previous.id}.${segment}` : segment;
			const [, kind = '', name = segment] = segment.match(/^([^:]+):(.*)$/) ?? [];
			items.push({
				id: itemId,
				label: name || segment,
				title: kind ? `${kind}:${name}` : segment
			});
			return items;
		}, /** @type {{ id: string, label: string, title: string }[]} */ ([]));
	}

	/**
	 * @param {any} value
	 * @param {string[]} allowed
	 * @param {string} fallback
	 * @returns {string}
	 */
	function storedChoice(value, allowed, fallback) {
		return allowed.includes(value) ? value : fallback;
	}

	/**
	 * @returns {any}
	 */
	function readStudioLayoutPreferences() {
		if (!browser) {
			return null;
		}
		try {
			const raw = localStorage.getItem(STUDIO_LAYOUT_STORAGE_KEY);
			return raw ? JSON.parse(raw) : null;
		} catch (error) {
			console.warn('Unable to read Studio layout preferences', error);
			return null;
		}
	}

	/**
	 * @returns {any}
	 */
	function studioLayoutPreferences() {
		// the layout of the views is kept by the dock, for each profile
		return { profile, hideLibs, hideClosed };
	}

	function persistStudioLayoutPreferences() {
		if (!browser) {
			return;
		}
		try {
			localStorage.setItem(STUDIO_LAYOUT_STORAGE_KEY, JSON.stringify(studioLayoutPreferences()));
		} catch (error) {
			console.warn('Unable to save Studio layout preferences', error);
		}
	}

	function restoreStudioLayoutPreferences() {
		const preferences = readStudioLayoutPreferences();
		if (!preferences) {
			return;
		}
		profile = storedChoice(preferences.profile, PROFILE_IDS, profile);
		hideLibs = Boolean(preferences.hideLibs);
		hideClosed = Boolean(preferences.hideClosed);
		dock?.setProfile(profile);
	}

	function clearStudioRouteHash() {
		if (!browser || !page.url.hash) {
			return;
		}
		void goto(selectionUrl(selectedId), {
			replace: true,
			reset: false
		});
	}

	/**
	 * @param {string} id
	 * @returns {boolean}
	 */
	function isStepSelection(id) {
		return /\.st:|\.step:|Step/i.test(id ?? '');
	}

	/**
	 * @param {string} id
	 * @param {number} serial
	 */
	async function loadSelectionEditorMeta(id, serial) {
		const response = await call('studio.properties.Get', { id });
		if (serial !== selectionMetaSerial) {
			return;
		}
		const properties = Object.entries(response?.properties ?? {}).map(([key, property]) => ({
			displayName: key,
			originalValue: property.value,
			...property
		}));
		const editorProperty = findPrimaryEditorProperty(properties, id);
		if (
			editorProperty &&
			isCodeEditorProperty(editorProperty, id) &&
			dockVisible.execution &&
			dockOpen.code &&
			!dockVisible.code
		) {
			setWorkPanel('code');
		}
	}

	/**
	 * @param {string} id
	 * @param {number} serial
	 */
	async function loadFrontendAuthoringReference(id, serial, keepEqual = false) {
		const response = await call('studio.treeview.Authoring', { id });
		if (serial !== frontendAuthoringSerial || selectedId !== id) {
			return;
		}
		const reference = response?.reference ?? null;
		if (keepEqual && JSON.stringify(reference) === JSON.stringify(frontendAuthoringReference)) {
			return;
		}
		frontendAuthoringReference = reference;
	}

	/**
	 * Reloads the address of the selected node in its source, which a mutation can change without
	 * changing its id (a move): the preview highlights it where it is.
	 */
	function refreshFrontendAuthoringReference() {
		const id = selectedId;
		if (!dockOpen.frontend || !id || id === 'ROOT') {
			return;
		}
		void loadFrontendAuthoringReference(id, ++frontendAuthoringSerial, true);
	}

	/**
	 * @param {import('#lib/studio/flowAuthoring.js').FlowAuthoringReference} reference
	 */
	async function selectFrontendAuthoringReference(reference) {
		const response = await call('studio.treeview.Authoring', {
			project: applicationProjectName,
			reference: JSON.stringify(reference)
		});
		const id = String(response?.id ?? '');
		if (!id) {
			return;
		}
		frontendAuthoringReference = response?.reference ?? reference;
		selectedId = id;
		setSidePanel('properties');
	}

	/**
	 * @param {string} id
	 */
	function canShowInFrontend(id) {
		return frontendPreviewMode === 'development' && isFrontendAuthoringNodeId(id);
	}

	/**
	 * The agent opened a page in its browser: the Studio following it shows its Agent view, as it shows the preview of
	 * the application it opens.
	 */
	function showAgentPage() {
		if (followingAgent && !agentFollow.paused) {
			dock?.show('agent');
		}
	}

	/**
	 * Switch to the live development preview and arm the one-shot selector so
	 * the current tree object is both revealed and ready for a touch selection.
	 * @param {string} id
	 */
	function showInFrontend(id) {
		if (!canShowInFrontend(id)) {
			return;
		}
		selectedId = id;
		showApplication(parseSelection(id).projectName);
		setProfile('frontend');
		dock?.show('frontend');
		frontendAuthoringMode = 'select';
	}

	/**
	 * @param {any} item Palette insertion uses the same acceptance and mutation path as a drop.
	 * @param {string} [parentId]
	 * @param {import('#lib/studio/dnd.js').DropPosition} [position]
	 */
	async function addPaletteItem(item, parentId = '', position = 'inside') {
		const target = parentId || selectedId;
		if (!target) return;
		let handled = false;
		onStudioMutationBusyChange(true);
		try {
			const result = await performDboDrop({
				payload: { type: 'paletteData', data: item, options: {} },
				target,
				position,
				dropAction: 'copy'
			});
			if (result.handled) return;
			if (!result.done)
				throw new Error(`This component cannot be added ${position} the selected object.`);
			handled = true;
			await onStudioMutation({ ...result, source: 'palette' });
		} finally {
			onStudioMutationBusyChange(false, handled);
		}
	}

	$effect(() => {
		// the selected component of an NGX application shows in its preview, as in the Eclipse Studio, wherever the
		// preview is laid out, as in the Vibe profile where it follows the agent
		const id =
			(profile === 'frontend' || Boolean(dockOpen.frontend)) &&
			parseSelection(selectedId).projectName === applicationProjectName &&
			/\.(pg|mn|sp):/.test(selectedId)
				? selectedId
				: '';
		if (!id) {
			ngxReference = null;
			return;
		}
		void call('studio.ngxbuilder.Authoring', { action: 'reference', id }).then((result) => {
			if (selectedId === id && Array.isArray(result?.classes)) {
				ngxReference = {
					id,
					classes: result.classes.map(String),
					segment: String(result.segment ?? '')
				};
			}
		});
	});

	/**
	 * @param {string} priority
	 * @returns {Promise<string>} the id of the component of the NGX application with the priority
	 */
	async function ngxComponentId(priority) {
		const result = await call('studio.ngxbuilder.Authoring', {
			action: 'find',
			project: applicationProjectName,
			priority
		});
		return String(result?.id ?? '');
	}

	/**
	 * Selects in the tree the component clicked in the preview of an NGX application.
	 * @param {string} priority
	 */
	async function selectInNgxPreview(priority) {
		const id = await ngxComponentId(priority);
		if (id) {
			selectObject(id);
		}
	}

	/**
	 * A component of the preview dragged in it moves as a drop of the tree, its object found once dropped.
	 * @param {string} priority
	 */
	function ngxDragStart(priority) {
		draggedData.set({ type: 'treeData', data: { id: '', priority }, options: {} });
	}

	function ngxDragEnd() {
		draggedData.set(undefined);
	}

	/**
	 * @returns {boolean} whether a palette item or a tree object is dragged, kept for its drop
	 */
	function ngxCanDrop() {
		const data = get(draggedData);
		if (data?.type === 'paletteData' || data?.type === 'treeData') {
			ngxDropPayload = data;
			return true;
		}
		return false;
	}

	/**
	 * Drops the dragged palette item or tree object before, inside or after a component of the preview of
	 * an NGX application, as the Eclipse Studio drops them in its application editor.
	 * @param {{ priority: string, position: 'before' | 'inside' | 'after' }} request
	 */
	async function dropInNgxPreview(request) {
		const payload = ngxDropPayload;
		ngxDropPayload = null;
		if (payload?.type === 'treeData' && !payload.data?.id && payload.data?.priority) {
			// a component of the preview, dragged in it
			payload.data.id = await ngxComponentId(payload.data.priority);
		}
		const target = payload?.data?.id !== '' ? await ngxComponentId(request.priority) : '';
		if (!target || target === payload?.data?.id) {
			return;
		}
		let handled = false;
		onStudioMutationBusyChange(true);
		try {
			let result = await performDboDrop({
				payload,
				target,
				position: request.position,
				dropAction: payload.type === 'paletteData' ? 'copy' : 'move'
			});
			if (!result.done && !result.handled && payload?.type === 'paletteData') {
				// as the application editor of the Eclipse Studio: an action dropped on a component goes in its
				// event, the component refusing it
				const event = await ngxControlEvent(target);
				if (event) {
					result = await performDboDrop({
						payload,
						target: event,
						position: 'inside',
						dropAction: 'copy'
					});
				}
			}
			if (result.done) {
				handled = true;
				await onStudioMutation({ ...result, source: 'preview' });
			} else if (payload?.type === 'paletteData' && !result.handled) {
				toaster.info({ description: 'This component does not take the object dropped on it.' });
			}
		} finally {
			onStudioMutationBusyChange(false, handled);
		}
	}

	/**
	 * @param {string} id a component of an NGX application
	 * @returns {Promise<string>} its first event, as the one the Eclipse Studio drops an action in, or ''
	 */
	async function ngxControlEvent(id) {
		// with the classes of the objects, which the tree gives for the Flow view
		const result = await call(
			'studio.treeview.Get',
			{ id, flow: 'true' },
			{ silentError: () => true }
		);
		/** @param {any[]} nodes @returns {any[]} */
		const flat = (nodes) =>
			nodes.flatMap((node) =>
				node?.icon === 'folder' ? flat(Array.isArray(node.children) ? node.children : []) : [node]
			);
		const event = flat(Array.isArray(result?.children) ? result.children : []).find(
			(node) => node?.classname === 'UIControlEvent'
		);
		return String(event?.id ?? '');
	}

	/** The message when the preview shows an element the project no longer has */
	const STALE_AUTHORING_MESSAGE =
		'This element of the preview is no longer in the project: reload the preview.';

	/**
	 * Route a palette drop from the same-origin development viewer through the
	 * exact tree mutation contract already used by Studio DnD.
	 * @param {{ reference: import('#lib/studio/flowAuthoring.js').FlowAuthoringReference, position: 'before' | 'inside' | 'after', payload: import('#lib/studio/dnd.js').DboDragPayload }} request
	 */
	async function dropInFrontend(request) {
		// the preview shows the application of applicationProjectName, whatever object is selected
		const mapping = await call('studio.treeview.Authoring', {
			project: applicationProjectName,
			reference: JSON.stringify(request.reference)
		});
		const target = String(mapping?.id ?? '');
		if (!target) {
			if (!mapping?.isError) {
				toaster.error({ description: STALE_AUTHORING_MESSAGE });
			}
			return;
		}
		let handled = false;
		onStudioMutationBusyChange(true);
		try {
			// as in the tree, a node that takes nothing inside gets the drop after it
			const result = await performDboDrop({
				payload: request.payload,
				target,
				position: request.position,
				dropAction: 'copy',
				fallbackTarget: target,
				fallbackPosition: 'after'
			});
			if (result.done) {
				handled = true;
				await onStudioMutation({ ...result, source: 'preview' });
			}
		} finally {
			onStudioMutationBusyChange(false, handled);
		}
	}

	/**
	 * Move one source-backed frontend node through the same precise mutation
	 * contract as tree DnD, after resolving both DOM references back to AST ids.
	 * @param {{ source: import('#lib/studio/flowAuthoring.js').FlowAuthoringReference, reference: import('#lib/studio/flowAuthoring.js').FlowAuthoringReference, position: 'before' | 'inside' | 'after' }} request
	 */
	async function moveInFrontend(request) {
		const [sourceMapping, targetMapping] = await Promise.all([
			call('studio.treeview.Authoring', {
				project: applicationProjectName,
				reference: JSON.stringify(request.source)
			}),
			call('studio.treeview.Authoring', {
				project: applicationProjectName,
				reference: JSON.stringify(request.reference)
			})
		]);
		const source = String(sourceMapping?.id ?? '');
		const target = String(targetMapping?.id ?? '');
		if (!source || !target || source === target) {
			if ((!source || !target) && !sourceMapping?.isError && !targetMapping?.isError) {
				toaster.error({ description: STALE_AUTHORING_MESSAGE });
			}
			return;
		}
		let handled = false;
		onStudioMutationBusyChange(true);
		try {
			const result = await performDboDrop({
				payload: { type: 'treeData', data: { id: source } },
				target,
				position: request.position,
				dropAction: 'move',
				fallbackTarget: target,
				fallbackPosition: 'after'
			});
			if (result.done) {
				handled = true;
				await onStudioMutation({ ...result, source: 'preview' });
			}
		} finally {
			onStudioMutationBusyChange(false, handled);
		}
	}

	/**
	 * The tree object of a node the preview shows, in the application it shows.
	 * @param {import('#lib/studio/flowAuthoring.js').FlowAuthoringReference} reference
	 */
	async function frontendAuthoringObject(reference) {
		const mapping = await call('studio.treeview.Authoring', {
			project: applicationProjectName,
			reference: JSON.stringify(reference)
		});
		return String(mapping?.id ?? '');
	}

	/**
	 * The actions the preview offers on the object it shows selected: those of its menu in the tree
	 * that act on the object itself, as Disable or Enable, and its deletion.
	 * @param {import('#lib/studio/flowAuthoring.js').FlowAuthoringReference} reference
	 * @returns {Promise<import('#lib/studio/flowAuthoring.js').FlowAuthoringAction[]>}
	 */
	async function frontendAuthoringActions(reference) {
		const id = await frontendAuthoringObject(reference);
		if (!id) {
			return [];
		}
		// the chip asks as soon as a node is selected: a failure leaves it its own actions, silently
		const response = await getStudioContextMenu(id, { silentError: () => true });
		const items = Array.isArray(response?.menu?.items) ? response.menu.items : [];
		return [
			...items
				.filter((item) => /^flow\.node\./.test(String(item?.id ?? '')) && item.enabled !== false)
				.map((item) => ({
					id: String(item.id),
					label: String(item.label || item.id),
					description: String(item.description ?? '')
				})),
			{
				id: 'object.delete',
				label: 'Delete',
				description: 'Delete this object and its children.',
				danger: true
			}
		];
	}

	/**
	 * Runs an action of the chip of the preview as the menu of the tree runs it, with its confirmation.
	 * @param {{ reference: import('#lib/studio/flowAuthoring.js').FlowAuthoringReference, action: string }} request
	 */
	async function runFrontendAuthoringAction(request) {
		const id = await frontendAuthoringObject(request.reference);
		if (!id) {
			toaster.error({ description: STALE_AUTHORING_MESSAGE });
			return;
		}
		if (request.action === 'object.delete') {
			await deleteTreeObject(id);
			return;
		}
		const response = await getStudioContextMenu(id);
		const items = Array.isArray(response?.menu?.items) ? response.menu.items : [];
		const action = items.find((item) => item?.id === request.action);
		if (!action?.enabled || (action.confirm && !window.confirm(action.confirm))) {
			return;
		}
		const result = await runStudioContextAction(id, action);
		await onStudioContextAction({ nodeId: id, action, result });
	}

	/** @param {{ mode: string, palette: string, tokens: any[] }} context */
	function updateFrontendThemeContext(context) {
		frontendTheme = { projectName: applicationProjectName, context };
	}

	/**
	 * @param {EditorTarget} target
	 */
	function openPropertyEditor(target) {
		if (!target?.id) {
			return;
		}
		editorTarget = {
			...target,
			serial: Date.now()
		};
		selectedId = target.id;
		if (profile === 'frontend') {
			setFrontendResult('code');
		} else {
			setWorkPanel('code');
		}
	}

	/**
	 * @param {EditorTarget} target
	 */
	function openPropertyPicker(target) {
		if (!target?.id) {
			return;
		}
		pickerTarget = togglePropertyPickerTarget(pickerTarget, target);
		if (!pickerTarget) {
			return;
		}
		selectedId = target.id;
		setSidePanel('properties');
	}

	/**
	 * @param {PaletteItem} item
	 */
	function selectPaletteItem(item) {
		selectedPaletteItem = item;
	}

	function clearSelectedTreeDocumentation() {
		selectedTreeDocSerial += 1;
		selectedTreeDocRequestKey = '';
		selectedTreeDocItem = null;
		selectedTreeDocLoading = false;
		selectedTreeDocError = '';
	}

	/**
	 * @param {string} id
	 * @param {number} serial
	 */
	async function loadSelectedTreeDocumentation(id, serial) {
		selectedTreeDocLoading = true;
		selectedTreeDocError = '';
		try {
			const item = await resolveSelectedTreeDocumentation(id);
			if (serial === selectedTreeDocSerial) {
				selectedTreeDocItem = item;
			}
		} catch (error) {
			if (serial === selectedTreeDocSerial) {
				selectedTreeDocItem = null;
				selectedTreeDocError = String(error instanceof Error ? error.message : error);
			}
		} finally {
			if (serial === selectedTreeDocSerial) {
				selectedTreeDocLoading = false;
			}
		}
	}

	/**
	 * @param {string} id
	 * @returns {Promise<PaletteItem | null>}
	 */
	async function resolveSelectedTreeDocumentation(id) {
		const response = await call('studio.properties.Get', { id });
		const properties = response?.properties ?? {};
		if (isFrontendBlockDefinitionSourceId(id)) {
			return selectedObjectDocFallback(id, properties);
		}
		// the block of a Flow item, which its properties do not show
		const flowType =
			propertyValue(properties, 'Flow type', 'virtualType') || String(response?.flowType ?? '');
		const javaClass = propertyValue(properties, 'Java class', 'P_JavaClass');
		const type = propertyValue(properties, 'Type', 'P_Type');
		if (flowType || javaClass) {
			const paletteItem = await findPaletteItem(id, { flowType, javaClass, type });
			if (paletteItem) {
				return blockDefinitionForInstance(paletteItem, id, properties);
			}
		}
		return selectedObjectDocFallback(id, properties, flowType);
	}

	/**
	 * @param {string} id
	 * @param {{ flowType?: string, javaClass?: string, type?: string }} identity
	 * @returns {Promise<PaletteItem | null>}
	 */
	async function findPaletteItem(id, identity) {
		const parentId = parentPaletteId(id);
		if (!parentId) {
			return null;
		}
		const context = await loadPaletteContext(parentId);
		const item = findBlockDefinition(context.categories, identity);
		// the item of the palette is under its category, which names where to find it
		const category = item && context.categories.find((entry) => entry?.items?.includes(item))?.name;
		return item && category && !item.category ? { ...item, category } : item;
	}

	/**
	 * @param {string} id
	 * @param {Record<string, any>} properties
	 * @returns {PaletteItem | null}
	 */
	function selectedObjectDocFallback(id, properties, blockType = '') {
		const flowType = propertyValue(properties, 'Flow type', 'virtualType') || blockType;
		const name =
			flowTypeDisplayName(flowType) ||
			propertyValue(properties, 'Type') ||
			propertyValue(properties, 'Summary', 'summary') ||
			propertyValue(properties, 'Name') ||
			selectionLabel(id);
		const classname = propertyValue(properties, 'Java class');
		if (!name && !classname) {
			return null;
		}
		const definitionDocumentation = propertyDocumentationFromDefinition(properties);
		const propertyDocumentation = definitionDocumentation.length
			? definitionDocumentation
			: propertyDocumentationFromProperties(properties);
		return {
			id,
			name,
			classname,
			instanceName: propertyValue(properties, 'Summary', 'summary'),
			flowType,
			description: propertyValue(properties, 'Description', 'description'),
			longDescriptionText: propertyValue(properties, 'Long description', 'longDescription'),
			isBlockDefinition: false,
			propertyDocumentation
		};
	}

	/**
	 * @param {Record<string, any>} properties
	 * @param {string} name
	 * @returns {string}
	 */
	function propertyValue(properties, name, technicalName = '') {
		return objectPropertyValue(properties, name, technicalName);
	}

	function canRevealBlockDefinition(id) {
		return isFrontendAuthoringNodeId(id);
	}

	async function revealInPalette(id) {
		const item = await resolveSelectedTreeDocumentation(id);
		if (!item?.isBlockDefinition) {
			toaster.info({ description: 'The palette does not hold this block.' });
			return;
		}
		selectedTreeDocItem = item;
		selectedPaletteItem = item;
		paletteRevealRequest = {
			key: item.id || item.classname || item.name || '',
			contextId: parentPaletteId(id),
			serial: paletteRevealRequest.serial + 1
		};
		setSidePanel('palette');
	}

	/**
	 * Opens the code of a definition implemented as source (Rhino block, Svelte component).
	 * @param {string} id
	 */
	function openSource(id) {
		selectedId = id;
		setSidePanel('properties');
		editorTarget = { id, sourceDocument: true, serial: Date.now() };
		if (profile === 'frontend') {
			setFrontendResult('code');
		} else {
			setWorkPanel('code');
		}
	}

	/**
	 * @param {string} id
	 * @returns {boolean} whether the tree id is a file of a project, as "Project/path/name.ext"
	 */
	function isProjectFileId(id) {
		return (
			Boolean(id?.includes('/')) &&
			id.slice(id.lastIndexOf('/') + 1).includes('.') &&
			!projectFileFolders.has(id)
		);
	}

	/** the selected object whose source was asked to the code editor, once for its selection */
	let sourceSelectionId = '';
	// what the code editor is asked to show is asked for the selected object: it is forgotten once another
	// object is selected, shown by the tree or not, so that the object selected again asks for its code again
	$effect(() => {
		const id = selectedId;
		untrack(() => {
			if (editorTarget && !isEditorTargetOf(editorTarget, id)) {
				editorTarget = null;
			}
			if (id !== sourceSelectionId) {
				sourceSelectionId = '';
			}
		});
	});

	// a file of a project selected in the tree opens in the code editor, as in the Eclipse Studio
	$effect(() => {
		const id = selectedId;
		if (!isProjectFileId(id) || profile === 'vibe') {
			return;
		}
		untrack(() => {
			if (editorTarget?.id === id && editorTarget?.sourceDocument) {
				return;
			}
			editorTarget = { id, sourceDocument: true, serial: Date.now() };
			if (profile === 'frontend') {
				setFrontendResult('code');
			} else {
				setWorkPanel('code');
			}
		});
	});

	// the code of a Flow or of a block is its source, the one of a step or of an object of a page the source
	// that holds it, at its line: the code editor shows it once the object is selected, where a property
	// edited as code may replace it until another object is selected
	$effect(() => {
		const id = selectedId;
		const node = selectedTrail.at(-1);
		if (!id || !areEquivalentDboObjectIds(node?.id, id) || id === sourceSelectionId) {
			return;
		}
		sourceSelectionId = id;
		const holder = selectedTrail.findLast((object) => object.source || object.sourceFile);
		if (!holder || profile === 'vibe') {
			return;
		}
		untrack(() => {
			if (holder !== node) {
				// (a property of it asked to the code editor is shown instead)
				if (holder.source && editorTarget?.id !== id) {
					editorTarget = {
						id,
						sourceDocument: true,
						serial: Date.now(),
						file: holder.id,
						line: node?.sourceLine
					};
				}
				return;
			}
			if (node.sourceFile) {
				const { sourceFile: file, sourceFilePath: path } = node;
				editorTarget = { id, sourceDocument: true, serial: Date.now(), file, path };
				return;
			}
			if (editorTarget?.id !== id || !editorTarget?.sourceDocument) {
				editorTarget = { id, sourceDocument: true, serial: Date.now() };
			}
		});
	});

	// Go to target: the requestable or the Flow a node names is selected in the tree
	/**
	 * @param {string} targetId
	 */
	function revealTarget(targetId) {
		selectedId = targetId;
		setSidePanel('properties');
	}

	async function revealBlockDefinition(id) {
		const item = await resolveSelectedTreeDocumentation(id);
		const sourceId = blockDefinitionSourceId(item);
		if (!sourceId) {
			return;
		}
		selectedId = sourceId;
		setSidePanel('properties');
		editorTarget = {
			id: sourceId,
			sourceDocument: true,
			serial: Date.now()
		};
		if (profile === 'frontend') {
			setFrontendResult('code');
		} else {
			setWorkPanel('code');
		}
	}

	/**
	 * @param {string} id
	 * @returns {string}
	 */
	function selectionLabel(id) {
		if (id.includes('/')) {
			return id.split('/').filter(Boolean).at(-1) || 'Files';
		}
		const segment = id.split('.').at(-1) ?? id;
		return segment.replace(/^[^:]+:/, '') || id;
	}

	/**
	 * @param {{ id: string, data: any }} node
	 */
	function onFlowNodeSelected(node) {
		if (node?.data?.originalId) {
			selectedId = node.data.originalId;
		}
	}

	/**
	 * @param {import('#lib/studio/dnd.js').DboDropResult} mutation
	 * @param {boolean} followSelection
	 */
	async function onStudioMutation(mutation, followSelection = true) {
		scheduleTreeDiffRefresh();
		scheduleTreeMergeRefresh();
		const serial = ++mutationRefreshSerial;
		localMutationEvents.remember(mutation);
		lastStudioMutation = mutation;
		studioMutationSerial += 1;
		const nextSelection = mutation?.selectedId || mutation?.id;
		if (
			mutation?.payload?.type === 'paletteData' &&
			(mutation?.selectionSourcePath || mutation?.projectedSourcePath)
		) {
			// A freshly inserted source-backed widget is immediately editable. Avoid
			// starting a parent-sensitive palette request for the new child while its
			// properties are the user's next interaction.
			dock?.show('properties');
		}
		if (nextSelection && followSelection) {
			selectedId = nextSelection;
		}
		if (shouldStartInlineRename(mutation) && nextSelection) {
			renameTargetId = nextSelection;
			addedObjectId = nextSelection;
		} else if (mutation?.payload?.type === 'renameData') {
			renameTargetId = '';
		}
		try {
			await refreshStudioProject(
				nextSelection || mutation?.parentId || mutation?.target || selectedId
			);
			markProjectDirty(nextSelection || mutation?.parentId || mutation?.target || selectedId);
			// the other projects a rename changed
			for (const id of [mutation?.requestableProjectionId ?? []].flat()) {
				markProjectDirty(id);
			}
		} finally {
			if (mutation?.payload?.type === 'paletteData' && mutation?.done && nextSelection) {
				void askCreationDetails(String(mutation.payload?.data?.classname ?? ''), nextSelection);
			}
			if (serial === mutationRefreshSerial) {
				// A mutation can keep the selected id (for example Enable/Disable).
				// Properties must reload even when the selection itself did not change.
				propertiesRefreshSerial += 1;
				refreshFrontendAuthoringReference();
				// StudioTreePanel refreshes only the affected mutation context; a global tree
				// refresh can collapse expanded branches while rename/reveal is in progress.
				refreshStudioViews({ tree: false, flow: true });
			}
		}
	}

	/**
	 * Asks what the new object wizard of the Eclipse Studio asks for a new object from the palette: the query of a
	 * SQL transaction, the path of a URL mapping, whose variables and parameters follow.
	 * @param {string} classname
	 * @param {string} id
	 */
	async function askCreationDetails(classname, id) {
		const question = /\.SqlTransaction$/.test(classname)
			? {
					name: 'sqlQuery',
					message: 'The SQL query of the transaction ({{name}} for a variable)',
					value: ''
				}
			: /\.(PathMapping|UrlMapping)$/.test(classname)
				? {
						name: 'path',
						message: 'The path of the mapping ({name} for a path parameter)',
						value: '/'
					}
				: null;
		if (!question) {
			return;
		}
		const value = await studioPrompt(question.message, question.value);
		if (!value?.trim()) {
			return;
		}
		const result = await call('studio.properties.Set', {
			id,
			prop: JSON.stringify({ name: question.name, value: value.trim() })
		});
		if (result?.done) {
			await refreshAfterPropertySave(id, result);
		}
	}

	/**
	 * A context action starts, here, from the menu of the tree or from the Build view. The start of the
	 * application of a project takes the time of the installs and of the generation: the preview shows the
	 * project and tells its launch until its answer, also asked from the backend, which has no preview.
	 * @param {{ nodeId: string, action: any }} event
	 */
	function onStudioContextActionStart(event) {
		const projectName = parseSelection(event?.nodeId ?? '').projectName;
		if (startsFrontend(event?.action) && projectName) {
			if (profile === 'backend') {
				setProfile('frontend');
			}
			showApplication(projectName);
			frontendLaunches.set(projectName, { status: 'starting' });
		}
	}

	/**
	 * What a context action answered, wherever it was asked, tells the preview of the application of its
	 * project: how a launch ended, why it failed with a way to ask it again, and the application the answer
	 * serves, which ends a failed launch, as a server started from elsewhere and found running.
	 * @param {{ nodeId: string, action: any, result: any }} event
	 */
	function onFrontendAnswer(event) {
		const projectName = parseSelection(event?.nodeId ?? '').projectName || selectedProjectName;
		if (!projectName) {
			return;
		}
		const launch = frontendLaunches.get(projectName);
		const next = frontendLaunchAfter(launch, event?.action, event?.result);
		if (next && next !== launch) {
			frontendLaunches.set(projectName, next);
		}
		if (servesFrontend(event?.action, event?.result)) {
			frontendPreview = {
				projectName,
				url: studioPreviewUrl(event.result.openUrl),
				mode: 'development'
			};
			// (a start has shown it already, and the developer may have gone back since)
			if (profile === 'backend' && !startsFrontend(event?.action)) {
				setProfile('frontend');
			}
			showApplication(projectName);
		}
	}

	/**
	 * @param {{ nodeId: string, action: { id?: string }, result: any }} event
	 */
	async function onStudioContextAction(event) {
		const actionId = String(event?.action?.id ?? '');
		const result = event?.result;
		const projectName = parseSelection(event?.nodeId ?? '').projectName || selectedProjectName;
		onFrontendAnswer(event);
		if (result?.message && (actionId.startsWith('object.') || result.ok === false)) {
			// the actions on the objects outside the Flows tell why they did nothing, the others when they fail
			if (result.ok === false) {
				// with the reason their result gives, as the output of the failed step of a builder
				toaster.error({
					description: String(result.message),
					meta: { error: studioBuilderFailure(result) },
					duration: 10000
				});
			} else {
				toaster.info({ description: String(result.message) });
			}
		}
		// a failed request already shows its error
		if (result?.ok === false || result?.isError) {
			return;
		}
		if (result?.additions) {
			additionsChoice = { nodeId: event.nodeId, action: event.action, additions: result.additions };
			return;
		}
		if (
			actionId === 'frontbuilder.svelte.dev.stop' ||
			actionId === 'frontbuilder.svelte.build' ||
			actionId === 'frontbuilder.svelte.openBuilt'
		) {
			if (frontendPreview.projectName === projectName) {
				frontendPreview = { projectName: '', url: '', mode: 'production' };
			}
			dismissFrontendLaunchFailure(projectName);
		}
		if (result?.projects) {
			// another project was loaded, as a referenced project updated from its repository
			await Projects.refresh();
		}
		const mutation = contextAuthoringMutation(result, event.nodeId);
		if (mutation) {
			await onStudioMutation(mutation);
		} else if (result?.refresh) {
			await refreshStudioProject(event.nodeId);
			refreshTreeContext(event.nodeId, 'contextAction');
			refreshStudioViews();
		}
		if (result?.changed) {
			markProjectDirty(event.nodeId);
		}
		if (result?.selectedId) {
			// the object the action created, as a view of a design document, is selected
			selectedId = String(result.selectedId);
		}
	}

	/**
	 * @param {'production' | 'development'} mode
	 */
	async function changeFrontendPreviewMode(mode) {
		const projectName = applicationProjectName;
		if (frontendPreviewBusy || !projectName) {
			return;
		}
		if (mode === 'production') {
			frontendPreview = {
				projectName,
				url: '',
				mode: 'production'
			};
			// the built application is chosen over a launch that failed
			dismissFrontendLaunchFailure(projectName);
			return;
		}
		const selection =
			parseSelection(selectedId).projectName === projectName ? selectedId : projectName;
		await openFrontendDevelopmentPreview(projectName, selection, true);
	}

	/**
	 * The preview no longer tells the failed launch of the application of a project: the application is
	 * served, or its built one is asked.
	 * @param {string} projectName
	 */
	function dismissFrontendLaunchFailure(projectName) {
		if (frontendLaunches.get(projectName)?.status === 'failed') {
			frontendLaunches.set(projectName, { status: 'idle' });
		}
	}

	/**
	 * Restores a running development viewer after a Studio refresh without
	 * starting a new process. A user can still switch back to Prod for the
	 * current Studio session without stopping the server.
	 * @param {string} projectName
	 * @param {string} selection
	 */
	async function reconcileFrontendPreview(projectName, selection) {
		await openFrontendDevelopmentPreview(projectName, selection, false);
	}

	/**
	 * @param {string} projectName
	 * @param {string} selection
	 * @param {boolean} startWhenStopped
	 */
	async function openFrontendDevelopmentPreview(projectName, selection, startWhenStopped) {
		if (frontendPreviewBusy) {
			return false;
		}
		frontendPreviewBusy = true;
		try {
			const target = await findFrontendDevAction(projectName, selection, startWhenStopped);
			if (!target) {
				if (startWhenStopped) {
					// an NGX application: its builder serves it, as the Dev mode of the Eclipse Studio
					dock?.show('build');
					builderServeRequest = Date.now();
				}
				return false;
			}
			if (!startWhenStopped && startsFrontend(target.action)) {
				// a stopped server is only shown as such: the preview offers to run the application
				return false;
			}
			const result = await runFrontendDevAction(target);
			return result?.ok !== false && !result?.isError;
		} catch (error) {
			console.warn('Unable to reconcile the frontend development preview', error);
			return false;
		} finally {
			frontendPreviewBusy = false;
		}
	}

	/**
	 * Runs the action of the development server found for the application of a project, as the menu of the tree
	 * runs it: the preview tells a start, then how it ended.
	 * @param {{ nodeId: string, action: any }} target
	 */
	async function runFrontendDevAction(target) {
		onStudioContextActionStart(target);
		const result = await runStudioContextAction(target.nodeId, target.action);
		await onStudioContextAction({ ...target, result });
		return result;
	}

	/**
	 * Renames a project, its folder and its file, as F2 on a project in the tree of the Eclipse Studio: the
	 * references of the other projects to it keep working.
	 * @param {string} projectName
	 */
	async function renameProject(projectName) {
		const newName = (await studioPrompt(`Rename the project ${projectName}`, projectName))?.trim();
		if (!newName || newName === projectName) {
			return;
		}
		await settlePropertyApply();
		const result = await call('studio.dbo.Rename', {
			id: projectName,
			name: newName,
			update: 'UPDATE_NONE'
		});
		if (result?.done) {
			clearProjectDirty(projectName);
			await Projects.refresh();
			selectedId = String(result.id ?? newName);
			refreshStudioViews();
		}
	}

	/**
	 * @param {string} projectName
	 * @param {string} nodeId the selected object
	 * @returns {Promise<string>} the transaction Ctrl+F5 runs, as a request without parameters chooses it on
	 *          a server, or none
	 */
	async function defaultTransactionId(projectName, nodeId) {
		return implicitTransactionId(
			projectName,
			nodeId,
			async (id) => (await call('studio.treeview.Get', { id }))?.children ?? []
		);
	}

	/**
	 * Executes the NGX application of a project, as Execute in the tree of the Eclipse Studio opens its editor:
	 * the Frontend profile shows the application its builder serves in development mode.
	 * @param {string} projectName
	 * @param {string} [install] update to update the packages first, as Update packages and Execute
	 */
	function executeFrontend(projectName, install = '') {
		if (!projectName) {
			return;
		}
		if (selectedProjectName !== projectName) {
			selectedId = projectName;
		}
		showApplication(projectName);
		setProfile('frontend');
		dock?.show('build');
		builderServeRequest = { at: Date.now(), install };
	}

	/**
	 * Executes the application of the selected project, as the Run Application Low Code editor button of the
	 * projects of the Eclipse Studio: an NGX application, or a Flow frontend through its development server.
	 */
	async function executeSelectedFrontend() {
		const projectName = selectedProjectName;
		if (!projectName) {
			return;
		}
		const response = await getStudioContextMenu(projectName);
		const items = Array.isArray(response?.menu?.items) ? response.menu.items : [];
		if (items.some((item) => item?.id === 'frontend.execute')) {
			executeFrontend(projectName);
			return;
		}
		const target = await findFrontendDevAction(projectName, selectedId, true);
		if (target) {
			setProfile('frontend');
			// the preview, which tells the launch of the application
			setFrontendResult('frontend');
			await runFrontendDevAction(target);
			return;
		}
		toaster.info({
			description: `The project ${projectName} has no frontend application to run. To run a sequence or a transaction, select it and press F5.`
		});
	}

	/**
	 * Finds the action of the development server of the application of a project, and learns from it whether
	 * the project has an application to run: the preview then tells it is not started, rather than a project
	 * without frontend application.
	 * @param {string} projectName
	 * @param {string} selection
	 * @param {boolean} startWhenStopped
	 * @returns {Promise<{ nodeId: string, action: any } | null>} the action that shows the server when it runs,
	 *          else the one that starts it
	 */
	async function findFrontendDevAction(projectName, selection, startWhenStopped) {
		const target = await frontendDevTarget(
			frontendBuilderCandidates(projectName, selection),
			(id) => getStudioContextMenu(id),
			startWhenStopped
		);
		if (!target) {
			frontendLaunches.delete(projectName);
		} else if (!frontendLaunches.has(projectName)) {
			frontendLaunches.set(projectName, { status: 'idle' });
		}
		return target;
	}

	/**
	 * @param {string} projectName
	 * @returns what the preview shows of the application of a project, as its panel tells it
	 */
	function frontendPreviewShows(projectName) {
		return frontendPreviewState({
			projectName,
			served: Boolean(frontendPreviewUrl),
			built:
				Projects.projects.find((project) => project?.name === projectName)?.hasFrontend !== 'false',
			launch: frontendLaunches.get(projectName)?.status
		});
	}

	/**
	 * Reads the private requestables the application of a project calls in the menu of its frontend builder,
	 * for its preview. A read in the background: the latest one alone is told, and a failure tells nothing,
	 * at this refresh or the next ones.
	 */
	const readApplicationPrivateCalls = latestPrivateCalls((projectName) =>
		frontendPrivateCalls(
			frontendBuilderCandidates(
				projectName,
				parseSelection(selectedId).projectName === projectName ? selectedId : projectName
			),
			(id) => getStudioContextMenu(id, { silentError: () => true })
		)
	);

	/**
	 * Prefer the builder encoded in the current source selection. The two
	 * conventional fallbacks keep old Flow projects and tests discoverable
	 * when only the project root is selected.
	 * @param {string} projectName
	 * @param {string} selection
	 */
	function frontendBuilderCandidates(projectName, selection) {
		const candidates = [];
		const segments = String(selection ?? '').split('.');
		const frontendsIndex = segments.indexOf('frontends');
		if (frontendsIndex >= 0 && segments[frontendsIndex + 1]) {
			candidates.push(segments.slice(0, frontendsIndex + 2).join('.'));
		}
		for (const candidate of [
			`${projectName}.FlowEngine.frontends.builder_svelte`,
			`${projectName}.Engine.frontends.svelte`
		]) {
			if (!candidates.includes(candidate)) {
				candidates.push(candidate);
			}
		}
		return candidates;
	}

	/**
	 * Gateway tickets belong to the Convertigo origin serving Studio. A backend
	 * action can only know its loopback origin, so keep the capability path while
	 * rebasing it onto the browser-visible origin.
	 * @param {unknown} value
	 */
	function studioPreviewUrl(value) {
		const candidate = String(value ?? '');
		if (!candidate || typeof window === 'undefined') {
			return candidate;
		}
		try {
			const url = new URL(candidate, window.location.href);
			if (url.pathname.includes('/gw/')) {
				return new URL(`${url.pathname}${url.search}${url.hash}`, window.location.origin).href;
			}
		} catch {
			// Keep non-URL action values unchanged for backward compatibility.
		}
		return candidate;
	}

	/**
	 * @param {string} id
	 */
	async function refreshStudioProject(id) {
		const projectName = parseSelection(id).projectName || selectedProjectName;
		if (!projectName) {
			return;
		}
		await TestPlatform(projectName).refresh();
	}

	/**
	 * A restored project has new objects; the tree reconciles its selection with
	 * the surviving ancestors instead of keeping a QName that no longer exists.
	 * @param {string} projectName
	 */
	async function refreshRestoredProject(projectName) {
		await refreshStudioProject(projectName);
		propertiesRefreshSerial += 1;
		refreshFrontendAuthoringReference();
		historyReload = { projectName, serial: (historyReload?.serial ?? 0) + 1 };
		refreshStudioViews({ tree: false, flow: true });
	}

	/**
	 * @param {string} id
	 * @param {any} [result] what the change answered; source: the source of the object was applied in the code
	 *  editor
	 */
	async function refreshAfterPropertySave(id, result = null) {
		if (!id) {
			return;
		}
		// a property changed changes the comparison of the Git mode
		scheduleTreeDiffRefresh();
		scheduleTreeMergeRefresh();
		if (result?.done) {
			await onStudioMutation(
				{
					...result,
					previousId: result.previousId || id,
					selectedId: result.selectedId || result.id || id,
					target: id,
					source: 'properties',
					payload: { type: 'propertyData', data: { id } }
				},
				selectedId === id
			);
			return;
		}
		await refreshStudioProject(id);
		markProjectDirty(id);
		propertiesRefreshSerial += 1;
		refreshTreeContext(id, 'properties', result?.source ? 'sourceData' : 'propertyData');
		refreshStudioViews({ tree: false, flow: true });
	}

	/**
	 * @param {string} id
	 * @param {string} source
	 * @param {string} [type] what changed: the object itself, or its source, which the tree shows below it
	 */
	function refreshTreeContext(id, source, type = 'propertyData') {
		if (!id) {
			return;
		}
		lastStudioMutation = {
			done: true,
			id,
			selectedId: id,
			target: id,
			source,
			payload: {
				type,
				data: { id }
			}
		};
		studioMutationSerial += 1;
	}

	/**
	 * A file saved in the code editor changes what the tree shows of the project, without any change left to save.
	 * @param {string} id
	 * @param {string} requestableProjectionId
	 */
	function refreshAfterFileSave(id, requestableProjectionId) {
		lastStudioMutation = {
			done: true,
			id,
			target: id,
			source: 'code',
			requestableProjectionId,
			payload: { type: 'fileData', data: { id } }
		};
		studioMutationSerial += 1;
		propertiesRefreshSerial += 1;
	}

	/**
	 * @param {string} id
	 * @param {any[]=} sourceDefinition
	 */
	async function refreshAfterPickerApply(id, sourceDefinition) {
		if (
			pickerTarget?.id === id &&
			sourceDefinition &&
			!String(pickerTarget.editorClass ?? '').startsWith('flow-')
		) {
			pickerTarget = {
				...pickerTarget,
				value: sourceDefinition,
				serial: Date.now()
			};
		}
		selectedId = id;
		await refreshAfterPropertySave(id);
	}

	/**
	 * @param {string} targetId
	 * @param {import('#lib/studio/sourcePickerDnd.js').SourcePickerDragPayload} payload
	 * @param {string=} propertyName
	 */
	async function applySourceDrop(targetId, payload, propertyName = '') {
		if (!targetId || !payload) {
			return;
		}
		selectedId = targetId;
		let response;
		try {
			response = await applySourcePickerDrop(targetId, payload, propertyName);
		} catch (error) {
			sourceChoice = {
				targetId,
				payload,
				candidates: [],
				busy: false,
				error: String(error instanceof Error ? error.message : error)
			};
			return;
		}
		const candidates = checkArray(response?.candidates);
		if (response?.state === 'choice' && candidates.length) {
			sourceChoice = {
				targetId,
				payload,
				candidates,
				busy: false,
				error: ''
			};
			return;
		}
		if (response?.done) {
			sourceChoice = null;
			const sourceDefinition = checkArray(response.sourceDefinition);
			await refreshAfterPickerApply(
				response.id || targetId,
				sourceDefinition.length ? sourceDefinition : sourceDefinitionFromPayload(payload)
			);
			return;
		}
		sourceChoice = {
			targetId,
			payload,
			candidates: [],
			busy: false,
			error: response?.message || 'Unable to apply source on this object'
		};
	}

	/**
	 * @param {SourcePropertyCandidate} candidate
	 */
	async function chooseSourceProperty(candidate) {
		if (!sourceChoice || !candidate?.name) {
			return;
		}
		const choice = sourceChoice;
		sourceChoice = { ...choice, busy: true, error: '' };
		await applySourceDrop(choice.targetId, choice.payload, candidate.name);
	}

	function cancelSourceChoice() {
		sourceChoice = null;
	}

	/**
	 * A project with changes not saved asks before the page leaves, as the Eclipse Studio asks before it
	 * quits: the desktop Studio also asks before its window closes.
	 * @param {BeforeUnloadEvent} event
	 */
	function warnUnsaved(event) {
		if (dirtyProjectNames.size) {
			event.preventDefault();
			event.returnValue = '';
		}
	}

	/**
	 * Ctrl or ⌘ with S saves the selected project wherever the focus is, as the Save of the Eclipse Studio,
	 * instead of the page of the browser; the tree, the code editor and the properties handle it first.
	 * @param {KeyboardEvent} event
	 */
	function handleSaveShortcut(event) {
		if (
			event.defaultPrevented ||
			!(event.metaKey || event.ctrlKey) ||
			event.altKey ||
			String(event.key ?? '').toLowerCase() !== 's'
		) {
			return;
		}
		event.preventDefault();
		// with Shift, all the projects not saved, as the Save All of the Eclipse Studio
		void (event.shiftKey ? saveAllProjects() : saveSelectedProject());
	}

	/**
	 * Saves a project, as the project Save does, with its readme when the preferences ask for it.
	 * @param {string} projectName
	 * @param {string} [id] the selected object of the project
	 * @returns {Promise<boolean>} whether the project was saved: the service shows why it was not
	 */
	async function saveProject(projectName, id = projectName) {
		const result = await saveDboProject(projectName, id, {
			readme: studioPreferences.readmeOnSave
		});
		return !result?.isError && result?.done !== false;
	}

	async function saveSelectedProject() {
		// a property committed as the button takes the focus is applied first
		await settlePropertyApply();
		if (!selectedProjectName || projectActionBusy) {
			return;
		}
		projectActionBusy = 'save';
		try {
			if (!(await saveProject(selectedProjectName, selectedId))) {
				return;
			}
			await addMissingReferences(selectedProjectName);
			await refreshStudioProject(selectedProjectName);
			clearProjectDirty(selectedProjectName);
			refreshStudioViews();
		} finally {
			projectActionBusy = '';
		}
	}

	/**
	 * Saves every modified project, as the "Save all" of the Eclipse Studio.
	 */
	async function saveAllProjects() {
		// a property committed as the button takes the focus is applied first
		await settlePropertyApply();
		if (!dirtyProjectNames.size || projectActionBusy) {
			return;
		}
		projectActionBusy = 'saveAll';
		try {
			for (const projectName of [...dirtyProjectNames]) {
				if (!(await saveProject(projectName))) {
					continue;
				}
				await addMissingReferences(projectName);
				await refreshStudioProject(projectName);
				clearProjectDirty(projectName);
			}
			refreshStudioViews();
		} finally {
			projectActionBusy = '';
		}
	}

	async function reloadSelectedProject() {
		// a property committed as the button takes the focus is applied first: it is an unsaved change
		await settlePropertyApply();
		const projectName = selectedProjectName;
		if (!projectName || projectActionBusy) {
			return;
		}
		// the reload drops the changes that are not saved: asked as a deletion is, only when there are some
		const discard = mustConfirmProjectReload(projectName, dirtyProjectNames);
		if (discard && !window.confirm(projectReloadQuestion(projectName))) {
			return;
		}
		projectActionBusy = 'reload';
		try {
			const reloaded = await call('projects.Reload', { projectName, discard });
			await Projects.refresh();
			// History follows the new project instance, so refresh its toolbar state.
			await callProjectHistory(projectName, 'state');
			if (!reloaded?.isError) {
				clearProjectDirty(projectName);
			}
			await refreshRestoredProject(projectName);
		} finally {
			projectActionBusy = '';
		}
	}

	/**
	 * Closes a project, as the Eclipse Studio does: it stays in the tree, without loading, until it is
	 * opened again. Its unsaved changes are saved first.
	 * @param {string} projectName
	 * @param {boolean} closed false to open the project again
	 */
	async function setProjectClosed(projectName, closed) {
		if (!projectName || projectActionBusy) {
			return;
		}
		if (closed && dirtyProjectNames.has(projectName)) {
			if (
				!window.confirm(
					`The project "${projectName}" has unsaved changes.\n\nSave them and close the project?`
				)
			) {
				return;
			}
		}
		projectActionBusy = closed ? 'close' : 'open';
		try {
			if (closed && dirtyProjectNames.has(projectName)) {
				// a project whose changes are not saved stays open
				if (!(await saveProject(projectName))) {
					return;
				}
				clearProjectDirty(projectName);
			}
			const result = await setProjectsClosed([projectName], closed);
			// the service already shows its error
			if (!result.done && !result.error) {
				toaster.error({
					description: `The project ${projectName} cannot be ${closed ? 'closed' : 'opened'}.`
				});
			}
			await Projects.refresh();
			refreshStudioViews();
		} finally {
			projectActionBusy = '';
		}
	}

	/**
	 * @param {{ tree?: boolean, flow?: boolean }} [options]
	 */
	function refreshStudioViews(options = {}) {
		const { tree = true, flow = true } = options;
		if (tree) {
			treeRefreshSerial += 1;
		}
		if (flow) {
			flowRefreshSerial += 1;
		}
	}

	/**
	 * @param {string} id
	 * @param {{ snapshot?: boolean }} [options] snapshot false for the state an undo or a redo restored
	 */
	function markProjectDirty(id, { snapshot = true } = {}) {
		const projectName = parseSelection(id).projectName || selectedProjectName;
		if (!projectName) {
			return;
		}
		if (snapshot) {
			scheduleProjectSnapshot(projectName);
		}
		if (dirtyProjectNames.has(projectName)) {
			return;
		}
		dirtyProjectNames = new SvelteSet([...dirtyProjectNames, projectName]);
	}

	/**
	 * The engine keeps the state of the project after a change, which an undo comes back to; changes
	 * made together, as the properties applied one after the other, make a single state.
	 * @param {string} projectName
	 */
	function scheduleProjectSnapshot(projectName) {
		clearTimeout(projectSnapshotTimers.get(projectName));
		projectSnapshotTimers.set(
			projectName,
			setTimeout(() => {
				projectSnapshotTimers.delete(projectName);
				void callProjectHistory(projectName, 'snapshot');
			}, 300)
		);
	}

	/**
	 * @param {string} projectName
	 * @param {'baseline' | 'snapshot' | 'undo' | 'redo' | 'state'} action
	 */
	async function callProjectHistory(projectName, action) {
		const result = await call(
			'studio.project.History',
			{ project: projectName, action },
			{ silentError: () => action !== 'undo' && action !== 'redo' }
		);
		if (result && !result.isError && 'canUndo' in result) {
			projectHistories = {
				...projectHistories,
				[projectName]: { canUndo: Boolean(result.canUndo), canRedo: Boolean(result.canRedo) }
			};
		}
		return result;
	}

	/**
	 * Comes back to the previous state of the selected project, or to the one an undo left with redo: the
	 * engine loads the project again in this state, which is saved as any change.
	 * @param {'undo' | 'redo'} action
	 */
	async function undoProjectChange(action) {
		const projectName = selectedProjectName;
		if (!projectName || projectHistoryBusy || projectActionBusy) {
			return;
		}
		projectHistoryBusy = true;
		try {
			// the last change first makes its state, which an undo leaves
			const pending = projectSnapshotTimers.get(projectName);
			if (pending) {
				clearTimeout(pending);
				projectSnapshotTimers.delete(projectName);
			}
			const result = await callProjectHistory(projectName, action);
			if (!result?.done) {
				return;
			}
			markProjectDirty(projectName, { snapshot: false });
			await refreshRestoredProject(projectName);
		} finally {
			projectHistoryBusy = false;
		}
	}

	/**
	 * ⌘Z or Ctrl+Z undoes the last change of the selected project, ⇧⌘Z, Ctrl+Shift+Z or Ctrl+Y redoes it,
	 * as in the Eclipse Studio; a field or an editor keeps them for its own text.
	 * @param {KeyboardEvent} event
	 */
	function handleUndoShortcut(event) {
		if (event.defaultPrevented || !(event.metaKey || event.ctrlKey) || event.altKey) {
			return;
		}
		const key = String(event.key ?? '').toLowerCase();
		const redo =
			(key === 'z' && event.shiftKey) || (key === 'y' && event.ctrlKey && !event.metaKey);
		if (!redo && !(key === 'z' && !event.shiftKey)) {
			return;
		}
		const target = /** @type {HTMLElement | null} */ (
			event.target instanceof HTMLElement ? event.target : null
		);
		if (
			target?.closest(
				'input, textarea, select, [contenteditable]:not([contenteditable="false"]), .monaco-editor'
			)
		) {
			return;
		}
		event.preventDefault();
		void undoProjectChange(redo ? 'redo' : 'undo');
	}

	/**
	 * @param {string} projectName
	 */
	function clearProjectDirty(projectName) {
		if (!projectName || !dirtyProjectNames.has(projectName)) {
			return;
		}
		const nextDirtyProjects = new SvelteSet(dirtyProjectNames);
		nextDirtyProjects.delete(projectName);
		dirtyProjectNames = nextDirtyProjects;
	}

	/**
	 * @param {string} id
	 */
	function selectObject(id) {
		if (id) {
			selectedId = id;
		}
	}

	/**
	 * A line of a file or of the code of an object, which a search, the references or a failed run name
	 * @param {string} id
	 * @param {number} line
	 */
	function openFileLine(id, line) {
		selectedId = id;
		editorTarget = { id, sourceDocument: true, serial: Date.now(), line };
		if (profile === 'frontend') {
			setFrontendResult('code');
		} else {
			setWorkPanel('code');
		}
	}

	/**
	 * @param {string} nextProfile
	 */
	function setProfile(nextProfile) {
		profile = storedChoice(nextProfile, PROFILE_IDS, profile);
		// the views take the layout of the profile at once, before a view of it is shown
		dock?.setProfile(profile);
		persistStudioLayoutPreferences();
	}

	/**
	 * Hides a side of the Studio, or shows it again with the view it showed last.
	 * @param {'tree' | 'tools'} panel
	 */
	function toggleCollapsedPanel(panel) {
		const ids = panel === 'tree' ? DOCK_LEFT_VIEWS : showVibe ? ['assistant'] : SIDE_PANEL_IDS;
		const shown = ids.find((id) => dockVisible[id]);
		if (shown) {
			dock?.hide(shown);
		} else {
			dock?.show(panel === 'tree' ? leftView : showVibe ? 'assistant' : activeSidePanel);
		}
	}

	/**
	 * @param {boolean} open
	 */
	function setLogsPanelOpen(open) {
		const shown = DOCK_BOTTOM_VIEWS.find((id) => dockVisible[id]);
		if (open) {
			dock?.show(shown ?? bottomView);
		} else if (shown) {
			dock?.hide(shown);
		}
	}

	/**
	 * @param {WorkPanel} panel
	 */
	function setWorkPanel(panel) {
		dock?.show(panel);
	}

	/**
	 * @param {string} panel
	 */
	function setSidePanel(panel) {
		dock?.show(panel);
	}

	/**
	 * @param {string} id
	 * @returns {boolean} whether the tree id is a database object, not a project or a folder
	 */
	function isTreeObjectId(id) {
		return Boolean(id?.includes('.')) && !id.includes('/') && !isTreeFolderId(id);
	}

	/**
	 * @param {string} id
	 * @returns {boolean}
	 */
	function isTreeFolderId(id) {
		// a folder is `owner:type`, whereas an object is `owner.type:name`
		const folder = id?.match(/^(.*):[a-z]{2,4}$/);
		return Boolean(folder && !/\.[a-z]{2,4}$/.test(folder[1]));
	}

	/**
	 * @param {string} nodeId
	 * @returns {boolean}
	 */
	function canPasteInto(nodeId) {
		// the files of a project take no object
		return (
			Boolean(nodeId) && !nodeId.includes('/') && (hasStudioClipboard() || canReadSystemClipboard())
		);
	}

	/**
	 * Runs an action of the tree on one of its objects, from its menu or its shortcuts, as the tree of
	 * Eclipse does.
	 *
	 * @param {string} action
	 * @param {string} nodeId
	 * @param {{ text?: string }} [options] the text of the system clipboard, when a paste event gives it
	 */
	async function runTreeAction(action, nodeId, options = {}) {
		if (/^[^/]+\/\/./.test(nodeId) && (action === 'object.rename' || action === 'object.delete')) {
			// F2 and Del on a file of the project
			action = action === 'object.rename' ? 'file.rename' : 'file.delete';
		}
		const projectName = parseSelection(nodeId).projectName;
		// the objects selected together, as in the tree of Eclipse
		const selection = treeSelectionOf(nodeId).filter(isTreeObjectId);
		if (action === 'edit.copy' || action === 'edit.cut') {
			if (selection.length) {
				await putInStudioClipboard(action === 'edit.cut' ? 'cut' : 'copy', selection);
			}
		} else if (action === 'object.delete' && selection.length > 1) {
			await deleteTreeObjects(selection);
		} else if ((action === 'state.enable' || action === 'state.disable') && selection.length > 1) {
			for (const id of selection) {
				await setTreeObjectEnabled(id, action === 'state.enable');
			}
		} else if (action === 'object.references') {
			// what uses the object and what it requires, in the view at the bottom
			selectedId = nodeId;
			dock?.show('references');
		} else if (action === 'edit.paste') {
			await pasteIntoTree(nodeId, options.text);
		} else if (action === 'object.rename') {
			if (isTreeObjectId(nodeId)) {
				selectedId = nodeId;
				renameTargetId = nodeId;
			} else if (!/[.:/]/.test(nodeId)) {
				await renameProject(nodeId);
			}
		} else if (action === 'project.rename') {
			await renameProject(projectName);
		} else if (action === 'object.delete') {
			if (isTreeObjectId(nodeId)) {
				await deleteTreeObject(nodeId);
			} else if (!/[./]/.test(nodeId) && !isTreeFolderId(nodeId)) {
				await deleteProject(projectName);
			}
		} else if (action === 'state.enable' || action === 'state.disable') {
			await setTreeObjectEnabled(nodeId, action === 'state.enable');
		} else if (action === 'project.save') {
			await saveSelectedProject();
		} else if (action === 'project.reload') {
			await reloadSelectedProject();
		} else if (action === 'project.convertYaml') {
			await settlePropertyApply();
			if (!projectName || projectActionBusy) return;
			projectActionBusy = 'convertYaml';
			try {
				if (await convertProjectYaml(projectName, (message) => window.confirm(message))) {
					clearProjectDirty(projectName);
					await refreshStudioProject(projectName);
					propertiesRefreshSerial += 1;
					refreshStudioViews();
				}
			} finally {
				projectActionBusy = '';
			}
		} else if (action === 'project.close' || action === 'project.open') {
			await setProjectClosed(projectName, action === 'project.close');
		} else if (action === 'dialog.variables') {
			variablesTargetId = nodeId;
		} else if (action === 'dialog.translations') {
			translationsTargetId = nodeId;
		} else if (action === 'code.class') {
			// the TypeScript class of an NGX component, as the "Edit class" action of the Eclipse Studio
			selectedId = nodeId;
			editorTarget = { id: `${nodeId}#class`, sourceDocument: true, serial: Date.now() };
			if (profile === 'frontend') {
				setFrontendResult('code');
			} else {
				setWorkPanel('code');
			}
		} else if (action.startsWith('code.document:')) {
			// the code of an NGX component, as the Eclipse Studio opens it on a double-click
			selectedId = nodeId;
			editorTarget = {
				id: `${nodeId}#${action.slice('code.document:'.length)}`,
				sourceDocument: true,
				serial: Date.now()
			};
			if (profile === 'frontend') {
				setFrontendResult('code');
			} else {
				setWorkPanel('code');
			}
		} else if (action.startsWith('picker.')) {
			// the picker of a property, as the "Show source in Picker" action of the Eclipse Studio
			selectedId = nodeId;
			pickerRequest = { id: nodeId, propertyName: action.slice(7), serial: Date.now() };
			setSidePanel('properties');
		} else if (action === 'code.handlers') {
			// the JavaScript handlers of a transaction, as the "Edit handlers" action of the Eclipse Studio
			openPropertyEditor({ id: nodeId, propertyName: 'handlers', displayName: 'Handlers' });
		} else if (action === 'palette.open') {
			// the objects the selected one takes, as the New submenu of the tree of the Eclipse Studio
			selectedId = nodeId;
			setSidePanel('palette');
			// a palette already open says it is the answer; the menu gives the focus back as it closes
			setTimeout(() => document.getElementById('studio-palette-search')?.focus(), 150);
		} else if (action === 'tree.refresh') {
			// F5 refreshes the tree, as in the Eclipse Studio
			await Projects.refresh();
			refreshStudioViews();
		} else if (action === 'execution.default') {
			// Ctrl+F5 runs the transaction of the selected connector, else of the default or the only connector
			// of the project: its default transaction, else its only transaction
			const transactionId = await defaultTransactionId(projectName, nodeId);
			if (!transactionId) {
				toaster.info({ description: 'No default or single transaction to run.' });
			} else {
				selectedId = transactionId;
				if (profile === 'frontend') {
					setProfile('backend');
				}
				setWorkPanel('execution');
				executionRunTestcase = '*';
			}
		} else if (action === 'panel.execution') {
			// the execution of a sequence or a connector, as a double-click in the tree of the Eclipse Studio
			selectedId = nodeId;
			if (profile === 'frontend') {
				setProfile('backend');
			}
			setWorkPanel('execution');
		} else if (action === 'panel.code') {
			selectedId = nodeId;
			if (profile === 'frontend') {
				setFrontendResult('code');
			} else {
				setWorkPanel('code');
			}
		} else if (action.startsWith('code.property:')) {
			// a property edited as code, as the SQL query of a transaction or the script of a step
			openPropertyEditor({ id: nodeId, propertyName: action.slice('code.property:'.length) });
		} else if (action === 'frontend.show') {
			// an NGX component in the preview of its application, as the application editor of the Eclipse Studio
			selectedId = nodeId;
			showApplication(projectName);
			setProfile('frontend');
			setFrontendResult('frontend');
			// its application is served, as the Eclipse Studio opens its editor, or the one served shows
			builderServeRequest = { at: Date.now() };
		} else if (action === 'frontend.execute' || action === 'frontend.execute:update') {
			executeFrontend(projectName, action.endsWith(':update') ? 'update' : '');
		} else if (action.startsWith('code.file:')) {
			// a file of a project, as the stylesheet of a sheet, opens in the code editor
			selectedId = action.slice('code.file:'.length);
		} else if (action === 'execution.run') {
			// the requestable runs with its variables, as F5 in the tree of the Eclipse Studio
			selectedId = nodeId;
			setWorkPanel('execution');
			executionRunTestcase = '*';
		} else if (action === 'execution.testcase') {
			// the requestable of the test case runs with its variables
			selectedId = nodeId;
			setWorkPanel('execution');
			executionRunTestcase = nodeId.replace(/^.*[.:]tc:/, '');
		} else if (action === 'dialog.handlers') {
			handlersTargetId = nodeId;
		} else if (action === 'dialog.jsonPicker') {
			jsonPickerTargetId = nodeId;
		} else if (action === 'dialog.copybook') {
			copybookTargetId = nodeId;
		} else if (action === 'dialog.sqlDesign') {
			sqlDesignTargetId = nodeId;
		} else if (action === 'dialog.sapDesign') {
			sapDesignTargetId = nodeId;
		} else if (action.startsWith('dialog.couchView:')) {
			couchViewRequest = { id: nodeId, reduce: action === 'dialog.couchView:reduce' };
		} else if (action === 'dialog.sharedComponent') {
			sharedComponentTargetId = nodeId;
		} else if (action === 'dialog.stepsFromXml' || action === 'dialog.stepsFromXsd') {
			stepsFromXmlMode = action === 'dialog.stepsFromXsd' ? 'xsd' : 'xml';
			stepsFromXmlTargetId = nodeId;
		} else if (action === 'project.importWs') {
			wsImportProjectName = projectName;
		} else if (action === 'project.deploy') {
			archiveRequest = { projectName, mode: 'deploy' };
		} else if (action === 'project.export') {
			archiveRequest = { projectName, mode: 'export' };
		} else if (action === 'project.dashboard') {
			window.open(resolve(`/dashboard/${encodeURIComponent(projectName)}/`), '_blank');
		} else if (action === 'project.swagger') {
			// the REST API of the project in the Swagger console of the engine, as the Eclipse Studio opens it
			const openapi = new URL(
				getUrl(`openapi?YAML&__project=${encodeURIComponent(projectName)}`),
				location.href
			);
			window.open(
				getUrl(`swagger/dist/index.html?url=${encodeURIComponent(openapi.href)}`),
				'_blank'
			);
		} else if (action === 'project.builtApp') {
			window.open(
				getUrl(`projects/${encodeURIComponent(projectName)}/DisplayObjects/mobile/`),
				'_blank'
			);
		} else if (action === 'project.checkReferences') {
			// the projects the projects reference and are missing load, as the "Check remote
			// dependencies" of the Eclipse Studio
			const result = await call('projects.CheckDependencies');
			const loaded = String(result?.admin?.result?.loaded) === 'true';
			await Projects.refresh();
			if (loaded) {
				refreshStudioViews();
				toaster.success({ description: 'The missing referenced projects are loaded.' });
			} else if (result?.admin?.result) {
				toaster.info({ description: 'No referenced project is missing.' });
			}
		} else if (action === 'project.addFile') {
			addFileProjectName = projectName;
		} else if (action === 'project.statistics') {
			statisticsProjectName = projectName;
		} else if (action === 'project.readme') {
			await generateReadme(projectName);
		} else if (action === 'project.symbols') {
			const result = await call('studio.project.DeclareSymbols', { projectName });
			const symbols = checkArray(result?.symbols);
			if (symbols.length) {
				toaster.success({ description: `Global symbols declared: ${symbols.join(', ')}.` });
			} else if (result?.symbols) {
				toaster.info({ description: 'The project uses no undeclared global symbol.' });
			}
		} else if (action === 'project.remoteUrl') {
			await copyRemoteUrl(projectName);
		} else if (action === 'project.convertNgx') {
			await convertToNgx(projectName);
		} else if (action.startsWith('project.ci:')) {
			// the continuous integration files of Convertigo, as the Update CI actions of Eclipse
			if (
				window.confirm(
					`This puts continuous integration files in ${projectName}. The existing files that differ are kept as dated .bak files.`
				)
			) {
				await call('studio.project.ContinuousIntegration', {
					projectName,
					type: action.slice('project.ci:'.length)
				});
				refreshStudioViews();
			}
		} else if (action === 'project.delete') {
			await deleteProject(projectName);
		} else if (action.startsWith('file.')) {
			await manageProjectFile(action.slice('file.'.length), nodeId);
		}
	}

	/**
	 * Creates, uploads, renames or deletes a file of a project from its files tree, as the file tree of
	 * the Eclipse Studio.
	 * @param {string} action newFile, newFolder, upload, rename or delete
	 * @param {string} nodeId the file or the folder, as the tree names it
	 */
	async function manageProjectFile(action, nodeId) {
		const name = nodeId.replace(/^.*\//, '');
		// the folder holding the file, the root of the files keeps its trailing slash
		const parentId = nodeId.replace(/\/[^/]+$/, '');
		let folderId = nodeId;
		/** @type {any} */
		let result;
		if (action === 'newFile' || action === 'newFolder') {
			const newName = await studioPrompt(
				action === 'newFile' ? 'Name of the new file' : 'Name of the new folder'
			);
			if (!newName?.trim()) {
				return;
			}
			result = await call('studio.source.Files', { action, id: nodeId, name: newName.trim() });
		} else if (action === 'upload') {
			const files = await pickFiles();
			if (!files.length) {
				return;
			}
			const data = new FormData();
			data.append('action', 'upload');
			data.append('id', nodeId);
			// a key for each file, the call takes the files out of the parameters by key
			files.forEach((file, index) => data.append(`file${index}`, file, file.name));
			result = await call('studio.source.Files', data);
		} else if (action === 'rename') {
			const newName = await studioPrompt(`Rename ${name}`, name);
			if (!newName?.trim() || newName.trim() === name) {
				return;
			}
			folderId = parentId;
			result = await call('studio.source.Files', { action, id: nodeId, name: newName.trim() });
		} else if (action === 'delete') {
			if (!window.confirm(`Delete "${name}"?\n\nThis action cannot be undone.`)) {
				return;
			}
			folderId = parentId;
			result = await call('studio.source.Files', { action, id: nodeId });
		}
		if (!result?.done) {
			return;
		}
		refreshTreeContext(folderId, 'contextAction');
		refreshStudioViews();
		selectedId = result.id ?? parentId;
	}

	/**
	 * @returns {Promise<File[]>} the files the user picks, none when they cancel
	 */
	function pickFiles() {
		return new Promise((resolve) => {
			const input = document.createElement('input');
			input.type = 'file';
			input.multiple = true;
			input.addEventListener('change', () => resolve([...(input.files ?? [])]), { once: true });
			input.addEventListener('cancel', () => resolve([]), { once: true });
			input.click();
		});
	}

	/**
	 * Converts the mobile application of a project to NGX, or upgrades its NGX application, in place or in
	 * a copy, as the Convert Mobile Application Ngx action of the Eclipse Studio.
	 * @param {string} projectName
	 */
	async function convertToNgx(projectName) {
		if (dirtyProjectNames.has(projectName)) {
			toaster.warning({ description: `Save ${projectName} before converting it.` });
			return;
		}
		const targetName = (
			await studioPrompt(
				`${projectName} will use the new version of the Mobile Builder. Enter the name of a converted copy, or keep ${projectName} to convert the project itself.`,
				projectName
			)
		)?.trim();
		if (!targetName) {
			return;
		}
		if (
			targetName === projectName &&
			!window.confirm(
				`${projectName} is about to change and the operation cannot be undone. Make a backup of it first. Convert it now?`
			)
		) {
			return;
		}
		const result = await call('studio.project.ConvertToNgx', { projectName, targetName });
		if (result?.done) {
			await Projects.refresh();
			await refreshStudioProject(targetName);
			refreshStudioViews();
			selectedId = targetName;
		}
	}

	/**
	 * Generates the readme.md file of a project, replacing an existing one after a confirmation.
	 * @param {string} projectName
	 */
	async function generateReadme(projectName) {
		let result = await call('studio.project.Readme', { projectName });
		if (result?.exists) {
			if (!window.confirm(`The project ${projectName} already has a readme.md file. Replace it?`)) {
				return;
			}
			result = await call('studio.project.Readme', { projectName, overwrite: 'true' });
		}
		if (result?.done) {
			toaster.success({ description: `${result.file} is generated.` });
			await refreshStudioProject(projectName);
			refreshTreeContext(projectName, 'contextAction');
		} else if (result && 'done' in result) {
			toaster.error({ description: `The readme.md of ${projectName} is not generated.` });
		}
	}

	/**
	 * Copies the remote URL of a project in a Git repository, the one another Studio imports it from.
	 * @param {string} projectName
	 */
	async function copyRemoteUrl(projectName) {
		const result = await call('studio.project.RemoteUrl', { projectName });
		if (!result || !('url' in result)) {
			return;
		}
		if (!result.url) {
			toaster.info({ description: `The project ${projectName} is not in a Git repository.` });
			return;
		}
		try {
			await copyText(result.url);
			toaster.success({ description: `Copied ${result.url}` });
		} catch {
			toaster.error({ description: `The remote URL cannot be copied: ${result.url}` });
		}
	}

	/**
	 * Pastes the Studio clipboard into an object of the tree, or into the object holding a folder.
	 * @param {string} nodeId
	 * @param {string} [text] the text of the system clipboard, when a paste event gives it
	 */
	async function pasteIntoTree(nodeId, text) {
		const target = isTreeFolderId(nodeId) ? nodeId.replace(/:[a-z]{2,4}$/, '') : nodeId;
		if (!target || target.includes('/')) {
			return;
		}
		const content = await studioClipboardContent(text);
		if (!content.kind || !content.xml) {
			toaster.info({ description: 'The clipboard holds no object of a Convertigo Studio.' });
			return;
		}
		// an object pasted on itself goes next to it, or inside when the user chooses so, as the Eclipse
		// Studio asks; another one goes inside the target, or next to it when the target cannot hold it.
		// A step of a Flow always goes after the target step, without a question, as does an object that
		// never holds one of its own kind: a connector, a sequence, a transaction, a variable…
		/** @type {'sibling' | 'auto'} */
		let position = 'auto';
		if (
			content.kind === 'copy' &&
			content.ids.length === 1 &&
			content.ids[0] === target &&
			!/\.(?:cn|pg|rf|sq|tc|tr|vr)[:~][^.:~]*$/.test(target) &&
			!content.xml.includes('<flow-virtual-clipboard>')
		) {
			position = window.confirm(
				`Paste ${target.split(/[.:]/).pop()} as a sibling?\n\nCancel pastes it as a child, when it can hold one.`
			)
				? 'sibling'
				: 'auto';
		}
		let handled = false;
		onStudioMutationBusyChange(true);
		try {
			const result = await pasteStudioClipboard(target, position, content);
			if (!result.ids.length) {
				// the service already shows its error
				if (!result.error) {
					toaster.error({
						description: 'The clipboard cannot be pasted inside the selected object.'
					});
				}
				return;
			}
			handled = true;
			const sourceId = result.sourceIds[0] ?? '';
			// the object that received the pasted ones, the target or its parent
			const receiver = result.target || target;
			// the service gives the id the object took, renamed when its name is taken
			const pastedId =
				result.ids[0] ||
				inferMovedObjectId({
					payload: { type: 'treeData', data: { id: sourceId } },
					target: receiver,
					position: 'inside'
				});
			await onStudioMutation({
				done: true,
				id: pastedId,
				selectedId: pastedId,
				target: receiver,
				parentId: receiver,
				previousParentId: result.kind === 'cut' ? parentObjectId(sourceId) : undefined,
				position: 'inside',
				source: 'studio',
				payload: { type: 'treeData', data: { id: sourceId } }
			});
		} finally {
			onStudioMutationBusyChange(false, handled);
		}
	}

	/**
	 * Deletes the objects selected together, after one confirmation, as the tree of Eclipse does.
	 * @param {string[]} ids
	 */
	async function deleteTreeObjects(ids) {
		if (!window.confirm(`Delete these ${ids.length} objects?`)) {
			return;
		}
		clearTreeSelection();
		// the children of a deleted object go with it
		const roots = ids.filter(
			(id) => !ids.some((other) => other !== id && id.startsWith(`${other}.`))
		);
		for (const id of roots) {
			const result = await removeDbo(id);
			if (result?.done) {
				const parentId = parentObjectId(id);
				await onStudioMutation({
					done: true,
					id: parentId,
					selectedId: parentId,
					target: id,
					position: 'inside',
					source: 'studio',
					payload: { type: 'deleteData', data: { id } }
				});
			}
		}
	}

	/**
	 * @param {string} id
	 */
	async function deleteTreeObject(id) {
		const selected = selectedTrail.at(-1);
		// as the tree shows it: a step by what it does, not by its name in the ids
		const name =
			selected && areEquivalentDboObjectIds(selected.id, id)
				? selected.label
				: id.slice(Math.max(id.lastIndexOf('.'), id.lastIndexOf(':')) + 1);
		if (!window.confirm(`Delete "${name}"?`)) {
			return;
		}
		const result = await removeDbo(id);
		if (!result?.done) {
			return;
		}
		const parentId = parentObjectId(id);
		await onStudioMutation({
			done: true,
			id: parentId,
			selectedId: parentId,
			target: id,
			position: 'inside',
			source: 'studio',
			payload: { type: 'deleteData', data: { id } }
		});
	}

	/**
	 * @param {string} id
	 * @param {boolean} enabled
	 */
	async function setTreeObjectEnabled(id, enabled) {
		const result = await call('studio.properties.Set', {
			id,
			prop: JSON.stringify({ name: 'isEnabled', value: String(enabled) })
		});
		if (result?.done) {
			await onStudioMutation({
				done: true,
				id,
				selectedId: id,
				target: id,
				position: 'inside',
				source: 'studio',
				payload: { type: 'propertyData', data: { id } }
			});
		}
	}

	/**
	 * Asks how to delete a project: its folder on disk is kept unless the user checks its deletion.
	 * @param {string} projectName
	 */
	function deleteProject(projectName) {
		deleteProjectName = projectName ?? '';
	}

	/**
	 * @param {string} projectName
	 * @param {string} removed deleted, unlinked or closed
	 */
	async function projectRemoved(projectName, removed) {
		deleteProjectName = '';
		clearProjectDirty(projectName);
		selectedId = '';
		toaster.success({
			description:
				removed === 'deleted'
					? `The project ${projectName} and its folder are deleted.`
					: removed === 'closed'
						? `The project ${projectName} is closed; its folder stays in the workspace.`
						: `The project ${projectName} left the Studio; its folder stays on disk.`
		});
		await refreshClosedProjects();
		await Projects.refresh();
		refreshStudioViews();
	}

	/**
	 * Shows the application served by the development build in the frontend preview.
	 * @param {string} url
	 */
	function showDevelopmentBuild(url) {
		if (applicationProjectName) {
			frontendPreview = {
				projectName: applicationProjectName,
				url: studioPreviewUrl(url),
				mode: 'development'
			};
			dismissFrontendLaunchFailure(applicationProjectName);
		}
	}

	/**
	 * Shows the application a local build just wrote in the DisplayObjects/mobile folder of its project.
	 */
	function showLocalBuild() {
		if (!applicationProjectName) {
			return;
		}
		if (frontendPreviewMode === 'production') {
			// the same page shows the new build once reloaded; the development server, served, stays shown
			frontendPreviewSerial += 1;
		}
		dismissFrontendLaunchFailure(applicationProjectName);
	}

	/**
	 * Shows the application of a project in the preview and the Build view, which stay on it while other
	 * projects are selected.
	 * @param {string} projectName
	 */
	function showApplication(projectName) {
		if (projectName) {
			applicationProject = projectName;
		}
	}

	/**
	 * Shows the transaction whose variables the variables dialog changed.
	 * @param {string} id
	 */
	async function showChangedVariables(id) {
		variablesTargetId = '';
		await refreshStudioProject(id);
		refreshTreeContext(id, 'contextAction');
		refreshStudioViews();
		markProjectDirty(id);
	}

	/**
	 * Shows the connector of a web service imported into a project.
	 * @param {string} id
	 */
	async function showImportedWebService(id) {
		const projectName = wsImportProjectName;
		wsImportProjectName = '';
		await refreshStudioProject(projectName);
		refreshStudioViews();
		markProjectDirty(projectName);
		if (id) {
			selectedId = id;
		}
	}

	/**
	 * Shows a project created or imported by the new project dialog.
	 * @param {string} projectName
	 */
	async function showNewProject(projectName) {
		newProjectOpen = false;
		await ensureGitRepository(projectName);
		await Projects.refresh();
		selectedId = projectName;
		refreshStudioViews();
		await offerUndefinedSymbols(projectName);
	}

	/**
	 * Offers to declare the global symbols a project just imported or created uses and the engine does not know,
	 * as the Eclipse Studio asks at the opening of such a project: they are declared with an empty value.
	 * @param {string} projectName
	 */
	async function offerUndefinedSymbols(projectName) {
		const symbols = await Projects.undefinedSymbols(projectName);
		const names = symbols.map((symbol) => String(symbol?.name ?? symbol)).filter(Boolean);
		if (
			!names.length ||
			!window.confirm(
				`The project ${projectName} uses global symbols that are not defined: ${names.join(', ')}. Declare them, with an empty value?`
			)
		) {
			return;
		}
		const result = await call('studio.project.DeclareSymbols', {
			projectName,
			symbols: JSON.stringify(names)
		});
		const declared = checkArray(result?.symbols);
		if (declared.length) {
			toaster.success({ description: `Global symbols declared: ${declared.join(', ')}.` });
			refreshStudioViews();
		}
	}

	/**
	 * Adds the references of the projects a project uses without referencing them, as the Eclipse Studio
	 * proposes it after a save; the answer is kept in the Studio preferences.
	 * @param {string} projectName
	 */
	async function addMissingReferences(projectName) {
		const result = await call('studio.project.MissingReferences', { projectName });
		const missing = Array.isArray(result?.references) ? result.references.map(String) : [];
		await loadMissingProjects(
			projectName,
			Array.isArray(result?.projects) ? result.projects.map(String) : []
		);
		if (!missing.length) {
			return;
		}
		let mode = studioPreferences.projectReferences;
		if (mode === 'ask') {
			mode = window.confirm(
				`The project ${projectName} uses the project${missing.length > 1 ? 's' : ''} ${missing.join(', ')} without referencing ${missing.length > 1 ? 'them' : 'it'}. Add the missing references now and after the next saves? The answer is kept in the Studio preferences.`
			)
				? 'always'
				: 'never';
			saveStudioPreferences({ projectReferences: mode });
		}
		if (mode !== 'always') {
			toaster.warning({
				description: `The project ${projectName} misses references to ${missing.join(', ')}.`
			});
			return;
		}
		const added = await call('studio.project.MissingReferences', { projectName, add: 'true' });
		if (Array.isArray(added?.added) && added.added.length) {
			markProjectDirty(projectName);
			await refreshStudioProject(projectName);
			refreshStudioViews();
			toaster.info({
				description: `References added to ${added.added.join(', ')}: save ${projectName} to keep them.`
			});
		}
	}

	/**
	 * Loads the projects a project references and the Studio has not loaded, as the Eclipse Studio does after a
	 * save: the closed ones are opened, the others imported from the URL of their reference.
	 * @param {string} projectName
	 * @param {string[]} projects
	 */
	async function loadMissingProjects(projectName, projects) {
		if (!projects.length) {
			return;
		}
		const closed = projects.filter((name) => isProjectClosed(name));
		if (closed.length) {
			await setProjectsClosed(closed, false);
		}
		const result = await call('projects.CheckDependencies');
		await Projects.refresh();
		if (closed.length || String(result?.admin?.result?.loaded) === 'true') {
			refreshStudioViews();
			toaster.success({
				description: `The projects ${projectName} references are loaded: ${projects.join(', ')}.`
			});
		}
	}

	/**
	 * Gives a new project a Git repository with an initial commit, as the Eclipse Studio does unless its
	 * preferences tell otherwise; a project already in a repository keeps it.
	 * @param {string} projectName
	 */
	async function ensureGitRepository(projectName) {
		if (studioPreferences.gitRepositoryForNewProjects && projectName) {
			await call('studio.git.SourceControl', { projectName, action: 'init' });
		}
	}

	/**
	 * Asks where to update the references of a renamed object, as Eclipse does, or shows what names it.
	 * @param {RenameRequest} request
	 * @returns {Promise<string | null>} UPDATE_ALL, UPDATE_LOCAL, UPDATE_NONE, or null to cancel
	 */
	function chooseRenameUpdate(request) {
		if (request.id === addedObjectId) {
			return Promise.resolve('UPDATE_NONE');
		}
		return new Promise((resolve) => {
			renameChoice = { request, resolve };
		});
	}

	/**
	 * @param {string | null} update
	 */
	function answerRenameChoice(update) {
		renameChoice?.resolve(update);
		renameChoice = null;
	}

	/** The lines being written are not cancelled. */
	function closeAdditions() {
		if (!additionsBusy) {
			additionsChoice = null;
		}
	}

	/**
	 * Asks again the lines to add, beside another field, or writes the chosen ones. The list stays when they are refused.
	 * @param {{ like: string, changes?: string[] }} payload
	 */
	async function askAdditions(payload) {
		const choice = additionsChoice;
		if (!choice || additionsBusy) {
			return;
		}
		additionsBusy = true;
		try {
			const action = { id: choice.action.id, payload };
			const result = await runStudioContextAction(choice.nodeId, action);
			// the list stays when it is refused; a refusal with an error is already shown by the request
			if (additionsChoice !== choice || result?.error || result?.isError) {
				return;
			}
			if (payload.changes && result?.ok) {
				additionsChoice = null;
				toaster.success({
					description: `'${choice.additions.field}' was added to ${additionsBySource(
						choice.additions.changes.filter(({ id }) => payload.changes?.includes(id))
					)
						.map(({ label }) => label)
						.join(', ')}`
				});
			}
			await onStudioContextAction({ nodeId: choice.nodeId, action, result });
		} finally {
			additionsBusy = false;
		}
	}

	/**
	 * Shows or hides the panel of an item of the activity bar: a side view shows the tools on its tab,
	 * or hides them when its tab is already visible.
	 *
	 * @param {string} id
	 */
	function selectActivity(id) {
		if (id === 'marketplace') {
			marketplaceOpen = !marketplaceOpen;
		} else if (id === 'tutorials') {
			tutorialsOpen = !tutorialsOpen;
		} else if (id === 'about') {
			aboutOpen = !aboutOpen;
		} else if (id === 'preferences') {
			preferencesOpen = !preferencesOpen;
		} else if (id === 'tree' || id === 'search' || id === 'git') {
			// the projects, the search and the source control, as the views of the side bar of Cursor
			dock?.toggle(id === 'tree' ? 'projects' : id);
		} else if (id === 'logs') {
			setLogsPanelOpen(!logsPanelOpen);
		} else if (id === 'layout') {
			dockMenuOpen = !dockMenuOpen;
		} else {
			dock?.toggle(id);
		}
	}

	/**
	 * @param {string} result
	 */
	function setFrontendResult(result) {
		dock?.show(result);
	}
</script>

<svelte:window
	onkeydown={(event) => {
		handleSaveShortcut(event);
		handleUndoShortcut(event);
	}}
	onbeforeunload={warnUnsaved}
/>

<svelte:head>
	<title>Convertigo Studio</title>
</svelte:head>

{#snippet projectActions()}
	<StudioIconButton
		icon="mdi:folder-plus-outline"
		title="New project"
		ariaLabel="New project"
		onclick={() => (newProjectOpen = true)}
	/>
	<StudioIconButton
		icon="mdi:play"
		title={selectedProjectName
			? `Run the application of ${selectedProjectName}`
			: 'Run the application of the selected project'}
		ariaLabel="Run the application"
		disabled={!selectedProjectName}
		onclick={() => void executeSelectedFrontend()}
	/>
	<StudioIconButton
		icon="mdi:undo"
		title={isMacPlatform
			? 'Undo the last change of the project (⌘Z)'
			: 'Undo the last change of the project (Ctrl+Z)'}
		ariaLabel="Undo"
		disabled={!selectedProjectHistory?.canUndo || projectHistoryBusy || Boolean(projectActionBusy)}
		onclick={() => void undoProjectChange('undo')}
	/>
	<StudioIconButton
		icon="mdi:redo"
		title={isMacPlatform
			? 'Redo the change of the project (⇧⌘Z)'
			: 'Redo the change of the project (Ctrl+Y)'}
		ariaLabel="Redo"
		disabled={!selectedProjectHistory?.canRedo || projectHistoryBusy || Boolean(projectActionBusy)}
		onclick={() => void undoProjectChange('redo')}
	/>
	<StudioIconButton
		icon={projectActionBusy === 'save' ? 'mdi:sync' : 'mdi:content-save-edit-outline'}
		dirty={selectedProjectDirty}
		title={selectedProjectDirty ? 'Save project - unsaved changes' : 'Save project'}
		ariaLabel={selectedProjectDirty ? 'Save project - unsaved changes' : 'Save project'}
		disabled={!selectedProjectName || Boolean(projectActionBusy)}
		onclick={saveSelectedProject}
	/>
	<StudioIconButton
		icon={projectActionBusy === 'saveAll' ? 'mdi:sync' : 'mdi:content-save-all-outline'}
		dirty={dirtyProjectNames.size > 1}
		title={dirtyProjectNames.size
			? `Save all - ${dirtyProjectNames.size} modified project${dirtyProjectNames.size > 1 ? 's' : ''}`
			: 'Save all'}
		ariaLabel="Save all"
		disabled={!dirtyProjectNames.size || Boolean(projectActionBusy)}
		onclick={saveAllProjects}
	/>
	<StudioIconButton
		icon="mdi:file-compare"
		active={treeDiff.enabled}
		title={treeDiff.enabled
			? 'Leave the Git mode'
			: 'Git mode: the objects changed since a commit, in the tree'}
		ariaLabel="Git mode"
		onclick={() => setTreeDiffEnabled(!treeDiff.enabled)}
	/>
	<StudioIconButton
		icon="mdi:library-outline"
		active={hideLibs}
		title={hideLibs ? 'Show the libraries' : 'Hide the libraries'}
		ariaLabel={hideLibs ? 'Show the libraries' : 'Hide the libraries'}
		onclick={() => {
			hideLibs = !hideLibs;
			persistStudioLayoutPreferences();
		}}
	/>
	<StudioIconButton
		icon="mdi:folder-hidden"
		active={hideClosed}
		title={hideClosed ? 'Show the closed projects' : 'Hide the closed projects'}
		ariaLabel={hideClosed ? 'Show the closed projects' : 'Hide the closed projects'}
		onclick={() => {
			hideClosed = !hideClosed;
			persistStudioLayoutPreferences();
		}}
	/>
	<StudioIconButton
		icon={projectActionBusy === 'reload' ? 'mdi:sync' : 'mdi:reload'}
		title="Reload project"
		ariaLabel="Reload project"
		disabled={!selectedProjectName || Boolean(projectActionBusy)}
		onclick={reloadSelectedProject}
	/>
{/snippet}

{#snippet logsToolbarTrail()}
	<StudioIconButton
		icon="mdi:chevron-down"
		title="Hide the panel"
		ariaLabel="Hide the panel"
		size="xs"
		onclick={() => setLogsPanelOpen(false)}
	/>
{/snippet}

{#snippet topbar()}
	<StudioTopbar
		{profile}
		{profiles}
		{collapsedPanels}
		toolsLabel={showVibe ? 'assistant' : 'palette and properties'}
		{breadcrumbs}
		{showFlowOverview}
		onSelectBreadcrumb={selectObject}
		onSetProfile={(id) => {
			// the Frontend profile chosen shows the application of the selected project
			if (id === 'frontend') {
				showApplication(selectedProjectName);
			}
			setProfile(id);
		}}
		onTogglePanel={toggleCollapsedPanel}
		onShowFlow={() => setWorkPanel('flow')}
	/>
{/snippet}

{#snippet activity()}
	<StudioActivityBar
		items={activityItems}
		footerItems={activityFooterItems}
		onSelect={selectActivity}
	/>
{/snippet}

{#snippet projectsPane()}
	<StudioTreePanel
		tagChange={treeTagChange}
		dirtyProjects={dirtyProjectNames}
		onProjectsModified={(names) => {
			// the engine still holds the changes made before this page was loaded
			for (const name of names) markProjectDirty(name, { snapshot: false });
		}}
		onTagsChanged={(result) => {
			for (const name of result.dirtyProjects ?? []) markProjectDirty(name, { snapshot: false });
			propertiesTagChange = { ...result, serial: Date.now() };
		}}
		{hideLibs}
		{hideClosed}
		bind:selectedId
		bind:selectedTrail
		bind:renameTargetId
		refreshSerial={treeRefreshSerial}
		refreshMutation={lastStudioMutation}
		refreshMutationSerial={studioMutationSerial}
		reloadProject={historyReload}
		onMutation={onStudioMutation}
		onMutationBusyChange={onStudioMutationBusyChange}
		onContextAction={onStudioContextAction}
		onContextActionStart={onStudioContextActionStart}
		{canShowInFrontend}
		onShowInFrontend={showInFrontend}
		onRevealInPalette={revealInPalette}
		{canRevealBlockDefinition}
		onRevealBlockDefinition={revealBlockDefinition}
		onRevealTarget={revealTarget}
		onOpenSource={openSource}
		onSourceDrop={applySourceDrop}
		onTreeAction={runTreeAction}
		{canPasteInto}
		onChooseRenameUpdate={chooseRenameUpdate}
	/>
{/snippet}

{#snippet searchPane()}
	<StudioSearchPanel
		projectName={selectedProjectName}
		onSelect={selectObject}
		onSelectFile={openFileLine}
	/>
{/snippet}

{#snippet gitPane()}
	<!-- one panel by project: what one shows, types or asks never goes to another one -->
	{#key selectedProjectName}
		<StudioSourceControlPanel
			projectName={selectedProjectName}
			dirty={selectedProjectDirty}
			onMerging={() => {
				// the tree shows the conflicts the operation stopped on
				treeRefreshSerial += 1;
				dock?.show('projects');
			}}
			onPulled={async (name, reloaded = []) => {
				// the engine loaded again the projects whose files the operation changed
				for (const projectName of new Set([name, ...reloaded])) {
					await refreshStudioProject(projectName);
				}
				refreshStudioViews();
			}}
			onShowTree={() => dock?.show('projects')}
			onCompare={(asked) => {
				comparison = { ...asked, serial: Date.now() };
				if (profile === 'frontend') {
					setFrontendResult('code');
				} else {
					setWorkPanel('code');
				}
			}}
		/>
	{/key}
{/snippet}

{#snippet executionPane()}
	<StudioExecutionPanel
		projectName={selectedProjectName}
		requestable={executionTarget?.requestable ?? null}
		requestableKind={executionTarget?.kind ?? ''}
		connectorName={executionTarget?.connectorName ?? ''}
		runTestcase={executionRunTestcase}
		onRunTestcaseTaken={() => (executionRunTestcase = '')}
		onChanged={markProjectDirty}
		onDebugStep={(id) => {
			executionSelectedId = id;
			selectedId = id;
		}}
		onOpenLine={openFileLine}
	/>
{/snippet}

{#snippet agentScreenPane()}
	<StudioAgentScreen active={Boolean(dockVisible.agent)} onAgentPage={showAgentPage} />
{/snippet}

{#snippet frontendPane()}
	<StudioPreviewPanel
		projectName={applicationProjectName}
		previewUrlOverride={frontendPreviewUrl}
		previewMode={frontendPreviewMode}
		previewModeBusy={frontendPreviewBusy}
		onPreviewModeChange={changeFrontendPreviewMode}
		launch={frontendLaunch}
		privateCalls={applicationPrivateCalls}
		onRevealRequestable={revealTarget}
		bind:selectedDeviceId={frontendDeviceId}
		bind:landscape={frontendLandscape}
		showDeviceSelector={false}
		showDeviceDrawer
		bind:authoringMode={frontendAuthoringMode}
		selectedAuthoringReference={frontendAuthoringReference}
		onAuthoringSelect={selectFrontendAuthoringReference}
		onAuthoringDrop={dropInFrontend}
		onAuthoringMove={moveInFrontend}
		onAuthoringActions={frontendAuthoringActions}
		onAuthoringAction={runFrontendAuthoringAction}
		onThemeContext={updateFrontendThemeContext}
		reloadSerial={frontendPreviewSerial}
		{ngxReference}
		onNgxSelect={selectInNgxPreview}
		onNgxDrop={dropInNgxPreview}
		{ngxCanDrop}
		onNgxDragStart={ngxDragStart}
		onNgxDragEnd={ngxDragEnd}
		activity={buildActivity}
	/>
{/snippet}

{#snippet codePane()}
	<StudioEditorPanel
		selectedId={viewSelectedId}
		{editorTarget}
		{debugTarget}
		{comparison}
		active={codeEditorActive}
		onSave={refreshAfterPropertySave}
		onFileSave={refreshAfterFileSave}
		onMutationBusyChange={onStudioMutationBusyChange}
		onSelectObject={selectObject}
		reloadProject={historyReload}
		refreshSerial={flowRefreshSerial}
	/>
{/snippet}

{#snippet flowPane()}
	{#if showFlowOverview}
		<FlowViewer
			projectName={selectedProjectName}
			{sequences}
			selectedSequenceName={selectedFlowRoot ? '' : selectedFlowSequenceName}
			rootId={selectedFlowRoot?.id ?? ''}
			rootName={selectedFlowRoot?.name ?? ''}
			autoSelectFirst={false}
			selectedObjectId={viewSelectedId}
			refreshSerial={flowRefreshSerial}
			refreshMutation={lastStudioMutation}
			refreshMutationSerial={studioMutationSerial}
			onSelectNode={onFlowNodeSelected}
			onMutation={onStudioMutation}
			onSourceDrop={applySourceDrop}
		/>
	{:else}
		<StudioEmptyState message="No sequence selected" icon="mdi:source-branch" full />
	{/if}
{/snippet}

{#snippet docPane()}
	<StudioDocPanel
		paletteItem={selectedDocItem}
		identityItem={selectedPaletteItem ? null : selectedDocIdentity}
		loading={selectedDocLoading}
		error={selectedDocError}
		emptyMessage="No documentation available for the current selection."
	/>
{/snippet}

{#snippet palettePane()}
	<StudioPalettePanel
		selectedId={viewSelectedId}
		trail={selectedTrail}
		active={Boolean(dockVisible.palette)}
		{selectedPaletteItem}
		revealRequest={paletteRevealRequest}
		refreshSerial={studioMutationSerial}
		unsaved={dirtyProjectNames.has(selectedProjectName)}
		onPaletteItemSelect={selectPaletteItem}
		onPaletteItemAdd={addPaletteItem}
	/>
{/snippet}

{#snippet propertiesPane()}
	<StudioPropertiesPanel
		tagChange={propertiesTagChange}
		selectedId={viewSelectedId}
		active={Boolean(dockVisible.properties)}
		refreshSerial={propertiesRefreshSerial}
		onSave={refreshAfterPropertySave}
		onMutationBusyChange={onStudioMutationBusyChange}
		onOpenPropertyEditor={openPropertyEditor}
		onOpenPropertyPicker={openPropertyPicker}
		{pickerTarget}
		{pickerRequest}
		identityItem={selectedObjectIdentity}
		{frontendThemeContext}
		onPickerApply={refreshAfterPickerApply}
		onSaveProject={saveSelectedProject}
		onSelectObject={selectObject}
	/>
{/snippet}

{#snippet assistantPane()}
	<StudioAssistantPanel projectName={selectedProjectName} agentProfile={assistantAgentProfile} />
{/snippet}

{#snippet logsPane()}
	<!-- the logs follow the engine only while they show -->
	{#if dockVisible.logs}
		<StudioLogsPanel />
	{/if}
{/snippet}

{#snippet referencesPane()}
	<StudioReferencesPanel
		selectedId={viewSelectedId}
		active={Boolean(dockVisible.references)}
		onSelect={selectObject}
		onSelectFile={openFileLine}
	/>
{/snippet}

{#snippet schemaPane()}
	<StudioSchemaPanel
		selectedId={viewSelectedId}
		projectName={selectedProjectName}
		active={Boolean(dockVisible.schema)}
	/>
{/snippet}

{#snippet buildPane()}
	<StudioProjectBuilderPanel
		projectName={applicationProjectName}
		active={Boolean(dockVisible.build)}
		onLoad={showDevelopmentBuild}
		onActionStart={onStudioContextActionStart}
		onActionEnd={onFrontendAnswer}
		onFailedChange={(failed) => (buildFailed = failed)}
		onActivity={(activity) => (buildActivity = activity)}
		onBuilt={() => {
			// a first build gives the project its application
			void Projects.refresh();
			showLocalBuild();
			if (archiveAfterBuild?.projectName === applicationProjectName) {
				archiveRequest = archiveAfterBuild;
			}
			archiveAfterBuild = null;
		}}
		onNotBuilt={() => (archiveAfterBuild = null)}
		serveRequest={builderServeRequest}
		onServeRequestTaken={() => (builderServeRequest = 0)}
		buildRequest={builderBuildRequest}
		onBuildRequestTaken={() => (builderBuildRequest = 0)}
		onServeStart={() => {
			// the switch of the preview shows Dev as soon as the development server is asked, as the Eclipse Studio
			// opens its application editor, then the application once it is served
			if (applicationProjectName) {
				frontendPreview = { projectName: applicationProjectName, url: '', mode: 'development' };
			}
		}}
		onServerStop={() => {
			// the development server stopped: the preview shows the built application again
			if (frontendPreviewMode === 'development') {
				frontendPreview = { projectName: applicationProjectName, url: '', mode: 'production' };
			}
		}}
	/>
{/snippet}

{#snippet debugPane()}
	<StudioDebugPanel
		active={Boolean(dockVisible.debug)}
		onOpenSource={(source, frame) => {
			debugTarget = { source, frame, serial: Date.now() };
			// Opening a frame's source must keep the graph and its independent selection.
			if (profile === 'frontend') {
				setFrontendResult('code');
				dock?.show('editor');
			} else if (!dockVisible.flow) {
				setWorkPanel('code');
				dock?.show('editor');
			}
		}}
		onStopped={() => {
			// a script stopped on a breakpoint: the debugger shows, as the Eclipse Studio shows it
			dock?.show('debug');
		}}
	/>
{/snippet}

{#snippet workspace()}
	<StudioDock
		bind:this={dock}
		bind:open={dockOpen}
		bind:visible={dockVisible}
		bind:menuOpen={dockMenuOpen}
		{profile}
		layouts={DOCK_LAYOUTS}
		views={[
			{
				id: 'projects',
				title: 'Projects',
				icon: 'mdi:folder-outline',
				content: projectsPane,
				toolbar: projectActions,
				scroll: true
			},
			{ id: 'search', title: 'Search', icon: 'mdi:magnify', content: searchPane, lazy: true },
			{
				id: 'git',
				title: 'Source control',
				icon: 'mdi:source-branch',
				content: gitPane,
				lazy: true
			},
			...WORK_VIEWS.map((view) => ({
				id: view.id,
				title: view.label,
				icon: view.icon,
				content: { execution: executionPane, code: codePane, flow: flowPane, doc: docPane }[
					view.id
				],
				lazy: view.id === 'flow',
				scroll: view.id === 'execution',
				main: true
			})),
			{
				id: 'frontend',
				title: 'Frontend',
				icon: 'mdi:smartphone-link',
				content: frontendPane,
				detail: applicationProjectName,
				main: true
			},
			...(AGENT_SCREEN
				? [
						{
							id: 'agent',
							title: 'Agent',
							icon: 'mdi:robot-outline',
							content: agentScreenPane,
							main: true,
							added: true
						}
					]
				: []),
			{ id: 'palette', title: 'Palette', icon: 'mdi:palette-outline', content: palettePane },
			{
				id: 'properties',
				title: 'Properties',
				icon: 'mdi:tune-vertical-variant',
				content: propertiesPane
			},
			{
				id: 'assistant',
				title: 'Assistant',
				icon: 'mdi:robot-outline',
				content: assistantPane,
				lazy: true
			},
			...BOTTOM_VIEWS.map((view) => ({
				id: view.id,
				title: view.label,
				icon: view.icon,
				content: {
					logs: logsPane,
					references: referencesPane,
					schema: schemaPane,
					build: buildPane,
					debug: debugPane
				}[view.id],
				actions: view.id === 'logs' ? logsToolbarTrail : undefined,
				alert: view.id === 'build' && buildFailed ? 'The application does not build' : '',
				detail: view.id === 'build' ? applicationProjectName : '',
				lazy: view.id === 'references' || view.id === 'schema'
			}))
		]}
	/>
{/snippet}

<StudioShell
	{profile}
	{collapsedPanels}
	{logsPanelOpen}
	onOpenLogs={() => setLogsPanelOpen(true)}
	{topbar}
	{activity}
	{workspace}
/>

{#if sourceChoice}
	<div
		class="studio-source-choice"
		role="presentation"
		use:dialogBackdrop
		onclick={cancelSourceChoice}
	>
		<div
			class="studio-source-choice__dialog layout-y-stretch-low"
			role="dialog"
			aria-modal="true"
			aria-labelledby="studio-source-choice-title"
			tabindex="-1"
			onclick={(event) => event.stopPropagation()}
			onkeydown={(event) => event.stopPropagation()}
		>
			<header class="studio-source-choice__header layout-x-between-low">
				<div class="layout-y-none">
					<strong id="studio-source-choice-title">Choose source property</strong>
					<span class="studio-source-choice__target studio-ellipsis">
						{selectionLabel(sourceChoice.targetId)}
					</span>
				</div>
				<StudioIconButton
					icon="mdi:close"
					size="xs"
					title="Close"
					ariaLabel="Close source property choice"
					onclick={cancelSourceChoice}
				/>
			</header>
			{#if sourceChoice.error}
				<p class="studio-source-choice__error">{sourceChoice.error}</p>
			{/if}
			{#if sourceChoice.candidates.length}
				<div class="studio-source-choice__list layout-y-stretch-low">
					{#each sourceChoice.candidates as candidate (candidate.name)}
						<button
							type="button"
							class="studio-source-choice__option"
							disabled={sourceChoice.busy}
							onclick={() => chooseSourceProperty(candidate)}
						>
							<span class="studio-source-choice__option-label studio-ellipsis">
								{candidate.displayName || candidate.name}
							</span>
							<span class="studio-pill">{candidate.kind}</span>
						</button>
					{/each}
				</div>
			{:else}
				<button
					type="button"
					class="button-secondary"
					disabled={sourceChoice.busy}
					onclick={cancelSourceChoice}
				>
					Close
				</button>
			{/if}
		</div>
	</div>
{/if}

{#if tutorialsOpen}
	<StudioTutorials onClose={() => (tutorialsOpen = false)} />
{/if}
{#if marketplaceOpen}
	<StudioMarketplace
		onInstalled={async (projectName, starter) => {
			if (starter) {
				await ensureGitRepository(projectName);
			}
			await offerUndefinedSymbols(projectName);
			selectedId = projectName;
			refreshStudioViews();
		}}
		onClose={() => (marketplaceOpen = false)}
	/>
{/if}
{#if addFileProjectName}
	<StudioAddFileDialog
		projectName={addFileProjectName}
		onDone={async (fileId) => {
			addFileProjectName = '';
			refreshStudioViews();
			selectedId = fileId;
		}}
		onClose={() => (addFileProjectName = '')}
	/>
{/if}
{#if preferencesOpen}
	<StudioPreferencesDialog onClose={() => (preferencesOpen = false)} />
{/if}
{#if deleteProjectName}
	<StudioDeleteProjectDialog
		projectName={deleteProjectName}
		onClose={() => (deleteProjectName = '')}
		onRemoved={(removed) => projectRemoved(deleteProjectName, removed)}
	/>
{/if}
{#if registration.open}
	<StudioRegistrationDialog onClose={() => (registration.open = false)} />
{/if}
{#if aboutOpen}
	<StudioAboutDialog onClose={() => (aboutOpen = false)} />
{/if}
{#if statisticsProjectName}
	<StudioStatisticsDialog
		projectName={statisticsProjectName}
		onClose={() => (statisticsProjectName = '')}
	/>
{/if}
{#if jsonPickerTargetId}
	<StudioJsonPickerDialog
		stepId={jsonPickerTargetId}
		includeStep={true}
		onClose={() => (jsonPickerTargetId = '')}
	/>
{/if}
{#if handlersTargetId}
	<StudioHandlersDialog
		id={handlersTargetId}
		onDone={async (id, handlers) => {
			handlersTargetId = '';
			await refreshStudioProject(id);
			markProjectDirty(id);
			propertiesRefreshSerial += 1;
			// the new functions show in the handlers editor, as the Eclipse Studio reloads it
			openPropertyEditor({
				id,
				propertyName: 'handlers',
				displayName: 'Handlers',
				value: handlers,
				persisted: true
			});
		}}
		onClose={() => (handlersTargetId = '')}
	/>
{/if}
{#if sharedComponentTargetId}
	<StudioSharedComponentDialog
		id={sharedComponentTargetId}
		onDone={async (id) => {
			const target = sharedComponentTargetId;
			sharedComponentTargetId = '';
			await refreshStudioProject(target);
			refreshTreeContext(target, 'contextAction');
			markProjectDirty(target);
			selectedId = id;
		}}
		onClose={() => (sharedComponentTargetId = '')}
	/>
{/if}
{#if couchViewRequest}
	<StudioCouchViewDialog
		id={couchViewRequest.id}
		reduce={couchViewRequest.reduce}
		onClose={() => (couchViewRequest = null)}
	/>
{/if}
{#if sapDesignTargetId}
	<StudioSapDesignDialog
		id={sapDesignTargetId}
		onDone={async (id) => {
			const target = sapDesignTargetId;
			sapDesignTargetId = '';
			await refreshStudioProject(target);
			refreshTreeContext(target, 'contextAction');
			markProjectDirty(target);
			selectedId = id;
		}}
		onClose={() => (sapDesignTargetId = '')}
	/>
{/if}
{#if sqlDesignTargetId}
	<StudioSqlDesignDialog
		id={sqlDesignTargetId}
		onDone={async (id) => {
			const target = sqlDesignTargetId;
			sqlDesignTargetId = '';
			await refreshStudioProject(target);
			refreshTreeContext(target, 'contextAction');
			markProjectDirty(target);
			selectedId = id;
		}}
		onClose={() => (sqlDesignTargetId = '')}
	/>
{/if}
{#if copybookTargetId}
	<StudioCopybookDialog
		id={copybookTargetId}
		onDone={async (id) => {
			copybookTargetId = '';
			await refreshStudioProject(id);
			refreshTreeContext(id, 'contextAction');
			markProjectDirty(id);
			selectedId = id;
		}}
		onClose={() => (copybookTargetId = '')}
	/>
{/if}
{#if stepsFromXmlTargetId}
	<StudioStepsFromXmlDialog
		id={stepsFromXmlTargetId}
		mode={stepsFromXmlMode}
		onDone={async (id) => {
			const target = stepsFromXmlTargetId;
			stepsFromXmlTargetId = '';
			await refreshStudioProject(target);
			refreshTreeContext(target, 'contextAction');
			markProjectDirty(target);
			selectedId = id;
		}}
		onClose={() => (stepsFromXmlTargetId = '')}
	/>
{/if}
{#if translationsTargetId}
	<StudioTranslationsDialog
		id={translationsTargetId}
		onDone={async (id) => {
			translationsTargetId = '';
			await refreshStudioProject(id);
			refreshTreeContext(id, 'contextAction');
		}}
		onClose={() => (translationsTargetId = '')}
	/>
{/if}
{#if variablesTargetId}
	<StudioVariablesDialog
		id={variablesTargetId}
		onDone={showChangedVariables}
		onClose={() => (variablesTargetId = '')}
	/>
{/if}
{#if wsImportProjectName}
	<StudioWsImportDialog
		projectName={wsImportProjectName}
		initialType={wsImportType}
		onDone={showImportedWebService}
		onClose={() => (wsImportProjectName = '')}
	/>
{/if}

{#if deployProjectName}
	<StudioDeployDialog projectName={deployProjectName} onClose={() => (deployProjectName = '')} />
{/if}
{#if archiveRequest}
	<StudioArchiveDialog
		projectName={archiveRequest.projectName}
		mode={archiveRequest.mode}
		onContinue={async ({ versionChanged, options }) => {
			const { projectName, mode } = /** @type {{ projectName: string, mode: string }} */ (
				archiveRequest
			);
			archiveRequest = null;
			if (versionChanged || dirtyProjectNames.has(projectName)) {
				// the archive is made of the saved project, as the Eclipse Studio saves it first
				if (!(await saveProject(projectName))) {
					return;
				}
				await refreshStudioProject(projectName);
				clearProjectDirty(projectName);
				propertiesRefreshSerial += 1;
				refreshStudioViews();
			}
			if (mode === 'deploy') {
				deployProjectName = projectName;
			} else {
				await call('projects.Export', { projectName, exportOptions: JSON.stringify(options) });
			}
		}}
		onBuild={() => {
			// the builder builds the application of the project, as the deploy wizard of Eclipse
			archiveAfterBuild = archiveRequest;
			archiveRequest = null;
			selectedId = archiveAfterBuild?.projectName ?? selectedId;
			showApplication(archiveAfterBuild?.projectName ?? '');
			bottomView = 'build';
			setLogsPanelOpen(true);
			builderBuildRequest = Date.now();
		}}
		onClose={() => (archiveRequest = null)}
	/>
{/if}

<!-- the texts asked to the user, as window.prompt, which the desktop Studio does not support -->
<StudioPromptDialog />

{#if newProjectOpen}
	<StudioNewProjectDialog onDone={showNewProject} onClose={() => (newProjectOpen = false)} />
{/if}

{#if additionsChoice}
	{@const { additions } = additionsChoice}
	<div class="studio-source-choice" role="presentation" use:dialogBackdrop onclick={closeAdditions}>
		<div
			class="studio-source-choice__dialog studio-source-choice__dialog--wide studio-source-choice__dialog--tall layout-y-stretch-low"
			role="dialog"
			aria-modal="true"
			aria-labelledby="studio-additions-title"
			tabindex="-1"
			onclick={(event) => event.stopPropagation()}
			onkeydown={(event) => {
				event.stopPropagation();
				if (event.key === 'Escape') closeAdditions();
			}}
		>
			<header class="studio-source-choice__header layout-x-between-low">
				<strong id="studio-additions-title">
					Add '{additions.field}' of {additions.entity} to the Flows and pages
				</strong>
			</header>
			<StudioFieldAdditions
				{additions}
				busy={additionsBusy}
				onLike={(like) => askAdditions({ like })}
				onAnswer={(changes) =>
					changes ? askAdditions({ like: additions.like, changes }) : closeAdditions()}
			/>
		</div>
	</div>
{/if}

{#if renameChoice}
	<div
		class="studio-source-choice"
		role="presentation"
		use:dialogBackdrop
		onclick={() => answerRenameChoice(null)}
	>
		<div
			class="studio-source-choice__dialog layout-y-stretch-low"
			class:studio-source-choice__dialog--wide={renameChoice.request.usages}
			role="dialog"
			aria-modal="true"
			aria-labelledby="studio-rename-choice-title"
			tabindex="-1"
			onclick={(event) => event.stopPropagation()}
			onkeydown={(event) => {
				event.stopPropagation();
				if (event.key === 'Escape') answerRenameChoice(null);
			}}
		>
			<header class="studio-source-choice__header layout-x-between-low">
				<div class="layout-y-none">
					<strong id="studio-rename-choice-title">
						{#if renameChoice.request.usages?.unsure.length}
							This {renameChoice.request.objectType} cannot be renamed safely
						{:else if renameChoice.request.usages}
							Rename the {renameChoice.request.objectType} everywhere it is used
						{:else}
							Update {renameChoice.request.objectType} references
						{/if}
					</strong>
					<span class="studio-source-choice__target">
						Replace '{renameChoice.request.oldName}' by '{renameChoice.request.newName}'
					</span>
				</div>
			</header>
			{#if renameChoice.request.usages}
				<StudioRenameUsages
					usages={renameChoice.request.usages}
					name={renameChoice.request.oldName}
					onAnswer={(renamed) => answerRenameChoice(renamed ? 'UPDATE_LOCAL' : null)}
				/>
			{:else}
				<div class="studio-source-choice__list layout-y-stretch-low">
					<!-- svelte-ignore a11y_autofocus -->
					<button
						type="button"
						class="studio-source-choice__option"
						autofocus
						onclick={() => answerRenameChoice('UPDATE_ALL')}
					>
						<span class="studio-source-choice__option-label">In all loaded projects</span>
					</button>
					<button
						type="button"
						class="studio-source-choice__option"
						onclick={() => answerRenameChoice('UPDATE_LOCAL')}
					>
						<span class="studio-source-choice__option-label">In the current project only</span>
					</button>
					<button
						type="button"
						class="studio-source-choice__option"
						onclick={() => answerRenameChoice('UPDATE_NONE')}
					>
						<span class="studio-source-choice__option-label">Nowhere, rename only</span>
					</button>
				</div>
			{/if}
		</div>
	</div>
{/if}

<style>
	:global([data-dock-view='flow'] .flow-dashboard) {
		height: 100%;
		min-height: 0;
		border: 0;
		border-radius: 0;
	}

	.studio-source-choice {
		position: fixed;
		inset: 0;
		z-index: 80;
		display: grid;
		place-items: center;
		background: color-mix(in oklab, var(--color-surface-950-50) 22%, transparent);
		padding: var(--spacing);
	}

	.studio-source-choice__dialog {
		width: min(24rem, 100%);
		max-height: min(30rem, 90vh);
		overflow: auto;
		border: 1px solid var(--color-surface-200-800);
		border-radius: var(--radius-base);
		background: var(--color-surface-50-950);
		box-shadow: var(--shadow-follow);
		padding: var(--spacing);
	}

	.studio-source-choice__dialog--wide {
		width: min(40rem, 100%);
	}

	.studio-source-choice__dialog--tall {
		max-height: 90vh;
	}

	.studio-source-choice__header {
		align-items: start;
		color: var(--color-surface-900-100);
	}

	.studio-source-choice__target {
		max-width: 18rem;
		color: var(--color-surface-500-400);
		font-size: 0.72rem;
	}

	.studio-source-choice__error {
		margin: 0;
		border-radius: var(--radius-base);
		background: color-mix(in oklab, var(--color-error-500) 12%, transparent);
		color: var(--color-error-700-300);
		padding: 0.5rem 0.65rem;
		font-size: 0.78rem;
	}

	.studio-source-choice__option {
		display: grid;
		grid-template-columns: minmax(0, 1fr) auto;
		align-items: center;
		gap: var(--spacing);
		border: 1px solid var(--color-surface-200-800);
		border-radius: var(--radius-base);
		background: var(--color-surface-100-900);
		color: var(--color-surface-900-100);
		padding: 0.5rem 0.65rem;
		text-align: start;
	}

	.studio-source-choice__option:hover:not(:disabled) {
		border-color: var(--color-primary-500);
		background: color-mix(in oklab, var(--color-primary-500) 12%, transparent);
		color: var(--color-primary-700-300);
	}

	.studio-source-choice__option:disabled {
		cursor: wait;
		opacity: 0.68;
	}
</style>
