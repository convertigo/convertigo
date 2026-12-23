import { fileURLToPath } from 'node:url';
import adapter from '@sveltejs/adapter-static';
import { sveltekit } from '@sveltejs/kit/vite';
import { vitePreprocess } from '@sveltejs/vite-plugin-svelte';
import tailwindcss from '@tailwindcss/vite';
import Icons from 'unplugin-icons/vite';
import { defineConfig } from 'vite';
import convertigo from './src/convertigo.plugin.js';

function determineProxy() {
	const c8oPort =
		process.env.C8O_PORT ??
		process.env.npm_config_c8oPort ??
		process.argv.filter((s) => s.startsWith('--c8oPort=')).map((s) => s.substring(10))[0] ??
		'18080';
	let convertigoUrl = `http://localhost:${c8oPort}`;
	// if (isWSL) {
	// 	// Configuration de proxy pour WSL2
	// 	convertigoUrl = `http://172.29.80.1:${c8oPort}`;
	// }
	console.log(`Proxy for /convertigo → ${convertigoUrl}`);
	return convertigoUrl;
}

// SvelteKit loads this config in multiple build workers whose argv values are
// not guaranteed to match. A base inferred from those transient arguments can
// make prerendered HTML and client chunks use different __sveltekit globals.
// Keep the default relative deployment deterministic and expose one explicit
// environment variable for installations that need a fixed base.
const base = /** @type {'' | `/${string}`} */ (process.env.C8O_STUDIO_BASE ?? '');

export default defineConfig(({ command }) => {
	const conf = {
		plugins: [
			convertigo(),
			tailwindcss(),
			sveltekit({
				preprocess: [vitePreprocess()],
				inspector: true,
				onwarn: (warning, handler) => {
					if (warning.code.startsWith('a11y_') || warning.code.startsWith('css_')) {
						return;
					}
					handler(warning);
				},
				adapter: adapter({
					pages: '../eclipse-plugin-studio/tomcat/webapps/convertigo/tmp',
					strict: false
				}),
				paths: { base },
				prerender: {
					handleHttpError: 'ignore',
					handleMissingId: 'ignore',
					handleEntryGeneratorMismatch: 'ignore',
					entries: ['*', '/dashboard/_/frontend', '/dashboard/_/platforms', '/studio/_']
				}
			}),
			Icons({ compiler: 'svelte', autoInstall: true, defaultClass: 'ico' })
		],
		build: {
			rolldownOptions: {
				output: {
					// SvelteKit 3 sets codeSplitting, which ignores manualChunks
					codeSplitting: { groups: [{ name: 'xyflow', test: /@xyflow[\\/]svelte/ }] }
				}
			}
		},
		// Vitest resolves with the server conditions by default; its client environment, used by the
		// svelte-client tests below, needs the browser build of Svelte and SvelteKit (not used by dev or build)
		resolve: process.env.VITEST ? { conditions: ['browser'] } : undefined,
		// tests/ holds the Playwright specs, run by playwright test
		test: {
			include: ['src/**/*.{test,spec}.{js,ts}'],
			// the transformed modules kept on disk lose the style of a component at the next run
			fsModuleCache: false,
			// a test file runs Svelte and SvelteKit in their browser build with: @vitest-environment svelte-client
			alias: {
				'vitest-environment-svelte-client': fileURLToPath(
					new URL('./src/lib/common/clientTestEnvironment.js', import.meta.url)
				)
			}
		}
	};
	if (command === 'serve') {
		conf.server = {
			proxy: {
				'/convertigo': {
					target: determineProxy(),
					ws: true
				}
			}
		};
	}
	return conf;
});
