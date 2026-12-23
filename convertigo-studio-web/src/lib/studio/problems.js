/**
 * Diagnostics on a selected object. Errors and warnings can also mark its ancestors.
 * @typedef {{ severity: 'error' | 'warning' | 'info', code?: string, message: string, hint?: string, property?: string,
 *  line?: number }} Problem
 */

/** the icons of the problems, as the code editor shows the problems of a script */
export const PROBLEM_ICONS = {
	error: 'mdi:alert-circle-outline',
	warning: 'mdi:alert-outline',
	info: 'mdi:information-outline'
};

export const PROBLEM_LABELS = {
	error: 'Error',
	warning: 'Warning',
	info: 'Information'
};

const SEVERITY_RANK = { error: 3, warning: 2, info: 1 };

/** what the mark of an object tells when what it holds has a problem, from an engine that does not name it */
const BELOW_TITLES = {
	error: 'An object below has an error to fix',
	warning: 'An object below has a warning'
};

/**
 * @param {any} diagnostics the "diagnostics" of a row of the tree or of the properties of an object
 * @returns {Problem[]} its diagnostics, in descending severity
 */
export function problemsOf(diagnostics) {
	return (Array.isArray(diagnostics) ? diagnostics : [])
		.filter(
			(problem) =>
				Object.hasOwn(SEVERITY_RANK, problem?.severity) && typeof problem.message === 'string'
		)
		.sort((a, b) => SEVERITY_RANK[b.severity] - SEVERITY_RANK[a.severity]);
}

/**
 * The marks of a row of the tree: the worst problem of the object, with its problems as its title, and the worst
 * problem below it when it is worse than its own.
 * @param {any} node a row of studio.treeview.Get, whose "diagnosticsBelow" is the worst severity below it, and
 *  "diagnosticBelow" the object that has it and what it tells
 * @returns {{ severity: '' | 'error' | 'warning' | 'info', title: string, below: '' | 'error' | 'warning',
 *  belowTitle: string, belowId: string }}
 */
export function problemMarks(node) {
	const problems = problemsOf(node?.diagnostics);
	const severity = problems[0]?.severity ?? '';
	const held = node?.diagnosticsBelow;
	const below =
		(held === 'error' || held === 'warning') &&
		SEVERITY_RANK[held] > (severity ? SEVERITY_RANK[severity] : 0)
			? held
			: '';
	const told = below ? node.diagnosticBelow : null;
	return {
		severity,
		title: problems
			.map(
				(problem) =>
					`${PROBLEM_LABELS[problem.severity]}: ${problem.message}${problem.hint ? `\n${problem.hint}` : ''}`
			)
			.join('\n'),
		below,
		belowTitle: told?.id
			? [
					`${PROBLEM_LABELS[below]} below, on ${told.label}: ${told.message}`,
					told.hint,
					'Click to go to it.'
				]
					.filter(Boolean)
					.join('\n')
			: below
				? BELOW_TITLES[below]
				: '',
		belowId: told?.id ?? ''
	};
}

/**
 * @param {number} count the problems the code editor marks on the lines of a frontend page, layout or UI block
 * @param {number} errors how many of them are errors
 * @returns {string} what the code editor says of them, above the code
 */
export function sourceProblemsSummary(count, errors) {
	return errors > 0
		? `${errors} error${errors > 1 ? 's' : ''} in this source: the tree marks the objects to fix`
		: `${count} warning${count > 1 ? 's' : ''} in this source: the tree marks the objects concerned`;
}
