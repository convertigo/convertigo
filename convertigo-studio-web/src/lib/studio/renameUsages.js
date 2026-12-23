/**
 * @typedef {{ file: string, line: number, text: string }} RenameUsage
 * @typedef {{ change: RenameUsage[], unsure: RenameUsage[], other: RenameUsage[] }} RenameUsages
 * @typedef {{ id: string, objectType: string, oldName: string, newName: string, usages?: RenameUsages }} RenameRequest
 */

/**
 * The name the Studio tree gives to a source: a page by its address, a Flow or another source by its name.
 * @param {string} file
 */
export function sourceLabel(file) {
	const route = /\/src\/routes(?:\/(.*))?\/\+(page|layout)\.flow\.svelte$/.exec(file);
	if (route) {
		return `${route[2] === 'page' ? 'Page' : 'Layout'} /${route[1] ?? ''}`;
	}
	const flow = /\/flows\/(.+)\.flow\.(?:js|ts)$/.exec(file);
	return flow ? `Flow ${flow[1]}` : file.replace(/^_flow\//, '');
}

/**
 * The usages by source, one entry for each line.
 * @param {RenameUsage[]} usages
 * @returns {{ file: string, label: string, lines: { line: number, text: string }[] }[]}
 */
export function usagesBySource(usages) {
	/** @type {Map<string, Map<number, string>>} */
	const sources = new Map();
	for (const { file, line, text } of usages ?? []) {
		const lines = sources.get(file) ?? new Map();
		if (!lines.has(line)) lines.set(line, text);
		sources.set(file, lines);
	}
	return [...sources].map(([file, lines]) => ({
		file,
		label: sourceLabel(file),
		lines: [...lines].map(([line, text]) => ({ line, text }))
	}));
}
