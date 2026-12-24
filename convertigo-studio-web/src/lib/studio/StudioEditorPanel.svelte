<script>
	import SaveCancelButtons from '#lib/admin/components/SaveCancelButtons.svelte';
	import Authentication from '#lib/common/Authentication.svelte.js';
	import { createDatabaseObjectProperties } from '#lib/common/DatabaseObjectProperties.svelte.js';
	import LightSvelte from '#lib/common/Light.svelte.js';
	import Editor from '#lib/studio/editor/Editor.svelte';
	import {
		asEditorValue,
		findPrimaryEditorProperty,
		getPropertyLanguage,
		indentedJson,
		readableEditorValue
	} from '#lib/studio/propertyEditors.js';
	import Ico from '#lib/utils/Ico.svelte';
	import { call } from '#lib/utils/service.js';
	import { onDestroy, untrack } from 'svelte';
	import { closeCodeTabs, codeTabs, ownCodeTabs } from './codeTabs.svelte.js';
	import {
		debugCommand,
		debugSession,
		inspectFrame,
		variablePreviews
	} from './debugSession.svelte.js';
	import { comparedTexts } from './editor/comparison.js';
	import Comparison from './editor/Comparison.svelte';
	import { findZones } from './editor/editableZones.js';
	import { blockDeclarations } from './editor/flowScript.js';
	import { COMPONENT_CODE, lineOfPath } from './editorTarget.js';
	import { PROBLEM_ICONS, problemsOf, sourceProblemsSummary } from './problems.js';
	import { SOURCE_CHANGED_ELSEWHERE, storedSourceAction } from './sourceSync.js';
	import StudioEmptyState from './StudioEmptyState.svelte';
	import StudioIconButton from './StudioIconButton.svelte';

	/** whether the generated code of the classes is folded, around the zones where the code is written */
	const ZONES_FOCUS_KEY = 'convertigo.studio.editor.zonesFocus';

	/**
	 * @typedef {Object} EditorTab
	 * @property {string} key
	 * @property {string} id
	 * @property {string} propertyName
	 * @property {string} displayName
	 * @property {string} content
	 * @property {string} originalValue
	 * @property {string} language
	 * @property {boolean=} readOnly
	 * @property {{ before: string, after: string, path: string }=} comparison the two versions of a file it compares
	 * @property {string=} debugLabel
	 * @property {boolean=} debugSource
	 * @property {boolean=} sourceDocument
	 * @property {string=} revision
	 * @property {string=} stored the value of its property when it was read, to tell a change made elsewhere
	 * @property {number=} sourceSerial the refresh its source was last read at
	 * @property {boolean=} changedElsewhere the stored source is no longer the one its changes were made on
	 * @property {boolean=} focused
	 * @property {number[]=} breakpoints
	 * @property {string=} scriptUrl the script of the property, as the debugger names it
	 * @property {number=} scriptOffset the lines the engine adds before the property
	 * @property {number=} revealLine a line to show, as a line a search found
	 * @property {number=} revealSerial when the line was asked, the editor shows it once for each
	 * @property {SourceCheck | null=} check the check of a FlowScript, as it was opened or applied
	 * @property {boolean=} flowScript the source is the FlowScript of a Flow, which the editor completes
	 * @property {boolean=} expression the property is one of a step or of a component, whose object is no block
	 */

	/**
	 * @typedef {{ valid?: boolean, message?: string, diagnosticCount?: number, diagnostics?: { line?: number, severity?: string, code?: string, message?: string, hint?: string }[] }} SourceCheck
	 */

	/**
	 * @type {{
	 *  selectedId?: string,
	 *  editorTarget?: { id?: string, propertyName?: string, displayName?: string, value?: any, persisted?: boolean, sourceDocument?: boolean, serial?: number, line?: number, file?: string, path?: string } | null,
	 *  active?: boolean,
	 *  onSave?: (id: string, result?: any) => void | Promise<void>,
	 *  onFileSave?: (id: string, projectionId: string) => void,
	 *  onMutationBusyChange?: (busy: boolean, handled?: boolean) => void,
	 *  onSelectObject?: (id: string) => void,
	 *  debugTarget?: { source: any, frame: any, serial: number } | null,
	 *  comparison?: { key: string, name: string, path: string, label: string, diff: string, serial: number } | null,
	 *  reloadProject?: { projectName: string, serial: number } | null,
	 *  refreshSerial?: number
	 * }}
	 */
	let {
		selectedId = '',
		editorTarget = null,
		active = false,
		onSave,
		onFileSave,
		onMutationBusyChange = () => {},
		onSelectObject = () => {},
		reloadProject = null,
		debugTarget = null,
		comparison = null,
		refreshSerial = 0
	} = $props();

	let { properties, onSelectionChange, save, cancel } = $derived(createDatabaseObjectProperties());
	let loading = $state(false);
	let saving = $state(false);
	let error = $state('');
	let loadedId = $state('');
	/** @type {any} the request the loaded properties were read for */
	let loadedSerial;
	let loadToken = 0;
	let fullscreen = $state(false);
	let lastOpenRequest = '';
	let lastSourceRequest = '';
	let sourceToken = 0;
	$effect(() => {
		const user = Authentication.user;
		untrack(() => ownCodeTabs(user));
	});
	onDestroy(closeCodeTabs);
	/** @type {EditorTab[]} */
	let editorTabs = $derived(codeTabs.tabs);

	let requestedProperty = $derived(
		!isSourceTarget(editorTarget, selectedId) && loadedId === selectedId
			? findEditorProperty(properties, selectedId, editorTarget)
			: undefined
	);
	let requestedPropertyKey = $derived(
		requestedProperty && selectedId
			? [
					selectedId,
					requestedProperty.name ?? requestedProperty.displayName,
					editorTarget?.id === selectedId
						? (editorTarget?.propertyName ?? editorTarget?.displayName ?? '')
						: '',
					editorTarget?.id === selectedId ? (editorTarget?.serial ?? '') : ''
				].join(':')
			: ''
	);
	let activeTab = $derived(editorTabs.find((tab) => tab.key === codeTabs.activeKey) ?? null);
	/**
	 * reads the declaration of the blocks of a project, once and then when they changed; blocks that cannot
	 * be read leave the editor without them, as a check that cannot run leaves it without problems
	 */
	const blockDeclaration = blockDeclarations((service, data) =>
		call(service, data, { silentError: () => true })
	);
	/** @type {Record<string, string>} the declaration of the blocks of the projects, for their FlowScript */
	let blockDeclarationOf = $state({});
	let activeTabDirty = $derived(
		Boolean(activeTab && !activeTab.readOnly && activeTab.content !== activeTab.originalValue)
	);
	let theme = $derived(LightSvelte.light ? '' : 'vs-dark');
	let debuggable = $derived(Boolean(activeTab && isDebuggable(activeTab)));
	let debuggerAttached = $derived(debugSession.state?.attached === true);
	let debugValues = $state(/** @type {Record<string, string> | null} */ (null));
	$effect(() => {
		const state = debugSession.state;
		const url = activeTab?.scriptUrl;
		let disposed = false;
		debugValues = null;
		const index =
			state?.stopped && state.frames?.[debugSession.frameIndex]?.url === url
				? debugSession.frameIndex
				: -1;
		if (index >= 0)
			void inspectFrame(index)?.then((values) => {
				if (!disposed) debugValues = variablePreviews(values);
			});
		return () => {
			disposed = true;
		};
	});
	let currentLine = $derived.by(() => {
		// the line where the debugger stopped in the script of the tab
		const selected = debugSession.state?.stopped
			? debugSession.state.frames?.[debugSession.frameIndex]
			: undefined;
		const frame = selected?.url === activeTab?.scriptUrl ? selected : undefined;
		return frame ? frame.line - (activeTab?.scriptOffset ?? 0) : 0;
	});
	let breakpointNotice = $state('');
	/** the zones of a generated class or action function, where the code of the component is written */
	let zones = $derived(activeTab && isZoned(activeTab) ? findZones(activeTab.content) : []);
	let zonesFocus = $state(readZonesFocus());
	let zonesMenuOpen = $state(false);
	let zoneReveal = $state({ name: '', serial: 0 });
	let zonesWithCode = $derived(zones.filter((zone) => !zone.empty).length);
	let canSave = $derived(Boolean(activeTab && activeTabDirty && !loading && !saving));
	/** the JSON object or array of the tab, indented, when it is not already */
	let formattedJson = $derived.by(() => {
		if (!activeTab || activeTab.readOnly) return '';
		const formatted = indentedJson(activeTab.content);
		return formatted && formatted !== activeTab.content ? formatted : '';
	});
	let problems = $derived(
		problemsOf(
			[...(activeTab?.check?.diagnostics ?? [])].sort((a, b) => (a.line ?? 0) - (b.line ?? 0))
		)
	);
	let problemErrors = $derived(problems.filter((problem) => problem.severity === 'error').length);
	let problemWarnings = $derived(
		problems.filter((problem) => problem.severity === 'warning').length
	);

	$effect(() => {
		const nextId = selectedId;
		const serial = editorTarget?.serial;
		if (!active || !nextId || isSourceTarget(editorTarget, nextId)) {
			return;
		}
		untrack(() => {
			if (serial !== loadedSerial) {
				// asked again, maybe after a change in the properties: the values are read again
				loadedSerial = serial;
				loadedId = '';
			}
			void loadProperties(nextId);
		});
	});

	$effect(() => {
		// the source of the selected object, or the TypeScript class of the selected NGX component
		const sourceId =
			active &&
			editorTarget?.sourceDocument &&
			(editorTarget?.id === selectedId ||
				editorTarget?.id?.replace(COMPONENT_CODE, '') === selectedId)
				? editorTarget.id
				: '';
		const requestKey = sourceId ? `${sourceId}:${editorTarget?.serial ?? ''}` : '';
		if (!requestKey || requestKey === lastSourceRequest) {
			return;
		}
		lastSourceRequest = requestKey;
		untrack(() => {
			// an object of a source that holds it, as a step of a Flow or an entity of the model, shows it at its
			// place
			if (editorTarget?.file) {
				void openSourceDocument(
					editorTarget.file,
					editorTarget.line ?? 0,
					false,
					editorTarget.path
				);
			} else {
				void openSourceDocument(sourceId, editorTarget?.line ?? 0);
			}
		});
	});

	$effect(() => {
		const requestKey = requestedPropertyKey;
		const property = requestedProperty;
		if (!active || !requestKey || requestKey === lastOpenRequest || !property) {
			return;
		}
		lastOpenRequest = requestKey;
		untrack(() => {
			openEditorTab(selectedId, property, editorTarget);
		});
	});

	$effect(() => {
		// an undo or a redo replaced the objects of a project
		const projectName = reloadProject?.projectName;
		if (reloadProject?.serial && projectName) {
			untrack(() => void reloadProjectTabs(projectName));
		}
	});

	$effect(() => {
		// the source of the tab shown may have changed elsewhere, as the views of the Studio are refreshed
		// after a change: it is read again, and also once a tab that kept its changes has none left
		const serial = refreshSerial;
		const tab = active ? activeTab : null;
		if (!tab?.sourceDocument) {
			return;
		}
		const outdated = tab.changedElsewhere === true && !activeTabDirty;
		untrack(() => {
			if (outdated || tab.sourceSerial !== serial) {
				void syncSourceDocument(tab, serial);
			}
		});
	});

	$effect(() => {
		// a FlowScript is written with the blocks of its project: their declaration is read when its tab is
		// shown, and after a change in the Studio, which may be a block of the project
		void refreshSerial;
		const tab = active ? activeTab : null;
		if (!tab?.flowScript) {
			return;
		}
		const id = tab.id;
		untrack(() => void readBlockDeclaration(id));
	});

	$effect(() => {
		// a message about the changes of the tab, as a refused Apply, stays while they are corrected and
		// goes once the tab has nothing left to apply
		void activeTabDirty;
		if (activeTab) {
			error = '';
		}
	});

	let breakpointKey = $derived(
		`${active ? activeTab?.key : ''}:${debugSession.state?.sessionId}:${debugSession.state?.serial}`
	);
	$effect(() => {
		const key = breakpointKey;
		untrack(() => {
			const tab = active && activeTab && isDebuggable(activeTab) ? activeTab : null;
			breakpointNotice = '';
			if (tab && key) void loadBreakpoints(tab);
		});
	});

	$effect(() => {
		const asked = comparison;
		if (asked) {
			untrack(() => {
				if (asked.serial !== codeTabs.compared.serial) {
					codeTabs.compared = { serial: asked.serial, over: shownRequest() };
					showComparison(asked);
				}
			});
		}
	});

	/** @returns {string} what the selection asks the code editor to show */
	function shownRequest() {
		return `${selectedId}:${editorTarget?.serial ?? ''}`;
	}

	/**
	 * Shows the tab the selection asks for, behind a comparison asked since this selection.
	 * @param {string} key
	 */
	function showAskedTab(key) {
		if (!activeTab?.key.startsWith('compare:') || codeTabs.compared.over !== shownRequest()) {
			codeTabs.activeKey = key;
		}
	}

	/**
	 * Shows two versions of a file in their own tab, to read only.
	 * @param {{ key: string, name: string, path: string, label: string, diff: string }} asked
	 */
	function showComparison({ key, name, path, label, diff }) {
		const texts = comparedTexts(diff);
		const tab = {
			key,
			// shown under its name: it is no object of the tree
			id: `${path}, ${label}`,
			propertyName: '',
			displayName: `${name} (changes)`,
			content: texts ? '' : diff || 'No difference',
			originalValue: texts ? '' : diff || 'No difference',
			language: 'text',
			readOnly: true,
			focused: true,
			comparison: texts ? { ...texts, path } : undefined
		};
		const index = editorTabs.findIndex((item) => item.key === key);
		if (index < 0) {
			editorTabs.push(tab);
		} else {
			editorTabs[index] = tab;
		}
		codeTabs.activeKey = key;
	}

	let lastDebugTarget = 0;
	$effect(() => {
		const target = debugTarget;
		if (target && target.serial !== lastDebugTarget) {
			lastDebugTarget = target.serial;
			untrack(() => void openDebugSource(target));
		}
	});
	async function openDebugSource(target) {
		const { source, frame } = target;
		const location = source.location ?? {};
		let tab = editorTabs.find(
			(tab) =>
				tab.scriptUrl === source.url ||
				(location.id &&
					tab.id === location.id &&
					(location.file ? tab.sourceDocument : tab.propertyName === location.property))
		);
		if (!tab && location.id) {
			if (location.file) await openSourceDocument(location.id, 0, false, '', '');
			else {
				const response = await call(
					'studio.properties.Get',
					{ id: location.id },
					{ silentError: () => true }
				);
				if (debugTarget?.serial !== target.serial) return;
				const property = Object.entries(response?.properties ?? {})
					.map(([displayName, value]) => ({ displayName, ...value }))
					.find((property) => property.name === location.property);
				if (property) openEditorTab(location.id, property, null, false);
			}
			tab = editorTabs.find(
				(tab) =>
					tab.id === location.id &&
					(location.file ? tab.sourceDocument : tab.propertyName === location.property)
			);
		}
		if (debugTarget?.serial !== target.serial) return;
		// A logical source range belongs to the execution's exact revision. Keep an
		// edited or saved document intact and show that revision in a separate snapshot.
		if (tab && location.span && tab.content !== source.source)
			tab = editorTabs.find((item) => item.key === `debug:${source.url}`);
		if (!tab) {
			// A runtime-created script has no editable property: keep its snapshot in the main editor.
			const key = `debug:${source.url}`;
			tab = {
				key,
				id: source.url,
				propertyName: '',
				displayName: location.label ?? source.url,
				content: source.source,
				originalValue: source.source,
				language: 'javascript',
				readOnly: true,
				debugSource: true
			};
			editorTabs.push(tab);
			tab = editorTabs.find((item) => item.key === key);
		}
		if (!tab) return;
		const offset = Number(location.offset) || 0;
		tab.debugLabel = location.label;
		tab.scriptUrl = source.url;
		tab.scriptOffset = offset;
		tab.breakpoints = source.breakpoints.map((line) => line - offset).filter((line) => line > 0);
		tab.revealLine = frame.line - offset;
		tab.revealSerial = target.serial;
		tab.focused = true;
		codeTabs.activeKey = tab.key;
	}

	/**
	 * @param {any} target
	 * @param {string} id
	 * @returns {boolean} whether the editor shows a source of the object, instead of its properties
	 */
	function isSourceTarget(target, id) {
		return Boolean(
			target?.sourceDocument &&
			(target.id === id || String(target.id ?? '').replace(COMPONENT_CODE, '') === id)
		);
	}

	/**
	 * JavaScript properties and project files can hold
	 * breakpoints of the debugger.
	 * @param {EditorTab} tab
	 */
	function isDebuggable(tab) {
		return (
			tab.language === 'javascript' &&
			(tab.debugSource ||
				(tab.sourceDocument && tab.id.includes('/')) ||
				(!tab.sourceDocument && /\.(sq|cn):/.test(tab.id)))
		);
	}

	/**
	 * @param {EditorTab} tab
	 * @param {Record<string, string>} [params]
	 */
	async function callDebugger(tab, params = { action: 'breakpoints' }) {
		const result = await debugCommand(params.action, {
			...params,
			...(tab.sourceDocument || tab.debugSource
				? { url: tab.scriptUrl ?? tab.id }
				: { id: tab.id, property: tab.propertyName })
		});
		if (Array.isArray(result?.breakpoints)) {
			tab.breakpoints = result.breakpoints.map(
				(line) =>
					Number(line) - (tab.sourceDocument || tab.debugSource ? (tab.scriptOffset ?? 0) : 0)
			);
		}
		if (result?.url) {
			tab.scriptUrl = String(result.url);
			tab.scriptOffset = Number(result.offset) || 0;
		}
		return result;
	}

	/**
	 * @param {EditorTab} tab
	 */
	async function loadBreakpoints(tab) {
		try {
			await callDebugger(tab);
		} catch {
			tab.breakpoints = [];
		}
	}

	/**
	 * Sets or removes a breakpoint, even before the first run of the script.
	 * @param {number} line
	 */
	async function toggleBreakpoint(line) {
		const tab = activeTab;
		if (!tab) {
			return;
		}
		const result = await callDebugger(tab, {
			action: 'breakpoint',
			line: String(line + (tab.sourceDocument || tab.debugSource ? (tab.scriptOffset ?? 0) : 0)),
			set: String(!(tab.breakpoints ?? []).includes(line))
		});
		breakpointNotice = result?.accepted === false ? `No breakpoint can stop at line ${line}` : '';
	}

	/**
	 * Selects in the tree the object of a tab, the NGX component of a TypeScript class.
	 * @param {string} id
	 */
	function selectObject(id) {
		onSelectObject(id.replace(COMPONENT_CODE, ''));
	}

	/**
	 * @param {string} objectId
	 * @returns {Promise<boolean>}
	 */
	async function loadProperties(objectId) {
		if (!objectId) {
			return false;
		}
		if (objectId === loadedId) {
			return true;
		}
		const token = ++loadToken;
		error = '';
		loading = true;
		try {
			await onSelectionChange({ selectedValue: [objectId] });
			if (token !== loadToken) {
				return false;
			}
			loadedId = objectId;
			return true;
		} catch (err) {
			if (token === loadToken) {
				error = String(err instanceof Error ? err.message : err);
				loadedId = '';
			}
			return false;
		} finally {
			if (token === loadToken) {
				loading = false;
			}
		}
	}

	/**
	 * @param {EditorTab} tab
	 * @returns {Promise<any>} the property of the tab as the engine now holds it, none if it cannot be read
	 */
	async function readStoredProperty(tab) {
		const response = await call(
			'studio.properties.Get',
			{ id: tab.id },
			{ silentError: () => true }
		);
		return Object.entries(response?.properties ?? {})
			.map(([displayName, p]) => ({ displayName, ...p }))
			.find(
				(p) =>
					normalizePropertyName(p.name ?? p.displayName) === normalizePropertyName(tab.propertyName)
			);
	}

	/**
	 * Reads again the tabs of the objects of a project, after an undo or a redo: a tab without changes
	 * shows the value the engine now holds, the tab of an object that no longer exists closes. The files
	 * of the project, which an undo does not change, stay as they are.
	 * @param {string} projectName
	 */
	async function reloadProjectTabs(projectName) {
		loadedId = '';
		if (active && selectedId) {
			void loadProperties(selectedId);
		}
		for (const tab of [...editorTabs]) {
			if (
				tab.id.split(/[.:/]/)[0] !== projectName ||
				tab.content !== tab.originalValue ||
				tab.key.startsWith('compare:') ||
				(tab.sourceDocument && !COMPONENT_CODE.test(tab.id))
			) {
				continue;
			}
			let value;
			if (tab.sourceDocument) {
				const response = await call(
					'studio.source.Get',
					{ id: tab.id },
					{ silentError: () => true }
				);
				value = typeof response?.content === 'string' ? response.content : undefined;
				if (value !== undefined) {
					tab.revision = String(response?.revision ?? '');
				}
			} else {
				const property = await readStoredProperty(tab);
				value = property ? asEditorValue(property.value) : undefined;
			}
			if (tab.content !== tab.originalValue) {
				// changed while it was read
				continue;
			}
			if (value === undefined) {
				const index = editorTabs.findIndex((t) => t.key === tab.key);
				if (index >= 0) {
					editorTabs.splice(index, 1);
				}
				if (codeTabs.activeKey === tab.key) {
					codeTabs.activeKey = editorTabs[Math.min(index, editorTabs.length - 1)]?.key ?? '';
				}
			} else {
				tab.content = value;
				tab.originalValue = value;
				tab.stored = value;
			}
		}
	}

	/**
	 * @param {string} objectId
	 * @param {any} property
	 * @param {{ id?: string, value?: any, persisted?: boolean } | null} target
	 * @param {boolean} [select] whether opening the tab also selects its object
	 */
	function openEditorTab(objectId, property, target, select = true) {
		const propertyName = String(property?.name ?? property?.displayName ?? 'value');
		const displayName = String(property?.displayName ?? property?.name ?? propertyName);
		const key = createTabKey(objectId, propertyName);
		// a value the engine now holds, as handlers just added: it is the saved value of the tab
		const persisted =
			target?.id === objectId && target.persisted && target.value !== undefined
				? asEditorValue(target.value)
				: undefined;
		closeUnfocusedEditorTabs(key);
		const existing = editorTabs.find((tab) => tab.key === key);
		if (existing) {
			if (persisted !== undefined && existing.content === existing.originalValue) {
				existing.content = persisted;
				existing.originalValue = persisted;
				existing.stored = persisted;
			}
			showAskedTab(existing.key);
			if (select) selectObject(existing.id);
			return;
		}

		const initialValue = getInitialEditorValue(property, target, objectId);
		let content = asEditorValue(initialValue);
		const stored = persisted ?? asEditorValue(property?.value);
		let originalValue = stored;
		// a property of a Flow node is parsed again when applied: its JSON opens indented, unchanged
		if (/\.flow\./.test(objectId) && content === originalValue) {
			content = originalValue = readableEditorValue(content);
		}
		editorTabs.push({
			key,
			id: objectId,
			propertyName,
			displayName,
			content,
			originalValue,
			stored,
			language: getPropertyLanguage({ ...property, value: content }, objectId),
			expression: Boolean(property?.flowKind),
			focused: false
		});
		showAskedTab(key);
		if (select) selectObject(objectId);
	}

	// Pending loads coordinate callers and are deliberately independent from rendered state.
	const sourceLoads = Object.create(null);
	/**
	 * Opens a source document: a file of a project, the code of an NGX component or the source resolved by
	 * the Engine from a Flow virtual object. The browser never receives or submits an arbitrary path.
	 * @param {string} objectId
	 * @param {number} [line] a line to show, as a line a search found
	 * @param {boolean} [select] debugger source opens preserve the tree and graph selection
	 * @param {string} [path]
	 * @param {string} [shownFor] the object selected this source is asked for: another one selected before the
	 *  answer keeps its view; none for the debugger
	 */
	async function openSourceDocument(
		objectId,
		line = 0,
		select = true,
		path = '',
		shownFor = selectedId
	) {
		// Selection and a stopped debugger frame may request the same file in the same flush.
		// Share its load so neither caller falls back to a second runtime-snapshot tab.
		const pending = sourceLoads[objectId];
		if (pending) {
			// another entry of the file selected while it loads: the last one is shown
			if (path || line) Object.assign(pending, { path, line });
			pending.shownFor &&= shownFor;
			return pending.load;
		}
		const request = { path, line, shownFor, load: Promise.resolve() };
		sourceLoads[objectId] = request;
		request.load = loadSourceDocument(objectId, select, request);
		try {
			return await request.load;
		} finally {
			delete sourceLoads[objectId];
		}
	}
	/** @param {string} objectId @param {boolean} select @param {{ path: string, line: number, shownFor: string }} entry the one to show */
	async function loadSourceDocument(
		objectId,
		select = true,
		entry = { path: '', line: 0, shownFor: '' }
	) {
		// a tab with changes not applied shows as it is: reading the source again would lose them
		const changed = editorTabs.find(
			(tab) => tab.sourceDocument && tab.id === objectId && tab.content !== tab.originalValue
		);
		if (changed) {
			const line = entry.line || (entry.path ? lineOfPath(changed.content, entry.path) : 0);
			if (line) {
				changed.revealLine = line;
				changed.revealSerial = Date.now();
			}
			error = '';
			showAskedTab(changed.key);
			return;
		}
		// a source asked later replaces this one, which a slow answer must not bring back
		const token = ++sourceToken;
		const serial = refreshSerial;
		loading = true;
		error = '';
		try {
			// a file the Studio cannot edit, as an image, tells it in the editor, without an error dialog
			const response = await call(
				'studio.source.Get',
				{ id: objectId },
				{ silentError: () => true }
			);
			// another object selected since keeps its selection and its view
			if (token !== sourceToken || (entry.shownFor && entry.shownFor !== selectedId)) {
				return;
			}
			if (typeof response?.content !== 'string') {
				error = String(
					response?.error?.message ?? response?.message ?? 'This source cannot be opened.'
				);
				// the reason shows in place of the editor, the open tabs stay in the strip
				showAskedTab('');
				return;
			}
			const displayName = String(response?.fileName ?? 'Flow source');
			const relativePath = String(response?.relativePath ?? displayName);
			const line = entry.line || (entry.path ? lineOfPath(response.content, entry.path) : 0);
			const key = createTabKey(objectId, `source:${relativePath}`);
			closeUnfocusedEditorTabs(key);
			const existing = editorTabs.find((tab) => tab.key === key);
			if (existing) {
				// what was typed in the tab while its source was read stays, as changes not applied
				if (existing.content === existing.originalValue) {
					showStoredSource(existing, response, serial);
				}
				if (line) {
					existing.revealLine = line;
					existing.revealSerial = Date.now();
				}
				showAskedTab(existing.key);
				return;
			}
			const content = String(response?.content ?? '');
			editorTabs.push({
				key,
				id: objectId,
				propertyName: `source:${relativePath}`,
				displayName,
				content,
				originalValue: content,
				language: String(response?.language ?? 'text'),
				readOnly: response?.readOnly !== false,
				sourceDocument: true,
				revision: String(response?.revision ?? ''),
				sourceSerial: serial,
				check: response?.check ?? null,
				flowScript: response?.flowScript === true,
				focused: false,
				...(line ? { revealLine: line, revealSerial: Date.now() } : {})
			});
			showAskedTab(key);
			if (select) selectObject(objectId);
		} catch (err) {
			error = String(err instanceof Error ? err.message : err);
		} finally {
			if (token === sourceToken) {
				loading = false;
			}
		}
	}

	/**
	 * Shows in a tab the source the engine holds, which becomes its value without changes.
	 * @param {EditorTab} tab
	 * @param {any} response the answer of studio.source.Get
	 * @param {number} serial the refresh the source was read at
	 */
	function showStoredSource(tab, response, serial) {
		tab.content = String(response?.content ?? '');
		tab.originalValue = tab.content;
		tab.revision = String(response?.revision ?? '');
		tab.language = String(response?.language ?? 'text');
		tab.check = response?.check ?? null;
		tab.flowScript = response?.flowScript === true;
		tab.sourceSerial = serial;
		tab.changedElsewhere = false;
	}

	/**
	 * Reads the declaration of the blocks the FlowScript of a Flow calls, the ones of its project.
	 * @param {string} id the id of the Flow
	 */
	async function readBlockDeclaration(id) {
		const declaration = await blockDeclaration(id);
		blockDeclarationOf[id.split(/[.:/]/)[0]] = declaration;
	}

	/**
	 * Reads again the source of a tab, which may have changed elsewhere: by the palette, the Properties
	 * panel, the tree, an undo or an agent. A tab without changes shows the stored source; a tab with
	 * changes keeps them and tells it, as applying them is refused.
	 * @param {EditorTab} tab
	 * @param {number} serial the refresh the source is read for
	 */
	async function syncSourceDocument(tab, serial) {
		tab.sourceSerial = serial;
		const revision = tab.revision;
		const response = await call('studio.source.Get', { id: tab.id }, { silentError: () => true });
		// a source that cannot be read, or a tab applied or read again meanwhile, stays as it is; so does
		// the tab of an answer that a later reading replaces
		if (
			typeof response?.content !== 'string' ||
			tab.revision !== revision ||
			tab.sourceSerial !== serial
		) {
			return;
		}
		const storedRevision = String(response.revision ?? '');
		const action = storedSourceAction({
			revision,
			storedRevision,
			dirty: tab.content !== tab.originalValue
		});
		if (action === 'reload') {
			showStoredSource(tab, response, serial);
		} else {
			// A target can change the diagnostics without changing the source.
			if (revision && storedRevision === revision) {
				tab.check = response.check ?? null;
			}
			tab.changedElsewhere = action === 'warn';
		}
	}

	/**
	 * @param {EditorTab} tab
	 * @returns {string} the path of the TypeScript code of an NGX component in the application of its
	 *  project, whose packages give their types, or none
	 */
	/**
	 * @param {EditorTab} tab
	 * @returns {boolean} whether the tab shows generated code whose zones only are kept
	 */
	function isZoned(tab) {
		return Boolean(tab.sourceDocument && !tab.readOnly && /#(class|action)$/.test(tab.id));
	}

	function readZonesFocus() {
		try {
			return localStorage.getItem(ZONES_FOCUS_KEY) !== 'false';
		} catch {
			return true;
		}
	}

	function toggleZonesFocus() {
		zonesFocus = !zonesFocus;
		try {
			localStorage.setItem(ZONES_FOCUS_KEY, String(zonesFocus));
		} catch {
			// no storage
		}
	}

	/**
	 * @param {import('./editor/editableZones.js').EditableZone} zone
	 * @returns {number} the lines of code of the zone
	 */
	function zoneLines(zone) {
		return (activeTab?.content ?? '')
			.slice(zone.contentStart, zone.contentEnd)
			.split('\n')
			.filter((line) => line.trim()).length;
	}

	function typedPath(tab) {
		if (!tab.sourceDocument || tab.language !== 'typescript' || !/#(class|action)$/.test(tab.id)) {
			return '';
		}
		const project = tab.id.split(/[.:/]/)[0];
		return `${project}/_private/ionic/src/app/studio/${tab.key.replace(/\.ts$/, '').replace(/[^\w.-]+/g, '_')}.ts`;
	}

	/**
	 * @param {EditorTab} tab
	 */
	function selectEditorTab(tab) {
		tab.focused = true;
		error = '';
		codeTabs.activeKey = tab.key;
		if (!tab.key.startsWith('compare:')) {
			selectObject(tab.id);
		}
	}

	/**
	 * @param {string} nextKey
	 */
	function closeUnfocusedEditorTabs(nextKey) {
		for (let index = editorTabs.length - 1; index >= 0; index -= 1) {
			const tab = editorTabs[index];
			if (tab.key !== nextKey && !tab.focused && tab.content === tab.originalValue) {
				editorTabs.splice(index, 1);
			}
		}
		if (!editorTabs.some((tab) => tab.key === codeTabs.activeKey)) {
			codeTabs.activeKey = editorTabs[0]?.key ?? '';
		}
	}

	function markActiveTabFocused() {
		const tab = activeTab;
		if (tab) {
			tab.focused = true;
		}
	}

	/**
	 * @param {EditorTab} tab
	 * @returns {boolean}
	 */
	function canCloseEditorTab(tab) {
		if (tab.content === tab.originalValue) {
			return true;
		}
		return window.confirm(`Discard unsaved changes in ${tab.displayName}?`);
	}

	/**
	 * @param {MouseEvent | KeyboardEvent} event
	 * @param {string} key
	 */
	function closeEditorTab(event, key) {
		event.stopPropagation();
		const index = editorTabs.findIndex((tab) => tab.key === key);
		if (index < 0) {
			return;
		}
		if (!canCloseEditorTab(editorTabs[index])) {
			return;
		}
		const wasActive = codeTabs.activeKey === key;
		editorTabs.splice(index, 1);
		if (wasActive) {
			const nextTab = editorTabs[Math.min(index, editorTabs.length - 1)] ?? editorTabs.at(-1);
			codeTabs.activeKey = nextTab?.key ?? '';
			if (nextTab && !nextTab.key.startsWith('compare:')) {
				selectObject(nextTab.id);
			}
		}
	}

	/**
	 * ⌘W or Ctrl+W closes the open editor, as in the Eclipse Studio; a browser keeps the key to close its
	 * tab, the desktop Studio gives it to the page.
	 * @param {KeyboardEvent} event
	 */
	function handleCloseShortcut(event) {
		if (
			!active ||
			!activeTab ||
			event.defaultPrevented ||
			!(event.metaKey || event.ctrlKey) ||
			event.altKey ||
			event.shiftKey ||
			String(event.key ?? '').toLowerCase() !== 'w'
		) {
			return;
		}
		event.preventDefault();
		closeEditorTab(event, activeTab.key);
	}

	async function saveEditor() {
		const tab = activeTab;
		if (!tab || tab.readOnly || !activeTabDirty) {
			return;
		}
		if (tab.sourceDocument) {
			await saveSourceDocument(tab);
			return;
		}
		saving = true;
		let handled = false;
		onMutationBusyChange(true);
		try {
			const loaded = await loadProperties(tab.id);
			if (!loaded) {
				return;
			}
			const row = findEditorProperty(properties, tab.id, {
				id: tab.id,
				propertyName: tab.propertyName,
				displayName: tab.displayName
			});
			if (!row) {
				error = `No editable property found for ${tab.displayName}`;
				return;
			}
			// what is typed while it is applied is not applied
			const applied = tab.content;
			const stored = asEditorValue((await readStoredProperty(tab))?.value ?? tab.stored);
			if (stored !== tab.stored && stored !== applied) {
				tab.stored = tab.originalValue = stored;
				// the next Apply compares with the value read again
				loadedId = '';
				error = `${tab.displayName} was changed elsewhere while you were editing it: nothing is applied. Cancel shows its current value, Apply code again replaces it.`;
				return;
			}
			row.value = applied;
			if (
				!(await save({
					persist: false,
					onSaved: async (savedId, result) => {
						await onSave?.(savedId, result);
						handled = true;
						const nextId = result.selectedId || result.id || savedId;
						tab.id = nextId;
						tab.key = createTabKey(nextId, tab.propertyName);
						codeTabs.activeKey = tab.key;
					}
				}))
			) {
				return;
			}
			tab.originalValue = applied;
			tab.language = getPropertyLanguage({ ...row, value: applied }, tab.id);
			// the engine may store it written another way
			tab.stored = asEditorValue((await readStoredProperty(tab))?.value ?? applied);
		} finally {
			saving = false;
			onMutationBusyChange(false, handled);
		}
	}

	/**
	 * Saves a source document, if it did not change since it was opened: a text file of a project, the
	 * code of an NGX component, or a Flow source, which is stored as a working copy of its FlowEngine that
	 * the project Save writes.
	 * @param {EditorTab} tab
	 */
	async function saveSourceDocument(tab) {
		saving = true;
		error = '';
		let handled = false;
		onMutationBusyChange(true);
		try {
			const applied = tab.content;
			const result = await call('studio.source.Set', {
				id: tab.id,
				content: applied,
				revision: tab.revision ?? ''
			});
			// a Flow source answers its revision and whether its working copy is unsaved
			const flowSource = typeof result?.dirty === 'boolean';
			if (result?.done || flowSource) {
				tab.originalValue = typeof result.content === 'string' ? result.content : applied;
				if (tab.content === applied) {
					tab.content = tab.originalValue;
				}
				tab.revision = String(result.revision ?? '');
				tab.changedElsewhere = false;
				if (flowSource) {
					// applied as the working copy of the Flow, even invalid: the check tells what to fix
					tab.check = result.check ?? null;
				}
				if (result.requestableProjectionId) {
					onFileSave?.(tab.id, result.requestableProjectionId);
				}
				if (result.changed || flowSource) {
					// the class of a component keeps its code in the component, a Flow source in a working
					// copy: their project changes, and the tree shows what a Flow source describes
					await onSave?.(tab.id.replace(COMPONENT_CODE, ''), { source: flowSource });
					handled = true;
				}
			} else {
				error = String(result?.error?.message ?? result?.message ?? 'The file was not saved.');
				// refused, maybe for a source changed without a refresh, as a file written outside the
				// Studio: read again, the tab tells it and Cancel shows the current source
				void syncSourceDocument(tab, refreshSerial);
			}
		} catch (err) {
			error = String(err instanceof Error ? err.message : err);
		} finally {
			saving = false;
			onMutationBusyChange(false, handled);
		}
	}

	function cancelEditor() {
		const tab = activeTab;
		if (!tab) {
			return;
		}
		if (loadedId === tab.id) {
			cancel();
		}
		tab.content = tab.originalValue;
	}

	/**
	 * @param {any[]} rows
	 * @param {string} objectId
	 * @param {{ id?: string, propertyName?: string, displayName?: string } | null} target
	 * @returns {any}
	 */
	function findEditorProperty(rows, objectId, target) {
		const requestedName =
			target?.id === objectId
				? normalizePropertyName(target.propertyName ?? target.displayName)
				: '';
		if (requestedName) {
			const requested = rows.find((row) =>
				[row?.name, row?.displayName].some((name) => normalizePropertyName(name) === requestedName)
			);
			if (requested) {
				return requested;
			}
		}
		return findPrimaryEditorProperty(rows, objectId);
	}

	/**
	 * @param {string} objectId
	 * @param {string} propertyName
	 * @returns {string}
	 */
	function createTabKey(objectId, propertyName) {
		return `${objectId}:${normalizePropertyName(propertyName)}`;
	}

	/**
	 * @param {any} value
	 * @returns {string}
	 */
	function normalizePropertyName(value) {
		return String(value ?? '')
			.trim()
			.toLowerCase();
	}

	/**
	 * @param {any} property
	 * @param {{ id?: string, value?: any } | null} target
	 * @param {string} objectId
	 * @returns {any}
	 */
	function getInitialEditorValue(property, target, objectId) {
		if (target?.id === objectId && target.value !== undefined) {
			return target.value;
		}
		return property?.value;
	}
</script>

<svelte:window onkeydown={handleCloseShortcut} />

<div class="studio-editor" class:studio-editor--fullscreen={fullscreen}>
	{#if editorTabs.length > 0}
		<div class="studio-editor__tabs layout-x-none" role="tablist" aria-label="Open editors">
			{#each editorTabs as tab (tab.key)}
				<div
					class="studio-editor__tab"
					class:studio-editor__tab--active={tab.key === codeTabs.activeKey}
				>
					<button
						type="button"
						role="tab"
						aria-selected={tab.key === codeTabs.activeKey}
						class="studio-editor__tab-main"
						title={tab.debugLabel ?? `${tab.displayName} - ${tab.id}`}
						onclick={() => selectEditorTab(tab)}
					>
						<span class="studio-editor__tab-dirty">
							{tab.content !== tab.originalValue ? '*' : ''}
						</span>
						<span class="studio-editor__tab-label studio-ellipsis">{tab.displayName}</span>
					</button>
					<button
						type="button"
						class="studio-editor__tab-close"
						aria-label={`Close ${tab.displayName}`}
						title={tab.content !== tab.originalValue
							? 'Close editor - unsaved changes'
							: 'Close editor'}
						onclick={(event) => closeEditorTab(event, tab.key)}
					>
						<Ico icon="mdi:close" size={3.4} />
					</button>
				</div>
			{/each}
		</div>
	{/if}

	{#if activeTab}
		<div class="studio-editor__toolbar layout-x-between-low">
			<div class="studio-editor__title">
				<strong class="studio-ellipsis" title={activeTab.debugLabel}>
					{activeTab.debugLabel ?? activeTab.displayName}
				</strong>
				<span class="studio-ellipsis">
					{activeTab.sourceDocument
						? activeTab.propertyName.replace(/^source:/, '')
						: (activeTab.debugLabel ?? activeTab.id)}
				</span>
			</div>
			<div class="studio-editor__actions layout-x-low">
				{#if debuggable && breakpointNotice}
					<span class="studio-editor__readonly" role="status">{breakpointNotice}</span>
				{:else if debuggable && !debuggerAttached && activeTab.breakpoints?.length}
					<button
						type="button"
						class="studio-editor__readonly studio-editor__debugger"
						title="The breakpoints stop the scripts once the debugger runs"
						onclick={() => activeTab && callDebugger(activeTab, { action: 'start' })}
					>
						<Ico icon="mdi:bug-outline" size={3.4} />
						Start the debugger
					</button>
				{/if}
				{#if zones.length}
					<div class="studio-editor__zones">
						<button
							type="button"
							class="studio-editor__zones-button"
							aria-haspopup="menu"
							aria-expanded={zonesMenuOpen}
							title="The zones where the code of the component is written, the rest being generated"
							onclick={() => (zonesMenuOpen = !zonesMenuOpen)}
						>
							<Ico icon="mdi:format-list-bulleted" size={3.4} />
							<span class="studio-editor__zones-label">Zones</span>
							<span class="studio-editor__zones-count">{zonesWithCode}/{zones.length}</span>
							<Ico icon="mdi:chevron-down" size={3} />
						</button>
						{#if zonesMenuOpen}
							<div
								class="studio-editor__zones-backdrop"
								role="presentation"
								onclick={() => (zonesMenuOpen = false)}
							></div>
							<div
								class="studio-editor__zones-menu"
								role="menu"
								aria-label="Zones"
								tabindex="-1"
								onkeydown={(event) => {
									if (event.key === 'Escape') {
										zonesMenuOpen = false;
									}
								}}
							>
								{#each zones as zone (zone.name)}
									{@const lines = zoneLines(zone)}
									<button
										type="button"
										role="menuitem"
										class="studio-editor__zone"
										onclick={() => {
											zoneReveal = { name: zone.name, serial: Date.now() };
											zonesMenuOpen = false;
										}}
									>
										<span
											class="studio-editor__zone-dot"
											class:studio-editor__zone-dot--code={lines > 0}
										></span>
										<span class="studio-editor__zone-text">
											<strong>{zone.label}</strong>
											<small>{zone.hint || zone.name}</small>
										</span>
										<span class="studio-editor__zone-lines">
											{lines ? `${lines} line${lines > 1 ? 's' : ''}` : 'empty'}
										</span>
									</button>
								{/each}
							</div>
						{/if}
					</div>
					<button
						type="button"
						class="studio-editor__zones-button"
						aria-pressed={!zonesFocus}
						title={zonesFocus
							? 'Show the code generated around the zones'
							: 'Fold the code generated around the zones'}
						onclick={toggleZonesFocus}
					>
						<Ico icon={zonesFocus ? 'mdi:eye-outline' : 'mdi:eye-off-outline'} size={3.4} />
						<span class="studio-editor__zones-label">
							{zonesFocus ? 'Show generated code' : 'Fold generated code'}
						</span>
					</button>
				{/if}
				{#if formattedJson}
					<button
						type="button"
						class="studio-editor__zones-button"
						title="Indent the JSON of this value"
						onclick={() => activeTab && (activeTab.content = formattedJson)}
					>
						<Ico icon="mdi:code-json" size={3.4} />
						<span class="studio-editor__zones-label">Format JSON</span>
					</button>
				{/if}
				{#if activeTab.readOnly}
					<span
						class="studio-editor__readonly"
						title={activeTab.key.startsWith('compare:')
							? 'A comparison is read-only'
							: 'Library sources are shown read-only'}
					>
						<Ico icon="mdi:lock-outline" size={3.4} />
						Read-only source
					</span>
				{:else}
					<SaveCancelButtons
						class="w-fit"
						saveLabel="Apply code"
						cancelLabel="Cancel"
						onSave={saveEditor}
						onCancel={cancelEditor}
						changesPending={activeTabDirty}
						disabled={!canSave}
					/>
				{/if}
				<StudioIconButton
					icon={fullscreen ? 'mdi:fullscreen-exit' : 'mdi:fullscreen'}
					size="md"
					title={fullscreen ? 'Exit fullscreen' : 'Enter fullscreen'}
					ariaLabel={fullscreen ? 'Exit fullscreen' : 'Enter fullscreen'}
					onclick={() => (fullscreen = !fullscreen)}
				/>
			</div>
		</div>
		<!-- the message, the problems of the code and the editor share the last row -->
		<div class="studio-editor__body">
			{#if error}
				<p class="studio-editor__error" role="alert">
					<Ico icon="mdi:alert-circle-outline" size={3.4} />
					<span>{error}</span>
				</p>
			{/if}
			{#if activeTab.changedElsewhere}
				<!-- the changes of the tab are kept: Cancel shows the source as it is now stored -->
				<p class="studio-editor__problems" role="status">
					<Ico icon="mdi:alert-outline" size={3.4} />
					<span>{SOURCE_CHANGED_ELSEWHERE}</span>
				</p>
			{/if}
			{#if problems.length}
				<!-- the check of the FlowScript: a click shows the line of a problem -->
				<div
					class={[
						'studio-editor__problems',
						{
							'studio-editor__problems--error': problemErrors > 0,
							'studio-editor__problems--info': problems[0].severity === 'info'
						}
					]}
					role={problemErrors > 0 ? 'alert' : 'status'}
				>
					<Ico icon={PROBLEM_ICONS[problems[0].severity]} size={3.4} />
					<span class="studio-editor__problems-summary">
						{problems[0].severity === 'info'
							? 'Information'
							: activeTab.flowScript !== true
								? sourceProblemsSummary(problemWarnings + problemErrors, problemErrors)
								: problemErrors > 0
									? `${problemErrors} FlowScript error${problemErrors > 1 ? 's' : ''}: the Flow keeps it as its working copy until fixed`
									: `${problemWarnings} FlowScript warning${problemWarnings > 1 ? 's' : ''}`}
					</span>
					{#each problems.slice(0, 3) as problem, index (index)}
						{@const problemText = `${problem.line ? `line ${problem.line}: ` : ''}${problem.message}`}
						<button
							type="button"
							class="studio-editor__problem"
							title={[problemText, problem.hint].filter(Boolean).join('\n')}
							onclick={() => {
								if (activeTab && problem.line) {
									activeTab.revealLine = problem.line;
									activeTab.revealSerial = Date.now();
								}
							}}
						>
							{problemText}
						</button>
					{/each}
				</div>
			{/if}
			<div class="studio-editor__monaco" onfocusin={markActiveTabFocused}>
				{#if activeTab.comparison}
					{#key activeTab.comparison}
						<Comparison {...activeTab.comparison} {theme} />
					{/key}
				{:else}
					<Editor
						bind:content={activeTab.content}
						documentKey={activeTab.key}
						language={activeTab.language}
						{theme}
						readOnly={activeTab.readOnly === true}
						wordWrap={activeTab.propertyName.endsWith('.flow.svelte')}
						breakpoints={debuggable && debuggerAttached ? (activeTab.breakpoints ?? []) : null}
						{debugValues}
						onBreakpointToggle={toggleBreakpoint}
						currentLine={debuggable ? currentLine : 0}
						revealLine={activeTab.revealLine ?? 0}
						revealSerial={activeTab.revealSerial ?? 0}
						path={typedPath(activeTab)}
						onSave={() => void saveEditor()}
						typesProject={typedPath(activeTab) ? activeTab.id.split(/[.:/]/)[0] : ''}
						editableZones={zones.length > 0}
						{zonesFocus}
						{zoneReveal}
						markers={activeTab.check?.diagnostics ?? []}
						expression={activeTab.expression === true}
						flowScript={activeTab.flowScript
							? { declaration: blockDeclarationOf[activeTab.id.split(/[.:/]/)[0]] ?? '' }
							: null}
					/>
				{/if}
			</div>
		</div>
	{:else if loading}
		<StudioEmptyState message="Loading" loading full class="studio-editor__empty" />
	{:else if error}
		<StudioEmptyState message={error} full class="studio-editor__empty" />
	{:else if !selectedId}
		<StudioEmptyState
			message="No object selected"
			icon="mdi:cursor-default-click-outline"
			full
			class="studio-editor__empty"
		/>
	{:else}
		<StudioEmptyState
			message="No text editor for this selection"
			icon="mdi:code-braces"
			full
			class="studio-editor__empty"
		/>
	{/if}
</div>

<style>
	.studio-editor {
		--studio-editor-bg: var(--studio-main-bg, var(--color-surface-50-950));
		--studio-editor-tabs-bg: var(--studio-chrome-bg, var(--color-surface-100-900));
		--studio-editor-tab-bg: transparent;
		--studio-editor-tab-active-bg: var(--studio-editor-bg);
		--studio-editor-text: var(--color-surface-950-50);
		--studio-editor-muted: var(--color-surface-600-400);
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		grid-template-rows: auto auto minmax(0, 1fr);
		height: 100%;
		min-width: 0;
		min-height: 0;
		background: var(--studio-editor-bg);
	}

	.studio-editor--fullscreen {
		position: fixed;
		z-index: 140;
		inset: 0.65rem;
		height: auto;
		overflow: hidden;
		border: 1px solid var(--color-surface-600);
		border-radius: 0.45rem;
		box-shadow: 0 1.5rem 4rem color-mix(in oklab, black 38%, transparent);
	}

	/* The tabs of the editors of Cursor: separated by lines, the active one on the background of the
	   code with a top line of the accent */
	.studio-editor__tabs {
		min-width: 0;
		overflow-x: auto;
		box-shadow: inset 0 -1px var(--studio-line, var(--color-surface-200-800));
		background: var(--studio-editor-tabs-bg);
		padding: 0;
	}

	.studio-editor__tab {
		display: grid;
		min-width: 7rem;
		max-width: 15rem;
		grid-template-columns: minmax(0, 1fr) auto;
		overflow: hidden;
		border: 0;
		border-right: 1px solid var(--studio-line, var(--color-surface-200-800));
		border-radius: 0;
		background: var(--studio-editor-tab-bg);
		color: var(--studio-text-idle, var(--studio-editor-text));
	}

	.studio-editor__tab--active {
		background: var(--studio-editor-tab-active-bg);
		box-shadow: inset 0 1px var(--color-primary-500);
		color: var(--studio-text-strong, var(--color-primary-700-300));
	}

	.studio-editor__tab-main,
	.studio-editor__tab-close {
		border: 0;
		background: transparent;
		color: inherit;
	}

	.studio-editor__tab-main {
		display: grid;
		min-width: 0;
		grid-template-columns: 0.55rem minmax(0, 1fr);
		align-items: center;
		gap: 0.2rem;
		padding: 0.55rem 0.18rem 0.55rem 0.6rem;
		text-align: left;
	}

	.studio-editor__tab-dirty {
		color: var(--color-primary-400);
		font-size: 0.82rem;
		line-height: 1;
		text-align: center;
	}

	.studio-editor__tab-label {
		font-size: 0.78rem;
		font-weight: 400;
	}

	.studio-editor__tab-close {
		display: grid;
		width: 1.6rem;
		place-items: center;
		opacity: 0.72;
	}

	.studio-editor__tab-close:hover {
		background: var(--studio-hover-bg, color-mix(in oklab, white 10%, transparent));
		opacity: 1;
	}

	.studio-editor__toolbar {
		container: studio-editor-toolbar / inline-size;
		border-bottom: 1px solid var(--studio-line, var(--color-surface-200-800));
		background: var(--studio-editor-bg);
		padding: 0.45rem 0.55rem;
	}

	.studio-editor__title {
		display: grid;
		min-width: 0;
		gap: 0.08rem;
		color: var(--studio-editor-text);
	}

	.studio-editor__title strong {
		font-size: 0.82rem;
	}

	.studio-editor__title span {
		color: var(--studio-editor-muted);
		font-size: 0.68rem;
	}

	.studio-editor__actions {
		flex: 0 0 auto;
	}

	/* the zones of a generated class, and the generated code folded around them */
	.studio-editor__zones {
		position: relative;
	}

	.studio-editor__zones-button {
		display: inline-flex;
		height: 1.9rem;
		align-items: center;
		gap: 0.3rem;
		border: 1px solid var(--studio-control-line, var(--color-surface-200-800));
		border-radius: var(--studio-control-radius, 0.3rem);
		background: transparent;
		color: var(--studio-editor-text);
		padding: 0 0.55rem;
		font-size: 0.74rem;
		white-space: nowrap;
	}

	.studio-editor__zones-button:hover,
	.studio-editor__zones-button[aria-expanded='true'] {
		background: var(--studio-hover-bg, var(--color-surface-100-900));
	}

	.studio-editor__zones-count {
		border-radius: 999px;
		background: color-mix(in oklab, var(--color-primary-500) 18%, transparent);
		color: var(--color-primary-700-300);
		padding: 0 0.4rem;
		font-size: 0.68rem;
		font-weight: 650;
	}

	.studio-editor__zones-backdrop {
		position: fixed;
		z-index: 30;
		inset: 0;
	}

	.studio-editor__zones-menu {
		position: absolute;
		z-index: 31;
		top: calc(100% + 0.3rem);
		right: 0;
		display: grid;
		width: max-content;
		min-width: 17rem;
		max-width: 24rem;
		max-height: 22rem;
		overflow: auto;
		border: 1px solid var(--studio-line, var(--color-surface-200-800));
		border-radius: 0.45rem;
		background: var(--studio-panel-bg, var(--color-surface-50-950));
		box-shadow: var(--shadow-follow);
		padding: 0.25rem;
	}

	.studio-editor__zone {
		display: flex;
		align-items: center;
		gap: 0.55rem;
		border: 0;
		border-radius: 0.3rem;
		background: transparent;
		color: var(--studio-editor-text);
		padding: 0.35rem 0.5rem;
		text-align: left;
	}

	.studio-editor__zone:hover,
	.studio-editor__zone:focus-visible {
		background: var(--studio-hover-bg, var(--color-surface-100-900));
	}

	.studio-editor__zone-dot {
		flex: none;
		width: 0.5rem;
		height: 0.5rem;
		border: 1.5px solid var(--color-primary-500);
		border-radius: 999px;
	}

	.studio-editor__zone-dot--code {
		background: var(--color-primary-500);
	}

	.studio-editor__zone-text {
		display: grid;
		flex: 1;
		min-width: 0;
	}

	.studio-editor__zone-text strong {
		font-size: 0.78rem;
		font-weight: 600;
	}

	.studio-editor__zone-text small {
		overflow: hidden;
		color: var(--studio-editor-muted);
		font-size: 0.68rem;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.studio-editor__zone-lines {
		flex: none;
		color: var(--studio-editor-muted);
		font-size: 0.68rem;
	}

	/* a narrow editor keeps the icons of the zone buttons */
	@container studio-editor-toolbar (max-width: 620px) {
		.studio-editor__zones-label {
			display: none;
		}
	}

	.studio-editor__error {
		display: flex;
		align-items: center;
		gap: 0.35rem;
		margin: 0;
		padding: 0.3rem 0.75rem;
		color: var(--color-error-600-400);
		font-size: 0.75rem;
	}

	.studio-editor__problems {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.2rem 0.6rem;
		min-width: 0;
		overflow: hidden;
		margin: 0;
		padding: 0.3rem 0.75rem;
		color: var(--color-warning-700-300);
		font-size: 0.75rem;
	}

	.studio-editor__problems--error {
		color: var(--color-error-600-400);
	}

	.studio-editor__problems--info {
		color: inherit;
	}

	.studio-editor__problem {
		flex: 0 1 100%;
		min-width: 0;
		max-width: 100%;
		overflow: hidden;
		text-align: left;
		text-overflow: ellipsis;
		white-space: nowrap;
		text-decoration: underline dotted;
		cursor: pointer;
	}

	.studio-editor__readonly {
		display: inline-flex;
		align-items: center;
		gap: 0.28rem;
		color: var(--studio-editor-muted);
		font-size: 0.7rem;
		white-space: nowrap;
	}

	.studio-editor__debugger {
		border: 0;
		border-radius: 0.3rem;
		background: transparent;
		padding: 0.2rem 0.35rem;
	}

	.studio-editor__debugger:hover {
		background: var(--studio-hover-bg);
		color: var(--studio-editor-text);
	}

	.studio-editor__body {
		display: flex;
		flex-direction: column;
		min-height: 0;
	}

	.studio-editor__monaco {
		flex: 1 1 0;
		min-height: 0;
	}

	.studio-editor :global(.studio-editor__empty) {
		grid-row: 1 / -1;
		background: var(--color-surface-50-950);
	}
</style>
