const normalizeLevel = (value) => String(value ?? '').toUpperCase();

/**
 * The server filter of the enabled filters of the log viewer: a line has to match one filter of each column.
 * @param {Record<string, any[]>} filters
 * @returns {string}
 */
export function toServerFilter(filters) {
	return Object.entries(filters)
		// Delta depends on the rows loaded in the browser.
		.filter(([name]) => name !== 'Delta')
		.map(([name, array]) => {
			const field = name.toLowerCase();
			const terms = array.flatMap(({ mode, value, not, sensitive, levels, disabled }) => {
				if (disabled || mode === 'range') return [];
				if (field === 'level' || mode === 'level' || (levels?.length ?? 0) > 0) {
					const selected = [...new Set((levels ?? (value ? [value] : [])).map(normalizeLevel))];
					return selected.map((lvl) => `${field} == ${JSON.stringify(lvl)}`);
				}
				const text = String(value ?? '');
				if (!text) return [];
				// the server turns each " and " and " or " of the filter into an operator, in a text too
				const literal = JSON.stringify(sensitive ? text : text.toLowerCase()).replace(
					/ (?=(and|or) )/g,
					'\\u0020'
				);
				return mode == 'equals'
					? `${field}${sensitive ? '' : '.toLowerCase()'} ${not ? '!' : '='}= ${literal}`
					: `${not ? '!' : ''}${field}${sensitive ? '' : '.toLowerCase()'}.${mode}(${literal})`;
			});
			// and binds tighter than or
			return terms.length > 1 ? `(${terms.join(' or ')})` : terms.join('');
		})
		.filter(Boolean)
		.join(' and ');
}

/**
 * Whether the viewer has to ask for the next lines itself: the list only asks for them when its rows
 * change, which the lines that the filters hide do not do.
 * @param {{ active: boolean, canceled: boolean, filteredRows: number } | undefined} result the filtering of the last lines received
 * @param {number} previousRows the rows shown before these lines
 * @param {number} lastShownRow the last row in view, the next lines are wanted once it is the last one
 */
export function awaitsFilteredLines(result, previousRows, lastShownRow) {
	if (!result?.active || result.canceled) return false;
	const { filteredRows } = result;
	return filteredRows === 0 || (filteredRows === previousRows && lastShownRow >= filteredRows - 1);
}
