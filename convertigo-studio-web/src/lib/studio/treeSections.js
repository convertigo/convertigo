/** By project, the ids of the rows that show what a file describes, by the ids of these files */
const described = new Map();

/**
 * A category takes the label and the icon its provider asks the tree to show.
 * @param {any} node
 */
export function showAsAsked(node) {
	const { label, icon } = node.display ?? {};
	if (label) Object.assign(node, { label, name: label, objectName: label });
	if (icon) node.iconify = icon;
}

/**
 * The categories a provider asks to show under the project keep the ids they have below another object: each row
 * above the place they left tells them in "sections".
 * @param {any} node a row whose children were read
 */
export function placeRows(node) {
	const raised = node.children.filter((child) => child.display?.under);
	if (!node.id?.includes('.')) {
		described.set(
			node.id,
			Object.fromEntries(raised.map((row) => [`${node.id}//${row.display.file}`, row.id]))
		);
	}
	const sections = raised.length ? raised.map((row) => row.id) : (node.sections ?? []);
	for (const child of node.children) {
		const below = sections.filter((id) => id.startsWith(`${child.id}.`));
		// a row read again may have kept those of its previous reading
		if (below.length) child.sections = below;
		else delete child.sections;
	}
}

/**
 * @param {{ id?: string, sections?: string[] } | null | undefined} node
 * @param {string | undefined} target
 * @returns {boolean} whether the target shows under the project instead of below the node
 */
export function inTreeSection(node, target) {
	return Boolean(
		target && node?.sections?.some((id) => target === id || target.startsWith(`${id}.`))
	);
}

/**
 * @param {any} node a file of the project, or another row
 * @returns {string} the id a click on the row selects: the object a file describes, else the row itself
 */
export function clickedNodeId(node) {
	const id = node?.id || '';
	return described.get(id.split('/')[0])?.[id] ?? id;
}

/**
 * @param {string[]} ids the rows to open around a change, as the ids of its objects tell them
 * @param {string[]} sections the ids the tree shows directly under the project
 * @returns {string[]} without the settings the changed object is not shown below
 */
export function shownParentIds(ids, sections) {
	const within = sections.filter((section) =>
		ids.some((id) => id === section || id.startsWith(`${section}.`))
	);
	return ids.filter(
		(id) => !id.includes('.') || !within.some((section) => section.startsWith(`${id}.`))
	);
}
