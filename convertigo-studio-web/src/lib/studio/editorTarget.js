/** the code documents of an NGX component: its class, the function of an action, a template, a style */
export const COMPONENT_CODE = /#(class|action|html|style)$/;

/**
 * What the code editor is asked to show is asked for the selected object: one of its properties, its
 * source, a line of it, a code document of an NGX component. It lasts as long as this selection: once
 * another object is selected it is forgotten, so that the object selected again asks for its code again
 * instead of taking the request it left for a new one.
 * @param {{ id?: string, [key: string]: any } | null | undefined} target what the code editor is asked to
 *  show
 * @param {string} id the selected object
 * @returns {boolean} whether it is asked for this object
 */
export function isEditorTargetOf(target, id) {
	const targetId = String(target?.id ?? '');
	return Boolean(id) && (targetId === id || targetId.replace(COMPONENT_CODE, '') === id);
}

/**
 * The line of an entry of a YAML or JSON file written on several lines, found by the names that lead to it: each one is
 * a key one level below the previous one.
 * @param {string} content
 * @param {string} path the names, separated by dots
 * @returns {number} the line of the last entry found, 0 when the file has none of them
 */
export function lineOfPath(content, path) {
	const keys = content
		.split('\n')
		.map((line, index) => ({ key: /^(\s*)(["']?)([\w$-]+)\2\s*:/.exec(line), line: index + 1 }))
		.filter(({ key }) => key)
		.map(({ key, line }) => ({ indent: key?.[1].length ?? 0, name: key?.[3], line }));
	let found = 0;
	let from = 0;
	let indent = -1;
	for (const name of String(path ?? '').split('.')) {
		const end = keys.findIndex((entry, index) => index >= from && entry.indent <= indent);
		const inside = keys.slice(from, end < 0 ? undefined : end);
		const entry = inside.find(
			(candidate) => candidate.name === name && candidate.indent === inside[0].indent
		);
		if (!entry) {
			break;
		}
		found = entry.line;
		indent = entry.indent;
		from = keys.indexOf(entry) + 1;
	}
	return found;
}
