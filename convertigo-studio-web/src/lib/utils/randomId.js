/**
 * A random identifier. crypto.randomUUID only exists over HTTPS and on localhost: elsewhere the
 * identifier comes from the clock and Math.random, enough to tell two requests apart.
 * @returns {string}
 */
export function randomId() {
	return (
		globalThis.crypto?.randomUUID?.() ??
		`${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}`
	);
}
