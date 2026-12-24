/**
 * A JSON answer written on one line, indented to be read; as it came when writing it again would change it, as a
 * number with more digits than JavaScript keeps, or when it is no JSON.
 * @param {string} content
 * @returns {string}
 */
export function indentJson(content) {
	try {
		const value = JSON.parse(content);
		return JSON.stringify(value) === content.trim() ? JSON.stringify(value, null, 2) : content;
	} catch {
		return content;
	}
}
