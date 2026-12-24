import { isFrontendAuthoringNodeId } from './flowAuthoring.js';

/**
 * Apply a successful source-backed frontend mutation to the already loaded
 * client tree. The server remains authoritative and is queried afterwards, but
 * users see the confirmed insertion/reorder without waiting for a complete
 * virtual-tree reconstruction.
 * @param {any[]} roots
 * @param {import('./dnd').DboDropResult} mutation
 * @param {(left: string | undefined, right: string | undefined) => boolean} idsEqual
 * @returns {boolean}
 */
function applyProjectedTreeMutation(roots, mutation, idsEqual) {
	if (
		!mutation?.done ||
		(!mutation.optimistic && !mutation.selectionSourcePath && !mutation.projectedSourcePath) ||
		!mutation.parentId
	) {
		return false;
	}
	if (mutation.pendingId) {
		removeProjectedTreeNode(roots, mutation.pendingId, idsEqual);
	}
	const parent = findTreeNode(roots, mutation.parentId, idsEqual);
	if (!parent || !Array.isArray(parent.children)) {
		return false;
	}

	let child;
	if (mutation.payload?.type === 'treeData') {
		const source = findTreeEntry(roots, mutation.payload.data?.id, idsEqual);
		if (!source?.node || !source.parent || !Array.isArray(source.parent.children)) {
			return false;
		}
		child = source.node;
		source.parent.children.splice(source.parent.children.indexOf(child), 1);
	} else if (mutation.payload?.type === 'paletteData') {
		child = projectedPaletteNode(mutation);
		if (!child?.id) {
			return false;
		}
		const duplicate = findTreeEntry(roots, child.id, idsEqual);
		if (duplicate?.node && duplicate.parent && Array.isArray(duplicate.parent.children)) {
			duplicate.parent.children.splice(duplicate.parent.children.indexOf(duplicate.node), 1);
		}
	} else {
		return false;
	}

	if (mutation.selectedId) {
		child.id = mutation.selectedId;
	}
	const targetIndex = parent.children.findIndex((node) => idsEqual(node?.id, mutation.target));
	const index =
		mutation.position === 'before'
			? Math.max(0, targetIndex)
			: mutation.position === 'after'
				? targetIndex < 0
					? parent.children.length
					: targetIndex + 1
				: parent.children.length;
	parent.children.splice(index, 0, child);
	return true;
}

/** @param {import('./dnd').DboDropResult} mutation */
function projectedPaletteNode(mutation) {
	const data = mutation.payload?.data ?? {};
	const insert = data.insert ?? {};
	const iconify = data.iconify ?? (isIconifyIdentifier(data.icon) ? data.icon : undefined);
	const canContainChildren = Boolean(
		data.canContainChildren ||
		(data.slots && Object.keys(data.slots).length > 0) ||
		(Array.isArray(data.traits) && data.traits.includes('ui.container'))
	);
	const label = String(
		insert.label ?? insert.text ?? data.name ?? mutation.selectionId ?? 'New block'
	);
	return {
		id: mutation.selectedId ?? mutation.id ?? '',
		name: label,
		label,
		// an Iconify icon shows as such: studio.dbo.GetIcon only serves image files
		icon: data.iconFile16 ?? data.iconFile ?? (iconify ? undefined : data.icon) ?? 'folder',
		iconify,
		pending: Boolean(mutation.optimistic),
		children: canContainChildren ? true : false
	};
}

/** @param {unknown} icon */
function isIconifyIdentifier(icon) {
	return typeof icon === 'string' && /^[A-Za-z][A-Za-z0-9_-]*:[A-Za-z0-9_.-]+$/.test(icon);
}

/**
 * Remove a locally projected placeholder without waiting for an authoritative
 * tree reload. Used to roll back a refused mutation and to replace an
 * optimistic node with the id returned by the engine.
 * @param {any[]} roots
 * @param {string | undefined} id
 * @param {(left: string | undefined, right: string | undefined) => boolean} idsEqual
 * @returns {boolean}
 */
function removeProjectedTreeNode(roots, id, idsEqual) {
	const entry = findTreeEntry(roots, id, idsEqual);
	if (!entry?.node || !entry.parent || !Array.isArray(entry.parent.children)) {
		return false;
	}
	entry.parent.children.splice(entry.parent.children.indexOf(entry.node), 1);
	return true;
}

/**
 * @param {any[]} nodes
 * @param {string | undefined} id
 * @param {(left: string | undefined, right: string | undefined) => boolean} idsEqual
 * @returns {any}
 */
function findTreeNode(nodes, id, idsEqual) {
	return findTreeEntry(nodes, id, idsEqual)?.node;
}

/**
 * @param {any[]} nodes
 * @param {string | undefined} id
 * @param {(left: string | undefined, right: string | undefined) => boolean} idsEqual
 * @param {any=} parent
 * @returns {{ node: any, parent: any } | undefined}
 */
function findTreeEntry(nodes, id, idsEqual, parent) {
	for (const node of nodes ?? []) {
		if (idsEqual(node?.id, id)) {
			return { node, parent };
		}
		if (Array.isArray(node?.children)) {
			const found = findTreeEntry(node.children, id, idsEqual, node);
			if (found) {
				return found;
			}
		}
	}
	return undefined;
}

/**
 * Preserve the open subtree when its authoritative identity changes. Works for
 * both native and projected objects; no block kind or source dialect is needed.
 * @param {Set<string>} expanded
 * @param {import('./dnd').DboDropResult} mutation
 * @param {(id: string) => string[]} equivalentIds
 */
function remapExpandedTreeIds(expanded, mutation, equivalentIds) {
	const previousId =
		mutation.previousId ||
		(mutation.payload?.type === 'renameData' ? mutation.payload.data?.id : undefined);
	const nextId = mutation.selectedId || mutation.id;
	if (!mutation.done || !previousId || !nextId || previousId === nextId) return;
	const prefixes = equivalentIds(previousId);
	for (const expandedId of Array.from(expanded)) {
		const prefix = prefixes.find((id) => expandedId === id || expandedId.startsWith(`${id}.`));
		if (prefix) {
			expanded.delete(expandedId);
			for (const id of equivalentIds(nextId)) {
				expanded.add(id + expandedId.slice(prefix.length));
			}
		}
	}
}

/**
 * The source of an object applied in the code editor changes what the tree shows below the object, as the
 * steps of a script. The tree keeps the children it read of a node until that node is read again, and a
 * parent read again only tells that its children have some: every branch read below the object is to
 * read again, the object first. A branch not read yet is read when it opens. So does a property of an object of a
 * page: the content of a loop names its item as the loop does.
 * @param {any[]} roots
 * @param {import('./dnd').DboDropResult | null | undefined} mutation
 * @param {(left: string | undefined, right: string | undefined) => boolean} idsEqual
 * @returns {string[]} the ids of these branches, none for another change
 */
function changedBranchIds(roots, mutation, idsEqual) {
	const type = mutation?.payload?.type;
	const id = mutation?.id || mutation?.selectedId;
	if (type !== 'sourceData' && !(type === 'propertyData' && isFrontendAuthoringNodeId(id))) {
		return [];
	}
	return loadedBranchIds(roots, id, idsEqual);
}

/**
 * @param {any[]} roots
 * @param {string | undefined} target
 * @param {Parameters<typeof changedBranchIds>[2]} idsEqual
 * @returns {string[]}
 */
function loadedBranchIds(roots, target, idsEqual) {
	if (!target) return [];
	/** @type {string[]} */
	const ids = [];
	/**
	 * @param {any[]} nodes
	 * @param {boolean} below whether the nodes are below the object
	 */
	const visit = (nodes, below) => {
		for (const node of nodes) {
			if (!Array.isArray(node?.children)) {
				continue;
			}
			const inBranch = below || (!node.tagGroup && idsEqual(node.id, target));
			if (inBranch && !ids.includes(node.id)) {
				ids.push(node.id);
			}
			visit(node.children, inBranch);
		}
	};
	visit(roots ?? [], false);
	return ids;
}

export {
	changedBranchIds,
	applyProjectedTreeMutation,
	loadedBranchIds,
	removeProjectedTreeNode,
	remapExpandedTreeIds
};
