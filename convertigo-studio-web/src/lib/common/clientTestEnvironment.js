/**
 * Vitest environment for the stores that follow the displayed components: Svelte and SvelteKit in
 * their browser build, so that effects run, on Node with a minimal document.
 * A test file selects it with: // @vitest-environment svelte-client (alias in vite.config.js)
 */
export default {
	name: 'svelte-client',
	viteEnvironment: 'client',
	setup() {
		const document = Object.assign(new EventTarget(), { visibilityState: 'visible' });
		Object.assign(globalThis, { window: globalThis, document });
		return {
			teardown() {
				Reflect.deleteProperty(globalThis, 'window');
				Reflect.deleteProperty(globalThis, 'document');
			}
		};
	}
};
