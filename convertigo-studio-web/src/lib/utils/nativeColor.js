/**
 * The #rrggbb the native color input needs for a color, black for no color yet, or null for a color
 * it cannot show: the token of a theme, a variable.
 * @param {any} candidate
 * @returns {string | null}
 */
export function nativeColorValue(candidate) {
	const text = String(candidate ?? '').trim();
	if (!text) return '#000000';
	if (/^#[0-9a-f]{6}$/i.test(text)) return text;
	if (/^#[0-9a-f]{3}$/i.test(text)) {
		return `#${[...text.slice(1)].map((part) => part.repeat(2)).join('')}`;
	}
	const rgb = text.match(/^rgba?\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})(?:\s*,[^)]*)?\)$/i);
	if (!rgb) return null;
	return `#${rgb
		.slice(1, 4)
		.map((part) => Math.min(255, Number(part)).toString(16).padStart(2, '0'))
		.join('')}`;
}
