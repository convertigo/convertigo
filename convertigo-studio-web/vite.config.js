import { fileURLToPath } from 'node:url';
import { sveltekit } from '@sveltejs/kit/vite';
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

export default defineConfig(({ command }) => {
	const conf = {
		plugins: [
			convertigo(),
			tailwindcss(),
			sveltekit(),
			Icons({
				compiler: 'svelte',
				autoInstall: true,
				defaultClass: 'ico'
			})
		],
		build: {
			rollupOptions: {
				output: {
					manualChunks(id) {
						if (id.includes('@xyflow/svelte')) {
							return 'xyflow';
						}
					}
				}
			}
		},
		// Vitest resolves with the server conditions by default; its client environment, used by the
		// svelte-client tests below, needs the browser build of Svelte and SvelteKit (not used by dev or build)
		resolve: process.env.VITEST ? { conditions: ['browser'] } : undefined,
		test: {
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
