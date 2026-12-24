import { asset } from '$app/paths';

const monacoBase = (
	import.meta.env.VITE_MONACO_BASE ?? asset('monaco/vs/loader.js').replace(/\/loader\.js$/, '')
).replace(/\/$/, '');

/** @type {Promise<any> | null} */
let monacoLoader = null;
/**
 * @param {string} src
 * @returns {Promise<void>}
 */
function loadScript(src) {
	return new Promise((resolve, reject) => {
		const existing = document.querySelector(`script[data-monaco="${src}"]`);
		if (existing) {
			existing.addEventListener('load', () => resolve(), { once: true });
			existing.addEventListener('error', reject, { once: true });
			if (existing instanceof HTMLScriptElement && existing.dataset.loaded === 'true') {
				resolve();
			}
			return;
		}
		const script = document.createElement('script');
		script.src = src;
		script.async = true;
		script.dataset.monaco = src;
		script.addEventListener('load', () => {
			script.dataset.loaded = 'true';
			resolve();
		});
		script.addEventListener('error', reject);
		document.head.appendChild(script);
	});
}

/**
 * @returns {Promise<any>}
 */
export function loadMonaco() {
	if (globalThis.monaco) {
		return Promise.resolve(globalThis.monaco);
	}
	if (!monacoLoader) {
		monacoLoader = loadScript(`${monacoBase}/loader.js`)
			.then(() => {
				const require = globalThis.require;
				if (!require) {
					throw new Error('Monaco loader not available');
				}
				// @ts-ignore Monaco's AMD loader extends the browser require global at runtime.
				require.config({ paths: { vs: monacoBase } });
				return new Promise((resolve, reject) => {
					// @ts-ignore Monaco's AMD loader accepts dependency arrays.
					require(['vs/editor/editor.main'], () => {
						if (globalThis.monaco) {
							resolve(globalThis.monaco);
						} else {
							reject(new Error('Monaco failed to initialize'));
						}
					}, reject);
				});
			})
			.catch((error) => {
				monacoLoader = null;
				throw error;
			});
	}
	return monacoLoader;
}
