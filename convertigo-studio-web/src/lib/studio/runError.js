/**
 * The error a run answers to a developer, with the line and the name of its step: null for any other answer.
 * @param {{ content: string, language: string }} response
 * @returns {{ message: string, step: string, line: number } | null}
 */
export function runError({ content, language }) {
	if (language !== 'json' || !content.includes('"sourceLine"')) {
		return null;
	}
	try {
		const error = JSON.parse(content)?.error;
		const line = Number(error?.sourceLine);
		return line > 0
			? {
					message: String(error.message || error.code || 'Error'),
					step: String(error.path ?? ''),
					line
				}
			: null;
	} catch {
		return null;
	}
}
