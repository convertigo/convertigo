import { sourceLabel } from './renameUsages.js';

/**
 * A line to write beside the one it is like, at its number in the source.
 * @typedef {{ line: number, like: string, text: string }} AdditionLine
 * @typedef {{ id: string, file: string, line: number, place: string, name: string, like: string, sure: boolean, reason?: string, lines: AdditionLine[], needs?: string[] }} Addition
 * @typedef {{ file: string, line: number, text: string }} AdditionNote
 * @typedef {{ entity: string, field: string, like: string, fields?: string[], changes: Addition[], whole: AdditionNote[], rules: AdditionNote[] }} FieldAdditions
 */

/**
 * The places by source: those the Studio can write at, or those to add by hand.
 * @param {Addition[]} changes
 * @param {boolean} [byHand]
 * @returns {{ file: string, label: string, changes: Addition[] }[]}
 */
export function additionsBySource(changes, byHand = false) {
	/** @type {Map<string, Addition[]>} */
	const sources = new Map();
	for (const change of changes ?? []) {
		if (!change.lines.length === byHand) {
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
 * The chosen places the Studio writes: a page waits for the lines of the Flow it needs.
 * @param {Addition[]} changes
 * @param {string[]} chosen
 */
export function readyAdditions(changes, chosen) {
	return changes
		.filter(
			({ id, needs }) => chosen.includes(id) && (needs ?? []).every((one) => chosen.includes(one))
		)
		.map(({ id }) => id);
}

/**
 * The places whose lines a place needs and that are not chosen, by the name of their source.
 * @param {Addition[]} changes
 * @param {string[]} chosen
 * @param {Addition} change
 */
export function missingAdditions(changes, chosen, { needs }) {
	const missing = changes.filter(({ id }) => needs?.includes(id) && !chosen.includes(id));
	return [...new Set(missing.map(({ file }) => sourceLabel(file)))];
}

/**
 * What the lines of a place do.
 * @param {Addition} change
 */
export function additionPlace({ place, lines }) {
	if (place === 'form') return lines.length > 1 ? 'Form field and value sent' : 'Value sent';
	if (place === 'text') return 'Text';
	if (place === 'column') return 'Column or field of a component';
	if (place === 'save') return lines.length > 1 ? 'Input and saved value' : 'Saved value';
	return lines.length > 1 ? 'Answer and declared output' : 'Answer';
}
