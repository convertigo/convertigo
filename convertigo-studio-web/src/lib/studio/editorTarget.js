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
