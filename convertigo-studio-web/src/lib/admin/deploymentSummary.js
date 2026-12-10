/**
 * The labels of the project statuses told by a deployment.
 * @type {Record<string, string>}
 */
export const deploymentLabels = {
	skipped: 'Skipped',
	pending: 'Waiting',
	installing: 'Installing',
	loading: 'Loading',
	deployed: 'Deployed',
	failed: 'Failed',
	installed: 'Installed, not finalized',
	interrupted: 'Interrupted',
	not_attempted: 'Not attempted'
};

/**
 * The summary groups, in display order: the projects to look at first.
 * @type {{ key: string, label: string, statuses: string[], alert?: boolean }[]}
 */
const groups = [
	{
		key: 'stopped',
		label: 'Failed or stopped',
		statuses: ['failed', 'installed', 'interrupted', 'not_attempted'],
		alert: true
	},
	{ key: 'done', label: 'Done', statuses: ['deployed'] },
	{ key: 'running', label: 'In progress', statuses: ['installing', 'loading'] },
	{ key: 'waiting', label: 'Waiting', statuses: ['pending'] },
	{ key: 'skipped', label: 'Skipped', statuses: ['skipped'] }
];

/**
 * The projects of a deployment gathered by progress, empty groups left out. A group holding
 * several statuses tells the projects of each one.
 * @param {{ name: string, status: string }[]} projects
 * @returns {{ key: string, label: string, alert: boolean, count: number, text: string }[]}
 */
export function deploymentSummary(projects) {
	/** @type {Record<string, string[]>} */
	const byStatus = {};
	for (const { name, status } of projects) (byStatus[status] ??= []).push(name);
	const known = groups.flatMap((group) => group.statuses);
	const others = Object.keys(byStatus)
		.filter((status) => !known.includes(status))
		.map((status) => ({
			key: status,
			label: deploymentLabels[status] ?? status,
			statuses: [status],
			alert: false
		}));
	return [...groups, ...others].flatMap(({ key, label, statuses, alert = false }) => {
		const found = statuses.filter((status) => byStatus[status]);
		if (!found.length) return [];
		const names = (status) => byStatus[status].join(', ');
		const text =
			found.length > 1
				? found.map((status) => `${deploymentLabels[status]}: ${names(status)}`).join('; ')
				: names(found[0]);
		const count = found.reduce((total, status) => total + byStatus[status].length, 0);
		return [{ key, label, alert, count, text }];
	});
}

/**
 * The texts of deployment warnings or messages, each told once, in their first order.
 * @param {(string | { '#text'?: string })[]} values
 * @returns {string[]}
 */
export function uniqueTexts(values) {
	const texts = values.map((value) =>
		typeof value === 'string' ? value : (value?.['#text'] ?? '')
	);
	return [...new Set(texts.filter(Boolean))];
}
