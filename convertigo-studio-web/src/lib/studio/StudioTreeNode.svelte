<script>
	import { dropLabel, isIfStep } from '#lib/studio/flow/flowStepLabels.js';
	import AutoSvg from '#lib/utils/AutoSvg.svelte';
	import { draggedData } from '#lib/utils/dndStore.js';
	import Ico from '#lib/utils/Ico.svelte';
	import { call, getUrl, removeDbo, renameDbo } from '#lib/utils/service.js';
	import { tick, untrack } from 'svelte';
	import {
		agentGhostsOf,
		agentHighlightOf,
		agentMarkOf,
		playAgentLight
	} from './agentFollow.svelte.js';
	import { isDebugTargetPaused } from './debugSession.svelte.js';
	import {
		canDropDbo,
		canUseDboDropFallback,
		equivalentDboObjectIds,
		getDboDragPayload,
		getDboDropAction,
		isNoopSiblingMove,
		mutationDboContextIds,
		objectCanRename,
		objectNameFromId,
		objectRenameValue,
		parentObjectId,
		performDboDrop,
		renameObjectId,
		treeRowDropPosition
	} from './dnd';
	import { FOLDER_TYPE_IDS, isFolderId } from './folderTypes.js';
	import { PROBLEM_ICONS, problemMarks } from './problems.js';
	import { projectFileFolders } from './projectFileFolders.js';
	import { getSourcePickerDragPayload } from './sourcePickerDnd';
	import StudioTreeActionMenu from './StudioTreeActionMenu.svelte';
	import StudioTreeDebugTarget from './StudioTreeDebugTarget.svelte';
	import { applyProjectedTreeMutation, removeProjectedTreeNode } from './studioTreeMutation';
	import StudioTreeNode from './StudioTreeNode.svelte';
	import { nodeDiff, treeDiff } from './treeDiff.svelte.js';
	import { mergeOfNode } from './treeMerge.svelte.js';
	import { clickedNodeId, inTreeSection } from './treeSections.js';
	import {
		clearTreeSelection,
		selectTreeRange,
		toggleTreeSelection,
		treeSelection,
		treeSelectionOf
	} from './treeSelection.svelte.js';

	const folderTypeIds = FOLDER_TYPE_IDS;

	/**
	 * @type {{
	 *  node: any,
	 *  occurrencePrefix?: string,
	 *  onTagDrop?: (group: any, payload: any, transfer: boolean) => Promise<void>,
	 *  onManageTags?: (node: any, fromReferences?: boolean) => void,
	 *  canManageTags?: (node: any) => boolean,
	 *  tagsGrouped?: boolean,
	 *  tagsDisplayed?: boolean,
	 *  revealRows?: Set<string> | null,
	 *  currentTagId?: string,
	 *  onToggleTagGrouping?: () => void | Promise<void>,
	 *  onToggleTagDisplay?: () => void | Promise<void>,
	 *  gitDecoration?: { branch: string, changes: number, ahead?: number, behind?: number },
	 *  selectedId?: string,
	 *  depth?: number,
	 *  parentNode?: any,
	 *  ancestorDisabled?: boolean,
	 *  renameTargetId?: string,
	 *  dataSerial?: number,
	 *  refreshSerial?: number,
	 *  expandedNodeIds?: Set<string>,
	 *  onSetExpanded?: (id: string, expanded: boolean) => void,
	 *  onKeepExpanded?: (ids: string[]) => void,
	 *  onLoadChildren?: (node: any, force?: boolean) => Promise<void>,
	 *  onMutation?: (mutation: import('./dnd').DboDropResult, context?: { targetParentNode?: any, projectTargetParent?: () => void, clearTargetProjection?: () => void, projectPendingParent?: () => void }) => void | Promise<void>,
	 *  projectParentChildren?: () => void,
	 *  clearParentProjection?: () => void,
	 *  onMutationBusyChange?: (busy: boolean, handled?: boolean) => void,
	 *  onContextAction?: (event: { nodeId: string, action: any, result: any }) => void | Promise<void>,
	 *  onContextActionStart?: (event: { nodeId: string, action: any }) => void,
	 *  canShowInFrontend?: (nodeId: string) => boolean,
	 *  onShowInFrontend?: (nodeId: string) => void | Promise<void>,
	 *  canRevealInPalette?: (nodeId: string) => boolean,
	 *  onRevealInPalette?: (nodeId: string) => void | Promise<void>,
	 *  canRevealBlockDefinition?: (nodeId: string) => boolean,
	 *  onRevealBlockDefinition?: (nodeId: string) => void | Promise<void>,
	 *  onRevealTarget?: (targetId: string) => void | Promise<void>,
	 *  onOpenSource?: (nodeId: string) => void | Promise<void>,
	 *  onSourceDrop?: (targetId: string, payload: import('./sourcePickerDnd').SourcePickerDragPayload) => void | Promise<void>,
	 *  onTreeAction?: (action: string, nodeId: string) => void | Promise<void>,
	 *  canPasteInto?: (nodeId: string) => boolean,
	 *  onChooseRenameUpdate?: (request: import('./renameUsages.js').RenameRequest) => Promise<string | null>
	 * }}
	 */
	let {
		node,
		occurrencePrefix = '',
		onTagDrop,
		onManageTags,
		canManageTags,
		tagsGrouped = false,
		tagsDisplayed = true,
		revealRows = null,
		currentTagId = '',
		onToggleTagGrouping,
		onToggleTagDisplay,
		gitDecoration,
		selectedId = $bindable(''),
		depth = 0,
		parentNode = null,
		ancestorDisabled = false,
		renameTargetId = $bindable(''),
		dataSerial = 0,
		refreshSerial = 0,
		expandedNodeIds,
		onSetExpanded,
		onKeepExpanded,
		onLoadChildren = async () => {},
		onMutation,
		projectParentChildren,
		clearParentProjection,
		onMutationBusyChange,
		onContextAction,
		onContextActionStart,
		canShowInFrontend,
		onShowInFrontend,
		canRevealInPalette,
		onRevealInPalette,
		canRevealBlockDefinition,
		onRevealBlockDefinition,
		onRevealTarget,
		onOpenSource,
		onSourceDrop,
		onTreeAction,
		canPasteInto,
		onChooseRenameUpdate
	} = $props();

	let rowId = $derived(`${occurrencePrefix}${node?.rowId ?? node?.id ?? ''}`);
	let localExpanded = $state(false);
	let loading = $state(false);
	let dropOver = $state(false);
	let dropAllowed = $state(false);
	let sourceDropOver = $state(false);
	let dropIndicator = $state('inside');
	/** @type {import('./dnd').DropAction} */
	let dropAction = $state('none');
	let dropCheckKey = '';
	let revision = $state(0);
	/** @type {any[] | null} */
	let projectedChildren = $state.raw(null);
	let autoExpandTarget = '';
	let lastRefreshSerial;
	let renameValue = $state('');
	let renameFocusId = '';
	let renamingBusy = $state(false);
	let deletingBusy = $state(false);
	/** @type {HTMLDivElement | undefined} */
	let rowElement = $state();
	/** @type {HTMLInputElement | undefined} */
	let renameInput = $state();

	/** the change of the object since the commit of the Git mode, and whether it holds changed objects */
	let diffOf = $derived(nodeDiff(node?.id ?? ''));
	let change = $derived(diffOf.change);
	/** whether it holds changed objects, other than the ones the tree shows under the project */
	let holdsChange = $derived(
		diffOf.ancestor &&
			(!node?.sections ||
				Object.keys(diffOf.diff?.byId ?? {}).some(
					(id) => isAncestorSelectionNode(node.id, id) && !inTreeSection(node, id)
				))
	);
	/** the objects removed since the commit, shown where they were */
	let ghosts = $derived.by(() => {
		const diff = diffOf.diff;
		if (!diff || !node?.id) {
			return [];
		}
		const own = diff.ghosts[node.id] ?? [];
		// an object whose folder left with it shows under the object that held the folder
		const childIds = new Set(
			(Array.isArray(node.children) ? node.children : []).map((child) => child?.id)
		);
		const orphans = (diff.ghostsByObject[node.id] ?? []).filter(
			(ghost) =>
				ghost.parentId !== node.id &&
				!childIds.has(ghost.parentId) &&
				!inTreeSection(node, ghost.parentId)
		);
		return [...own, ...orphans];
	});
	/** the merge of the project stopped on conflicts: the conflicts of the object, what came from them */
	let merge = $derived(mergeOfNode(node?.id ?? ''));
	let mergeConflicts = $derived((merge && node?.id && merge.conflictsById[node.id]) || []);
	let mergeChange = $derived(merge && node?.id ? merge.changesById[node.id] : undefined);
	let mergeUnresolved = $derived(mergeConflicts.filter((conflict) => !conflict.resolution).length);
	/** the objects the merge adds from them, or asks to restore, shown where they go */
	let mergeGhosts = $derived.by(() => {
		if (!merge || !node?.id) {
			return [];
		}
		const childIds = new Set(
			(Array.isArray(node.children) ? node.children : []).map((child) => child?.id)
		);
		return [
			...(merge.ghosts[node.id] ?? []),
			...Object.entries(merge.ghosts)
				.filter(
					([parentId]) =>
						parentId !== node.id && !childIds.has(parentId) && !inTreeSection(node, parentId)
				)
				.flatMap(([, items]) => items.filter((item) => item.objectParentId === node.id))
		];
	});
	/** the Git mode shows the changed objects only, and those that hold some */
	let hiddenByDiff = $derived(
		Boolean(
			treeDiff.enabled &&
			treeDiff.changedOnly &&
			diffOf.diff &&
			!diffOf.diff.loading &&
			!change &&
			!holdsChange &&
			depth > 0
		)
	);
	let isBranch = $derived.by(() => {
		dataSerial;
		revision;
		return hasExpandableChildren(node) || ghosts.length > 0 || mergeGhosts.length > 0;
	});
	let expanded = $derived(
		Boolean(node?.id && expandedNodeIds ? hasExpandedNodeId(rowId) : localExpanded)
	);
	let children = $derived.by(() => {
		dataSerial;
		revision;
		return projectedChildren ?? (Array.isArray(node?.children) ? node.children : []);
	});
	let tags = $derived.by(() => {
		dataSerial;
		revision;
		if (!tagsDisplayed) return [];
		return (node?.tags ?? []).filter((tag) => tag.id !== currentTagId);
	});
	let tagGroupCount = $derived.by(() => {
		dataSerial;
		revision;
		return node?.count ?? children.length;
	});
	let selected = $derived(Boolean(node?.id && isEquivalentNodeId(node.id, selectedId)));
	/** the change an agent of the Assistant has just made to the object, lit a moment */
	let agentLight = $derived(node?.tagGroup ? undefined : agentHighlightOf(node?.id ?? ''));
	/** whether the agent touched the object, or one in its closed branch */
	let agentMark = $derived(node?.tagGroup ? '' : agentMarkOf(node?.id ?? '', expanded));
	/** the objects the agent has just removed from the branch, shown a moment where they were */
	let agentGhosts = $derived(node?.tagGroup ? [] : agentGhostsOf(node?.id ?? ''));
	let agentLitSerial = 0;
	$effect(() => {
		const light = agentLight;
		const row = rowElement;
		if (light && row && light.serial !== agentLitSerial) {
			agentLitSerial = light.serial;
			untrack(() => playAgentLight(row, light.change, 'row'));
		}
	});
	let debugPaused = $derived(isDebugTargetPaused(node?.debugTarget));
	let label = $derived.by(() => {
		dataSerial;
		revision;
		return node?.label ?? node?.name ?? 'Unnamed';
	});
	let disabled = $derived.by(() => {
		dataSerial;
		revision;
		return node?.enabled === false;
	});
	let iconify = $derived.by(() => {
		dataSerial;
		revision;
		return node?.iconify;
	});
	let icon = $derived.by(() => {
		dataSerial;
		revision;
		return node?.icon;
	});
	/** an object shown before its own icon is known: its glyph takes the tint of these icons */
	let glyph = $derived(Boolean(iconify) && !(typeof icon === 'string' && icon.includes('?')));
	/** what the object is the default of, as the Eclipse Studio marks it */
	let defaultOf = $derived.by(() => {
		dataSerial;
		revision;
		return typeof node?.default === 'string' ? node.default : '';
	});
	let unreachable = $derived(!disabled && ancestorDisabled);
	let projectNode = $derived(!node?.tagGroup && Boolean(node?.id) && !/[.:/]/.test(node.id));
	/** a project closed in the workspace, as the Eclipse Studio shows one: it opens again on double click */
	let closedProject = $derived.by(() => {
		dataSerial;
		revision;
		return projectNode && node?.closed === true;
	});
	let availabilityTitle = $derived(
		closedProject
			? `${label} — Closed, double-click to open it`
			: disabled
				? `${label} — Disabled`
				: unreachable
					? `${label} — Unreachable because an ancestor is disabled`
					: defaultOf
						? `${label} — ${defaultOf}`
						: clickedNodeId(node) !== (node?.id ?? '')
							? `${label} — Shows what it describes; its text opens from a right click`
							: undefined
	);
	let paddingLeft = $derived(`${depth * 0.62 + 0.14}rem`);
	/** the indent guide of the children, under the chevron of their parent */
	let childrenGuideLeft = $derived(`${depth * 0.62 + 0.14 + 0.36}rem`);
	let draggableNode = $derived(!node?.tagGroup && isDraggableNode(node?.id ?? ''));
	let canRename = $derived(draggableNode && objectCanRename(node));
	let folderNode = $derived(isFolderNode(node?.id ?? ''));
	let renaming = $derived(canRename && Boolean(rowId && isEquivalentNodeId(rowId, renameTargetId)));
	let hasActions = $derived(
		Boolean(
			onToggleTagGrouping ||
			draggableNode ||
			isFlowContextNode(node) ||
			(onTreeAction && (projectNode || folderNode || Boolean(node?.id?.includes('/'))))
		)
	);
	let showSelectedActions = $derived(
		Boolean((selected || node?.tagGroup) && !renaming && hasActions)
	);
	/**
	 * Where the menu of the actions opens on a right click, as the menu of the tree of Eclipse
	 * @type {{ x: number, y: number, serial: number } | null}
	 */
	let contextMenuRequest = $state(null);
	$effect(() => {
		if (!showSelectedActions) {
			untrack(() => (contextMenuRequest = null));
		}
	});

	/**
	 * Opens the menu of the actions of the object where it is right clicked, and selects it, unless it
	 * is one of the objects selected together.
	 * @param {MouseEvent} event
	 */
	function openContextMenu(event) {
		const id = node?.id ?? '';
		if (!id || renaming || !hasActions) {
			return;
		}
		event.preventDefault();
		if (!node.tagGroup && !treeSelection.ids.includes(id)) {
			clearTreeSelection();
		}
		if (!node.tagGroup) selectedId = id;
		contextMenuRequest = {
			x: event.clientX,
			y: event.clientY,
			serial: (contextMenuRequest?.serial ?? 0) + 1
		};
	}

	$effect(() => {
		const target = selectedId;
		const nodeId = node?.id ?? '';
		const containsTarget = node?.tagGroup
			? children.some(
					(member) =>
						isEquivalentNodeId(member.id, target) || isAncestorSelectionNode(member.id, target)
				)
			: isAncestorSelectionNode(nodeId, target) && !inTreeSection(node, target);
		if (
			!target ||
			!nodeId ||
			isEquivalentNodeId(nodeId, target) ||
			!isBranch ||
			autoExpandTarget === target ||
			!containsTarget ||
			// grouped by tags, only one occurrence of the selection opens toward it
			(revealRows && !revealRows.has(rowId))
		) {
			return;
		}
		autoExpandTarget = target;
		void expandForSelection();
	});

	$effect(() => {
		const serial = refreshSerial;
		if (lastRefreshSerial === undefined) {
			lastRefreshSerial = serial;
			return;
		}
		if (serial === lastRefreshSerial) {
			return;
		}
		lastRefreshSerial = serial;
		const nodeId = node?.id ?? '';
		const target = selectedId;
		const shouldRefresh =
			expanded ||
			(Boolean(target && nodeId) &&
				(isEquivalentNodeId(nodeId, target) ||
					(isAncestorSelectionNode(nodeId, target) && !inTreeSection(node, target))));
		if (!shouldRefresh || !isBranch || !nodeId) {
			return;
		}
		void refreshExpandedNode(serial);
	});

	$effect(() => {
		if (selected && rowElement) {
			// a row already shown does not move, which a double click would miss; the start of its name is what has
			// to be seen, also when the tree was scrolled to a deeper object: the end of a long one would hide
			// the start of the other rows
			(rowElement.querySelector('.studio-tree-node__icon') ?? rowElement).scrollIntoView({
				block: 'nearest',
				inline: 'nearest'
			});
		}
	});

	$effect(() => {
		const id = node?.id ?? '';
		if (!renaming) {
			renameFocusId = '';
			return;
		}
		if (!renaming || !id || renameFocusId === id) {
			return;
		}
		renameFocusId = id;
		renameValue = objectRenameValue(node);
		void tick().then(() => {
			const focusInput = () => {
				renameInput?.focus();
				renameInput?.select();
			};
			if (typeof requestAnimationFrame === 'function') {
				requestAnimationFrame(focusInput);
			} else {
				focusInput();
			}
		});
	});

	$effect(() => {
		// the Git mode and a merge open the objects that hold changes, whose children load then
		if (
			((treeDiff.enabled && treeDiff.changedOnly) || merge) &&
			expanded &&
			isBranch &&
			node &&
			node.children === true &&
			!untrack(() => loading)
		) {
			untrack(async () => {
				loading = true;
				try {
					await onLoadChildren(node);
					revision += 1;
				} finally {
					loading = false;
				}
			});
		}
	});

	async function toggleExpanded(event) {
		event.stopPropagation();
		if (!isBranch) {
			return;
		}
		const nextExpanded = !expanded;
		setExpanded(nextExpanded);
		if (nextExpanded && !Array.isArray(node.children)) {
			loading = true;
			try {
				await onLoadChildren(node);
				revision += 1;
			} finally {
				loading = false;
			}
		}
	}

	async function expandForSelection() {
		if (!isBranch) {
			return;
		}
		setExpanded(true);
		if (!Array.isArray(node.children)) {
			loading = true;
			try {
				await onLoadChildren(node);
				revision += 1;
			} finally {
				loading = false;
			}
		}
	}

	/**
	 * @param {boolean} nextExpanded
	 */
	function setExpanded(nextExpanded) {
		const nodeId = rowId;
		if (onSetExpanded && nodeId) {
			onSetExpanded(nodeId, nextExpanded);
			return;
		}
		if (expandedNodeIds && nodeId) {
			if (nextExpanded) {
				for (const id of equivalentDboObjectIds(nodeId)) {
					expandedNodeIds.add(id);
				}
			} else {
				for (const id of Array.from(expandedNodeIds)) {
					if (isEquivalentNodeId(id, nodeId)) {
						expandedNodeIds.delete(id);
					}
				}
			}
			return;
		}
		localExpanded = nextExpanded;
	}

	/**
	 * @param {string} nodeId
	 * @returns {boolean}
	 */
	function hasExpandedNodeId(nodeId) {
		if (!expandedNodeIds) {
			return false;
		}
		if (expandedNodeIds.has(nodeId)) {
			return true;
		}
		return equivalentDboObjectIds(nodeId).some((id) => expandedNodeIds?.has(id));
	}

	/**
	 * @param {any} candidate
	 * @returns {boolean}
	 */
	function hasExpandableChildren(candidate) {
		const children = candidate?.children;
		return children === 0 || children === true || (Array.isArray(children) && children.length > 0);
	}

	/**
	 * @param {number} serial
	 */
	async function refreshExpandedNode(serial) {
		loading = true;
		try {
			await onLoadChildren(node, true);
			if (serial === lastRefreshSerial) {
				revision += 1;
			}
		} finally {
			if (serial === lastRefreshSerial) {
				loading = false;
			}
		}
	}

	/**
	 * @param {MouseEvent=} event
	 */
	function selectNode(event) {
		if (node?.tagGroup) {
			setExpanded(!expanded);
			return;
		}
		const id = node?.id ?? '';
		if (id.includes('/') && node?.icon === 'folder') {
			projectFileFolders.add(id);
		}
		if (id && (event?.metaKey || event?.ctrlKey)) {
			// several objects selected together, as in the tree of Eclipse
			toggleTreeSelection(id, selectedId);
			return;
		}
		if (id && event?.shiftKey && selectedId) {
			selectTreeRange(selectedId, id);
			return;
		}
		clearTreeSelection();
		selectedId = event ? clickedNodeId(node) : id;
	}

	/** the menu of an object of the selection acts on all the objects selected, as its right click */
	function selectMenuNode() {
		if (node?.tagGroup) return;
		if (treeSelection.ids.length > 1 && treeSelection.ids.includes(node?.id ?? '')) {
			return;
		}
		selectNode();
	}

	/** the first line of the comment, shown and edited as in the comment column of the Eclipse tree */
	let comment = $derived.by(() => {
		dataSerial;
		revision;
		return typeof node?.comment === 'string' ? node.comment : '';
	});
	/** a JSON native sequence and its XML bridges, a step reading a native step, as the Eclipse tree marks them */
	let nativeJsonMarks = $derived.by(() => {
		dataSerial;
		revision;
		return Array.isArray(node?.nativeJson) ? node.nativeJson.map(String) : [];
	});
	/** the marks of the tree of the Eclipse Studio: accessibility, auto start, undefined symbol, modified */
	let marks = $derived.by(() => {
		dataSerial;
		revision;
		return {
			accessibility: typeof node?.accessibility === 'string' ? node.accessibility : '',
			autoStart: node?.autoStart === true,
			symbolError: node?.symbolError === true,
			modified: node?.modified === true
		};
	});
	/** Diagnostics on the object, and the worst error or warning below it. */
	let problems = $derived.by(() => {
		dataSerial;
		revision;
		return problemMarks(node);
	});
	let editingComment = $state(false);
	let commentValue = $state('');
	let commentBusy = $state(false);
	/** @type {HTMLInputElement | undefined} */
	let commentInput = $state();

	async function editComment() {
		if (!node?.id) {
			return;
		}
		selectedId = node.id;
		commentValue = comment;
		editingComment = true;
		await tick();
		commentInput?.focus();
		commentInput?.select();
	}

	/**
	 * @param {Event} event
	 */
	async function commitComment(event) {
		event.preventDefault();
		if (commentBusy || !editingComment || !node?.id) {
			return;
		}
		const next = commentValue.trim();
		if (next === comment) {
			editingComment = false;
			return;
		}
		commentBusy = true;
		try {
			const result = await call('studio.treeview.Comment', { id: node.id, comment: next });
			if (typeof result?.comment === 'string') {
				node.comment = result.comment;
				revision += 1;
				editingComment = false;
				if (result.changed) {
					await onContextAction?.({
						nodeId: node.id,
						action: { id: 'object.comment' },
						result: { changed: true }
					});
				}
			}
		} finally {
			commentBusy = false;
		}
	}

	function requestRename() {
		if (!canRename || !node?.id) {
			return;
		}
		selectedId = node.id;
		renameTargetId = rowId;
	}

	async function deleteSelectedNode() {
		if (deletingBusy || !node?.id) {
			return;
		}
		if (onTreeAction && treeSelectionOf(node.id).length > 1) {
			// the objects selected together are deleted together
			await onTreeAction('object.delete', node.id);
			return;
		}
		const previousId = node.id;
		const name = objectNameFromId(previousId);
		if (typeof window !== 'undefined' && !window.confirm(`Delete "${name}"?`)) {
			return;
		}
		deletingBusy = true;
		try {
			const result = await removeDbo(previousId);
			if (!result?.done) {
				return;
			}
			renameTargetId = '';
			const nextSelection = parentObjectId(previousId) || parentNode?.id || '';
			if (parentNode) {
				await onLoadChildren(parentNode, true);
			}
			revision += 1;
			selectedId = nextSelection;
			await onMutation?.({
				done: true,
				id: nextSelection,
				selectedId: nextSelection,
				target: previousId,
				position: 'inside',
				source: 'tree',
				payload: {
					type: 'deleteData',
					data: { id: previousId }
				}
			});
		} finally {
			deletingBusy = false;
		}
	}

	/**
	 * @param {Event} event
	 */
	async function commitRename(event) {
		event.preventDefault();
		event.stopPropagation();
		if (renamingBusy || !renaming || !node?.id) {
			return;
		}
		const currentName = objectRenameValue(node);
		const nextName = renameValue.trim();
		if (!nextName || nextName === currentName) {
			renameTargetId = '';
			return;
		}
		renamingBusy = true;
		try {
			let result = await renameDbo(node.id, nextName, onChooseRenameUpdate ? 'ASK' : 'UPDATE_NONE');
			if (result?.ask) {
				const update = await onChooseRenameUpdate?.({
					id: node.id,
					objectType: String(result.objectType ?? 'object'),
					oldName: currentName,
					newName: nextName,
					usages: result.usages
				});
				if (!update) {
					await tick();
					renameInput?.focus();
					return;
				}
				result = await renameDbo(node.id, nextName, update);
			}
			if (!result?.done) {
				await tick();
				renameInput?.focus();
				return;
			}
			const previousId = node.id;
			const nextId = renameObjectId(previousId, nextName, result);
			renameTargetId = '';
			if (parentNode) {
				await onLoadChildren(parentNode, true);
			}
			revision += 1;
			selectedId = nextId;
			await onMutation?.({
				...result,
				done: true,
				id: nextId,
				selectedId: nextId,
				target: previousId,
				position: 'inside',
				source: 'tree',
				payload: {
					type: 'renameData',
					data: { id: previousId }
				}
			});
		} finally {
			renamingBusy = false;
		}
	}

	/**
	 * @param {KeyboardEvent} event
	 */
	function handleRenameKeydown(event) {
		if (event.key === 'Escape') {
			event.preventDefault();
			event.stopPropagation();
			renameTargetId = '';
		}
	}

	/**
	 * @param {string} nodeId
	 * @param {string} target
	 * @returns {boolean}
	 */
	function isAncestorNode(nodeId, target) {
		const folderPrefix = folderTargetPrefix(nodeId);
		return (
			target.startsWith(`${nodeId}.`) ||
			target.startsWith(`${nodeId}:`) ||
			target.startsWith(`${nodeId}/`) ||
			Boolean(folderPrefix && target.startsWith(folderPrefix))
		);
	}

	/**
	 * @param {string} nodeId
	 * @param {string} target
	 * @returns {boolean}
	 */
	function isAncestorSelectionNode(nodeId, target) {
		return equivalentDboObjectIds(target).some((id) => isAncestorNode(nodeId, id));
	}

	/**
	 * @param {string | undefined} nodeId
	 * @param {string | undefined} target
	 * @returns {boolean}
	 */
	function isEquivalentNodeId(nodeId, target) {
		if (!nodeId || !target) {
			return false;
		}
		return equivalentDboObjectIds(target).includes(nodeId);
	}

	/**
	 * Tree folders use ids like `Project:sq` or `Project.sq:Seq:st`, while database
	 * objects below them use qnames like `Project.sq:Seq.st:Step`.
	 * @param {string} nodeId
	 * @returns {string}
	 */
	function folderTargetPrefix(nodeId) {
		const match = nodeId.match(/^(.*):([^:.]+)$/);
		if (!match?.[1] || !match?.[2]) {
			return '';
		}
		return `${match[1]}.${match[2]}:`;
	}

	/**
	 * @param {DragEvent} event
	 */
	async function checkDrop(event) {
		if (node?.tagGroup) {
			event.preventDefault();
			event.stopPropagation();
			dropOver = true;
			const payload = getDboDragPayload(event, $draggedData);
			dropAllowed = payload?.type === 'treeData' && payload.data?.tagScope === node.scope;
			if (event.dataTransfer) event.dataTransfer.dropEffect = dropAllowed ? 'link' : 'none';
			return;
		}
		const sourcePayload = getSourcePickerDragPayload(event, $draggedData);
		if (sourcePayload && node?.id) {
			event.preventDefault();
			event.stopPropagation();
			dropOver = true;
			sourceDropOver = true;
			dropAllowed = true;
			dropAction = 'copy';
			dropIndicator = 'inside';
			if (event.dataTransfer) {
				event.dataTransfer.dropEffect = 'copy';
			}
			return;
		}
		const payload = getDboDragPayload(event, $draggedData);
		const target = getTreeDropTarget(event);
		if (
			!payload ||
			!target?.target ||
			isOwnNodePayload(payload) ||
			isNoopTreeMoveTarget(payload, target)
		) {
			resetDrop();
			dropAllowed = false;
			return;
		}
		event.preventDefault();
		event.stopPropagation();
		dropOver = true;
		dropAction = getDboDropAction(event, payload);
		const nextKey = `${dropAction}:${target.target}:${target.position}:${payload?.data?.id ?? ''}`;
		if (nextKey === dropCheckKey) {
			return;
		}
		dropCheckKey = nextKey;
		let allowed = await canDropDbo({
			payload,
			target: target.target,
			position: target.position,
			dropAction
		});
		let nextIndicator = target.indicator;
		const fallback = getTreeDropFallback(target);
		const canUseFallback = canUseDboDropFallback({
			payload,
			target: target.target,
			position: target.position,
			dropAction,
			fallbackTarget: fallback.fallbackTarget,
			fallbackPosition: fallback.fallbackPosition
		});
		if (!allowed && canUseFallback && target.position === 'inside') {
			allowed = await canDropDbo({
				payload,
				target: fallback.fallbackTarget,
				position: fallback.fallbackPosition ?? 'after',
				dropAction
			});
			if (allowed) {
				nextIndicator = 'after';
			}
		} else if (!allowed && canUseFallback && target.position !== 'inside') {
			allowed = await canDropDbo({
				payload,
				target: fallback.fallbackTarget,
				position: fallback.fallbackPosition ?? 'inside',
				dropAction
			});
		}
		if (dropCheckKey !== nextKey) {
			return;
		}
		dropIndicator = nextIndicator;
		dropAllowed = allowed;
	}

	function resetDrop() {
		dropOver = false;
		dropAllowed = false;
		sourceDropOver = false;
		dropIndicator = 'inside';
		dropCheckKey = '';
	}

	function projectChildren() {
		projectedChildren = Array.isArray(node?.children) ? [...node.children] : [];
	}

	function clearChildrenProjection() {
		projectedChildren = null;
		revision += 1;
	}

	/**
	 * @param {DragEvent} event
	 */
	async function handleDrop(event) {
		if (node?.tagGroup) {
			event.preventDefault();
			event.stopPropagation();
			resetDrop();
			await onTagDrop?.(node, getDboDragPayload(event, $draggedData), event.shiftKey);
			$draggedData = undefined;
			return;
		}
		event.preventDefault();
		event.stopPropagation();
		const sourcePayload = getSourcePickerDragPayload(event, $draggedData);
		if (sourcePayload && node?.id) {
			resetDrop();
			selectedId = node.id;
			await onSourceDrop?.(node.id, sourcePayload);
			$draggedData = undefined;
			return;
		}
		const payload = getDboDragPayload(event, $draggedData);
		const target = getTreeDropTarget(event);
		const action = /** @type {import('./dnd').DropAction} */ (
			dropAction === 'none' ? getDboDropAction(event, payload) : dropAction
		);
		resetDrop();
		if (
			!payload ||
			!target?.target ||
			action === 'none' ||
			isOwnNodePayload(payload) ||
			isNoopTreeMoveTarget(payload, target)
		) {
			return;
		}
		let handled = false;
		const fallback = getUsableTreeDropFallback(payload, target, action);
		const pending = beginOptimisticPaletteDrop(payload, target, fallback);
		onMutationBusyChange?.(true);
		try {
			if (pending) {
				await tick();
			}
			const result = await performDboDrop({
				payload,
				target: target.target,
				position: target.position,
				dropAction: action,
				...fallback
			});
			if (result?.done) {
				if (pending) {
					result.pendingId = pending.id;
				}
				keepMutationParentsExpanded(result);
				if (result.position === 'inside') {
					setExpanded(true);
				}
				if (result.selectedId) {
					selectedId = result.selectedId;
				}
				if (onMutation) {
					const projection = projectionContext(result.parentId, result.position);
					await onMutation(
						{ ...result, source: 'tree' },
						{
							targetParentNode: projection.parent,
							projectTargetParent: projection.project,
							clearTargetProjection: projection.clear,
							projectPendingParent:
								pending && pending.parent !== projection.parent ? pending.project : undefined
						}
					);
				} else {
					rollbackOptimisticPaletteDrop(pending);
					const refreshNode = result.position === 'inside' ? node : parentNode;
					if (refreshNode) {
						await onLoadChildren(refreshNode, true);
						revision += 1;
					}
				}
				handled = true;
			}
		} finally {
			if (!handled) {
				rollbackOptimisticPaletteDrop(pending);
			}
			onMutationBusyChange?.(false, handled);
			$draggedData = undefined;
		}
	}

	/**
	 * Project source-backed frontend palette drops before the engine finishes
	 * mutation/generation. The engine response remains authoritative and
	 * replaces this temporary id; refused calls roll it back.
	 * @param {import('./dnd').DboDragPayload} payload
	 * @param {{ target: string, position: import('./dnd').DropPosition }} target
	 * @param {{ fallbackTarget?: string, fallbackPosition?: import('./dnd').DropPosition }} fallback
	 */
	function beginOptimisticPaletteDrop(payload, target, fallback) {
		if (payload?.type !== 'paletteData' || payload.data?.type !== 'FrontendBlock') {
			return null;
		}
		let effectiveTarget = target.target;
		let effectivePosition = target.position;
		let context = projectionContext('', effectivePosition);
		if (
			(!context.parent || !Array.isArray(context.parent.children) || !context.project) &&
			fallback?.fallbackTarget &&
			fallback.fallbackPosition
		) {
			effectiveTarget = fallback.fallbackTarget;
			effectivePosition = fallback.fallbackPosition;
			context = projectionContext('', effectivePosition);
		}
		if (!context.parent || !Array.isArray(context.parent.children) || !context.project) {
			return null;
		}
		const id = `${context.parent.id}.__pending_${Date.now()}_${Math.random().toString(36).slice(2)}`;
		const applied = applyProjectedTreeMutation(
			[context.parent],
			{
				done: true,
				optimistic: true,
				selectedId: id,
				parentId: context.parent.id,
				target: effectiveTarget,
				position: effectivePosition,
				payload
			},
			isEquivalentNodeId
		);
		if (!applied) {
			return null;
		}
		context.project();
		return { id, parent: context.parent, project: context.project };
	}

	/** @param {{ id: string, parent: any, project: () => void } | null} pending */
	function rollbackOptimisticPaletteDrop(pending) {
		if (!pending || !removeProjectedTreeNode([pending.parent], pending.id, isEquivalentNodeId)) {
			return;
		}
		pending.project();
	}

	/**
	 * Resolve the visual parent from the authoritative parent id first. This
	 * matters when the engine retargets an inside drop to a sibling insertion.
	 * @param {string | undefined} parentId
	 * @param {import('./dnd').DropPosition | undefined} position
	 */
	function projectionContext(parentId, position) {
		if (parentId && isEquivalentNodeId(node?.id, parentId)) {
			return { parent: node, project: projectChildren, clear: clearChildrenProjection };
		}
		if (parentId && isEquivalentNodeId(parentNode?.id, parentId)) {
			return {
				parent: parentNode,
				project: projectParentChildren,
				clear: clearParentProjection
			};
		}
		return position === 'inside'
			? { parent: node, project: projectChildren, clear: clearChildrenProjection }
			: { parent: parentNode, project: projectParentChildren, clear: clearParentProjection };
	}

	/**
	 * @param {import('./dnd').DboDropResult} mutation
	 */
	function keepMutationParentsExpanded(mutation) {
		const ids = mutationDboContextIds(mutation);
		if (onKeepExpanded) {
			onKeepExpanded(ids);
			return;
		}
		for (const id of ids) {
			expandedNodeIds?.add(id);
		}
	}

	/**
	 * @param {DragEvent} event
	 */
	function handleDragStart(event) {
		if (!draggableNode || !node?.id) {
			return;
		}
		const treeData = {
			type: 'treeData',
			data: {
				id: node.id,
				classname: node.classname ?? '',
				tagId: node.tagId,
				tagScope: node.tagScope
			},
			options: {}
		};
		event.dataTransfer?.setData('text/plain', JSON.stringify(treeData));
		event.dataTransfer?.setData('treedata', JSON.stringify(treeData));
		if (event.dataTransfer) {
			event.dataTransfer.effectAllowed = 'copyMove';
		}
		$draggedData = treeData;
	}

	function handleDragEnd() {
		$draggedData = undefined;
		resetDrop();
	}

	/**
	 * @returns {string}
	 */
	function currentDropLabel() {
		if (sourceDropOver) {
			return `Use source for ${label}`;
		}
		const action = dropAction === 'copy' ? 'Copy' : dropAction === 'move' ? 'Move' : 'Drop';
		if (!isIfStep(node) || dropIndicator === 'before') {
			return `${action} ${dropIndicator} ${label}`;
		}
		const placement = dropLabel({
			position: /** @type {'inside' | 'before' | 'after'} */ (dropIndicator),
			step: node
		});
		return actionDropLabel(action, placement);
	}

	/**
	 * @param {string} action
	 * @param {string} placement
	 * @returns {string}
	 */
	function actionDropLabel(action, placement) {
		if (placement.startsWith('Drop ')) {
			return `${action} ${placement.slice(5)}`;
		}
		if (placement.startsWith('Inside ')) {
			return `${action} inside ${placement.slice(7)}`;
		}
		if (placement.startsWith('Before ')) {
			return `${action} before ${placement.slice(7)}`;
		}
		if (placement.startsWith('After ')) {
			return `${action} after ${placement.slice(6)}`;
		}
		return `${action} ${placement.toLowerCase()}`;
	}

	/**
	 * @param {DragEvent} event
	 * @returns {{ target: string, position: import('./dnd').DropPosition, indicator: 'inside' | 'before' | 'after' } | null}
	 */
	function getTreeDropTarget(event) {
		if (!node?.id) {
			return null;
		}
		let position = /** @type {import('./dnd').DropPosition} */ ('inside');
		let target = node.id;
		let indicator = /** @type {'inside' | 'before' | 'after'} */ ('inside');
		if (rowElement && parentNode?.id) {
			const rect = rowElement.getBoundingClientRect();
			const y = event.clientY - rect.top;
			// an object without children can take some, as an empty event or sequence: the engine tells
			// it, and the drop inside an object that takes none goes after it
			const rowPosition = treeRowDropPosition(y, rect.height, true);
			if (rowPosition === 'before') {
				position = 'before';
				indicator = 'before';
			} else if (rowPosition === 'after') {
				position = 'after';
				target = node.id;
				indicator = 'after';
			}
		}
		return { target, position, indicator };
	}

	/**
	 * @param {{ position: import('./dnd').DropPosition } | null} target
	 * @returns {{ fallbackTarget?: string, fallbackPosition?: import('./dnd').DropPosition }}
	 */
	function getTreeDropFallback(target) {
		if (!target || !parentNode?.id) {
			return {};
		}
		if (target.position === 'inside') {
			return { fallbackTarget: node.id, fallbackPosition: 'after' };
		}
		return { fallbackTarget: parentNode.id, fallbackPosition: 'inside' };
	}

	/**
	 * @param {import('./dnd').DboDragPayload} payload
	 * @param {{ target: string, position: import('./dnd').DropPosition }} target
	 * @param {import('./dnd').DropAction} action
	 * @returns {{ fallbackTarget?: string, fallbackPosition?: import('./dnd').DropPosition }}
	 */
	function getUsableTreeDropFallback(payload, target, action) {
		const fallback = getTreeDropFallback(target);
		return canUseDboDropFallback({
			payload,
			target: target.target,
			position: target.position,
			dropAction: action,
			fallbackTarget: fallback.fallbackTarget,
			fallbackPosition: fallback.fallbackPosition
		})
			? fallback
			: {};
	}

	/**
	 * @param {import('./dnd').DboDragPayload | undefined} payload
	 * @returns {boolean}
	 */
	function isOwnNodePayload(payload) {
		return Boolean(
			payload?.type === 'treeData' &&
			payload.data?.id &&
			node?.id &&
			isEquivalentNodeId(node.id, payload.data.id)
		);
	}

	/**
	 * @param {import('./dnd').DboDragPayload | undefined} payload
	 * @param {{ target: string, position: import('./dnd').DropPosition } | null} target
	 * @returns {boolean}
	 */
	function isNoopTreeMoveTarget(payload, target) {
		if (!target || !Array.isArray(parentNode?.children)) {
			return false;
		}
		return isNoopSiblingMove({
			payload,
			target: target.target,
			position: target.position,
			sourceSiblingIds: parentNode.children.map((child) => child?.id).filter(Boolean)
		});
	}

	/**
	 * @param {string} id
	 * @returns {boolean}
	 */
	function isDraggableNode(id) {
		// the files of a project, as `Project//path`, are not objects
		if (!id || !id.includes('.') || id.includes('/')) {
			return false;
		}
		const folderMatch = id.match(/:([a-z]{2,4})$/);
		return !folderMatch || !folderTypeIds.has(folderMatch[1]);
	}

	/**
	 * @param {string} id
	 * @returns {boolean}
	 */
	function isFolderNode(id) {
		return isFolderId(id);
	}

	/**
	 * @param {any} candidate
	 * @returns {boolean}
	 */
	function isFlowContextNode(candidate) {
		const id = String(candidate?.id ?? '');
		const classname = String(candidate?.classname ?? '');
		return (
			classname === 'Flow' ||
			classname === 'FlowEngine' ||
			classname === 'FlowVirtualObject' ||
			id.includes('.frontends') ||
			id.endsWith('.flow') ||
			id.includes('.flow.')
		);
	}

	/**
	 * @param {import('./treeDiff.svelte.js').TreeChange} change
	 * @returns {string}
	 */
	function diffTitle(change) {
		const since = `since ${treeDiff.ref}`;
		if (change.status === 'added') {
			return `Added ${since}`;
		}
		const parts = [];
		if (change.oldName) {
			parts.push(`renamed from ${change.oldName}`);
		}
		if (change.moved) {
			parts.push('moved');
		}
		const count = change.properties?.length ?? 0;
		if (count) {
			parts.push(`${count} propert${count > 1 ? 'ies' : 'y'} changed`);
		}
		return `Modified ${since}: ${parts.join(', ')}`;
	}
</script>

{#if !hiddenByDiff}
	<div
		class="studio-tree-node"
		role="treeitem"
		aria-selected={selected}
		aria-expanded={isBranch ? expanded : undefined}
		data-row-id={rowId}
		data-enabled={node?.enabled}
	>
		<div
			bind:this={rowElement}
			role="presentation"
			oncontextmenu={openContextMenu}
			draggable={draggableNode}
			ondragstart={handleDragStart}
			ondragend={handleDragEnd}
			ondragenter={checkDrop}
			ondragover={checkDrop}
			ondragleave={resetDrop}
			ondrop={handleDrop}
			data-debug-paused={debugPaused ? 'true' : undefined}
			class:studio-tree-node__row--paused={debugPaused}
			class:studio-tree-node__row--selected={selected}
			class:studio-tree-node__row--multi={Boolean(node?.id && treeSelection.ids.includes(node.id))}
			class:studio-tree-node__row--drop={dropOver && dropAllowed}
			class:studio-tree-node__row--drop-denied={dropOver && !dropAllowed}
			class:studio-tree-node__row--drop-before={dropOver &&
				dropAllowed &&
				dropIndicator === 'before'}
			class:studio-tree-node__row--drop-after={dropOver && dropAllowed && dropIndicator === 'after'}
			class:studio-tree-node__row--drop-inside={dropOver &&
				dropAllowed &&
				dropIndicator === 'inside'}
			class:studio-tree-node__row--pending={Boolean(node?.pending)}
			class:studio-tree-node__row--disabled={disabled}
			class:studio-tree-node__row--unreachable={unreachable}
			class:studio-tree-node__row--closed={closedProject}
			class:studio-tree-node__row--folder={folderNode}
			class="studio-tree-node__row"
			style:padding-left={paddingLeft}
			title={availabilityTitle}
		>
			<span class="studio-tree-node__toggle">
				{#if isBranch}
					<button
						type="button"
						data-node-id={node?.id}
						class:studio-tree-node__toggle-button--open={expanded}
						class="studio-tree-node__toggle-button"
						aria-label={expanded ? 'Collapse' : 'Expand'}
						onclick={(event) => toggleExpanded(event)}
						disabled={loading}
					>
						<Ico icon={loading ? 'mdi:sync' : 'mdi:chevron-right'} size={4} />
					</button>
				{/if}
			</span>
			{#if node?.debugTarget}
				{#key node.debugTarget.url}<StudioTreeDebugTarget target={node.debugTarget} />{/key}
			{/if}
			{#if renaming}
				<form
					data-node-id={node?.id}
					class="studio-tree-node__content studio-tree-node__content--rename"
					onsubmit={commitRename}
				>
					<span class="studio-tree-node__icon" class:studio-tree-node__icon--glyph={glyph}>
						{#if typeof icon === 'string' && icon.includes('?')}
							<AutoSvg class="h-4 w-4" fill="currentColor" src="{getUrl()}{icon}" alt="" />
						{:else if iconify}
							<Ico icon={iconify} size={4} />
						{:else if icon == 'file'}
							<Ico icon="mdi:file-document-box-outline" size={4} />
						{:else if icon == 'folder'}
							<Ico icon="mdi:folder-outline" size={4} />
						{:else}
							<Ico icon="convertigo:logo" size={4} />
						{/if}
					</span>
					<input
						bind:this={renameInput}
						bind:value={renameValue}
						class="studio-tree-node__rename"
						aria-label="Rename object"
						disabled={renamingBusy}
						onblur={commitRename}
						onkeydown={handleRenameKeydown}
					/>
				</form>
			{:else if editingComment}
				<form
					data-node-id={node?.id}
					class="studio-tree-node__content studio-tree-node__content--rename"
					onsubmit={commitComment}
				>
					<span class="studio-tree-node__label">{label}</span>
					<input
						bind:this={commentInput}
						bind:value={commentValue}
						class="studio-tree-node__rename studio-tree-node__comment-input"
						aria-label="Comment"
						placeholder="Comment"
						disabled={commentBusy}
						onblur={commitComment}
						onkeydown={(event) => {
							if (event.key === 'Escape') {
								event.preventDefault();
								editingComment = false;
							}
						}}
					/>
				</form>
			{:else}
				<button
					type="button"
					data-node-id={node?.id}
					class="studio-tree-node__content"
					onclick={selectNode}
					ondblclick={(event) =>
						closedProject
							? onTreeAction?.('project.open', node.id)
							: // what the object opens, as a double-click in the tree of the Eclipse Studio
								onTreeAction && node?.open
								? onTreeAction(node.open, node.id)
								: toggleExpanded(event)}
				>
					<span class="studio-tree-node__icon" class:studio-tree-node__icon--glyph={glyph}>
						{#if typeof icon === 'string' && icon.includes('?')}
							<AutoSvg class="h-4 w-4" fill="currentColor" src="{getUrl()}{icon}" alt="" />
						{:else if iconify}
							<Ico icon={iconify} size={4} />
						{:else if icon == 'file'}
							<Ico icon="mdi:file-document-box-outline" size={4} />
						{:else if icon == 'folder'}
							<Ico icon="mdi:folder-outline" size={4} />
						{:else}
							<Ico icon="convertigo:logo" size={4} />
						{/if}
						{#if defaultOf}
							<span class="studio-tree-node__default" aria-label={defaultOf}></span>
						{/if}
					</span>
					{#if debugPaused}<span
							class="studio-tree-node__pause"
							title="Paused block"
							aria-hidden="true"
						>
							▶
						</span>{/if}
					<span
						class="studio-tree-node__label"
						class:studio-tree-node__label--added={change?.status === 'added'}
						class:studio-tree-node__label--changed={change?.status === 'modified'}
						class:studio-tree-node__label--modified={marks.modified}
						class:studio-tree-node__label--error={marks.symbolError}
						style:color={node.tagGroup ? node.presentation?.color : undefined}
						title={[
							marks.modified ? `${label} — Modified, not saved` : '',
							projectNode && node.yamlFormat ? `YAML format: ${node.yamlFormat}` : ''
						]
							.filter(Boolean)
							.join(' · ') || undefined}
					>
						{label}
					</span>
					{#if node.tagGroup}
						<span class="text-xs opacity-70">({tagGroupCount})</span>
					{/if}
					{#each tags as tag (tag.id)}
						<span
							class="studio-tree-tag"
							title={`${tag.label} · ${tag.id}`}
							style:border-color={tag.presentation?.color ?? 'currentColor'}
						>
							{tag.label}
						</span>
					{/each}
					{#if marks.accessibility === 'Private' || marks.accessibility === 'Hidden' || marks.autoStart || marks.symbolError || problems.severity}
						<span class="studio-tree-node__marks">
							{#if marks.symbolError}
								<span class="studio-tree-node__mark--error" title="Undefined global symbol">
									<Ico icon="mdi:alert-circle-outline" size={3} />
								</span>
							{/if}
							{#if problems.severity}
								<span
									class={{
										'studio-tree-node__mark--error': problems.severity === 'error',
										'studio-tree-node__mark--warning': problems.severity === 'warning',
										'studio-tree-node__mark--info': problems.severity === 'info'
									}}
									title={problems.title}
									data-problem={problems.severity}
								>
									<Ico icon={PROBLEM_ICONS[problems.severity]} size={3} />
								</span>
							{/if}
							{#if marks.accessibility === 'Private'}
								<span title="Private"><Ico icon="mdi:lock-outline" size={3} /></span>
							{:else if marks.accessibility === 'Hidden'}
								<span title="Hidden"><Ico icon="mdi:eye-off-outline" size={3} /></span>
							{/if}
							{#if marks.autoStart}
								<span title="Starts with the project">
									<Ico icon="mdi:lightbulb-on-outline" size={3} />
								</span>
							{/if}
						</span>
					{/if}
					{#if merge}
						{#if mergeConflicts.length}
							<span
								class={[
									'studio-tree-node__diff',
									mergeUnresolved
										? 'studio-tree-node__diff--conflict'
										: 'studio-tree-node__diff--resolved'
								]}
								title={mergeConflicts
									.map(
										(conflict) =>
											`${conflict.label ?? conflict.description}${conflict.resolution ? `: ${conflict.resolution}` : ''}`
									)
									.join('\n')}
							>
								{mergeUnresolved ? 'C' : '✓'}
							</span>
						{:else if mergeChange}
							<span
								class={[
									'studio-tree-node__diff',
									`studio-tree-node__diff--${mergeChange.status === 'removed' ? 'removed' : mergeChange.status === 'added' ? 'added' : 'modified'}`
								]}
								title="{mergeChange.status === 'removed'
									? 'Removed'
									: mergeChange.status === 'moved'
										? 'Moved'
										: 'Changed'} by them{mergeChange.properties?.length
									? `: ${mergeChange.properties.join(', ')}`
									: ''}"
							>
								{mergeChange.status === 'removed' ? 'D' : 'M'}
							</span>
						{:else if merge.ancestors[node?.id ?? '']}
							<span
								class="studio-tree-node__diff-dot studio-tree-node__diff-dot--conflict"
								title="Holds objects merged"
							></span>
						{/if}
					{:else if change}
						<span
							class={['studio-tree-node__diff', `studio-tree-node__diff--${change.status}`]}
							title={diffTitle(change)}
						>
							{change.status === 'added'
								? 'A'
								: change.oldName && !change.properties?.length
									? 'R'
									: 'M'}
						</span>
					{:else if holdsChange}
						<span class="studio-tree-node__diff-dot" title="Holds changes since {treeDiff.ref}"
						></span>
					{/if}
					{#if agentMark}
						<span
							class={['studio-tree-node__agent-mark', `studio-tree-node__agent-mark--${agentMark}`]}
							title={agentMark === 'self'
								? 'Changed by the agent of the Assistant'
								: 'Holds objects the agent of the Assistant changed'}
						></span>
					{/if}
					{#each nativeJsonMarks as mark (mark)}
						<span
							class="studio-tree-node__native"
							title={mark.startsWith('JSON native')
								? 'A JSON native sequence: it runs as JSON and its native steps build no XML'
								: mark.startsWith('XML view')
									? 'Reads the XML view of native steps, built at its first read'
									: 'Reads the JSON of steps by a JSON path, without XML'}
						>
							[{mark}]
						</span>
					{/each}
					{#if comment}
						<span class="studio-tree-node__comment" title={comment}>// {comment}</span>
					{/if}
					{#if gitDecoration}
						<span
							class="studio-tree-node__git"
							title="Git branch {gitDecoration.branch}{gitDecoration.changes
								? `, ${gitDecoration.changes} changed file${gitDecoration.changes > 1 ? 's' : ''}`
								: ''}"
						>
							{gitDecoration.branch}{gitDecoration.changes ? ' *' : ''}{gitDecoration.ahead
								? ` ↑${gitDecoration.ahead}`
								: ''}{gitDecoration.behind ? ` ↓${gitDecoration.behind}` : ''}
						</span>
					{/if}
				</button>
			{/if}
			{#if problems.below}
				<svelte:element
					this={problems.belowId ? 'button' : 'span'}
					role={problems.belowId ? 'button' : 'img'}
					type={problems.belowId ? 'button' : undefined}
					class={[
						'studio-tree-node__mark--below',
						problems.below === 'error'
							? 'studio-tree-node__mark--error'
							: 'studio-tree-node__mark--warning'
					]}
					title={problems.belowTitle}
					data-problem-below={problems.below}
					onclick={problems.belowId ? () => onRevealTarget?.(problems.belowId) : undefined}
				>
					<Ico icon={PROBLEM_ICONS[problems.below]} size={3} />
				</svelte:element>
			{/if}
			{#if showSelectedActions}
				<div class="studio-tree-node__actions">
					<StudioTreeActionMenu
						nodeId={node.id}
						tagGroup={Boolean(node.tagGroup)}
						tagScope={node.tagScope ?? node.scope}
						canManageTags={canManageTags?.(node) ?? false}
						canCreateTagFromReferences={Boolean(
							canManageTags?.(node) && treeSelectionOf(node.id).length === 1
						)}
						{tagsGrouped}
						{tagsDisplayed}
						{onToggleTagGrouping}
						{onToggleTagDisplay}
						onManageTags={(fromReferences) => onManageTags?.(node, fromReferences)}
						{label}
						{canRename}
						canDelete={draggableNode}
						canCopy={Boolean(onTreeAction && draggableNode)}
						canPaste={Boolean(onTreeAction && !closedProject && canPasteInto?.(node.id))}
						isProject={Boolean(onTreeAction && projectNode)}
						yamlFormat={node.yamlFormat}
						closed={closedProject}
						contextRequest={contextMenuRequest}
						fileKind={!onTreeAction || !node.id.includes('/')
							? ''
							: /^[^/]+\/$/.test(node.id)
								? 'root'
								: node.icon === 'folder'
									? 'folder'
									: 'file'}
						enabledState={onTreeAction &&
						draggableNode &&
						node?.enableAble &&
						typeof node?.enabled === 'boolean'
							? node.enabled
							: undefined}
						deleting={deletingBusy}
						canShowInFrontend={canShowInFrontend?.(node.id) ?? false}
						canRevealInPalette={canRevealInPalette?.(node.id) ?? false}
						canRevealDefinition={canRevealBlockDefinition?.(node.id) ?? false}
						onSelectNode={selectMenuNode}
						onRename={requestRename}
						onEditComment={draggableNode && !projectNode ? editComment : undefined}
						onDelete={deleteSelectedNode}
						onShowInFrontend={() => onShowInFrontend?.(node.id)}
						onRevealInPalette={() => onRevealInPalette?.(node.id)}
						onRevealDefinition={() => onRevealBlockDefinition?.(node.id)}
						{onRevealTarget}
						onOpenSource={() => onOpenSource?.(node.id)}
						{onContextAction}
						{onContextActionStart}
						onTreeAction={(action) => onTreeAction?.(action, node.id)}
					/>
				</div>
			{/if}
			{#if dropOver}
				<span
					class="studio-tree-node__drop-label"
					class:studio-tree-node__drop-label--denied={!dropAllowed}
					title={dropAllowed ? currentDropLabel() : 'Not allowed'}
				>
					{dropAllowed ? currentDropLabel() : 'Not allowed'}
				</span>
			{/if}
		</div>

		{#if expanded && (children.length || ghosts.length || mergeGhosts.length || agentGhosts.length)}
			<div
				class="studio-tree-node__children"
				role="group"
				style:--tree-guide-left={childrenGuideLeft}
			>
				{#each children as child (child.rowId ?? child.id ?? child.name)}
					<StudioTreeNode
						node={child}
						occurrencePrefix={node.rowId && !node.tagGroup ? `${rowId}/` : occurrencePrefix}
						{onTagDrop}
						{onManageTags}
						{canManageTags}
						{tagsGrouped}
						{tagsDisplayed}
						{revealRows}
						{onToggleTagGrouping}
						{onToggleTagDisplay}
						currentTagId={node.tagGroup ? node.tagId : ''}
						bind:selectedId
						bind:renameTargetId
						depth={depth + 1}
						parentNode={node.tagGroup ? parentNode : node}
						ancestorDisabled={ancestorDisabled || disabled}
						dataSerial={dataSerial + revision}
						{onLoadChildren}
						{refreshSerial}
						{expandedNodeIds}
						{onSetExpanded}
						{onKeepExpanded}
						{onMutation}
						projectParentChildren={projectChildren}
						clearParentProjection={clearChildrenProjection}
						{onMutationBusyChange}
						{onContextAction}
						{onContextActionStart}
						{canShowInFrontend}
						{onShowInFrontend}
						{canRevealInPalette}
						{onRevealInPalette}
						{canRevealBlockDefinition}
						{onRevealBlockDefinition}
						{onRevealTarget}
						{onOpenSource}
						{onSourceDrop}
						{onTreeAction}
						{canPasteInto}
						{onChooseRenameUpdate}
					/>
				{/each}
				{#each mergeGhosts as ghost ('kind' in ghost ? ghost.id : `${ghost.status}:${ghost.key}`)}
					{@const conflict = 'kind' in ghost}
					<div
						class={[
							'studio-tree-node__row',
							'studio-tree-node__row--ghost',
							!conflict && 'studio-tree-node__row--ghost-added'
						]}
						role="treeitem"
						aria-selected="false"
						style:padding-left={`${(depth + 1) * 0.62 + 0.14}rem`}
						title={conflict
							? `${ghost.type ?? 'Object'} ${ghost.name}: ${ghost.description}`
							: `${ghost.type ?? 'Object'} ${ghost.name}, added by them`}
					>
						<span class="studio-tree-node__toggle"></span>
						<span class="studio-tree-node__content studio-tree-node__content--ghost">
							<span class="studio-tree-node__icon">
								<Ico
									icon={conflict ? 'mdi:alert-circle-outline' : 'mdi:plus-circle-outline'}
									size={4}
								/>
							</span>
							<span class="studio-tree-node__label">{ghost.name}</span>
							<span class="studio-tree-node__ghost-type">{ghost.type ?? ''}</span>
							<span
								class={[
									'studio-tree-node__diff',
									conflict
										? ghost.resolution
											? 'studio-tree-node__diff--resolved'
											: 'studio-tree-node__diff--conflict'
										: 'studio-tree-node__diff--added'
								]}
							>
								{conflict ? (ghost.resolution ? '✓' : 'C') : 'A'}
							</span>
						</span>
					</div>
				{/each}
				{#each agentGhosts as ghost (ghost.serial)}
					<div
						class="studio-tree-node__row studio-tree-node__row--ghost studio-tree-node__row--agent-removed"
						role="treeitem"
						aria-selected="false"
						style:padding-left={`${(depth + 1) * 0.62 + 0.14}rem`}
						title="{ghost.name}, removed by the agent of the Assistant"
					>
						<span class="studio-tree-node__toggle"></span>
						<span class="studio-tree-node__content studio-tree-node__content--ghost">
							<span class="studio-tree-node__icon">
								{#if ghost.icon.includes('?')}
									<AutoSvg
										class="h-4 w-4"
										fill="currentColor"
										src="{getUrl()}{ghost.icon}"
										alt=""
									/>
								{:else}
									<Ico icon="mdi:delete-outline" size={4} />
								{/if}
							</span>
							<span class="studio-tree-node__label">{ghost.name}</span>
						</span>
					</div>
				{/each}
				{#each ghosts as ghost (ghost.id)}
					<div
						class="studio-tree-node__row studio-tree-node__row--ghost"
						role="treeitem"
						aria-selected="false"
						style:padding-left={`${(depth + 1) * 0.62 + 0.14}rem`}
						title="{ghost.type ?? 'Object'} {ghost.name}, removed since {treeDiff.ref}"
					>
						<span class="studio-tree-node__toggle"></span>
						<span class="studio-tree-node__content studio-tree-node__content--ghost">
							<span class="studio-tree-node__icon">
								<Ico icon="mdi:minus-circle-outline" size={4} />
							</span>
							<span class="studio-tree-node__label">{ghost.name}</span>
							<span class="studio-tree-node__ghost-type">{ghost.type ?? ''}</span>
							<span class="studio-tree-node__diff studio-tree-node__diff--removed">D</span>
						</span>
					</div>
				{/each}
			</div>
		{/if}
	</div>
{/if}

<style>
	/* an object an agent of the Assistant touched, and a closed branch holding one */
	.studio-tree-node__agent-mark {
		display: inline-block;
		width: 0.42rem;
		height: 0.42rem;
		flex: none;
		margin-left: 0.3rem;
		border-radius: 999px;
		background: light-dark(#6d4ed6, #a891ff);
	}

	.studio-tree-node__agent-mark--inside {
		border: 1.5px solid light-dark(#6d4ed6, #a891ff);
		background: transparent;
	}

	/* an object the agent removed, shown a moment where it was */
	.studio-tree-node__row--agent-removed {
		overflow: hidden;
		max-height: 1.7rem;
		animation: studio-tree-node-agent-removed 2.6s ease-in forwards;
	}

	.studio-tree-node__row--agent-removed .studio-tree-node__label {
		color: light-dark(#dc2626, #f87171);
		text-decoration: line-through;
	}

	@keyframes studio-tree-node-agent-removed {
		0% {
			background: rgba(239, 68, 68, 0.22);
			box-shadow: inset 3px 0 0 rgb(239, 68, 68);
		}
		55% {
			max-height: 1.7rem;
			opacity: 0.85;
		}
		100% {
			max-height: 0;
			opacity: 0;
			background: transparent;
			box-shadow: inset 3px 0 0 transparent;
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.studio-tree-node__row--agent-removed {
			animation-timing-function: steps(1, end);
		}
	}

	.studio-tree-node__row--paused {
		box-shadow: inset 3px 0 #d97706;
	}
	.studio-tree-node__row--paused:not(.studio-tree-node__row--selected) {
		background: rgb(245 158 11 / 16%);
	}
	.studio-tree-node__pause {
		color: #d97706;
		font-size: 12px;
		flex-shrink: 0;
	}

	.studio-tree-tag {
		border: 1px solid;
		border-left-width: 4px;
		border-radius: 0.3rem;
		padding: 0 0.25rem;
		font-size: 0.65rem;
		color: var(--studio-text-idle);
	}
	.studio-tree-node {
		width: max-content;
		min-width: 100%;
	}

	.studio-tree-node__row {
		position: relative;
		display: grid;
		width: max-content;
		min-width: 100%;
		grid-template-columns: 0.72rem;
		grid-auto-columns: max-content;
		grid-auto-flow: column;
		align-items: center;
		gap: 0.08rem;
		min-height: 1.6rem;
		border: 1px solid transparent;
		border-radius: 0.35rem;
		background: transparent;
		color: var(--studio-text, var(--color-surface-900-100));
		padding-top: 0;
		padding-right: 0.24rem;
		padding-bottom: 0;
		transition:
			background 0.14s ease,
			border-color 0.14s ease,
			color 0.14s ease;
	}

	.studio-tree-node__row:hover {
		background: var(
			--studio-hover-bg,
			color-mix(in oklab, var(--color-primary-500) 9%, transparent)
		);
	}

	.studio-tree-node__row--pending {
		opacity: 0.68;
		animation: studio-tree-pending 0.9s ease-in-out infinite alternate;
	}

	@keyframes studio-tree-pending {
		to {
			opacity: 1;
		}
	}

	/* The selection of a list of Cursor, bordered with the accent */
	.studio-tree-node__row--multi,
	.studio-tree-node__row--multi:hover {
		background: color-mix(in oklab, var(--color-primary-500) 10%, transparent);
		color: var(--studio-text-strong, var(--color-primary-700-300));
	}

	/* the selection, tinted with the accent, as a row of Linear */
	.studio-tree-node__row--selected,
	.studio-tree-node__row--selected:hover {
		background: light-dark(
			color-mix(in oklab, var(--color-primary-500) 16%, white),
			color-mix(in oklab, var(--color-primary-500) 22%, #1c1c1d)
		);
		color: var(--studio-text-strong, var(--color-primary-700-300));
	}

	/* the folders of the objects stay behind the objects */
	.studio-tree-node__row--folder:not(.studio-tree-node__row--selected) {
		color: var(--studio-text-idle, var(--color-surface-600-400));
	}

	/* a disabled or unreachable object keeps its color when selected and hovered, which tint only the background */
	.studio-tree-node__row--disabled,
	.studio-tree-node__row.studio-tree-node__row--disabled:hover {
		color: var(--color-error-500, #dc2626);
	}

	.studio-tree-node__row--unreachable,
	.studio-tree-node__row.studio-tree-node__row--unreachable:hover {
		color: var(--color-warning-500, #ff8c00);
	}

	/* their icons and the ones of the folders follow that color instead of the color of their family */
	.studio-tree-node__row--folder:not(.studio-tree-node__row--selected),
	.studio-tree-node__row--disabled,
	.studio-tree-node__row--unreachable {
		--c8o-icon-color: currentColor;
	}

	.studio-tree-node__row--closed {
		color: color-mix(in oklab, currentColor 55%, transparent);
	}

	.studio-tree-node__row--closed .studio-tree-node__icon {
		filter: grayscale(1);
		opacity: 0.6;
	}

	.studio-tree-node__row--drop {
		border-color: color-mix(in oklab, var(--color-primary-500) 48%, transparent);
		padding-right: 6.6rem;
	}

	.studio-tree-node__row--drop-denied {
		border-color: color-mix(in oklab, var(--color-warning-500) 65%, transparent);
		background: color-mix(in oklab, var(--color-warning-500) 10%, transparent);
		padding-right: 6.6rem;
	}

	.studio-tree-node__row--drop-inside {
		background: color-mix(in oklab, var(--color-primary-500) 20%, transparent);
		box-shadow: inset 0 0 0 1px var(--color-primary-500);
	}

	.studio-tree-node__row--drop-before::before,
	.studio-tree-node__row--drop-after::after {
		position: absolute;
		right: 0.25rem;
		left: var(--tree-drop-line-left, 0.25rem);
		z-index: 2;
		height: 2px;
		border-radius: 999px;
		background: var(--color-primary-500);
		box-shadow: 0 0 0 3px color-mix(in oklab, var(--color-primary-500) 20%, transparent);
		content: '';
	}

	.studio-tree-node__row--drop-before::before {
		top: -2px;
	}

	.studio-tree-node__row--drop-after::after {
		bottom: -2px;
	}

	.studio-tree-node__toggle,
	.studio-tree-node__icon {
		position: relative;
		/* what of its row comes into view with it */
		scroll-margin: 0.4rem 7rem 0.4rem 1.5rem;
		display: grid;
		min-width: 0;
		place-items: center;
	}

	.studio-tree-node__icon--glyph {
		color: #14a7cf;
	}

	.studio-tree-node__label--modified {
		font-style: italic;
	}

	.studio-tree-node__label--error {
		color: var(--color-error-500);
	}

	.studio-tree-node__marks {
		display: inline-flex;
		align-items: center;
		gap: 0.1rem;
		margin-inline-start: 0.2rem;
		color: var(--studio-text-idle);
	}

	.studio-tree-node__marks > span {
		display: inline-grid;
		place-items: center;
	}

	.studio-tree-node__mark--error {
		color: var(--color-error-500);
	}

	.studio-tree-node__mark--warning {
		color: var(--color-warning-500);
	}

	.studio-tree-node__mark--info {
		opacity: 0.75;
	}

	/* the problem of an object below, lighter than one of the object itself */
	.studio-tree-node__mark--below {
		display: grid;
		place-items: center;
		border: 0;
		border-radius: 0.25rem;
		background: transparent;
		margin-inline-start: 0.2rem;
		padding: 0.15rem;
		opacity: 0.6;
	}

	button.studio-tree-node__mark--below {
		cursor: pointer;
	}

	button.studio-tree-node__mark--below:hover,
	button.studio-tree-node__mark--below:focus-visible {
		opacity: 1;
	}

	/* the small green square of the Eclipse Studio, of its color, over the bottom right corner of the icon */
	.studio-tree-node__default {
		position: absolute;
		right: -0.25rem;
		bottom: -0.2rem;
		box-sizing: content-box;
		width: 0.45rem;
		height: 0.45rem;
		border: 1px solid var(--studio-chrome-bg, white);
		border-radius: 1px;
		background: #00bd00;
		pointer-events: none;
	}

	.studio-tree-node__content {
		display: grid;
		min-width: max-content;
		scroll-margin-inline: 1.5rem;
		grid-template-columns: 0.82rem max-content;
		/* the Git decoration of a project follows its label */
		grid-auto-columns: max-content;
		grid-auto-flow: column;
		align-items: center;
		gap: 0.35rem;
		border: 0;
		background: transparent;
		color: inherit;
		padding: 0;
		text-align: left;
	}

	.studio-tree-node__content--rename {
		min-width: 9rem;
	}

	.studio-tree-node__toggle-button {
		display: grid;
		width: 0.72rem;
		height: 0.9rem;
		place-items: center;
		border: 0;
		border-radius: 0.25rem;
		background: transparent;
		color: inherit;
		padding: 0;
		transition:
			background 0.14s ease,
			transform 0.14s ease;
	}

	.studio-tree-node__toggle-button:hover {
		background: color-mix(in oklab, var(--color-surface-300-700) 48%, transparent);
	}

	.studio-tree-node__toggle-button--open {
		transform: rotate(90deg);
	}

	.studio-tree-node__label {
		min-width: max-content;
		white-space: nowrap;
		font-size: 0.8rem;
		font-weight: 400;
	}

	/* the Git mode: the objects changed since a commit, and those removed, where they were */
	.studio-tree-node__label--added {
		color: light-dark(#2e7d32, #81c784);
	}

	.studio-tree-node__label--changed {
		color: light-dark(#b26a00, #e2c08d);
	}

	.studio-tree-node__diff {
		display: inline-grid;
		width: 1rem;
		height: 1rem;
		margin-left: 0.45rem;
		place-items: center;
		border-radius: 0.2rem;
		font-size: 0.62rem;
		font-weight: 800;
	}

	.studio-tree-node__diff--added {
		background: color-mix(in oklab, #2e7d32 20%, transparent);
		color: light-dark(#2e7d32, #81c784);
	}

	.studio-tree-node__diff--modified {
		background: color-mix(in oklab, #e2a23b 22%, transparent);
		color: light-dark(#b26a00, #e2c08d);
	}

	.studio-tree-node__diff--removed {
		background: color-mix(in oklab, #d32f2f 20%, transparent);
		color: light-dark(#c62828, #ef9a9a);
	}

	.studio-tree-node__diff--conflict {
		background: color-mix(in oklab, #d32f2f 28%, transparent);
		color: light-dark(#b71c1c, #ff8a80);
	}

	.studio-tree-node__diff--resolved {
		background: color-mix(in oklab, #2e7d32 20%, transparent);
		color: light-dark(#2e7d32, #81c784);
	}

	.studio-tree-node__row--ghost-added .studio-tree-node__content--ghost {
		color: light-dark(#2e7d32, #81c784);
	}

	.studio-tree-node__row--ghost-added .studio-tree-node__content--ghost .studio-tree-node__label {
		text-decoration: none;
	}

	.studio-tree-node__diff-dot--conflict {
		background: light-dark(#c62828, #ef9a9a);
	}

	.studio-tree-node__diff-dot {
		width: 0.4rem;
		height: 0.4rem;
		margin-left: 0.45rem;
		border-radius: 999px;
		background: light-dark(#b26a00, #e2c08d);
	}

	.studio-tree-node__row--ghost {
		cursor: default;
	}

	.studio-tree-node__content--ghost {
		display: inline-flex;
		align-items: center;
		gap: 0.3rem;
		color: light-dark(#c62828, #ef9a9a);
	}

	.studio-tree-node__content--ghost .studio-tree-node__label {
		text-decoration: line-through;
		opacity: 0.8;
	}

	.studio-tree-node__ghost-type {
		color: var(--studio-text-idle);
		font-size: 0.7rem;
	}

	/* the JSON native marks of the Eclipse tree, beside the name */
	.studio-tree-node__native {
		margin-left: 0.4rem;
		color: var(--studio-text-idle);
		font-size: 0.7rem;
		white-space: nowrap;
	}

	/* the comments in the green of the comments of the code, aligned by the tree */
	.studio-tree-node__comment {
		max-width: 18rem;
		overflow: hidden;
		margin-left: 0.5rem;
		color: light-dark(#3f7f5f, #6a9955);
		font-size: 0.72rem;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.studio-tree-node__comment-input {
		margin-left: 0.4rem;
	}

	.studio-tree-node__git {
		margin-left: 0.4rem;
		color: var(--studio-text-idle);
		font-size: 0.7rem;
		white-space: nowrap;
	}

	.studio-tree-node__actions {
		display: inline-flex;
		align-items: center;
		gap: 0.12rem;
		margin-left: 0.26rem;
	}

	.studio-tree-node__drop-label {
		position: absolute;
		top: 50%;
		right: 0.32rem;
		z-index: 3;
		max-width: 6rem;
		transform: translateY(-50%);
		border: 1px solid color-mix(in oklab, var(--color-primary-500) 52%, transparent);
		border-radius: 999px;
		background: color-mix(in oklab, var(--color-primary-500) 18%, var(--color-surface-50-950));
		color: var(--color-primary-700-300);
		padding: 0.04rem 0.34rem;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		font-size: 0.62rem;
		font-weight: 750;
		letter-spacing: 0;
		pointer-events: none;
	}

	.studio-tree-node__drop-label--denied {
		border-color: color-mix(in oklab, var(--color-warning-500) 60%, transparent);
		background: color-mix(in oklab, var(--color-warning-500) 16%, var(--color-surface-50-950));
		color: var(--color-warning-700-300);
	}

	.studio-tree-node__rename {
		width: min(11rem, 46vw);
		min-width: 0;
		border: 1px solid color-mix(in oklab, var(--color-primary-500) 55%, transparent);
		border-radius: 0.28rem;
		background: var(--color-surface-50-950);
		color: var(--color-surface-950-50);
		padding: 0.08rem 0.32rem;
		font-size: 0.76rem;
		font-weight: 650;
		outline: none;
	}

	.studio-tree-node__rename:focus {
		box-shadow: 0 0 0 2px color-mix(in oklab, var(--color-primary-500) 22%, transparent);
	}

	.studio-tree-node__children {
		position: relative;
		margin-left: 0;
		border-left: 0;
	}

	/* the indent guide of the children, as in the trees of VS Code */
	.studio-tree-node__children::before {
		position: absolute;
		top: 0;
		bottom: 0.2rem;
		left: var(--tree-guide-left);
		width: 1px;
		background: var(--studio-line, var(--color-surface-200-800));
		content: '';
		pointer-events: none;
	}
</style>
