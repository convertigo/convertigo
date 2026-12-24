/** @type {import('@playwright/test').PlaywrightTestConfig} */
const config = {
	webServer: [
		// the build alone can take more than the default minute on a small machine
		{ command: 'npm run build && npm run preview', port: 4173, timeout: 300000 },
		{
			command: 'node tests/chunk-recovery-server.mjs',
			url: 'http://127.0.0.1:4174/convertigo/dashboard/Demo/backend/'
		}
	],
	use: { baseURL: 'http://localhost:4173' },
	testDir: 'tests',
	testMatch: /(.+\.)?(test|spec)\.[jt]s/
};

export default config;
