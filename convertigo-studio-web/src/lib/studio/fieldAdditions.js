import { sourceLabel } from './renameUsages.js';

/**
 * A line to write beside the one it is like, at its number in the source.
 * @typedef {{ line: number, like: string, text: string }} AdditionLine
 * @typedef {{ id: string, file: string, line: number, place: string, name: string, like: string, sure: boolean, reason?: string, lines: AdditionLine[] }} Addition
 * @typedef {{ file: string, line: number, text: string }} AdditionNote
 * @typedef {{ entity: string, field: string, like: string, fields?: string[], changes: Addition[], whole: AdditionNote[], rules: AdditionNote[] }} FieldAdditions
 */

/**
 * The lines the Studio can write, by source, those to add by hand left out.
 * @param {Addition[]} changes
 * @returns {{ file: string, label: string, changes: Addition[] }[]}
 */
export function additionsBySource(changes) {
	/** @type {Map<string, Addition[]>} */
	const sources = new Map();
	for (const change of changes ?? []) {
		if (change.lines.length) {
			sources.set(change.file, [...(sources.get(change.file) ?? []), change]);
		}
	}
	return [...sources].map(([file, list]) => ({ file, label: sourceLabel(file), changes: list }));
}

/**
 * What the Studio adds unless told otherwise: the sure places. A doubtful one is for the user to choose.
 * @param {Addition[]} changes
 */
export function sureAdditions(changes) {
	return changes.filter((change) => change.sure && change.lines.length).map((change) => change.id);
}

/**
 * The places nothing can be written at, with their reason.
 * @param {Addition[]} changes
 * @returns {AdditionNote[]}
 */
export function additionsByHand(changes) {
	return changes
		.filter((change) => !change.lines.length)
		.map(({ file, line, like, reason }) => ({ file, line, text: `${like} — ${reason ?? ''}` }));
}

/**
 * What the lines of a place do.
 * @param {Addition} change
 */
export function additionPlace({ place, lines }) {
	if (place === 'save') return lines.length > 1 ? 'Input and saved value' : 'Saved value';
	return lines.length > 1 ? 'Answer and declared output' : 'Answer';
}
