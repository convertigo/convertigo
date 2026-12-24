/**
 * The two texts of a comparison Git gives with all the lines of the file.
 * @param {string} diff
 * @returns {{ before: string, after: string } | null} null when Git compares no line, as for an image
 */
export function comparedTexts(diff) {
	const lines = String(diff ?? '').split('\n');
	const start = lines.findIndex((line) => line.startsWith('@@'));
	if (start < 0) {
		return null;
	}
	/** @type {string[]} */
	const before = [];
	/** @type {string[]} */
	const after = [];
	for (const line of lines.slice(start)) {
		const text = line.slice(1);
		if (line.startsWith(' ')) {
			before.push(text);
			after.push(text);
		} else if (line.startsWith('-')) {
			before.push(text);
		} else if (line.startsWith('+')) {
			after.push(text);
		}
	}
	return { before: before.join('\n'), after: after.join('\n') };
}
