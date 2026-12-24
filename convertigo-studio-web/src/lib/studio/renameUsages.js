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

/**
 * @typedef {{ id: string, name: string, type: string, icon: string }} UsageHolder
 * @typedef {{ id: string, file: string, line?: number, text: string, path?: string, sure?: boolean, object?: UsageHolder }} ObjectUsage
 */

/**
 * The usages of an object by what holds them: an object of the data model, or a source with its lines.
 * @param {ObjectUsage[]} usages
 * @returns {{ key: string, id: string, label: string, object?: UsageHolder, lines: ObjectUsage[] }[]}
 */
export function usagesByHolder(usages) {
	/** @type {Map<string, { key: string, id: string, label: string, object?: UsageHolder, lines: ObjectUsage[] }>} */
	const holders = new Map();
	for (const usage of usages ?? []) {
		const key = usage.path ?? usage.file;
		const label = usage.path ? usage.text : sourceLabel(usage.file);
		const holder = holders.get(key) ?? {
			key,
			id: usage.id,
			label,
			object: usage.object,
			lines: []
		};
		if (usage.line) holder.lines.push(usage);
		holders.set(key, holder);
	}
	return [...holders.values()];
}
