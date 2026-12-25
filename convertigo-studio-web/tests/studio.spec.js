import { expect, test } from '@playwright/test';

/**
 * @typedef {Window & typeof globalThis & {
 *   __studioFlowDragContext?: {
 *     sourceNodeId: string,
 *     targetNodeId: string,
 *     xRatio: number,
 *     yRatio: number,
 *     dataTransfer: DataTransfer
 *   }
 * }} StudioFlowTestWindow
 */

const projectName = 'StudioProject';
const sequenceName = 'TestSequence';
const sequenceId = `${projectName}.sq:${sequenceName}`;
const initStepId = `${sequenceId}.st:Init`;

test('admin bundle deploy preserves the complete selection after cancelling and repeating a file', async ({
	page
}) => {
	await mockStudioServices(page);
	const uploads = [];
	const followed = [];
	await page.route('**/admin/services/projects.Deploy*', async (route) => {
		const request = route.request();
		if (!request.headers()['content-type']?.startsWith('multipart/')) {
			const status = new URLSearchParams(request.postData() ?? '').get('status');
			followed.push(status);
			await route.fulfill({
				status: 200,
				contentType: 'application/xml',
				body: status
					? '<admin><deployment id="d1" state="failed" success="false" projects="5" deployed="1"><file name="App.car" size="17"/><file name="Other.car" size="17"/><project name="App" version="1" status="deployed" warning="Migration save warning"/><project name="Other" version="2" status="failed" detail="simulated write failure"/><project name="Installed" version="3" status="installed" detail="Sources installed; loading and finalization were not completed"/><project name="Excluded" version="3" status="skipped"/><project name="Remaining" version="3" status="not_attempted"/></deployment></admin>'
					: '<admin><deployments/></admin>'
			});
			return;
		}
		const form = await new Response(new Uint8Array(request.postDataBuffer() ?? []), {
			headers: { 'Content-Type': request.headers()['content-type'] }
		}).formData();
		uploads.push([
			new URL(request.url()).pathname.split('/').at(-1),
			new URL(request.url()).searchParams.get('async'),
			...form.getAll('file').map((file) => (file instanceof File ? file.name : null))
		]);
		await route.fulfill({
			status: 200,
			contentType: 'application/xml',
			body: '<admin><deployment id="d1" state="preparing" attached="false"/></admin>'
		});
	});
	await page.goto('/admin/projects/');
	await page.getByRole('button', { name: 'Deploy project', exact: true }).click();
	const dialog = page.getByRole('dialog');
	const input = dialog.locator('input[type="file"]');
	const items = dialog.locator('[data-scope="file-upload"][data-part="item-name"]');
	const choose = dialog.getByRole('button', { name: 'Choose file', exact: true });
	const archive = (name) => ({
		name,
		mimeType: 'application/octet-stream',
		buffer: Buffer.from('synthetic archive')
	});
	const openChooser = async () =>
		(await Promise.all([page.waitForEvent('filechooser'), choose.click()]))[0];
	await (await openChooser()).setFiles([archive('App.car'), archive('Shared.zip')]);
	await expect(items).toHaveText(['App.car', 'Shared.zip']);
	await (await openChooser()).setFiles([]);
	await input.dispatchEvent('cancel');
	await expect(items).toHaveText(['App.car', 'Shared.zip']);
	await expect
		.poll(() =>
			input.evaluate((element) =>
				Array.from(/** @type {HTMLInputElement} */ (element).files ?? [], (file) => file.name)
			)
		)
		.toEqual(['App.car', 'Shared.zip']);
	await (await openChooser()).setFiles(archive('App.car'));
	await expect(items).toHaveText(['App.car', 'Shared.zip']);
	await expect(dialog.getByText('Unsupported file type.', { exact: false })).toHaveCount(0);
	await expect
		.poll(() =>
			input.evaluate((element) => {
				const field = /** @type {HTMLInputElement} */ (element);
				if (!field.form) throw new Error('Expected an upload form');
				return Array.from(new FormData(field.form).getAll(field.name), (file) =>
					file instanceof File ? file.name : null
				);
			})
		)
		.toEqual(['App.car', 'Shared.zip']);
	await (await openChooser()).setFiles(archive('Other.car'));
	await expect(items).toHaveText(['App.car', 'Shared.zip', 'Other.car']);
	await dialog
		.locator('[data-scope="file-upload"][data-part="item"]')
		.filter({ hasText: 'Shared.zip' })
		.getByRole('button')
		.click();
	await expect(items).toHaveText(['App.car', 'Other.car']);
	await dialog.getByRole('button', { name: 'Deploy', exact: true }).click();
	await expect
		.poll(() => uploads)
		.toEqual([['projects.DeployBundle', 'true', 'App.car', 'Other.car']]);
	await expect(page.getByRole('dialog')).toHaveCount(0);
	await expect.poll(() => followed).toContain('d1');
	await expect(page.getByRole('alert')).toHaveText(
		'Deployment stopped. Installed sources and deployed projects were kept.'
	);
	await expect(page.getByText('Migration save warning')).toBeVisible();
	await expect(page.getByText('simulated write failure')).toBeVisible();
	await expect(page.getByText('Installed, not finalized', { exact: true })).toBeVisible();
	await expect(page.getByText('Skipped', { exact: true })).toBeVisible();
	await expect(page.getByText('Not attempted', { exact: true })).toBeVisible();
});

test('admin bundle deploy keeps errors visible and shows warnings after a successful retry', async ({
	page
}) => {
	await mockStudioServices(page);
	const archiveError =
		'A bundle may only contain project archives, project folders and bundle.json';
	const missingWarning =
		'Project App references Shared, which is neither in the bundle nor on this server. App may not work until Shared is deployed.';
	const excludedWarning =
		'Project App references Remote, which was excluded from this bundle. Deploy Remote separately.';
	const replies = [
		{
			status: 500,
			body: `<error><message>${archiveError}</message><exception>java.io.IOException</exception></error>`
		},
		{ status: 200, body: '<admin/>' },
		{
			status: 200,
			body: '<admin><deployment id="d2" state="preparing" attached="false"/></admin>'
		}
	];
	const finished = `<admin><deployment id="d2" state="succeeded" success="true" projects="1" deployed="1"><file name="Bundle.zip" size="17"/><warning>${missingWarning}</warning><warning>${excludedWarning}</warning><project name="App" version="1.2" status="deployed"/></deployment></admin>`;
	const running = finished
		.replace('state="succeeded"', 'state="running"')
		.replace('deployed="1"', 'deployed="0"')
		.replace('status="deployed"', 'status="loading"');
	let deployments = 0;
	let statusRequests = 0;
	let listRequests = 0;
	await page.route('**/admin/services/projects.Deploy*', (route) => {
		const request = route.request();
		if (request.headers()['content-type']?.startsWith('multipart/')) {
			return route.fulfill({ contentType: 'application/xml', ...replies[deployments++] });
		}
		const status = new URLSearchParams(request.postData() ?? '').get('status');
		return route.fulfill({
			contentType: 'application/xml',
			body: !status ? '<admin><deployments/></admin>' : statusRequests++ === 0 ? running : finished
		});
	});
	await page.route('**/admin/services/projects.List*', (route) => {
		listRequests++;
		const project = deployments === replies.length ? 'App' : 'Existing';
		return route.fulfill({
			json: { admin: { projects: { project: [{ name: project, comment: '', version: '1.2' }] } } }
		});
	});
	await page.goto('/admin/projects/');
	const projectList = page.getByRole('table').filter({
		has: page.getByRole('columnheader', { name: 'Actions', exact: true })
	});
	await expect(projectList.getByRole('cell', { name: 'Existing', exact: true })).toBeVisible();
	const initialListRequests = listRequests;
	await page.getByRole('button', { name: 'Deploy project', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await dialog.locator('input[type="file"]').setInputFiles({
		name: 'Bundle.zip',
		mimeType: 'application/zip',
		buffer: Buffer.from('synthetic archive')
	});
	const deploy = dialog.getByRole('button', { name: 'Deploy', exact: true });
	await deploy.click();
	await expect(dialog.getByRole('alert')).toHaveText(archiveError);
	await expect(deploy).toBeEnabled();
	await deploy.click();
	await expect(dialog.getByRole('alert')).toHaveText(
		'Deployment failed. No deployment result was received.'
	);
	expect(listRequests).toBe(initialListRequests);
	await deploy.click();
	await expect(dialog).toHaveCount(0);
	await expect(page.getByText('Loading', { exact: true })).toBeVisible();
	await expect(page.getByRole('status')).toHaveText('The project was deployed.');
	await expect(page.getByText(missingWarning, { exact: true })).toBeVisible();
	await expect(page.getByText(excludedWarning, { exact: true })).toBeVisible();
	await expect(page.getByText('Deployed', { exact: true })).toBeVisible();
	await expect(projectList.getByRole('cell', { name: 'App', exact: true })).toBeVisible();
	expect(listRequests).toBe(initialListRequests + 1);
});

for (const excludeShared of [false, true]) {
	test(`admin bundle export selects dependencies individually (${excludeShared ? 'exclude' : 'include'})`, async ({
		page
	}) => {
		await page.setViewportSize({ width: 390, height: 844 });
		await mockStudioServices(page);
		await page.route('**/admin/services/projects.List*', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					admin: {
						projects: {
							project: [
								{ name: 'App', comment: '', ref: [] },
								{ name: 'Shared', comment: '', ref: [] }
							]
						}
					}
				})
			})
		);
		await page.route('**/admin/services/projects.ExportOptions*', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					admin: {
						options: {
							option: [
								{ name: 'includeTestCase', display: 'Include test cases' },
								{ name: 'includeStubs', display: 'Include stubs' }
							]
						}
					}
				})
			})
		);
		await page.route('**/admin/services/projects.PreviewBundle*', (route) => {
			const params = new URLSearchParams(route.request().postData() ?? '');
			expect(JSON.parse(params.get('projects') ?? 'null')).toEqual(['App']);
			expect(params.get('includeDependencies')).toBe('true');
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					admin: {
						bundle: {
							project: [
								{ name: 'App', version: '1', selected: 'true' },
								{ name: 'Shared', version: '2', selected: 'false' },
								{ name: 'Remote', version: '3', selected: 'false' }
							]
						}
					}
				})
			});
		});
		const exports = [];
		await page.route('**/admin/services/projects.ExportBundle*', async (route) => {
			const params = new URLSearchParams(route.request().postData() ?? '');
			exports.push({
				names: JSON.parse(params.get('projects') ?? 'null'),
				dependencies: params.get('includeDependencies'),
				included: JSON.parse(params.get('includeProjects') ?? 'null'),
				excluded: JSON.parse(params.get('excludeProjects') ?? 'null')
			});
			await route.fulfill({
				status: 200,
				headers: {
					'content-type': 'application/zip',
					'content-disposition': 'attachment; filename="projects-bundle.zip"'
				},
				body: Buffer.from('synthetic bundle')
			});
		});
		await page.goto('/admin/projects/');
		await page.getByRole('button', { name: 'Export projects', exact: true }).click();
		await page
			.getByRole('checkbox', { name: 'Select App for export', exact: true })
			.locator('..')
			.click();
		await page.getByRole('button', { name: 'Export [1]', exact: true }).click();
		const dialog = page.getByRole('dialog');
		await dialog.getByText('Include declared dependencies', { exact: true }).click();
		const shared = dialog.getByRole('checkbox', { name: 'Shared 2', exact: true });
		await expect(shared).toBeChecked();
		await expect(dialog.getByRole('checkbox', { name: 'Remote 3', exact: true })).toBeChecked();
		if (excludeShared) await shared.locator('..').click();
		await expect(dialog.getByRole('status')).toHaveText(
			`${excludeShared ? 2 : 3} projects to export. Excluded dependencies: ${excludeShared ? 'Shared' : 'none'}.`
		);
		const [download] = await Promise.all([
			page.waitForEvent('download'),
			dialog.getByRole('button', { name: 'Export', exact: true }).click()
		]);
		expect(download.suggestedFilename()).toBe('projects-bundle.zip');
		expect(exports).toEqual([
			{
				names: ['App'],
				dependencies: 'true',
				included: excludeShared ? ['Remote'] : ['Shared', 'Remote'],
				excluded: excludeShared ? ['Shared'] : []
			}
		]);
		await expect(page.getByRole('dialog')).toHaveCount(0);
		await expect(
			page.getByText(`Excluded dependencies: ${excludeShared ? 'Shared' : 'none'}.`, {
				exact: true
			})
		).toBeVisible();
		await expect(page.getByRole('button', { name: 'Export projects', exact: true })).toBeVisible();
	});
}

test('admin deploy keeps the chosen archive after cancelling and deploys a single archive', async ({
	page
}) => {
	await mockStudioServices(page);
	const uploads = [];
	await page.route('**/admin/services/projects.Deploy*', async (route) => {
		const request = route.request();
		if (!request.headers()['content-type']?.startsWith('multipart/')) {
			const status = new URLSearchParams(request.postData() ?? '').get('status');
			await route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					admin: status
						? {
								deployment: {
									id: status,
									state: 'succeeded',
									success: 'true',
									file: { name: 'Another.zip', size: '21' },
									message: 'Project deployed',
									project: { name: 'Another', status: 'deployed' }
								}
							}
						: { deployments: '' }
				})
			});
			return;
		}
		const form = await new Response(new Uint8Array(request.postDataBuffer() ?? []), {
			headers: { 'Content-Type': request.headers()['content-type'] }
		}).formData();
		const file = form.get('file');
		if (!(file instanceof File)) throw new Error('Expected an uploaded archive');
		uploads.push({ name: file.name, size: file.size });
		await route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({ admin: { deployment: { id: 'd3', state: 'preparing' } } })
		});
	});
	await page.goto('/admin/projects/');
	await page.getByRole('button', { name: 'Deploy project', exact: true }).click();
	const dialog = page.getByRole('dialog');
	const input = dialog.locator('input[type="file"]');
	const items = dialog.locator('[data-scope="file-upload"][data-part="item-name"]');
	const choose = dialog.getByRole('button', { name: 'Choose file', exact: true });
	const archive = {
		name: 'Example.car',
		mimeType: 'application/octet-stream',
		buffer: Buffer.alloc(41 * 1024 * 1024)
	};
	const openChooser = async () => {
		const [chooser] = await Promise.all([page.waitForEvent('filechooser'), choose.click()]);
		return chooser;
	};
	await (await openChooser()).setFiles(archive);
	await expect(items).toHaveText(['Example.car']);
	expect(
		await input.evaluate((element) => /** @type {HTMLInputElement} */ (element).files?.length)
	).toBe(1);

	// Playwright dismisses the intercepted chooser with no files; also exercise the DOM cancel event.
	await (await openChooser()).setFiles([]);
	await input.dispatchEvent('cancel');
	await expect(items).toHaveText(['Example.car']);
	expect(
		await input.evaluate((element) => {
			const field = /** @type {HTMLInputElement} */ (element);
			if (!field.form) throw new Error('Expected an upload form');
			const file = new FormData(field.form).get(field.name);
			if (!(file instanceof File)) throw new Error('Expected a chosen archive');
			return { name: file.name, size: file.size };
		})
	).toEqual({ name: 'Example.car', size: 41 * 1024 * 1024 });
	await expect(dialog.getByText('Unsupported file type.', { exact: false })).toHaveCount(0);

	// the selection is removed item by item, then another archive is chosen
	await dialog
		.locator('[data-scope="file-upload"][data-part="item"]')
		.filter({ hasText: 'Example.car' })
		.getByRole('button')
		.click();
	await expect(items).toHaveCount(0);
	await dialog.getByRole('button', { name: 'Deploy', exact: true }).click();
	expect(uploads).toHaveLength(0);

	await (
		await openChooser()
	).setFiles({
		name: 'Another.zip',
		mimeType: 'application/zip',
		buffer: Buffer.from('synthetic zip archive')
	});
	await expect(items).toHaveText(['Another.zip']);
	await expect(dialog.getByText('Unsupported file type.', { exact: false })).toHaveCount(0);
	await dialog.getByRole('button', { name: 'Deploy', exact: true }).click();
	await expect.poll(() => uploads).toEqual([{ name: 'Another.zip', size: 21 }]);
	await expect(page.getByRole('status')).toHaveText('Project deployed');
});

test('admin shows and refreshes a project migration save warning as text', async ({ page }) => {
	await mockStudioServices(page);
	let warning = 'AccessDeniedException: <project-file>';
	await page.route('**/admin/services/projects.List*', async (route) => {
		await route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({
				admin: {
					projects: {
						project: [{ name: projectName, comment: '', ref: [], migrationSaveError: warning }]
					}
				}
			})
		});
	});
	await page.goto('/admin/projects/');
	const alert = page.getByRole('alert').filter({ hasText: projectName });
	await expect(alert).toContainText('its migrated version could not be saved');
	await expect(alert).toContainText(warning);
	await expect(alert.locator('project-file')).toHaveCount(0);
	warning = '';
	await page.getByRole('button', { name: 'Reload project', exact: true }).click();
	await expect(alert).toHaveCount(0);
	await expect(
		page
			.getByRole('row')
			.filter({ has: page.getByRole('cell', { name: projectName, exact: true }) })
	).toBeVisible();
});

test('admin refreshes discovery after an instance disappears and keeps an active session', async ({
	page
}) => {
	const state = await mockAdminInstances(page);
	await page.goto('/admin/projects/');
	const selector = page.getByRole('combobox');
	await expect(selector).toHaveValue('pod-a');
	await selector.selectOption('pod-b');
	state.removed = true;
	await page.getByRole('link', { name: 'Symbols', exact: true }).click();
	await expect(page.getByText('Instance pod-b unreachable', { exact: true })).toBeVisible();
	await expect(page).toHaveURL(/\/admin\/symbols\/$/);
	await expect(selector).toHaveValue('pod-b');
	await expect(selector.locator('option')).toContainText(['pod-a', 'pod-c', 'pod-b']);
	expect(state.discoveryHeaders.every((header) => header == null)).toBe(true);
	expect(state.discoveryHeaders.length).toBeGreaterThanOrEqual(2);
	await page.getByRole('button', { name: 'Use pod-a', exact: true }).click();
	await expect(selector).toHaveValue('pod-a');
	await expect(page.getByText('Instance pod-b unreachable', { exact: true })).toHaveCount(0);
});

test('admin logs out and logs back in without routing to the removed instance', async ({
	page
}) => {
	const state = await mockAdminInstances(page);
	await page.goto('/admin/projects/');
	await expect(page.getByRole('combobox')).toHaveValue('pod-a');
	await page.getByRole('combobox').selectOption('pod-b');
	state.removed = true;
	await page.getByRole('link', { name: 'Logout admin', exact: true }).click();
	await expect(page).toHaveURL(/\/login\//);
	await page.getByLabel('Username', { exact: true }).fill('synthetic-admin');
	await page.getByLabel('Password', { exact: true }).fill('synthetic-test-value');
	await page.getByRole('button', { name: 'Login', exact: true }).click();
	await expect(page).toHaveURL(/\/admin\//);
	await expect(page.getByRole('combobox')).toHaveValue('pod-a');
	expect(state.authenticationHeaders).toEqual([undefined, undefined]);
	expect(state.authenticated).toBe(true);
});

test('admin asks the instances once when the server does not tell them', async ({ page }) => {
	await mockStudioServices(page);
	let asked = 0;
	await page.route('**/admin/services/engine.ListInstances', async (route) => {
		asked++;
		await route.fulfill({ status: 503 });
	});
	await page.goto('/admin/projects/');
	await expect(projectAction(page, 'Export project')).toBeVisible();
	await expect.poll(() => asked).toBe(1);
	// asked again and again, the page did not answer any more between two calls
	await page.waitForTimeout(3000);
	expect(asked).toBe(1);
	await projectAction(page, 'Export project').click();
	await expect(page.getByRole('dialog')).toBeVisible();
});

async function mockAdminInstances(page) {
	await mockStudioServices(page);
	const state = {
		removed: false,
		authenticated: true,
		discoveryHeaders: /** @type {(string | undefined)[]} */ ([]),
		authenticationHeaders: /** @type {(string | undefined)[]} */ ([])
	};
	await page.route('**/admin/services/**', async (route) => {
		const request = route.request();
		const service = serviceName(request.url());
		const target = request.headers()['x-c8o-instance'];
		if (
			!['engine.ListInstances', 'engine.CheckAuthentication', 'engine.Authenticate'].includes(
				service
			)
		) {
			await route.fallback();
			return;
		}
		if (state.removed && target === 'pod-b') {
			await route.fulfill({
				status: 502,
				headers: { 'X-C8O-Instance-Unreachable': 'pod-b', 'X-C8O-Instance-Local': 'pod-a' },
				body: ''
			});
			return;
		}
		let body;
		if (service === 'engine.ListInstances') {
			state.discoveryHeaders.push(target);
			body = {
				storeMode: 'redis',
				instances: (state.removed ? ['pod-a', 'pod-c'] : ['pod-a', 'pod-b']).map((instanceId) => ({
					instanceId
				}))
			};
		} else {
			if (service === 'engine.Authenticate') {
				state.authenticationHeaders.push(target);
				state.authenticated =
					new URLSearchParams(request.postData() ?? '').get('authType') === 'login';
			}
			body = {
				admin: {
					authenticated: state.authenticated,
					user: state.authenticated ? 'admin' : '',
					roles: { role: state.authenticated ? [{ name: 'WEB_ADMIN' }] : [] }
				}
			};
		}
		await route.fulfill({
			status: 200,
			contentType: 'application/json',
			headers: { 'X-C8O-Instance': target ?? 'pod-a' },
			body: JSON.stringify(body)
		});
	});
	return state;
}

test('studio opens a selected backend object with tree, execution and flow synchronized', async ({
	page
}) => {
	await mockStudioServices(page);
	await page.goto('/studio/#flow');

	await expect(page.locator('strong').filter({ hasText: 'Convertigo Studio' })).toBeVisible();
	await expect(page.getByRole('radio', { name: 'Backend' })).toHaveAttribute(
		'aria-checked',
		'true'
	);
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);

	await page.getByRole('tab', { name: 'Execution', exact: true }).click();
	await expect(page.getByText('Variables (1)')).toBeVisible();
	await page.getByRole('button', { name: 'Execute' }).click();
	await expect(responseEditor(page)).toBeVisible();
	await page.getByRole('button', { name: 'Clear' }).click();
	await expect(responseEditor(page)).toHaveCount(0);

	await page.getByRole('tab', { name: 'Flow', exact: true }).click();
	await expect(page.getByRole('tab', { name: 'Flow', exact: true })).toHaveAttribute(
		'aria-selected',
		'true'
	);
	await expect(flowNodeName(page, 'request')).toBeVisible();
	await expect(flowNodeName(page, 'response')).toBeVisible();
	await expect(flowNodeName(page, 'Init')).toBeVisible();

	await expandTreeNode(page, sequenceId);
	await expandTreeNode(page, `${sequenceId}:st`);
	await selectTreeNode(page, initStepId);

	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText('Init');
	await expect(flowNodeName(page, 'request')).toBeVisible();
	await expect(flowNodeName(page, 'response')).toBeVisible();
	await expect(flowNodeName(page, 'Init')).toBeVisible();
	await expect(page).toHaveURL(
		new RegExp(`/studio/${projectName}\\.sq~${sequenceName}\\.st~Init/$`)
	);
});

for (const executionView of ['studio', 'dashboard']) {
	test(`${executionView} applies and executes requestable test cases from the execution panel`, async ({
		page
	}) => {
		const executionRequests = [];
		const state = createStudioState({
			variables: [
				{
					name: 'input',
					value: 'initial',
					comment: 'Execution variable'
				}
			],
			testcases: [
				{
					name: 'PresetInput',
					variable: [{ name: 'input', value: 'from-testcase' }]
				}
			]
		});
		await mockStudioServices(page, { state, executionRequests });
		if (executionView === 'studio') {
			await page.goto('/studio/#flow');
			await expandTreeNode(page, projectName);
			await expandTreeNode(page, `${projectName}:sq`);
			await selectTreeNode(page, sequenceId);
			await page.getByRole('tab', { name: 'Execution', exact: true }).click();
		} else {
			await openDashboardBackend(page);
			await ensureButtonExpanded(page, sequenceName);
		}

		await expect(page.getByText('Variables (1)')).toBeVisible();
		await ensureButtonExpanded(page, /Variables \(1\)/);
		await expect(page.locator('input[name="input"]')).toHaveValue('initial');
		await page.getByRole('button', { name: /Variables \(1\)/ }).click();
		await expect(page.getByRole('button', { name: /Variables \(1\)/ })).toHaveAttribute(
			'aria-expanded',
			'false'
		);
		await ensureButtonExpanded(page, /Test cases \(1\)/);
		await page.getByRole('button', { name: 'Edit' }).click();
		await expect(page.getByRole('button', { name: /Variables \(1\)/ })).toHaveAttribute(
			'aria-expanded',
			'true'
		);
		await expect(page.getByRole('button', { name: /Test cases \(1\)/ })).toHaveAttribute(
			'aria-expanded',
			'false'
		);
		await expect(page.locator('input[name="input"]')).toHaveValue('from-testcase');

		await page
			.locator('.requestable-execution__actions button')
			.filter({ hasText: 'Execute' })
			.click();
		await expect.poll(() => executionRequests.length).toBe(1);
		expect(executionRequests[0]).toContain('__sequence=TestSequence');
		expect(executionRequests[0]).toContain('input=from-testcase');
		if (executionView === 'dashboard') {
			// a sequence of the dashboard runs in a context of its own, removed at its end
			expect(executionRequests[0]).toContain('__context=studio-web-execution-*');
			expect(executionRequests[0]).toContain('__removeContext=true');
		} else {
			expect(executionRequests[0]).not.toContain('__context=');
		}

		await ensureButtonExpanded(page, /Test cases \(1\)/);
		await page
			.locator('.requestable-testcases__grid button')
			.filter({ hasText: 'Execute' })
			.click();
		await expect.poll(() => executionRequests.length).toBe(2);
		expect(executionRequests[1]).toContain('__sequence=TestSequence');
		expect(executionRequests[1]).toContain('__testcase=PresetInput');
		if (executionView === 'dashboard') {
			expect(executionRequests[1]).toContain('__context=studio-web-execution-*');
		} else {
			expect(executionRequests[1]).not.toContain('__context=');
		}
		expect(executionRequests[1]).not.toContain('input=');
	});
}

test('dashboard runs a transaction in the context of its connector, kept between runs', async ({
	page
}) => {
	const executionRequests = [];
	const state = createStudioState({
		connectors: [
			{
				name: 'TestConnector',
				comment: '',
				transaction: [
					{
						name: 'TestTransaction',
						comment: '',
						accessibility: 'Public',
						variable: [],
						testcase: []
					}
				]
			}
		]
	});
	await mockStudioServices(page, { state, executionRequests });
	await openDashboardBackend(page);
	await ensureButtonExpanded(page, 'TestConnector');
	await ensureButtonExpanded(page, 'TestTransaction');

	const execute = page
		.locator('.requestable-execution')
		.filter({ has: page.locator('input[name="__transaction"][value="TestTransaction"]') })
		.locator('.requestable-execution__actions button')
		.filter({ hasText: 'Execute' });
	await execute.click();
	await expect.poll(() => executionRequests.length).toBe(1);
	await expect(execute).toBeEnabled();
	await execute.click();
	await expect.poll(() => executionRequests.length).toBe(2);
	for (const body of executionRequests) {
		const params = new URLSearchParams(body);
		expect(params.get('__connector')).toBe('TestConnector');
		expect(params.get('__transaction')).toBe('TestTransaction');
		// the same context for each run, kept with the state of the connector
		expect(params.get('__context')).toBe(`studio-web-connector:${projectName}:TestConnector`);
		expect(params.has('__removeContext')).toBe(false);
	}
});

test('dashboard runs a requestable with the values of its variables folded', async ({ page }) => {
	const executionRequests = [];
	const state = createStudioState({
		variables: [
			{ name: 'text', value: 'default' },
			{ name: 'unsent', value: 'default' },
			{ name: 'list', value: '["a","b"]', isMultivalued: 'true' }
		]
	});
	await mockStudioServices(page, { state, executionRequests });
	await openDashboardBackend(page);
	await ensureButtonExpanded(page, new RegExp(sequenceName));
	await ensureButtonExpanded(page, /^Variables/);
	const input = page.locator('input[name="text"]');
	await input.fill('typed');
	await page.locator('input[name="list"]').first().fill('c');
	const execute = page
		.locator('.requestable-execution__actions button')
		.filter({ hasText: 'Execute' });
	await execute.click();
	await expect.poll(() => executionRequests.length).toBe(1);
	await page.getByRole('button', { name: /^Variables/ }).click();
	await expect(input).toHaveCount(0);
	await execute.click();
	await expect.poll(() => executionRequests.length).toBe(2);
	for (const request of executionRequests) {
		const params = new URLSearchParams(request);
		expect(params.getAll('text')).toEqual(['typed']);
		expect(params.getAll('list')).toEqual(['c', 'b']);
		expect(params.has('unsent')).toBe(false);
	}
});

test('dashboard retains an uploaded file when Variables is collapsed and reopened', async ({
	page
}) => {
	const executionRequests = [];
	const state = createStudioState({
		variables: [{ name: 'upload', value: '', isFileUpload: 'true' }]
	});
	await mockStudioServices(page, { state, executionRequests });
	await openDashboardBackend(page);
	await ensureButtonExpanded(page, new RegExp(sequenceName));
	const variables = page.getByRole('button', { name: /^Variables/ });
	await ensureButtonExpanded(page, /^Variables/);
	const input = page.locator('input[type="file"][name="upload"]');
	await input.setInputFiles({
		name: 'upload.txt',
		mimeType: 'text/plain',
		buffer: Buffer.from('retained upload')
	});
	await variables.click();
	await expect(input).toHaveCount(0);
	await page
		.locator('.requestable-execution__actions button')
		.filter({ hasText: 'Execute' })
		.click();
	await expect.poll(() => executionRequests.length).toBe(1);
	expect(executionRequests[0]).toContain('name="upload"; filename="upload.txt"');
	expect(executionRequests[0]).toContain('retained upload');
	await variables.click();
	expect(
		await input.evaluate((element) => /** @type {HTMLInputElement} */ (element).files?.[0]?.name)
	).toBe('upload.txt');

	const restore = page.getByRole('button', { name: 'Restore default value', exact: true });
	await restore.click();
	expect(
		await input.evaluate((element) => /** @type {HTMLInputElement} */ (element).files?.length)
	).toBe(0);
	await expect(restore).toBeDisabled();
	await page
		.locator('.requestable-execution__actions button')
		.filter({ hasText: 'Execute' })
		.click();
	await expect.poll(() => executionRequests.length).toBe(2);
	expect(executionRequests[1]).not.toContain('upload');
});

test('dashboard keeps the values of the variables when their sequence is folded', async ({
	page
}) => {
	const executionRequests = [];
	const state = createStudioState({
		variables: [
			{ name: 'text', value: 'default' },
			{ name: 'list', value: '["a","b"]', isMultivalued: 'true' }
		],
		testcases: [{ name: 'Preset', variable: [{ name: 'text', value: 'preset' }] }]
	});
	await mockStudioServices(page, { state, executionRequests });
	await openDashboardBackend(page);
	const sequence = page.getByRole('button', { name: new RegExp(sequenceName) }).first();
	await ensureButtonExpanded(page, new RegExp(sequenceName));
	await ensureButtonExpanded(page, /^Variables/);
	const text = page.locator('input[name="text"]');
	await text.fill('typed');
	await page.locator('input[name="list"]').first().fill('c');
	const fold = async () => {
		await sequence.click();
		await expect(text).toHaveCount(0);
		await sequence.click();
		await ensureButtonExpanded(page, /^Variables/);
	};
	await fold();
	await expect(text).toHaveValue('typed');
	await page
		.locator('.requestable-execution__actions button')
		.filter({ hasText: 'Execute' })
		.click();
	await expect.poll(() => executionRequests.length).toBe(1);
	const params = new URLSearchParams(executionRequests[0]);
	expect(params.getAll('text')).toEqual(['typed']);
	expect(params.getAll('list')).toEqual(['c', 'b']);

	// the values of a test case are applied, then kept in the same way
	await ensureButtonExpanded(page, /^Test cases/);
	await page.getByRole('button', { name: 'Edit', exact: true }).click();
	await expect(text).toHaveValue('preset');
	await fold();
	await expect(text).toHaveValue('preset');
});

test('studio keeps the response of a sequence on it when another one is selected', async ({
	page
}) => {
	const otherName = 'OtherSequence';
	await mockStudioServices(page, { state: createStudioState({ otherSequences: [otherName] }) });
	/** @type {Record<string, () => void>} */
	const answer = {};
	await page.route(`**/projects/${projectName}/.json`, async (route) => {
		const name = new URLSearchParams(route.request().postData() ?? '').get('__sequence') ?? '';
		await new Promise((resolve) => (answer[name] = () => resolve(undefined)));
		await route.fulfill({ json: { answerOf: name } });
	});
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	const shown = page.locator('.requestable-execution .monaco-editor');
	const execute = page
		.locator('.requestable-execution__actions button')
		.filter({ hasText: 'Execute' });
	const otherId = `${projectName}.sq:${otherName}`;
	const finish = async (/** @type {string} */ name) => {
		const response = page.waitForResponse(`**/projects/${projectName}/.json`);
		answer[name]();
		await (await response).finished();
	};

	await selectTreeNode(page, sequenceId);
	await execute.click();
	await expect(shown).toContainText('Loading');
	await selectTreeNode(page, otherId);
	await expect(shown).toHaveCount(0);
	await execute.click();
	await expect(shown).toContainText('Loading');
	await expect.poll(() => Object.keys(answer).sort()).toEqual([otherName, sequenceName].sort());

	// the last one started is the first one to end
	await finish(otherName);
	await expect(shown).toContainText(otherName);
	await selectTreeNode(page, sequenceId);
	await expect(shown).toContainText('Loading');
	await selectTreeNode(page, otherId);
	await finish(sequenceName);
	await expect(shown).toContainText(otherName);
	await selectTreeNode(page, sequenceId);
	await expect(shown).toContainText(`"${sequenceName}"`);
	await selectTreeNode(page, otherId);
	await expect(shown).toContainText(`"${otherName}"`);
});

test('admin changes only the state of a scheduler job from its switch', async ({ page }) => {
	await mockStudioServices(page);
	/** @type {URLSearchParams[]} */
	const saved = [];
	await page.route('**/admin/services/scheduler.*', (route) => {
		const service = serviceName(route.request().url());
		if (service === 'scheduler.CreateScheduledElements') {
			saved.push(new URLSearchParams(route.request().postData() ?? ''));
		}
		return route.fulfill({
			status: 200,
			contentType: 'text/xml',
			body:
				service === 'scheduler.List'
					? `<admin>
						<element category="jobs" type="SequenceConvertigoJob" name="nightly" description="" enabled="true" writeOutput="false" project="${projectName}" context="" sequence="${sequenceName}" info="">
							<parameter name="list"><value>a</value><value>b</value></parameter>
						</element>
						<element category="jobs" type="JobGroupJob" name="group" description="" enabled="true" parallelJob="1" info="">
							<job_group_member>first</job_group_member><job_group_member>second</job_group_member>
						</element>
					</admin>`
					: '<admin/>'
		});
	});
	await page.goto('/admin/scheduler/');
	const row = (/** @type {string} */ name) => page.locator('tr').filter({ hasText: name });
	for (const name of ['nightly', 'group']) {
		await row(name).locator('[data-part="control"]').click();
	}
	await expect.poll(() => saved.length).toBe(2);
	expect(saved.map((params) => Object.fromEntries(params))).toEqual([
		{
			edit: 'true',
			stateOnly: 'true',
			exname: 'nightly',
			type: 'schedulerNewSequenceConvertigoJob',
			enabled: 'false'
		},
		{
			edit: 'true',
			stateOnly: 'true',
			exname: 'group',
			type: 'schedulerNewJobGroupJob',
			enabled: 'false'
		}
	]);

	// the edit dialog sends the whole job
	await row('group').getByRole('button', { name: 'Edit schedule' }).click();
	const dialog = page.getByRole('dialog');
	await dialog.locator('select[name="jobsname"]').selectOption([]);
	await dialog.getByRole('button', { name: 'Save', exact: true }).click();
	await expect.poll(() => saved.length).toBe(3);
	expect(saved[2].has('stateOnly')).toBe(false);
	expect(saved[2].get('parallelJob')).toBe('1');
	expect(saved[2].has('jobsname')).toBe(false);
});

for (const [action, view] of [
	['creates', 'new-view'],
	['renames', 'by_name']
]) {
	test(`admin ${action} a FullSync view without replacing another one`, async ({ page }) => {
		await mockStudioServices(page);
		const saved = [];
		const designDoc = await mockFullSyncViews(page, saved);
		await page.goto(`/admin/fullsync/db/_design/app/_view/${view}/edit/`);
		const name = page.locator('input[name="viewEditorName"]');
		await expect(name).toHaveValue(view === 'new-view' ? '' : view);
		const save = page.locator('.view-editor-form button[type="submit"]');
		const refused = page.getByText('That view name is already used').first();
		// 'new-view' is also the marker of the creation in the address of the page
		for (const used of ['by_date', 'new-view']) {
			await name.fill(used);
			await name.press('Enter');
			await expect(refused).toBeVisible();
			await expect(save).toBeEnabled();
			expect(saved).toEqual([]);
		}
		// the messages of the refusals can cover the button for a while
		await name.fill('by_place');
		await name.press('Enter');
		await expect(page).toHaveURL(/_design\/app\/_view\/by_place/);
		expect(saved).toHaveLength(1);
		const { by_place: added, ...others } = saved[0].views;
		expect(added.map).toContain('emit');
		const { by_name: source, ...kept } = designDoc.views;
		expect(others).toEqual(view === 'new-view' ? { ...kept, by_name: source } : kept);
	});
}

test('admin creates a FullSync view in another design document without changing the first one', async ({
	page
}) => {
	await mockStudioServices(page);
	const saved = [];
	await mockFullSyncViews(page, saved);
	await page.goto('/admin/fullsync/db/_design/app/_view/new-view/edit/');
	await page.locator('select[name="viewEditorDesignDoc"]').selectOption('_design/other');
	await page.locator('input[name="viewEditorName"]').fill('by_place');
	await page.locator('.view-editor-form button[type="submit"]').click();
	await expect(page).toHaveURL(/_design\/other\/_view\/by_place/);
	expect(saved.map(({ _id, views }) => [_id, Object.keys(views)])).toEqual([
		['_design/other', ['by_place']]
	]);
});

/**
 * Mocks a FullSync database with two design documents, and collects the ones that are saved.
 * @param {import('@playwright/test').Page} page
 * @param {any[]} saved
 */
async function mockFullSyncViews(page, saved) {
	const designDoc = {
		_id: '_design/app',
		_rev: '1-a',
		language: 'javascript',
		views: {
			by_date: { map: 'function (doc) { emit(doc.date); }' },
			by_name: { map: 'function (doc) { emit(doc.name); }' },
			'new-view': { map: 'function (doc) { emit(doc.created); }' }
		}
	};
	const otherDoc = { _id: '_design/other', _rev: '1-c', language: 'javascript', views: {} };
	// a document that is read again is the one that was saved
	const stored = new Map([designDoc, otherDoc].map((doc) => [doc._id, doc]));
	await page.route('**/fullsync/**', async (route) => {
		const request = route.request();
		if (!['fetch', 'xhr'].includes(request.resourceType())) {
			return route.fallback();
		}
		const { pathname } = new URL(request.url());
		if (request.method() === 'PUT') {
			const doc = request.postDataJSON();
			saved.push(doc);
			stored.set(doc._id, { ...doc, _rev: '2-b' });
			return route.fulfill({ json: { ok: true, id: doc._id, rev: '2-b' } });
		}
		for (const doc of stored.values()) {
			if (pathname.endsWith(`/${doc._id}`)) {
				return route.fulfill({ json: doc });
			}
		}
		return route.fulfill({
			json: {
				total_rows: 2,
				rows: [...stored.values()].map((doc) => ({ id: doc._id, key: doc._id, doc }))
			}
		});
	});
	// the preview server only has the prerendered page of the editor
	await page.route(`**/admin/fullsync/db/**`, (route) =>
		route.request().resourceType() === 'document'
			? route.continue({
					url: new URL(
						'/admin/fullsync/_/_design/_/_view/_/edit/',
						route.request().url()
					).toString()
				})
			: route.fallback()
	);
	return designDoc;
}

test('dashboard recovers a missing Monaco chunk without replaying Execute', async ({ page }) => {
	const executionRequests = [];
	await mockStudioServices(page, { executionRequests });
	await page.route('**/monaco/vs/editor-*.js', (route) =>
		route.fulfill({
			status: 404,
			contentType: 'text/html',
			body: '<html>Old chunk removed by deployment</html>'
		})
	);
	await servePlaceholderPages(page);
	await page.goto(`/dashboard/${projectName}/backend/?view=json#response`);
	await ensureButtonExpanded(page, sequenceName);
	await ensureButtonExpanded(page, /Variables \(1\)/);
	await page.locator('input[name="input"]').fill('draft input');
	await page
		.locator('.requestable-execution__actions button')
		.filter({ hasText: 'Execute' })
		.click();
	const notice = page.locator('#convertigo-chunk-recovery');
	await expect(notice).toBeVisible();
	expect(executionRequests).toHaveLength(1);
	await expect(page.locator('input[name="input"]')).toHaveValue('draft input');
	page.once('dialog', (dialog) => dialog.dismiss());
	await notice.getByRole('button', { name: 'Reload', exact: true }).click();
	await expect(page.locator('input[name="input"]')).toHaveValue('draft input');
	await page.unroute('**/monaco/vs/editor-*.js');
	page.once('dialog', (dialog) => dialog.accept());
	await Promise.all([
		page.waitForEvent('load'),
		notice.getByRole('button', { name: 'Reload', exact: true }).click()
	]);
	await expect(page).toHaveURL(/view=json#response$/);
	await ensureButtonExpanded(page, sequenceName);
	expect(executionRequests).toHaveLength(1);
	await page
		.locator('.requestable-execution__actions button')
		.filter({ hasText: 'Execute' })
		.click();
	await expect(responseEditor(page)).toBeVisible();
	expect(executionRequests).toHaveLength(2);
	await expect(notice).toHaveCount(0);
});

test.describe('dashboard rich comments', () => {
	test.use({ locale: 'fr-FR' });
	test('renders localized comments with Markdown, HTML, tables and safe links', async ({
		page
	}) => {
		const state = createStudioState({
			projectComment:
				'Bibliothèque de **mails**\n\n## Fonctionnement\n\n| Symbole | Valeur |\n|---|---|\n| `imap.host` | localhost |',
			sequenceComment:
				'Renvoie une **liste de navires**\n\n<p>Avec <em>des détails</em> et <a href="https://example.com/help">la documentation</a>.</p>\n\n<script>window.commentExecuted=true</script><img src=x onerror="window.commentExecuted=true"><a href="javascript:alert(1)">Unsafe link</a>\n\n' +
				'More information about these ships.\n'.repeat(8),
			variables: [
				{
					name: 'input',
					value: '',
					comment:
						'<b>Filtre des navires</b><br>' + 'Une longue explication du filtre.<br>'.repeat(8)
				}
			],
			testcases: [{ name: 'PresetInput', comment: 'Un **cas de test**', variable: [] }]
		});
		let requestedLanguage;
		page.on('request', (request) => {
			if (serviceName(request.url()) === 'projects.GetTestPlatform') {
				requestedLanguage = new URLSearchParams(request.postData() ?? '').get('lang');
			}
		});
		await mockStudioServices(page, { state });
		await servePlaceholderPages(page);
		await page.goto(`/dashboard/${projectName}/backend/`);
		await expect(page.getByRole('heading', { name: 'Fonctionnement' })).toBeVisible();
		const projectComment = page.locator('.rich-text').first();
		const projectClip = projectComment.locator('.rich-text__clip');
		await expect(projectComment.getByRole('button', { name: 'Show more', exact: true })).toHaveText(
			'…'
		);
		await expect(projectClip).toHaveCSS('max-height', '96px');
		await projectComment.locator('p').first().click();
		await expect(
			projectComment.getByRole('button', { name: 'Show less', exact: true })
		).toHaveAttribute('aria-expanded', 'true');
		await expect.poll(() => projectClip.evaluate((node) => node.clientHeight)).toBeGreaterThan(96);
		await projectComment.getByRole('button', { name: 'Show less', exact: true }).press('Enter');
		await expect
			.poll(() => projectClip.evaluate((node) => node.clientHeight))
			.toBeLessThanOrEqual(96);
		await projectComment.getByRole('button', { name: 'Show more', exact: true }).click();
		await expect(page.getByRole('table').getByRole('cell', { name: 'localhost' })).toBeVisible();
		await expect.poll(() => requestedLanguage).toBe('fr-FR');
		const sequenceButton = page.getByRole('button', {
			name: `${sequenceName} Renvoie une liste de navires`,
			exact: true
		});
		await sequenceButton.click();
		const sequenceComment = page.locator('.requestable-execution__comment');
		await sequenceComment.getByRole('button', { name: 'Show more', exact: true }).click();
		await expect(page.locator('.requestable-execution__comment strong')).toHaveText(
			'liste de navires'
		);
		await expect(page.locator('.requestable-execution__comment em')).toHaveText('des détails');
		const link = page.getByRole('link', { name: 'la documentation', exact: true });
		await expect(link).toHaveAttribute('href', 'https://example.com/help');
		await expect(link).toHaveAttribute('target', '_blank');
		await link.dispatchEvent('pointerup', { button: 0, isPrimary: true });
		await expect(
			sequenceComment.getByRole('button', { name: 'Show less', exact: true })
		).toHaveAttribute('aria-expanded', 'true');
		await sequenceComment
			.locator('p')
			.first()
			.evaluate((node) => {
				const range = document.createRange();
				range.selectNodeContents(node);
				window.getSelection()?.removeAllRanges();
				window.getSelection()?.addRange(range);
			});
		expect(await page.evaluate(() => window.getSelection()?.toString())).toContain('Renvoie une');
		await sequenceComment
			.locator('p')
			.first()
			.dispatchEvent('pointerup', { button: 0, isPrimary: true });
		await expect(
			sequenceComment.getByRole('button', { name: 'Show less', exact: true })
		).toHaveAttribute('aria-expanded', 'true');
		await page.evaluate(() => window.getSelection()?.removeAllRanges());
		await sequenceComment.locator('p').first().click();
		await expect(
			sequenceComment.getByRole('button', { name: 'Show more', exact: true })
		).toHaveAttribute('aria-expanded', 'false');
		await expect(
			page.locator('.rich-text script, .rich-text img, .rich-text a[href^="javascript:"]')
		).toHaveCount(0);
		await expect(page.getByRole('link', { name: 'Unsafe link' })).toHaveCount(0);
		expect(await page.evaluate(() => window['commentExecuted'])).toBeUndefined();
		const variableComment = page.locator('td .rich-text');
		const more = variableComment.getByRole('button', { name: 'Show more', exact: true });
		await expect(more).toHaveAttribute('aria-expanded', 'false');
		await more.click();
		await expect(
			variableComment.getByRole('button', { name: 'Show less', exact: true })
		).toHaveAttribute('aria-expanded', 'true');
		await expect(sequenceButton).toHaveAttribute('aria-expanded', 'true');
		await ensureButtonExpanded(page, /Test cases \(1\)/);
		await expect(page.locator('.requestable-testcases__grid strong')).toHaveText('cas de test');
		await page.screenshot({
			path: test.info().outputPath('dashboard-comments.png'),
			fullPage: true
		});
	});
});

test('studio redirects authenticated users without the web admin role', async ({ page }) => {
	await mockStudioServices(page, { roles: ['TEST_PLATFORM'] });

	await page.goto('/studio/');

	await expect(page).toHaveURL(/\/dashboard\/$/);
});

test('studio frontend profile exposes a dashboard-like device rail', async ({ page }) => {
	await mockStudioServices(page);
	await page.goto('/studio/');

	await selectTreeNode(page, projectName);
	await page.getByRole('radio', { name: 'Frontend' }).click();

	await expect(page.getByRole('tab', { name: /Devices/ })).toHaveAttribute('aria-selected', 'true');
	await expect(page.getByText('Current device')).toBeVisible();
	await expect(page.getByRole('button', { name: 'Select device Responsive' })).toBeVisible();

	await page.getByRole('button', { name: /Apple iPhone/ }).click();
	await page.getByRole('button', { name: 'Select device iPhone 17 Pro', exact: true }).click();

	await expect(page.getByText('iPhone 17 Pro').first()).toBeVisible();
	await expect(page.getByRole('button', { name: 'Landscape orientation' })).toBeEnabled();

	await page.getByRole('button', { name: 'Landscape orientation' }).click();
	await expect(page.getByText(/iPhone 17 Pro landscape - 874x402/)).toBeVisible();
});

test('studio keeps tree, flow and url synchronized after a flow rename mutation', async ({
	page
}) => {
	const state = createStudioState();
	await mockStudioServices(page, { state });
	await page.goto('/studio/#flow');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Flow', exact: true }).click();

	await flowNodeName(page, 'Init').click();
	await page.getByRole('button', { name: 'Rename step' }).click();
	const input = page.getByRole('textbox', { name: 'Rename step' });
	await expect(input).toBeFocused();
	await input.fill('RenamedInit');
	await input.press('Enter');

	await expect(flowNodeName(page, 'RenamedInit')).toBeVisible();
	await ensureTreeNodeExpanded(page, sequenceId);
	await ensureTreeNodeExpanded(page, `${sequenceId}:st`);
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText(
		'RenamedInit'
	);
	await expect(page).toHaveURL(
		new RegExp(`/studio/${projectName}\\.sq~${sequenceName}\\.st~RenamedInit/$`)
	);
});

test('studio keeps flow and url synchronized after a tree rename mutation', async ({ page }) => {
	const state = createStudioState();
	await mockStudioServices(page, { state });
	await page.goto('/studio/#flow');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Flow', exact: true }).click();
	await ensureTreeNodeExpanded(page, sequenceId);
	await ensureTreeNodeExpanded(page, `${sequenceId}:st`);
	await selectTreeNode(page, initStepId);

	await page.getByRole('button', { name: 'Rename object' }).click();
	const input = page.getByRole('textbox', { name: 'Rename object' });
	await expect(input).toBeFocused();
	await input.fill('TreeRenamedInit');
	await input.press('Enter');

	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText(
		'TreeRenamedInit'
	);
	await expect(flowNodeName(page, 'TreeRenamedInit')).toBeVisible();
	await expect(page).toHaveURL(
		new RegExp(`/studio/${projectName}\\.sq~${sequenceName}\\.st~TreeRenamedInit/$`)
	);
});

test('studio keeps tree, flow and url synchronized after a flow delete mutation', async ({
	page
}) => {
	const state = createStudioState();
	await mockStudioServices(page, { state });
	await page.goto('/studio/#flow');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Flow', exact: true }).click();
	await ensureTreeNodeExpanded(page, sequenceId);
	await ensureTreeNodeExpanded(page, `${sequenceId}:st`);
	await expect(
		page.locator(`button.studio-tree-node__content[data-node-id="${initStepId}"]`)
	).toBeVisible();

	await flowNodeName(page, 'Init').click();
	page.once('dialog', async (dialog) => {
		expect(dialog.message()).toContain('Init');
		await dialog.accept();
	});
	await page.getByRole('button', { name: 'Delete step' }).click();

	await expect(flowNodeName(page, 'Init')).toHaveCount(0);
	await expect(flowNodeName(page, 'return')).toBeVisible();
	await expect(
		page.locator(`button.studio-tree-node__content[data-node-id="${initStepId}"]`)
	).toHaveCount(0);
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText(sequenceName);
	await expect(page).toHaveURL(new RegExp(`/studio/${projectName}\\.sq~${sequenceName}/$`));
});

test('studio adds a palette step from the flow and opens inline rename', async ({ page }) => {
	const state = createStudioState();
	await mockStudioServices(page, { state });
	await page.goto('/studio/#flow');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Flow', exact: true }).click();
	await ensureTreeNodeExpanded(page, sequenceId);
	await ensureTreeNodeExpanded(page, `${sequenceId}:st`);
	await page.getByRole('tab', { name: 'Palette' }).click();
	await expect(paletteItem(page, 'Simple step')).toBeVisible();
	await expect(flowNodeName(page, 'Init')).toBeVisible();

	await dragPaletteItemToFlowNode(page, 'Simple step', initStepId, { xRatio: 0.94 });

	const renameInput = page.getByRole('textbox', { name: 'Rename step' });
	await expect(renameInput).toBeFocused();
	await renameInput.fill('DroppedFromPalette');
	await renameInput.press('Enter');

	const droppedId = `${sequenceId}.st:DroppedFromPalette`;
	await expect(flowNodeName(page, 'DroppedFromPalette')).toBeVisible();
	await expect(
		page.locator(`button.studio-tree-node__content[data-node-id="${droppedId}"]`)
	).toBeVisible();
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText(
		'DroppedFromPalette'
	);
	await expect(page).toHaveURL(
		new RegExp(`/studio/${projectName}\\.sq~${sequenceName}\\.st~DroppedFromPalette/$`)
	);
});

test('studio moves a tree step and keeps flow and url synchronized', async ({ page }) => {
	const state = createStudioState();
	state.steps.splice(1, 0, {
		name: 'Second',
		classname: 'com.twinsoft.convertigo.beans.steps.SimpleStep'
	});
	const returnStepId = `${sequenceId}.st:return`;
	await mockStudioServices(page, { state });
	await page.goto('/studio/#flow');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Flow', exact: true }).click();
	await ensureTreeNodeExpanded(page, sequenceId);
	await ensureTreeNodeExpanded(page, `${sequenceId}:st`);
	await expectTreeStepOrder(page, ['Init', 'Second', 'return']);

	await dragTreeNodeToTreeNode(page, initStepId, returnStepId, {
		yRatio: 0.9,
		beforeDrop: async () => {
			await expect(page.getByText('Move after return')).toBeVisible();
		}
	});

	await expect
		.poll(() => state.steps.map((step) => step.name))
		.toEqual(['Second', 'return', 'Init']);
	await expectTreeStepOrder(page, ['Second', 'return', 'Init']);
	await expect(flowNodeName(page, 'Init')).toBeVisible();
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText('Init');
	await expect(
		page.locator(`button.studio-tree-node__content[data-node-id="${initStepId}"]`)
	).toBeVisible();
	await expect(page).toHaveURL(
		new RegExp(`/studio/${projectName}\\.sq~${sequenceName}\\.st~Init/$`)
	);
});

test('studio reorders structured child steps without collapsing their parent', async ({ page }) => {
	const state = createStudioState({
		steps: [
			{
				name: 'object',
				classname: 'com.twinsoft.convertigo.beans.steps.JsonObjectStep',
				isSourceContainer: true,
				children: [
					{
						name: 'field1',
						classname: 'com.twinsoft.convertigo.beans.steps.JsonFieldStep'
					},
					{
						name: 'field2',
						classname: 'com.twinsoft.convertigo.beans.steps.JsonFieldStep'
					}
				]
			},
			{ name: 'return', classname: 'com.twinsoft.convertigo.beans.steps.ReturnStep' }
		]
	});
	const objectId = `${sequenceId}.st:object`;
	const field1Id = `${objectId}.st:field1`;
	const field2Id = `${objectId}.st:field2`;
	await mockStudioServices(page, { state });
	await page.goto('/studio/#flow');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Flow', exact: true }).click();
	await ensureTreeNodeExpanded(page, sequenceId);
	await ensureTreeNodeExpanded(page, `${sequenceId}:st`);
	await ensureTreeNodeExpanded(page, objectId);
	await expectTreeChildOrder(page, objectId, ['field1', 'field2']);

	await dragTreeNodeToTreeNode(page, field2Id, field1Id, {
		yRatio: 0.1,
		beforeDrop: async () => {
			await expect(page.getByText('Move before field1')).toBeVisible();
		}
	});

	await expect
		.poll(() => state.steps[0].children?.map((step) => step.name))
		.toEqual(['field2', 'field1']);
	await expectTreeChildOrder(page, objectId, ['field2', 'field1']);
	await expectFlowChildOrder(page, objectId, ['field2', 'field1']);
	await expectTreeNodeExpanded(page, objectId);
	await expect(flowNodeName(page, 'field2')).toBeVisible();
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText('field2');
	await expect(page).toHaveURL(
		new RegExp(`/studio/${projectName}\\.sq~${sequenceName}\\.st~object\\.st~field2/$`)
	);
});

test('studio moves a structured flow child before a sibling and keeps tree and url synchronized', async ({
	page
}) => {
	const state = createStudioState({
		steps: [
			{
				name: 'object',
				classname: 'com.twinsoft.convertigo.beans.steps.JsonObjectStep',
				isSourceContainer: true,
				children: [
					{
						name: 'field1',
						classname: 'com.twinsoft.convertigo.beans.steps.JsonFieldStep'
					},
					{
						name: 'field2',
						classname: 'com.twinsoft.convertigo.beans.steps.JsonFieldStep'
					}
				]
			},
			{ name: 'return', classname: 'com.twinsoft.convertigo.beans.steps.ReturnStep' }
		]
	});
	const objectId = `${sequenceId}.st:object`;
	const field1Id = `${objectId}.st:field1`;
	const field2Id = `${objectId}.st:field2`;
	await mockStudioServices(page, { state });
	await page.goto('/studio/#flow');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Flow', exact: true }).click();
	await ensureTreeNodeExpanded(page, sequenceId);
	await ensureTreeNodeExpanded(page, `${sequenceId}:st`);
	await ensureTreeNodeExpanded(page, objectId);
	await page.getByRole('button', { name: 'Expand substeps (2)' }).click();
	await expect(flowNodeName(page, 'field1')).toBeVisible();
	await expect(flowNodeName(page, 'field2')).toBeVisible();

	await selectFlowNode(page, field2Id);
	await dragFlowNodeToFlowNode(page, field2Id, field1Id, {
		xRatio: 0.08,
		beforeDrop: async () => {
			await expect(page.getByText('Before in object')).toBeVisible();
		}
	});

	await expect
		.poll(() => state.steps[0].children?.map((step) => step.name))
		.toEqual(['field2', 'field1']);
	await expectTreeChildOrder(page, objectId, ['field2', 'field1']);
	await expectTreeNodeExpanded(page, objectId);
	await expect(flowNodeName(page, 'field2')).toBeVisible();
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText('field2');
	await expect(page).toHaveURL(
		new RegExp(`/studio/${projectName}\\.sq~${sequenceName}\\.st~object\\.st~field2/$`)
	);
});

/**
 * @param {import('@playwright/test').Page} page
 * @param {string} nodeId
 */
async function expandTreeNode(page, nodeId) {
	const toggle = page.locator(`button.studio-tree-node__toggle-button[data-node-id="${nodeId}"]`);
	await expect(toggle).toBeVisible();
	await toggle.click();
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string} nodeId
 */
async function ensureTreeNodeExpanded(page, nodeId) {
	const toggle = page.locator(`button.studio-tree-node__toggle-button[data-node-id="${nodeId}"]`);
	await expect(toggle).toBeVisible();
	if (
		!(await toggle.evaluate((node) =>
			node.classList.contains('studio-tree-node__toggle-button--open')
		))
	) {
		await toggle.click();
	}
}

/**
 * Serves one FullSync design document; state.readable false makes its reading fail.
 * @param {import('@playwright/test').Page} page
 * @param {{ readable?: boolean, saved?: any[], document?: any }} state
 */
async function mockFullSync(page, state) {
	const designDoc = {
		_id: '_design/app',
		_rev: '1-a',
		language: 'javascript',
		views: { by_date: { map: 'function (doc) { emit(doc.date); }' } }
	};
	await page.route('**/fullsync/**', async (route) => {
		const request = route.request();
		if (!['fetch', 'xhr'].includes(request.resourceType())) {
			return route.fallback();
		}
		const { pathname } = new URL(request.url());
		if (request.method() === 'PUT') {
			state.saved?.push(pathname);
			return route.fulfill({ json: { ok: true, id: 'doc', rev: '2-b' } });
		}
		if (pathname.endsWith('/doc')) {
			return route.fulfill({ json: state.document });
		}
		if (state.readable === false) {
			return route.fulfill({
				status: 500,
				json: { error: 'unavailable', reason: 'The database does not answer' }
			});
		}
		return route.fulfill({
			json: pathname.endsWith('/_design/app')
				? designDoc
				: { total_rows: 1, rows: [{ id: designDoc._id, key: designDoc._id, doc: designDoc }] }
		});
	});
	// the preview server only has the prerendered pages of the placeholders
	await page.route('**/admin/fullsync/db/**', (route) =>
		route.request().resourceType() === 'document'
			? route.continue({
					url: new URL(
						route.request().url().includes('/_design/')
							? '/admin/fullsync/_/_design/_/_view/_/edit/'
							: '/admin/fullsync/_/_/',
						route.request().url()
					).toString()
				})
			: route.fallback()
	);
}

test('admin does not edit a FullSync view it could not read', async ({ page }) => {
	const state = { readable: false };
	await mockStudioServices(page);
	await mockFullSync(page, state);
	await page.goto('/admin/fullsync/db/_design/app/_view/by_date/edit/');
	await expect(page.getByText('The database does not answer').first()).toBeVisible();
	await expect(page.locator('.view-editor-form')).toHaveCount(0);
	state.readable = true;
	await page.getByRole('button', { name: 'Retry', exact: true }).click();
	await expect(page.locator('input[name="viewEditorName"]')).toHaveValue('by_date');
	await expect(page.locator('.view-editor-form')).toContainText('doc.date');
	await expect(page.getByText('The database does not answer')).toHaveCount(0);
});

test('admin keeps the days of a schedule written with their names when its hour changes', async ({
	page
}) => {
	await mockStudioServices(page);
	await page.route('**/admin/services/scheduler.List', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'text/xml',
			body: `<admin><element category="schedules" type="ScheduleCron" name="working-days" description="" enabled="true" cron="0 0 8 ? * MON-FRI" info=""/></admin>`
		})
	);
	await page.goto('/admin/scheduler/');
	await page
		.locator('tr')
		.filter({ hasText: 'working-days' })
		.getByRole('button', { name: 'Edit schedule' })
		.click();
	const dialog = page.getByRole('dialog');
	const cron = dialog.locator('input[name="cron"]');
	await expect(cron).toHaveValue('0 0 8 ? * MON-FRI');
	const hours = dialog.locator('select').filter({ hasText: 'every' }).filter({ hasNotText: '59' });
	await hours.locator('option[value="9"]').click();
	await expect(cron).toHaveValue('0 0 8-9 ? * MON-FRI');
	// a day chosen in the list replaces them
	await dialog
		.locator('select')
		.filter({ hasText: 'Tuesday' })
		.locator('option[value="3"]')
		.click({ modifiers: ['Control'] });
	await expect(cron).toHaveValue('0 0 8-9 ? * 3');
});

/**
 * A button of the row of the project in the administration.
 * @param {import('@playwright/test').Page} page
 * @param {string} name
 */
function projectAction(page, name) {
	return page
		.locator(`tr[data-custom="${projectName}"]`)
		.getByRole('button', { name, exact: true });
}

/**
 * Opens the editor of the project in the administration, with two text properties.
 * @param {import('@playwright/test').Page} page
 */
async function openProjectProperties(page) {
	await page.route('**/admin/services/studio.properties.Get', (route) =>
		route.fulfill({
			json: {
				properties: Object.fromEntries(
					['comment', 'version'].map((name) => [
						name,
						{
							name,
							category: 'Base properties',
							class: 'java.lang.String',
							value: `saved ${name}`,
							originalValue: `saved ${name}`
						}
					])
				)
			}
		})
	);
	await page.goto('/admin/projects/');
	await projectAction(page, 'Edit project configuration').click();
	await expect(page).toHaveURL(new RegExp(`/admin/projects/${projectName}/$`));
	const field = (/** @type {string} */ name) =>
		page.locator(`tr[data-custom="${name}"]`).locator('input, textarea');
	await expect(field('comment')).toHaveValue('saved comment');
	return field;
}

test('admin keeps the properties typed when the server refuses to save them', async ({ page }) => {
	await mockStudioServices(page);
	const field = await openProjectProperties(page);
	let accepted = false;
	/** @type {any[]} */
	const sent = [];
	await page.route('**/admin/services/studio.properties.Set', (route) => {
		sent.push(JSON.parse(new URLSearchParams(route.request().postData() ?? '').get('props') ?? '[]'));
		return route.fulfill(
			accepted
				? { json: { done: true } }
				: { status: 500, json: { error: { message: 'The version is not valid' } } }
		);
	});
	await field('comment').fill('typed comment');
	await field('version').fill('typed version');
	await page.getByRole('button', { name: 'Save changes' }).first().click();
	await page.getByRole('button', { name: 'Yes', exact: true }).click();
	await expect(page.getByText('The version is not valid').first()).toBeVisible();
	accepted = true;
	await field('version').fill('corrected version');
	const save = page.getByRole('button', { name: 'Save changes' }).first();
	await save.click();
	await page.getByRole('button', { name: 'Yes', exact: true }).click();
	await expect(save).toBeDisabled();
	expect(sent[1].map((/** @type {any} */ { name, value }) => [name, value])).toEqual([
		['comment', 'typed comment'],
		['version', 'corrected version']
	]);
});

test('configuration keeps what is typed when the server refuses to save it', async ({ page }) => {
	await mockStudioServices(page);
	const property = {
		name: 'NOTIFICATIONS_SMTP_HOST',
		description: 'SMTP host',
		type: 'Text',
		value: 'old-host',
		originalValue: 'old-host'
	};
	await page.route('**/configuration.List', (route) =>
		route.fulfill({
			json: { admin: { category: { name: 'Notifications', displayName: 'Notifications', property } } }
		})
	);
	let accepted = false;
	/** @type {string[]} */
	const posts = [];
	await page.route('**/configuration.Update', (route) => {
		posts.push(route.request().postData() ?? '');
		if (!accepted) {
			return route.fulfill({ status: 500, json: { error: { message: 'Not saved' } } });
		}
		property.value = property.originalValue = 'new-host';
		return route.fulfill({ json: { admin: { update: { status: 'ok' } } } });
	});
	await page.goto('/admin/config/_/');
	const host = page.locator('[name="NOTIFICATIONS_SMTP_HOST"]');
	const save = page.getByRole('button', { name: 'Save changes' });
	await host.fill('new-host');
	await save.click();
	await page.getByRole('button', { name: 'Yes', exact: true }).click();
	await expect(page.getByText('Not saved').first()).toBeVisible();
	accepted = true;
	await save.click();
	await page.getByRole('button', { name: 'Yes', exact: true }).click();
	await expect(save).toBeDisabled();
	expect(posts).toHaveLength(2);
	expect(posts[1]).toContain('new-host');
	await expect(host).toHaveValue('new-host');
});

test('admin closes the export of a project once its archive is received', async ({ page }) => {
	await mockStudioServices(page);
	await page.route('**/admin/services/projects.ExportOptions', (route) =>
		route.fulfill({
			json: { admin: { options: { option: [{ name: 'includeStubs', display: 'Include stubs' }] } } }
		})
	);
	/** @type {number} */
	let refused = 500;
	let unreachable = true;
	await page.route('**/admin/services/projects.Export', (route) =>
		unreachable
			? route.fulfill({ status: 502, headers: { 'x-c8o-instance-unreachable': 'pod-b' }, json: {} })
			: refused
			? route.fulfill({ status: refused, json: { error: { message: 'The export failed' } } })
			: route.fulfill({
					headers: { 'content-disposition': `attachment; filename="${projectName}.car"` },
					contentType: 'application/octet-stream',
					body: 'archive'
				})
	);
	await page.goto('/admin/projects/');
	await projectAction(page, 'Export project').click();
	const dialog = page.getByRole('dialog').filter({ hasText: 'Include stubs' });
	// the chosen instance is unreachable
	let unanswered = page.waitForResponse('**/admin/services/projects.Export');
	await dialog.getByRole('button', { name: 'Export', exact: true }).click();
	await unanswered;
	await expect(dialog.getByRole('button', { name: 'Export', exact: true })).toBeEnabled();
	unreachable = false;
	await dialog.getByRole('button', { name: 'Export', exact: true }).click();
	await expect(page.getByText('The export failed').first()).toBeVisible();
	await expect(dialog).toBeVisible();
	// the same without an answer of the server
	refused = 503;
	unanswered = page.waitForResponse('**/admin/services/projects.Export');
	await dialog.getByRole('button', { name: 'Export', exact: true }).click();
	await unanswered;
	await expect(dialog.getByRole('button', { name: 'Export', exact: true })).toBeEnabled();
	refused = 0;
	const download = page.waitForEvent('download');
	// the calls are not sent for a while after a silence of the server
	await expect(async () => {
		await dialog.getByRole('button', { name: 'Export', exact: true }).click({ timeout: 3000 });
		await expect(dialog).toHaveCount(0, { timeout: 3000 });
	}).toPass();
	expect((await download).suggestedFilename()).toBe(`${projectName}.car`);
});

test('admin asks before an attachment replaces the unsaved changes of a FullSync document', async ({
	page
}) => {
	const saved = [];
	await mockStudioServices(page);
	await mockFullSync(page, { saved, document: { _id: 'doc', _rev: '1-a', title: 'saved' } });
	await page.goto('/admin/fullsync/db/doc/');
	const editor = page.locator('.doc-editor-shell .monaco-editor').first();
	await expect(editor).toContainText('saved');
	await editor.click();
	await page.keyboard.press('ControlOrMeta+Home');
	await page.keyboard.type(' ');
	await expect(page.getByRole('button', { name: 'Save Changes', exact: true })).toBeEnabled();
	const upload = page.getByRole('button', { name: 'Upload Attachment', exact: true });
	await upload.click();
	await expect(page.getByText('You have unsaved changes!')).toBeVisible();
	await page.getByRole('button', { name: 'No', exact: true }).click();
	await expect(page.locator('input[type="file"][name="attachment"]')).toHaveCount(0);
	await expect(page.getByRole('button', { name: 'Save Changes', exact: true })).toBeEnabled();
	await upload.click();
	await page.getByRole('button', { name: 'Yes', exact: true }).click();
	await expect(page.locator('input[type="file"][name="attachment"]')).toHaveCount(1);
	expect(saved).toEqual([]);
});

test('admin asks before leaving or closing a project with unsaved properties', async ({ page }) => {
	await mockStudioServices(page);
	const field = await openProjectProperties(page);
	await field('comment').fill('typed comment');
	const question = page.getByText('You have unsaved changes!');
	const close = projectAction(page, 'Edit project configuration');
	// a refresh discards nothing
	const refreshed = page.waitForResponse('**/admin/services/projects.List');
	await page.getByRole('button', { name: 'Refresh this page', exact: true }).click();
	await refreshed;
	await expect(question).toHaveCount(0);
	await expect(field('comment')).toHaveValue('typed comment');
	const symbols = page.getByRole('link', { name: 'Symbols', exact: true });
	for (const leave of [close, symbols]) {
		await leave.click();
		await expect(question).toBeVisible();
		await page.getByRole('button', { name: 'No', exact: true }).click();
		await expect(question).toHaveCount(0);
		await expect(field('comment')).toHaveValue('typed comment');
	}
	await close.click();
	await page.getByRole('button', { name: 'Yes', exact: true }).click();
	await expect(field('comment')).toHaveCount(0);
	await close.click();
	await expect(field('comment')).toHaveValue('saved comment');
	await field('comment').fill('typed again');
	await symbols.click();
	await page.getByRole('button', { name: 'Yes', exact: true }).click();
	await expect(page).toHaveURL(/\/admin\/symbols\/$/);
	await expect(question).toHaveCount(0);
});

test('dashboard copies a request when its page is served over HTTP', async ({ page }) => {
	await page.addInitScript(() => {
		// as a browser does outside of HTTPS and localhost
		Object.defineProperty(navigator, 'clipboard', { value: undefined });
		document.addEventListener('copy', () => {
			const field = document.activeElement;
			/** @type {any} */ (window).copied =
				field instanceof HTMLTextAreaElement
					? field.value.slice(field.selectionStart, field.selectionEnd)
					: String(getSelection());
		});
	});
	await mockStudioServices(page);
	await openDashboardBackend(page);
	await ensureButtonExpanded(page, new RegExp(sequenceName));
	await page.getByRole('button', { name: 'Copy request' }).first().click();
	await page.getByRole('button', { name: 'cURL' }).click();
	await expect(page.getByText('Copied cURL').first()).toBeVisible();
	expect(await page.evaluate(() => /** @type {any} */ (window).copied)).toMatch(
		/^curl .*__sequence/s
	);
});

test('admin scrolls again once its dialogs are closed, in any order', async ({ page }) => {
	await mockStudioServices(page);
	await page.route('**/admin/services/global_symbols.Add', (route) =>
		route.fulfill({
			status: 500,
			json: { error: { message: 'Refused for the test', exception: 'java.lang.Exception' } }
		})
	);
	await page.goto('/admin/symbols/');
	const overflow = () => page.evaluate(() => document.body.style.overflow);
	const dialog = page.locator('[role="dialog"]', { hasText: 'Add Symbol' });
	const error = page.locator('[role="dialog"]', { hasText: 'Refused for the test' });
	const open = async () => {
		await page.getByRole('button', { name: 'Add a new global symbol' }).click();
		await expect(dialog).toBeVisible();
	};
	await open();
	expect(await overflow()).toBe('hidden');
	// the dialog listens to the keys once it has the focus
	await expect(dialog.locator(':focus')).toHaveCount(1);
	await page.keyboard.press('Escape');
	await expect(dialog).toHaveCount(0);
	await expect.poll(overflow).toBe('');
	for (const order of [
		[error, dialog],
		[dialog, error]
	]) {
		await open();
		await dialog.locator('input[name="symbolName"]').fill('typed.name');
		await dialog.locator('button', { hasText: 'Add' }).click();
		await expect(error).toBeVisible();
		// it takes the focus once it is completely opened, a click before that is faster than any user
		await expect(error.locator(':focus')).toHaveCount(1);
		for (const [index, closed] of order.entries()) {
			await closed.locator('button', { hasText: /Close|Cancel/ }).dispatchEvent('click');
			await expect(closed).toHaveCount(0);
			await page.waitForTimeout(300);
			// the other one is still there to be read
			if (!index) await expect(order[1]).toBeVisible();
			expect(await overflow()).toBe(index ? '' : 'hidden');
		}
	}
});

test('admin shows an error over a dialog and keeps what is typed in it', async ({ page }) => {
	await mockStudioServices(page);
	await page.route('**/admin/services/global_symbols.Add', (route) =>
		route.fulfill({
			status: 500,
			json: { error: { message: 'Refused for the test', exception: 'java.lang.Exception' } }
		})
	);
	await page.goto('/admin/symbols/');
	await page.getByRole('button', { name: 'Add a new global symbol' }).click();
	const dialog = page.locator('[role="dialog"]', { hasText: 'Add Symbol' });
	await dialog.locator('input[name="symbolName"]').fill('typed.name');
	await dialog.locator('button', { hasText: 'Add' }).click();
	const error = page.locator('[role="dialog"]', { hasText: 'Refused for the test' });
	await expect(error).toContainText('Refused for the test');
	await page.waitForTimeout(400);
	// the dialogs under the last one let the clicks go through: they take them here, to tell which one is seen
	await page.addStyleTag({ content: '[data-scope="dialog"] { pointer-events: auto !important; }' });
	const inFront = await error.evaluate((node) => {
		const { x, y, width, height } = node.getBoundingClientRect();
		return node.contains(document.elementFromPoint(x + width / 2, y + height / 2));
	});
	expect(inFront).toBe(true);
	await error.locator('button', { hasText: 'Close' }).click();
	await expect(error).toHaveCount(0);
	await expect(dialog.locator('input[name="symbolName"]')).toHaveValue('typed.name');
	await page.keyboard.press('Escape');
	await expect(dialog).toHaveCount(0);
});

test('admin shows and keeps the roles given to a user out of the console', async ({ page }) => {
	await mockStudioServices(page);
	const roles = ['LOGS_VIEW', 'LOGS_CONFIG'].map((name) => ({ name }));
	/** @type {string[][]} */
	const saved = [];
	await page.route('**/admin/services/roles.*', (route) => {
		if (serviceName(route.request().url()) === 'roles.Edit') {
			saved.push(new URLSearchParams(route.request().postData() ?? '').getAll('roles'));
			return route.fulfill({ json: { admin: { response: { state: 'success' } } } });
		}
		const role = ['LOGS_VIEW', 'MONITOR_AGENT', 'WEB_ADMIN'].map((name) => ({ name }));
		return route.fulfill({
			json: { admin: { users: { user: [{ name: 'operator', role }] }, roles: { role: roles } } }
		});
	});
	await page.goto('/admin/roles/');
	const row = page.locator('tr', { hasText: 'operator' });
	await expect(row).toContainText('Web Admin');
	await expect(row).toContainText('Monitor Agent');
	await row.getByRole('button', { name: 'Edit user' }).click();
	const dialog = page.getByRole('dialog');
	await dialog.getByRole('button', { name: 'Edit', exact: true }).click();
	await expect(dialog).toHaveCount(0);
	await row.getByRole('button', { name: 'Edit user' }).click();
	await dialog.getByText('Web Admin', { exact: true }).click();
	await dialog.getByRole('button', { name: 'Edit', exact: true }).click();
	await expect(dialog).toHaveCount(0);
	const given = saved.map((names) => names.filter((name) => name.trim()).sort());
	expect(given).toEqual([
		['LOGS_VIEW', 'MONITOR_AGENT', 'WEB_ADMIN'],
		['LOGS_VIEW', 'MONITOR_AGENT']
	]);
});

test('the console tells that its scripts could not be loaded and offers to reload', async ({
	page
}) => {
	await mockStudioServices(page);
	const scripts = '**/_app/immutable/**/*.js';
	await page.route(scripts, (route) => route.abort('connectionrefused'));
	await page.goto('/admin/');
	const notice = page.getByRole('alert');
	await expect(notice).toContainText('This page could not be loaded');
	await page.unroute(scripts);
	await notice.getByRole('button', { name: 'Reload', exact: true }).click();
	await expect(page.getByRole('link', { name: 'Symbols', exact: true })).toBeVisible();
	await expect(notice).toHaveCount(0);
});

test('logs complete a time typed with one digit', async ({ page }) => {
	await mockStudioServices(page);
	await page.clock.setFixedTime('2026-05-06T07:18:09.270Z');
	await page.goto('/admin/logs/_/');
	const time = page.locator('input[maxlength="12"]').first();
	await expect(time).toHaveValue(/^\d\d:17:09,270$/);
	for (const [unit, keys, end, value] of /** @type {[number, string, string, string][]} */ ([
		[0, '9', 'Enter', '09:00:00,000'],
		[0, '1', 'Enter', '01:00:00,000'],
		[0, '2', 'Tab', '02:00:00,000'],
		[0, '23', 'Tab', '23:00:00,000'],
		[3, '7', 'Enter', '00:07:00,000'],
		[3, '4', 'Tab', '00:04:00,000'],
		[6, '7', 'Tab', '00:00:07,000'],
		[9, '7', 'Enter', '00:00:00,007'],
		[0, '1:30', 'Enter', '01:30:00,000'],
		[0, '945', 'Enter', '09:45:00,000'],
		[0, '1234', 'Enter', '12:34:00,000']
	])) {
		await time.fill('00:00:00,000');
		await time.evaluate(
			(/** @type {HTMLInputElement} */ field, start) =>
				field.setSelectionRange(start, start + (start == 9 ? 3 : 2)),
			unit
		);
		for (const key of keys) {
			// some keyboards type their digits with Shift
			await page.keyboard.press('Shift');
			await page.keyboard.press(key);
		}
		await page.keyboard.press(end);
		await expect(time).toHaveValue(value);
	}
});

test('logs search from the time as it is typed or pasted', async ({ page }) => {
	await mockStudioServices(page);
	/** @type {string[]} */
	const starts = [];
	await page.route('**/admin/services/logs.Get', async (route) => {
		starts.push(new URLSearchParams(route.request().postData() ?? '').get('startDate') ?? '');
		await route.fallback();
	});
	await page.goto('/admin/logs/_/');
	const time = page.locator('input[maxlength="12"]').first();
	await expect(time).toHaveValue(/^\d\d:\d\d:\d\d,\d{3}$/);
	for (const typed of ['050607008', '11:12:13,014']) {
		await time.selectText();
		await page.keyboard.type(typed);
		await page.keyboard.press('Enter');
		await expect(time).toHaveValue(typed === '050607008' ? '05:06:07,008' : typed);
	}
	// the minutes only, from their first digit
	await time.focus();
	await time.evaluate((/** @type {HTMLInputElement} */ field) => field.setSelectionRange(3, 5));
	await page.keyboard.type('45');
	await page.keyboard.press('Tab');
	await expect(time).toHaveValue('11:45:13,014');
	// pasted with the mouse: no key goes up
	await time.fill('01:02:03,004');
	await page.keyboard.press('Enter');
	await expect(time).toHaveValue('01:02:03,004');
	starts.length = 0;
	await page.getByRole('button', { name: 'Server search' }).click();
	await expect.poll(() => starts[0]).toMatch(/ 01:02:03,004$/);
});

test('admin tells that the session has ended before asking the login', async ({ page }) => {
	await mockStudioServices(page);
	await page.goto('/admin/symbols/');
	await expect(page.getByRole('button', { name: 'Delete All' })).toBeEnabled();
	let ended = false;
	await page.route('**/admin/services/**', (route) => {
		const url = route.request().url();
		ended ||= url.includes('global_symbols.DeleteAll');
		if (!ended) return route.fallback();
		return route.fulfill({
			json: url.includes('engine.CheckAuthentication')
				? { admin: { authenticated: false } }
				: { error: 'Authentication failure: user not logged in' }
		});
	});
	await page.getByRole('button', { name: 'Delete All' }).click();
	await page.getByRole('dialog').getByRole('button', { name: 'Yes' }).click();
	await expect(page.getByLabel('Username')).toBeVisible();
	await expect(page.getByText('Your session has ended. Log in again to go on.')).toHaveCount(1);
});

for (const { path, open, submit, file, service } of [
	{
		path: '/admin/symbols/',
		open: 'Import global symbols from a .properties file',
		submit: 'Import',
		file: 'global.properties',
		service: 'global_symbols.Import'
	},
	{
		path: '/admin/roles/',
		open: 'Import users and roles from a .json file',
		submit: 'Import',
		file: 'users.json',
		service: 'roles.Import'
	},
	{
		path: '/admin/certificates/',
		open: 'Install a new certificate',
		submit: 'Install',
		file: 'client.p12',
		service: 'certificates.Install'
	},
	{
		path: '/admin/projects/',
		open: 'Import a Remote Project URL',
		submit: 'Import',
		file: '',
		service: 'projects.ImportURL'
	}
]) {
	test(`admin keeps the dialog of a refused ${service}`, async ({ page }) => {
		await mockStudioServices(page);
		let refused = true;
		let answers = false;
		await page.route(`**/admin/services/${service}*`, (route) =>
			route.fulfill({
				status: answers ? 200 : 503,
				json: refused
					? { error: { message: 'Refused for the test' } }
					: { admin: { message: 'done' } }
			})
		);
		await page.goto(path);
		await page.getByRole('button', { name: open, exact: true }).click();
		const dialog = page.getByRole('dialog');
		if (file) {
			await dialog
				.locator('input[type="file"]')
				.setInputFiles({ name: file, mimeType: '', buffer: Buffer.from('test') });
		} else {
			await dialog.locator('input[name="url"]').fill('Demo=https://example.test/demo.git');
		}
		const send = dialog.getByRole('button', { name: submit, exact: true });
		// without an answer of the server, then with a refusal
		const unanswered = page.waitForResponse(`**/admin/services/${service}*`);
		await send.click();
		await unanswered;
		await expect(send).toBeEnabled();
		answers = true;
		// the calls are not sent for a while after a silence of the server
		await expect(async () => {
			// with the keyboard: the messages can cover the buttons of the dialog
			await send.press('Enter', { timeout: 3000 });
			await expect(page.getByText('Refused for the test')).toBeVisible({ timeout: 3000 });
		}).toPass();
		await expect(send).toBeEnabled();
		if (file) {
			await expect(dialog).toContainText(file);
		} else {
			await expect(dialog.locator('input[name="url"]')).toHaveValue(/demo\.git$/);
		}
		refused = false;
		await send.press('Enter');
		await expect(dialog).toHaveCount(0);
	});
}

test('admin saves a scheduled element once when Save is clicked twice', async ({ page }) => {
	await mockStudioServices(page);
	let sent = 0;
	let answers = false;
	await page.route('**/admin/services/scheduler.*', async (route) => {
		if (serviceName(route.request().url()) === 'scheduler.CreateScheduledElements') {
			if (!answers) return route.fulfill({ status: 503 });
			sent++;
			await new Promise((resolve) => setTimeout(resolve, 500));
		}
		await route.fulfill({ json: { admin: {} } });
	});
	await page.goto('/admin/scheduler/');
	await page.getByRole('button', { name: 'New Cron' }).click();
	const dialog = page.getByRole('dialog');
	await dialog.locator('input[name="name"]').fill('nightly');
	// without an answer of the server, nothing typed is lost
	const unanswered = page.waitForResponse('**/scheduler.CreateScheduledElements');
	await dialog.getByRole('button', { name: 'Save' }).click();
	await unanswered;
	await expect(dialog.getByRole('button', { name: 'Save' })).toBeEnabled();
	await expect(dialog.locator('input[name="name"]')).toHaveValue('nightly');
	answers = true;
	// the calls are not sent for a while after a silence of the server
	await expect(async () => {
		await dialog.getByRole('button', { name: 'Save' }).dblclick({ timeout: 3000 });
		await expect(dialog).toHaveCount(0, { timeout: 3000 });
	}).toPass();
	expect(sent).toBe(1);
});

test('admin dialogs give the focus back once closed', async ({ page }) => {
	await mockStudioServices(page);
	await page.goto('/admin/symbols/');
	for (const button of ['Add a new global symbol', 'Delete all global symbols']) {
		const opener = page.getByRole('button', { name: button, exact: true });
		await expect(opener).toBeEnabled();
		await opener.focus();
		await page.keyboard.press('Enter');
		const dialog = page.getByRole('dialog');
		// the dialog listens to the keys once it has the focus
		await expect(dialog.locator(':focus')).toHaveCount(1);
		await page.keyboard.press('Escape');
		await expect(dialog).toHaveCount(0);
		await expect(opener).toBeFocused();
	}
});

test('dashboard variables are not selected by moving the focus through them', async ({ page }) => {
	await mockStudioServices(page);
	await openDashboardBackend(page);
	await ensureButtonExpanded(page, new RegExp(sequenceName));
	await ensureButtonExpanded(page, /Variables \(1\)/);
	const input = page.locator('input[name="input"]');
	const send = page.locator('.requestable-execution').getByText('0 selected');
	await expect(send).toBeVisible();
	await page.getByRole('button', { name: /Variables \(1\)/ }).focus();
	for (let i = 0; i < 5 && !(await input.evaluate((e) => e === document.activeElement)); i++) {
		await page.keyboard.press('Tab');
	}
	await expect(input).toBeFocused();
	await page.keyboard.press('Tab');
	await expect(send).toBeVisible();
	await page.keyboard.press('Shift+Tab');
	await page.keyboard.type('1');
	await expect(send).toHaveCount(0);
	await expect(page.getByText('1 selected')).toBeVisible();
});

test('configuration keeps a stored password unless Clear is clicked', async ({ page }) => {
	await mockStudioServices(page);
	const property = { name: 'NOTIFICATIONS_SMTP_PASSWORD', description: 'SMTP password',
		type: 'PasswordPlain', value: '••••••••••••••••', originalValue: '••••••••••••••••' };
	await page.route('**/configuration.List', (route) => route.fulfill({
		json: { admin: { category: { name: 'Notifications', displayName: 'Notifications', property } } }
	}));
	await page.goto('/admin/config/_/');
	const password = page.locator('[name="NOTIFICATIONS_SMTP_PASSWORD"]');
	const save = page.getByRole('button', { name: 'Save changes' });
	await password.press('x');
	await password.press('Backspace');
	await expect(password).toHaveValue('');
	await expect(save).toBeDisabled();
	await page.getByRole('button', { name: 'Clear SMTP password' }).click();
	await expect(save).toBeEnabled();
});

/**
 * Serves a page of a project, as /dashboard/<project>/backend/, by its prerendered page /dashboard/_/backend/, as the
 * FallbackFilter of the engine does: the preview server of the tests only has the prerendered pages.
 * @param {import('@playwright/test').Page} page
 */
async function servePlaceholderPages(page) {
	await page.route(
		/\/dashboard\/(?!_\/)[^/?#]+\/(backend|frontend|platforms)\/(\?[^#]*)?$/,
		(route) => {
			if (route.request().resourceType() !== 'document') {
				return route.continue();
			}
			const url = new URL(route.request().url());
			url.pathname = url.pathname.replace(/\/dashboard\/[^/]+\//, '/dashboard/_/');
			return route.continue({ url: url.toString() });
		}
	);
}

/**
 * Opens the backend page of the project from the dashboard list: the preview server only serves the prerendered pages.
 * @param {import('@playwright/test').Page} page
 */
async function openDashboardBackend(page) {
	await page.goto('/dashboard/');
	await page.getByRole('link', { name: `Open ${projectName} backend`, exact: true }).click();
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string | RegExp} name
 */
async function ensureButtonExpanded(page, name) {
	const button = page.getByRole('button', { name }).first();
	await expect(button).toBeVisible();
	if ((await button.getAttribute('aria-expanded')) !== 'true') {
		await button.click();
	}
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string} nodeId
 */
async function expectTreeNodeExpanded(page, nodeId) {
	const toggle = page.locator(`button.studio-tree-node__toggle-button[data-node-id="${nodeId}"]`);
	await expect(toggle).toBeVisible();
	await expect(toggle).toHaveClass(/studio-tree-node__toggle-button--open/);
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string} nodeId
 */
async function selectTreeNode(page, nodeId) {
	const content = page.locator(`button.studio-tree-node__content[data-node-id="${nodeId}"]`);
	await expect(content).toBeVisible();
	await content.click();
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string} name
 */
function flowNodeName(page, name) {
	return page.locator('.flow-step-node__name').filter({ hasText: new RegExp(`^${name}$`) });
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string} name
 */
function paletteItem(page, name) {
	return page.locator('.studio-palette__item').filter({ hasText: name });
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string} nodeId
 */
async function selectFlowNode(page, nodeId) {
	await page.evaluate((id) => {
		const node = Array.from(document.querySelectorAll('.svelte-flow__node')).find(
			(item) => item.getAttribute('data-id') === id
		);
		if (!(node instanceof HTMLElement)) {
			throw new Error(`Missing flow node "${id}"`);
		}
		node.dispatchEvent(
			new PointerEvent('pointerdown', {
				bubbles: true,
				cancelable: true,
				composed: true
			})
		);
		node.dispatchEvent(
			new MouseEvent('click', {
				bubbles: true,
				cancelable: true,
				composed: true
			})
		);
	}, nodeId);
	await expect(page.locator(`.svelte-flow__node[data-id="${nodeId}"]`)).toHaveClass(/selected/);
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string} itemName
 * @param {string} targetNodeId
 * @param {{ xRatio?: number, yRatio?: number }} [options]
 */
async function dragPaletteItemToFlowNode(page, itemName, targetNodeId, options = {}) {
	await page.evaluate(
		({ itemName, targetNodeId, xRatio, yRatio }) => {
			const source = Array.from(document.querySelectorAll('.studio-palette__item')).find((node) =>
				node.textContent?.includes(itemName)
			);
			const target = Array.from(document.querySelectorAll('.svelte-flow__node')).find(
				(node) => node.getAttribute('data-id') === targetNodeId
			);
			if (!(source instanceof HTMLElement) || !(target instanceof HTMLElement)) {
				throw new Error(`Missing DnD source "${itemName}" or target "${targetNodeId}"`);
			}
			const rect = target.getBoundingClientRect();
			const dataTransfer = new DataTransfer();
			const classname = source.getAttribute('title') ?? '';
			const payload = {
				type: 'paletteData',
				data: {
					type: 'Dbo',
					id: classname,
					name: itemName,
					classname
				},
				options: {}
			};
			dataTransfer.setData('text/plain', JSON.stringify(payload));
			dataTransfer.setData('palettedata', JSON.stringify(payload));
			dataTransfer.effectAllowed = 'copy';
			dataTransfer.dropEffect = 'copy';
			const eventOptions = {
				bubbles: true,
				cancelable: true,
				dataTransfer,
				clientX: rect.left + rect.width * xRatio,
				clientY: rect.top + rect.height * yRatio
			};
			source.dispatchEvent(new DragEvent('dragstart', eventOptions));
			target.dispatchEvent(new DragEvent('dragenter', eventOptions));
			target.dispatchEvent(new DragEvent('dragover', eventOptions));
			target.dispatchEvent(new DragEvent('drop', eventOptions));
			source.dispatchEvent(new DragEvent('dragend', eventOptions));
		},
		{
			itemName,
			targetNodeId,
			xRatio: options.xRatio ?? 0.5,
			yRatio: options.yRatio ?? 0.5
		}
	);
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string} sourceNodeId
 * @param {string} targetNodeId
 * @param {{ xRatio?: number, yRatio?: number, beforeDrop?: () => Promise<void> }} [options]
 */
async function dragFlowNodeToFlowNode(page, sourceNodeId, targetNodeId, options = {}) {
	await page.evaluate(
		({ sourceNodeId, targetNodeId, xRatio, yRatio }) => {
			const sourceNode = Array.from(document.querySelectorAll('.svelte-flow__node')).find(
				(node) => node.getAttribute('data-id') === sourceNodeId
			);
			const targetNode = Array.from(document.querySelectorAll('.svelte-flow__node')).find(
				(node) => node.getAttribute('data-id') === targetNodeId
			);
			const source = sourceNode?.querySelector('.flow-step-node__drag-handle') ?? sourceNode;
			if (
				!(sourceNode instanceof HTMLElement) ||
				!(targetNode instanceof HTMLElement) ||
				!(source instanceof HTMLElement)
			) {
				throw new Error(`Missing flow DnD source "${sourceNodeId}" or target "${targetNodeId}"`);
			}
			const sourceRect = source.getBoundingClientRect();
			const targetRect = targetNode.getBoundingClientRect();
			const dataTransfer = new DataTransfer();
			const classname = sourceNode.querySelector('.flow-step-node')?.getAttribute('title') ?? '';
			const payload = {
				type: 'treeData',
				data: {
					id: sourceNodeId,
					classname
				},
				options: {}
			};
			dataTransfer.setData('text/plain', JSON.stringify(payload));
			dataTransfer.setData('treedata', JSON.stringify(payload));
			dataTransfer.effectAllowed = 'move';
			dataTransfer.dropEffect = 'move';
			const eventOptions = {
				bubbles: true,
				cancelable: true,
				dataTransfer,
				clientX: targetRect.left + targetRect.width * xRatio,
				clientY: targetRect.top + targetRect.height * yRatio
			};
			source.dispatchEvent(
				new DragEvent('dragstart', {
					...eventOptions,
					clientX: sourceRect.left + sourceRect.width / 2,
					clientY: sourceRect.top + sourceRect.height / 2
				})
			);
			targetNode.dispatchEvent(new DragEvent('dragenter', eventOptions));
			targetNode.dispatchEvent(new DragEvent('dragover', eventOptions));
			const studioWindow = /** @type {StudioFlowTestWindow} */ (window);
			studioWindow.__studioFlowDragContext = {
				sourceNodeId,
				targetNodeId,
				xRatio,
				yRatio,
				dataTransfer
			};
		},
		{
			sourceNodeId,
			targetNodeId,
			xRatio: options.xRatio ?? 0.5,
			yRatio: options.yRatio ?? 0.5
		}
	);
	await options.beforeDrop?.();
	await page.evaluate(() => {
		const studioWindow = /** @type {StudioFlowTestWindow} */ (window);
		const context = studioWindow.__studioFlowDragContext;
		if (!context) {
			throw new Error('Missing flow DnD context');
		}
		const sourceNode = Array.from(document.querySelectorAll('.svelte-flow__node')).find(
			(node) => node.getAttribute('data-id') === context.sourceNodeId
		);
		const targetNode = Array.from(document.querySelectorAll('.svelte-flow__node')).find(
			(node) => node.getAttribute('data-id') === context.targetNodeId
		);
		const source = sourceNode?.querySelector('.flow-step-node__drag-handle') ?? sourceNode;
		if (
			!(sourceNode instanceof HTMLElement) ||
			!(targetNode instanceof HTMLElement) ||
			!(source instanceof HTMLElement)
		) {
			throw new Error(
				`Missing flow DnD source "${context.sourceNodeId}" or target "${context.targetNodeId}"`
			);
		}
		const targetRect = targetNode.getBoundingClientRect();
		const eventOptions = {
			bubbles: true,
			cancelable: true,
			dataTransfer: context.dataTransfer,
			clientX: targetRect.left + targetRect.width * context.xRatio,
			clientY: targetRect.top + targetRect.height * context.yRatio
		};
		targetNode.dispatchEvent(new DragEvent('drop', eventOptions));
		source.dispatchEvent(new DragEvent('dragend', eventOptions));
		delete studioWindow.__studioFlowDragContext;
	});
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string} sourceNodeId
 * @param {string} targetNodeId
 * @param {{ yRatio?: number, beforeDrop?: () => Promise<void> }} [options]
 */
async function dragTreeNodeToTreeNode(page, sourceNodeId, targetNodeId, options = {}) {
	const sourceBox = await treeRowBox(page, sourceNodeId);
	const targetBox = await treeRowBox(page, targetNodeId);
	if (!sourceBox || !targetBox) {
		throw new Error(`Missing tree DnD source "${sourceNodeId}" or target "${targetNodeId}"`);
	}
	await page.mouse.move(sourceBox.x + sourceBox.width / 2, sourceBox.y + sourceBox.height / 2);
	await page.mouse.down();
	await page.mouse.move(
		targetBox.x + targetBox.width / 2,
		targetBox.y + targetBox.height * (options.yRatio ?? 0.5),
		{ steps: 12 }
	);
	await options.beforeDrop?.();
	await page.mouse.up();
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string} nodeId
 */
async function treeRowBox(page, nodeId) {
	return page.evaluate((id) => {
		const content = Array.from(document.querySelectorAll('button.studio-tree-node__content')).find(
			(node) => node.getAttribute('data-node-id') === id
		);
		const row = content?.closest('.studio-tree-node__row');
		if (!(row instanceof HTMLElement)) {
			return null;
		}
		const rect = row.getBoundingClientRect();
		return { x: rect.left, y: rect.top, width: rect.width, height: rect.height };
	}, nodeId);
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string[]} names
 */
async function expectTreeStepOrder(page, names) {
	await expect
		.poll(async () =>
			page.evaluate((currentSequenceId) => {
				return Array.from(document.querySelectorAll('button.studio-tree-node__content'))
					.map((node) => node.getAttribute('data-node-id') ?? '')
					.filter((id) => id.startsWith(`${currentSequenceId}.st:`))
					.map((id) => id.split('.st:').at(-1) ?? id);
			}, sequenceId)
		)
		.toEqual(names);
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string} parentId
 * @param {string[]} names
 */
async function expectTreeChildOrder(page, parentId, names) {
	await expect
		.poll(async () =>
			page.evaluate((currentParentId) => {
				const prefix = `${currentParentId}.st:`;
				return Array.from(document.querySelectorAll('button.studio-tree-node__content'))
					.map((node) => node.getAttribute('data-node-id') ?? '')
					.filter((id) => id.startsWith(prefix) && !id.slice(prefix.length).includes('.st:'))
					.map((id) => id.slice(prefix.length));
			}, parentId)
		)
		.toEqual(names);
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string} parentId
 * @param {string[]} names
 */
async function expectFlowChildOrder(page, parentId, names) {
	await expect
		.poll(async () =>
			page.evaluate((currentParentId) => {
				/**
				 * @param {string} id
				 */
				function localName(id) {
					return id.split('.').at(-1)?.replace(/^st:/, '') ?? id;
				}

				/**
				 * @param {string} id
				 */
				function isDirectChildId(id) {
					if (!id.startsWith(`${currentParentId}.`)) {
						return false;
					}
					const childPath = id.slice(currentParentId.length + 1);
					if (!childPath) {
						return false;
					}
					if (childPath.startsWith('st:')) {
						return !childPath.slice(3).includes('.st:');
					}
					return !childPath.includes('.');
				}

				return Array.from(document.querySelectorAll('.svelte-flow__node'))
					.map((node) => {
						const id = node.getAttribute('data-id') ?? '';
						const rect = node.getBoundingClientRect();
						return { id, x: rect.x, y: rect.y };
					})
					.filter(({ id }) => isDirectChildId(id))
					.sort((left, right) => left.y - right.y || left.x - right.x)
					.map(({ id }) => localName(id));
			}, parentId)
		)
		.toEqual(names);
}

/**
 * @param {import('@playwright/test').Page} page
 */
function responseEditor(page) {
	return page.locator('.monaco-editor').filter({ hasText: 'studioSmoke' });
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {{
 *  roles?: string[],
 *  state?: ReturnType<typeof createStudioState>,
 *  executionRequests?: string[]
 * }} [options]
 */
async function mockStudioServices(page, options = {}) {
	await page.route('**/admin/services/**', async (route) => {
		const request = route.request();
		const service = serviceName(request.url());
		const params = new URLSearchParams(request.postData() ?? '');
		const body = responseForService(service, params, options);

		await route.fulfill({
			status: 200,
			headers: {
				'content-type': 'application/json',
				'x-xsrf-token': 'studio-test-token'
			},
			body: JSON.stringify(body)
		});
	});

	await page.route(`**/projects/${projectName}/.json*`, async (route) => {
		options.executionRequests?.push(route.request().postData() ?? '');
		await route.fulfill({
			status: 200,
			headers: {
				'content-type': 'application/json',
				'x-xsrf-token': 'studio-test-token'
			},
			body: JSON.stringify({ studioSmoke: 'executed' })
		});
	});
}

/**
 * @param {string} url
 */
function serviceName(url) {
	const { pathname } = new URL(url);
	return pathname.split('/admin/services/').at(-1) ?? '';
}

/**
 * @param {string} service
 * @param {URLSearchParams} params
 * @param {{
 *  roles?: string[],
 *  state?: ReturnType<typeof createStudioState>,
 *  executionRequests?: string[]
 * }} [options]
 */
function responseForService(service, params, options = {}) {
	const state = options.state ?? createStudioState();
	switch (service) {
		case 'engine.CheckAuthentication':
			return {
				admin: {
					authenticated: true,
					user: 'admin',
					roles: { role: (options.roles ?? ['WEB_ADMIN']).map((name) => ({ name })) },
					ts: Date.now(),
					tz: 'Europe/Paris'
				}
			};
		case 'projects.List':
			return {
				admin: {
					projects: {
						project: [{ name: projectName, comment: '', ref: [] }]
					}
				}
			};
		case 'projects.GetTestPlatform':
			return testPlatformResponse(state);
		case 'studio.treeview.Get':
			return treeviewResponse(params, state);
		case 'studio.dbo.Accept':
			return acceptDboResponse(params);
		case 'studio.dbo.Add':
			return addDboResponse(params, state);
		case 'studio.dbo.Move':
			return moveDboResponse(params, state);
		case 'studio.dbo.Rename':
			return renameDboResponse(params, state);
		case 'studio.dbo.Remove':
			return removeDboResponse(params, state);
		case 'studio.palette.Get':
			return paletteResponse();
		case 'studio.properties.Get':
			return {
				properties: {
					comment: {
						displayName: 'Comment',
						value: '',
						originalValue: '',
						type: 'java.lang.String',
						isMultiline: true
					}
				}
			};
		default:
			return {};
	}
}

function createStudioState(overrides = {}) {
	return {
		nextStepIndex: 1,
		otherSequences: /** @type {string[]} */ ([]),
		steps: [
			{ name: 'Init', classname: 'com.twinsoft.convertigo.beans.steps.SimpleStep' },
			{ name: 'return', classname: 'com.twinsoft.convertigo.beans.steps.ReturnStep' }
		],
		...overrides
	};
}

/**
 * @param {ReturnType<typeof createStudioState>} state
 */
function testPlatformResponse(state) {
	const executionState =
		/** @type {{ variables?: any[], testcases?: any[], projectComment?: string, sequenceComment?: string, connectors?: any[] }} */ (
			state
		);
	return {
		admin: {
			project: {
				name: projectName,
				comment: executionState.projectComment ?? '',
				connector: executionState.connectors ?? [],
				sequence: [
					{
						name: sequenceName,
						comment: executionState.sequenceComment ?? 'Mocked Studio sequence',
						accessibility: 'Public',
						variable: executionState.variables ?? [
							{
								name: 'input',
								value: '',
								comment: 'Execution variable'
							}
						],
						testcase: executionState.testcases ?? [
							{
								name: 'Default',
								variable: []
							}
						]
					},
					...state.otherSequences.map((name) => ({
						name,
						accessibility: 'Public'
					}))
				]
			}
		}
	};
}

/**
 * @param {URLSearchParams} params
 */
function acceptDboResponse(params) {
	const target = params.get('target') ?? '';
	const position = params.get('position') ?? '';
	if (position === 'inside' && target.startsWith(`${sequenceId}.st:`)) {
		return { accept: false };
	}
	return { accept: true };
}

/**
 * @param {URLSearchParams} params
 * @param {ReturnType<typeof createStudioState>} state
 */
function addDboResponse(params, state) {
	const target = params.get('target') ?? '';
	const position = params.get('position') ?? 'inside';
	const payload = parseServiceJson(params.get('data'));
	const classname = payload?.data?.classname ?? payload?.data?.id ?? '';
	const name = uniqueStepName(state, stepBaseName(classname));
	const index = insertionIndex(state.steps, target, position);
	state.steps.splice(index, 0, { name, classname });
	return {
		done: true,
		id: `${sequenceId}.st:${name}`,
		parentId: sequenceId
	};
}

/**
 * @param {URLSearchParams} params
 * @param {ReturnType<typeof createStudioState>} state
 */
function moveDboResponse(params, state) {
	const target = params.get('target') ?? '';
	const position = params.get('position') ?? 'inside';
	const payload = parseServiceJson(params.get('data'));
	const sourceEntry = findStepEntry(state, payload?.data?.id ?? '');
	if (!sourceEntry) {
		return { done: false };
	}
	const [source] = sourceEntry.siblings.splice(sourceEntry.index, 1);
	const targetParentId =
		position === 'inside' ? target : parentObjectId(target) || sourceEntry.parentId;
	const targetEntry = findStepEntry(state, targetParentId);
	const targetSiblings =
		position === 'inside'
			? targetEntry?.step
				? (targetEntry.step.children ??= [])
				: state.steps
			: (targetEntry?.step?.children ?? state.steps);
	const index = insertionIndex(targetSiblings, target, position);
	targetSiblings.splice(index, 0, source);
	return {
		done: true,
		id: stepId(source, targetParentId),
		parentId: targetParentId,
		previousParentId: sourceEntry.parentId
	};
}

/**
 * @param {URLSearchParams} params
 * @param {ReturnType<typeof createStudioState>} state
 */
function treeviewResponse(params, state) {
	const id = params.get('id') ?? projectName;
	const flow = params.get('flow') === 'true';
	const ids = JSON.parse(params.get('ids') ?? '[]');

	if (Array.isArray(ids) && ids.length) {
		return Object.fromEntries(ids.map((item) => [item, treeviewChildren(item, false, state)]));
	}

	return { children: treeviewChildren(id, flow, state) };
}

/**
 * @param {string} id
 * @param {boolean} flow
 * @param {ReturnType<typeof createStudioState>} state
 */
function treeviewChildren(id, flow, state) {
	if (flow && id === sequenceId) {
		return flowSteps(state);
	}
	const step = findStepEntry(state, id)?.step;
	if (step?.children) {
		return flowSteps({ ...state, steps: step.children }, id);
	}

	switch (id) {
		case projectName:
			return [
				folderNode(`${projectName}:cn`, 'Connectors'),
				folderNode(`${projectName}:sq`, 'Sequences'),
				folderNode(`${projectName}:ref`, 'References')
			];
		case `${projectName}:sq`:
			return [
				treeNode(
					sequenceId,
					sequenceName,
					'com.twinsoft.convertigo.beans.sequences.GenericSequence',
					{
						children: true,
						isSourceContainer: true
					}
				),
				...state.otherSequences.map((name) =>
					treeNode(
						`${projectName}.sq:${name}`,
						name,
						'com.twinsoft.convertigo.beans.sequences.GenericSequence',
						{ children: false }
					)
				)
			];
		case sequenceId:
			return [
				folderNode(`${sequenceId}:st`, 'Steps'),
				folderNode(`${sequenceId}:vr`, 'Variables'),
				folderNode(`${sequenceId}:tc`, 'Test Cases')
			];
		case `${sequenceId}:st`:
			return flowSteps(state);
		default:
			return [];
	}
}

/**
 * @param {URLSearchParams} params
 * @param {ReturnType<typeof createStudioState>} state
 */
function renameDboResponse(params, state) {
	const id = params.get('id') ?? '';
	const name = params.get('name') ?? '';
	const previousName = id.split('.st:').at(-1) ?? '';
	const step = state.steps.find((item) => item.name === previousName);
	if (step && name) {
		step.name = name;
	}
	return { done: Boolean(step && name) };
}

/**
 * @param {string | null} value
 */
function parseServiceJson(value) {
	try {
		return JSON.parse(value ?? '{}');
	} catch {
		return {};
	}
}

/**
 * @param {ReturnType<typeof createStudioState>} state
 * @param {string} baseName
 */
function uniqueStepName(state, baseName) {
	let name = `${baseName}${state.nextStepIndex++}`;
	while (state.steps.some((step) => step.name === name)) {
		name = `${baseName}${state.nextStepIndex++}`;
	}
	return name;
}

/**
 * @param {string} classname
 */
function stepBaseName(classname) {
	if (/returnstep$/i.test(classname)) {
		return 'return';
	}
	return 'SimpleStep';
}

/**
 * @param {any[]} siblings
 * @param {string} target
 * @param {string} position
 */
function insertionIndex(siblings, target, position) {
	const targetName = target.split('.st:').at(-1) ?? '';
	const targetIndex = siblings.findIndex((step) => step.name === targetName);
	if (targetIndex < 0) {
		return siblings.length;
	}
	if (position === 'before' || position === 'first') {
		return targetIndex;
	}
	if (position === 'after') {
		return targetIndex + 1;
	}
	return siblings.length;
}

/**
 * @param {URLSearchParams} params
 * @param {ReturnType<typeof createStudioState>} state
 */
function removeDboResponse(params, state) {
	const id = params.get('id') ?? '';
	const entry = findStepEntry(state, id);
	if (!entry) {
		return { done: false };
	}
	entry.siblings.splice(entry.index, 1);
	return { done: true };
}

/**
 * @param {ReturnType<typeof createStudioState>} state
 */
function flowSteps(state, parentId = sequenceId) {
	return state.steps.map((step) => stepTreeNode(step, parentId));
}

function paletteResponse() {
	return {
		categories: [
			{
				name: 'Steps',
				items: [
					{
						id: 'com.twinsoft.convertigo.beans.steps.SimpleStep',
						name: 'Simple step',
						classname: 'com.twinsoft.convertigo.beans.steps.SimpleStep'
					},
					{
						id: 'com.twinsoft.convertigo.beans.steps.JsonObjectStep',
						name: 'JSON object',
						classname: 'com.twinsoft.convertigo.beans.steps.JsonObjectStep',
						inputs: 1,
						outputs: 1,
						bottomInputs: 1,
						bottomOutputs: 1
					},
					{
						id: 'com.twinsoft.convertigo.beans.steps.JsonFieldStep',
						name: 'JSON field',
						classname: 'com.twinsoft.convertigo.beans.steps.JsonFieldStep'
					},
					{
						id: 'com.twinsoft.convertigo.beans.steps.ReturnStep',
						name: 'Return',
						classname: 'com.twinsoft.convertigo.beans.steps.ReturnStep'
					}
				]
			}
		]
	};
}

/**
 * @param {{ name: string, classname: string, children?: any[], isSourceContainer?: boolean }} step
 * @param {string} parentId
 */
function stepTreeNode(step, parentId) {
	return treeNode(stepId(step, parentId), step.name, step.classname, {
		children: step.children ? true : false,
		isSourceContainer: Boolean(step.isSourceContainer)
	});
}

/**
 * @param {{ name: string }} step
 * @param {string} parentId
 */
function stepId(step, parentId) {
	return `${parentId}.st:${step.name}`;
}

/**
 * @param {string} id
 * @param {string} label
 * @param {string} classname
 * @param {{ children?: boolean | any[], isSourceContainer?: boolean }} [options]
 */
function treeNode(id, label, classname, options = {}) {
	return {
		id,
		name: label,
		label,
		classname,
		icon: 'file',
		children: options.children ?? false,
		isLoop: false,
		isXml: false,
		isSourceContainer: Boolean(options.isSourceContainer)
	};
}

/**
 * @param {string} id
 * @param {string} label
 */
function folderNode(id, label) {
	return {
		id,
		name: label,
		label,
		icon: 'folder',
		children: true
	};
}

/**
 * @param {ReturnType<typeof createStudioState>} state
 * @param {string} id
 */
function findStepEntry(state, id) {
	return findStepEntryInSiblings(state.steps, sequenceId, id);
}

/**
 * @param {any[]} siblings
 * @param {string} parentId
 * @param {string} id
 */
function findStepEntryInSiblings(siblings, parentId, id) {
	for (let index = 0; index < siblings.length; index += 1) {
		const step = siblings[index];
		const currentId = stepId(step, parentId);
		if (currentId === id) {
			return { step, siblings, index, parentId };
		}
		if (step.children) {
			const childEntry = findStepEntryInSiblings(step.children, currentId, id);
			if (childEntry) {
				return childEntry;
			}
		}
	}
	return null;
}

/**
 * @param {string} id
 */
function parentObjectId(id) {
	const index = id.lastIndexOf('.st:');
	return index > 0 ? id.slice(0, index) : '';
}
