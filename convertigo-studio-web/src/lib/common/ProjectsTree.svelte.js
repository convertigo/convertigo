import { placeRows, showAsAsked } from '#lib/studio/treeSections.js';
import { call } from '#lib/utils/service.js';

/**
 * @typedef {{ equivalentIds?: (id: string | undefined) => string[], parameters?: () => Record<string, any>,
 *  onChildren?: (id: string, previous: any, children: any[]) => void }} ProjectTreeOptions onChildren: the children
 *  of a node read, with the ones it had, not an array for a node read first
 */

/** The marks of a tree node that studio.treeview.Get writes only when the object has them */
const OPTIONAL_MARKS = [
	'default',
	'comment',
	'autoStart',
	'symbolError',
	'modified',
	'accessibility',
	'enabled',
	'enableAble',
	'open',
	'iconify',
	'renameValue',
	'closed',
	'tags',
	'diagnostics',
	'diagnosticsBelow',
	'diagnosticBelow',
	'display'
];

/**
 * @param {any} node
 * @param {any=} previous
 * @param {ProjectTreeOptions=} options
 */
function normalizeProjectTreeNode(node, previous, options = {}) {
	if (!node || typeof node !== 'object') return node;
	showAsAsked(node);
	if (
		previous &&
		typeof previous === 'object' &&
		(node.rowId ? previous.rowId === node.rowId : shareProjectTreeId(previous.id, node.id, options))
	) {
		const previousChildren = Array.isArray(previous.children) ? previous.children : undefined;
		// the engine only writes the marks an object has: a mark it no longer writes is gone
		for (const mark of OPTIONAL_MARKS) {
			if (!(mark in node)) {
				delete previous[mark];
			}
		}
		Object.assign(previous, node);
		if (Array.isArray(node.children)) {
			previous.children = normalizeProjectTreeChildren(node.children, previousChildren, options);
		} else if (node.children && previousChildren) {
			previous.children = previousChildren;
		}
		node = previous;
	} else if (Array.isArray(node.children)) {
		node.children = normalizeProjectTreeChildren(node.children, undefined, options);
	}
	if (node.name == null && node.label != null) node.name = node.label;
	if (node.label == null && node.name != null) node.label = node.name;
	return node;
}

/**
 * A node the engine wrote again over the node shown: the marks it no longer writes are gone
 * @param {any} previous
 * @param {any} node
 */
function mergeProjectTreeMarks(previous, node) {
	const merged = { ...previous, ...node };
	for (const mark of OPTIONAL_MARKS) {
		if (!(mark in node)) {
			delete merged[mark];
		}
	}
	return merged;
}

/**
 * @param {any} children
 * @param {any[]=} previousChildren
 * @param {ProjectTreeOptions=} options
 */
function normalizeProjectTreeChildren(children, previousChildren = [], options = {}) {
	if (!Array.isArray(children)) return [];
	previousChildren = Array.isArray(previousChildren) ? previousChildren : [];
	const previousById = Object.create(null);
	for (const child of previousChildren) {
		for (const id of child?.rowId ? [child.rowId] : projectTreeEquivalentIds(child?.id, options)) {
			previousById[id] = child;
		}
	}
	return children.map((child) =>
		normalizeProjectTreeNode(
			child,
			findPreviousProjectTreeNode(child, previousById, options),
			options
		)
	);
}

/**
 * Applies one authoritative children response without turning a transient
 * transport/service error into an empty branch. An empty array is a valid
 * server answer; a missing/non-array payload is not.
 *
 * @param {any} node
 * @param {any} children
 * @param {ProjectTreeOptions=} options
 * @returns {boolean}
 */
function applyProjectTreeChildren(node, children, options = {}) {
	if (!node || !Array.isArray(children)) {
		return false;
	}
	const previous = node.children;
	node.children = normalizeProjectTreeChildren(children, previous, options);
	placeRows(node);
	options.onChildren?.(node.id, previous, node.children);
	return true;
}

/**
 * @param {any} child
 * @param {Record<string, any>} previousById
 * @param {ProjectTreeOptions} options
 * @returns {any}
 */
function findPreviousProjectTreeNode(child, previousById, options) {
	for (const id of child?.rowId ? [child.rowId] : projectTreeEquivalentIds(child?.id, options)) {
		if (previousById[id]) {
			return previousById[id];
		}
	}
	return undefined;
}

/**
 * @param {string | undefined} left
 * @param {string | undefined} right
 * @param {ProjectTreeOptions} options
 * @returns {boolean}
 */
function shareProjectTreeId(left, right, options) {
	if (!left || !right) {
		return false;
	}
	return projectTreeEquivalentIds(left, options).some((id) =>
		projectTreeEquivalentIds(right, options).includes(id)
	);
}

/**
 * @param {string | undefined} id
 * @param {ProjectTreeOptions} options
 * @returns {string[]}
 */
function projectTreeEquivalentIds(id, options) {
	const ids = [];
	for (const value of [id, ...(options.equivalentIds?.(id) ?? [])]) {
		if (value && !ids.includes(value)) {
			ids.push(value);
		}
	}
	return ids;
}

/**
 * The children a tree read last, or is reading, by id, as the server answers them without grouping:
 * a lookup, not reactive state.
 * @type {Record<string, Promise<any[] | undefined>>}
 */
const readChildren = Object.create(null);

/**
 * The children of an object a tree read last, or is reading, which another view can take instead of
 * asking for them again; none when no tree read them.
 * @param {string} id
 * @returns {Promise<any[] | undefined> | undefined}
 */
export function readProjectTreeChildren(id) {
	return readChildren[id];
}

/**
 * @param {ProjectTreeOptions=} options
 */
export function createProjectTree(options = {}) {
	/**
	 * Remembers the children of each id a request reads, when they are not grouped by tags.
	 * @param {string[]} ids
	 * @param {Promise<any>} request
	 * @param {(response: any, id: string) => any} childrenOf
	 */
	function rememberChildren(ids, request, childrenOf) {
		if (options.parameters?.()?.tagsGrouped) {
			return;
		}
		for (const id of ids) {
			readChildren[id] = request.then((response) => {
				const children = childrenOf(response, id);
				return Array.isArray(children) ? children : undefined;
			});
		}
	}

	/** @type {any} */
	let rootNode = $state({
		id: 'ROOT',
		name: '',
		children: []
	});

	async function loadRoot() {
		const tree = await call('studio.treeview.Get', options.parameters?.() ?? {});
		applyProjectTreeChildren(rootNode, tree?.children, options);
	}

	async function addProject(project) {
		if (!rootNode.children.some((child) => child.id === project)) {
			rootNode.children.push({ id: project, name: project, children: true });
			await checkChildren(rootNode);
		}
	}

	async function checkChildren(node = rootNode, force = false) {
		/** @type {Record<string, any[]>} */
		let toUpdate = {};
		if (force && node?.id) {
			(toUpdate[node.id] ??= []).push(node);
		} else if (node.children && !Array.isArray(node.children)) {
			(toUpdate[node.id] ??= []).push(node);
		} else if (Array.isArray(node.children)) {
			for (let child of node.children) {
				if (child.children && !Array.isArray(child.children)) {
					(toUpdate[child.id] ??= []).push(child);
				}
			}
		}
		await updateChildren(toUpdate);
	}

	/**
	 * @param {any[]} nodes
	 * @param {boolean=} force
	 */
	async function checkNodes(nodes = [], force = false) {
		/** @type {Record<string, any[]>} */
		let toUpdate = {};
		for (const node of nodes) {
			if (!node?.id) {
				continue;
			}
			if (force || (node.children && !Array.isArray(node.children))) {
				(toUpdate[node.id] ??= []).push(node);
			}
		}
		await updateChildren(toUpdate);
	}

	/**
	 * @param {Record<string, any[]>} toUpdate
	 */
	async function updateChildren(toUpdate) {
		const ids = Object.keys(toUpdate);
		if (ids.length > 0) {
			if (ids.length === 1) {
				const id = ids[0];
				const request = call('studio.treeview.Get', { id, ...options.parameters?.() });
				rememberChildren([id], request, (response) => response?.children);
				const update = await request;
				for (const node of toUpdate[id])
					applyProjectTreeChildren(node, structuredClone(update?.children), options);
			} else {
				const request = call('studio.treeview.Get', {
					ids: JSON.stringify(ids),
					...options.parameters?.()
				});
				rememberChildren(ids, request, (response, id) => response?.[id]);
				const updates = await request;
				for (let id in updates ?? {}) {
					if (toUpdate[id]) {
						for (const node of toUpdate[id])
							applyProjectTreeChildren(node, structuredClone(updates[id]), options);
					}
				}
			}
		}
	}

	/**
	 * Loads the children of a node and of the branches below it toward a descendant with one request,
	 * instead of one request a level: the ids go from the node down, each a child of the previous one.
	 * A level the answer does not give, or which is not found, stays loaded on demand.
	 * @param {any} node
	 * @param {string[]} ids
	 */
	async function checkPath(node, ids) {
		const request = call('studio.treeview.Get', {
			ids: JSON.stringify(ids),
			...options.parameters?.()
		});
		rememberChildren(ids, request, (response, id) => response?.[id]);
		const updates = await request;
		let current = node;
		for (const [index, id] of ids.entries()) {
			if (current?.id !== id || !Array.isArray(updates?.[id])) {
				break;
			}
			applyProjectTreeChildren(current, structuredClone(updates[id]), options);
			current = current.children?.find((/** @type {any} */ child) => child?.id === ids[index + 1]);
		}
		if (!Array.isArray(node.children)) {
			await checkChildren(node);
		}
	}

	function onExpandedChange({ expandedNodes }) {
		for (let node of expandedNodes) {
			checkChildren(node);
		}
	}

	return {
		get rootNode() {
			return rootNode;
		},
		loadRoot,
		addProject,
		checkChildren,
		checkNodes,
		checkPath,
		onExpandedChange
	};
}

export {
	applyProjectTreeChildren,
	mergeProjectTreeMarks,
	normalizeProjectTreeChildren,
	normalizeProjectTreeNode
};
