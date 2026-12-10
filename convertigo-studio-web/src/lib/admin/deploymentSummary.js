/**
 * The labels of the project statuses told by a deployment.
 * @type {Record<string, string>}
 */
export const deploymentLabels = {
	skipped: 'Skipped',
	pending: 'Pending',
	installing: 'Installing',
	loading: 'Loading',
	deployed: 'Deployed',
	failed: 'Failed',
	installed: 'Installed, not finalized',
	interrupted: 'Interrupted',
	not_attempted: 'Not attempted'
};

/**
 * The lanes of a deployment, top down: a project goes down them as it is deployed.
 * @type {{ key: string, label: string, statuses: string[] }[]}
 */
const lanes = [
	{ key: 'pending', label: 'Pending', statuses: ['pending'] },
	{ key: 'running', label: 'In progress', statuses: ['installing', 'loading'] },
	{ key: 'success', label: 'Success', statuses: ['deployed'] },
	{
		key: 'error',
		label: 'Error',
		statuses: ['failed', 'installed', 'interrupted', 'not_attempted']
	}
];

/**
 * The projects of a deployment in its four lanes, each in the deployment order, empty lanes kept.
 * A project of another status, skipped or unknown to this page, is told aside: in a lane of its
 * status, after the four ones and only when it holds some.
 * @template {{ name: string, status: string }} P
 * @param {P[]} projects
 * @returns {{ key: string, label: string, aside: boolean, projects: P[] }[]}
 */
export function deploymentLanes(projects) {
	const known = lanes.flatMap((lane) => lane.statuses);
	const asides = [
		...new Set(projects.map((project) => project.status).filter((s) => !known.includes(s)))
	];
	return [
		...lanes.map(({ key, label, statuses }) => ({
			key,
			label,
			aside: false,
			projects: projects.filter((project) => statuses.includes(project.status))
		})),
		...asides.map((status) => ({
			key: `aside-${status}`,
			label: deploymentLabels[status] ?? status,
			aside: true,
			projects: projects.filter((project) => project.status === status)
		}))
	];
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
