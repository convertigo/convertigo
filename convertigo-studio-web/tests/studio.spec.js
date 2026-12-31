import { writeFile } from 'node:fs/promises';
import { expect, test } from '@playwright/test';
import { TURN_MS } from '../src/lib/dashboard/deviceTurn.js';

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
const flowEngineId = `${projectName}.Engine`;
const frontendBuilderId = `${flowEngineId}.frontends.svelte`;
const frontendStructureId = `${frontendBuilderId}.routes.home.structure`;

test('studio project menu previews a reference tag and creates its memberships in one command', async ({
	page
}) => {
	await mockStudioServices(page);
	const members = [projectName, 'Library', 'Leaf'];
	const tags = await mockTagServices(page, {
		projects: [...members, 'Unrelated'],
		referenceTargets: members
	});
	await page.goto('/studio/');
	await openTreeMenu(page, projectName);
	await page.getByRole('menuitem', { name: 'Create tag from references…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await expect(dialog.getByLabel('Label', { exact: true })).toHaveValue(projectName);
	for (const name of members) {
		const checkbox = dialog.getByRole('checkbox', { name: `Include ${name}`, exact: true });
		await expect(checkbox).toBeChecked();
		await expect(checkbox).toBeDisabled();
	}
	await expect(
		dialog.getByRole('checkbox', { name: 'Include Unrelated', exact: true })
	).not.toBeChecked();
	expect(tags.commands).toHaveLength(0);
	await dialog.getByLabel('Label', { exact: true }).fill('Application stack');
	await dialog.getByRole('button', { name: 'Create tag', exact: true }).click();
	await expect.poll(() => tags.commands.length).toBe(1);
	expect(tags.commands[0]).toMatchObject({
		action: 'createFromReferences',
		input: { project: projectName, definition: { label: 'Application stack' } }
	});
	await expect(dialog.getByRole('button', { name: 'Update tag', exact: true })).toBeVisible();
	const leaf = dialog.getByRole('checkbox', { name: 'Include Leaf', exact: true });
	await expect(leaf).toBeEnabled();
	await leaf.uncheck();
	await expect.poll(() => tags.commands.length).toBe(2);
	expect(tags.commands[1]).toMatchObject({ action: 'remove', input: { targets: ['Leaf'] } });
	await dialog.getByRole('button', { name: 'Close', exact: true }).click();
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	await openTreeMenu(page, sequenceId);
	await expect(
		page.getByRole('menuitem', { name: 'Create tag from references…', exact: true })
	).toHaveCount(0);
});

test('studio project membership checks preserve the scrolled list and its DOM rows', async ({
	page
}) => {
	await mockStudioServices(page);
	const names = Array.from({ length: 60 }, (_, i) => `Project${String(i).padStart(2, '0')}`);
	const tags = await mockTagServices(page, { projects: [projectName, ...names] });
	await page.goto('/studio/');
	await openTreeMenu(page, projectName);
	await page.getByRole('menuitem', { name: 'Project tags…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await dialog.getByRole('button', { name: 'Edit Audit', exact: true }).click();
	const list = dialog.locator('.studio-tags__member-list');
	const checkbox = dialog.getByRole('checkbox', { name: 'Include Project40', exact: true });
	await checkbox.scrollIntoViewIfNeeded();
	const before = await list.evaluate((element) => element.scrollTop);
	expect(before).toBeGreaterThan(0);
	const row = await checkbox.elementHandle();
	await checkbox.check();
	await expect.poll(() => tags.commands.length).toBe(1);
	await expect(checkbox).toBeEnabled();
	await expect.poll(() => list.evaluate((element) => element.scrollTop)).toBe(before);
	expect(await row.evaluate((element) => element.isConnected)).toBe(true);
	await checkbox.uncheck();
	await expect.poll(() => tags.commands.length).toBe(2);
	await expect(checkbox).toBeEnabled();
	await expect.poll(() => list.evaluate((element) => element.scrollTop)).toBe(before);
});

test('studio reference tag creation requires a single project selection', async ({ page }) => {
	const projects = [projectName, 'Library'];
	await mockStudioServices(page, { projects });
	const tags = await mockTagServices(page, { projects });
	await page.goto('/studio/');
	await selectTreeNode(page, projectName);
	await page
		.locator('button.studio-tree-node__content[data-node-id="Library"]')
		.click({ modifiers: ['ControlOrMeta'] });
	await openTreeMenu(page, projectName);
	await expect(page.getByRole('menuitem', { name: 'Project tags…', exact: true })).toBeEnabled();
	await expect(
		page.getByRole('menuitem', { name: 'Create tag from references…', exact: true })
	).toHaveCount(0);
	expect(tags.commands).toHaveLength(0);
});

test('studio reference tag creation is disabled when its preview cannot be read', async ({
	page
}) => {
	await mockStudioServices(page);
	const tags = await mockTagServices(page, { referenceError: true });
	await page.goto('/studio/');
	await openTreeMenu(page, projectName);
	await page.getByRole('menuitem', { name: 'Create tag from references…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await expect(dialog.getByRole('alert')).toContainText('Unable to read references of Library');
	await expect(dialog.getByRole('alert')).toContainText('Unreadable fixture');
	await expect(page.getByRole('dialog')).toHaveCount(1);
	await expect(dialog.getByRole('button', { name: 'Create tag', exact: true })).toBeDisabled();
	expect(tags.commands).toHaveLength(0);
});

test('studio reference tags report unavailable libraries without disabling creation', async ({
	page
}) => {
	await mockStudioServices(page);
	const tags = await mockTagServices(page, {
		projects: [projectName, 'Library'],
		referenceTargets: [projectName, 'Library'],
		referenceWarnings: [
			'Library references NotInstalled, which is not in this workspace and will not be included.'
		]
	});
	await page.goto('/studio/');
	await openTreeMenu(page, projectName);
	await page.getByRole('menuitem', { name: 'Create tag from references…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await expect(dialog.getByRole('alert')).toContainText('NotInstalled');
	await expect(dialog.getByLabel('Label', { exact: true })).toBeEnabled();
	await expect(
		dialog.getByRole('checkbox', { name: 'Include Library', exact: true })
	).toBeChecked();
	await expect(dialog.getByRole('button', { name: 'Create tag', exact: true })).toBeEnabled();
	await dialog.getByRole('button', { name: 'Create tag', exact: true }).click();
	await expect(dialog.getByRole('button', { name: 'Update tag', exact: true })).toBeEnabled();
	expect(tags.commands).toHaveLength(1);
});

test('studio reference tag creation also opens from a grouped project occurrence', async ({
	page
}) => {
	await page.addInitScript(() => localStorage.setItem('studio-tags-grouped', 'true'));
	await mockStudioServices(page);
	const tags = await mockTagServices(page, { referenceTargets: [projectName] });
	await page.goto('/studio/');
	await ensureTreeNodeExpanded(page, 'tag-row:fixture-stack');
	await openTreeMenu(page, projectName);
	await page.getByRole('menuitem', { name: 'Create tag from references…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await expect(dialog.getByLabel('Label', { exact: true })).toHaveValue(projectName);
	await expect(dialog.getByRole('button', { name: 'Create tag', exact: true })).toBeEnabled();
	expect(tags.commands).toHaveLength(0);
});

test('studio project action menus remain inside a short viewport', async ({ page }) => {
	await page.setViewportSize({ width: 1280, height: 720 });
	const projects = [...Array.from({ length: 8 }, (_, index) => `Library${index}`), projectName];
	await mockStudioServices(page, { projects });
	await mockTagServices(page, { projects });
	await page.goto('/studio/');
	await openTreeMenu(page, projectName);
	const menu = page.getByRole('menu', { name: `Actions for ${projectName}`, exact: true });
	await expect
		.poll(async () => {
			const bounds = await menu.boundingBox();
			return Boolean(bounds && bounds.y >= 0 && bounds.y + bounds.height <= 720);
		})
		.toBe(true);
	await page.getByRole('menuitem', { name: 'Create tag from references…', exact: true }).click();
	await expect(page.getByRole('dialog').getByLabel('Label', { exact: true })).toHaveValue(
		projectName
	);
});

for (const theme of ['light', 'dark']) {
	test(`studio tags have an opaque elevated dialog in ${theme} mode`, async ({ page }) => {
		await page.addInitScript((value) => localStorage.setItem('theme', value), theme);
		await mockStudioServices(page);
		await mockTagServices(page);
		await page.goto('/studio/');
		await openTreeMenu(page, projectName);
		await page.getByRole('menuitem', { name: 'Project tags…', exact: true }).click();
		const dialog = page.getByRole('dialog');
		await expect(dialog).toBeVisible();
		const appearance = await dialog.evaluate((element) => {
			const style = getComputedStyle(element);
			return {
				background: style.backgroundColor,
				shadow: style.boxShadow,
				border: parseFloat(style.borderTopWidth)
			};
		});
		expect(appearance.background).not.toBe('rgba(0, 0, 0, 0)');
		expect(appearance.background).not.toBe('transparent');
		expect(appearance.shadow).not.toBe('none');
		expect(appearance.border).toBeGreaterThanOrEqual(1);
		await expect(page.locator('html')).toHaveClass(theme === 'dark' ? /dark/ : /^(?!.*\bdark\b)/);
		await page.screenshot({ path: test.info().outputPath('tags-dialog.png') });
	});
}

test('studio tags edit typed contributions and immediately refresh badges', async ({ page }) => {
	await mockStudioServices(page);
	const tags = await mockTagServices(page);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	await selectTreeNode(page, sequenceId);
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Object tags…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await dialog.getByRole('button', { name: 'Edit CRM', exact: true }).click();
	await dialog.getByLabel('Label', { exact: true }).fill('Client <script>');
	// Extension fields belong to the tag definition, outside the Advanced section.
	await expect(dialog.getByLabel('Count', { exact: true })).toBeVisible();
	await dialog.getByLabel('Count', { exact: true }).fill('7');
	await dialog.getByLabel('Enabled', { exact: true }).check();
	await dialog.getByRole('combobox', { name: 'Level', exact: true }).selectOption('high');
	await expect(dialog.getByText('retired — extension unavailable (read only)')).toBeVisible();
	await dialog.getByRole('button', { name: 'Update tag', exact: true }).click();
	await expect.poll(() => tags.commands.length).toBe(1);
	expect(tags.commands[0].input.definition.metadata).toEqual({
		neutral: { count: 7, enabled: true, level: 'high' },
		retired: { preserved: ['ordered', 'values'] }
	});
	await dialog.getByRole('button', { name: 'Close', exact: true }).click();
	await expect(
		page.locator('button.studio-tree-node__content[data-node-id="' + sequenceId + '"]')
	).toContainText('Client <script>');
	await expect(page.getByRole('button', { name: 'Save project - unsaved changes' })).toBeEnabled();
});

test('studio tags edit ordered references through the generic descriptor without raw JSON', async ({
	page
}) => {
	await mockStudioServices(page);
	const tags = await mockTagServices(page, { references: true });
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	await selectTreeNode(page, sequenceId);
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Object tags…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await dialog.getByRole('button', { name: 'Edit CRM', exact: true }).click();
	const resources = dialog.getByRole('group', { name: 'Resources', exact: true });
	await expect(resources).toBeVisible();
	await expect(resources.getByRole('alert')).toContainText('retired');
	await resources.getByRole('button', { name: 'Remove retired', exact: true }).click();
	await resources
		.getByRole('combobox', { name: 'Choose a reference', exact: true })
		.selectOption('Mail');
	await resources.getByRole('button', { name: 'Add', exact: true }).click();
	await resources
		.getByRole('combobox', { name: 'Choose a reference', exact: true })
		.selectOption('B2');
	await resources.getByRole('button', { name: 'Add', exact: true }).click();
	await resources.getByRole('button', { name: 'Move B2 up', exact: true }).click();
	await resources.getByRole('button', { name: 'Move B2 up', exact: true }).click();
	await expect(resources.getByRole('list')).toContainText('1. B2');
	await expect(resources.getByRole('combobox')).not.toContainText('B1');
	await expect(resources.getByRole('alert')).toHaveCount(0);
	await dialog.getByRole('button', { name: 'Update tag', exact: true }).click();
	await expect.poll(() => tags.commands.length).toBe(1);
	expect(tags.commands[0].input.definition.metadata.neutral.resources).toEqual([
		'B2',
		'B1',
		'Mail'
	]);
	await expect(resources.getByRole('list')).toContainText('1. B2');
});

test('studio object tags reorder the tags of the object', async ({ page }) => {
	await mockStudioServices(page);
	const tags = await mockTagServices(page);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	await selectTreeNode(page, sequenceId);
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Object tags…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	const order = dialog.getByRole('list', { name: 'Ordered values' });
	await expect(order.getByRole('listitem').first()).toContainText('1. CRM');
	await dialog.getByRole('button', { name: 'Move CRM down', exact: true }).click();
	await expect.poll(() => tags.commands.length).toBe(1);
	expect(tags.commands[0]).toEqual({
		action: 'reorder',
		input: {
			targets: [sequenceId],
			tagIds: ['41a604a2-4900-437b-9cb8-7209f4152e3a', '5e1012bd-4ab1-452a-8e23-4228586256a2']
		}
	});
	await expect(order.getByRole('listitem').first()).toContainText('1. Audit');
	await expect(dialog.getByRole('button', { name: 'Move Audit up', exact: true })).toBeDisabled();
	await expect(dialog.getByRole('checkbox', { name: 'CRM', exact: true })).toBeChecked();
	await dialog.getByRole('button', { name: 'Close', exact: true }).click();
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Object tags…', exact: true }).click();
	await expect(order.getByRole('listitem').first()).toContainText('1. Audit');
});

test('studio tags enable sequence actions after a direct URL loads its lazy tree', async ({
	page
}) => {
	await page.addInitScript(() => localStorage.setItem('studio-tags-grouped', 'true'));
	await mockStudioServices(page);
	await mockTagServices(page);
	const url = `/studio/${sequenceId.replaceAll(':', '~')}/`;
	// Vite preview lacks the engine's dynamic Studio URL fallback.
	await page.route('**' + url, async (route) => {
		const response = await page.request.get('/studio/_/');
		await route.fulfill({ response });
	});
	await page.goto(url);
	await openTreeMenu(page, sequenceId);
	await expect(page.getByRole('menuitem', { name: 'Object tags…', exact: true })).toBeEnabled();
	await page.keyboard.press('Escape');
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Object tags…', exact: true }).click();
	await expect(
		page.getByRole('dialog').getByRole('checkbox', { name: 'CRM', exact: true })
	).toBeChecked();
});

test('studio tags preserve loaded workspace occurrences after a tag update', async ({ page }) => {
	await page.addInitScript(() => localStorage.setItem('studio-tags-grouped', 'true'));
	await mockStudioServices(page);
	await mockTagServices(page);
	await page.goto('/studio/');
	const tree = page.getByRole('tree', { name: 'Projects' });
	await expect(
		tree.getByRole('button', { name: 'Stack (1)', exact: true }).locator('..').locator('..')
	).toHaveAttribute('aria-expanded', 'true');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	await tree.getByRole('button', { name: 'CRM (1)', exact: true }).click();
	await expandTreeNode(page, sequenceId);
	await expandTreeNode(page, sequenceId + ':st');
	await selectTreeNode(page, sequenceId);
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Object tags…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await dialog.getByRole('button', { name: 'Edit CRM', exact: true }).click();
	await dialog.getByLabel('Label', { exact: true }).fill('Clients');
	await dialog.getByRole('button', { name: 'Update tag', exact: true }).click();
	await expect(dialog.getByText('Modified — save the project to keep these tags.')).toBeVisible();
	await dialog.getByRole('button', { name: 'Close', exact: true }).click();
	await expect(tree.getByRole('button', { name: 'Clients (1)', exact: true })).toBeVisible();
	await expect(
		tree.locator('button.studio-tree-node__content[data-node-id="' + initStepId + '"]')
	).toBeVisible();
	await selectTreeNode(page, initStepId);
	await openTreeMenu(page, initStepId);
	await expect(page.getByRole('menuitem', { name: 'Object tags…', exact: true })).toHaveCount(0);
	await page.keyboard.press('Escape');
});

test('studio tags exclude steps from assignment actions and grouped collections', async ({
	page
}) => {
	await mockStudioServices(page);
	const tags = await mockTagServices(page);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	await selectTreeNode(page, sequenceId);
	await openTreeMenu(page, sequenceId);
	await expect(page.getByRole('menuitem', { name: 'Object tags…', exact: true })).toBeEnabled();
	await page.keyboard.press('Escape');
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Group by tags', exact: true }).click();
	const tree = page.getByRole('tree', { name: 'Projects' });
	// the selected sequence shows in its first occurrence only, under Audit
	const occurrence = tree.locator(
		'button.studio-tree-node__content[data-node-id="' + sequenceId + '"]'
	);
	await expect(occurrence).toHaveCount(1);
	await occurrence
		.locator('..')
		.locator('..')
		.locator(':scope > div > span > button[aria-label="Expand"]')
		.click();
	await expandTreeNode(page, sequenceId + ':st');
	await selectTreeNode(page, initStepId);
	await openTreeMenu(page, initStepId);
	await expect(page.getByRole('menuitem', { name: 'Object tags…', exact: true })).toHaveCount(0);
	await page.keyboard.press('Escape');
	const steps = tree
		.locator('button.studio-tree-node__content[data-node-id="' + sequenceId + ':st"]')
		.locator('..')
		.locator('..');
	await expect(steps.locator('.studio-tree-tag')).toHaveCount(0);
	await expect(
		steps.getByRole('button', { name: /^(Untagged|CRM|Audit)( \(\d+\))?$/ })
	).toHaveCount(0);
	await tree
		.locator('button.studio-tree-node__content[data-node-id="' + sequenceId + '"]')
		.first()
		.click({ modifiers: ['ControlOrMeta'] });
	await openTreeMenu(page, sequenceId);
	await expect(page.getByRole('menuitem', { name: 'Object tags…', exact: true })).toHaveCount(0);
	await page.keyboard.press('Escape');
	expect(tags.commands).toHaveLength(0);
});

test('studio tags display toggles the tag labels of the tree independently of the grouping', async ({
	page
}) => {
	await page.addInitScript(() => localStorage.setItem('studio-tags-displayed', 'false'));
	await mockStudioServices(page);
	await mockTagServices(page);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	const tree = page.getByRole('tree', { name: 'Projects' });
	const sequence = tree.locator(`button.studio-tree-node__content[data-node-id="${sequenceId}"]`);
	await expect(sequence).toBeVisible();
	await expect(sequence.locator('.studio-tree-tag')).toHaveCount(0);
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Group by tags', exact: true }).click();
	await ensureTreeNodeExpanded(page, projectName);
	await ensureTreeNodeExpanded(page, projectName + ':sq');
	// the selected sequence shows in its first occurrence only, under Audit
	await expect(sequence).toHaveCount(1);
	await expect(sequence.locator('.studio-tree-tag')).toHaveCount(0);
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Display tags', exact: true }).click();
	// the occurrence in a tag group shows the other tag of the sequence
	await expect(sequence.locator('.studio-tree-tag')).toHaveCount(1);
	await expect(tree.getByRole('button', { name: 'CRM (1)', exact: true })).toBeVisible();
	expect(await page.evaluate(() => localStorage.getItem('studio-tags-displayed'))).toBe('true');
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Group by tags', exact: true }).click();
	await expect(tree.getByRole('button', { name: 'CRM (1)', exact: true })).toHaveCount(0);
	await expect(sequence.locator('.studio-tree-tag')).toHaveCount(2);
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Display tags', exact: true }).click();
	await expect(sequence.locator('.studio-tree-tag')).toHaveCount(0);
	expect(await page.evaluate(() => localStorage.getItem('studio-tags-displayed'))).toBe('false');
});

test('studio tags keep independent occurrence expansion and deduplicate object commands', async ({
	page
}) => {
	await mockStudioServices(page);
	const tags = await mockTagServices(page);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	await openTreeMenu(page, projectName);
	await page.getByRole('menuitem', { name: 'Group by tags', exact: true }).click();
	const tree = page.getByRole('tree', { name: 'Projects' });
	await expect(tree.getByRole('button', { name: 'Stack (1)', exact: true })).toBeVisible();
	await ensureTreeNodeExpanded(page, projectName);
	await ensureTreeNodeExpanded(page, projectName + ':sq');
	for (const label of ['Audit', 'CRM']) {
		const content = tree.getByRole('button', { name: `${label} (1)`, exact: true });
		await content
			.locator('..')
			.locator('..')
			.locator(':scope > div > span > button[aria-label="Expand"]')
			.click();
	}
	const occurrences = tree.locator(
		'button.studio-tree-node__content[data-node-id="' + sequenceId + '"]'
	);
	await expect(occurrences).toHaveCount(2);
	await expect(occurrences.nth(0).locator('.studio-tree-tag')).toHaveCount(1);
	await expect(occurrences.nth(0)).toContainText('CRM');
	await expect(occurrences.nth(1).locator('.studio-tree-tag')).toHaveCount(1);
	await expect(occurrences.nth(1)).toContainText('Audit');
	const rows = occurrences.locator('..').locator('..');
	await rows.nth(0).locator(':scope > div > span > button[aria-label="Expand"]').click();
	await expect(rows.nth(0)).toHaveAttribute('aria-expanded', 'true');
	await expect(rows.nth(1)).toHaveAttribute('aria-expanded', 'false');
	await occurrences.nth(0).click();
	await occurrences.nth(1).click({ modifiers: ['ControlOrMeta'] });
	await page.keyboard.press('ControlOrMeta+c');
	await expect.poll(() => tags.copies.length).toBe(1);
	expect(JSON.parse(tags.copies[0].get('ids'))).toEqual([sequenceId]);
	await tree.getByRole('button', { name: 'Audit (1)', exact: true }).click({ button: 'right' });
	await expect(page.getByRole('menuitem', { name: 'Object tags…', exact: true })).toHaveCount(0);
	await page.getByRole('menuitem', { name: 'Edit tag…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await expect(dialog.getByLabel('Label', { exact: true })).toHaveValue('Audit');
	await expect(
		dialog.getByRole('checkbox', { name: 'Include TestSequence', exact: true })
	).toBeChecked();
	await dialog.getByRole('button', { name: 'Close', exact: true }).click();
	await tree.getByRole('button', { name: 'Audit (1)', exact: true }).click({ button: 'right' });
	await page.getByRole('menuitem', { name: 'Group by tags', exact: true }).click();
	await expect(tree.getByRole('button', { name: 'Audit (1)', exact: true })).toHaveCount(0);
	await expect(
		tree
			.locator('button.studio-tree-node__content[data-node-id="' + sequenceId + '"]')
			.locator('.studio-tree-tag')
	).toHaveCount(2);
});

test('studio tags immediately refresh a retained group counter after membership removal', async ({
	page
}) => {
	await page.addInitScript(() => localStorage.setItem('studio-tags-grouped', 'true'));
	await mockStudioServices(page);
	await mockTagServices(page, { secondSequence: true });
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	const tree = page.getByRole('tree', { name: 'Projects' });
	await tree.getByRole('button', { name: 'Audit (2)', exact: true }).click();
	await selectTreeNode(page, sequenceId);
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Object tags…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await dialog.getByRole('checkbox', { name: 'Audit', exact: true }).uncheck();
	await expect(dialog.getByText('Modified — save the project to keep these tags.')).toBeVisible();
	await dialog.getByRole('button', { name: 'Close', exact: true }).click();
	await expect(tree.getByRole('button', { name: 'Audit (1)', exact: true })).toBeVisible();
	await expect(tree.getByRole('button', { name: 'Audit (2)', exact: true })).toHaveCount(0);
});

for (const trigger of ['menu', 'F2']) {
	test(`studio tags rename one occurrence with ${trigger} and update both memberships`, async ({
		page
	}) => {
		await page.addInitScript(() => localStorage.setItem('studio-tags-grouped', 'true'));
		await mockStudioServices(page);
		const tags = await mockTagServices(page);
		await page.goto('/studio/');
		await expandTreeNode(page, projectName);
		await expandTreeNode(page, projectName + ':sq');
		const tree = page.getByRole('tree', { name: 'Projects' });
		for (const label of ['Audit', 'CRM'])
			await tree.getByRole('button', { name: `${label} (1)`, exact: true }).click();
		const occurrences = tree.locator(
			`button.studio-tree-node__content[data-node-id="${sequenceId}"]`
		);
		await expect(occurrences).toHaveCount(2);
		const occurrence = occurrences.nth(trigger === 'menu' ? 0 : 1);
		if (trigger === 'menu') {
			await occurrence.click({ button: 'right' });
			await page.getByRole('menuitem', { name: /^Rename\b/ }).click();
		} else {
			await occurrence.click();
			await occurrence.press('F2');
		}
		const input = tree.getByRole('textbox', { name: 'Rename object', exact: true });
		await expect(input).toHaveCount(1);
		await expect(input).toBeFocused();
		await input.fill('RenamedSequence');
		await input.press('Enter');
		await expect(input).toHaveCount(0);
		await expect.poll(() => tags.renames.length).toBe(1);
		expect(tags.renames[0].get('id')).toBe(sequenceId);
		expect(tags.renames[0].get('name')).toBe('RenamedSequence');
		const renamedId = `${projectName}.sq:RenamedSequence`;
		await expect(
			tree.locator(`button.studio-tree-node__content[data-node-id="${renamedId}"]`)
		).toHaveCount(2);
		await expect(occurrences).toHaveCount(0);
		await expect(tree.getByRole('button', { name: 'Audit (1)', exact: true })).toBeVisible();
		await expect(tree.getByRole('button', { name: 'CRM (1)', exact: true })).toBeVisible();
	});
}

test('studio tags retain project capabilities in normal view after workspace refresh', async ({
	page
}) => {
	const projects = [projectName];
	await mockStudioServices(page, { projects });
	await mockTagServices(page, { projects });
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	await openTreeMenu(page, projectName);
	await expect(page.getByRole('menuitem', { name: 'Project tags…', exact: true })).toBeEnabled();
	await page.keyboard.press('Escape');
	projects.push('NewProject');
	await selectTreeNode(page, projectName);
	await page.keyboard.press('F5');
	await openTreeMenu(page, 'NewProject');
	await expect(page.getByRole('menuitem', { name: 'Project tags…', exact: true })).toBeEnabled();
	await page.keyboard.press('Escape');
	await openTreeMenu(page, projectName);
	await expect(page.getByRole('menuitem', { name: 'Project tags…', exact: true })).toBeEnabled();
	await page.keyboard.press('Escape');
	await expect(
		page.locator(`button.studio-tree-node__content[data-node-id="${sequenceId}"]`)
	).toBeVisible();
});

test('studio tags finish membership changes before starting a new tag', async ({ page }) => {
	let release = () => {};
	const pending = new Promise((resolve) => {
		release = () => resolve(undefined);
	});
	await mockStudioServices(page);
	const tags = await mockTagServices(page, { beforeApply: () => pending });
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	await selectTreeNode(page, sequenceId);
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Object tags…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await dialog.getByRole('button', { name: 'Edit CRM', exact: true }).click();
	await dialog.getByRole('checkbox', { name: 'Include TestSequence', exact: true }).uncheck();
	await expect.poll(() => tags.commands.length).toBe(1);
	await expect(dialog.getByRole('button', { name: 'New tag', exact: true })).toBeDisabled();
	release();
	await expect(dialog.getByRole('button', { name: 'New tag', exact: true })).toBeEnabled();
	await dialog.getByRole('button', { name: 'New tag', exact: true }).click();
	await expect(dialog.getByLabel('Label', { exact: true })).toHaveValue('');
	await expect(dialog.getByRole('button', { name: 'Create tag', exact: true })).toBeVisible();
});

test('studio object tags list the objects of every kind of the project', async ({ page }) => {
	await mockStudioServices(page);
	const transactionId = `${projectName}.cn:Http.tr:Charge`;
	const pageId = `${projectName}.MobileApplication.Application.pg:Checkout`;
	const tags = await mockTagServices(page, {
		objects: [
			{ id: transactionId, kind: 'Transaction', label: 'Http › Charge' },
			{ id: pageId, kind: 'Page', label: 'Checkout' }
		]
	});
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Object tags…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await expect(dialog.getByText('Tags of TestSequence (Sequence)', { exact: true })).toBeVisible();
	await dialog.getByRole('button', { name: 'Edit CRM', exact: true }).click();
	await expect(dialog.getByText(`Object tags — ${projectName}`, { exact: true })).toBeVisible();
	const members = dialog.locator('.studio-tags__member');
	await expect(members).toHaveText([
		/TestSequence\s*Sequence/,
		/Http › Charge\s*Transaction/,
		/Checkout\s*Page/
	]);
	await dialog.getByRole('checkbox', { name: 'Include Checkout', exact: true }).check();
	await expect.poll(() => tags.commands.length).toBe(1);
	expect(tags.commands[0]).toMatchObject({ action: 'assign', input: { targets: [pageId] } });
	await expect(
		dialog.getByRole('checkbox', { name: 'Include Checkout', exact: true })
	).toBeChecked();
});

test('studio object tags check the existing tags of the project and create one for the object', async ({
	page
}) => {
	await mockStudioServices(page);
	const tags = await mockTagServices(page);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Object tags…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await expect(dialog.getByText('Tags of TestSequence', { exact: true })).toBeVisible();
	await expect(dialog.getByRole('checkbox', { name: 'Audit', exact: true })).toBeChecked();
	await expect(dialog.getByRole('checkbox', { name: 'CRM', exact: true })).toBeChecked();
	const find = dialog.getByRole('searchbox', { name: 'Find or create a tag', exact: true });
	const create = dialog.getByRole('button', { name: 'Create tag', exact: true });
	await find.fill('crm');
	await expect(create).toBeDisabled();
	await expect(dialog.getByRole('checkbox')).toHaveCount(1);
	await find.fill('Payment');
	await expect(create).toBeEnabled();
	await find.press('Enter');
	await expect.poll(() => tags.commands.length).toBe(2);
	expect(tags.commands[0]).toMatchObject({
		action: 'create',
		input: { definition: { label: 'Payment' } }
	});
	expect(tags.commands[1]).toMatchObject({
		action: 'assign',
		input: { targets: [sequenceId], tagIds: [tags.commands[0].input.id] }
	});
	await expect(find).toHaveValue('');
	await expect(dialog.getByRole('checkbox', { name: 'Payment', exact: true })).toBeChecked();
	await dialog.getByRole('checkbox', { name: 'CRM', exact: true }).uncheck();
	await expect.poll(() => tags.commands.length).toBe(3);
	expect(tags.commands[2]).toMatchObject({
		action: 'remove',
		input: { targets: [sequenceId], tagIds: ['5e1012bd-4ab1-452a-8e23-4228586256a2'] }
	});
	await dialog.getByRole('button', { name: 'Close', exact: true }).click();
	await expect(
		page.locator(`button.studio-tree-node__content[data-node-id="${sequenceId}"]`)
	).toContainText('Payment');
});

test('studio object tags add a tag of some of the selected objects to all of them', async ({
	page
}) => {
	await mockStudioServices(page);
	const tags = await mockTagServices(page, { secondSequence: true });
	const other = `${projectName}.sq:OtherSequence`;
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	await selectTreeNode(page, sequenceId);
	await page
		.locator(`button.studio-tree-node__content[data-node-id="${other}"]`)
		.click({ modifiers: ['ControlOrMeta'] });
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Object tags…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await expect(dialog.getByText('Tags of 2 objects', { exact: true })).toBeVisible();
	const audit = dialog.getByRole('checkbox', { name: 'Audit', exact: true });
	const crm = dialog.getByRole('checkbox', { name: 'CRM', exact: true });
	await expect(audit).toBeChecked();
	await expect(crm).not.toBeChecked();
	expect(await crm.evaluate((input) => /** @type {HTMLInputElement} */ (input).indeterminate)).toBe(
		true
	);
	// the order of tags belongs to a single object
	await expect(dialog.getByRole('list', { name: 'Ordered values' })).toHaveCount(0);
	await crm.click();
	await expect.poll(() => tags.commands.length).toBe(1);
	expect(tags.commands[0]).toMatchObject({
		action: 'assign',
		input: { targets: [sequenceId, other], tagIds: ['5e1012bd-4ab1-452a-8e23-4228586256a2'] }
	});
	await expect(crm).toBeChecked();
	await expect
		.poll(() => crm.evaluate((input) => /** @type {HTMLInputElement} */ (input).indeterminate))
		.toBe(false);
});

test('studio object tags open a tag with all its members and come back to the object', async ({
	page
}) => {
	await mockStudioServices(page);
	await mockTagServices(page);
	await page.goto('/studio/');
	await openTreeMenu(page, projectName);
	await page.getByRole('menuitem', { name: 'Project tags…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await expect(dialog.getByText(`Tags of ${projectName}`, { exact: true })).toBeVisible();
	await dialog.getByRole('button', { name: 'Edit CRM', exact: true }).click();
	await expect(dialog.getByText('Project tags', { exact: true })).toBeVisible();
	await expect(dialog.getByLabel('Label', { exact: true })).toHaveValue('CRM');
	await expect(
		dialog.getByRole('checkbox', { name: `Include ${projectName}`, exact: true })
	).toBeVisible();
	await dialog
		.getByRole('button', { name: `Back to the tags of ${projectName}`, exact: true })
		.click();
	await expect(dialog.getByText(`Tags of ${projectName}`, { exact: true })).toBeVisible();
	await dialog.getByRole('button', { name: 'Manage tags…', exact: true }).click();
	await expect(dialog.getByLabel('Label', { exact: true })).toHaveValue('Audit');
});

test('studio tags clear the modified mark of a project once it is saved', async ({ page }) => {
	await mockStudioServices(page);
	await mockTagServices(page);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	await selectTreeNode(page, sequenceId);
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Object tags…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await dialog.getByRole('checkbox', { name: 'Audit', exact: true }).uncheck();
	await expect(dialog.getByText('Modified — save the project to keep these tags.')).toBeVisible();
	await dialog.getByRole('button', { name: 'Close', exact: true }).click();
	const label = page.locator(
		`button.studio-tree-node__content[data-node-id="${projectName}"] .studio-tree-node__label`
	);
	await expect(label).toHaveClass(/studio-tree-node__label--modified/);
	await page.getByRole('button', { name: 'Save project - unsaved changes', exact: true }).click();
	await expect(page.getByRole('button', { name: 'Save project', exact: true })).toBeVisible();
	await expect(label).not.toHaveClass(/studio-tree-node__label--modified/);
});

test('studio tree menus open with their actions so that their items do not move', async ({
	page
}) => {
	await mockStudioServices(page);
	await mockTagServices(page);
	await page.route('**/admin/services/studio.treeview.ContextMenu', async (route) => {
		await new Promise((resolve) => setTimeout(resolve, 200));
		await route.fulfill({
			json: {
				menu: {
					items: Array.from({ length: 6 }, (_, index) => ({
						id: `fixture.action${index}`,
						label: `Fixture action ${index}`,
						group: 'Fixture',
						enabled: true
					}))
				}
			}
		});
	});
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	await page
		.locator(`button.studio-tree-node__content[data-node-id="${sequenceId}"]`)
		.click({ button: 'right' });
	const item = page.getByRole('menuitem', { name: 'Object tags…', exact: true });
	await expect(item).toBeVisible();
	// the menu shows once its actions are loaded, not before with a row that they replace
	expect(await page.getByRole('menuitem', { name: 'Loading actions…' }).count()).toBe(0);
	await expect(page.getByRole('menuitem', { name: 'Fixture action 5', exact: true })).toBeVisible();
	const before = await item.boundingBox();
	await page.waitForTimeout(300);
	expect(await item.boundingBox()).toEqual(before);
});

test('studio tags reveal an object in a single of its occurrences', async ({ page }) => {
	await page.addInitScript(() => localStorage.setItem('studio-tags-grouped', 'true'));
	await mockStudioServices(page);
	await mockTagServices(page);
	const url = `/studio/${initStepId.replaceAll(':', '~')}/`;
	await page.route('**' + url, async (route) => {
		const response = await page.request.get('/studio/_/');
		await route.fulfill({ response });
	});
	await page.goto(url);
	const tree = page.getByRole('tree', { name: 'Projects' });
	const steps = tree.locator(`button.studio-tree-node__content[data-node-id="${initStepId}"]`);
	// nothing is opened toward the step: its first occurrence opens, under Audit
	await expect(steps).toHaveCount(1);
	const group = (/** @type {string} */ label) =>
		tree
			.getByRole('button', { name: `${label} (1)`, exact: true })
			.locator('..')
			.locator('..');
	await expect(group('Audit')).toHaveAttribute('aria-expanded', 'true');
	await expect(group('CRM')).toHaveAttribute('aria-expanded', 'false');
});

test('studio tags keep the occurrence opened toward a selected object', async ({ page }) => {
	await page.addInitScript(() => localStorage.setItem('studio-tags-grouped', 'true'));
	await mockStudioServices(page);
	await mockTagServices(page);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	const tree = page.getByRole('tree', { name: 'Projects' });
	const group = (/** @type {string} */ label) =>
		tree
			.getByRole('button', { name: `${label} (1)`, exact: true })
			.locator('..')
			.locator('..');
	await group('CRM').locator(':scope > div > span > button[aria-label="Expand"]').click();
	const sequences = tree.locator(`button.studio-tree-node__content[data-node-id="${sequenceId}"]`);
	await expect(sequences).toHaveCount(1);
	await sequences
		.locator('..')
		.locator('..')
		.locator(':scope > div > span > button[aria-label="Expand"]')
		.click();
	await expandTreeNode(page, sequenceId + ':st');
	await tree.locator(`button.studio-tree-node__content[data-node-id="${initStepId}"]`).click();
	await expect(page).toHaveURL(new RegExp(initStepId.replaceAll(':', '~')));
	// the selection already shows under CRM: the occurrence under Audit stays closed
	await page.waitForTimeout(500);
	await expect(group('Audit')).toHaveAttribute('aria-expanded', 'false');
	await expect(
		tree.locator(`button.studio-tree-node__content[data-node-id="${initStepId}"]`)
	).toHaveCount(1);
});

test.describe('work not applied or not saved', () => {
	/** @param {import('@playwright/test').Page} page */
	async function openProjectProperties(page) {
		await page.route('**/admin/services/studio.properties.Get', (route) =>
			route.fulfill({
				json: {
					properties: {
						Comment: {
							name: 'comment',
							displayName: 'Comment',
							category: 'Base properties',
							class: 'java.lang.String',
							kind: 'dbo',
							isMultiline: true,
							value: '',
							originalValue: ''
						}
					}
				}
			})
		);
		await selectTreeNode(page, projectName);
		await page.getByRole('tab', { name: 'Properties', exact: true }).click();
		await expect(propertyComment(page)).toBeVisible();
	}

	/** @param {import('@playwright/test').Page} page */
	function propertyComment(page) {
		return page.locator('.studio-properties textarea').first();
	}

	/** @param {import('@playwright/test').Page} page */
	async function typeCode(page) {
		await page.getByRole('button', { name: 'Open code editor' }).first().click();
		const editor = page.locator('.studio-editor .monaco-editor').first();
		await expect(editor).toBeVisible({ timeout: 20000 });
		await editor.locator('.view-lines').click();
		await page.keyboard.type('typedCode');
		await expect(editor).toContainText('typedCode');
	}

	/** @param {import('@playwright/test').Page} page the kinds of the dialogs, all accepted */
	function dialogs(page) {
		/** @type {string[]} */
		const seen = [];
		page.on('dialog', async (dialog) => {
			seen.push(dialog.type());
			await dialog.accept();
		});
		return seen;
	}

	test('typed code comes back with its closed view, and the browser asks before it leaves', async ({
		page
	}) => {
		const seen = dialogs(page);
		await mockStudioServices(page);
		await page.goto('/studio/');
		await openProjectProperties(page);
		await typeCode(page);
		await page.getByRole('button', { name: 'Close the Code view' }).click();
		await expect(page.locator('.studio-editor .monaco-editor')).toHaveCount(0);
		await page.getByRole('button', { name: 'Open code editor' }).first().click();
		await expect(page.locator('.studio-editor .monaco-editor').first()).toContainText('typedCode');
		expect(seen).toEqual([]);
		await page.reload();
		expect(seen).toEqual(['beforeunload']);
	});

	test('typed code comes back after the login an expired session asks', async ({ page }) => {
		await mockStudioServices(page);
		const checked = page.waitForResponse('**/engine.CheckAuthentication');
		await page.goto('/studio/');
		const authentication = await (await checked).json();
		await openProjectProperties(page);
		let expired = false;
		await page.route('**/admin/services/**', async (route) => {
			const service = route.request().url();
			if (!expired) return route.fallback();
			if (service.includes('engine.Authenticate')) {
				expired = false;
				return route.fulfill({ json: authentication });
			}
			await route.fulfill({
				json: service.includes('engine.CheckAuthentication')
					? { admin: { authenticated: false } }
					: { error: 'Authentication failure: user not logged in' }
			});
		});
		await typeCode(page);
		expired = true;
		await page.getByRole('tab', { name: 'Palette', exact: true }).click();
		await page.locator('.studio-tree-node__toggle-button').first().click();
		await page.getByLabel('Username').fill('admin');
		await page.getByLabel('Password', { exact: true }).fill('password');
		await page.getByRole('button', { name: 'Login' }).click();
		await page.getByRole('tab', { name: 'Code', exact: true }).click();
		await expect(page.locator('.studio-editor .monaco-editor').first()).toContainText('typedCode');
	});

	/**
	 * The properties of the project, with two texts whose engine answers slowly.
	 * @param {import('@playwright/test').Page} page
	 * @returns {Promise<Record<string, string>>} what the engine has
	 */
	async function openSlowProperties(page) {
		await mockStudioServices(page);
		/** @type {Record<string, string>} */
		const engine = { comment: '', label: '' };
		let delay = 0;
		await page.route('**/admin/services/studio.properties.*', async (route) => {
			await new Promise((resolve) => setTimeout(resolve, delay));
			if (route.request().url().endsWith('Set')) {
				const params = new URLSearchParams(route.request().postData() ?? '');
				for (const { name, value } of JSON.parse(params.get('props') ?? '[]')) engine[name] = value;
				await route.fulfill({ json: { done: true, id: projectName } });
				return;
			}
			const properties = Object.entries(engine).map(([name, value]) => ({
				name,
				displayName: name,
				category: 'Base properties',
				class: 'java.lang.String',
				kind: 'dbo',
				isMultiline: true,
				value
			}));
			await route.fulfill({
				json: { properties: Object.fromEntries(properties.map((row) => [row.name, row])) }
			});
		});
		await page.goto('/studio/');
		await selectTreeNode(page, projectName);
		await page.getByRole('tab', { name: 'Properties', exact: true }).click();
		await expect(page.locator('.studio-properties textarea')).toHaveCount(2);
		delay = 600;
		return engine;
	}

	test('a property typed while another one is applied stays as it is typed', async ({ page }) => {
		const engine = await openSlowProperties(page);
		const fields = page.locator('.studio-properties textarea');
		await fields.nth(0).fill('first');
		await fields.nth(1).click();
		await page.keyboard.type('typed meanwhile', { delay: 130 });
		// the first one is applied, then the properties are read again
		await page.waitForTimeout(1500);
		await page.screenshot({ path: test.info().outputPath('typed-meanwhile.png') });
		expect(engine.comment).toBe('first');
		await expect(fields.nth(0)).toHaveValue('first');
		await expect(fields.nth(1)).toHaveValue('typed meanwhile');
	});

	test('a property left while another one is applied is applied next', async ({ page }) => {
		const engine = await openSlowProperties(page);
		const fields = page.locator('.studio-properties textarea');
		await fields.nth(0).fill('first');
		await fields.nth(1).click();
		await page.waitForTimeout(350);
		await fields.nth(1).fill('second');
		await fields.nth(0).click();
		await expect.poll(() => engine).toEqual({ comment: 'first', label: 'second' });
		await expect(fields.nth(1)).toHaveValue('second');
	});

	test('the browser asks before it leaves with a property typed and not applied', async ({
		page
	}) => {
		const seen = dialogs(page);
		await mockStudioServices(page);
		await page.goto('/studio/');
		await openProjectProperties(page);
		await propertyComment(page).fill('typed');
		await page.reload();
		expect(seen).toEqual(['beforeunload']);
	});

	test('a project the engine holds modified asks before its reload, also in a new page', async ({
		page
	}) => {
		/** @type {string[]} */
		const questions = [];
		page.on('dialog', async (dialog) => {
			questions.push(dialog.message());
			await dialog.dismiss();
		});
		await mockStudioServices(page);
		await page.route('**/admin/services/studio.treeview.Get', async (route) => {
			const params = new URLSearchParams(route.request().postData() ?? '');
			if (params.has('id') || params.has('ids')) return route.fallback();
			await route.fulfill({
				json: { children: [{ id: projectName, name: projectName, children: true, modified: true }] }
			});
		});
		await page.goto('/studio/');
		await expect(page.getByRole('button', { name: /^Save all/ })).toBeEnabled();
		await page.getByRole('button', { name: 'Reload project', exact: true }).click();
		await expect.poll(() => questions.length).toBe(1);
		expect(questions[0]).toContain('has unsaved changes');
	});

	for (const [action, service, button] of [
		['save', 'studio.dbo.Save', 'Save project - unsaved changes'],
		['reload', 'projects.Reload', 'Reload project']
	]) {
		test(`a project keeps its unsaved mark when the server does not answer its ${action}`, async ({
			page
		}) => {
			dialogs(page);
			await mockStudioServices(page);
			await page.route('**/admin/services/studio.treeview.Get', async (route) => {
				const params = new URLSearchParams(route.request().postData() ?? '');
				if (params.has('id') || params.has('ids')) return route.fallback();
				await route.fulfill({
					json: {
						children: [{ id: projectName, name: projectName, children: true, modified: true }]
					}
				});
			});
			let calls = 0;
			await page.route(`**/admin/services/${service}`, (route) => {
				calls++;
				return route.fulfill({ status: 503 });
			});
			await page.goto('/studio/');
			await selectTreeNode(page, projectName);
			await page.getByRole('button', { name: button, exact: true }).click();
			await expect.poll(() => calls).toBe(1);
			await expect(page.getByRole('button', { name: 'Reload project', exact: true })).toBeEnabled();
			await expect(
				page.getByRole('button', { name: 'Save project - unsaved changes', exact: true })
			).toBeEnabled();
		});
	}

	test('a project replaced elsewhere tells where its unsaved changes are kept', async ({
		page
	}) => {
		await mockStudioServices(page);
		const events = await routeAdminEvents(page);
		await page.goto('/studio/');
		await selectTreeNode(page, projectName);
		events.send({
			topic: 'projects.changed',
			payload: {
				project: projectName,
				reason: 'project.replaced',
				folder: '_private/unsaved/20261223-040000',
				kept: true
			}
		});
		await expect(page.getByText(`Project "${projectName}" replaced`)).toBeVisible();
		await expect(page.getByText('_private/unsaved/20261223-040000')).toBeVisible();
		// a stopped engine puts nothing in its place
		events.send({
			topic: 'projects.changed',
			payload: {
				project: projectName,
				reason: 'project.unloaded',
				folder: '_private/unsaved/20261223-050000',
				kept: true
			}
		});
		await expect(page.getByText(`Project "${projectName}" unloaded`)).toBeVisible();
		await expect(page.getByText('_private/unsaved/20261223-050000')).toBeVisible();
	});

	test('the configuration whose values never came leaves without a question', async ({ page }) => {
		await mockStudioServices(page);
		await page.route('**/configuration.List', (route) => route.fulfill({ status: 503 }));
		await page.goto('/admin/config/_/');
		await page.locator('a[href*="/admin/connections"]').first().click();
		await expect(page).toHaveURL(/\/admin\/connections\//);
		await expect(page.getByText('You have unsaved changes!')).toHaveCount(0);
	});
});

test.describe('source control of several projects', () => {
	/**
	 * Two projects in their own repositories, each with a stash.
	 * @param {import('@playwright/test').Page} page
	 * @param {any} [state] what else their status tells
	 * @param {boolean} [modified] whether the first one has changes not saved
	 * @returns {Promise<URLSearchParams[]>} the requests of the source control
	 */
	async function openSourceControl(page, state, modified = false) {
		await mockStudioServices(page, { projects: [projectName, 'Library'] });
		if (modified) {
			await page.route('**/admin/services/studio.treeview.Get', async (route) => {
				const params = new URLSearchParams(route.request().postData() ?? '');
				if (params.has('id') || params.has('ids')) return route.fallback();
				await route.fulfill({
					json: {
						children: [{ id: projectName, name: projectName, children: true, modified: true }]
					}
				});
			});
		}
		/** @type {URLSearchParams[]} */
		const requests = [];
		await page.route('**/admin/services/studio.git.SourceControl', (route) => {
			const params = new URLSearchParams(route.request().postData() ?? '');
			requests.push(params);
			const name = params.get('projectName');
			const status = {
				repository: true,
				branch: 'main',
				head: 'abcdef0',
				staged: [],
				changes: [],
				stashCount: 1,
				...state
			};
			return route.fulfill({
				json:
					params.get('action') === 'stashes'
						? {
								...status,
								stashes: [
									{
										index: 0,
										id: name === projectName ? 'aaaaaaa' : 'bbbbbbb',
										subject: `Stash of ${name}`,
										time: 1
									}
								]
							}
						: status
			});
		});
		await page.goto('/studio/');
		await selectTreeNode(page, projectName);
		await page.getByRole('button', { name: 'Source control', exact: true }).first().click();
		await expect(page.getByRole('textbox', { name: 'Commit message' })).toBeVisible();
		return requests;
	}

	/**
	 * The Projects tree and the source control are tabs of the same dock.
	 * @param {import('@playwright/test').Page} page
	 * @param {string} name
	 */
	async function selectProject(page, name) {
		await page.getByRole('tab', { name: 'Projects', exact: true }).click();
		await selectTreeNode(page, name);
		await page.getByRole('tab', { name: 'Source control', exact: true }).click();
	}

	test('the message and the stashes of a project do not follow to another one', async ({
		page
	}) => {
		await openSourceControl(page);
		const message = page.getByRole('textbox', { name: 'Commit message' });
		await message.fill('Fix the orders');
		await page.getByRole('button', { name: 'Stashes' }).click();
		await expect(page.getByText(`Stash of ${projectName}`)).toBeVisible();

		await selectProject(page, 'Library');
		await expect(message).toHaveValue('');
		await expect(page.getByText(`Stash of ${projectName}`)).toHaveCount(0);
		await message.fill('Add a helper');

		// the message typed waits for its project
		await selectProject(page, projectName);
		await expect(message).toHaveValue('Fix the orders');
		await selectProject(page, 'Library');
		await expect(message).toHaveValue('Add a helper');
	});

	test('an action on a stash names the stash shown, not only its place in the list', async ({
		page
	}) => {
		page.on('dialog', (dialog) => dialog.accept());
		const requests = await openSourceControl(page);
		await page.getByRole('button', { name: 'Stashes' }).click();
		for (const action of ['Apply', 'Pop', 'Drop']) {
			await page.getByRole('button', { name: `${action} stash@{0}` }).click();
			await expect
				.poll(() => requests.find((params) => params.get('action') === `stash${action}`))
				.toBeTruthy();
			const request = requests.find((params) => params.get('action') === `stash${action}`);
			expect(request?.get('commit')).toBe('aaaaaaa');
		}
	});

	test('the changes of a file show side by side in the code editor, and leave it as it was', async ({
		page
	}) => {
		await openSourceControl(page, {
			changes: [{ path: 'notes.txt', kind: 'modified' }],
			diff: [
				'diff --git a/notes.txt b/notes.txt',
				'@@ -1,3 +1,3 @@',
				' kept line',
				'-limit = 500',
				'+limit = 1000',
				' last line',
				''
			].join('\n')
		});
		await page.getByRole('button', { name: 'notes.txt', exact: true }).click();
		const comparison = page.locator('.studio-comparison');
		await expect(comparison.locator('.editor.original')).toContainText('limit = 500');
		await expect(comparison.locator('.editor.modified')).toContainText('limit = 1000');
		await expect(comparison.locator('.editor.modified')).toContainText('last line');
		await expect(page.getByText('notes.txt, changed since the last commit')).toBeVisible();
		await expect(page.getByRole('textbox', { name: 'Commit message' })).toBeVisible();
		await page.getByRole('button', { name: 'Close notes.txt (changes)' }).click();
		await expect(comparison).toHaveCount(0);
	});

	test('a commit of the history shows its files, and the changes of one of them', async ({
		page
	}) => {
		await openSourceControl(page, {
			commits: [
				{ id: 'abcdef0', subject: 'Raise the limit', author: 'Ada', time: 1, parents: ['1234567'] }
			],
			commit: { body: 'Raise the limit', author: 'Ada', time: 1, parents: ['1234567'] },
			files: [{ path: 'notes.txt', kind: 'modified' }],
			diff: '@@ -1 +1 @@\n-  limit: 500\n+    limit: 500\n'
		});
		await page.getByRole('button', { name: 'History' }).click();
		await page.getByRole('button', { name: 'Raise the limit' }).first().click();
		await page.locator('.studio-git__commit-details .studio-git__file-name').click();
		await expect(page.locator('.studio-comparison .editor.modified')).toContainText('limit: 500');
		// a change of indentation is shown
		await expect(page.locator('.studio-comparison .line-insert').first()).toBeVisible();
	});

	test('the changes asked for stay in front of the source of the selected object, until another is selected', async ({
		page
	}) => {
		const flowId = `${projectName}.sq:Orders`;
		await openSourceControl(page, {
			changes: [{ path: 'notes.txt', kind: 'modified' }],
			diff: '@@ -1 +1 @@\n-limit = 500\n+limit = 1000\n'
		});
		await page.route('**/admin/services/studio.treeview.Get*', (route) => {
			const id = new URLSearchParams(route.request().postData() ?? '').get('id');
			const flows = ['Orders', 'Others'].map((name) => ({
				...treeNode(`${projectName}.sq:${name}`, name, 'Flow'),
				source: true
			}));
			return id === projectName ? route.fulfill({ json: { children: flows } }) : route.fallback();
		});
		let read = 0;
		await page.route('**/admin/services/studio.source.Get*', async (route) => {
			const name = new URLSearchParams(route.request().postData() ?? '').get('id')?.split(':')[1];
			await route.fulfill({
				json: {
					content: `// source of ${name}`,
					fileName: `${name}.flow.js`,
					relativePath: `_flow/flows/${name}.flow.js`,
					language: 'javascript'
				}
			});
			read++;
		});
		await page.getByRole('tab', { name: 'Projects', exact: true }).click();
		await ensureTreeNodeExpanded(page, projectName);
		await selectTreeNode(page, flowId);
		await page.getByRole('tab', { name: 'Source control', exact: true }).click();
		await page.getByRole('button', { name: 'notes.txt', exact: true }).click();
		const comparison = page.locator('.studio-comparison');
		await expect(comparison.locator('.editor.modified')).toContainText('limit = 1000');
		await expect.poll(() => read).toBe(1);
		await expect(page.locator('.studio-editor').getByRole('tab')).toHaveCount(2);
		expect(await comparison.count()).toBe(1);
		await selectProject(page, `${projectName}.sq:Others`);
		await expect(page.getByText('// source of Others')).toBeVisible();
	});

	test('a file in conflict is staged only when it is asked for itself', async ({ page }) => {
		/** @type {string[]} */
		const questions = [];
		let answer = false;
		page.on('dialog', async (dialog) => {
			questions.push(dialog.message());
			await (answer ? dialog.accept() : dialog.dismiss());
		});
		const requests = await openSourceControl(page, {
			changes: [
				{ path: 'c8oProject.yaml', kind: 'conflicting' },
				{ path: 'notes.txt', kind: 'modified' }
			]
		});
		const staged = () =>
			requests
				.filter((params) => params.get('action') === 'stage')
				.map((params) => JSON.parse(params.get('paths') ?? '[]'));
		await page.getByRole('button', { name: 'Stage all', exact: true }).click();
		await expect.poll(staged).toEqual([['notes.txt']]);
		expect(questions).toEqual([]);

		const conflict = page.getByRole('button', { name: 'Stage c8oProject.yaml' });
		await conflict.click();
		await expect.poll(() => questions.length).toBe(1);
		expect(questions[0]).toContain('in conflict');
		answer = true;
		await conflict.click();
		await expect.poll(staged).toEqual([['notes.txt'], ['c8oProject.yaml']]);
	});

	test('the lines chosen for a file in conflict stay when the server does not answer', async ({
		page
	}) => {
		await openSourceControl(page, { projects: [{ project: projectName, merging: true }] });
		await page.route('**/admin/services/studio.git.TreeMerge', (route) => {
			const resolving = new URLSearchParams(route.request().postData() ?? '').get('action');
			if (resolving) return route.fulfill({ status: 503 });
			return route.fulfill({
				json: {
					merging: true,
					kind: 'merge',
					ours: 'main',
					theirs: 'feature',
					unresolved: 1,
					conflicts: [
						{
							id: 'file:notes.txt',
							kind: 'file',
							name: 'notes.txt',
							choices: ['mine', 'theirs'],
							blocks: [{ kind: 'conflict', index: 0, base: 'a\n', mine: 'b\n', theirs: 'c\n' }]
						}
					]
				}
			});
		});
		await page.getByRole('tab', { name: 'Projects', exact: true }).click();
		await page.locator('.studio-tree-merge__conflict').click();
		const dialog = page.getByRole('dialog');
		const choice = dialog.getByRole('button', { name: 'Both, mine first' });
		await choice.click();
		const apply = dialog.locator('button.button-primary');
		await apply.click();
		await expect(
			page.locator('.studio-tree-merge__detail, .studio-tree-diff__counts--error')
		).toHaveText('Server unreachable');
		await expect(choice).toHaveAttribute('aria-pressed', 'true');
		await expect(apply).toBeEnabled();
	});

	test('a pull tells its conflicts also once another project is selected', async ({ page }) => {
		await openSourceControl(page, { remote: true, upstream: 'origin/main' });
		/** @type {() => void} */
		let answer = () => {};
		await page.route('**/admin/services/studio.git.SourceControl', async (route) => {
			const params = new URLSearchParams(route.request().postData() ?? '');
			if (params.get('action') !== 'pull') return route.fallback();
			await new Promise((resolve) => (answer = () => resolve(undefined)));
			await route.fulfill({
				json: {
					repository: true,
					branch: 'main',
					head: 'abcdef0',
					staged: [],
					changes: [],
					merging: true,
					operation: { kind: 'merge', ours: 'main', theirs: 'origin/main', conflicts: 1 }
				}
			});
		});
		const pulled = page.waitForRequest((request) => /action=pull/.test(request.postData() ?? ''));
		await page.getByRole('button', { name: 'Pull', exact: true }).click();
		await pulled;
		await selectProject(page, 'Library');
		answer();
		await expect(page.getByText(`Resolve the conflicts of ${projectName}`)).toBeVisible();
	});

	test('the credentials a remote asks are typed at once', async ({ page }) => {
		await openSourceControl(page, { remote: true, upstream: 'origin/main' });
		await page.route('**/admin/services/studio.git.SourceControl', async (route) => {
			const params = new URLSearchParams(route.request().postData() ?? '');
			if (params.get('action') !== 'fetch') return route.fallback();
			await route.fulfill({
				json: { repository: true, authRequired: true, remoteUrl: 'https://git.example/a.git' }
			});
		});
		await page.getByRole('button', { name: 'Fetch', exact: true }).click();
		await expect(page.getByRole('dialog').getByLabel('User')).toBeFocused();
	});

	test('a rebase the server refuses keeps the order and the messages prepared', async ({
		page
	}) => {
		const commit = (id, subject) => ({ id, subject, body: subject, inHead: true, time: 1 });
		const log = [
			commit('ccccccc', 'Third'),
			commit('bbbbbbb', 'Second'),
			commit('aaaaaaa', 'First')
		];
		await openSourceControl(page);
		let refused = 0;
		await page.route('**/admin/services/studio.git.SourceControl', (route) => {
			const action = new URLSearchParams(route.request().postData() ?? '').get('action');
			if (action === 'log') {
				return route.fulfill({ json: { commits: log } });
			} else if (action === 'rebaseTodo') {
				return route.fulfill({ json: { todo: [log[1], log[0]] } });
			} else if (action === 'rebaseInteractive') {
				refused++;
				// the engine tells the state of the repository too
				return route.fulfill({
					json: { repository: true, branch: 'main', error: { message: 'The files have changes' } }
				});
			}
			return route.fallback();
		});
		await page.getByRole('button', { name: 'History', exact: true }).click();
		await page
			.getByRole('button', { name: /aaaaaaa/ })
			.last()
			.click();
		await page.getByRole('menuitem', { name: /Rebase the commits after this one/ }).click();
		const dialog = page.getByRole('dialog', { name: /interactively/ });
		await dialog.getByLabel('Action of bbbbbbb').selectOption('reword');
		await dialog.getByLabel('New message of bbbbbbb').fill('A better message');
		await dialog.getByRole('button', { name: 'Start the rebase' }).click();
		await expect.poll(() => refused).toBe(1);
		await expect(dialog.getByRole('button', { name: 'Start the rebase' })).toBeEnabled();
		await expect(dialog.getByLabel('New message of bbbbbbb')).toHaveValue('A better message');
	});

	test('an operation continued asks before it loses the changes not saved', async ({ page }) => {
		/** @type {string[]} */
		const questions = [];
		page.on('dialog', async (dialog) => {
			questions.push(dialog.message());
			await dialog.dismiss();
		});
		const operation = {
			kind: 'merge',
			ours: 'main',
			theirs: 'feature',
			conflicts: 0,
			projectConflicts: [],
			canContinue: true,
			canSkip: false,
			canAbort: true
		};
		const requests = await openSourceControl(page, { operation }, true);
		await page
			.getByRole('status', { name: 'Operation in progress' })
			.getByRole('button', { name: 'Commit' })
			.click();
		await expect.poll(() => questions.length).toBe(1);
		expect(questions[0]).toContain('changes not saved');
		expect(requests.map((params) => params.get('action'))).not.toContain('continue');
	});
});

async function openTreeMenu(page, nodeId) {
	await page
		.locator('button.studio-tree-node__content[data-node-id="' + nodeId + '"]')
		.first()
		.click({ button: 'right' });
	await expect(page.getByRole('menuitem', { name: 'Group by tags', exact: true })).toBeVisible();
	// the menu takes the focus a moment after it shows: a key pressed before reaches the tree
	await expect(page.getByRole('menu').first()).toBeFocused();
}

async function mockTagServices(page, options = {}) {
	const ids = ['5e1012bd-4ab1-452a-8e23-4228586256a2', '41a604a2-4900-437b-9cb8-7209f4152e3a'];
	let target = sequenceId;
	const other = `${projectName}.sq:OtherSequence`;
	const assignments = {
		[target]: [...ids],
		...(options.secondSequence ? { [other]: [ids[1]] } : {})
	};
	const tags = {
		[ids[0]]: {
			label: 'CRM',
			metadata: {
				neutral: {
					count: 1,
					enabled: false,
					level: 'low',
					...(options.references ? { resources: ['retired', 'B1'] } : {})
				},
				retired: { preserved: ['ordered', 'values'] }
			}
		},
		[ids[1]]: { label: 'Audit', metadata: {} }
	};
	const commands = [],
		copies = [],
		renames = [];
	let revision = 1,
		dirty = false;
	const snapshot = (scope = 'projectObjects') => ({
		scope,
		project: projectName,
		revision: String(revision),
		dirty,
		readOnly: false,
		tags,
		assignments,
		targets: [
			target,
			...(options.secondSequence ? [other] : []),
			...(options.objects ?? []).map((object) => object.id)
		],
		...(options.objects
			? {
					targetDetails: Object.fromEntries([
						[target, { kind: 'Sequence', label: target.split('.sq:')[1] }],
						...options.objects.map((object) => [
							object.id,
							{ kind: object.kind, label: object.label }
						])
					])
				}
			: {}),
		projects: options.projects ?? [projectName],
		diagnostics: [],
		contributions: {
			neutral: {
				label: 'Neutral test',
				fields: {
					count: { type: 'integer', label: 'Count' },
					enabled: { type: 'boolean', label: 'Enabled' },
					level: { type: 'string', label: 'Level', enum: ['low', 'high'] },
					...(options.references
						? {
								resources: {
									type: 'array',
									label: 'Resources',
									uniqueItems: true,
									items: { type: 'string', enum: ['B1', 'B2', 'Mail'] }
								}
							}
						: {})
				}
			}
		}
	});
	await page.route('**/admin/services/studio.tags.*', async (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		const scope = params.get('scope') ?? 'projectObjects';
		if (
			serviceName(route.request().url()) === 'studio.tags.Get' &&
			params.get('referenceProject') &&
			options.referenceError
		)
			return route.fulfill({
				status: 500,
				contentType: 'text/xml',
				body: '<error><message>Unable to read references of Library: Unreadable fixture</message><exception>java.io.IOException</exception></error>'
			});
		if (serviceName(route.request().url()) === 'studio.tags.Get')
			return route.fulfill({
				json: {
					...snapshot(scope),
					...(params.get('referenceProject')
						? {
								referenceTargets: options.referenceTargets ?? [params.get('referenceProject')],
								diagnostics: options.referenceWarnings ?? []
							}
						: {})
				}
			});
		const input = JSON.parse(params.get('input') ?? '{}');
		const action = params.get('action');
		commands.push({ action, input });
		await options.beforeApply?.(action);
		if (action === 'createFromReferences') {
			input.id = '3be52fce-0274-4e89-9c55-7c1f4f435170';
			tags[input.id] = { ...input.definition, shared: false };
			for (const name of options.referenceTargets ?? [input.project])
				assignments[name] = [input.id];
		} else if (action === 'remove') {
			for (const id of input.targets)
				assignments[id] = assignments[id].filter((tag) => !input.tagIds.includes(tag));
		} else if (action === 'assign') {
			for (const id of input.targets)
				assignments[id] = [...new Set([...(assignments[id] ?? []), ...input.tagIds])];
		} else if (action === 'reorder') {
			for (const id of input.targets) assignments[id] = [...input.tagIds];
		} else if (action === 'create') {
			input.id = 'c0ffee00-4a1b-4c2d-8e3f-000000000001';
			tags[input.id] = input.definition;
		} else tags[input.id] = input.definition;
		revision++;
		dirty = scope === 'projectObjects';
		await route.fulfill({
			json: {
				...snapshot(scope),
				id: input.id,
				done: true,
				dirtyProjects: dirty ? [projectName] : [],
				affectedTargets: [target],
				affectedContainers: scope === 'workspaceProjects' ? [''] : [projectName + ':sq']
			}
		});
	});
	await page.route('**/admin/services/studio.dbo.Copy', async (route) => {
		copies.push(new URLSearchParams(route.request().postData() ?? ''));
		await route.fulfill({ json: { done: true, xml: '<convertigo-clipboard/>' } });
	});
	await page.route('**/admin/services/studio.dbo.Rename', async (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		if (params.get('id') !== target) return route.fallback();
		renames.push(params);
		const previous = target;
		target = projectName + '.sq:' + params.get('name');
		assignments[target] = assignments[previous];
		delete assignments[previous];
		await route.fulfill({
			json: { done: true, id: target, affectedContainers: [projectName + ':sq'] }
		});
	});
	await page.route('**/admin/services/studio.treeview.Get', async (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		const grouped = params.get('tagsGrouped') === 'true';
		const children = (id) => {
			const nodes = id
				? treeviewChildren(id.replace(target, sequenceId), false, createStudioState()).map(
						(node) => ({
							...node,
							id: node.id.replace(sequenceId, target),
							...(node.id === sequenceId
								? { name: target.split('.sq:')[1], label: target.split('.sq:')[1] }
								: {})
						})
					)
				: (options.projects ?? [projectName]).map((name) =>
						treeNode(name, name, 'Project', {
							children: true,
							taggable: true,
							tagScope: 'workspaceProjects'
						})
					);
			if (options.secondSequence && id === projectName + ':sq')
				nodes.push(
					treeNode(other, 'OtherSequence', 'GenericSequence', {
						taggable: true,
						tagScope: 'projectObjects'
					})
				);
			const decorated = nodes.map((node) => ({
				...node,
				...(assignments[node.id]
					? { tags: assignments[node.id].map((id) => ({ ...tags[id], id })) }
					: {})
			}));
			if (grouped && !id)
				return [
					{
						id: 'tag-row:fixture-stack',
						rowId: 'tag-row:fixture-stack',
						tagGroup: true,
						tagId: 'e6d4e02c-d29d-4bf9-8c68-b0be926eeb86',
						scope: 'workspaceProjects',
						project: '',
						collectionId: 'workspace',
						label: 'Stack',
						count: decorated.length,
						children: decorated.map((node) => ({
							...node,
							rowId: 'tag-row:fixture-stack/' + node.id
						}))
					}
				];
			if (!grouped || !decorated.some((node) => node.id === target)) return decorated;
			const groups = ids
				.slice()
				.sort((a, b) => tags[a].label.localeCompare(tags[b].label))
				.map((tagId) => {
					const rowId = 'tag-row:' + Buffer.from(id + '/' + tagId).toString('base64url');
					return {
						id: rowId,
						rowId,
						tagGroup: true,
						tagId,
						scope: 'projectObjects',
						project: projectName,
						collectionId: id,
						label: tags[tagId].label,
						count: decorated.filter((node) => assignments[node.id]?.includes(tagId)).length,
						children: decorated
							.filter((node) => assignments[node.id]?.includes(tagId))
							.map((node) => ({ ...node, rowId: rowId + '/' + node.id }))
					};
				});
			return [...groups, ...decorated.filter((node) => !assignments[node.id])];
		};
		const idsParam = params.get('ids');
		await route.fulfill({
			json: idsParam
				? Object.fromEntries(JSON.parse(idsParam).map((id) => [id, children(id)]))
				: { children: children(params.get('id')) }
		});
	});
	return { commands, copies, renames };
}

test('studio object search supports each filter without text, combines filters and opens results', async ({
	page
}) => {
	await mockStudioServices(page);
	const requests = [];
	await page.route('**/admin/services/studio.treeview.Search', async (route) => {
		requests.push(new URLSearchParams(route.request().postData() ?? ''));
		await route.fulfill({
			json: {
				results: [
					{
						id: initStepId,
						name: 'Init',
						type: 'Step',
						project: projectName,
						path: [projectName, sequenceName],
						icon: ''
					}
				],
				truncated: false
			}
		});
	});
	await page.goto('/studio/');
	await page.getByRole('button', { name: 'Search', exact: true }).click();
	const panel = page.locator('.studio-search');
	const submit = panel.getByRole('button', { name: 'Search', exact: true });
	await expect(submit).toBeDisabled();
	const filters = [
		['Broken sources', 'brokenSources'],
		['Inactive objects', 'inactive'],
		['Uses symbols', 'symbols'],
		['Unknown symbols', 'unknownSymbols']
	];
	for (const [label, key] of filters) {
		await panel.getByRole('checkbox', { name: label }).check();
		await expect(submit).toBeEnabled();
		await submit.click();
		await expect(panel.getByText('1 object in 1 project')).toBeVisible();
		const params = requests.at(-1);
		expect(params.get('text')).toBe('');
		for (const [, filterKey] of filters) {
			expect(params.get(filterKey)).toBe(String(filterKey === key));
		}
		await panel.getByRole('checkbox', { name: label }).uncheck();
		await expect(submit).toBeDisabled();
	}
	for (const [label] of filters) await panel.getByRole('checkbox', { name: label }).check();
	await submit.click();
	await expect.poll(() => requests.length).toBe(5);
	for (const [, key] of filters) expect(requests.at(-1).get(key)).toBe('true');
	const group = panel.getByRole('button', { name: `${projectName} 1`, exact: true });
	await group.click();
	await expect(panel.getByRole('button', { name: /Init/ })).toHaveCount(0);
	await group.click();
	await panel.getByRole('button', { name: /Init/ }).click();
	await expect(page).toHaveURL(
		new RegExp(`/studio/${projectName}\\.sq~${sequenceName}\\.st~Init/$`)
	);
});

test('studio object type-only search keeps file search independent of object filters', async ({
	page
}) => {
	await mockStudioServices(page);
	const requests = [];
	await page.route('**/admin/services/studio.*.Search', async (route) => {
		requests.push({
			service: serviceName(route.request().url()),
			params: new URLSearchParams(route.request().postData() ?? '')
		});
		await route.fulfill({ json: { results: [], truncated: false } });
	});
	await page.goto('/studio/');
	await page.getByRole('button', { name: 'Search', exact: true }).click();
	const panel = page.locator('.studio-search');
	const submit = panel.getByRole('button', { name: 'Search', exact: true });
	await panel.getByRole('combobox', { name: 'Object type' }).selectOption('Step');
	await expect(submit).toBeEnabled();
	await submit.click();
	await expect(panel.getByText('No object found.')).toBeVisible();
	expect(requests[0].params.get('text')).toBe('');
	expect(requests[0].params.get('type')).toBe('Step');
	await panel.getByRole('checkbox', { name: 'Broken sources' }).check();
	await panel.getByRole('radio', { name: 'Files', exact: true }).click();
	await expect(panel.getByRole('group', { name: 'Object filters (AND)' })).toHaveCount(0);
	await expect(submit).toBeDisabled();
	await panel.getByRole('textbox', { name: 'Search in the files' }).fill('hello');
	await submit.click();
	await expect(panel.getByText('No line found.')).toBeVisible();
	expect(requests[1].service).toBe('studio.source.Search');
	for (const key of ['type', 'brokenSources', 'inactive', 'symbols', 'unknownSymbols']) {
		expect(requests[1].params.has(key)).toBe(false);
	}
	await panel.getByRole('textbox', { name: 'Search in the files' }).fill('');
	await panel.getByRole('radio', { name: 'Objects', exact: true }).click();
	await expect(panel.getByRole('checkbox', { name: 'Broken sources' })).toBeChecked();
	await expect(submit).toBeEnabled();
});

test('studio object search combines text options and project scope with filters and reports errors', async ({
	page
}) => {
	await mockStudioServices(page);
	const requests = [];
	await page.route('**/admin/services/studio.treeview.Search', async (route) => {
		requests.push(new URLSearchParams(route.request().postData() ?? ''));
		await route.fulfill({ json: { error: { message: 'The regular expression is not valid.' } } });
	});
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('button', { name: 'Search', exact: true }).click();
	const panel = page.locator('.studio-search');
	await panel.getByRole('combobox', { name: 'Scope' }).selectOption('project');
	await panel.getByRole('checkbox', { name: 'Unknown symbols' }).check();
	await panel.getByRole('textbox', { name: 'Search in the objects' }).fill('[');
	await panel.getByTitle('Match case', { exact: true }).click();
	await panel.getByTitle('Use a regular expression', { exact: true }).click();
	await panel.getByRole('button', { name: 'Search', exact: true }).click();
	await expect(panel.getByText('The regular expression is not valid.')).toBeVisible();
	expect(Object.fromEntries(requests[0])).toMatchObject({
		text: '[',
		matchCase: 'true',
		regExp: 'true',
		scope: projectName,
		unknownSymbols: 'true'
	});
	await expect(panel.getByRole('button', { name: 'Search', exact: true })).toBeEnabled();
});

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
				element instanceof HTMLInputElement
					? Array.from(element.files ?? [], (file) => file.name)
					: []
			)
		)
		.toEqual(['App.car', 'Shared.zip']);
	await (await openChooser()).setFiles(archive('App.car'));
	await expect(items).toHaveText(['App.car', 'Shared.zip']);
	await expect(dialog.getByText('Unsupported file type.', { exact: false })).toHaveCount(0);
	await expect
		.poll(() =>
			input.evaluate((element) => {
				if (!(element instanceof HTMLInputElement) || !element.form)
					throw new Error('Expected an upload input in a form');
				return Array.from(new FormData(element.form).getAll(element.name), (file) =>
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

test('a property of a project outside its values keeps its field while one of them is typed', async ({
	page
}) => {
	await mockStudioServices(page);
	await page.route('**/admin/services/projects.List*', (route) =>
		route.fulfill({
			json: {
				admin: { projects: { project: [{ name: projectName, comment: '', version: '1.2' }] } }
			}
		})
	);
	await page.route('**/admin/services/studio.properties.Get', (route) =>
		route.fulfill({
			json: {
				id: projectName,
				properties: {
					size: {
						name: 'size',
						displayName: 'size',
						category: 'Base properties',
						kind: 'dbo',
						class: 'java.lang.String',
						value: 'custom',
						values: ['small', 'smaller']
					}
				}
			}
		})
	);
	await page.goto('/admin/projects/');
	await page.getByRole('button', { name: 'Edit project configuration' }).first().click();
	const field = page.getByRole('row').filter({ hasText: 'size' }).last().getByRole('textbox');
	await field.click();
	await page.keyboard.press('ControlOrMeta+a');
	await page.keyboard.type('smallest');
	await expect(field).toHaveValue('smallest');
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
		if (!(file instanceof File)) throw new Error('Expected an uploaded file');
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
			if (!(file instanceof File)) throw new Error('Expected the selected file');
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
	const errors = [];
	page.on('pageerror', (error) => errors.push(error.message));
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
	expect(errors).toEqual([]);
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
				localRoutingId: 'pod-a',
				instances: (state.removed ? ['pod-a', 'pod-c'] : ['pod-a', 'pod-b']).map((instanceId) => ({
					instanceId,
					routingId: instanceId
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

test('the code of a step is the source of its Flow, at the line of the step', async ({ page }) => {
	const flowId = `${projectName}.sq:Orders`;
	const step = (name, label, place) => ({
		...treeNode(`${flowId}.flow.${name}`, label, 'FlowVirtualObject'),
		...place
	});
	const lines = Array.from({ length: 90 }, (_, index) => `  // line ${index + 1}`);
	const read = [];
	/** @type {any} */
	let stored = { content: lines.join('\n'), revision: '1' };
	await mockStudioServices(page);
	await page.route('**/admin/services/studio.treeview.Get*', (route) => {
		const id = new URLSearchParams(route.request().postData() ?? '').get('id');
		const children =
			id === flowId
				? [
						step('check', 'if note is empty', { sourceLine: 3 }),
						step('save', 'save Order', { debugTarget: { url: 'flow-block:Orders', line: 84 } })
					]
				: id === projectName
					? [{ ...treeNode(flowId, 'Orders', 'Flow', { children: true }), source: true }]
					: [treeNode(projectName, projectName, 'Project', { children: true })];
		return route.fulfill({ json: { children } });
	});
	await page.route('**/admin/services/studio.source.Get*', (route) => {
		const body = new URLSearchParams(route.request().postData() ?? '');
		read.push(body.get('id'));
		return route.fulfill({
			json: {
				fileName: 'Orders.flow.js',
				relativePath: '_flow/flows/Orders.flow.js',
				language: 'javascript',
				readOnly: false,
				...stored
			}
		});
	});
	await page.goto('/studio/');
	await ensureTreeNodeExpanded(page, projectName);
	await ensureTreeNodeExpanded(page, flowId);
	await selectTreeNode(page, `${flowId}.flow.save`);
	await page.getByRole('tab', { name: 'Code', exact: true }).click();
	const editor = page.locator('.studio-editor');
	await expect(editor.getByText('_flow/flows/Orders.flow.js')).toBeVisible();
	await expect(editor.locator('.monaco-editor').first()).toContainText('// line 84');
	await expect(editor.locator('.line-numbers.active-line-number')).toHaveText('84');
	await selectTreeNode(page, `${flowId}.flow.check`);
	await expect(editor.locator('.line-numbers.active-line-number')).toHaveText('3');
	await expect(editor.getByRole('tab')).toHaveCount(1);
	expect(new Set(read)).toEqual(new Set([flowId]));

	// applied with an error, the code shows it at its line, and no message says more
	await page.route('**/admin/services/studio.source.Set*', (route) => {
		const content = new URLSearchParams(route.request().postData() ?? '').get('content');
		const diagnostics = [{ line: 3, severity: 'error', message: 'No nope' }];
		stored = { content, revision: '2', check: { valid: false, diagnostics } };
		return route.fulfill({
			json: { ...stored, dirty: true, message: 'Read the errors and call the tool again.' }
		});
	});
	await editor.locator('.monaco-editor').first().click();
	await page.keyboard.type('nope();');
	await editor.getByRole('button', { name: 'Apply code' }).click();
	await expect(editor.getByRole('button', { name: 'line 3: No nope' })).toBeVisible();
	await page.waitForTimeout(300);
	expect(await page.getByText('Read the errors').count()).toBe(0);
});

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

	await page.getByRole('tab', { name: 'Graph', exact: true }).click();
	await expect(page.getByRole('tab', { name: 'Graph', exact: true })).toHaveAttribute(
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

test.describe('requestable preset editing', () => {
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

			await ensureButtonExpanded(page, /Test cases \(1\)/);
			await page
				.locator('.requestable-testcases__grid button')
				.filter({ hasText: 'Execute' })
				.click();
			await expect.poll(() => executionRequests.length).toBe(2);
			expect(executionRequests[1]).toContain('__sequence=TestSequence');
			expect(executionRequests[1]).toContain('__testcase=PresetInput');
			expect(executionRequests[1]).not.toContain('input=');
		});
	}
});

for (const executionView of ['studio', 'dashboard']) {
	test(`${executionView} runs current values on Enter and prevents concurrent executions`, async ({
		page
	}) => {
		const executionRequests = [];
		const state = createStudioState({
			variables: [{ name: 'input', value: 'initial' }],
			testcases: [{ name: 'PresetInput', variable: [{ name: 'input', value: 'preset' }] }]
		});
		await mockStudioServices(page, { state, executionRequests });
		/** @type {() => void} */
		let finishResponse = () => {
			throw new Error('Pending response was not initialized');
		};
		const responseReady = new Promise((resolve) => {
			finishResponse = () => resolve(undefined);
		});
		await page.route(`**/projects/${projectName}/.json`, async (route) => {
			executionRequests.push(route.request().postData() ?? '');
			await responseReady;
			await route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: '{"result":"completed"}'
			});
		});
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
		await ensureButtonExpanded(page, /Variables \(1\)/);
		await ensureButtonExpanded(page, /Test cases \(1\)/);
		const input = page.locator('input[name="input"]');
		const execute = page
			.locator('.requestable-execution__actions button')
			.filter({ hasText: 'Execute' });
		const testcase = page
			.locator('.requestable-testcases__grid button')
			.filter({ hasText: 'Execute' });
		await input.fill('entered-value');
		await input.press('Enter');
		await expect.poll(() => executionRequests.length).toBe(1);
		expect(executionRequests[0]).toContain('input=entered-value');
		expect(executionRequests[0]).not.toContain('__testcase=');
		await expect(execute).toBeDisabled();
		await expect(testcase).toBeDisabled();
		await expect(
			page.locator('.requestable-execution__actions button').filter({ hasText: 'Clear' })
		).toBeDisabled();
		// an administrator can stop the running sequence, from the Studio and from the dashboard
		await expect(
			page.locator('.requestable-execution__actions button').filter({ hasText: 'Stop' })
		).toBeVisible();
		if (executionView === 'studio') {
			await page
				.locator(`button.studio-tree-node__content[data-node-id="${sequenceId}"]`)
				.press('F5');
		}
		await input.press('Enter');
		await expect(execute).toBeDisabled();
		expect(executionRequests).toHaveLength(1);
		finishResponse();
		await expect(execute).toBeEnabled();
		await expect(testcase).toBeEnabled();
		if (executionView === 'studio') {
			await page
				.locator(`button.studio-tree-node__content[data-node-id="${sequenceId}"]`)
				.press('F5');
			await expect.poll(() => executionRequests.length).toBe(2);
			expect(executionRequests[1]).toContain('input=entered-value');
			expect(executionRequests[1]).not.toContain('__testcase=');
			await expect(testcase).toBeEnabled();
		}
		await testcase.click();
		await expect.poll(() => executionRequests.length).toBe(executionView === 'studio' ? 3 : 2);
		expect(executionRequests.at(-1)).toContain('__testcase=PresetInput');
		expect(executionRequests.at(-1)).not.toContain('input=');
		// a sequence runs in a context of its own, removed at its end, from the Studio and from the dashboard
		expect(executionRequests[0]).toContain('__nocache=true');
		expect(executionRequests[0]).toMatch(/__context=studio-web-execution-[0-9a-f-]{36}&/);
		expect(executionRequests[0]).toContain('__removeContext=true');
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
	/** @type {() => void} */
	let finishResponse = () => {
		throw new Error('Pending response was not initialized');
	};
	const responseReady = new Promise((resolve) => {
		finishResponse = () => resolve(undefined);
	});
	await page.route(`**/projects/${projectName}/.json`, async (route) => {
		executionRequests.push(route.request().postData() ?? '');
		if (executionRequests.length === 1) {
			await responseReady;
		}
		await route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: '{"result":"completed"}'
		});
	});
	await openDashboardBackend(page);
	await ensureButtonExpanded(page, 'TestConnector');
	await ensureButtonExpanded(page, 'TestTransaction');

	const execution = page
		.locator('.requestable-execution')
		.filter({ has: page.locator('input[name="__transaction"][value="TestTransaction"]') });
	const execute = execution
		.locator('.requestable-execution__actions button')
		.filter({ hasText: 'Execute' });
	await execute.click();
	await expect.poll(() => executionRequests.length).toBe(1);
	// an administrator can stop the running transaction
	await expect(
		execution.locator('.requestable-execution__actions button').filter({ hasText: 'Stop' })
	).toBeVisible();
	finishResponse();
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
	await expect(input).toBeHidden();
	await page
		.locator('.requestable-execution__actions button')
		.filter({ hasText: 'Execute' })
		.click();
	await expect.poll(() => executionRequests.length).toBe(1);
	expect(executionRequests[0]).toContain('name="upload"; filename="upload.txt"');
	expect(executionRequests[0]).toContain('retained upload');
	await variables.click();
	await expect(input).toBeVisible();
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

test('studio keeps the values and the response of a sequence on it when another one is selected', async ({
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
	const typed = page.locator('.requestable-execution input[type="text"]').first();
	await typed.fill('typed for this run');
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
	// indented, a line for each value
	await expect(shown.locator('.view-line')).toHaveCount(3);
	await expect(typed).toHaveValue('typed for this run');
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

test('dashboard tells where the answer of a binary run goes, also without a file', async ({
	page
}) => {
	await mockStudioServices(page, { state: createStudioState() });
	await page.route(`**/projects/${projectName}/.bin`, (route) => route.fulfill({ status: 204 }));
	await openDashboardBackend(page);
	await ensureButtonExpanded(page, new RegExp(sequenceName));
	const execution = page.locator('.requestable-execution').first();
	await execution.getByText('BIN', { exact: true }).click();
	const request = page.waitForRequest(`**/projects/${projectName}/.bin`);
	await execution
		.locator('.requestable-execution__actions button')
		.filter({ hasText: 'Execute' })
		.click();
	await request;
	await expect(execution).toContainText('run it in JSON or XML to read the answer');
});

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

/**
 * @param {import('@playwright/test').Page} page
 * @param {(page: import('@playwright/test').Page) => Promise<any>} mockServices
 */
async function openNotificationConfiguration(page, mockServices = mockStudioServices) {
	const posts = [];
	await mockServices(page);
	await page.route('**/configuration.List', (route) =>
		route.fulfill({
			json: {
				admin: {
					category: {
						name: 'Notifications',
						displayName: 'Notifications',
						property: [
							{
								name: 'NOTIFICATIONS_TARGET_EMAIL',
								value: '',
								originalValue: '${missing.email}',
								type: 'Text',
								description: 'Target email'
							},
							{
								name: 'NOTIFICATIONS_SMTP_HOST',
								value: 'old-host',
								originalValue: 'old-host',
								type: 'Text',
								description: 'SMTP host'
							},
							{
								name: 'NOTIFICATIONS_SMTP_PASSWORD',
								value: '••••••••••••••••',
								originalValue: '••••••••••••••••',
								type: 'PasswordPlain',
								description: 'SMTP password'
							}
						]
					}
				}
			}
		})
	);
	await page.route('**/configuration.Update', (route) => {
		posts.push(route.request().postData() ?? '');
		return route.fulfill({ json: { admin: { update: { status: 'ok' } } } });
	});
	await page.goto('/admin/config/_/');
	return posts;
}

async function saveConfiguration(page, posts) {
	await page.getByRole('button', { name: 'Save changes' }).click();
	await page.getByRole('button', { name: 'Yes', exact: true }).click();
	await expect.poll(() => posts.length).toBe(1);
}

test('configuration preserves an unresolved symbol when another property is saved', async ({
	page
}) => {
	const posts = await openNotificationConfiguration(page);
	await expect(page.locator('[name="NOTIFICATIONS_TARGET_EMAIL"]')).toHaveValue('${missing.email}');
	await page.locator('[name="NOTIFICATIONS_SMTP_HOST"]').fill('new-host');
	await saveConfiguration(page, posts);
	expect(posts[0]).toContain('key="NOTIFICATIONS_SMTP_HOST" value="new-host"');
	expect(posts[0]).not.toContain('NOTIFICATIONS_TARGET_EMAIL');
});

test('a confirmation without a message does not show the one of the previous question', async ({
	page
}) => {
	await openNotificationConfiguration(page);
	await page.locator('[name="NOTIFICATIONS_SMTP_HOST"]').fill('new-host');
	await page.locator('a[href*="/admin/connections"]').first().click();
	const message = page.getByText('Are you sure you want to continue?');
	await expect(message).toBeVisible();
	await page.getByRole('button', { name: 'No', exact: true }).click();
	await expect(message).toBeHidden();
	await page.getByRole('button', { name: 'Save changes' }).click();
	await expect(page.getByText('Are you sure you want to save 1 property?')).toBeVisible();
	await expect(message).toBeHidden();
});

test('configuration replaces a stored password using only the typed characters', async ({
	page
}) => {
	const posts = await openNotificationConfiguration(page);
	const password = page.locator('[name="NOTIFICATIONS_SMTP_PASSWORD"]');
	await password.press('End');
	await password.press('x');
	await saveConfiguration(page, posts);
	expect(posts[0]).toContain('key="NOTIFICATIONS_SMTP_PASSWORD" value="x"');
	expect(posts[0]).not.toContain('•');
});

test('configuration only clears a stored password through Clear', async ({ page }) => {
	const posts = await openNotificationConfiguration(page);
	const password = page.locator('[name="NOTIFICATIONS_SMTP_PASSWORD"]');
	const save = page.getByRole('button', { name: 'Save changes' });
	await password.press('x');
	await password.press('Backspace');
	await expect(password).toHaveValue('');
	await expect(save).toBeDisabled();
	await page.locator('[name="NOTIFICATIONS_SMTP_HOST"]').fill('new-host');
	await saveConfiguration(page, posts);
	expect(posts[0]).not.toContain('NOTIFICATIONS_SMTP_PASSWORD');
	await expect(save).toBeDisabled();

	await page.getByRole('button', { name: 'Clear SMTP password' }).click();
	posts.length = 0;
	await saveConfiguration(page, posts);
	expect(posts[0]).toContain('key="NOTIFICATIONS_SMTP_PASSWORD" value=""');
});

test('configuration keeps pending edits when the server rejects the save', async ({ page }) => {
	await openNotificationConfiguration(page);
	const rejection = 'The configuration could not be saved.';
	await page.route('**/configuration.Update', (route) =>
		route.fulfill({
			status: 500,
			contentType: 'text/xml',
			body: `<error><message>${rejection}</message></error>`
		})
	);
	const host = page.locator('[name="NOTIFICATIONS_SMTP_HOST"]');
	const save = page.getByRole('button', { name: 'Save changes' });
	await host.fill('new-host');
	await save.click();
	await page.getByRole('button', { name: 'Yes', exact: true }).click();
	await expect(page.getByText(rejection, { exact: true })).toBeVisible();
	await page.waitForLoadState('networkidle');
	await expect(host).toHaveValue('new-host');
	await expect(save).toBeEnabled();
});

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
	await page.route('**/admin/services/studio.properties.Set', (route) =>
		route.fulfill({ status: 500, json: { error: { message: 'The version is not valid' } } })
	);
	await field('comment').fill('typed comment');
	await field('version').fill('typed version');
	const read = page.waitForResponse('**/admin/services/studio.properties.Get');
	await page.getByRole('button', { name: 'Save changes' }).first().click();
	await expect(page.getByText('Save 2 properties?')).toBeVisible();
	await page.getByRole('button', { name: 'Yes', exact: true }).click();
	await expect(page.getByText('The version is not valid').first()).toBeVisible();
	await (await read).finished();
	await page.waitForLoadState('networkidle');
	await expect(field('comment')).toHaveValue('typed comment');
	await expect(field('version')).toHaveValue('typed version');
	await expect(page.getByRole('button', { name: 'Save changes' }).first()).toBeEnabled();
});

test('admin asks before another instance replaces the unsaved changes of a page', async ({
	page
}) => {
	await openNotificationConfiguration(page, mockAdminInstances);
	const selector = page.getByRole('combobox', { name: 'Target pod' });
	const host = page.locator('[name="NOTIFICATIONS_SMTP_HOST"]');
	await expect(selector).toHaveValue('pod-a');
	await host.fill('new-host');
	await selector.selectOption('pod-b');
	await expect(page.getByText('You have unsaved changes!')).toBeVisible();
	await page.getByRole('button', { name: 'No', exact: true }).click();
	await expect(selector).toHaveValue('pod-a');
	await expect(host).toHaveValue('new-host');
	await selector.selectOption('pod-b');
	await page.getByRole('button', { name: 'Yes', exact: true }).click();
	await expect(selector).toHaveValue('pod-b');
	await expect(host).toHaveValue('old-host');
	await selector.selectOption('pod-a');
	await expect(selector).toHaveValue('pod-a');
	await expect(page.getByText('You have unsaved changes!')).toHaveCount(0);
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

test('admin closes the export of a project once its archive is received', async ({ page }) => {
	await mockStudioServices(page);
	await page.route('**/admin/services/projects.ExportOptions', (route) =>
		route.fulfill({
			json: { admin: { options: { option: [{ name: 'includeStubs', display: 'Include stubs' }] } } }
		})
	);
	let refused = true;
	await page.route('**/admin/services/projects.Export', (route) =>
		refused
			? route.fulfill({ status: 500, json: { error: { message: 'The export failed' } } })
			: route.fulfill({
					headers: { 'content-disposition': `attachment; filename="${projectName}.car"` },
					contentType: 'application/octet-stream',
					body: 'archive'
				})
	);
	await page.goto('/admin/projects/');
	await projectAction(page, 'Export project').click();
	const dialog = page.getByRole('dialog').filter({ hasText: 'Include stubs' });
	await dialog.getByRole('button', { name: 'Export', exact: true }).click();
	await expect(page.getByText('The export failed').first()).toBeVisible();
	await expect(dialog).toBeVisible();
	refused = false;
	const download = page.waitForEvent('download');
	await dialog.getByRole('button', { name: 'Export', exact: true }).click();
	expect((await download).suggestedFilename()).toBe(`${projectName}.car`);
	await expect(dialog).toHaveCount(0);
});

test('admin keeps the passwords typed for the other certificates when one is updated', async ({
	page
}) => {
	await mockStudioServices(page);
	const updated = [];
	const certificate = (/** @type {string} */ name) => ({
		name,
		type: 'client',
		password: '',
		group: '',
		validPass: updated.includes(name) ? 'true' : 'false'
	});
	await page.route('**/admin/services/certificates.*', (route) => {
		if (serviceName(route.request().url()) === 'certificates.Configure') {
			updated.push(new URLSearchParams(route.request().postData() ?? '').get('name_0'));
			return route.fulfill({ json: { admin: { message: 'updated' } } });
		}
		return route.fulfill({
			json: {
				admin: {
					certificates: { certificate: ['first.p12', 'second.p12'].map(certificate) },
					candidates: {},
					bindings: { anonymous: {}, carioca: {} }
				}
			}
		});
	});
	await page.goto('/admin/certificates/');
	const row = (/** @type {string} */ name) => page.locator(`tr[data-custom="${name}"]`);
	const password = (/** @type {string} */ name) => row(name).locator('input[name="pwd_0"]');
	await password('first.p12').fill('first password');
	await password('second.p12').fill('second password');
	await row('first.p12').getByRole('button', { name: 'Update certificate entry' }).click();
	await expect(row('first.p12').getByText('Invalid password')).toHaveCount(0);
	expect(updated).toEqual(['first.p12']);
	await expect(password('first.p12')).toHaveValue('');
	await expect(password('second.p12')).toHaveValue('second password');
});

/**
 * Serves the page as over plain HTTP outside of localhost: the browser gives it no clipboard. The text copied
 * stays in window.copied.
 * @param {import('@playwright/test').Page} page
 */
async function withoutClipboard(page) {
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
}

test('dashboard copies a request when its page is served over HTTP', async ({ page }) => {
	await withoutClipboard(page);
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

test('studio copies an address when its page is served over HTTP', async ({ page }) => {
	await withoutClipboard(page);
	await mockStudioServices(page);
	const remoteUrl = 'https://git.example/a.git';
	await page.route('**/admin/services/studio.project.RemoteUrl*', (route) =>
		route.fulfill({ json: { url: remoteUrl } })
	);
	const copied = () => page.evaluate(() => /** @type {any} */ (window).copied);
	await page.goto('/studio/');
	await openTreeMenu(page, projectName);
	await page.getByRole('menuitem', { name: 'Copy the remote URL' }).click();
	await expect(page.getByText(`Copied ${remoteUrl}`)).toBeVisible();
	expect(await copied()).toBe(remoteUrl);

	await page.setViewportSize({ width: 1900, height: 900 });
	await page.getByRole('radio', { name: 'Frontend' }).click();
	await page.getByRole('button', { name: 'QR code' }).click();
	const popup = page.getByRole('dialog', { name: 'QR code of the application' });
	await popup.getByRole('button', { name: 'Copy the address' }).click();
	await expect(popup.getByRole('button', { name: 'Copied' })).toBeVisible();
	expect(await copied()).toBe(await popup.getByRole('link').getAttribute('href'));
});

test('admin tells the keys available and an empty list of databases', async ({ page }) => {
	await mockStudioServices(page);
	await page.route('**/fullsync/**', (route) =>
		['fetch', 'xhr'].includes(route.request().resourceType())
			? route.fulfill({ json: [] })
			: route.fallback()
	);
	await page.route('**/admin/services/keys.List', (route) =>
		route.fulfill({
			json: {
				admin: {
					category: [
						{
							name: 'Standard Edition',
							keys: { key: [{ text: 'synthetic', value: '5', expiration: '0', expired: 'false' }] }
						}
					]
				}
			}
		})
	);
	await page.goto('/admin/fullsync/');
	await expect(page.getByText('Showing 0–0 of 0 databases')).toBeVisible();
	await page.goto('/admin/keys/');
	// the name of the cell on a narrow screen
	await expect(page.locator('td[data-label="Available"]').first()).toHaveText(/5 +sessions/);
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

test('admin tells that the session has ended before asking the login', async ({ page }) => {
	await mockStudioServices(page);
	await page.goto('/admin/symbols/');
	await expect(page.getByRole('button', { name: 'Delete All' })).toBeEnabled();
	await page.route('**/admin/services/**', (route) =>
		route.fulfill({
			json: route.request().url().includes('engine.CheckAuthentication')
				? { admin: { authenticated: false } }
				: { error: 'Authentication failure: user not logged in' }
		})
	);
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
		await page.route(`**/admin/services/${service}*`, (route) =>
			route.fulfill({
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
		await send.click();
		await expect(page.getByText('Refused for the test')).toBeVisible();
		await expect(send).toBeEnabled();
		if (file) {
			await expect(dialog).toContainText(file);
		} else {
			await expect(dialog.locator('input[name="url"]')).toHaveValue(/demo\.git$/);
		}
		refused = false;
		// the message can cover the buttons of the dialog
		await page.locator('[data-scope="toast"][data-part="close-trigger"]').click();
		await send.click();
		await expect(dialog).toHaveCount(0);
	});
}

test('admin saves a scheduled element once when Save is clicked twice', async ({ page }) => {
	await mockStudioServices(page);
	let sent = 0;
	await page.route('**/admin/services/scheduler.*', async (route) => {
		if (serviceName(route.request().url()) === 'scheduler.CreateScheduledElements') {
			sent++;
			await new Promise((resolve) => setTimeout(resolve, 500));
		}
		await route.fulfill({ json: { admin: {} } });
	});
	await page.goto('/admin/scheduler/');
	await page.getByRole('button', { name: 'New Cron' }).click();
	const dialog = page.getByRole('dialog');
	await dialog.locator('input[name="name"]').fill('nightly');
	await dialog.getByRole('button', { name: 'Save' }).dblclick();
	await expect(dialog).toHaveCount(0);
	expect(sent).toBe(1);
});

test('admin dialogs have a name and give the focus back once closed', async ({ page }) => {
	await mockStudioServices(page);
	await page.goto('/admin/symbols/');
	for (const { button, name } of [
		{ button: 'Add a new global symbol', name: 'Add Symbol' },
		{ button: 'Delete all global symbols', name: /delete all/i }
	]) {
		const opener = page.getByRole('button', { name: button, exact: true });
		await expect(opener).toBeEnabled();
		await opener.focus();
		await page.keyboard.press('Enter');
		const dialog = page.getByRole('dialog', { name });
		await expect(dialog).toBeVisible();
		await page.keyboard.press('Escape');
		await expect(dialog).toHaveCount(0);
		await expect(opener).toBeFocused();
	}
});

test('an admin dialog closed before it takes the focus leaves it on its button', async ({
	page
}) => {
	await mockStudioServices(page);
	await page.goto('/admin/symbols/');
	const opener = page.getByRole('button', { name: 'Add a new global symbol', exact: true });
	await expect(opener).toBeEnabled();
	await opener.focus();
	// the dialog takes the focus at the next frame, which comes after the Escape here
	await page.evaluate(() => {
		window.requestAnimationFrame = () => 0;
	});
	await page.keyboard.press('Enter');
	const dialog = page.getByRole('dialog', { name: 'Add Symbol' });
	await expect(dialog).toBeVisible();
	await page.keyboard.press('Escape');
	await expect(dialog).toHaveCount(0);
	await expect(opener).toBeFocused();
});

test('the pages of the console have a title', async ({ page }) => {
	await mockStudioServices(page);
	for (const [path, title] of [
		['/admin/', 'Home - Convertigo Admin Console'],
		['/admin/symbols/', 'Symbols - Convertigo Admin Console'],
		['/admin/config/_/', 'Config - Convertigo Admin Console'],
		['/admin/fullsync/_/', '_ - Full Sync - Convertigo Admin Console'],
		['/dashboard/', 'Projects - Convertigo Dashboard']
	]) {
		await page.goto(path);
		await expect(page).toHaveTitle(title);
	}
});

test('admin warns of the connections nearly used up and dates no key in the future', async ({
	page
}) => {
	await mockStudioServices(page);
	const category = (/** @type {string} */ name, /** @type {string} */ remaining) => ({
		name,
		total: '10',
		remaining,
		keys: { key: [{ text: name, value: '10', expiration: '0', expired: 'false' }] }
	});
	await page.route('**/admin/services/keys.List', (route) =>
		route.fulfill({
			json: {
				admin: {
					category: [category('Free', '9'), category('Half', '4'), category('Full', '1')],
					nb_valid_key: '3',
					// an evaluation ends then
					firstStartDate: Date.now() + 30 * 24 * 3600 * 1000
				}
			}
		})
	);
	await page.goto('/admin/keys/');
	const used = (/** @type {number} */ count) => page.getByText(`used ${count} / 10`);
	await expect(used(1)).toHaveClass(/success/);
	await expect(used(6)).toHaveClass(/warning/);
	await expect(used(9)).toHaveClass(/error/);
	await expect(page.getByText('The first key was created')).toHaveCount(0);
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

test('admin leaves a project before its tree is read without an error', async ({ page }) => {
	/** @type {string[]} */
	const errors = [];
	page.on('pageerror', (error) => errors.push(error.message));
	await mockStudioServices(page);
	/** @type {() => void} */
	let answer = () => {};
	const left = new Promise((resolve) => (answer = () => resolve(undefined)));
	await page.route('**/admin/services/studio.treeview.Get*', async (route) => {
		await left;
		await route.fallback();
	});
	await page.goto('/admin/projects/');
	const asked = page.waitForRequest('**/admin/services/studio.treeview.Get*');
	await page.getByRole('button', { name: 'Edit project configuration' }).first().click();
	await asked;
	await page.getByRole('link', { name: 'Symbols', exact: true }).click();
	await expect(page.getByText('Symbols are defined here')).toBeVisible();
	const read = page.waitForResponse('**/admin/services/studio.treeview.Get*');
	answer();
	await read;
	await page.waitForTimeout(500);
	expect(errors).toEqual([]);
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
	const dialog = page.getByRole('dialog', { name: 'Add Symbol' });
	await dialog.locator('input[name="symbolName"]').fill('typed.name');
	await dialog.getByRole('button', { name: 'Add', exact: true }).click();
	const error = page.getByRole('dialog', { name: 'Error' });
	await expect(error).toContainText('Refused for the test');
	await page.waitForTimeout(400);
	await error.getByRole('button', { name: 'Close', exact: true }).click();
	await expect(error).toHaveCount(0);
	await expect(dialog.locator('input[name="symbolName"]')).toHaveValue('typed.name');
	await page.keyboard.press('Escape');
	await expect(dialog).toHaveCount(0);
});

test('logs tell that Delta stays local when copying client filters', async ({ page }) => {
	await mockStudioServices(page);
	await page.addInitScript(() => {
		localStorage.setItem(
			'admin.logs.filters',
			JSON.stringify({ Delta: [{ mode: 'equals', value: '0ms', ts: 1 }] })
		);
	});
	await page.goto('/admin/logs/_/');
	await page.getByRole('button', { name: 'Server filter', exact: true }).click();
	await page.getByRole('button', { name: 'Copy client filters' }).click();
	await expect(page.getByPlaceholder('Server filter…')).toHaveValue('');
	await expect(page.getByText('Delta filters apply only in the viewer.')).toBeVisible();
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
		await openDashboardBackend(page);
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

test('studio applies and executes requestable test cases from the execution panel', async ({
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
	await page.goto('/studio/#flow');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Execution', exact: true }).click();

	await expect(page.getByText('Variables (1)')).toBeVisible();
	await ensureButtonExpanded(page, /Variables \(1\)/);
	await expect(page.locator('input[name="input"]')).toHaveValue('initial');
	await ensureButtonExpanded(page, /Test cases \(1\)/);
	await page.getByRole('button', { name: 'Edit' }).click();
	await expect(page.locator('input[name="input"]')).toHaveValue('from-testcase');

	await page
		.locator('.requestable-execution__actions button')
		.filter({ hasText: 'Execute' })
		.click();
	await expect.poll(() => executionRequests.length).toBe(1);
	expect(executionRequests[0]).toContain('__sequence=TestSequence');
	expect(executionRequests[0]).toContain('__nocache=true');
	// each run has a context of its own, which Stop aborts
	expect(executionRequests[0]).toMatch(/__context=studio-web-execution-[0-9a-f-]{36}&/);
	expect(executionRequests[0]).toContain('__removeContext=true');
	expect(executionRequests[0]).toContain('input=from-testcase');

	await ensureButtonExpanded(page, /Test cases \(1\)/);
	await page.locator('.requestable-testcases__grid button').filter({ hasText: 'Execute' }).click();
	await expect.poll(() => executionRequests.length).toBe(2);
	expect(executionRequests[1]).toContain('__sequence=TestSequence');
	expect(executionRequests[1]).toContain('__nocache=true');
	// each run has a context of its own, which Stop aborts
	expect(executionRequests[1]).toMatch(/__context=studio-web-execution-[0-9a-f-]{36}&/);
	expect(executionRequests[1]).toContain('__removeContext=true');
	expect(executionRequests[1]).toContain('__testcase=PresetInput');
	expect(executionRequests[1]).not.toContain('input=');
});

test('studio redirects authenticated users without the web admin role', async ({ page }) => {
	await mockStudioServices(page, { roles: ['TEST_PLATFORM'] });

	await page.goto('/studio/');

	await expect(page).toHaveURL(/\/dashboard\/$/);
});

test('studio frontend profile exposes preview devices from a navigation drawer', async ({
	page
}) => {
	await mockStudioServices(page);
	await page.goto('/studio/');

	await selectTreeNode(page, projectName);
	await page.getByRole('radio', { name: 'Frontend' }).click();

	await expect(page.getByRole('tab', { name: 'Palette' })).toBeVisible();
	await expect(page.getByRole('tab', { name: 'Properties', exact: true })).toBeVisible();
	await expect(page.getByRole('tab', { name: 'Frontend', exact: true })).toBeVisible();
	await expect(page.getByRole('tab', { name: 'Doc', exact: true })).toBeVisible();
	await expect(page.getByRole('tab', { name: /Devices/ })).toHaveCount(0);
	await page.getByRole('button', { name: 'Choose preview device' }).click();
	await expect(page.getByText('Current device')).toBeVisible();
	await expect(page.getByRole('button', { name: 'Select device Responsive' })).toBeVisible();

	await page.getByRole('button', { name: /Apple iPhone/ }).click();
	await page.getByRole('button', { name: 'Select device iPhone 17 Pro', exact: true }).click();

	await expect(page.getByText('iPhone 17 Pro').first()).toBeVisible();
	await page.getByRole('button', { name: 'Choose preview device' }).click();
	await expect(page.getByRole('button', { name: 'Landscape orientation' })).toBeEnabled();

	await page.getByRole('button', { name: 'Landscape orientation' }).click();
	await expect(page.getByText('iPhone 17 Pro · 874×402')).toBeVisible();
});

/**
 * The tests of the turns run as on a modest machine: without GPU, their processor slowed down by
 * slowDown, and with the scrollbars that the headless browser hides by default.
 */
const onModestMachine = test.extend({
	launchOptions: [
		async ({ launchOptions }, use) => {
			await use({
				...launchOptions,
				args: [...(launchOptions.args ?? []), '--disable-gpu'],
				ignoreDefaultArgs: ['--hide-scrollbars']
			});
		},
		{ scope: 'worker' }
	]
});

onModestMachine.describe('preview turns as on a modest machine', () => {
	// slowed down on purpose, and turning again when the machine kept some frames
	onModestMachine.describe.configure({ timeout: 90000 });

	onModestMachine(
		'dashboard preview turns a phone a quarter turn and back, and no computer',
		async ({ page }) => {
			await mockStudioServices(page);
			await serveTurningPage(page);
			// a visitor who did not log in, as on the dashboard of a Studio: each navigation checks again
			await page.route('**/admin/services/engine.CheckAuthentication*', (route) =>
				route.fulfill({
					json: { admin: { authenticated: false, roles: { role: [{ name: 'TEST_PLATFORM' }] } } }
				})
			);
			await page.route('**/admin/services/projects.List*', (route) =>
				route.fulfill({
					json: {
						admin: {
							projects: { project: [{ name: projectName, comment: '', hasFrontend: 'true' }] }
						}
					}
				})
			);
			const frame = (title) => `iframe[title='${title} Preview']`;

			// the preview of the frontend of the project, whose list opens the devices
			await page.goto('/dashboard/');
			await page
				.locator(`a[href*="/dashboard/${projectName}/frontend"]`)
				.first()
				.dispatchEvent('click');
			await expect(page).toHaveURL(new RegExp(`/dashboard/${projectName}/frontend/[^/]+/$`));
			await page.getByRole('button', { name: /Apple — Mac/ }).click();
			await page.locator('a[href="../MacBook-Air-13/"]').click();
			await expect(page.locator(frame('MacBook Air 13"'))).toBeAttached();
			await expect(page.getByRole('button', { name: 'Rotate', exact: true })).toHaveCount(0);
			await expectShownWhole(page, frame('MacBook Air 13"'), 'dashboard');
			await page.screenshot({ path: test.info().outputPath('dashboard-computer.png') });

			await page.getByRole('button', { name: /Apple — iPhone/ }).click();
			await page.locator('a[href="../iPhone-17-Pro_v/"]').click();
			await expect(page.locator(frame('iPhone 17 Pro'))).toBeAttached();
			await expectShownWhole(page, frame('iPhone 17 Pro'), 'dashboard');

			await slowDown(page);
			const rotate = () => page.getByRole('button', { name: 'Rotate', exact: true }).click();
			await expectTurnAndBack(page, 'dashboard', rotate, async (landscape) => {
				await expect(page).toHaveURL(landscape ? /iPhone-17-Pro_h\/$/ : /iPhone-17-Pro_v\/$/);
				if (landscape) {
					await expectShownWhole(page, frame('iPhone 17 Pro'), 'dashboard');
					await page.screenshot({
						path: test.info().outputPath('dashboard-phone-landscape.png')
					});
				}
			});

			// with the motion reduced, it turns at once
			await page.emulateMedia({ reducedMotion: 'reduce' });
			expectTurnAtOnce(await watchTurn(page, 'dashboard', rotate, 600), -90);
		}
	);

	onModestMachine(
		'web Studio preview turns a phone a quarter turn and back, and no computer',
		async ({ page }) => {
			await mockStudioServices(page);
			await serveTurningPage(page);
			await page.goto('/studio/');
			await selectTreeNode(page, projectName);
			await page.getByRole('radio', { name: 'Frontend' }).click();
			const stage = '.studio-preview__stage--framed';

			await page.getByRole('button', { name: 'Choose preview device' }).click();
			await page.getByRole('button', { name: /Apple Mac/ }).click();
			await page
				.getByRole('button', { name: 'Select device MacBook Air 13"', exact: true })
				.click();
			await expect(page.locator(stage)).toBeAttached();
			await expect(page.getByRole('button', { name: 'Rotate viewport' })).toHaveCount(0);
			await expectShownWhole(page, stage, 'studio');
			await page.screenshot({ path: test.info().outputPath('studio-computer.png') });

			await page.getByRole('button', { name: 'Choose preview device' }).click();
			await expect(page.getByRole('button', { name: 'Landscape orientation' })).toBeDisabled();
			await page.getByRole('button', { name: /Apple iPhone/ }).click();
			await page.getByRole('button', { name: 'Select device iPhone 17 Pro', exact: true }).click();
			await expect(page.getByText('iPhone 17 Pro').first()).toBeVisible();
			await expectShownWhole(page, stage, 'studio');
			await page.screenshot({ path: test.info().outputPath('studio-phone-portrait.png') });

			await slowDown(page);
			const rotate = () => page.getByRole('button', { name: 'Rotate viewport' }).click();
			await expectTurnAndBack(page, 'studio', rotate, async (landscape) => {
				if (landscape) {
					await expect(page.locator(stage)).toBeAttached();
					await expectShownWhole(page, stage, 'studio');
				}
				await page.screenshot({
					path: test.info().outputPath(`studio-phone-${landscape ? 'landscape' : 'back'}.png`)
				});
			});

			// with the motion reduced, it turns at once
			await page.emulateMedia({ reducedMotion: 'reduce' });
			expectTurnAtOnce(await watchTurn(page, 'studio', rotate, 600), -90);
		}
	);
});

for (const [production, served] of /** @type {const} */ ([
	['none', true],
	['built', false]
])) {
	test(`studio frontend ${served ? 'serves' : 'shows'} an NGX application whose production build is ${production}`, async ({
		page
	}) => {
		await mockStudioServices(page);
		// the project has an NGX application: its menu executes it
		await page.route('**/admin/services/studio.treeview.ContextMenu**', async (route) => {
			const params = new URLSearchParams(route.request().postData() ?? '');
			if (params.get('id') !== projectName) {
				await route.fallback();
				return;
			}
			await route.fulfill({
				json: { menu: { items: [{ id: 'frontend.execute', label: 'Execute' }] } }
			});
		});
		/** @type {string[]} */
		const actions = [];
		/** @type {import('@playwright/test').WebSocketRoute | undefined} */
		let builder;
		await page.routeWebSocket(/studio\.ngxbuilder\.WsBuilder/, (ws) => {
			builder = ws;
			ws.onMessage((message) => {
				const { action } = JSON.parse(String(message));
				actions.push(action);
				if (action === 'attach') {
					// the builder tells whether the application is built, before the state of its development server
					for (const [type, value] of [
						['state', 'auto:none'],
						['production', production],
						['state', 'dev:idle'],
						['state', 'local:idle']
					]) {
						ws.send(JSON.stringify({ type, value }));
					}
				}
			});
		});
		await page.goto('/studio/');
		await selectTreeNode(page, projectName);
		await page.getByRole('radio', { name: 'Frontend' }).click();
		await expect.poll(() => actions.includes('attach')).toBe(true);
		const dev = page.getByRole('radio', { name: 'Dev' });
		if (served) {
			// as the Eclipse Studio opens its application editor: the switch shows Dev at once, the application
			// once served
			await expect.poll(() => actions.includes('build_dev')).toBe(true);
			await expect(dev).toHaveAttribute('aria-checked', 'true');
			await expect(
				page.getByText(`The development server of ${projectName} starts…`)
			).toBeVisible();
			await expect(page.getByRole('textbox', { name: 'Address of the page' })).toHaveValue('');
			const url = `/convertigo/projects/${projectName}/DisplayObjects/dev40000/`;
			builder?.send(JSON.stringify({ type: 'state', value: 'dev:serving' }));
			builder?.send(JSON.stringify({ type: 'load', value: url }));
			await expect(page.locator(`iframe[title="${projectName} frontend"]`)).toHaveAttribute(
				'src',
				new RegExp(`dev40000`)
			);
			await expect(dev).toHaveAttribute('aria-checked', 'true');
		} else {
			await page.waitForTimeout(1500);
			expect(actions).not.toContain('build_dev');
		}
	});
}

test('studio builds the application of the project to deploy, not the one shown', async ({
	page
}) => {
	const projects = [projectName, 'Library'];
	await mockStudioServices(page, { projects });
	await page.route('**/admin/services/studio.treeview.ContextMenu**', async (route) => {
		const id = new URLSearchParams(route.request().postData() ?? '').get('id') ?? '';
		if (!projects.includes(id)) {
			await route.fallback();
			return;
		}
		await route.fulfill({
			json: { menu: { items: [{ id: 'frontend.execute', label: 'Execute' }] } }
		});
	});
	await page.route('**/admin/services/studio.project.ArchiveOptions', (route) =>
		route.fulfill({
			json: { options: [], version: '1.0', unbuiltMessage: 'The application is not built.' }
		})
	);
	/** @type {string[]} */
	const builds = [];
	/** @type {import('@playwright/test').WebSocketRoute | undefined} */
	let builder;
	await page.routeWebSocket(/studio\.ngxbuilder\.WsBuilder/, (ws) => {
		builder = ws;
		ws.onMessage((message) => {
			const { action, project } = JSON.parse(String(message));
			if (action === 'attach') {
				for (const [type, value] of [
					['production', 'built'],
					['state', 'dev:idle'],
					['state', 'local:idle']
				]) {
					ws.send(JSON.stringify({ type, value }));
				}
			} else if (action === 'build_local') {
				builds.push(project);
			}
		});
	});
	await page.goto('/studio/');
	// the application of the first project shows
	await selectTreeNode(page, projectName);
	await page.getByRole('radio', { name: 'Frontend' }).click();
	await expect.poll(() => Boolean(builder)).toBe(true);

	const dialog = page.getByRole('dialog', { name: 'Export Library' });
	const build = dialog.getByRole('button', { name: 'Build for production' });
	await page.getByRole('radio', { name: 'Backend' }).click();
	await openTreeMenu(page, 'Library');
	await page.getByRole('menuitem', { name: 'Export as .car' }).click();
	await build.click();
	await expect.poll(() => builds).toEqual(['Library']);
	// once built, the dialog comes back
	builder?.send(JSON.stringify({ type: 'built', value: 'success' }));
	await expect(dialog).toBeVisible();

	// not after a build that failed: the next one was not asked for the export
	await build.click();
	await expect.poll(() => builds).toEqual(['Library', 'Library']);
	builder?.send(JSON.stringify({ type: 'built', value: 'failed' }));
	builder?.send(JSON.stringify({ type: 'built', value: 'success' }));
	await page.waitForTimeout(500);
	await expect(dialog).toHaveCount(0);
});

test('studio tree shows a project an agent creates through the MCP', async ({ page }) => {
	const projects = [projectName];
	await mockStudioServices(page, { projects });
	// the engine announces the project once it is saved, after the tree of the Studio is loaded
	let announce = () => {};
	const created = new Promise((resolve) => (announce = () => resolve(undefined)));
	let subscriptions = 0;
	await page.route('**/admin/services/events.Subscribe**', async (route) => {
		if (subscriptions++ === 0) {
			await created;
		}
		const event = {
			id: 'agent-app-saved',
			topic: 'projects.changed',
			timestamp: 2,
			instance: 'studio-test',
			payload: {
				project: 'AgentApp',
				qname: 'AgentApp',
				scope: 'project',
				reason: 'project.exported'
			}
		};
		await route.fulfill({
			status: 200,
			headers: { 'cache-control': 'no-cache', 'content-type': 'text/event-stream;charset=UTF-8' },
			body: `id: ${event.id}\ndata: ${JSON.stringify(event)}\n\n`
		});
	});
	await page.goto('/studio/');
	const tree = page.getByRole('tree', { name: 'Projects' });
	const node = (name) => tree.locator(`button.studio-tree-node__content[data-node-id="${name}"]`);
	await expect(node(projectName)).toBeVisible();
	await expect(node('AgentApp')).toHaveCount(0);

	projects.push('AgentApp');
	announce();
	await expect(node('AgentApp')).toBeVisible();
	await expect(node(projectName)).toBeVisible();
});

test('studio follows a Flow bootstrap to the new project, exact source and dev viewer', async ({
	page
}) => {
	const createdProject = 'BootstrappedFlowApp';
	const sourcePath =
		'libs/flow/frontbuilder/svelte/model/BootstrappedFlowApp/src/routes/+page.flow.svelte';
	const sourceId = `${createdProject}.Engine.frontends.svelte.routes.home.structure.welcomeTitle`;
	await mockStudioServices(page, {
		projects: [projectName, createdProject],
		authoringTargets: { [`${createdProject}:${sourcePath}`]: sourceId },
		adminEvents: [
			{
				id: 'bootstrap-source',
				topic: 'flow.source.changed',
				timestamp: 2,
				instance: 'studio-test',
				payload: { project: createdProject, sourcePath, reveal: true }
			},
			{
				id: 'bootstrap-viewer',
				topic: 'flow.browser.open',
				timestamp: 3,
				instance: 'studio-test',
				payload: {
					project: createdProject,
					url: '/convertigo/gw/studio-test-ticket/',
					kind: 'frontbuilder.svelte.dev'
				}
			}
		]
	});
	await page.goto('/studio/');

	await expect(page).toHaveURL(/BootstrappedFlowApp\.Engine\.frontends\.svelte/);
	await expect(page.getByRole('radio', { name: 'Frontend' })).toHaveAttribute(
		'aria-checked',
		'true'
	);
	await expect(page.locator('iframe[title="BootstrappedFlowApp frontend"]')).toHaveAttribute(
		'src',
		/\/convertigo\/gw\/studio-test-ticket\/$/
	);
	await expect(
		page.frameLocator('iframe[title="BootstrappedFlowApp frontend"]').getByText('Dev preview')
	).toBeVisible();
});

/** @param {Record<string, unknown>} payload */
function studioReveal(payload) {
	return {
		topic: 'studio.reveal',
		payload: { kind: 'object', sequence: '', page: '', application: '', ...payload }
	};
}

test('studio follows the objects an agent reveals in the Vibe profile, in the tree and the Flow', async ({
	page
}) => {
	await mockStudioServices(page, { assistant: true });
	const events = await routeAdminEvents(page);
	await page.goto('/studio/');
	await page.getByRole('radio', { name: 'Vibe' }).click();
	const tree = page.getByRole('tree', { name: 'Projects' });
	await expect(tree.locator(`[data-node-id="${projectName}"]`).first()).toBeVisible();
	await expect(page.getByRole('tab', { name: 'Graph', exact: true })).toHaveCount(0);
	// the user talks to the agent: the focus is in the frame of the Assistant
	const assistant = page.locator('iframe[title="Convertigo Assistant"]');
	await expect(assistant).toBeVisible();
	await assistant.focus();
	await page.waitForTimeout(4_200);

	// a burst of changes of the agent: the last one shows
	events.send(
		studioReveal({ project: projectName, id: sequenceId, kind: 'sequence', sequence: sequenceId }),
		studioReveal({
			project: projectName,
			id: initStepId,
			kind: 'sequence.child',
			sequence: sequenceId
		})
	);
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText('Init');
	await expect(page).toHaveURL(/TestSequence/);
	await expect(page.getByRole('tab', { name: 'Graph', exact: true })).toHaveAttribute(
		'aria-selected',
		'true'
	);
	await expect(flowNodeName(page, 'Init')).toBeVisible();
	expect(await page.evaluate(() => document.activeElement?.tagName)).toBe('IFRAME');
});

test('studio lists what the agent does, pauses while the user works and resumes on demand', async ({
	page
}) => {
	await mockStudioServices(page, { assistant: true });
	const events = await routeAdminEvents(page);
	await page.goto('/studio/');
	await page.getByRole('radio', { name: 'Vibe' }).click();
	const tree = page.getByRole('tree', { name: 'Projects' });
	await expect(tree.locator(`[data-node-id="${projectName}"]`).first()).toBeVisible();
	const assistant = page.locator('iframe[title="Convertigo Assistant"]');
	await expect(assistant).toBeVisible();
	await assistant.focus();
	await page.waitForTimeout(4_200);

	events.send(
		studioReveal({ project: projectName, id: sequenceId, kind: 'sequence', sequence: sequenceId })
	);
	const chip = page.locator('[data-agent-follow]');
	await expect(chip).toContainText(sequenceName);
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText(sequenceName);
	// the object the agent touched is marked in the tree
	await expect(
		tree.locator(`[data-row-id="${sequenceId}"] .studio-tree-node__agent-mark--self`)
	).toBeVisible();

	// the user works in the Studio while the agent works: following pauses and offers to resume
	await tree.locator(`[data-node-id="${projectName}"]`).first().click();
	await expect(chip).toContainText('Paused while you work');
	events.send(
		studioReveal({
			project: projectName,
			id: initStepId,
			kind: 'sequence.child',
			sequence: sequenceId,
			change: 'created',
			summary: 'Added the step Init'
		})
	);
	await expect(chip).toContainText('1 new');
	await page.waitForTimeout(2_000);
	// the selection stays where the user left it
	const path = page.getByRole('navigation', { name: 'Selection path' });
	await expect(path).toContainText(sequenceName);
	await expect(path).not.toContainText('Init');

	// the feed lists the actions, the last first, with the change the MCP told
	await chip.getByRole('button', { name: 'Agent activity' }).click();
	const feed = page.getByRole('dialog', { name: 'Agent activity' });
	await expect(feed.locator('li')).toHaveCount(2);
	await expect(feed.locator('li').first()).toContainText('Created step Init');
	await expect(feed.locator('li').first()).toContainText('Added the step Init');
	await page.keyboard.press('Escape');
	await expect(feed).toHaveCount(0);

	await chip.getByRole('button', { name: 'Resume' }).click();
	await expect(chip).not.toContainText('Paused');
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText('Init');
	await expect(flowNodeName(page, 'Init')).toBeVisible();

	// an entry clicked shows its object
	await chip.getByRole('button', { name: 'Agent activity' }).click();
	await feed.locator('li').last().getByRole('button').click();
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toHaveAttribute(
		'data-row-id',
		sequenceId
	);
});

test('studio shows the agent working from the start of a turn the Assistant tells, until its end', async ({
	page
}) => {
	await mockStudioServices(page, { assistant: true });
	const events = await routeAdminEvents(page);
	// the Assistant tells the Studio embedding it when a turn of its agent starts and ends
	await page.route('**/projects/lib_ConvertigoAssistant/DisplayObjects/mobile/**', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'text/html',
			body: `<!doctype html>
			<html><body>
				<main data-testid="assistant-run">Assistant</main>
				<script>
					window.tellRun = (running) =>
						parent.postMessage(
							{ type: 'convertigo:assistant-run', running, runid: 'run-1', conversation: 'c-1' },
							location.origin
						);
				</script>
			</body></html>`
		})
	);
	await page.goto('/studio/');
	await page.getByRole('radio', { name: 'Vibe' }).click();
	const tree = page.getByRole('tree', { name: 'Projects' });
	await expect(tree.locator(`[data-node-id="${projectName}"]`).first()).toBeVisible();
	await expect(
		page.frameLocator('iframe[title="Convertigo Assistant"]').getByTestId('assistant-run')
	).toBeVisible();
	const assistant = page.frames().find((frame) => frame.url().includes('lib_ConvertigoAssistant'));
	const chip = page.locator('[data-agent-follow]');

	// the turn starts: the agent works before it changes anything, as it reads the project
	await assistant?.evaluate(() => /** @type {any} */ (window).tellRun(true));
	await expect(chip).toContainText('Agent working');
	await expect(chip.locator('.studio-agent-follow__chip--working')).toBeVisible();

	// the user works in the Studio meanwhile: following pauses, the changes of the agent wait
	await tree.locator(`[data-node-id="${projectName}"]`).first().click();
	await expect(chip).toContainText('Paused while you work');
	events.send(
		studioReveal({ project: projectName, id: sequenceId, kind: 'sequence', sequence: sequenceId })
	);
	await expect(chip).toContainText('1 new');
	const path = page.getByRole('navigation', { name: 'Selection path' });
	await expect(path).not.toContainText(sequenceName);

	// the turn ends: the pause of the user's work ends with it, the Studio stays where the user is
	await assistant?.evaluate(() => /** @type {any} */ (window).tellRun(false));
	await expect(chip).not.toContainText('Paused');
	await expect(chip).toContainText('1 change');
	await expect(chip.locator('.studio-agent-follow__chip--idle')).toBeVisible();
	await expect(path).not.toContainText(sequenceName);
});

test('studio follows an agent in another profile only when its preference asks', async ({
	page
}) => {
	await mockStudioServices(page, { assistant: true });
	const events = await routeAdminEvents(page);
	await page.goto('/studio/');
	await expect(page.getByRole('radio', { name: 'Backend' })).toHaveAttribute(
		'aria-checked',
		'true'
	);
	const tree = page.getByRole('tree', { name: 'Projects' });
	await expect(tree.locator(`[data-node-id="${projectName}"]`).first()).toBeVisible();
	const reveal = studioReveal({
		project: projectName,
		id: initStepId,
		kind: 'sequence.child',
		sequence: sequenceId
	});
	events.send(reveal);
	await page.waitForTimeout(1_500);
	// the project the Studio selected at start stays selected
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toHaveAttribute(
		'data-row-id',
		projectName
	);

	await page.getByRole('button', { name: 'Studio preferences' }).click();
	const dialog = page.getByRole('dialog', { name: 'Studio preferences' });
	await dialog.getByLabel('Follow the agent of the Assistant').selectOption('always');
	await dialog.getByRole('button', { name: 'Apply' }).click();
	await expect(dialog).toHaveCount(0);

	events.send(reveal);
	// the user has just clicked: the reveal waits for the user to stop
	await page.waitForTimeout(1_500);
	// the project the Studio selected at start stays selected
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toHaveAttribute(
		'data-row-id',
		projectName
	);
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText('Init', {
		timeout: 8_000
	});
	await expect(page.getByRole('tab', { name: 'Graph', exact: true })).toHaveAttribute(
		'aria-selected',
		'true'
	);
	await expect(flowNodeName(page, 'Init')).toBeVisible();
});

test('studio keeps a reveal of the agent while a dialog waits for the user', async ({ page }) => {
	await mockStudioServices(page, { assistant: true });
	const events = await routeAdminEvents(page);
	await page.goto('/studio/');
	await page.getByRole('radio', { name: 'Vibe' }).click();
	await page.getByRole('button', { name: 'Studio preferences' }).click();
	const dialog = page.getByRole('dialog', { name: 'Studio preferences' });
	await expect(dialog).toBeVisible();
	await page.waitForTimeout(4_200);

	events.send(
		studioReveal({ project: projectName, id: sequenceId, kind: 'sequence', sequence: sequenceId })
	);
	await page.waitForTimeout(1_500);
	// the project the Studio selected at start stays selected
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toHaveAttribute(
		'data-row-id',
		projectName
	);

	await dialog.getByRole('button', { name: 'Cancel' }).click();
	await expect(dialog).toHaveCount(0);
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText(
		sequenceName,
		{ timeout: 8_000 }
	);
});

test('studio shows the NGX page an agent reveals in the preview of its application', async ({
	page
}) => {
	const state = createStudioState();
	await mockStudioServices(page, { state, assistant: true });
	const events = await routeAdminEvents(page);
	const mobileId = `${projectName}.MobileApplication`;
	const applicationId = `${mobileId}.Application`;
	const pageId = `${applicationId}.pg:Checkout`;
	/** @type {Record<string, any[]>} */
	const ngxChildren = {
		[mobileId]: [
			treeNode(
				applicationId,
				'Application',
				'com.twinsoft.convertigo.beans.ngx.components.ApplicationComponent',
				{ children: true }
			)
		],
		[applicationId]: [folderNode(`${applicationId}:pg`, 'Pages')],
		[`${applicationId}:pg`]: [
			treeNode(pageId, 'Checkout', 'com.twinsoft.convertigo.beans.ngx.components.PageComponent')
		]
	};
	/** @param {string} id @param {boolean} flow */
	const children = (id, flow) =>
		id === projectName
			? [
					...treeviewChildren(id, flow, state),
					treeNode(
						mobileId,
						'MobileApplication',
						'com.twinsoft.convertigo.beans.core.MobileApplication',
						{
							children: true
						}
					)
				]
			: (ngxChildren[id] ?? treeviewChildren(id, flow, state));
	await page.route('**/admin/services/studio.treeview.Get**', async (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		if (state.closedProjects && !params.has('id') && !params.has('ids')) {
			await route.fallback();
			return;
		}
		const flow = params.get('flow') === 'true';
		const ids = JSON.parse(params.get('ids') ?? '[]');
		await route.fulfill({
			headers: { 'x-xsrf-token': 'studio-test-token' },
			json: ids.length
				? Object.fromEntries(ids.map((/** @type {string} */ id) => [id, children(id, flow)]))
				: { children: children(params.get('id') ?? projectName, flow) }
		});
	});
	/** @type {string[]} */
	const references = [];
	await page.route('**/admin/services/studio.ngxbuilder.Authoring**', async (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		references.push(`${params.get('action')}:${params.get('id')}`);
		await route.fulfill({
			headers: { 'x-xsrf-token': 'studio-test-token' },
			json: { classes: ['class1'], segment: 'checkout' }
		});
	});
	// the project has an NGX application, which its builder serves
	await page.route('**/admin/services/studio.treeview.ContextMenu**', async (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		if (params.get('id') !== projectName) {
			await route.fallback();
			return;
		}
		await route.fulfill({
			json: { menu: { items: [{ id: 'frontend.execute', label: 'Execute' }] } }
		});
	});
	/** @type {string[]} */
	const builderActions = [];
	/** @type {import('@playwright/test').WebSocketRoute | undefined} */
	let builder;
	await page.routeWebSocket(/studio\.ngxbuilder\.WsBuilder/, (ws) => {
		builder = ws;
		ws.onMessage((message) => {
			const { action } = JSON.parse(String(message));
			builderActions.push(action);
			if (action === 'attach') {
				for (const [type, value] of [
					['state', 'auto:none'],
					['production', 'built'],
					['state', 'dev:idle'],
					['state', 'local:idle']
				]) {
					ws.send(JSON.stringify({ type, value }));
				}
			}
		});
	});
	await page.goto('/studio/');
	await page.getByRole('radio', { name: 'Vibe' }).click();
	await expect(page.getByRole('tree', { name: 'Projects' })).toBeVisible();
	// the Vibe profile shows the development server of the application of the selected project, if it runs
	await expect.poll(() => builderActions).toContain('attach');
	// then the agent starts it, through the MCP: the Build view follows it, the preview stays on the built application
	const devUrl = `/convertigo/projects/${projectName}/DisplayObjects/dev40000/`;
	builder?.send(JSON.stringify({ type: 'state', value: 'dev:serving' }));
	builder?.send(JSON.stringify({ type: 'load', value: devUrl }));
	const preview = page.locator(`iframe[title="${projectName} frontend"]`);
	await page.waitForTimeout(4_200);
	await expect(preview).not.toHaveAttribute('src', /dev40000/);

	events.send(
		studioReveal({
			project: projectName,
			id: pageId,
			kind: 'ngx.page',
			page: pageId,
			application: applicationId
		})
	);
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText('Checkout');
	await expect(page.getByRole('tab', { name: 'Frontend', exact: true })).toHaveAttribute(
		'aria-selected',
		'true'
	);
	// the preview shows the development server the agent started, without starting another one
	await expect(preview).toHaveAttribute('src', /dev40000/);
	await expect(page.getByRole('radio', { name: 'Dev' })).toHaveAttribute('aria-checked', 'true');
	expect(builderActions).not.toContain('build_dev');
	// the preview finds the page, and opens it, as the application editor of the Eclipse Studio
	await expect.poll(() => references).toContain(`reference:${pageId}`);
});

test('studio frontend profile documents Flow properties from their authoring contract', async ({
	page
}) => {
	await mockStudioServices(page, { flowPicker: true });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('radio', { name: 'Frontend' }).click();
	await page.getByRole('tab', { name: 'Doc', exact: true }).click();

	// the Doc view, laid out by the dock among the other views of the Studio, names the object by its name
	await expect(
		page.locator('[data-dock-view="doc"]').getByRole('heading', { name: 'Svelte frontend' })
	).toBeVisible();
	await expect(page.getByText('Visible text rendered by the component.')).toBeVisible();
});

test('studio inserts and reorders source-backed frontend blocks at the requested tree position', async ({
	page
}) => {
	const state = createStudioState();
	await mockStudioServices(page, { state, frontendRefreshDelayMs: 4_000 });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await expandTreeNode(page, frontendBuilderId);
	await expandTreeNode(page, frontendStructureId);
	await selectTreeNode(page, frontendStructureId);
	await page.getByRole('radio', { name: 'Frontend' }).click();
	await page.getByRole('tab', { name: 'Palette' }).click();
	await expect(paletteItem(page, 'Text')).toBeVisible();
	await expectFrontendOrder(page, ['firstText', 'secondText']);

	await dragPaletteItemToTreeNode(page, 'Text', `${frontendStructureId}.secondText`, 0.08);

	await expect(
		page.locator(`button.studio-tree-node__content[data-node-id="${frontendStructureId}.text1"]`)
	).toBeVisible({ timeout: 2_500 });
	await expectFrontendOrder(page, ['firstText', 'text1', 'secondText']);
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText('New text');
	await expect(page.getByRole('textbox', { name: 'Rename step' })).toHaveCount(0);
	await expect(page.getByRole('tab', { name: 'Properties', exact: true })).toHaveAttribute(
		'aria-selected',
		'true'
	);

	await dragTreeNodeToTreeNode(
		page,
		`${frontendStructureId}.text1`,
		`${frontendStructureId}.secondText`,
		{ yRatio: 0.9 }
	);

	await expectFrontendOrder(page, ['firstText', 'secondText', 'text1']);
	await expect(page.locator('[role="treeitem"][aria-selected="true"]')).toContainText('New text');
});

test('studio palette announces and uses the page content target', async ({ page }) => {
	const addRequests = [];
	const containerId = `${frontendStructureId}.pageShell`;
	const path = 'frontends.svelte.routes.home.structure.pageShell';
	const slot = {
		id: 'children',
		label: 'Content',
		sourceMutationPath: 'frontAst.nodes[0].children'
	};
	const state = createStudioState({ frontendNodes: [{ id: 'pageShell', label: 'Page shell' }] });
	await mockStudioServices(page, { state, addRequests });
	await page.route('**/admin/services/studio.palette.Get', async (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		if (params.get('id') !== frontendStructureId) return route.fallback();
		const response = paletteResponse(params);
		Object.assign(response.categories[0].items[0], {
			addTarget: { id: containerId, label: 'Page shell', path, slot }
		});
		await route.fulfill({ json: response });
	});
	await page.route('**/admin/services/studio.dbo.Accept', async (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		if (params.get('target') !== containerId) return route.fallback();
		await route.fulfill({ json: { accept: true } });
	});
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await expandTreeNode(page, frontendBuilderId);
	await selectTreeNode(page, frontendStructureId);
	await page.getByRole('radio', { name: 'Frontend' }).click();
	await page.getByRole('tab', { name: 'Palette' }).click();

	await page.getByRole('button', { name: 'Add Text to Page shell', exact: true }).click();
	await expect.poll(() => addRequests.length).toBe(1);
	expect(addRequests[0].get('target')).toBe(containerId);
	expect(addRequests[0].get('position')).toBe('inside');
	expect(parseServiceJson(addRequests[0].get('data')).data).toMatchObject({
		targetPath: path,
		targetSlot: slot
	});
});

test('studio drops a frontend block on a closed container without leaving its placeholder', async ({
	page
}) => {
	const state = createStudioState();
	await mockStudioServices(page, { state });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await expandTreeNode(page, frontendBuilderId);
	await selectTreeNode(page, frontendStructureId);
	await page.getByRole('radio', { name: 'Frontend' }).click();
	await page.getByRole('tab', { name: 'Palette' }).click();
	await expect(paletteItem(page, 'Text')).toBeVisible();

	// the structure is closed, its children are not loaded: the placeholder goes after it
	await dragPaletteItemToTreeNode(page, 'Text', frontendStructureId, 0.5);

	await expect(
		page.locator(`button.studio-tree-node__content[data-node-id="${frontendStructureId}.text1"]`)
	).toBeVisible();
	await expect(
		page.locator('button.studio-tree-node__content[data-node-id*="__pending_"]')
	).toHaveCount(0);
});

test('studio drops a block from the preview after a node that takes nothing inside', async ({
	page
}) => {
	const state = createStudioState();
	const addRequests = [];
	await mockStudioServices(page, {
		state,
		addRequests,
		authoringReferences: { secondText: `${frontendStructureId}.secondText` }
	});
	// the Dev viewer drops a palette block in the middle of the second text
	await page.route('**/convertigo/gw/studio-test-ticket/**', async (route) => {
		await route.fulfill({
			status: 200,
			contentType: 'text/html',
			body: `<!doctype html><html><body><button type="button">Drop on the second text</button><script>
				document.querySelector('button').addEventListener('click', () => parent.postMessage({
					protocol: 'convertigo.flow.authoring.v1',
					type: 'authoring.drop',
					reference: {
						nodeId: 'secondText',
						sourceRelativePath: 'model/StudioProject/src/routes/+page.flow.svelte',
						sourceMutationPath: 'frontAst.nodes[1]'
					},
					position: 'inside',
					payload: { type: 'paletteData', data: { type: 'FrontendBlock', id: 'FrontendBlock:svelte.text', block: 'svelte.text', name: 'Text' } }
				}, location.origin));
			</script></body></html>`
		});
	});
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await expandTreeNode(page, frontendBuilderId);
	await expandTreeNode(page, frontendStructureId);
	await selectTreeNode(page, frontendStructureId);
	await page.getByRole('radio', { name: 'Frontend' }).click();
	await page.getByRole('radio', { name: 'Dev', exact: true }).click();
	await expectFrontendOrder(page, ['firstText', 'secondText']);

	await page
		.frameLocator('iframe[title="StudioProject frontend"]')
		.getByRole('button', { name: 'Drop on the second text' })
		.click();

	// a text takes no child: the block goes after it, as in the tree, not at the end of the page
	await expect
		.poll(() => addRequests.map((params) => `${params.get('target')}:${params.get('position')}`))
		.toEqual([`${frontendStructureId}.secondText:after`]);
	await expectFrontendOrder(page, ['firstText', 'secondText', 'text1']);
});

test('studio runs the actions of the chip of the preview as its tree does', async ({ page }) => {
	const state = createStudioState();
	const contextActions = [];
	const removeRequests = [];
	await mockStudioServices(page, {
		state,
		contextActions,
		removeRequests,
		authoringReferences: { secondText: `${frontendStructureId}.secondText` }
	});
	// the chip of a Dev viewer asks for the actions of the second text, then runs two of them
	await page.route('**/convertigo/gw/studio-test-ticket/**', async (route) => {
		await route.fulfill({
			status: 200,
			contentType: 'text/html',
			body: `<!doctype html><html><body>
				<output id="actions"></output><output id="done"></output>
				<button type="button" id="ask">Ask the actions</button>
				<button type="button" id="disable">Disable</button>
				<button type="button" id="delete">Delete</button>
				<script>
					const reference = { nodeId: 'secondText', sourceMutationPath: 'frontAst.nodes[1]',
						sourceRelativePath: 'model/StudioProject/src/routes/+page.flow.svelte' };
					const send = (message) => parent.postMessage(Object.assign(
						{ protocol: 'convertigo.flow.authoring.v1', reference: reference }, message), location.origin);
					addEventListener('message', (event) => {
						if (event.data && event.data.type === 'authoring.actions') {
							document.getElementById('actions').textContent =
								event.data.actions.map((action) => action.id).join(',');
						}
						if (event.data && event.data.type === 'authoring.action.done') {
							document.getElementById('done').textContent += event.data.action + ';';
						}
					});
					document.getElementById('ask').onclick = () => send({ type: 'authoring.actions.request' });
					document.getElementById('disable').onclick = () =>
						send({ type: 'authoring.action', action: 'flow.node.disable' });
					document.getElementById('delete').onclick = () =>
						send({ type: 'authoring.action', action: 'object.delete' });
				</script></body></html>`
		});
	});
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await expandTreeNode(page, frontendBuilderId);
	await expandTreeNode(page, frontendStructureId);
	await selectTreeNode(page, frontendStructureId);
	await page.getByRole('radio', { name: 'Frontend' }).click();
	await page.getByRole('radio', { name: 'Dev', exact: true }).click();
	await expectFrontendOrder(page, ['firstText', 'secondText']);
	const viewer = page.frameLocator('iframe[title="StudioProject frontend"]');

	// the actions of the tree on the object itself, not those of the whole frontend
	await viewer.getByRole('button', { name: 'Ask the actions' }).click();
	await expect(viewer.locator('#actions')).toHaveText('flow.node.disable,object.delete');
	await viewer.getByRole('button', { name: 'Disable' }).click();
	await expect.poll(() => contextActions.at(-1)).toBe('flow.node.disable');
	await expect(viewer.locator('#done')).toHaveText('flow.node.disable;');
	// Delete asks the same confirmation as the tree
	page.once('dialog', (dialog) => dialog.accept());
	await viewer.getByRole('button', { name: 'Delete' }).click();
	await expect
		.poll(() => removeRequests.map((params) => params.get('id')))
		.toEqual([`${frontendStructureId}.secondText`]);
	await expect(viewer.locator('#done')).toHaveText('flow.node.disable;object.delete;');
	await expectFrontendOrder(page, ['firstText']);
});

test('studio tells the preview when its move is over and highlights the moved node where it is', async ({
	page
}) => {
	const state = createStudioState();
	await mockStudioServices(page, {
		state,
		authoringReferences: {
			firstText: `${frontendStructureId}.firstText`,
			secondText: `${frontendStructureId}.secondText`
		}
	});
	// a Dev viewer moves the second text before the first one, and shows what the Studio tells it
	await page.route('**/convertigo/gw/studio-test-ticket/**', async (route) => {
		await route.fulfill({
			status: 200,
			contentType: 'text/html',
			body: `<!doctype html><html><body>
				<output id="highlight"></output><output id="done"></output>
				<button type="button" id="move">Move before the first text</button>
				<script>
					const path = 'model/StudioProject/src/routes/+page.flow.svelte';
					addEventListener('message', (event) => {
						const message = event.data || {};
						if (message.type === 'authoring.highlight') {
							document.getElementById('highlight').textContent =
								message.reference.nodeId + '@' + message.reference.sourceMutationPath;
						}
						if (message.type === 'authoring.move.done') {
							document.getElementById('done').textContent = message.reference.nodeId;
						}
					});
					parent.postMessage({ protocol: 'convertigo.flow.authoring.v1', type: 'viewer.ready' }, location.origin);
					document.getElementById('move').onclick = () => parent.postMessage({
						protocol: 'convertigo.flow.authoring.v1', type: 'authoring.move', position: 'before',
						source: { nodeId: 'secondText', sourceRelativePath: path, sourceMutationPath: 'frontAst.nodes[1]' },
						reference: { nodeId: 'firstText', sourceRelativePath: path, sourceMutationPath: 'frontAst.nodes[0]' }
					}, location.origin);
				</script></body></html>`
		});
	});
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await expandTreeNode(page, frontendBuilderId);
	await expandTreeNode(page, frontendStructureId);
	await selectTreeNode(page, `${frontendStructureId}.secondText`);
	await page.getByRole('radio', { name: 'Frontend' }).click();
	await page.getByRole('radio', { name: 'Dev', exact: true }).click();
	const viewer = page.frameLocator('iframe[title="StudioProject frontend"]');
	await expect(viewer.locator('#highlight')).toHaveText('secondText@frontAst.nodes[1]');

	await viewer.getByRole('button', { name: 'Move before the first text' }).click();

	// the moved text keeps its id: the viewer is told the move is over, and where the text is now
	await expect(viewer.locator('#done')).toHaveText('secondText');
	await expect(viewer.locator('#highlight')).toHaveText('secondText@frontAst.nodes[0]');
	await expectFrontendOrder(page, ['secondText', 'firstText']);
});

test('studio vibe profile gives the Assistant the selected project and keeps the live frontend beside it', async ({
	page
}) => {
	const state = createStudioState();
	const contextActions = [];
	await page.setViewportSize({ width: 1440, height: 900 });
	await mockStudioServices(page, {
		state,
		contextActions,
		assistant: true,
		projects: [projectName, 'AnotherFlowProject']
	});
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('radio', { name: 'Vibe' }).click();

	const assistantFrame = page.frameLocator('iframe[title="Convertigo Assistant"]');
	await expect(page.locator('iframe[title="Convertigo Assistant"]')).toHaveAttribute(
		'src',
		/DisplayObjects\/mobile\/path-to-xfirst\/:threadid\?.*serverAgent=1/
	);
	await expect
		.poll(async () => {
			const src = await page.locator('iframe[title="Convertigo Assistant"]').getAttribute('src');
			return new URL(src ?? '', page.url()).searchParams.get('targetProject');
		})
		.toBeNull();
	await expect
		.poll(async () => {
			const src = await page.locator('iframe[title="Convertigo Assistant"]').getAttribute('src');
			return new URL(src ?? '', page.url()).searchParams.get('agentProfile');
		})
		.toBeNull();
	await expect(assistantFrame.getByTestId('assistant-context')).toHaveText(
		`${projectName} · studio`
	);
	await expect(assistantFrame.getByTestId('assistant-context')).toHaveAttribute(
		'data-server-agent',
		'1'
	);
	await expect(assistantFrame.getByTestId('assistant-context')).toHaveAttribute(
		'data-assistant-runtime',
		'server'
	);
	await expect(assistantFrame.getByTestId('assistant-context')).toHaveAttribute(
		'data-agent-bridge-available',
		'true'
	);
	await expect(assistantFrame.getByTestId('assistant-context')).toHaveAttribute(
		'data-query-project',
		'No project'
	);
	await expect(assistantFrame.getByTestId('assistant-context')).toHaveAttribute(
		'data-agent-profile',
		'flow'
	);
	const assistantElement = page.locator('iframe[title="Convertigo Assistant"]');
	const originalAssistantUrl = await assistantElement.getAttribute('src');
	await assistantFrame.getByTestId('assistant-context').evaluate((node) => {
		node.dataset.conversationProof = 'keep-this-conversation';
	});
	await expect(page.getByRole('tab', { name: 'Frontend', exact: true })).toHaveAttribute(
		'aria-selected',
		'true'
	);

	const actions = page.getByRole('button', { name: 'Actions for Svelte frontend' });
	await actions.click();
	await page.getByRole('menuitem', { name: /Start dev mode/ }).click();
	await expect.poll(() => contextActions).toEqual(['frontbuilder.svelte.dev.start']);
	await expect(page.locator('iframe[title="StudioProject frontend"]')).toHaveAttribute(
		'src',
		/\/convertigo\/gw\/studio-test-ticket\/$/
	);
	await expect(page.getByText('Dev', { exact: true })).toBeVisible();

	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Execution', exact: true }).click();
	await expect(page.getByText('Variables (1)')).toBeVisible();
	await selectTreeNode(page, 'AnotherFlowProject');
	await expect(assistantFrame.getByTestId('assistant-context')).toHaveText(
		'AnotherFlowProject · studio'
	);
	await expect(assistantElement).toHaveAttribute('src', originalAssistantUrl ?? '');
	await expect(assistantFrame.getByTestId('assistant-context')).toHaveAttribute(
		'data-conversation-proof',
		'keep-this-conversation'
	);
});

test('desktop studio shows the browser of the agents in its Agent view, which takes the input of the user', async ({
	page
}) => {
	// the bridge of the desktop Studio, as its preload gives it: frames and states of the browser of the agents
	await page.addInitScript(() => {
		/** @type {any} */
		const calls = [];
		/** @type {any} */
		const listeners = { frame: [], state: [] };
		/** @type {any} */ (window).agentScreenCalls = calls;
		/** @type {any} */ (window).agentScreenEmit = (
			/** @type {string} */ kind,
			/** @type {any} */ value
		) => listeners[kind].forEach((/** @type {any} */ callback) => callback(value));
		/** @type {any} */ (window).convertigoStudio = {
			inspect: () => {},
			debugApplication: () => {},
			agentScreen: {
				start: () => calls.push('start'),
				watch: () => calls.push('watch'),
				stop: () => calls.push('stop'),
				show: () => calls.push('show'),
				input: (/** @type {any} */ input) => calls.push({ ...input }),
				onFrame: (/** @type {any} */ callback) => {
					listeners.frame.push(callback);
					return () =>
						(listeners.frame = listeners.frame.filter((/** @type {any} */ c) => c !== callback));
				},
				onState: (/** @type {any} */ callback) => {
					listeners.state.push(callback);
					return () =>
						(listeners.state = listeners.state.filter((/** @type {any} */ c) => c !== callback));
				}
			}
		};
	});
	await mockStudioServices(page, { assistant: true, noProjects: true });
	await page.goto('/studio/');
	await page.getByRole('radio', { name: 'Vibe' }).click();
	const calls = () => page.evaluate(() => /** @type {any} */ (window).agentScreenCalls);
	const agentTab = page.getByRole('tab', { name: 'Agent' });

	// hidden, the view follows the address of the page only, the page the agent is on opening nothing
	await expect.poll(calls).toContain('watch');
	await expect(agentTab).not.toHaveAttribute('aria-selected', 'true');
	const app = 'http://localhost:28080/convertigo/projects/Crm/DisplayObjects/dev47297';
	await page.evaluate((url) => {
		/** @type {any} */ (window).agentScreenEmit('state', { state: 'on', url });
	}, `${app}/login`);
	await page.waitForTimeout(300);
	await expect(agentTab).not.toHaveAttribute('aria-selected', 'true');

	// the agent, followed, opens a page: the Studio shows it, as it shows the preview the agent opens
	await page.evaluate((url) => {
		/** @type {any} */ (window).agentScreenEmit('state', { state: 'on', url });
	}, `${app}/deals`);
	await expect(agentTab).toHaveAttribute('aria-selected', 'true');
	await expect.poll(calls).toContain('start');

	// a frame of 400×300 pixels for a page of 800×600
	const jpeg = await page.evaluate(() => {
		const canvas = document.createElement('canvas');
		canvas.width = 400;
		canvas.height = 300;
		const context = /** @type {CanvasRenderingContext2D} */ (canvas.getContext('2d'));
		context.fillStyle = '#ccc';
		context.fillRect(0, 0, 400, 300);
		return canvas.toDataURL('image/jpeg').split(',')[1];
	});
	await page.evaluate((data) => {
		/** @type {any} */ (window).agentScreenEmit('frame', { data, width: 800, height: 600 });
	}, jpeg);
	const screen = page.getByAltText('The page the agent checks');
	await expect(screen).toHaveAttribute('src', /^data:image\/jpeg;base64,/);
	await expect(
		page.getByText('/convertigo/projects/Crm/DisplayObjects/dev47297/deals')
	).toBeVisible();

	// a click in the view clicks the page where it is, in the pixels of the page; the keys typed then go to it
	await screen.click();
	await page.keyboard.type('a');
	await page.keyboard.press('Enter');
	// the moves of the pointer aside, rounded to the pixels of the border of the view
	const inputs = async () =>
		(await calls())
			.filter((/** @type {any} */ call) => typeof call === 'object' && call.action !== 'mouseMoved')
			.map((/** @type {any} */ call) =>
				call.type === 'mouse'
					? `${call.action} ${Math.round(call.x / 10) * 10},${Math.round(call.y / 10) * 10} ${call.button} ${call.clickCount}`
					: `${call.action} ${call.key}`
			);
	await expect
		.poll(inputs)
		.toEqual([
			'mousePressed 400,300 left 1',
			'mouseReleased 400,300 left 1',
			'keyDown a',
			'keyUp a',
			'keyDown Enter',
			'keyUp Enter'
		]);

	await page.getByRole('button', { name: 'Open in a window' }).click();
	await expect.poll(calls).toContain('show');

	// the browser of the agents stopped: the view tells it, without its last frame
	await page.evaluate(() =>
		/** @type {any} */ (window).agentScreenEmit('state', { state: 'off', url: '' })
	);
	await expect(page.getByText(/The browser of the agents does not run/)).toBeVisible();
	await expect(page.getByRole('button', { name: 'Open in a window' })).toBeDisabled();
});

test('a view the Studio gets later comes in a kept layout, a view the user closed stays closed', async ({
	page
}) => {
	// the desktop bridge only once the test asks for it: the Studio without the Agent view first
	await page.addInitScript(() => {
		if (localStorage.getItem('test.desktop') !== 'true') return;
		const noop = () => {};
		/** @type {any} */ (window).convertigoStudio = {
			inspect: noop,
			debugApplication: noop,
			agentScreen: {
				start: noop,
				watch: noop,
				stop: noop,
				show: noop,
				input: noop,
				onFrame: () => noop,
				onState: () => noop
			}
		};
	});
	await mockStudioServices(page, { assistant: true, noProjects: true });
	await page.goto('/studio/');
	await page.getByRole('radio', { name: 'Vibe' }).click();
	await expect(page.getByRole('tab', { name: 'Frontend' })).toBeVisible();
	await expect(page.getByRole('tab', { name: 'Agent' })).toHaveCount(0);
	const vibeKeys = () =>
		page.evaluate(() => Object.keys(localStorage).filter((key) => /\.vibe(\.views)?$/.test(key)));
	await expect.poll(vibeKeys).toHaveLength(2);

	// a layout kept before the Studio had the view: it comes in the area of the default layout
	await page.evaluate(() => localStorage.setItem('test.desktop', 'true'));
	await page.reload();
	await page.getByRole('radio', { name: 'Vibe' }).click();
	await expect(page.getByRole('tab', { name: 'Agent' })).toBeVisible();

	// closed by the user, it stays closed
	await page.getByRole('button', { name: 'Close the Agent view' }).click();
	await expect(page.getByRole('tab', { name: 'Agent' })).toHaveCount(0);
	await page.waitForTimeout(500);
	await page.reload();
	await page.getByRole('radio', { name: 'Vibe' }).click();
	await expect(page.getByRole('tab', { name: 'Frontend' })).toBeVisible();
	await expect(page.getByRole('tab', { name: 'Agent' })).toHaveCount(0);

	// a layout kept before the Studio noted its views takes the views marked as added
	await page.evaluate(() =>
		Object.keys(localStorage)
			.filter((key) => key.endsWith('.views'))
			.forEach((key) => localStorage.removeItem(key))
	);
	await page.reload();
	await page.getByRole('radio', { name: 'Vibe' }).click();
	await expect(page.getByRole('tab', { name: 'Agent' })).toBeVisible();
});

test('studio vibe profile opens the Agent route without requiring a selected project', async ({
	page
}) => {
	await mockStudioServices(page, { assistant: true, noProjects: true });
	await page.goto('/studio/');
	await page.getByRole('radio', { name: 'Vibe' }).click();

	const assistant = page.locator('iframe[title="Convertigo Assistant"]');
	await expect(assistant).toHaveAttribute(
		'src',
		/DisplayObjects\/mobile\/path-to-xfirst\/:threadid\?.*serverAgent=1/
	);
	const assistantContext = page
		.frameLocator('iframe[title="Convertigo Assistant"]')
		.getByTestId('assistant-context');
	await expect(assistantContext).toHaveText('No project · studio');
	await expect(assistantContext).toHaveAttribute('data-initial-project', 'No project');
	await expect(assistantContext).toHaveAttribute('data-server-agent', '1');
	await expect(assistantContext).toHaveAttribute('data-query-project', 'No project');
});

test('studio Assistant panel installs the releases of the channel shown, once they are read', async ({
	page
}) => {
	await mockStudioServices(page, { assistant: true, noProjects: true });
	const stackProjects = [
		'lib_ConvertigoMCP',
		'lib_ConvertigoAgentBridge',
		'lib_ConvertigoAssistant'
	];
	const versions = { stable: '1.5.9', preview: '1.6.0-beta.5' };
	/** @type {Record<string, string>} the version of each installed project */
	let installed = {};
	/** @type {string[]} */
	const imports = [];
	/** @type {(() => void)[]} answers the pending requests of the preview releases */
	const pending = [];
	await page.route('**/admin/services/studio.assistant.Stack', async (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		const action = params.get('action');
		/** @type {any} */
		let body;
		if (action === 'manifest') {
			const channel = params.get('channel') === 'preview' ? 'preview' : 'stable';
			if (channel === 'preview') {
				await new Promise((resolve) => pending.push(() => resolve(undefined)));
			}
			const version = versions[channel];
			body = {
				manifest: {
					projects: stackProjects.map((name) => ({
						name,
						version,
						importUrl: `https://example.org/${channel}/${name}.car`
					}))
				}
			};
		} else {
			if (action === 'install') {
				const url = params.get('importUrl') ?? '';
				imports.push(url);
				installed[params.get('name') ?? ''] =
					versions[url.includes('/preview/') ? 'preview' : 'stable'];
			}
			body = {
				state: stackProjects.every((name) => installed[name]) ? 'ready' : 'missing',
				projects: Object.fromEntries(
					stackProjects.map((name) => [
						name,
						{ installed: Boolean(installed[name]), version: installed[name] ?? '' }
					])
				)
			};
		}
		await route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify(body)
		});
	});
	const bar = page.getByRole('region', { name: 'Local Assistant' });
	const channel = bar.getByLabel('Release channel');

	for (const [label, start] of /** @type {[string, Record<string, string>][]} */ ([
		['Install', {}],
		['Update', Object.fromEntries(stackProjects.map((name) => [name, '1.5.0']))]
	])) {
		installed = { ...start };
		imports.length = 0;
		pending.length = 0;
		await page.goto('/studio/');
		await page.evaluate(() => localStorage.clear());
		await page.goto('/studio/');
		await page.getByRole('radio', { name: 'Vibe' }).click();
		const install = bar.getByRole('button', { name: label, exact: true });
		await expect(install).toBeEnabled();

		// the releases of the new channel are not read yet: those of the previous one cannot be installed
		await channel.selectOption('preview');
		await expect.poll(() => pending.length).toBe(1);
		await expect(channel).toHaveValue('preview');
		await expect(install).toBeDisabled();
		await expect(bar).not.toContainText(versions.stable);

		pending.forEach((answer) => answer());
		await expect(install).toBeEnabled();
		await expect(bar).toContainText(versions.preview);
		await install.click();
		await expect(bar).toHaveCount(0);
		expect(imports).toHaveLength(stackProjects.length);
		expect(imports.every((url) => url.includes('/preview/'))).toBe(true);
	}
});

test('studio Assistant panel answers the context requests of its page without making them loop', async ({
	page
}) => {
	await mockStudioServices(page, { assistant: true, noProjects: true });
	// the Assistant asks for its context again at each init, as lib_ConvertigoAssistant does
	await page.route('**/projects/lib_ConvertigoAssistant/DisplayObjects/mobile/**', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'text/html',
			body: `<!doctype html>
			<html><body>
				<main data-testid="assistant-loop">Assistant</main>
				<script>
					const output = document.querySelector('[data-testid="assistant-loop"]');
					const counts = { init: 0, context: 0, requests: 0 };
					const ask = () => {
						counts.requests++;
						output.dataset.counts = JSON.stringify(counts);
						parent.postMessage({ type: 'lib_ConvertigoAssistant.context.request' }, location.origin);
					};
					window.addEventListener('message', (event) => {
						const type = (event.data || {}).type;
						if (type === 'init') {
							counts.init++;
							setTimeout(ask, 0);
						} else if (type === 'lib_ConvertigoAssistant.context') {
							counts.context++;
						}
						output.dataset.counts = JSON.stringify(counts);
					});
					ask();
				</script>
			</body></html>`
		})
	);
	await page.goto('/studio/');
	await page.getByRole('radio', { name: 'Vibe' }).click();

	const assistant = page
		.frameLocator('iframe[title="Convertigo Assistant"]')
		.getByTestId('assistant-loop');
	await expect(assistant).toHaveAttribute('data-counts', /"context":[1-9]/);
	await page.waitForTimeout(1500);
	const counts = JSON.parse((await assistant.getAttribute('data-counts')) ?? '{}');
	// the init of the load, and once more for a page that may have missed it, then the context alone
	expect(counts.init).toBeLessThanOrEqual(2);
	expect(counts.requests).toBeLessThanOrEqual(3);
});

test('studio vibe profile opens the hosted Assistant until the local agent stack is activated', async ({
	page
}) => {
	const assistantStack = { state: 'missing', projects: {}, installs: [] };
	await mockStudioServices(page, { assistant: true, noProjects: true, assistantStack });
	// the Assistant hosted on assistant.convertigo.com asks to activate the local agent, as its onboarding does
	await page.route('https://assistant.convertigo.com/**', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'text/html',
			body: `<!doctype html>
			<html><body>
				<main data-testid="hosted-assistant">Hosted Assistant</main>
				<script>
					const output = document.querySelector('[data-testid="hosted-assistant"]');
					let asked = false;
					window.addEventListener('message', (event) => {
						const message = event.data || {};
						if (message.type === 'lib_ConvertigoAssistant.context') {
							const context = message.payload || {};
							output.dataset.runtime = context.assistantRuntime || '';
							output.dataset.canActivate = String(context.canActivateLocalAgent);
							if (context.canActivateLocalAgent && !asked) {
								asked = true;
								const repo = (name) => name + '=https://github.com/convertigo/' + name + '.git';
								parent.postMessage({
									type: 'lib_ConvertigoAssistant.activateLocalAgent',
									payload: { projects: ['lib_ConvertigoAssistant', 'lib_ConvertigoMCP', 'lib_ConvertigoAgentBridge', 'other']
										.map((name) => ({ name, importUrl: repo(name) })) }
								}, '*');
							}
						}
						if (message.type === 'lib_ConvertigoAssistant.activateLocalAgent.status') {
							output.dataset.status = (message.payload || {}).status || '';
						}
					});
				</script>
			</body></html>`
		})
	);
	await page.goto('/studio/');
	await page.getByRole('radio', { name: 'Vibe' }).click();

	const assistant = page.locator('iframe[title="Convertigo Assistant"]');
	await expect(assistant).toHaveAttribute(
		'src',
		/^https:\/\/assistant\.convertigo\.com\/\?dark-theme=/
	);
	// the stack imported, the local Assistant replaces the hosted one
	await expect(assistant).toHaveAttribute(
		'src',
		/DisplayObjects\/mobile\/path-to-xfirst\/:threadid\?.*serverAgent=1/
	);
	expect(assistantStack.installs).toEqual([
		'lib_ConvertigoAssistant',
		'lib_ConvertigoMCP',
		'lib_ConvertigoAgentBridge'
	]);
});

test('studio vibe profile installs the local Assistant from the built releases of its manifest', async ({
	page
}) => {
	const release = (/** @type {string} */ name, /** @type {string} */ version) => ({
		name,
		version,
		importUrl: `${name}=https://github.com/convertigo/${name}/releases/download/v${version}/${name}.car`
	});
	const assistantStack = {
		state: 'missing',
		projects: {},
		installs: [],
		manifest: [
			release('lib_ConvertigoMCP', '0.3.0-beta.1'),
			release('lib_ConvertigoAgentBridge', '0.5.0-beta.3'),
			release('lib_ConvertigoAssistant', '1.6.0-beta.5')
		]
	};
	await mockStudioServices(page, { assistant: true, noProjects: true, assistantStack });
	await page.route('https://assistant.convertigo.com/**', (route) =>
		route.fulfill({ status: 200, contentType: 'text/html', body: '<main>Hosted Assistant</main>' })
	);
	await page.goto('/studio/');
	await page.getByRole('radio', { name: 'Vibe' }).click();

	const bar = page.getByRole('region', { name: 'Local Assistant' });
	await expect(bar.getByRole('status')).toHaveText(/not installed: stable release 1\.6\.0-beta\.5/);
	await bar.getByRole('button', { name: 'Install' }).click();
	const assistant = page.locator('iframe[title="Convertigo Assistant"]');
	await expect(assistant).toHaveAttribute(
		'src',
		/DisplayObjects\/mobile\/path-to-xfirst\/:threadid\?.*serverAgent=1/
	);
	await expect(bar).toBeHidden();
	expect(assistantStack.installs).toEqual([
		'lib_ConvertigoMCP',
		'lib_ConvertigoAgentBridge',
		'lib_ConvertigoAssistant'
	]);
});

test('a desktop Studio without its PSC asks for it at start, as the Eclipse Studio', async ({
	page
}) => {
	const registration = { desktop: true, registered: false, saves: [] };
	await mockStudioServices(page, { noProjects: true, registration });
	await page.route('https://c8ocloud.convertigo.net/**', (route) =>
		route.fulfill({ status: 200, contentType: 'text/html', body: '<main>Sign up</main>' })
	);
	await page.goto('/studio/');

	const dialog = page.getByRole('dialog', { name: 'Personal Studio Configuration' });
	await expect(dialog).toBeVisible();
	await expect(dialog.locator('iframe[title="Convertigo registration"]')).toHaveAttribute(
		'src',
		/^https:\/\/c8ocloud\.convertigo\.net\/convertigo\/projects\/convertigo_signup\/DisplayObjects\/mobile\/login\/true\/(true|false)$/
	);
	await dialog.getByText('I want to paste my PSC').click();
	const field = dialog.getByRole('textbox', { name: 'PSC' });
	await field.fill('altered');
	await dialog.getByRole('button', { name: 'Validate' }).click();
	await expect(dialog.getByRole('status')).toHaveText('Invalid PSC (unable to decipher)!');
	await field.fill('valid-psc');
	await dialog.getByRole('button', { name: 'Validate' }).click();
	await expect(dialog).toContainText('The Studio is registered for owner@example.com.');
	await dialog.getByRole('button', { name: 'Close' }).click();
	await expect(dialog).toBeHidden();
	expect(registration.saves).toEqual(['altered', 'valid-psc']);
});

test('the registration page of Convertigo Cloud gives the PSC back to the Studio', async ({
	page
}) => {
	const registration = { desktop: true, registered: false, saves: [] };
	await mockStudioServices(page, { noProjects: true, registration });
	// as the page does through window.studio.setPSC, which the Electron Studio turns into this message
	await page.route('https://c8ocloud.convertigo.net/**', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'text/html',
			body: `<main>Sign up</main><script>
				parent.postMessage({ type: 'convertigo.studio.psc', psc: 'valid-psc' }, '*');
			</script>`
		})
	);
	await page.goto('/studio/');

	const dialog = page.getByRole('dialog', { name: 'Personal Studio Configuration' });
	await expect(dialog).toContainText('The Studio is registered for owner@example.com.');
	expect(registration.saves).toEqual(['valid-psc']);
});

test('a Studio that is not desktop, or already registered, does not ask for its PSC', async ({
	page
}) => {
	const registration = { desktop: false, registered: false, saves: [] };
	await mockStudioServices(page, { registration });
	await page.goto('/studio/');
	await expect(page.getByRole('tree', { name: 'Projects' })).toBeVisible();
	await expect(page.getByRole('dialog', { name: 'Personal Studio Configuration' })).toHaveCount(0);

	registration.desktop = true;
	registration.registered = true;
	await page.reload();
	await expect(page.getByRole('tree', { name: 'Projects' })).toBeVisible();
	await expect(page.getByRole('dialog', { name: 'Personal Studio Configuration' })).toHaveCount(0);
});

test('studio vibe profile opens the local agent of a desktop Studio and asks for its PSC', async ({
	page
}) => {
	const installed = { installed: true, version: '1.6.0' };
	const assistantStack = {
		state: 'ready',
		desktop: true,
		studioVersion: '8.5.0_beta',
		installs: [],
		projects: {
			lib_ConvertigoAssistant: installed,
			lib_ConvertigoMCP: installed,
			lib_ConvertigoAgentBridge: installed
		}
	};
	const registration = { desktop: true, registered: false, saves: [] };
	await mockStudioServices(page, {
		assistant: true,
		noProjects: true,
		assistantStack,
		registration
	});
	await page.route('https://c8ocloud.convertigo.net/**', (route) =>
		route.fulfill({ status: 200, contentType: 'text/html', body: '<main>Sign up</main>' })
	);
	await page.goto('/studio/');
	const dialog = page.getByRole('dialog', { name: 'Personal Studio Configuration' });
	await dialog.getByRole('button', { name: 'Later' }).click();
	await expect(dialog).toBeHidden();
	await page.getByRole('radio', { name: 'Vibe' }).click();

	const assistant = page.locator('iframe[title="Convertigo Assistant"]');
	await expect(assistant).toHaveAttribute(
		'src',
		/DisplayObjects\/mobile\/path-to-xfirst\/:threadid\?/
	);
	await expect(assistant).not.toHaveAttribute('src', /serverAgent=/);
	// what the Assistant checks at its start before it offers its agent
	await expect(assistant).toHaveAttribute(
		'src',
		/assistantRuntime=local&studioVersion=8\.5\.0_beta&localAgentStackAvailable=true/
	);
	const bar = page.getByRole('region', { name: 'Studio registration' });
	await bar.getByRole('button', { name: 'Register…' }).click();
	await expect(dialog).toBeVisible();
});

test('studio vibe profile remains usable on touch with the optional tree hidden', async ({
	page
}) => {
	await page.setViewportSize({ width: 390, height: 844 });
	await mockStudioServices(page, { assistant: true });
	await page.goto('/studio/');
	await selectTreeNode(page, projectName);
	await page.getByRole('radio', { name: 'Vibe' }).click();

	await page.getByRole('button', { name: 'Hide projects' }).click();
	await expect(page.getByRole('tree', { name: 'Projects' })).toBeHidden();
	const assistant = page.locator('iframe[title="Convertigo Assistant"]');
	const frontend = page.locator('iframe[title="StudioProject frontend"]');
	await expect(assistant).toBeVisible();
	await expect(frontend).toBeVisible();
	await expect
		.poll(async () => {
			const assistantBox = await assistant.boundingBox();
			const frontendBox = await frontend.boundingBox();
			return Boolean(assistantBox && frontendBox && assistantBox.y < frontendBox.y);
		})
		.toBe(true);
});

test('studio exposes Flow actions through a touch menu and switches the iframe to dev mode', async ({
	page
}) => {
	const state = createStudioState();
	const contextActions = [];
	await page.setViewportSize({ width: 390, height: 844 });
	await mockStudioServices(page, { state, contextActions });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('radio', { name: /Frontend|Tree, preview/ }).click();

	const actions = page.getByRole('button', { name: 'Actions for Svelte frontend' });
	await expect(actions).toBeVisible();
	await actions.click();
	await expect(page.getByRole('menuitem', { name: /Start dev mode/ })).toBeEnabled();
	await expect(page.getByRole('menuitem', { name: /Stop dev mode/ })).toBeDisabled();
	await expect(page.getByRole('menuitem', { name: /Build prod/ })).toBeEnabled();

	await page.getByRole('menuitem', { name: /Start dev mode/ }).click();
	await expect.poll(() => contextActions).toEqual(['frontbuilder.svelte.dev.start']);
	const devIframe = page.locator('iframe[title="StudioProject frontend"]');
	await expect(devIframe).toHaveAttribute('src', /\/convertigo\/gw\/studio-test-ticket\/$/);
	await expect
		.poll(async () => new URL((await devIframe.getAttribute('src')) ?? '', page.url()).origin)
		.toBe(new URL(page.url()).origin);
	await expect(page.getByText('Dev', { exact: true })).toBeVisible();
	await expect(
		page.frameLocator('iframe[title="StudioProject frontend"]').getByText('Dev preview')
	).toBeVisible();

	await actions.click();
	await expect(page.getByRole('menuitem', { name: /Start dev mode/ })).toBeDisabled();
	await expect(page.getByRole('menuitem', { name: /Stop dev mode/ })).toBeEnabled();
	await page.getByRole('menuitem', { name: /Stop dev mode/ }).click();
	await expect
		.poll(() => contextActions)
		.toEqual(['frontbuilder.svelte.dev.start', 'frontbuilder.svelte.dev.stop']);
	await expect(page.locator('iframe[title="StudioProject frontend"]')).toHaveAttribute(
		'src',
		/DisplayObjects\/mobile\/index\.html/
	);
	await expect(page.getByText('Prod', { exact: true })).toBeVisible();
	await expect(
		page.frameLocator('iframe[title="StudioProject frontend"]').getByText('Prod preview')
	).toBeVisible();
	await actions.click();
	await expect(page.getByRole('menuitem', { name: /Start dev mode/ })).toBeEnabled();
	await expect(page.getByRole('menuitem', { name: /Stop dev mode/ })).toBeDisabled();
});

test('the start of the application asked from the backend shows its preview, and the menu tells the server stopped elsewhere', async ({
	page
}) => {
	const state = createStudioState();
	await mockStudioServices(page, { state });
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await expect(page.getByRole('radio', { name: 'Backend' })).toBeChecked();
	const actions = page.getByRole('button', { name: 'Actions for Svelte frontend' });
	await actions.click();
	await page.getByRole('menuitem', { name: /Start dev mode/ }).click();
	await expect(page.getByRole('radio', { name: 'Frontend' })).toBeChecked();
	await expect(
		page.frameLocator('iframe[title="StudioProject frontend"]').getByText('Dev preview')
	).toBeVisible();
	state.contextMenuDevRunning = false;
	await actions.click();
	await expect(page.getByRole('menuitem', { name: /Start dev mode/ })).toBeEnabled();
	await expect(page.getByRole('menuitem', { name: /Stop dev mode/ })).toBeDisabled();
});

test('studio keeps Dev preview when another project stops its server', async ({ page }) => {
	const otherProject = 'OtherProject';
	const otherEngine = `${otherProject}.Engine`;
	const otherBuilder = `${otherEngine}.frontends.svelte`;
	const otherState = createStudioState({ contextMenuDevRunning: true });
	await mockStudioServices(page, {
		state: createStudioState({ closedProjects: [] }),
		projects: [projectName, otherProject]
	});
	await page.route('**/admin/services/studio.treeview.Get', async (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		const id = params.get('id');
		if (id === otherProject) {
			return route.fulfill({
				json: { children: [treeNode(otherEngine, 'Engine', 'FlowEngine', { children: true })] }
			});
		}
		if (id === otherEngine) {
			return route.fulfill({
				json: { children: [treeNode(otherBuilder, 'Other frontend', 'FlowVirtualObject')] }
			});
		}
		return route.fallback();
	});
	await page.route('**/admin/services/studio.treeview.ContextMenu', async (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		if (params.get('id') !== otherBuilder) return route.fallback();
		const menu = contextMenuResponse(new URLSearchParams({ id: frontendBuilderId }), otherState);
		await route.fulfill({ json: { ...menu, id: otherBuilder } });
	});
	await page.route('**/admin/services/studio.treeview.ContextAction', async (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		if (params.get('id') !== otherBuilder) return route.fallback();
		otherState.contextMenuDevRunning = false;
		await route.fulfill({ json: contextActionResponse(params, otherState) });
	});
	await page.goto('/studio/');
	await selectTreeNode(page, projectName);
	await page.getByRole('radio', { name: 'Frontend' }).click();
	await page.getByRole('radio', { name: 'Dev', exact: true }).click();
	const preview = page.locator('iframe[title="StudioProject frontend"]');
	const devUrl = /\/convertigo\/gw\/studio-test-ticket\/$/;
	await expect(preview).toHaveAttribute('src', devUrl);

	await expandTreeNode(page, otherProject);
	await expandTreeNode(page, otherEngine);
	await openTreeMenu(page, otherBuilder);
	await page.getByRole('menuitem', { name: /Stop dev mode/ }).click();
	await openTreeMenu(page, otherBuilder);
	await expect(page.getByRole('menuitem', { name: /Stop dev mode/ })).toBeDisabled();
	await expect(preview).toHaveAttribute('src', devUrl);
});

test('studio switches Prod and Dev directly from the frontend viewer toolbar', async ({ page }) => {
	const state = createStudioState();
	const contextActions = [];
	await mockStudioServices(page, { state, contextActions });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('radio', { name: /Frontend|Tree, preview/ }).click();

	await page.getByRole('radio', { name: 'Dev', exact: true }).click();
	await expect.poll(() => contextActions).toEqual(['frontbuilder.svelte.dev.start']);
	await expect(page.locator('iframe[title="StudioProject frontend"]')).toHaveAttribute(
		'src',
		/\/convertigo\/gw\/studio-test-ticket\/$/
	);

	await page.getByRole('radio', { name: 'Prod', exact: true }).click();
	await expect(page.locator('iframe[title="StudioProject frontend"]')).toHaveAttribute(
		'src',
		/DisplayObjects\/mobile\/index\.html/
	);
	await expect.poll(() => contextActions).toEqual(['frontbuilder.svelte.dev.start']);
});

test('an application that focuses a field by itself does not take the keyboard from the tree', async ({
	page
}) => {
	await mockStudioServices(page, { state: createStudioState() });
	await page.route('**/convertigo/gw/studio-test-ticket/**', (route) =>
		route.fulfill({
			contentType: 'text/html',
			body: `<!doctype html><html><body><input aria-label="Login">
				<script>
					const login = document.querySelector('input');
					let losses = 0;
					addEventListener('message', ({ data }) => {
						if (data === 'insist') login.onblur = () => {
							login.title = String(++losses);
							setTimeout(() => login.focus());
						};
						login.focus();
					});
				</script></body></html>`
		})
	);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('radio', { name: /Frontend|Tree, preview/ }).click();
	await page.getByRole('radio', { name: 'Dev', exact: true }).click();
	const title = 'iframe[title="StudioProject frontend"]';
	const login = page.frameLocator(title).getByLabel('Login');
	await expect(login).toBeVisible();
	const focused = () =>
		page.evaluate(() => /** @type {HTMLElement} */ (document.activeElement).className);

	await selectTreeNode(page, frontendBuilderId);
	const before = await focused();
	expect(before).toContain('studio-tree-node');
	const takeFocus = async (how = 'focus') => {
		await page.locator(title).evaluate((/** @type {HTMLIFrameElement} */ frame, message) => {
			frame.contentWindow?.postMessage(message, '*');
		}, how);
		await page.waitForTimeout(300);
	};
	await page.evaluate(() => {
		addEventListener('keydown', ({ key }) => (document.title = `typed ${key}`), true);
	});
	await takeFocus();
	expect(await focused()).toBe(before);
	// the key goes where the focus is shown
	await page.keyboard.type('z');
	await expect(login).toHaveValue('');
	expect(await page.title()).toBe('typed z');

	// what had the focus may be hidden at the same time
	await page.locator(title).evaluate((/** @type {HTMLIFrameElement} */ frame) => {
		const left = /** @type {HTMLElement} */ (document.activeElement);
		left.style.display = 'none';
		frame.contentWindow?.postMessage('focus', '*');
		setTimeout(() => (left.style.display = ''), 200);
	});
	await page.waitForTimeout(300);
	await page.keyboard.type('y');
	await expect(login).toHaveValue('');
	await selectTreeNode(page, frontendBuilderId);

	// a field the user left by a click beside it does not get the focus back
	await page.mouse.click(700, 20);
	expect(await focused()).not.toBe(before);
	const beside = await focused();
	await takeFocus();
	expect(await focused()).toBe(beside);

	// the user goes to it with the pointer
	await login.click();
	await page.keyboard.type('ada');
	await expect(login).toHaveValue('ada');

	// an application that takes the focus again each time it loses it ends up with it
	await page.waitForTimeout(1000);
	await selectTreeNode(page, frontendBuilderId);
	await takeFocus('insist');
	const losses = await login.getAttribute('title');
	expect(Number(losses)).toBeLessThan(10);
	await page.waitForTimeout(300);
	await expect(login).toHaveAttribute('title', String(losses));
});

test('the menu of an object shows its actions down to the last one when the window has the room', async ({
	page
}) => {
	await page.setViewportSize({ width: 1400, height: 800 });
	await mockStudioServices(page, { state: createStudioState() });
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await openTreeMenu(page, frontendBuilderId);
	await expect(page.getByRole('menuitem', { name: /Build prod/ })).toBeVisible();
	const hidden = () =>
		page
			.locator('.studio-tree-action-menu__content')
			.last()
			.evaluate((menu) => {
				const { top, bottom } = menu.getBoundingClientRect();
				return Math.max(menu.scrollHeight - menu.clientHeight, -top, bottom - innerHeight);
			});
	await expect.poll(hidden).toBeLessThanOrEqual(2);
});

test('studio restores an already running Dev viewer when returning to the frontend', async ({
	page
}) => {
	const state = createStudioState();
	state.devRunning = true;
	state.contextMenuDevRunning = true;
	const contextActions = [];
	await mockStudioServices(page, { state, contextActions });
	await page.goto('/studio/');

	await selectTreeNode(page, projectName);
	await page.getByRole('radio', { name: 'Vibe' }).click();

	await expect.poll(() => contextActions).toEqual(['frontbuilder.svelte.dev.open']);
	await expect(page.locator('iframe[title="StudioProject frontend"]')).toHaveAttribute(
		'src',
		/\/convertigo\/gw\/studio-test-ticket\/$/
	);
	await expect(page.getByRole('radio', { name: 'Dev', exact: true })).toBeChecked();
});

test('studio hosts the Flow binding web component and applies its value on touch', async ({
	page
}) => {
	const propertyUpdates = [];
	const flowPickerRequests = [];
	await page.addInitScript(() => localStorage.setItem('theme', 'dark'));
	await page.setViewportSize({ width: 390, height: 844 });
	await mockStudioServices(page, { propertyUpdates, flowPickerRequests, flowPicker: true });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	await page.getByRole('button', { name: 'Choose a source or compose Text' }).click();
	await expect(page.getByRole('tab', { name: 'Picker', exact: true })).toHaveCount(0);

	const picker = page.frameLocator('iframe[title="Flow picker for Text"]');
	await expect(picker.locator('flow-binding-editor')).toBeVisible();
	await expect(picker.locator('html')).toHaveAttribute('data-flow-theme', 'dark');
	const pickerFrame = page.locator('iframe[title="Flow picker for Text"]');
	const sourceDocument = await pickerFrame.getAttribute('srcdoc');
	const shownColor = (/** @type {string} */ name) =>
		picker.locator('html').evaluate((root, name) => {
			const probe = document.createElement('span');
			probe.style.color = `var(--flow-editor-${name})`;
			root.append(probe);
			const color = getComputedStyle(probe).color;
			probe.remove();
			return color;
		}, name);
	await expect.poll(() => shownColor('text-strong')).toBe('rgb(255, 255, 255)');
	await page.getByLabel('Toggle light mode').click();
	await expect(picker.locator('html')).toHaveAttribute('data-flow-theme', 'light');
	await expect.poll(() => shownColor('text-strong')).toBe('rgb(31, 31, 31)');
	expect(await pickerFrame.getAttribute('srcdoc')).toBe(sourceDocument);
	// the page of the picker, which reads no style of the Studio, is given its colors and its font
	expect(await shownColor('primary-bg')).toBe('rgb(24, 207, 255)');
	await expect
		.poll(() => picker.locator('html').evaluate(() => [...document.fonts].map((f) => f.family)))
		.toContain('IBM Plex Sans Variable');
	await picker.getByRole('button', { name: 'Source' }).click();
	await picker.getByRole('combobox', { name: 'Source' }).selectOption('local.points');
	// the value of the picker is a change of the Properties, which their Apply sets without saving
	await picker.getByRole('button', { name: 'Apply' }).click();
	expect(await pickerFrame.getAttribute('srcdoc')).toBe(sourceDocument);
	await expect(picker.locator('html')).toHaveAttribute('data-flow-theme', 'light');
	expect(propertyUpdates).toHaveLength(0);
	await page.getByRole('button', { name: 'Apply', exact: true }).click();

	await expect.poll(() => propertyUpdates.length).toBe(1);
	expect(flowPickerRequests).toHaveLength(1);
	await expect(page.getByText('Loading Flow picker', { exact: true })).toHaveCount(0);
	const update = propertyUpdates[0];
	expect(update.get('id')).toBe(frontendBuilderId);
	expect(update.get('save')).toBe('false');
	const props = JSON.parse(update.get('props') ?? '[]');
	expect(props).toEqual([
		expect.objectContaining({
			name: 'text',
			originalValue: JSON.stringify({
				mode: 'literal',
				value: 'Fresh Flow chart benchmark'
			}),
			value: JSON.stringify({
				mode: 'source',
				source: { category: 'local', name: 'points' },
				path: [{ kind: 'property', name: 'value' }]
			})
		})
	]);
	// the change applied closes the picker of the property
	await expect(page.locator('iframe[title="Flow picker for Text"]')).toHaveCount(0);
	expect(flowPickerRequests).toHaveLength(1);
});

test('studio edits a literal Flow binding directly without loading the picker', async ({
	page
}) => {
	const propertyUpdates = [];
	const flowPickerRequests = [];
	await mockStudioServices(page, { propertyUpdates, flowPickerRequests, flowPicker: true });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	const textProperty = page.locator('.studio-properties__field').filter({ hasText: 'TEXT' });
	await textProperty.getByRole('textbox').fill('Edited directly');
	await page.getByRole('button', { name: 'Apply', exact: true }).click();

	await expect.poll(() => propertyUpdates.length).toBe(1);
	expect(flowPickerRequests).toHaveLength(0);
	const props = JSON.parse(propertyUpdates[0].get('props') ?? '[]');
	expect(JSON.parse(props[0]?.value ?? '{}')).toEqual({
		mode: 'literal',
		value: 'Edited directly'
	});

	// a reference typed as in a source is one, not a text; its field stays while it is typed
	await textProperty.getByRole('textbox').fill('');
	await textProperty.getByRole('textbox').pressSequentially('@page.reason');
	await expect(textProperty.getByRole('textbox')).toHaveValue('@page.reason');
	await page.getByRole('button', { name: 'Apply', exact: true }).click();
	await expect.poll(() => propertyUpdates.length).toBe(2);
	expect(JSON.parse(propertyUpdates[1].get('props') ?? '[]')[0]?.value).toBe('@page.reason');
});

test('studio offers an editor beside a property only when it does more than its field', async ({
	page
}) => {
	const flowPickerRequests = [];
	await mockStudioServices(page, { flowPickerRequests, flowPicker: true });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	const field = (/** @type {string} */ name) =>
		page.locator('.studio-properties__field').filter({ hasText: name });
	// a boolean and a comment are edited in their field
	await expect(field('Is active').getByRole('checkbox')).toBeChecked();
	await expect(field('Is active').getByRole('button', { name: /options/ })).toHaveCount(0);
	await expect(field('Comment').getByRole('textbox')).toBeVisible();
	await expect(field('Comment').getByRole('button', { name: /options/ })).toHaveCount(0);
	// a boolean that takes an expression keeps the editor that composes it
	await expect(field('Loading').getByRole('checkbox')).not.toBeChecked();
	await expect(
		field('Loading').getByRole('button', { name: 'Open Loading options' })
	).toBeVisible();
	await expect(page.getByRole('button', { name: 'Choose a source or compose Text' })).toBeVisible();
	expect(flowPickerRequests).toHaveLength(0);
});

test('a row longer than the tree is selected without hiding the start of the others', async ({
	page
}) => {
	await mockStudioServices(page);
	await page.goto('/studio/');
	await page.addStyleTag({ content: '.studio-tree-node__label { min-width: 40rem !important }' });
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	const scrolled = () =>
		page
			.locator('.studio-tree-node__row')
			.first()
			.evaluate((row) => {
				let left = 0;
				for (let e = row.parentElement; e; e = e.parentElement) left += e.scrollLeft;
				return left;
			});
	const row = page.locator(`button.studio-tree-node__content[data-node-id="${frontendBuilderId}"]`);
	const box = /** @type {{ x: number, y: number }} */ (await row.boundingBox());
	await page.mouse.click(box.x + 40, box.y + 5);
	await expect(page).toHaveURL(new RegExp(frontendBuilderId.split(':').at(-1) ?? ''));
	expect(await scrolled()).toBe(0);
	await page.keyboard.press('ArrowUp');
	await expect(row.locator('xpath=ancestor::*[@role="treeitem"][1]')).toHaveAttribute(
		'aria-selected',
		'false'
	);
	expect(await scrolled()).toBe(0);
});

test('a step shows its block in the palette from its menu', async ({ page }) => {
	await mockStudioServices(page);
	await page.route('**/admin/services/studio.treeview.ContextMenu', (route) =>
		route.fulfill({
			json: {
				items: [
					{
						id: 'studio.palette.reveal',
						label: 'Reveal in palette',
						group: 'Backend',
						clientAction: 'palette.reveal',
						enabled: true
					}
				]
			}
		})
	);
	await page.route('**/admin/services/studio.properties.Get', (route) =>
		route.fulfill({
			json: {
				id: initStepId,
				properties: {
					P_JavaClass: {
						name: 'P_JavaClass',
						displayName: 'Java class',
						category: 'Information',
						value: 'com.twinsoft.convertigo.beans.steps.JsonFieldStep'
					}
				}
			}
		})
	);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await expandTreeNode(page, sequenceId);
	await expandTreeNode(page, `${sequenceId}:st`);
	await openTreeMenu(page, initStepId);
	await page.getByRole('menuitem', { name: /^Reveal in palette/ }).click();
	await expect(page.locator('[data-palette-item-key]:focus')).toContainText('JSON field');
});

test('the name shown for a button leaves the button it covers to the mouse', async ({ page }) => {
	await mockStudioServices(page, { flowPicker: true });
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	await page.getByRole('button', { name: 'Open Loading options' }).hover();
	const name = page.locator('[data-scope="tooltip"][data-part="content"][data-state="open"]');
	await expect(name).toHaveText('Open Loading options');
	const box = /** @type {{ x: number, y: number, width: number, height: number }} */ (
		await name.boundingBox()
	);
	expect(
		await page.evaluate(
			({ x, y }) => Boolean(document.elementFromPoint(x, y)?.closest('[data-scope="tooltip"]')),
			{ x: box.x + box.width / 2, y: box.y + box.height / 2 }
		)
	).toBe(false);
});

test('a property that proposes values lists them all, a boolean of a step is chosen', async ({
	page
}) => {
	const propertyUpdates = [];
	await mockStudioServices(page, { propertyUpdates });
	await page.route('**/admin/services/studio.properties.Get', (route) =>
		route.fulfill({
			json: {
				id: initStepId,
				properties: {
					Entity: {
						name: 'entity',
						displayName: 'Entity',
						category: 'Base properties',
						class: 'java.lang.String',
						flowKind: 'template',
						flowType: 'string',
						freeText: true,
						value: 'Order',
						values: ['', 'Customer', 'Order']
					},
					Checked: {
						name: 'checked',
						displayName: 'Checked',
						category: 'Base properties',
						class: 'java.lang.String',
						flowKind: 'expression',
						flowType: 'boolean',
						value: 'true'
					}
				}
			}
		})
	);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await expandTreeNode(page, sequenceId);
	await expandTreeNode(page, `${sequenceId}:st`);
	await selectTreeNode(page, initStepId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();

	const proposed = page.getByRole('combobox', { name: 'Values proposed for Entity' });
	await expect(proposed.locator('option')).toHaveText(['', 'Customer', 'Order']);
	await expect(proposed).toHaveValue('Order');
	// its text is typed as well, under the mouse as from the keyboard
	const text = page.locator('input[list]');
	await text.click();
	await expect(text).toBeFocused();
	// a choice is applied at once, as in the other lists of the properties
	await proposed.selectOption('Customer');
	await expect.poll(() => propertyUpdates.length).toBe(1);
	await page.getByRole('radiogroup').getByText('false', { exact: true }).click();
	await expect.poll(() => propertyUpdates.length).toBe(2);
	const applied = propertyUpdates.map((update) => JSON.parse(update.get('props') ?? '[]'));
	expect(applied).toEqual([
		[expect.objectContaining({ name: 'entity', value: 'Customer' })],
		[expect.objectContaining({ name: 'checked', value: 'false' })]
	]);
});

test('the code of a step the engine refuses stays in its field with the reason', async ({
	page
}) => {
	await mockStudioServices(page);
	await page.route('**/admin/services/studio.properties.Get', (route) =>
		route.fulfill({
			json: {
				id: new URLSearchParams(route.request().postData() ?? '').get('id'),
				properties: {
					'Record key': {
						name: 'key',
						displayName: 'Record key',
						category: 'Base properties',
						class: 'java.lang.String',
						flowKind: 'expression',
						flowType: 'object',
						value: '{ id: input.id }'
					}
				}
			}
		})
	);
	const reason = 'The code is not valid: Unexpected token';
	await page.route('**/admin/services/studio.properties.Set', (route) =>
		route.fulfill({
			contentType: 'application/xml',
			body: `<?xml version="1.0" encoding="UTF-8"?><error><message>Flow virtual mutation failed: ${reason}</message><exception>com.twinsoft.convertigo.engine.EngineException</exception><stacktrace><![CDATA[at x]]></stacktrace></error>`
		})
	);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await expandTreeNode(page, sequenceId);
	await expandTreeNode(page, `${sequenceId}:st`);
	await selectTreeNode(page, initStepId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	const field = page.locator('.studio-properties input[type="text"]');
	await expect(field).toHaveValue('{ id: input.id }');
	await field.fill('{ id: input.id }x');
	await field.press('Tab');
	const told = page.locator('.studio-properties').getByRole('alert');
	await expect(told).toHaveText(reason);
	await expect(field).toHaveValue('{ id: input.id }x');
	await expect(page.getByRole('dialog')).toHaveCount(0);
	// left with its object, the text is told once more
	await selectTreeNode(page, sequenceId);
	await expect(page.locator('[data-scope="toast"]').getByText('{ id: input.id }x')).toBeVisible();
});

test('the foot of the properties tells the help of the property being edited', async ({ page }) => {
	await mockStudioServices(page);
	await page.route('**/admin/services/studio.properties.Get', (route) =>
		route.fulfill({
			json: {
				id: new URLSearchParams(route.request().postData() ?? '').get('id'),
				properties: {
					condition: {
						name: 'condition',
						displayName: 'Condition',
						category: 'Base properties',
						class: 'java.lang.String',
						flowKind: 'expression',
						flowType: 'boolean',
						shortDescription: 'Expression deciding which branch runs: a | b.',
						freeText: true,
						values: ['true', 'false'],
						value: 'true'
					},
					comment: {
						name: 'comment',
						displayName: 'Comment',
						category: 'Base properties',
						class: 'java.lang.String',
						shortDescription: 'A note.|<p>Shown beside its name.</p>',
						value: ''
					}
				}
			}
		})
	);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await selectTreeNode(page, flowEngineId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	const help = page.getByRole('note', { name: 'Help of the property' });
	// a condition takes a typed expression, true and false are only proposed
	const condition = page.getByRole('combobox', { name: 'Condition', exact: true });
	await expect(condition).toHaveValue('true');
	await expect(help).toHaveCount(0);
	// nothing moves between the press and the release: the click reaches what is under the pointer
	const box = /** @type {{ x: number, y: number, width: number, height: number }} */ (
		await condition.boundingBox()
	);
	await page.mouse.move(box.x + box.width / 3, box.y + box.height / 2);
	await page.mouse.down();
	await expect(condition).toBeFocused();
	await expect(help).toHaveCount(0);
	await page.mouse.up();
	await expect(help).toHaveText(/Condition\s*Expression deciding which branch runs: a \| b\./);
	await page.locator('[data-property="comment"] input').focus();
	await expect(help).toHaveText(/Comment\s*A note\.\s*Shown beside its name\./);
	// another object starts without the help of the last one
	await selectTreeNode(page, projectName);
	await expect(help).toHaveCount(0);
});

test('the Studio opens again on the project its address tells', async ({ page }) => {
	await mockStudioServices(page);
	await page.goto('/studio/');
	await page.waitForURL(`**/studio/${projectName}/`);
	const answer = await page.reload();
	expect(answer?.status()).toBe(200);
	await expect(page.getByRole('tab', { name: 'Projects', exact: true })).toBeVisible();
	await expect(page).toHaveURL(new RegExp(`/studio/${projectName}/$`));
});

test('the side panels keep their width when the Studio is opened again', async ({ page }) => {
	await mockStudioServices(page);
	await page.goto('/studio/');
	const width = async () => {
		await expect(page.getByRole('tab', { name: 'Projects', exact: true })).toBeVisible();
		return page
			.locator('.dv-groupview')
			.evaluateAll((groups) =>
				groups.map((group) => Math.round(group.getBoundingClientRect().width))
			);
	};
	const before = await width();
	for (let index = 0; index < 4; index++) {
		await page.reload();
		await width();
	}
	expect(before.length).toBeGreaterThan(2);
	expect(await width()).toEqual(before);
});

test('a list of the properties is told by the names of its items, and a long text takes the whole width', async ({
	page
}) => {
	await mockStudioServices(page);
	const list = (/** @type {string} */ name, /** @type {string} */ value) => ({
		name,
		displayName: name,
		category: 'Base properties',
		kind: 'dbo',
		editorClass: 'flow-array-editor',
		isMultiline: true,
		value
	});
	await page.route('**/admin/services/studio.properties.Get', (route) =>
		route.fulfill({
			json: {
				id: sequenceId,
				properties: {
					columns: list(
						'columns',
						'[\n  { path: "label", label: "Order, open" },\n  { path: "dueDate", format: "dd/MM/yyyy" },\n]'
					),
					actions: list('actions', ''),
					rows: list('rows', 'local.page.rows'),
					where: {
						name: 'where',
						displayName: 'where',
						category: 'Base properties',
						kind: 'dbo',
						class: 'java.lang.String',
						value: 'current.values.dueDate < local.day'
					}
				}
			}
		})
	);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	const columns = page.getByRole('button', { name: 'Edit the list columns: Order, open, dueDate' });
	await expect(columns).toBeVisible();
	await expect(page.locator('[data-property="columns"] textarea')).toHaveCount(0);
	await expect(
		page.getByRole('button', { name: 'Edit the list actions: no item', exact: true })
	).toBeVisible();
	// an expression keeps its text
	await expect(page.locator('[data-property="rows"]').getByText('local.page.rows')).toBeVisible();
	await expect(page.locator('[data-property="where"]')).toHaveClass(/field--wide/);
	await columns.click();
	await expect(columns).toHaveAttribute('aria-expanded', 'true');
});

test('a field keeps its place while another value is typed over the one it holds', async ({
	page
}) => {
	await mockStudioServices(page);
	/** @type {Record<string, any>} */
	const stored = {
		rows: 'local.page.rows',
		items: 'local.page.items',
		tags: JSON.stringify({ mode: 'literal', value: 'all' }),
		names: JSON.stringify({ mode: 'literal', value: '' }),
		paths: '@page.rows',
		width: '@page.size',
		size: 'custom'
	};
	const property = (/** @type {string} */ name, /** @type {Record<string, any>} */ more) => ({
		name,
		displayName: name,
		category: 'Base properties',
		kind: 'dbo',
		class: 'java.lang.String',
		value: stored[name],
		...more
	});
	await page.route('**/admin/services/studio.properties.Get', (route) =>
		route.fulfill({
			json: {
				id: sequenceId,
				properties: {
					rows: property('rows', { editorClass: 'flow-array-editor', isMultiline: true }),
					items: property('items', { editorClass: 'flow-array-editor', isMultiline: true }),
					tags: property('tags', { editorClass: 'flow-binding-editor', flowType: 'array' }),
					names: property('names', { editorClass: 'flow-binding-editor', flowType: 'array' }),
					paths: property('paths', {
						editorClass: 'flow-binding-editor',
						flowType: 'array',
						valueText: stored.paths.startsWith('@') ? stored.paths : undefined
					}),
					width: property('width', {
						editorClass: 'flow-binding-editor',
						valueText: stored.width.startsWith('@') ? stored.width : undefined,
						values: ['small', 'smaller']
					}),
					size: property('size', { values: ['', 'small', 'smaller'] })
				}
			}
		})
	);
	await page.route('**/admin/services/studio.properties.Set', async (route) => {
		const body = route.request().postData() ?? '';
		const props =
			new URLSearchParams(body).get('props') ??
			body.match(/name="props"\r\n\r\n([^\r]*)/)?.[1] ??
			'[]';
		for (const { name, value } of [JSON.parse(props)].flat()) stored[name] = value;
		await route.fulfill({ json: { done: true, id: sequenceId } });
	});
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	const cases = [
		// an expression where a list is expected: emptied first, or a list on the way to another expression
		['rows', 'textarea', 'local.page.others'],
		['items', 'textarea', '[].concat(local.page.items)'],
		// a text on the way to a list, and a value on the way to a longer one
		['tags', 'input', '[].concat(input.tags)'],
		['width', 'input', 'smallest'],
		['size', 'input', 'smallest']
	];
	for (const [name, tag, text] of cases) {
		const field = page.locator(`[data-property="${name}"] ${tag}`);
		await field.click();
		await page.keyboard.press('ControlOrMeta+a');
		await page.keyboard.press('Delete');
		await expect.soft(field, name).toBeFocused({ timeout: 1000 });
		await page.keyboard.type(text);
		await expect.soft(field, name).toHaveValue(text, { timeout: 1000 });
	}
	// a list typed between its brackets, which is one as soon as they are typed
	for (const name of ['names', 'paths']) {
		await page.locator(`[data-property="${name}"] input`).click();
		await page.keyboard.press('ControlOrMeta+a');
		for (const key of ['[', ']', 'ArrowLeft', '"', 'x', '"']) await page.keyboard.press(key);
		await page.keyboard.press('Tab');
		// once stored, it has the editor of a list
		await expect(
			page.getByRole('button', { name: `Edit the list ${name}: x`, exact: true })
		).toBeVisible();
	}
	await expect
		.poll(() => stored)
		.toEqual({
			rows: 'local.page.others',
			items: '[].concat(local.page.items)',
			tags: JSON.stringify({ mode: 'literal', value: '[].concat(input.tags)' }),
			names: JSON.stringify({ mode: 'literal', value: ['x'] }),
			paths: JSON.stringify({ mode: 'literal', value: ['x'] }),
			width: JSON.stringify({ mode: 'literal', value: 'smallest' }),
			size: 'smallest'
		});
});

test('the palette tells to save a project whose new reference brings blocks', async ({ page }) => {
	await mockStudioServices(page);
	await mockTagServices(page);
	let saved = false;
	await page.route('**/admin/services/studio.palette.Get', async (route) => {
		const response = paletteResponse(new URLSearchParams(route.request().postData() ?? ''));
		await route.fulfill({
			json: saved
				? response
				: { ...response, notice: 'Save the project to add the blocks of lib_orders.' }
		});
	});
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Object tags…', exact: true }).click();
	const dialog = page.getByRole('dialog');
	await dialog.getByRole('checkbox', { name: 'Audit', exact: true }).uncheck();
	await dialog.getByRole('button', { name: 'Close', exact: true }).click();
	await page.getByRole('tab', { name: 'Palette' }).click();
	const notice = page.getByText('Save the project to add the blocks of lib_orders.');
	await expect(notice).toBeVisible();
	saved = true;
	await page.getByRole('button', { name: 'Save project - unsaved changes', exact: true }).click();
	await expect(notice).toHaveCount(0);
});

test('a color token, a code and a choice of no value are shown for what they are', async ({
	page
}) => {
	const property = (name, more) => ({
		name,
		displayName: name,
		category: 'Base properties',
		class: 'java.lang.String',
		flowType: 'string',
		...more
	});
	await mockStudioServices(page);
	await page.route('**/admin/services/studio.properties.Get', (route) =>
		route.fulfill({
			json: {
				id: frontendBuilderId,
				properties: {
					plain: property('plain', { flowKind: 'color', value: '#336699' }),
					token: property('token', { flowKind: 'color', value: 'primary' }),
					level: property('level', { flowKind: 'select', value: '', values: ['', 'low', 'high'] }),
					sum: property('sum', { flowKind: 'code', value: 'return 1;' })
				}
			}
		})
	);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	const row = (name) => page.locator(`[data-property="${name}"]`);
	await expect(row('plain').locator('input[type=color]')).toHaveValue('#336699');
	// black would be read as the color of the token
	await expect(row('token').locator('input[type=text]')).toHaveValue('primary');
	await expect(row('token').locator('input[type=color]')).toHaveCount(0);
	// a button would have no text for no value
	await expect(row('level').locator('select option')).toHaveText(['', 'low', 'high']);
	await row('sum').getByRole('button', { name: 'Open code editor' }).click();
	await expect(page.locator('.studio-editor .monaco-editor').first()).toContainText('return 1;', {
		timeout: 20000
	});
});

test('the object of a step opens in the code editor without a false error', async ({ page }) => {
	await mockStudioServices(page);
	await page.route('**/admin/services/studio.properties.Get', (route) =>
		route.fulfill({
			json: {
				id: frontendBuilderId,
				properties: {
					values: {
						name: 'values',
						displayName: 'Values',
						category: 'Base properties',
						editorClass: 'flow-value-editor',
						flowKind: 'template',
						flowType: 'object',
						value: '{\n  note: local.note,\n  period: local.period\n}'
					}
				}
			}
		})
	);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	await page.getByRole('button', { name: 'Open code editor' }).first().click();
	const editor = page.locator('.studio-editor .monaco-editor').first();
	await expect(editor).toContainText('local.period', { timeout: 20000 });
	// a real error is still told: it shows that the checker answered
	await editor.locator('.view-lines').click();
	await page.keyboard.press('ControlOrMeta+End');
	await page.keyboard.type(' +');
	await expect(editor.locator('.squiggly-error').first()).toBeVisible({ timeout: 20000 });
	await page.keyboard.press('Backspace');
	await page.keyboard.press('Backspace');
	await expect(editor.locator('.squiggly-error')).toHaveCount(0);
});

test('studio chooses the schema type of a step among the types of the project', async ({
	page
}) => {
	const propertyUpdates = [];
	await mockStudioServices(page, { propertyUpdates, qnameProperty: true });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await expandTreeNode(page, sequenceId);
	await expandTreeNode(page, `${sequenceId}:st`);
	await selectTreeNode(page, initStepId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	const property = page.locator('.studio-properties__field').filter({ hasText: 'Schema type' });
	await expect(property.locator('code')).toHaveText('none');
	await property.getByRole('button', { name: 'Choose Schema type' }).click();

	const dialog = page.getByRole('dialog', { name: 'Schema type' });
	await expect(dialog.getByRole('option')).toHaveCount(2);
	await dialog.getByRole('searchbox').fill('person');
	await expect(dialog.getByRole('option')).toHaveCount(1);
	await dialog.getByRole('option', { name: /personType/ }).click();
	await expect(dialog.getByRole('status')).toHaveText('Use the dynamic type personType.');
	await dialog.getByRole('textbox', { name: 'Local name' }).fill('addressType');
	await expect(dialog.getByRole('status')).toHaveText(
		'Create the dynamic type addressType in http://studio/project.'
	);
	await dialog.getByRole('button', { name: 'Apply' }).click();
	await expect(property.locator('code')).toHaveText('addressType (http://studio/project)');

	await page.getByRole('button', { name: 'Apply', exact: true }).click();
	await expect.poll(() => propertyUpdates.length).toBe(1);
	const props = JSON.parse(propertyUpdates[0].get('props') ?? '[]');
	expect(props[0]).toMatchObject({
		name: 'xmlComplexTypeAffectation',
		value: '{http://studio/project}addressType'
	});
});

test('studio chooses the font of an application among the fonts of the catalog', async ({
	page
}) => {
	const propertyUpdates = [];
	await mockStudioServices(page, { propertyUpdates, fontProperty: true });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await expandTreeNode(page, sequenceId);
	await expandTreeNode(page, `${sequenceId}:st`);
	await selectTreeNode(page, initStepId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	const property = page.locator('.studio-properties__field').filter({ hasText: 'Definition' });
	await expect(property.locator('code')).toHaveText('inherits');
	await property.getByRole('button', { name: 'Choose Definition' }).click();

	const dialog = page.getByRole('dialog', { name: 'Definition' });
	await expect(dialog.getByRole('option')).toHaveCount(2);
	await dialog.getByRole('searchbox').fill('plex');
	await dialog.getByRole('option', { name: /IBM Plex Sans/ }).click();
	await expect(dialog.getByRole('combobox', { name: 'Weight' })).toHaveValue('400');
	await dialog.getByRole('combobox', { name: 'Weight' }).selectOption('700');
	await dialog.getByRole('button', { name: 'Apply' }).click();
	await expect(property.locator('code')).toHaveText('IBM Plex Sans (700 normal latin)');

	await page.getByRole('button', { name: 'Apply', exact: true }).click();
	await expect.poll(() => propertyUpdates.length).toBe(1);
	const props = JSON.parse(propertyUpdates[0].get('props') ?? '[]');
	expect(props[0]?.name).toBe('fontSource');
	expect(JSON.parse(props[0]?.value ?? '{}')).toEqual({
		fontId: 'ibm-plex-sans',
		fontFamily: 'IBM Plex Sans',
		fontWeight: '700',
		fontStyle: 'normal',
		fontSubset: 'latin'
	});
});

test('studio chooses the requestable an operation targets among the requestables', async ({
	page
}) => {
	const propertyUpdates = [];
	await mockStudioServices(page, { propertyUpdates, namedSourceProperty: true });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	await page.getByRole('button', { name: 'Choose Target requestable' }).click();

	const dialog = page.getByRole('dialog', { name: 'Target requestable' });
	await expect(dialog.getByRole('option')).toHaveCount(3);
	await expect(dialog.getByRole('option', { selected: true })).toContainText('TestSequence');
	await dialog.getByRole('searchbox').fill('book');
	await dialog.getByRole('option', { name: /getBook/ }).click();
	await expect(dialog.getByRole('status')).toHaveText('StudioProject.Books.getBook');
	await dialog.getByRole('button', { name: 'Apply' }).click();

	await page.getByRole('button', { name: 'Apply', exact: true }).click();
	await expect.poll(() => propertyUpdates.length).toBe(1);
	const props = JSON.parse(propertyUpdates[0].get('props') ?? '[]');
	expect(props[0]).toMatchObject({
		name: 'targetRequestable',
		value: 'StudioProject.Books.getBook'
	});
});

test('studio edits a project reference by its parts', async ({ page }) => {
	const propertyUpdates = [];
	await mockStudioServices(page, { propertyUpdates, referenceProperty: true });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	await page.getByRole('button', { name: 'Edit the project reference' }).click();

	const dialog = page.getByRole('dialog', { name: 'Project name and remote URL' });
	await expect(dialog.getByRole('combobox', { name: 'Project name' })).toHaveValue('lib_OAuth');
	await expect(dialog).toContainText('<project name>=<git or http URL>[:path=…][:branch=…]');
	await expect(dialog.getByRole('textbox', { name: 'Git branch' })).toBeDisabled();
	await dialog
		.getByRole('textbox', { name: 'Git or http URL' })
		.fill('https://github.com/convertigo/c8oprj-lib-oauth.git');
	await dialog.getByRole('textbox', { name: 'Git branch' }).fill('8.4');
	await expect(dialog.getByRole('textbox', { name: 'Project remote URL' })).toHaveValue(
		'lib_OAuth=https://github.com/convertigo/c8oprj-lib-oauth.git:branch=8.4'
	);
	await dialog.getByRole('button', { name: 'Apply' }).click();

	await page.getByRole('button', { name: 'Apply', exact: true }).click();
	await expect.poll(() => propertyUpdates.length).toBe(1);
	const props = JSON.parse(propertyUpdates[0].get('props') ?? '[]');
	expect(props[0]).toMatchObject({
		name: 'projectName',
		value: 'lib_OAuth=https://github.com/convertigo/c8oprj-lib-oauth.git:branch=8.4'
	});
});

test('studio applies the XPath typed in the source picker, also without Enter', async ({
	page
}) => {
	await mockStudioServices(page);
	await page.route('**/admin/services/studio.properties.Get', (route) =>
		route.fulfill({
			json: {
				properties: {
					Expression: {
						name: 'expression',
						class: 'com.twinsoft.convertigo.beans.common.SmartType',
						category: 'Base properties',
						smartType: true,
						mode: 'source',
						value: 'Read: .'
					}
				}
			}
		})
	);
	const source = {
		ownerId: sequenceId,
		sourceId: sequenceId,
		sourceName: 'Read',
		sourcePriority: '12',
		anchor: '//document/read',
		available: true,
		tree: { type: 'element', label: 'read', displayXpath: '//document/read', children: [] }
	};
	/** @type {(string | null)[]} */
	const evaluated = [];
	/** @type {(string | null)[]} */
	const applied = [];
	await page.route('**/admin/services/studio.sourcepicker.*', (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		const xpath = params.get('xpath');
		if (serviceName(route.request().url()).endsWith('.Apply')) {
			applied.push(xpath);
			return route.fulfill({ json: { done: true, id: sequenceId } });
		} else if (serviceName(route.request().url()).endsWith('.Evaluate')) {
			evaluated.push(xpath);
			return route.fulfill({
				json: xpath?.endsWith('[')
					? { error: { message: 'Expected ], but found nothing' } }
					: { ...source, xpath: '.' + xpath?.slice(source.anchor.length), displayXpath: xpath }
			});
		}
		return route.fulfill({ json: { ...source, xpath: '.', displayXpath: source.anchor } });
	});
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	await page.getByRole('button', { name: 'Open source picker' }).click();
	const xpath = page.getByRole('textbox', { name: 'XPath suffix' });
	const picker = page.locator('.studio-source-picker');
	const apply = picker.getByRole('button', { name: 'Apply', exact: true });

	// one the engine cannot evaluate is told, and stays typed
	await xpath.fill('/item[');
	await apply.click();
	await expect(picker.getByRole('alert')).toHaveText('Expected ], but found nothing');
	await expect(xpath).toHaveValue('/item[');
	expect(applied).toEqual([]);

	await xpath.fill('/item/name');
	await apply.click();
	await expect.poll(() => applied).toEqual(['./item/name']);
	expect(evaluated).toEqual(['//document/read/item[', '//document/read/item/name']);
});

test('studio builds the response lifetime of a requestable', async ({ page }) => {
	const propertyUpdates = [];
	await mockStudioServices(page, { propertyUpdates, lifetimeProperty: true });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	await page.getByRole('button', { name: 'Build the response lifetime' }).click();

	const dialog = page.getByRole('dialog', { name: 'Response lifetime' });
	await expect(dialog.getByRole('spinbutton', { name: 'Seconds' })).toHaveValue('3600');
	await dialog.getByRole('combobox', { name: 'Expires' }).selectOption('weekly');
	await dialog.getByRole('combobox', { name: 'Day' }).selectOption('Monday');
	await dialog.getByLabel('Time', { exact: true }).fill('08:30:00');
	await expect(dialog.getByRole('status')).toHaveText('weekly,08:30:00,2');
	await dialog.getByRole('button', { name: 'Apply' }).click();

	await page.getByRole('button', { name: 'Apply', exact: true }).click();
	await expect.poll(() => propertyUpdates.length).toBe(1);
	const props = JSON.parse(propertyUpdates[0].get('props') ?? '[]');
	expect(props[0]).toMatchObject({ name: 'responseExpiryDate', value: 'weekly,08:30:00,2' });
});

test('studio sets the visibility of a variable with its masks', async ({ page }) => {
	const propertyUpdates = [];
	await mockStudioServices(page, { propertyUpdates, flagsProperty: true });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	const flags = page.getByRole('group', { name: 'Visibility' });
	await expect(flags.getByRole('checkbox', { name: 'Mask in the log files' })).toBeChecked();
	await expect(flags.getByRole('checkbox', { name: 'Mask in the Studio' })).not.toBeChecked();
	// a mask applies at once, as the property sheet of the Eclipse Studio sets a checked value: the masks
	// of the log files and of the Studio together
	await flags.getByRole('checkbox', { name: 'Mask in the Studio' }).check();
	await expect.poll(() => propertyUpdates.length).toBe(1);
	const props = JSON.parse(propertyUpdates[0].get('props') ?? '[]');
	expect(props[0]).toMatchObject({ name: 'visibility', value: '3' });
});

test('studio treats an empty legacy Flow binding as an editable literal', async ({ page }) => {
	const propertyUpdates = [];
	const flowPickerRequests = [];
	await mockStudioServices(page, { propertyUpdates, flowPickerRequests, flowPicker: true });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	const classesProperty = page.locator('.studio-properties__field').filter({ hasText: 'CLASSES' });
	await classesProperty.getByRole('textbox').fill('layout-centered');
	await page.getByRole('button', { name: 'Apply', exact: true }).click();

	await expect.poll(() => propertyUpdates.length).toBe(1);
	expect(flowPickerRequests).toHaveLength(0);
	const props = JSON.parse(propertyUpdates[0].get('props') ?? '[]');
	expect(JSON.parse(props[0]?.value ?? '{}')).toEqual({
		mode: 'literal',
		value: 'layout-centered'
	});
});

test('a bound property shows its reference in its field, which changes it as the source writes it', async ({
	page
}) => {
	const propertyUpdates = [];
	const flowPickerRequests = [];
	await mockStudioServices(page, { propertyUpdates, flowPickerRequests, flowPicker: true });
	await page.route('**/admin/services/studio.properties.Get', (route) => {
		// the properties are not read again yet
		if (propertyUpdates.length) return;
		const response = flowPropertiesResponse();
		Object.assign(response.properties.text, {
			value: JSON.stringify({
				mode: 'source',
				source: { category: 'local', name: 'note', scopeId: 'home' },
				path: []
			}),
			valueText: '@page.note'
		});
		return route.fulfill({ json: response });
	});
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	const field = page
		.locator('.studio-properties__field')
		.filter({ hasText: 'TEXT' })
		.getByRole('textbox');
	const apply = page.getByRole('button', { name: 'Apply', exact: true });
	await expect(field).toHaveValue('@page.note');
	await field.pressSequentially('s');
	await field.press('Backspace');
	await expect(field).toHaveValue('@page.note');
	await expect(apply).toBeDisabled();
	await field.fill('@page.reason');
	await apply.click();
	await expect.poll(() => propertyUpdates.length).toBe(1);
	expect(flowPickerRequests).toHaveLength(0);
	expect(JSON.parse(propertyUpdates[0].get('props') ?? '[]')[0]?.value).toBe('@page.reason');
	await expect(apply).toBeDisabled();
	await expect(field).toHaveValue('@page.reason');
	// the reference it held before is a change again
	await field.fill('@page.note');
	await expect(apply).toBeEnabled();
	await expect(field).toHaveValue('@page.note');
});

for (const { kind, held, next } of [
	{ kind: 'reference', held: '@page.note', next: '@page.reason' },
	{ kind: 'expression', held: 'page.total > 3', next: '' }
]) {
	test(`the field of a bound property stays when its ${kind} is typed again before the engine answers`, async ({
		page
	}) => {
		/** @type {URLSearchParams[]} */
		const propertyUpdates = [];
		await mockStudioServices(page, { propertyUpdates, flowPicker: true });
		const expression = JSON.stringify({ mode: 'expression', expression: held });
		const setAsked = Promise.withResolvers();
		const setAnswer = Promise.withResolvers();
		const readAsked = Promise.withResolvers();
		const readAnswer = Promise.withResolvers();
		await page.route('**/admin/services/studio.properties.Set', async (route) => {
			setAsked.resolve(undefined);
			await setAnswer.promise;
			await route.fallback();
		});
		await page.route('**/admin/services/studio.properties.Get', async (route) => {
			if (propertyUpdates.length) {
				readAsked.resolve(undefined);
				await readAnswer.promise;
			}
			// the last value set, a reference as the engine writes it
			const [set] = JSON.parse(propertyUpdates.at(-1)?.get('props') ?? '[]');
			const value = set?.value ?? (kind === 'reference' ? held : expression);
			const response = flowPropertiesResponse();
			Object.assign(
				response.properties.text,
				value.startsWith('@page.')
					? {
							value: JSON.stringify({
								mode: 'source',
								source: { category: 'local', name: value.slice(6), scopeId: 'home' },
								path: []
							}),
							valueText: value
						}
					: { value }
			);
			await route.fulfill({ json: response });
		});
		await page.goto('/studio/');
		await expandTreeNode(page, projectName);
		await expandTreeNode(page, flowEngineId);
		await selectTreeNode(page, frontendBuilderId);
		await page.getByRole('tab', { name: 'Properties', exact: true }).click();
		const field = page
			.locator('.studio-properties__field')
			.filter({ hasText: 'TEXT' })
			.getByRole('textbox');
		await expect(field).toHaveValue(held);
		await field.fill(next);
		await field.press('Enter');
		await setAsked.promise;
		await field.press('ControlOrMeta+a');
		await field.pressSequentially(held);
		await expect(field).toHaveValue(held);
		setAnswer.resolve(undefined);
		await readAsked.promise;
		await expect(field).toHaveValue(held);
		await expect(field).toBeFocused();
		readAnswer.resolve(undefined);
		await expect(page.locator('.studio-properties__body--loading')).toHaveCount(0);
		await field.press('Enter');
		await expect
			.poll(() => JSON.parse(propertyUpdates.at(-1)?.get('props') ?? '[]')[0]?.value)
			.toBe(kind === 'reference' ? held : expression);
		await expect(page.getByRole('button', { name: 'Apply', exact: true })).toBeDisabled();
		await expect(field).toHaveValue(held);
		await expect(field).toBeFocused();
	});
}

for (const { kind, held, next } of [
	{ kind: 'text', held: 'Held text', next: 'Next text' },
	{ kind: 'expression', held: 'page.total > 3', next: 'page.total > 4' }
]) {
	for (const slow of [false, true]) {
		test(`a bound property keeps its ${kind} typed again when another object is chosen before the engine answers${slow ? ', its properties read slowly' : ''}`, async ({
			page
		}) => {
			/** @type {URLSearchParams[]} */
			const propertyUpdates = [];
			await mockStudioServices(page, { propertyUpdates, flowPicker: true });
			const written = (/** @type {string} */ text) =>
				JSON.stringify(
					kind === 'expression'
						? { mode: 'expression', expression: text }
						: { mode: 'literal', value: text }
				);
			const setAsked = Promise.withResolvers();
			const setAnswer = Promise.withResolvers();
			const readAsked = Promise.withResolvers();
			const readAnswer = Promise.withResolvers();
			let left = false;
			await page.route('**/admin/services/studio.properties.Set', async (route) => {
				setAsked.resolve(undefined);
				await setAnswer.promise;
				await route.fallback();
			});
			await page.route('**/admin/services/studio.properties.Get', async (route) => {
				const id = new URLSearchParams(route.request().postData() ?? '').get('id');
				if (id !== frontendBuilderId) {
					if (left) {
						readAsked.resolve(undefined);
						if (slow) await readAnswer.promise;
					}
					return route.fallback();
				}
				const response = flowPropertiesResponse();
				const [set] = JSON.parse(propertyUpdates.at(-1)?.get('props') ?? '[]');
				response.properties.text.value = set?.value ?? written(held);
				await route.fulfill({ json: response });
			});
			await page.goto('/studio/');
			await expandTreeNode(page, projectName);
			await expandTreeNode(page, flowEngineId);
			await selectTreeNode(page, frontendBuilderId);
			await page.getByRole('tab', { name: 'Properties', exact: true }).click();
			const field = page
				.locator('.studio-properties__field')
				.filter({ hasText: 'TEXT' })
				.getByRole('textbox');
			await expect(field).toHaveValue(held);
			await field.fill(next);
			await field.press('Enter');
			await setAsked.promise;
			await field.press('ControlOrMeta+a');
			await field.pressSequentially(held);
			await expect(field).toHaveValue(held);
			left = true;
			await selectTreeNode(page, projectName);
			await expect(page).toHaveURL(new RegExp(`/studio/${projectName}/?$`));
			setAnswer.resolve(undefined);
			await readAsked.promise;
			await expect.poll(() => propertyUpdates.length).toBe(2);
			readAnswer.resolve(undefined);
			await expect(field).toHaveCount(0);
			// the text typed again went last, to the object it was typed for
			expect(propertyUpdates.map((params) => params.get('id'))).toEqual([
				frontendBuilderId,
				frontendBuilderId
			]);
			expect(JSON.parse(propertyUpdates[1].get('props') ?? '[]')[0]?.value).toBe(written(held));
			await selectTreeNode(page, frontendBuilderId);
			await expect(field).toHaveValue(held);
		});
	}
}

test('a text applied while the properties of another object are read goes to the object it was typed for', async ({
	page
}) => {
	/** @type {URLSearchParams[]} */
	const propertyUpdates = [];
	await mockStudioServices(page, { propertyUpdates, flowPicker: true });
	const readAsked = Promise.withResolvers();
	const readAnswer = Promise.withResolvers();
	let left = false;
	await page.route('**/admin/services/studio.properties.Get', async (route) => {
		const id = new URLSearchParams(route.request().postData() ?? '').get('id');
		if (left && id === projectName) {
			readAsked.resolve(undefined);
			await readAnswer.promise;
		}
		await route.fallback();
	});
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	const field = page
		.locator('.studio-properties__field')
		.filter({ hasText: 'TEXT' })
		.getByRole('textbox');
	await expect(field).toHaveValue('Fresh Flow chart benchmark');
	left = true;
	await selectTreeNode(page, projectName);
	await readAsked.promise;
	await field.fill('Late text');
	await field.press('Enter');
	await expect.poll(() => propertyUpdates.length).toBe(1);
	expect(propertyUpdates[0].get('id')).toBe(frontendBuilderId);
	readAnswer.resolve(undefined);
	await expect(field).toHaveCount(0);
	expect(propertyUpdates).toHaveLength(1);
});

test('a property written as an expression shows it in its field, which changes it', async ({
	page
}) => {
	const propertyUpdates = [];
	await mockStudioServices(page, { propertyUpdates, flowPicker: true });
	await page.route('**/admin/services/studio.properties.Get', (route) => {
		const response = flowPropertiesResponse();
		Object.assign(response.properties.text, {
			value: JSON.stringify({ mode: 'expression', expression: 'page.me?.isManager === true' })
		});
		return route.fulfill({ json: response });
	});
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	const field = page
		.locator('.studio-properties__field')
		.filter({ hasText: 'TEXT' })
		.getByRole('textbox');
	const apply = page.getByRole('button', { name: 'Apply', exact: true });
	await expect(field).toHaveValue('page.me?.isManager === true');
	await field.fill('');
	await field.pressSequentially('page.total > 3');
	await expect(field).toHaveValue('page.total > 3');
	await field.fill('');
	await field.pressSequentially('@page.note.text');
	await expect(field).toHaveValue('@page.note.text');
	await field.fill('page.me?.isManager === true');
	await expect(apply).toBeDisabled();
	await field.fill('page.total > 3');
	await apply.click();
	await expect.poll(() => propertyUpdates.length).toBe(1);
	expect(JSON.parse(JSON.parse(propertyUpdates[0].get('props') ?? '[]')[0]?.value)).toEqual({
		mode: 'expression',
		expression: 'page.total > 3'
	});
});

test('a variable to execute tells what it expects, from its description when it has no comment', async ({
	page
}) => {
	await mockStudioServices(page, {
		state: createStudioState({
			variables: [
				{ name: 'roles', value: '', comment: '', description: 'Uppercase names such as MANAGER' },
				{ name: 'user', value: '', comment: 'The account', description: 'Its description' },
				{ name: 'label', value: '', comment: '', description: 'Flow input label' },
				{ name: 'other', value: '', comment: '', description: 'new variable' }
			]
		})
	});
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, projectName + ':sq');
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Execution', exact: true }).click();
	const panel = page.locator('.studio-execution');
	await expect(panel.getByText('Uppercase names such as MANAGER')).toBeVisible();
	await expect(panel.getByText('The account')).toBeVisible();
	await expect(panel.getByText('Its description')).toHaveCount(0);
	await expect(panel.getByText('Flow input label')).toHaveCount(0);
	await expect(panel.getByText('new variable')).toHaveCount(0);
});

test('studio shows the validation of a response with its requestable only', async ({ page }) => {
	const other = `${projectName}.sq:OtherSequence`;
	const state = createStudioState();
	await mockStudioServices(page, { state });
	await page.route('**/admin/services/projects.GetTestPlatform', (route) => {
		const response = testPlatformResponse(state);
		const sequences = response.admin.project.sequence;
		sequences.push({ ...sequences[0], name: 'OtherSequence' });
		return route.fulfill({ json: response });
	});
	await page.route('**/admin/services/studio.treeview.Get', async (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		if (params.get('id') !== `${projectName}:sq`) return route.fallback();
		const className = 'com.twinsoft.convertigo.beans.sequences.GenericSequence';
		await route.fulfill({
			json: {
				children: [
					treeNode(sequenceId, sequenceName, className, {}),
					treeNode(other, 'OtherSequence', className, {})
				]
			}
		});
	});
	await page.route('**/admin/services/studio.treeview.Schema', (route) =>
		route.fulfill({ json: { valid: false, summary: 'Element input is not expected.' } })
	);
	await page.route(`**/projects/${projectName}/.*xml*`, (route) =>
		route.fulfill({ contentType: 'text/xml', body: '<document><input/></document>' })
	);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Execution', exact: true }).click();
	await page.locator('.requestable-execution').getByText('XML', { exact: true }).click();
	await page.getByRole('button', { name: 'Execute' }).click();
	await page.getByRole('button', { name: /^Validate this response/ }).click();
	const validation = page.getByText('Element input is not expected.');
	await expect(validation).toBeVisible();

	await selectTreeNode(page, other);
	await expect(page.locator('.requestable-execution')).toContainText('OtherSequence');
	await expect(validation).toHaveCount(0);
	await selectTreeNode(page, sequenceId);
	await expect(validation).toBeVisible();
});

test('studio gives a value with dollar signs to the picker as it is', async ({ page }) => {
	const value = "$$ $& $' $` {x}";
	await mockStudioServices(page, { flowPicker: true });
	await page.route('**/admin/services/studio.flowpicker.Get', (route) => {
		const response = flowPickerResponse();
		response.state.summary = value;
		return route.fulfill({
			json: {
				...response,
				html: `<!doctype html><html><body><output></output><script>
				window.receiveFromJava = (state) => {
					document.querySelector('output').textContent = state.summary;
				};
				</script></body></html>`
			}
		});
	});
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	await page.getByRole('button', { name: 'Choose a source or compose Text' }).click();
	const picker = page.frameLocator('iframe[title="Flow picker for Text"]');
	await expect(picker.locator('output')).toHaveText(value);
});

test('the frame of a picker takes the height of what it holds, as far as the properties can', async ({
	page
}) => {
	await page.setViewportSize({ width: 1400, height: 1000 });
	await mockStudioServices(page, { flowPicker: true });
	await page.route('**/admin/services/studio.flowpicker.Get', (route) =>
		route.fulfill({
			json: {
				...flowPickerResponse(),
				html: `<!doctype html><html><body style="margin:0"><div class="main" style="height:100vh;overflow:auto;padding:12px;box-sizing:border-box"><div><button onclick="this.nextElementSibling.style.height='2000px'">More</button><div style="height:360px"></div></div></div><script>
				window.receiveFromJava = () => {};
				</script></body></html>`
			}
		})
	);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	await page.getByRole('button', { name: 'Choose a source or compose Text' }).click();
	const frame = page.locator('iframe[title="Flow picker for Text"]');
	const main = page.frameLocator('iframe[title="Flow picker for Text"]').locator('.main');
	// nothing is left below the frame
	await expect
		.poll(() => main.evaluate((element) => element.scrollHeight - element.clientHeight))
		.toBe(0);
	expect((await frame.boundingBox())?.height).toBeGreaterThan(360);
	// a long content keeps its own scroll bar, in a frame that stays in the panel
	await main.getByRole('button', { name: 'More' }).click();
	await expect.poll(async () => (await frame.boundingBox())?.height).toBe(512);
});

test('studio retries a transient Flow picker failure without closing the editor', async ({
	page
}) => {
	const flowPickerProbe = { remaining: 1, requests: 0 };
	await mockStudioServices(page, { flowPicker: true, flowPickerProbe });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, flowEngineId);
	await selectTreeNode(page, frontendBuilderId);
	await page.getByRole('tab', { name: 'Properties', exact: true }).click();
	await page.getByRole('button', { name: 'Choose a source or compose Text' }).click();

	const picker = page.frameLocator('iframe[title="Flow picker for Text"]');
	await expect(picker.locator('flow-binding-editor')).toBeVisible();
	await expect.poll(() => flowPickerProbe.requests).toBe(2);
	await expect(page.getByRole('button', { name: 'Retry' })).toHaveCount(0);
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
	await page.getByRole('tab', { name: 'Graph', exact: true }).click();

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
	await page.getByRole('tab', { name: 'Graph', exact: true }).click();
	await ensureTreeNodeExpanded(page, sequenceId);
	await ensureTreeNodeExpanded(page, `${sequenceId}:st`);
	await selectTreeNode(page, initStepId);

	await page.getByRole('button', { name: 'Actions for Init' }).click();
	await page.getByRole('menuitem', { name: 'Rename', exact: true }).click();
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
	await page.getByRole('tab', { name: 'Graph', exact: true }).click();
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

test('studio selects several tree objects and deletes them together', async ({ page }) => {
	const state = createStudioState();
	await mockStudioServices(page, { state });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await expandTreeNode(page, sequenceId);
	await expandTreeNode(page, `${sequenceId}:st`);
	const init = page.locator(`button.studio-tree-node__content[data-node-id="${initStepId}"]`);
	const returnStep = page.locator(
		`button.studio-tree-node__content[data-node-id="${sequenceId}.st:return"]`
	);
	await init.click();
	await returnStep.click({ modifiers: ['ControlOrMeta'] });
	await expect(page.locator('.studio-tree-node__row--multi')).toHaveCount(2);

	// a plain click selects one object again
	await returnStep.click();
	await expect(page.locator('.studio-tree-node__row--multi')).toHaveCount(0);
	await init.click();
	await returnStep.click({ modifiers: ['Shift'] });
	await expect(page.locator('.studio-tree-node__row--multi')).toHaveCount(2);

	page.once('dialog', async (dialog) => {
		expect(dialog.message()).toContain('Delete these 2 objects?');
		await dialog.accept();
	});
	await init.press('Delete');
	await expect(init).toHaveCount(0);
	await expect(returnStep).toHaveCount(0);
});

test('studio opens the menu of a tree object on a right click', async ({ page }) => {
	const state = createStudioState();
	await mockStudioServices(page, { state });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	const sequence = page.locator(`button.studio-tree-node__content[data-node-id="${sequenceId}"]`);
	const box = await sequence.boundingBox();
	await sequence.click({ button: 'right', position: { x: 24, y: 6 } });
	// the object is selected and its menu opens where it was clicked, as in the tree of Eclipse
	await expect(sequence.locator('xpath=..')).toHaveClass(/studio-tree-node__row--selected/);
	const copy = page.getByRole('menuitem', { name: 'Copy', exact: true });
	await expect(copy).toBeVisible();
	const menu = await copy.locator('xpath=ancestor::*[@data-part="content"]').boundingBox();
	expect(Math.abs((menu?.x ?? 0) - ((box?.x ?? 0) + 24))).toBeLessThan(16);
});

test('studio goes from the mark of an object to the object below that has the problem', async ({
	page
}) => {
	const state = createStudioState();
	await mockStudioServices(page, { state });
	/** @param {string} id @param {boolean} flow */
	const children = (id, flow) =>
		treeviewChildren(id, flow, state).map((node) =>
			node.id === sequenceId
				? {
						...node,
						diagnosticsBelow: 'warning',
						diagnosticBelow: { id: initStepId, label: 'Init', message: 'Nothing reads it.' }
					}
				: node
		);
	await page.route('**/admin/services/studio.treeview.Get**', async (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		const flow = params.get('flow') === 'true';
		const ids = JSON.parse(params.get('ids') ?? '[]');
		if (!ids.length && !params.has('id')) {
			await route.fallback();
			return;
		}
		await route.fulfill({
			headers: { 'x-xsrf-token': 'studio-test-token' },
			json: ids.length
				? Object.fromEntries(ids.map((/** @type {string} */ id) => [id, children(id, flow)]))
				: { children: children(String(params.get('id')), flow) }
		});
	});
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);

	const row = (/** @type {string} */ id) =>
		page.locator(`button.studio-tree-node__content[data-node-id="${id}"]`);
	const mark = page.getByRole('button', { name: /^Warning below, on Init: Nothing reads it\./ });
	await expect(row(initStepId)).toHaveCount(0);
	await mark.focus();
	// Enter goes to the object, and does not open the selected one as it does in the tree
	await page.keyboard.press('Enter');
	await expect(row(initStepId).locator('xpath=..')).toHaveClass(/studio-tree-node__row--selected/);
	// F2 then renames the object the mark went to, not the one that has the mark
	await page.keyboard.press('F2');
	await expect(page.getByRole('textbox', { name: 'Rename object' })).toHaveValue('Init');
	await page.keyboard.press('Escape');

	// as with a click, after which the arrows move from the object the mark went to
	await row(sequenceId).click();
	await mark.click();
	await expect(row(initStepId).locator('xpath=..')).toHaveClass(/studio-tree-node__row--selected/);
	await page.keyboard.press('ArrowUp');
	await expect(row(`${sequenceId}:st`)).toBeFocused();
	await expect(row(`${sequenceId}:st`).locator('xpath=..')).toHaveClass(
		/studio-tree-node__row--selected/
	);
});

test('studio dialogs take the keys as they open and stay when a text is selected out of them', async ({
	page
}) => {
	await mockStudioServices(page);
	await page.goto('/studio/');
	const preferences = page.getByRole('dialog', { name: 'Studio preferences' });
	const open = page.getByRole('button', { name: 'Studio preferences', exact: true });
	await open.click();
	await expect(preferences).toBeFocused();
	// the Tab key stays in the dialog, both ways
	await page.keyboard.press('Shift+Tab');
	await expect(preferences.getByRole('button').last()).toBeFocused();
	await page.keyboard.press('Tab');
	await expect(preferences.getByRole('checkbox').first()).toBeFocused();
	// a dialog over another one gives the keys back to it
	await preferences.getByRole('button', { name: 'Configure…' }).click();
	const proxy = page.getByRole('dialog', { name: 'Network proxy' });
	await expect(proxy).toBeFocused();
	await page.keyboard.press('Escape');
	await expect(proxy).toHaveCount(0);
	await expect(preferences).toBeVisible();
	await page.keyboard.press('Escape');
	await expect(preferences).toHaveCount(0);
	await expect(open).toBeFocused();

	await expandTreeNode(page, projectName);
	await selectTreeNode(page, `${projectName}/`);
	await page.getByRole('button', { name: 'Actions for Files' }).click();
	await page.getByRole('menuitem', { name: 'New file…' }).click();
	const field = page.locator('[aria-labelledby="studio-prompt-title"]').getByRole('textbox');
	await field.fill('a-long-name.txt');
	const box = await field.boundingBox();
	if (!box) throw new Error('No field');
	await page.mouse.move(box.x + 60, box.y + box.height / 2);
	await page.mouse.down();
	await page.mouse.move(5, box.y + box.height / 2, { steps: 4 });
	await page.mouse.up();
	await expect(field).toHaveValue('a-long-name.txt');
	await page.mouse.click(5, box.y);
	await expect(field).toHaveCount(0);
});

test('studio asks in its own dialog the name of a project converted to NGX', async ({ page }) => {
	await mockStudioServices(page);
	/** @type {(string | null)[]} */
	const converted = [];
	await page.route('**/admin/services/studio.project.ConvertToNgx', (route) => {
		converted.push(new URLSearchParams(route.request().postData() ?? '').get('targetName'));
		return route.fulfill({ json: { done: true } });
	});
	await page.goto('/studio/');
	await openTreeMenu(page, projectName);
	await page.getByRole('menuitem', { name: 'Convert the mobile application to NGX…' }).click();
	await answerStudioPrompt(page, 'Converted');
	await expect.poll(() => converted).toEqual(['Converted']);
});

test('studio exports nothing while the options of the archive could not be read', async ({
	page
}) => {
	await mockStudioServices(page);
	await page.route('**/admin/services/studio.project.ArchiveOptions', (route) =>
		route.fulfill({ status: 503 })
	);
	await page.goto('/studio/');
	await openTreeMenu(page, projectName);
	await page.getByRole('menuitem', { name: 'Export as .car' }).click();
	const dialog = page.getByRole('dialog', { name: `Export ${projectName}` });
	await expect(dialog.getByRole('alert')).toContainText('could not be read: Server unreachable');
	await expect(dialog.getByRole('button', { name: 'Export', exact: true })).toBeDisabled();
});

test('studio reads the references again after an answer in error', async ({ page }) => {
	await mockStudioServices(page);
	let failing = true;
	await page.route('**/admin/services/studio.treeview.References', (route) =>
		route.fulfill(failing ? { status: 503 } : { json: { requires: [], usedBy: [] } })
	);
	await page.goto('/studio/');
	await selectTreeNode(page, projectName);
	await page.getByRole('button', { name: 'Show the logs, references and schema' }).click();
	const references = page.getByRole('tab', { name: 'References', exact: true });
	await references.click();
	const panel = page.locator('.studio-references');
	await expect(panel.getByText('Server unreachable')).toBeVisible();
	failing = false;
	// the same object, once the server answers
	await expect(async () => {
		await page.getByRole('tab', { name: 'Schema', exact: true }).click();
		await references.click();
		await expect(panel.getByText('No references for this object.')).toBeVisible({ timeout: 500 });
	}).toPass({ timeout: 15000 });
});

test('the menu of an object shows what uses it', async ({ page }) => {
	await mockStudioServices(page);
	/** @type {(string | null)[]} */
	const asked = [];
	await page.route('**/admin/services/studio.treeview.References', (route) => {
		asked.push(new URLSearchParams(route.request().postData() ?? '').get('id'));
		return route.fulfill({ json: { requires: [], usedBy: [] } });
	});
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await openTreeMenu(page, sequenceId);
	await page.getByRole('menuitem', { name: 'Show references' }).click();
	await expect(page.locator('.studio-references')).toBeVisible();
	await expect.poll(() => asked).toEqual([sequenceId]);
});

test('studio keeps the proxy typed only once the engine took it', async ({ page }) => {
	await mockStudioServices(page);
	await page.route('**/configuration.List', (route) =>
		route.fulfill({
			json: {
				admin: {
					category: {
						name: 'Proxy',
						displayName: 'Proxy',
						property: [
							{
								name: 'PROXY_SETTINGS_HOST',
								value: 'old-host',
								originalValue: 'old-host',
								type: 'Text',
								description: 'Proxy host'
							}
						]
					}
				}
			}
		})
	);
	let status = 'refused';
	/** @type {string[]} */
	const posts = [];
	await page.route('**/configuration.Update', (route) => {
		posts.push(route.request().postData() ?? '');
		return route.fulfill({ json: { admin: { update: { status } } } });
	});
	await page.goto('/studio/');
	await page.getByRole('button', { name: 'Studio preferences', exact: true }).click();
	const open = page
		.getByRole('dialog', { name: 'Studio preferences' })
		.getByRole('button', { name: 'Configure…' });
	const dialog = page.getByRole('dialog', { name: 'Network proxy' });
	const host = dialog.getByRole('textbox');
	await open.click();
	await host.fill('typed-host');
	await dialog.getByRole('button', { name: 'Cancel' }).click();
	await open.click();
	await expect(host).toHaveValue('old-host');

	await host.fill('new-host');
	await dialog.getByRole('button', { name: 'Save' }).click();
	await expect.poll(() => posts.length).toBe(1);
	expect(posts[0]).toContain('new-host');
	await expect(dialog.getByRole('button', { name: 'Save' })).toBeEnabled();
	await expect(host).toHaveValue('new-host');
	status = 'ok';
	await dialog.getByRole('button', { name: 'Save' }).click();
	await expect(dialog).toHaveCount(0);
});

test.describe('studio builder after a cut of the server', () => {
	test('serves the application asked while its view is hidden', async ({ page }) => {
		await mockStudioServices(page);
		await page.route('**/admin/services/studio.treeview.ContextMenu', async (route) => {
			const id = new URLSearchParams(route.request().postData() ?? '').get('id');
			if (id !== projectName) return route.fallback();
			await route.fulfill({
				json: { menu: { items: [{ id: 'frontend.execute', label: 'Execute' }] } }
			});
		});
		const pageId = `${projectName}.App.Page`;
		await page.route('**/admin/services/studio.treeview.Get', async (route) => {
			const id = new URLSearchParams(route.request().postData() ?? '').get('id');
			if (id !== projectName) return route.fallback();
			// a double click shows it in the preview
			const shown = { ...treeNode(pageId, 'Page', 'PageComponent'), open: 'frontend.show' };
			await route.fulfill({ json: { children: [shown] } });
		});
		/** @type {import('@playwright/test').WebSocketRoute[]} */
		const sockets = [];
		/** @type {string[]} */
		const actions = [];
		await page.routeWebSocket(/studio\.ngxbuilder\.WsBuilder/, (ws) => {
			sockets.push(ws);
			ws.onMessage((message) => {
				const { action } = JSON.parse(String(message));
				actions.push(action);
				if (action !== 'attach') return;
				for (const [type, value] of [
					['production', 'built'],
					['state', 'dev:idle'],
					['state', 'local:idle']
				]) {
					ws.send(JSON.stringify({ type, value }));
				}
			});
		});
		await page.goto('/studio/');
		await selectTreeNode(page, projectName);
		await page.getByRole('radio', { name: 'Frontend' }).click();
		await expect.poll(() => actions).toEqual(['attach']);
		await sockets[0].close();
		// longer than the delay before a view shown connects again
		await page.waitForTimeout(3300);
		await expandTreeNode(page, projectName);
		await page.locator(`button.studio-tree-node__content[data-node-id="${pageId}"]`).dblclick();
		await expect.poll(() => actions).toEqual(['attach', 'attach', 'build_dev']);
	});

	/**
	 * A project whose frontend is built by the actions of its builder.
	 * @param {import('@playwright/test').Page} page
	 * @param {(action: string) => Promise<any>} answer what an action of the builder answers
	 */
	async function openActionBuilder(page, answer) {
		await mockStudioServices(page);
		const command = (id) => ({ id: `builder.${id}`, label: id, enabled: true });
		const builder = {
			id: 'svelte',
			label: 'Svelte',
			target: projectName,
			available: true,
			state: {},
			commands: { serve: command('serve'), build: command('build'), stop: command('stop') }
		};
		const probe = { failing: false };
		await page.route('**/admin/services/studio.treeview.ContextMenu', async (route) => {
			const id = new URLSearchParams(route.request().postData() ?? '').get('id');
			if (id !== projectName) return route.fallback();
			await route.fulfill(
				probe.failing ? { status: 503 } : { json: { menu: { items: [], builders: [builder] } } }
			);
		});
		await page.route('**/admin/services/studio.treeview.ContextAction', async (route) => {
			const params = new URLSearchParams(route.request().postData() ?? '');
			const { id } = JSON.parse(params.get('action') ?? '{}');
			await route.fulfill(await answer(id));
		});
		return probe;
	}

	test('is asked again once the server answers', async ({ page }) => {
		const probe = await openActionBuilder(page, async () => ({ json: { result: { ok: true } } }));
		probe.failing = true;
		await page.goto('/studio/');
		await selectTreeNode(page, projectName);
		await page.getByRole('button', { name: 'Show the logs, references and schema' }).click();
		await page.getByRole('tab', { name: 'Build', exact: true }).click();
		await expect(page.getByText('Unable to connect to the builder')).toBeVisible();
		probe.failing = false;
		await expect(page.getByRole('button', { name: 'Production build' })).toBeVisible({
			timeout: 20000
		});
	});

	test('does the build asked during another action, and follows the log again', async ({
		page
	}) => {
		/** @type {string[]} */
		const actions = [];
		/** @type {() => void} */
		let served = () => {};
		let logs = 0;
		await openActionBuilder(page, async (id) => {
			if (id === 'frontbuilder.svelte.logs') {
				logs++;
				// the gateway cut the second reading
				if (logs === 2) return { status: 502 };
				return { json: { result: { ok: true, lines: [`line ${logs}`], next: logs } } };
			}
			actions.push(id);
			if (id === 'builder.serve')
				await new Promise((resolve) => (served = () => resolve(undefined)));
			return { json: { result: { ok: true, message: `${id} done` } } };
		});
		await page.route('**/admin/services/studio.project.ArchiveOptions', (route) =>
			route.fulfill({ json: { options: [], version: '1.0', unbuiltMessage: 'Not built.' } })
		);
		await page.goto('/studio/');
		await selectTreeNode(page, projectName);
		await page.getByRole('button', { name: 'Show the logs, references and schema' }).click();
		await page.getByRole('tab', { name: 'Build', exact: true }).click();
		await page.getByRole('button', { name: 'Build and serve' }).click();
		await expect.poll(() => actions).toEqual(['builder.serve']);
		await expect.poll(() => logs, { timeout: 15000 }).toBeGreaterThan(2);

		await openTreeMenu(page, projectName);
		await page.getByRole('menuitem', { name: 'Export as .car' }).click();
		await page.getByRole('button', { name: 'Build for production' }).click();
		await expect(page.getByText('The build asked starts after the serve.')).toBeVisible();
		expect(actions).toEqual(['builder.serve']);
		served();
		await expect.poll(() => actions).toEqual(['builder.serve', 'builder.build']);
		await expect(page.getByRole('dialog', { name: `Export ${projectName}` })).toBeVisible();
	});
});

test('studio creates, renames and deletes the files of a project', async ({ page }) => {
	const state = createStudioState();
	await mockStudioServices(page, { state });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}/`);
	await selectTreeNode(page, `${projectName}/`);
	await page.getByRole('button', { name: 'Actions for Files' }).click();
	await page.getByRole('menuitem', { name: 'New file…' }).click();
	// the Studio asks the name in its own dialog, which the desktop Studio needs instead of window.prompt
	await answerStudioPrompt(page, 'notes.txt');
	const notes = page.locator(
		`button.studio-tree-node__content[data-node-id="${projectName}//notes.txt"]`
	);
	await expect(notes).toBeVisible();
	expect(state.files).toEqual(['notes.txt', 'readme.md']);

	// a file is not an object: F2 and Del rename and delete the file
	await notes.click();
	await notes.press('F2');
	await answerStudioPrompt(page, 'todo.txt');
	const todo = page.locator(
		`button.studio-tree-node__content[data-node-id="${projectName}//todo.txt"]`
	);
	await expect(todo).toBeVisible();
	page.once('dialog', async (dialog) => {
		expect(dialog.message()).toContain('Delete "todo.txt"?');
		await dialog.accept();
	});
	await todo.press('Delete');
	await expect(todo).toHaveCount(0);
	expect(state.files).toEqual(['readme.md']);
});

test('the palette tells what its search hides, and shows it', async ({ page }) => {
	await mockStudioServices(page);
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await selectTreeNode(page, projectName);
	await page.getByRole('tab', { name: 'Palette', exact: true }).click();
	const search = page.locator('#studio-palette-search');
	await expect(page.locator('[data-palette-item-key]').first()).toBeAttached();
	await search.fill('no such component');
	await expect(page.getByText('No component matches “no such component” here')).toBeVisible();
	await page.getByRole('button', { name: 'Show all components' }).click();
	await expect(search).toHaveValue('');
	await expect(page.locator('[data-palette-item-key]').first()).toBeAttached();
});

test('the first name of an object just added is given without asking where to update it', async ({
	page
}) => {
	const state = createStudioState();
	await mockStudioServices(page, { state });
	/** @type {(string | null)[]} */
	const updates = [];
	await page.route('**/admin/services/studio.dbo.Rename', async (route) => {
		const update = new URLSearchParams(route.request().postData() ?? '').get('update');
		updates.push(update);
		await (update === 'ASK'
			? route.fulfill({ json: { done: false, ask: true, objectType: 'step' } })
			: route.fallback());
	});
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Palette' }).click();
	await paletteItem(page, 'Simple step').click();
	await page.getByRole('button', { name: /^Add Simple step/ }).click();

	const added = page.getByRole('textbox', { name: 'Rename object' });
	await expect(added).toBeFocused();
	await added.fill('FirstName');
	await added.press('Enter');
	const step = page.locator(
		`button.studio-tree-node__content[data-node-id="${sequenceId}.st:FirstName"]`
	);
	await expect(step).toBeVisible();
	expect(updates).toEqual(['ASK', 'UPDATE_NONE']);

	// its next name asks, as something can refer to it since
	await step.click();
	await page.keyboard.press('F2');
	await added.fill('NextName');
	await added.press('Enter');
	await expect(page.getByText('In the current project only')).toBeVisible();
});

test('studio adds a palette step from the flow and opens inline rename', async ({ page }) => {
	const state = createStudioState();
	await mockStudioServices(page, { state });
	await page.goto('/studio/#flow');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Graph', exact: true }).click();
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

test('studio keeps the favorite objects of the palette', async ({ page }) => {
	await mockStudioServices(page);
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Palette' }).click();
	await expect(paletteItem(page, 'JSON field')).toBeVisible();
	await expect(page.getByRole('heading', { name: /Favorites/ })).toHaveCount(0);

	await paletteItem(page, 'JSON field').click();
	await page.getByRole('button', { name: 'Add to the favorites' }).click();
	await expect(page.getByRole('button', { name: 'Remove from the favorites' })).toBeVisible();
	await expect(paletteItem(page, 'JSON field')).toHaveCount(2);
	await expect(paletteItem(page, 'JSON field').first().getByLabel('Favorite')).toBeVisible();

	// the favorites stay in the browser
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Palette' }).click();
	await expect(paletteItem(page, 'JSON field')).toHaveCount(2);
	await page.locator('#studio-palette-search').fill('json field');
	await expect(paletteItem(page, 'JSON field')).toHaveCount(1);

	// the built-in objects hide, as in the palette of Eclipse
	await page.locator('#studio-palette-search').fill('');
	await page.getByRole('button', { name: 'Built-in objects' }).click();
	await expect(paletteItem(page, 'JSON field')).toHaveCount(0);
	await expect(page.getByRole('button', { name: 'Built-in objects' })).toHaveAttribute(
		'aria-pressed',
		'false'
	);
	await page.getByRole('button', { name: 'Built-in objects' }).click();
	await expect(paletteItem(page, 'JSON field')).toHaveCount(2);
});

test('studio palette renders resolved descriptor icons instead of treating names as files', async ({
	page
}) => {
	await mockStudioServices(page);
	const iconPath = '/cache/flow-icons-v2/studio/iconify/mdi/equal.svg';
	const imageRequests = [];
	await page.route('**/admin/services/studio.palette.Get', async (route) => {
		await route.fulfill({
			json: {
				categories: [
					{
						name: 'Compare',
						items: [
							{
								id: 'compare.equal',
								name: 'Equal',
								icon: 'mdi:equal',
								iconify: 'mdi:equal',
								iconSvg: iconPath
							}
						]
					}
				]
			}
		});
	});
	await page.route('**/admin/services/studio.dbo.GetIcon?*', async (route) => {
		const path = new URL(route.request().url()).searchParams.get('iconPath');
		imageRequests.push(path);
		if (path !== iconPath) return route.fallback();
		await route.fulfill({
			contentType: 'image/svg+xml',
			body: '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><path d="M4 8h16v3H4zm0 5h16v3H4z"/></svg>'
		});
	});
	await page.goto('/studio/');
	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Palette' }).click();
	await expect(paletteItem(page, 'Equal').locator('svg path')).toHaveAttribute(
		'd',
		'M4 8h16v3H4zm0 5h16v3H4z'
	);
	expect(imageRequests).toContain(iconPath);
	expect(imageRequests).not.toContain('mdi:equal');
});

test('studio retries a transient palette failure without changing focus', async ({ page }) => {
	const state = createStudioState();
	const paletteProbe = { remaining: 1, requests: 0 };
	const transitionWarnings = [];
	page.on('console', (message) => {
		if (message.text().includes('NaNpx')) {
			transitionWarnings.push(message.text());
		}
	});
	await mockStudioServices(page, { state, paletteProbe });
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('tab', { name: 'Palette' }).click();

	await expect(paletteItem(page, 'Simple step')).toBeVisible();
	await expect.poll(() => paletteProbe.requests).toBe(2);
	const category = page.getByRole('button', { name: /Steps/ });
	await category.click();
	await category.click();
	await expect.poll(() => transitionWarnings).toEqual([]);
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
	await page.getByRole('tab', { name: 'Graph', exact: true }).click();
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
	await page.getByRole('tab', { name: 'Graph', exact: true }).click();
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
	await page.getByRole('tab', { name: 'Graph', exact: true }).click();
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
test('studio closes a project and opens it again', async ({ page }) => {
	const state = createStudioState({ closedProjects: ['Archive'] });
	/** @type {URLSearchParams[]} */
	const closeRequests = [];
	await mockStudioServices(page, {
		state,
		projects: [projectName, 'Archive'],
		closeRequests
	});
	await page.goto('/studio/');

	// a closed project shows without children, and only opens or is deleted
	const archiveRow = page.locator('.studio-tree-node__row', {
		has: page.locator('button.studio-tree-node__content[data-node-id="Archive"]')
	});
	await expect(archiveRow).toHaveClass(/studio-tree-node__row--closed/);
	await expect(
		page.locator('button.studio-tree-node__toggle-button[data-node-id="Archive"]')
	).toHaveCount(0);
	await selectTreeNode(page, 'Archive');
	await page.getByRole('button', { name: 'Actions for Archive' }).click();
	await expect(page.getByRole('menuitem', { name: 'Open' })).toBeVisible();
	await expect(page.getByRole('menuitem', { name: 'Delete project' })).toBeVisible();
	await expect(page.getByRole('menuitem', { name: 'Save' })).toHaveCount(0);
	await page.keyboard.press('Escape');

	// a double click opens it, as in the Eclipse Studio
	await page.locator('button.studio-tree-node__content[data-node-id="Archive"]').dblclick();
	await expect(archiveRow).not.toHaveClass(/studio-tree-node__row--closed/);
	expect(closeRequests.map((params) => [params.get('projects'), params.get('open')])).toEqual([
		['["Archive"]', 'true']
	]);

	await selectTreeNode(page, projectName);
	await page.getByRole('button', { name: `Actions for ${projectName}` }).click();
	await page.getByRole('menuitem', { name: 'Close' }).click();
	const projectRow = page.locator('.studio-tree-node__row', {
		has: page.locator(`button.studio-tree-node__content[data-node-id="${projectName}"]`)
	});
	await expect(projectRow).toHaveClass(/studio-tree-node__row--closed/);
	expect(closeRequests.at(-1)?.get('open')).toBe('false');
	expect(state.closedProjects).toEqual([projectName]);
});

test('studio asks before a project imported from a URL replaces one of the workspace', async ({
	page
}) => {
	await mockStudioServices(page);
	/** @type {(string | null)[]} */
	const imports = [];
	await page.route('**/admin/services/projects.ImportURL', (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		imports.push(params.get('overwrite'));
		return route.fulfill({
			json: {
				admin:
					params.get('overwrite') === 'false'
						? { exists: projectName }
						: { success: `The project '${projectName}' has been successfully imported.` }
			}
		});
	});
	/** @type {string[]} */
	const questions = [];
	let answer = false;
	page.on('dialog', async (dialog) => {
		questions.push(dialog.message());
		await (answer ? dialog.accept() : dialog.dismiss());
	});
	await page.goto('/studio/');
	await page.getByRole('button', { name: 'New project' }).first().click();
	const dialog = page.getByRole('dialog', { name: 'New project' });
	await dialog.getByRole('tab', { name: 'From a URL' }).click();
	await dialog.getByRole('textbox').first().fill('https://example.com/demo-8.5.0.car');
	await dialog.locator('button[type="submit"]').click();
	await expect(dialog.getByText(`A project named ${projectName} already exists`)).toBeVisible();
	expect(questions).toHaveLength(1);
	expect(imports).toEqual(['false']);

	answer = true;
	await dialog.locator('button[type="submit"]').click();
	await expect(dialog).toHaveCount(0);
	expect(imports).toEqual(['false', 'false', 'true']);
});

test('studio deletes a project without its folder unless asked, as the Eclipse Studio', async ({
	page
}) => {
	const state = createStudioState();
	/** @type {URLSearchParams[]} */
	const removeProjectRequests = [];
	await mockStudioServices(page, {
		state,
		projects: [projectName, 'Archive'],
		removeProjectRequests
	});
	await page.goto('/studio/');

	await selectTreeNode(page, projectName);
	await page.getByRole('button', { name: `Actions for ${projectName}` }).click();
	await page.getByRole('menuitem', { name: 'Delete project' }).click();
	const dialog = page.getByRole('dialog', { name: `Delete the project ${projectName}` });
	await expect(dialog).toContainText(`/workspace/projects/${projectName} (a Git repository)`);
	const deleteFiles = dialog.getByRole('checkbox', {
		name: 'Delete the project folder on disk (cannot be undone)'
	});
	// the folder stays on disk by default
	await expect(deleteFiles).not.toBeChecked();
	await expect(dialog.getByRole('status')).toHaveText(
		/The project is closed: its folder stays in the workspace/
	);
	await deleteFiles.check();
	await expect(dialog.getByRole('status')).toHaveText(
		/uncommitted changes, local branches and stashes/
	);
	await deleteFiles.uncheck();
	await dialog.getByRole('button', { name: 'Remove' }).click();
	await expect(dialog).toBeHidden();
	expect(
		removeProjectRequests.map((params) => [params.get('action'), params.get('deleteFiles')])
	).toEqual([
		[null, null],
		['remove', 'false']
	]);

	await selectTreeNode(page, 'Archive');
	await page.getByRole('button', { name: 'Actions for Archive' }).click();
	await page.getByRole('menuitem', { name: 'Delete project' }).click();
	const archive = page.getByRole('dialog', { name: 'Delete the project Archive' });
	await archive.getByRole('checkbox').check();
	await archive.getByRole('button', { name: 'Delete' }).click();
	await expect(archive).toBeHidden();
	expect(removeProjectRequests.at(-1)?.get('deleteFiles')).toBe('true');
});

test('the Marketplace gives a Git repository to a starter only, as the Eclipse Studio', async ({
	page
}) => {
	/** @type {URLSearchParams[]} */
	const marketplaceRequests = [];
	await mockStudioServices(page, {
		noProjects: true,
		marketplaceRequests,
		undefinedSymbols: { Starter: ['api.key'] }
	});
	// the starter uses a global symbol the engine does not know: its declaration is offered, as in Eclipse
	page.on('dialog', (dialog) => void dialog.accept());
	// the site asks to install a library, then a starter
	await page.route('https://marketplace.convertigo.com/**', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'text/html',
			body: `<main>Marketplace</main><script>
				parent.postMessage({ type: 'install', url: 'lib_Library=https://github.com/convertigo/c8oprj-lib-library.git' }, '*');
				setTimeout(() => parent.postMessage({ type: 'install', url: 'Starter=https://github.com/convertigo/c8oprj-starter.git', starter: true }, '*'), 500);
			</script>`
		})
	);
	await page.goto('/studio/');
	await page.getByRole('button', { name: 'Marketplace' }).click();
	await expect
		.poll(() =>
			marketplaceRequests.map(
				(params) =>
					params.get('url') ??
					(params.get('symbols')
						? `declare ${params.get('projectName')} ${params.get('symbols')}`
						: `${params.get('action')} ${params.get('projectName')}`)
			)
		)
		.toEqual([
			'lib_Library=https://github.com/convertigo/c8oprj-lib-library.git',
			'Starter=https://github.com/convertigo/c8oprj-starter.git',
			'init Starter',
			'declare Starter ["api.key"]'
		]);
});

test('studio loads the projects a saved project references and the Studio has not loaded', async ({
	page
}) => {
	const state = createStudioState({ closedProjects: ['Archive'] });
	/** @type {URLSearchParams[]} */
	const requests = [];
	await mockStudioServices(page, {
		state,
		projects: [projectName, 'Archive'],
		marketplaceRequests: requests,
		closeRequests: requests,
		missingProjects: ['Archive', 'RefLib']
	});
	await page.goto('/studio/');
	await selectTreeNode(page, projectName);
	await page.getByRole('button', { name: `Actions for ${projectName}` }).click();
	await page.getByRole('menuitem', { name: 'Save' }).click();
	// as the Eclipse Studio: the closed one is opened, the others imported from their reference
	await expect
		.poll(() => requests.map((params) => params.get('open') ?? 'check dependencies'))
		.toEqual(['true', 'check dependencies']);
	await expect(
		page.getByText(`The projects ${projectName} references are loaded: Archive, RefLib.`)
	).toBeVisible();
});

test('studio imports an archive under another name, never over a project without asking', async ({
	page
}) => {
	/** @type {URLSearchParams[]} */
	const importArchiveRequests = [];
	await mockStudioServices(page, { importArchiveRequests });
	await page.goto('/studio/');
	await page.getByRole('button', { name: 'New project' }).first().click();
	const dialog = page.getByRole('dialog', { name: 'New project' });
	await dialog.getByRole('tab', { name: 'From a file' }).click();
	await dialog.locator('input[type="file"]').setInputFiles({
		name: 'project.car',
		mimeType: 'application/zip',
		buffer: Buffer.from('PK')
	});
	// the archive holds a project of the workspace: refused, then imported under another name
	await dialog.getByPlaceholder('The name of the project of the archive').fill(projectName);
	page.once('dialog', (confirm) => void confirm.dismiss());
	await dialog.getByRole('button', { name: /Import|Create/ }).click();
	await expect(dialog).toContainText(`A project named ${projectName} already exists`);
	await dialog.getByPlaceholder('The name of the project of the archive').fill('CarCopy');
	await dialog.getByRole('button', { name: /Import|Create/ }).click();
	await expect(dialog).toBeHidden();
	expect(
		importArchiveRequests.map((params) => [params.get('projectName'), params.get('overwrite')])
	).toEqual([
		[projectName, 'false'],
		['CarCopy', 'false']
	]);
});

test('studio vibe profile opens the local Assistant once the engine has loaded its stack', async ({
	page
}) => {
	const installed = { installed: true, version: '1.6.0' };
	const assistantStack = {
		state: 'loading',
		loadingReads: 3,
		desktop: true,
		studioVersion: '8.5.0_beta',
		installs: [],
		projects: {
			lib_ConvertigoAssistant: installed,
			lib_ConvertigoMCP: installed,
			lib_ConvertigoAgentBridge: installed
		}
	};
	await mockStudioServices(page, { assistant: true, noProjects: true, assistantStack });
	await page.route('https://assistant.convertigo.com/**', (route) =>
		route.fulfill({ status: 200, contentType: 'text/html', body: '<main>Hosted Assistant</main>' })
	);
	await page.goto('/studio/');
	await page.getByRole('radio', { name: 'Vibe' }).click();
	// as the Eclipse Studio: the stack read again until it is ready, then the local Assistant
	await expect(page.locator('iframe[title="Convertigo Assistant"]')).toHaveAttribute(
		'src',
		/DisplayObjects\/mobile\/path-to-xfirst\/:threadid\?.*localAgentStackAvailable=true/,
		{ timeout: 15000 }
	);
});

test('studio deploys to a server of its PSC with the credentials the engine keeps, as Eclipse', async ({
	page
}) => {
	/** @type {URLSearchParams[]} */
	const deployRequests = [];
	const registration = {
		desktop: true,
		registered: true,
		owner: 'me@example.com',
		saves: [],
		deployServers: [
			{ index: 1, server: 'cloud.example.com/convertigo', https: true, user: 'me@example.com' }
		]
	};
	await mockStudioServices(page, { registration, deployRequests });
	await page.goto('/studio/');
	await selectTreeNode(page, projectName);
	await page.getByRole('button', { name: `Actions for ${projectName}` }).click();
	await page.getByRole('menuitem', { name: 'Deploy to a server…' }).click();
	await page.locator('form button[type="submit"]').last().click();
	const dialog = page.getByRole('dialog', { name: `Deploy ${projectName}` });
	await expect(dialog.getByRole('combobox')).toHaveValue('1');
	await expect(dialog).toContainText('cloud.example.com/convertigo (from the PSC)');
	await expect(dialog.getByLabel('Password')).toHaveCount(0);
	await dialog.getByRole('button', { name: 'Deploy' }).click();
	await expect(dialog).toContainText(`${projectName} is deployed on cloud.example.com/convertigo.`);
	expect(deployRequests.map((params) => [params.get('pscServer'), params.get('password')])).toEqual(
		[['1', null]]
	);
});

test('studio follows the steps of a deployment, shows its error and starts the next one clean', async ({
	page
}) => {
	const registration = {
		desktop: true,
		registered: true,
		owner: 'me@example.com',
		saves: [],
		deployServers: [
			{ index: 1, server: 'cloud.example.com/convertigo', https: true, user: 'me@example.com' }
		]
	};
	await mockStudioServices(page, { registration });
	/** @type {(value?: unknown) => void} */
	let release = () => {};
	const held = new Promise((resolve) => (release = resolve));
	let deployments = 0;
	await page.route('**/admin/services/studio.project.Deploy*', async (route) => {
		const params = new URLSearchParams(route.request().postData() ?? '');
		const answer = (/** @type {object} */ body) =>
			route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) });
		if (params.get('status') === 'true') {
			return answer({
				deploying: true,
				state: 'running',
				project: 'Shared',
				text: 'Deploying on the Convertigo server: 1 of 2 project(s) deployed, Shared in progress\u2026'
			});
		}
		if (++deployments === 1) {
			await held;
			// as the engine answers a failed deployment
			return route.fulfill({
				status: 500,
				contentType: 'text/xml',
				body: '<?xml version="1.0" encoding="UTF-8"?><error><message>The deployment of the project failed:\n- Shared: deployed\n- Other: failed</message><exception>com.twinsoft.convertigo.engine.admin.services.ServiceException</exception><stacktrace><![CDATA[com.twinsoft.convertigo.engine.admin.services.ServiceException: The deployment of the project failed]]></stacktrace></error>'
			});
		}
		return answer({ done: true, dashboard: 'https://cloud.example.com/convertigo/dashboard/' });
	});
	await page.goto('/studio/');
	await selectTreeNode(page, projectName);
	await page.getByRole('button', { name: `Actions for ${projectName}` }).click();
	await page.getByRole('menuitem', { name: 'Deploy to a server…' }).click();
	await page.locator('form button[type="submit"]').last().click();
	const dialog = page.getByRole('dialog', { name: `Deploy ${projectName}` });
	await dialog.getByRole('button', { name: 'Deploy' }).click();
	await expect(dialog.getByRole('status')).toHaveText(
		'Deploying on the Convertigo server: 1 of 2 project(s) deployed, Shared in progress\u2026'
	);
	release();
	const alert = dialog.getByRole('alert');
	await expect(alert).toHaveText(
		'The deployment of the project failed: - Shared: deployed - Other: failed'
	);
	// one line per project, as the engine tells them
	expect(await alert.innerText()).toBe(
		'The deployment of the project failed:\n- Shared: deployed\n- Other: failed'
	);
	// no window of the common errors over the dialog
	await expect(page.getByText('ServiceException')).toHaveCount(0);
	await expect(dialog.getByRole('status')).toHaveCount(0);
	await dialog.getByRole('button', { name: 'Deploy' }).click();
	await expect(dialog).toContainText(`${projectName} is deployed on cloud.example.com/convertigo.`);
});

test('studio leaves a deployment for the login when its own session is lost', async ({ page }) => {
	await mockStudioServices(page, {
		registration: {
			desktop: true,
			registered: true,
			owner: 'me@example.com',
			saves: [],
			deployServers: [
				{ index: 1, server: 'cloud.example.com/convertigo', https: true, user: 'me@example.com' }
			]
		}
	});
	let expired = false;
	await page.route('**/admin/services/engine.CheckAuthentication*', (route) =>
		expired ? route.fulfill({ json: { admin: { authenticated: false } } }) : route.fallback()
	);
	await page.route('**/admin/services/studio.project.Deploy*', (route) => {
		if (new URLSearchParams(route.request().postData() ?? '').get('status') === 'true') {
			return route.fulfill({ json: { deploying: true, state: 'running' } });
		}
		// as the engine answers a request of an expired session
		return route.fulfill({
			status: 500,
			contentType: 'text/xml',
			body: '<error><message>Authentication failure: no role defined</message></error>'
		});
	});
	await page.goto('/studio/');
	await selectTreeNode(page, projectName);
	await page.getByRole('button', { name: `Actions for ${projectName}` }).click();
	await page.getByRole('menuitem', { name: 'Deploy to a server…' }).click();
	await page.locator('form button[type="submit"]').last().click();
	const dialog = page.getByRole('dialog', { name: `Deploy ${projectName}` });
	expired = true;
	await dialog.getByRole('button', { name: 'Deploy' }).click();
	await expect(page).toHaveURL(/\/login\//);
});

test('studio copies objects to the system clipboard and pastes the ones of another Studio', async ({
	page
}) => {
	const state = createStudioState();
	/** @type {URLSearchParams[]} */
	const pasteRequests = [];
	await mockStudioServices(page, { state, pasteRequests });
	// an in-memory clipboard, which leaves the clipboard of the system as it is
	await page.addInitScript(() => {
		const clipboard = {
			text: '',
			async readText() {
				return clipboard.text;
			},
			async writeText(/** @type {string} */ text) {
				clipboard.text = text;
			},
			async write(/** @type {any[]} */ items) {
				const blob = await items[0].getType('text/plain');
				clipboard.text = await blob.text();
			}
		};
		Object.defineProperty(navigator, 'clipboard', { value: clipboard, configurable: true });
		/** @type {any} */ (window).testClipboard = clipboard;
	});
	await page.goto('/studio/');

	await expandTreeNode(page, projectName);
	await expandTreeNode(page, `${projectName}:sq`);
	await selectTreeNode(page, sequenceId);
	await page.getByRole('button', { name: `Actions for ${sequenceName}` }).click();
	await page.getByRole('menuitem', { name: 'Copy', exact: true }).click();
	await expect
		.poll(() => page.evaluate(() => /** @type {any} */ (window).testClipboard.text))
		.toContain('<convertigo clipboard="copy">');

	// the objects another Studio copied, pasted with Ctrl or ⌘ V from the paste event
	const eclipseCopy =
		'<?xml version="1.0" encoding="ISO-8859-1"?>\n<convertigo-clipboard><sequence name="Copied"/></convertigo-clipboard>';
	await page.evaluate((text) => {
		const target = /** @type {HTMLElement} */ (document.activeElement);
		const mod = /Mac/.test(navigator.platform) ? { metaKey: true } : { ctrlKey: true };
		target.dispatchEvent(new KeyboardEvent('keydown', { key: 'v', bubbles: true, ...mod }));
		const clipboardData = new DataTransfer();
		clipboardData.setData('text/plain', text);
		target.dispatchEvent(new ClipboardEvent('paste', { clipboardData, bubbles: true }));
	}, eclipseCopy);
	await expect.poll(() => pasteRequests.length).toBe(1);
	expect(pasteRequests[0].get('xml')).toBe(eclipseCopy);
	expect(pasteRequests[0].get('target')).toBe(sequenceId);

	// the menu reads the system clipboard, and other text leaves the copy of this Studio
	await page.evaluate(() => {
		/** @type {any} */ (window).testClipboard.text = 'some text';
	});
	/** @type {string[]} */
	const questions = [];
	page.on('dialog', (dialog) => {
		questions.push(dialog.message());
		void dialog.dismiss();
	});
	await page.getByRole('button', { name: `Actions for ${sequenceName}` }).click();
	await page.getByRole('menuitem', { name: 'Paste' }).click();
	await expect.poll(() => pasteRequests.length).toBe(2);
	expect(pasteRequests[1].get('xml')).toContain('<convertigo clipboard="copy">');
	// a sequence never holds another one: its copy goes next to it, without a question
	expect(questions).toEqual([]);
});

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
	// read and clicked at once in the page: the Studio opens by itself the branches of its selection, and
	// a click sent after such an opening would close the branch again
	await toggle.evaluate((/** @type {HTMLElement} */ node) => {
		if (!node.classList.contains('studio-tree-node__toggle-button--open')) node.click();
	});
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string | RegExp} name
 */
/**
 * Samples, at each frame of a turn, the angle of the device and what must stay still around it:
 * the room of the preview, the toolbar, and the screen, which keeps its page. The samples come from
 * the page, whose frames may be late on a slow processor; the frames the browser shows while the
 * device turns come from its compositor, by a trace.
 * @param {import('@playwright/test').Page} page
 * @param {'dashboard' | 'studio'} view
 * @param {() => Promise<unknown>} turn the action that turns the device
 * @param {number} [durationMs] how long the device is watched from its first move
 */
async function watchTurn(page, view, turn, durationMs = 1200) {
	const browser = /** @type {import('@playwright/test').Browser} */ (page.context().browser());
	await browser.startTracing(page, {
		categories: ['disabled-by-default-devtools.timeline.frame']
	});
	const sampling = sampleTurn(page, view, durationMs);
	await turn();
	const samples = await sampling;
	const trace = JSON.parse((await browser.stopTracing()).toString());
	/** @type {{ name: string, ph: string, ts: number, args?: any }[]} */
	const events = trace.traceEvents ?? trace;
	const frames = events
		.filter(
			({ name, ph, args }) =>
				name === 'PipelineReporter' && ph === 'b' && args?.frame_reporter?.has_compositor_animation
		)
		.map(({ ts, args }) => ({ time: ts / 1000, state: args.frame_reporter.state }));
	return { samples, frames };
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {'dashboard' | 'studio'} view
 * @param {number} durationMs
 */
async function sampleTurn(page, view, durationMs) {
	return page.evaluate(
		async ({ view, durationMs }) => {
			const dashboard = view === 'dashboard';
			const html = (/** @type {Element | null | undefined} */ element) =>
				/** @type {HTMLElement} */ (element);
			const screen = /** @type {HTMLIFrameElement} */ (
				document.querySelector(
					dashboard ? 'main iframe[title$=" Preview"]' : '.studio-preview__frame'
				)
			);
			const device = html(
				dashboard ? screen.parentElement : screen.closest('.studio-preview__stage--framed')
			);
			const room = html(
				dashboard
					? device.parentElement?.parentElement
					: screen.closest('.studio-preview__viewport')
			);
			const zone = html(room.parentElement);
			const neighbours = (
				dashboard
					? [document.querySelector('main input[placeholder="URL"]'), room.closest('main')]
					: [
							document.querySelector('.studio-preview__address'),
							document.querySelector('[aria-label="Choose preview device"]')
						]
			).map(html);
			let loads = 0;
			screen.addEventListener('load', () => loads++);
			const box = (/** @type {Element} */ element) => {
				const { left, top, width, height } = element.getBoundingClientRect();
				return [left, top, width, height].map((value) => Math.round(value * 10) / 10);
			};
			const samples = [];
			const start = performance.now();
			// from its first move: a slow machine may take longer than the turn itself to answer the click
			let moved = 0;
			for (;;) {
				const [a, b] = new DOMMatrix(getComputedStyle(device).transform).toFloat64Array();
				const angle = (Math.atan2(b, a) * 180) / Math.PI;
				if (!moved && samples.length && Math.abs(angle - samples[0].angle) > 0.01) {
					moved = performance.now();
				}
				samples.push({
					time: Math.round(performance.now() - start),
					angle,
					device: box(device),
					room: box(room),
					zone: box(zone),
					neighbours: neighbours.map(box),
					screen: [screen.offsetWidth, screen.offsetHeight],
					page: screen.contentWindow?.innerWidth ?? 0,
					sameScreen: screen.isConnected && document.contains(screen),
					attached: [screen, device, room, zone, ...neighbours].every(
						(element) => element.isConnected
					),
					scrollbar: innerWidth - document.documentElement.clientWidth,
					loads
				});
				// tested after a sample: a page held to the end of the watch still tells where the device is
				if (performance.now() - (moved || start) >= (moved ? durationMs : 10000)) break;
				await new Promise((resolve) => requestAnimationFrame(resolve));
			}
			return samples;
		},
		{ view, durationMs }
	);
}

/**
 * A quarter turn by the transform of the device alone: it slows down to its end without going past
 * it; the room and the toolbar stay still and in the page, nothing is mounted again, the device
 * stays whole in its room at every frame, and its screen keeps its page and changes its size once.
 * @param {Awaited<ReturnType<typeof watchTurn>>} turn
 * @param {number} end
 */
function expectQuarterTurn({ samples }, end) {
	const [first] = samples;
	for (const sample of samples) {
		expect(sample.attached).toBe(true);
		expect(sample.sameScreen).toBe(true);
		expect(sample.zone).toEqual(first.zone);
		expect(sample.room).toEqual(first.room);
		expect(sample.neighbours).toEqual(first.neighbours);
		expect(sample.scrollbar).toBe(first.scrollbar);
		expect(sample.loads).toBe(0);
		const [left, top, width, height] = sample.device;
		const [roomLeft, roomTop, roomWidth, roomHeight] = sample.room;
		expect(left).toBeGreaterThanOrEqual(roomLeft - 1);
		expect(top).toBeGreaterThanOrEqual(roomTop - 1);
		expect(left + width).toBeLessThanOrEqual(roomLeft + roomWidth + 1);
		expect(top + height).toBeLessThanOrEqual(roomTop + roomHeight + 1);
	}
	// from the last frame before it moves to the first at its end, always toward its end
	const start = first.angle;
	const moving = samples.findIndex(({ angle }) => Math.abs(angle - start) > 0.01);
	const ended = samples.findIndex(({ angle }) => Math.abs(angle - end) < 0.01);
	expect(moving).toBeGreaterThan(0);
	// at its end at once, unless the page itself was held for as long as a turn
	if (heldFor({ samples }) < TURN_MS) {
		expect(ended).toBeGreaterThan(moving);
	}
	const turn = samples.slice(moving - 1, ended + 1);
	for (let index = 1; index < turn.length; index++) {
		expect(Math.abs(turn[index].angle - end)).toBeLessThanOrEqual(
			Math.abs(turn[index - 1].angle - end) + 0.01
		);
	}
	for (const { angle } of samples.slice(ended)) {
		expect(Math.abs(angle - end)).toBeLessThan(0.01);
	}
	const sizes = new Set(samples.map(({ screen }) => screen.join('x')));
	expect(sizes.size).toBeLessThanOrEqual(2);
	const pages = new Set(samples.map(({ page }) => page));
	expect(pages.size).toBeLessThanOrEqual(2);
}

/**
 * How long the page was held, without a frame of its own, as the device started to move.
 * @param {Pick<Awaited<ReturnType<typeof watchTurn>>, 'samples'>} turn
 */
function heldFor({ samples }) {
	const moving = samples.findIndex(({ angle }) => Math.abs(angle - samples[0].angle) > 0.01);
	return moving > 0 ? samples[moving].time - samples[moving - 1].time : 0;
}

/**
 * What the frames shown by the browser tell against an even turn: one at each refresh, for TURN_MS.
 * A busy machine loses a few of the 24 frames of a turn, in a page with nothing else too; a turn that
 * the page draws itself, or at half the rate, loses many more.
 * @param {Awaited<ReturnType<typeof watchTurn>>} turn
 */
function unevenFrames({ frames }) {
	const shown = frames
		.filter(({ state }) => state === 'STATE_PRESENTED_ALL' || state === 'STATE_PRESENTED_PARTIAL')
		.map(({ time }) => time);
	const lost = shown
		.slice(1)
		.map((time, index) => Math.round(((time - shown[index]) * 60) / 1000) - 1)
		.reduce((sum, frames) => sum + Math.max(0, frames), 0);
	const lasted = Math.round((shown.at(-1) ?? 0) - (shown[0] ?? 0));
	return [
		...(shown.length > 10 ? [] : [`${shown.length} frames shown`]),
		...(lost <= 3 ? [] : [`${lost} frames lost`]),
		...(Math.abs(lasted - TURN_MS) <= 50 ? [] : [`${lasted} ms from the first to the last`])
	];
}

/**
 * Turns a phone to landscape and back, each time as expectQuarterTurn tells. Another program of the
 * machine may keep the browser from showing a frame, or hold the page for the whole turn, so a way is
 * turned again then: one turn of three must be seen and even, where a turn made uneven by the page
 * never is.
 * @param {import('@playwright/test').Page} page
 * @param {'dashboard' | 'studio'} view
 * @param {() => Promise<unknown>} rotate
 * @param {(landscape: boolean) => Promise<unknown>} settled what is checked after each turn
 */
async function expectTurnAndBack(page, view, rotate, settled) {
	/** @type {Record<string, string[][]>} */
	const uneven = { turning: [], returning: [] };
	const even = (/** @type {string} */ way) => uneven[way].some((told) => !told.length);
	for (let index = 0; index < 3; index++) {
		for (const [way, end] of /** @type {const} */ ([
			['turning', -90],
			['returning', 0]
		])) {
			const turn = await watchTurn(page, view, rotate);
			await keepSamples(`${view}-${way}-${index + 1}.json`, turn);
			expectQuarterTurn(turn, end);
			const held = heldFor(turn);
			uneven[way].push([
				...(held < TURN_MS ? [] : [`the page was held for ${held} ms`]),
				// a machine of the CI draws without a graphics card and cannot show each frame
				...(process.env.CI ? [] : unevenFrames(turn))
			]);
			await settled(end !== 0);
		}
		if (even('turning') && even('returning')) {
			return;
		}
	}
	expect(uneven.turning, 'an even turn to landscape').toContainEqual([]);
	expect(uneven.returning, 'an even turn back').toContainEqual([]);
}

/**
 * A turn with the motion reduced: the device goes to its end at once, by no angle in between.
 * @param {Awaited<ReturnType<typeof watchTurn>>} turn
 * @param {number} end
 */
function expectTurnAtOnce({ samples }, end) {
	const start = samples[0].angle;
	for (const { angle } of samples) {
		expect(Math.min(Math.abs(angle - start), Math.abs(angle - end))).toBeLessThan(0.01);
	}
	expect(Math.abs((samples.at(-1)?.angle ?? Number.NaN) - end)).toBeLessThan(0.01);
}

/**
 * Slows the processor of the page down four times, as on a modest machine.
 * @param {import('@playwright/test').Page} page
 */
async function slowDown(page) {
	const session = await page.context().newCDPSession(page);
	await session.send('Emulation.setCPUThrottlingRate', { rate: 4 });
}

/**
 * Keeps the samples of a turn with the results of the test.
 * @param {string} name
 * @param {unknown} samples
 */
async function keepSamples(name, samples) {
	await writeFile(test.info().outputPath(name), JSON.stringify(samples, null, 1));
}

/**
 * Serves a page that lays out by its width, so a turned screen shows it changes.
 * @param {import('@playwright/test').Page} page
 */
async function serveTurningPage(page) {
	const cards = Array.from(
		{ length: 8 },
		(_, index) =>
			`<div style="height:90px;border-radius:12px;background:hsl(${index * 45} 70% 75%);display:grid;place-items:center;font:600 18px sans-serif">Card ${index + 1}</div>`
	).join('');
	await page.route(/\/DisplayObjects\/mobile\//, (route) =>
		route.fulfill({
			contentType: 'text/html',
			body: `<!doctype html><html><body style="margin:0;font-family:sans-serif;background:#f7f7f9"><header style="padding:48px 16px 12px;background:#1f6feb;color:white;font:600 20px sans-serif">Preview</header><p style="margin:12px 16px">This page lays out by its width.</p><main style="display:grid;grid-template-columns:repeat(auto-fill,minmax(140px,1fr));gap:12px;padding:0 16px">${cards}</main></body></html>`
		})
	);
}

/**
 * The device, fitted, shows whole in its room.
 * @param {import('@playwright/test').Page} page
 * @param {string} selector
 * @param {'dashboard' | 'studio'} view
 */
async function expectShownWhole(page, selector, view) {
	await page.waitForTimeout(1500);
	const { device, room } = await page.evaluate(
		({ selector, view }) => {
			const element = /** @type {HTMLElement} */ (document.querySelector(selector));
			const frame = /** @type {HTMLElement} */ (
				view === 'dashboard' ? element.parentElement : element
			);
			const roomElement = /** @type {HTMLElement} */ (
				view === 'dashboard'
					? frame.parentElement?.parentElement
					: element.closest('.studio-preview__viewport')
			);
			return {
				device: frame.getBoundingClientRect().toJSON(),
				room: roomElement.getBoundingClientRect().toJSON()
			};
		},
		{ selector, view }
	);
	expect(device.width).toBeGreaterThan(50);
	expect(device.left).toBeGreaterThanOrEqual(room.left - 1);
	expect(device.top).toBeGreaterThanOrEqual(room.top - 1);
	expect(device.right).toBeLessThanOrEqual(room.right + 1);
	expect(device.bottom).toBeLessThanOrEqual(room.bottom + 1);
}

/**
 * Serves a page of a project, as /dashboard/<project>/backend/, by its prerendered page /dashboard/_/backend/, as the
 * FallbackFilter of the engine does: the preview server of the tests only has the prerendered pages, so a reload of
 * such a page is not a 404.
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
 * Serves /studio/<object>/ by its prerendered page /studio/_/, as the FallbackFilter of the engine does: the Studio
 * selects its first project and tells it in the address soon after it opens, so a reload asks for such a page.
 * @param {import('@playwright/test').Page} page
 */
async function serveStudioPages(page) {
	await page.route(/\/studio\/(?!_\/)[^/?#]+\/(\?[^#]*)?$/, (route) => {
		if (route.request().resourceType() !== 'document') {
			return route.fallback();
		}
		const url = new URL(route.request().url());
		url.pathname = url.pathname.replace(/\/studio\/[^/]+\/$/, '/studio/_/');
		return route.continue({ url: url.toString() });
	});
}

async function openDashboardBackend(page) {
	await page.goto('/dashboard/');
	await page.getByRole('link', { name: `Open ${projectName} backend`, exact: true }).click();
}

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
 * Serves the Admin events of the engine when a test sends them, as the engine publishes them while the Studio runs.
 * @param {import('@playwright/test').Page} page
 */
async function routeAdminEvents(page) {
	/** @type {any[][]} */
	const queue = [];
	/** @type {((events: any[]) => void)[]} */
	const waiting = [];
	await page.route('**/admin/services/events.Subscribe**', async (route) => {
		/** @type {any[]} */
		const events = await new Promise((resolve) => {
			const batch = queue.shift();
			if (batch) resolve(batch);
			else waiting.push(resolve);
		});
		await route
			.fulfill({
				status: 200,
				headers: {
					'cache-control': 'no-cache',
					'content-type': 'text/event-stream;charset=UTF-8'
				},
				// the stream ends with the events, and the Studio connects again at once for the next ones
				body: `retry: 100\n\n${events
					.map((event) => `id: ${event.id}\ndata: ${JSON.stringify(event)}\n\n`)
					.join('')}`
			})
			.catch(() => {});
	});
	let serial = 0;
	return {
		/** @param {{ topic: string, payload: Record<string, unknown> }[]} events */
		send(...events) {
			const batch = events.map((event) => ({
				id: `test-event-${++serial}`,
				timestamp: Date.now(),
				instance: 'studio-test',
				...event
			}));
			const resolve = waiting.shift();
			if (resolve) resolve(batch);
			else queue.push(batch);
		}
	};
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
 * @param {string} itemName
 * @param {string} targetNodeId
 * @param {number} yRatio
 */
async function dragPaletteItemToTreeNode(page, itemName, targetNodeId, yRatio) {
	await page.evaluate(
		({ itemName, targetNodeId, yRatio }) => {
			const source = Array.from(document.querySelectorAll('.studio-palette__item')).find((node) =>
				node.textContent?.includes(itemName)
			);
			const content = Array.from(
				document.querySelectorAll('button.studio-tree-node__content')
			).find((node) => node.getAttribute('data-node-id') === targetNodeId);
			const target = content?.closest('.studio-tree-node__row');
			if (!(source instanceof HTMLElement) || !(target instanceof HTMLElement)) {
				throw new Error(`Missing palette source "${itemName}" or tree target "${targetNodeId}"`);
			}
			const rect = target.getBoundingClientRect();
			const dataTransfer = new DataTransfer();
			const eventOptions = {
				bubbles: true,
				cancelable: true,
				dataTransfer,
				clientX: rect.left + rect.width / 2,
				clientY: rect.top + rect.height * yRatio
			};
			source.dispatchEvent(new DragEvent('dragstart', eventOptions));
			target.dispatchEvent(new DragEvent('dragenter', eventOptions));
			target.dispatchEvent(new DragEvent('dragover', eventOptions));
			target.dispatchEvent(new DragEvent('drop', eventOptions));
			source.dispatchEvent(new DragEvent('dragend', eventOptions));
		},
		{ itemName, targetNodeId, yRatio }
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
	// a row is taken by its label, as a user does, away from its action button
	const sourceBox = await treeLabelBox(page, sourceNodeId);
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
 * Answers the question of the Studio prompt dialog.
 * @param {import('@playwright/test').Page} page
 * @param {string} value
 */
async function answerStudioPrompt(page, value) {
	const dialog = page.locator('[aria-labelledby="studio-prompt-title"]');
	await expect(dialog).toBeVisible();
	await dialog.getByRole('textbox').fill(value);
	await dialog.getByRole('button', { name: 'OK', exact: true }).click();
}

/**
 * @param {import('@playwright/test').Page} page
 * @param {string} nodeId
 */
async function treeLabelBox(page, nodeId) {
	const box = await page
		.locator(`button.studio-tree-node__content[data-node-id="${nodeId}"]`)
		.boundingBox();
	return box ? { x: box.x, y: box.y, width: box.width, height: box.height } : null;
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
 * @param {string[]} ids
 */
async function expectFrontendOrder(page, ids) {
	await expect
		.poll(() =>
			page.evaluate((parentId) => {
				const prefix = `${parentId}.`;
				return Array.from(document.querySelectorAll('button.studio-tree-node__content'))
					.map((node) => node.getAttribute('data-node-id') ?? '')
					.filter((id) => id.startsWith(prefix) && !id.slice(prefix.length).includes('.'))
					.map((id) => id.slice(prefix.length));
			}, frontendStructureId)
		)
		.toEqual(ids);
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
 *  executionRequests?: string[],
 *  contextActions?: string[],
 *  propertyUpdates?: URLSearchParams[],
 *  flowPickerRequests?: URLSearchParams[],
 *  flowPicker?: boolean,
 *  qnameProperty?: boolean,
 *  fontProperty?: boolean,
 *  flagsProperty?: boolean,
 *  namedSourceProperty?: boolean,
 *  lifetimeProperty?: boolean,
 *  referenceProperty?: boolean,
 *  flowPickerProbe?: { remaining: number, requests: number },
 *  assistant?: boolean,
 *  assistantStack?: any,
 *  registration?: any,
 *  removeProjectRequests?: URLSearchParams[],
 *  marketplaceRequests?: URLSearchParams[],
 *  undefinedSymbols?: Record<string, string[]>,
 *  missingProjects?: string[],
 *  importArchiveRequests?: URLSearchParams[],
 *  deployRequests?: URLSearchParams[],
 *  paletteProbe?: { remaining: number, requests: number },
 *  frontendRefreshDelayMs?: number,
 *  noProjects?: boolean,
 *  projects?: string[],
 *  closeRequests?: URLSearchParams[],
 *  pasteRequests?: URLSearchParams[],
 *  authoringTargets?: Record<string, string>,
 *  authoringReferences?: Record<string, string>,
 *  addRequests?: URLSearchParams[],
 *  removeRequests?: URLSearchParams[],
 *  adminEvents?: Array<{id: string, topic: string, timestamp: number, instance: string, payload: Record<string, unknown>}>
 * }} [options]
 */
async function mockStudioServices(page, options = {}) {
	await serveStudioPages(page);
	await page.route('**/admin/services/**', async (route) => {
		const request = route.request();
		const service = serviceName(request.url());
		if (service === 'events.Subscribe') {
			await route.fulfill({
				status: 200,
				headers: {
					'cache-control': 'no-cache',
					'content-type': 'text/event-stream;charset=UTF-8',
					'x-xsrf-token': 'studio-test-token'
				},
				body: [
					{
						id: 'studio-test-ready',
						topic: 'admin.ready',
						timestamp: 1,
						instance: 'studio-test',
						payload: { topics: ['projects.changed', 'admin.resync.required'] }
					},
					...(options.adminEvents ?? [])
				]
					.map((event) => `id: ${event.id}\ndata: ${JSON.stringify(event)}\n\n`)
					.join('')
			});
			return;
		}
		const params = new URLSearchParams(request.postData() ?? '');
		// the fields of a request with files go in its URL, as call() sends them
		for (const [key, value] of new URL(request.url()).searchParams) {
			if (!params.has(key)) {
				params.set(key, value);
			}
		}
		if (service === 'studio.palette.Get' && options.paletteProbe) {
			options.paletteProbe.requests += 1;
			if (options.paletteProbe.remaining > 0) {
				options.paletteProbe.remaining -= 1;
				await route.fulfill({
					status: 503,
					headers: {
						'content-type': 'application/json',
						'x-xsrf-token': 'studio-test-token'
					},
					body: JSON.stringify({ isError: true, error: 'Temporary palette failure' })
				});
				return;
			}
		}
		if (service === 'studio.flowpicker.Get' && options.flowPickerProbe) {
			options.flowPickerProbe.requests += 1;
			if (options.flowPickerProbe.remaining > 0) {
				options.flowPickerProbe.remaining -= 1;
				await route.fulfill({
					status: 503,
					headers: {
						'content-type': 'application/json',
						'x-xsrf-token': 'studio-test-token'
					},
					body: JSON.stringify({ isError: true, error: 'Temporary Flow picker failure' })
				});
				return;
			}
		}
		const body = responseForService(service, params, options);
		if (
			service === 'studio.treeview.Get' &&
			options.frontendRefreshDelayMs &&
			params.get('id') === frontendStructureId &&
			options.state?.frontendNodes.some((node) => node.id === 'text1')
		) {
			await new Promise((resolve) => setTimeout(resolve, options.frontendRefreshDelayMs));
		}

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

	await page.route(`**/projects/${projectName}/DisplayObjects/mobile/index.html`, async (route) => {
		await route.fulfill({
			status: 200,
			contentType: 'text/html',
			body: '<!doctype html><html><body><main>Prod preview</main></body></html>'
		});
	});

	if (options.assistant) {
		await page.route(
			'**/projects/lib_ConvertigoAssistant/DisplayObjects/mobile/**',
			async (route) => {
				await route.fulfill({
					status: 200,
					contentType: 'text/html',
					body: `<!doctype html>
					<html><body>
						<main data-testid="assistant-context">Waiting for Studio context</main>
						<script>
							const output = document.querySelector('[data-testid="assistant-context"]');
							const queryProject = new URLSearchParams(location.search).get('targetProject') || '';
							output.dataset.queryProject = queryProject || 'No project';
							let studioContext = { projectContext: queryProject };
							window.addEventListener('message', (event) => {
								const message = event.data || {};
								if (message.type === 'lib_ConvertigoAssistant.context') {
									const context = message.payload || {};
									studioContext = context;
									output.dataset.assistantRuntime = context.assistantRuntime || '';
									output.dataset.agentBridgeAvailable = String(context.agentBridgeAvailable ?? '');
									output.dataset.agentProfile = context.agentProfile || '';
									output.textContent = (context.projectContext || 'No project') + ' · ' + context.assistantSurface;
								}
								if (message.type === 'select') {
									studioContext = message;
									output.textContent = (message.projectName || 'No project') + ' · ' + message.assistantSurface;
								}
								if (message.type === 'init') {
									output.dataset.initialProject = studioContext.projectContext || 'No project';
									output.dataset.serverAgent = new URLSearchParams(location.search).get('serverAgent') || '';
								}
							});
							window.parent.postMessage({ type: 'lib_ConvertigoAssistant.context.request' }, location.origin);
						</script>
					</body></html>`
				});
			}
		);
	}

	await page.route('**/convertigo/gw/studio-test-ticket/**', async (route) => {
		await route.fulfill({
			status: 200,
			contentType: 'text/html',
			body: '<!doctype html><html><body><main>Dev preview</main></body></html>'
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
 *  executionRequests?: string[],
 *  contextActions?: string[],
 *  propertyUpdates?: URLSearchParams[],
 *  flowPickerRequests?: URLSearchParams[],
 *  flowPicker?: boolean,
 *  qnameProperty?: boolean,
 *  fontProperty?: boolean,
 *  flagsProperty?: boolean,
 *  namedSourceProperty?: boolean,
 *  lifetimeProperty?: boolean,
 *  referenceProperty?: boolean,
 *  flowPickerProbe?: { remaining: number, requests: number },
 *  assistant?: boolean,
 *  assistantStack?: any,
 *  registration?: any,
 *  removeProjectRequests?: URLSearchParams[],
 *  marketplaceRequests?: URLSearchParams[],
 *  undefinedSymbols?: Record<string, string[]>,
 *  missingProjects?: string[],
 *  importArchiveRequests?: URLSearchParams[],
 *  deployRequests?: URLSearchParams[],
 *  paletteProbe?: { remaining: number, requests: number },
 *  frontendRefreshDelayMs?: number,
 *  noProjects?: boolean,
 *  projects?: string[],
 *  closeRequests?: URLSearchParams[],
 *  pasteRequests?: URLSearchParams[],
 *  authoringTargets?: Record<string, string>,
 *  authoringReferences?: Record<string, string>,
 *  addRequests?: URLSearchParams[],
 *  removeRequests?: URLSearchParams[]
 * }} [options]
 */
function responseForService(service, params, options = {}) {
	const state = options.state ?? createStudioState();
	switch (service) {
		case 'studio.assistant.Stack': {
			const stack = options.assistantStack;
			if (!stack) {
				return {};
			}
			// a stack the engine loads: ready after some reads
			if (stack.state === 'loading' && --stack.loadingReads <= 0) {
				stack.state = 'ready';
			}
			if (params.get('action') === 'manifest') {
				return {
					manifest: { channel: params.get('channel'), projects: stack.manifest ?? [] },
					projects: stack.projects,
					state: stack.state,
					updateAllowed: true
				};
			}
			if (params.get('action') === 'install') {
				stack.installs.push(params.get('name'));
				const name = params.get('name') ?? '';
				const released = (stack.manifest ?? []).find(
					(/** @type {any} */ project) => project.name === name
				);
				stack.projects[name] = { installed: true, version: released?.version ?? '1.0' };
				const names = ['lib_ConvertigoAssistant', 'lib_ConvertigoMCP', 'lib_ConvertigoAgentBridge'];
				stack.state = names.every((name) => stack.projects[name]?.installed) ? 'ready' : 'missing';
			}
			return {
				projects: stack.projects,
				state: stack.state,
				updateAllowed: true,
				desktop: stack.desktop === true,
				studioVersion: stack.studioVersion
			};
		}
		case 'studio.registration.Psc': {
			const psc = options.registration;
			if (!psc) {
				return {};
			}
			const state = () => ({
				desktop: psc.desktop,
				registered: psc.registered,
				...(psc.owner ? { owner: psc.owner, servers: [] } : {}),
				...(psc.deployServers ? { deployServers: psc.deployServers } : {})
			});
			if (params.get('action') === 'save') {
				psc.saves.push(params.get('psc'));
				if (params.get('psc') !== 'valid-psc') {
					return { invalid: 'Invalid PSC (unable to decipher)!', ...state() };
				}
				psc.registered = true;
				psc.owner = 'owner@example.com';
				return { saved: true, ...state() };
			}
			return state();
		}
		case 'engine.JsonMonitor':
			return {
				engineState: true,
				startTime: 1,
				time: Date.now(),
				memoryUsed: 16,
				memoryTotal: 64,
				memoryMaximal: 128,
				threads: 1,
				contexts: 0,
				requests: 0,
				sessionMaxCV: 10,
				sessions: 1,
				availableSessions: 9
			};
		case 'engine.GetEnvironmentVariablesJson':
			return { variables: [] };
		case 'engine.CheckAuthentication':
			return {
				admin: {
					authenticated: true,
					webStudio: true,
					serverBuild: true,
					user: 'admin',
					roles: { role: (options.roles ?? ['WEB_ADMIN']).map((name) => ({ name })) },
					ts: Date.now(),
					tz: 'Europe/Paris'
				}
			};
		case 'engine.JsonStatus':
			return { product: 'Synthetic engine', cloud: false };
		case 'projects.List':
			return {
				admin: {
					projects: {
						project: options.noProjects
							? []
							: (options.projects ?? [projectName])
									.filter((name) => !state.closedProjects?.includes(name))
									.map((name) => ({
										name,
										comment: '',
										ref: ['lib_flow_engine']
									}))
					}
				}
			};
		case 'projects.GetTestPlatform':
			return testPlatformResponse(state);
		case 'studio.treeview.Get':
			if (state.closedProjects && !params.has('id') && !params.has('ids')) {
				// the projects of the workspace, closed or not
				const closed = state.closedProjects;
				return {
					children: (options.projects ?? [projectName]).map((name) => ({
						id: name,
						children: !closed.includes(name),
						...(closed.includes(name) ? { closed: true } : {})
					}))
				};
			}
			return options.noProjects ? { children: [] } : treeviewResponse(params, state);
		case 'projects.ImportURL':
			options.marketplaceRequests?.push(params);
			return {
				admin: {
					success: `The project '${(params.get('url') ?? '').split('=')[0]}' has been imported`
				}
			};
		case 'studio.git.SourceControl':
			options.marketplaceRequests?.push(params);
			return { done: true };
		case 'projects.GetUndefinedSymbols':
			return {
				admin: {
					undefined_symbols: {
						symbol: options.undefinedSymbols?.[params.get('projectName') ?? ''] ?? []
					}
				}
			};
		case 'studio.project.DeclareSymbols':
			options.marketplaceRequests?.push(params);
			return { symbols: JSON.parse(params.get('symbols') ?? '[]') };
		case 'studio.project.ImportArchive': {
			options.importArchiveRequests?.push(params);
			const name = params.get('projectName') || 'Archived';
			if (params.get('overwrite') !== 'true' && name === projectName) {
				return { exists: true, projectName: name };
			}
			return { done: true, project: name, projectName: name };
		}
		case 'studio.project.ArchiveOptions':
			return { options: [], version: '1.0' };
		case 'studio.project.Deploy':
			if (params.get('status') === 'true') {
				return { deploying: false };
			}
			options.deployRequests?.push(params);
			return { done: true, dashboard: 'https://cloud.example.com/convertigo/dashboard/' };
		case 'studio.project.MissingReferences':
			return { references: [], projects: options.missingProjects ?? [] };
		case 'projects.CheckDependencies':
			options.marketplaceRequests?.push(params);
			return { admin: { result: { loaded: 'true' } } };
		case 'studio.project.Remove': {
			options.removeProjectRequests?.push(params);
			const name = params.get('projectName') ?? '';
			const info = {
				projectName: name,
				path: `/workspace/projects/${name}`,
				linked: false,
				git: true
			};
			if (params.get('action') !== 'remove') {
				return info;
			}
			if (params.get('deleteFiles') !== 'true') {
				state.closedProjects = [...new Set([...(state.closedProjects ?? []), name])];
				return { ...info, removed: 'closed' };
			}
			return { ...info, removed: 'deleted' };
		}
		case 'studio.project.Close': {
			options.closeRequests?.push(params);
			const names = JSON.parse(params.get('projects') ?? '[]');
			const open = params.get('open') === 'true';
			const closed = state.closedProjects ?? [];
			state.closedProjects = open
				? closed.filter((name) => !names.includes(name))
				: [...new Set([...closed, ...names])];
			return { done: true, projects: names };
		}
		case 'studio.dbo.Copy':
			return {
				done: true,
				xml: '<?xml version="1.0" encoding="UTF-8"?>\n<convertigo clipboard="copy"><sequence/></convertigo>',
				text: '<?xml version="1.0" encoding="UTF-8"?>\n<convertigo clipboard="copy"><sequence/></convertigo>'
			};
		case 'studio.dbo.Paste':
			options.pasteRequests?.push(params);
			return { done: false, ids: [], error: 'Pasted in the test' };
		case 'studio.source.Files':
			return filesResponse(params, state);
		case 'studio.treeview.Authoring': {
			// the address of a text of the page follows its place, its id does not
			const selected = params.get('id') ?? '';
			if (selected.startsWith(`${frontendStructureId}.`)) {
				const nodeId = selected.slice(frontendStructureId.length + 1);
				const index = state.frontendNodes.findIndex((node) => node.id === nodeId);
				return index < 0
					? {}
					: {
							id: selected,
							reference: {
								nodeId,
								sourceRelativePath: 'model/StudioProject/src/routes/+page.flow.svelte',
								sourceMutationPath: `frontAst.nodes[${index}]`
							}
						};
			}
			const project = params.get('project') ?? '';
			const sourcePath = params.get('sourcePath') ?? '';
			const reference = params.has('reference') ? parseServiceJson(params.get('reference')) : null;
			const id = reference
				? options.authoringReferences?.[reference.nodeId]
				: options.authoringTargets?.[`${project}:${sourcePath}`];
			return id ? { id } : {};
		}
		case 'studio.treeview.ContextMenu':
			return contextMenuResponse(params, state);
		case 'studio.treeview.ContextAction':
			return contextActionResponse(params, state, options.contextActions);
		case 'studio.dbo.Accept':
			return acceptDboResponse(params);
		case 'studio.dbo.Add':
			options.addRequests?.push(params);
			return addDboResponse(params, state);
		case 'studio.dbo.Move':
			return moveDboResponse(params, state);
		case 'studio.dbo.Rename':
			return renameDboResponse(params, state);
		case 'studio.dbo.Remove':
			options.removeRequests?.push(params);
			return removeDboResponse(params, state);
		case 'studio.palette.Get':
			return paletteResponse(params);
		case 'studio.properties.Get':
			if (options.flowPicker && params.get('id') === frontendBuilderId) {
				return flowPropertiesResponse();
			}
			return {
				properties: {
					comment: {
						displayName: 'Comment',
						value: '',
						originalValue: '',
						type: 'java.lang.String',
						isMultiline: true
					},
					...(options.referenceProperty
						? {
								'Project name and remote URL': {
									name: 'projectName',
									displayName: 'Project name and remote URL',
									category: 'Base properties',
									class: 'java.lang.String',
									kind: 'dbo',
									projectReference: true,
									value: 'lib_OAuth'
								}
							}
						: {}),
					...(options.lifetimeProperty
						? {
								'Response lifetime': {
									name: 'responseExpiryDate',
									displayName: 'Response lifetime',
									category: 'Base properties',
									class: 'java.lang.String',
									kind: 'dbo',
									value: 'absolute,3600'
								}
							}
						: {}),
					...(options.namedSourceProperty
						? {
								'Target requestable': {
									name: 'targetRequestable',
									displayName: 'Target requestable',
									category: 'Base properties',
									class: 'java.lang.String',
									kind: 'dbo',
									namedSource: true,
									value: 'StudioProject.TestSequence'
								}
							}
						: {}),
					...(options.flagsProperty
						? {
								Visibility: {
									name: 'visibility',
									displayName: 'Visibility',
									category: 'Base properties',
									class: 'java.lang.Integer',
									kind: 'dbo',
									value: '1',
									flags: [
										{ label: 'Mask in the log files', mask: 1 },
										{ label: 'Mask in the Studio', mask: 2 }
									]
								}
							}
						: {}),
					...(options.fontProperty
						? {
								Definition: {
									name: 'fontSource',
									displayName: 'Definition',
									category: 'Base properties',
									class: 'xmlizable',
									kind: 'dbo',
									font: true,
									value: '{}'
								}
							}
						: {}),
					...(options.qnameProperty
						? {
								'Schema type': {
									name: 'xmlComplexTypeAffectation',
									displayName: 'Schema type',
									category: 'Base properties',
									class: 'xmlizable',
									kind: 'dbo',
									qname: 'complexType',
									value: ''
								}
							}
						: {})
				}
			};
		case 'studio.properties.NamedSources':
			return {
				items: [
					{
						name: 'StudioProject.TestSequence',
						label: 'TestSequence',
						type: 'GenericSequence',
						project: 'StudioProject'
					},
					{
						name: 'StudioProject.Books.getBook',
						label: 'getBook',
						type: 'JsonHttpTransaction',
						project: 'StudioProject'
					},
					{ name: 'lib_OAuth.Login', label: 'Login', type: 'GenericSequence', project: 'lib_OAuth' }
				]
			};
		case 'studio.ngxbuilder.Fonts':
			if (params.get('font')) {
				return { font: { id: params.get('font'), variants: {}, unicodeRange: {} } };
			}
			return {
				fonts: [
					{
						id: 'abel',
						family: 'Abel',
						category: 'sans-serif',
						weights: [400],
						styles: ['normal'],
						subsets: ['latin'],
						defSubset: 'latin'
					},
					{
						id: 'ibm-plex-sans',
						family: 'IBM Plex Sans',
						category: 'sans-serif',
						weights: [100, 400, 700],
						styles: ['italic', 'normal'],
						subsets: ['cyrillic', 'latin'],
						defSubset: 'latin'
					}
				]
			};
		case 'studio.properties.QNames':
			return {
				kind: 'complexType',
				namespace: 'http://studio/project',
				items: [
					{
						qname: '{http://studio/project}personType',
						namespace: 'http://studio/project',
						name: 'personType',
						kind: 'complexType',
						dynamic: true,
						readOnly: false
					},
					{
						qname: '{http://studio/project}ConvertigoError',
						namespace: 'http://studio/project',
						name: 'ConvertigoError',
						kind: 'complexType',
						dynamic: false,
						readOnly: false
					}
				]
			};
		case 'studio.flowpicker.Get':
			options.flowPickerRequests?.push(new URLSearchParams(params));
			return flowPickerResponse();
		case 'studio.properties.Set':
			options.propertyUpdates?.push(new URLSearchParams(params));
			return { done: true, id: params.get('id'), state: 'success' };
		default:
			return {};
	}
}

function flowPropertiesResponse() {
	return {
		id: frontendBuilderId,
		properties: {
			Summary: {
				displayName: 'Summary',
				category: 'Information',
				value: 'Svelte builder'
			},
			text: {
				name: 'text',
				displayName: 'Text',
				category: 'Base properties',
				shortDescription: 'Visible text rendered by the component.',
				editorClass: 'flow-binding-editor',
				flowKind: 'binding',
				flowType: 'binding',
				value: JSON.stringify({ mode: 'literal', value: 'Fresh Flow chart benchmark' })
			},
			classes: {
				name: 'classes',
				displayName: 'Classes',
				category: 'Base properties',
				shortDescription: 'Application CSS class names.',
				editorClass: 'flow-binding-editor',
				flowKind: 'binding',
				flowType: 'string',
				value: ''
			},
			loading: {
				name: 'loading',
				displayName: 'Loading',
				category: 'Base properties',
				class: 'java.lang.Boolean',
				editorClass: 'flow-value-editor',
				flowKind: 'value',
				flowType: 'boolean',
				value: false
			},
			$$disabled: {
				name: '$$disabled',
				displayName: 'Is active',
				category: 'Base properties',
				class: 'java.lang.Boolean',
				editorClass: 'flow-boolean-editor',
				flowKind: 'boolean',
				flowType: 'boolean',
				value: true
			},
			$$comment: {
				name: '$$comment',
				displayName: 'Comment',
				category: 'Base properties',
				class: 'java.lang.String',
				editorClass: 'flow-text-editor',
				flowKind: 'text',
				flowType: 'string',
				value: ''
			}
		}
	};
}

function flowPickerResponse() {
	const initial = { mode: 'literal', value: 'Fresh Flow chart benchmark' };
	return {
		html: `<!doctype html><html><head><style>:root { --flow-editor-selection-text: white; }</style></head><body><div id="app"></div><script>
		window.flowSetTheme = function (theme) {
			document.documentElement.dataset.flowTheme = theme;
			document.documentElement.style.colorScheme = theme;
		};
		customElements.define('flow-binding-editor', class extends HTMLElement {
			connectedCallback() {
				this.attachShadow({ mode: 'open' }).innerHTML = '<button type="button">Literal</button><button type="button">Source</button><label>Source<select aria-label="Source"><option value="local.points">Local points</option></select></label>';
				this.shadowRoot.querySelector('button:nth-child(2)').onclick = () => { this.mode = 'source'; };
			}
			setState(state) { this.state = state; }
			get value() { return JSON.stringify({ mode: 'source', source: { category: 'local', name: 'points' }, path: [{ kind: 'property', name: 'value' }] }); }
		});
		window.receiveFromJava = function (state) {
			window.flowSetTheme(state.theme || 'dark');
			const app = document.getElementById('app');
			app.innerHTML = '<flow-binding-editor></flow-binding-editor><button type="button" id="apply">Apply</button><output></output>';
			const editor = app.querySelector('flow-binding-editor'); editor.setState(state);
			app.querySelector('#apply').onclick = () => { window.flowEditor.receive(JSON.stringify({ type: 'value', value: editor.value, valid: true })); app.querySelector('output').textContent = 'Applied text'; };
		};
		</script></body></html>`,
		state: {
			mode: 'picker',
			property: 'text',
			virtualPath: 'frontends.svelte.routes.home.structure.heading',
			summary: 'Heading',
			definition: { text: initial },
			info: {
				propertyDefinitions: {
					text: {
						label: 'Text',
						kind: 'binding',
						type: 'binding',
						bindingSources: [{ category: 'local', id: 'local.points', label: 'Local points' }]
					}
				}
			},
			applied: { property: 'text', value: JSON.stringify(initial) }
		},
		requests: {}
	};
}

function createStudioState(overrides = {}) {
	return {
		nextStepIndex: 1,
		devRunning: false,
		contextMenuDevRunning: false,
		nextFrontendIndex: 1,
		frontendNodes: [
			{ id: 'firstText', label: 'First text' },
			{ id: 'secondText', label: 'Second text' }
		],
		otherSequences: /** @type {string[]} */ ([]),
		steps: [
			{ name: 'Init', classname: 'com.twinsoft.convertigo.beans.steps.SimpleStep' },
			{ name: 'return', classname: 'com.twinsoft.convertigo.beans.steps.ReturnStep' }
		],
		files: ['readme.md'],
		/** @type {string[] | undefined} the projects closed in the workspace */
		closedProjects: undefined,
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
	// the frontend texts take no child, as the engine tells from their slots
	if (position === 'inside' && target.startsWith(`${frontendStructureId}.`)) {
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
	if (payload?.data?.type === 'FrontendBlock') {
		const node = { id: `text${state.nextFrontendIndex++}`, label: 'New text' };
		const index = frontendInsertionIndex(state.frontendNodes, target, position);
		state.frontendNodes.splice(index, 0, node);
		return {
			done: true,
			id: `${frontendStructureId}.${node.id}`,
			parentId: frontendStructureId,
			projected: true,
			projectedSourcePath: 'model/StudioProject/src/routes/+page.flow.svelte',
			selectionSourcePath: 'model/StudioProject/src/routes/+page.flow.svelte',
			selectionMutationPath: `frontAst.nodes[${index}]`,
			selectionId: node.id
		};
	}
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
	const frontendSourceId = payload?.data?.id ?? '';
	if (frontendSourceId.startsWith(`${frontendStructureId}.`)) {
		const sourceId = frontendSourceId.slice(frontendStructureId.length + 1);
		const sourceIndex = state.frontendNodes.findIndex((node) => node.id === sourceId);
		if (sourceIndex < 0) {
			return { done: false };
		}
		const [source] = state.frontendNodes.splice(sourceIndex, 1);
		const index = frontendInsertionIndex(state.frontendNodes, target, position);
		state.frontendNodes.splice(index, 0, source);
		return {
			done: true,
			id: `${frontendStructureId}.${source.id}`,
			parentId: frontendStructureId,
			previousParentId: frontendStructureId,
			projected: true,
			projectedSourcePath: 'model/StudioProject/src/routes/+page.flow.svelte',
			selectionSourcePath: 'model/StudioProject/src/routes/+page.flow.svelte',
			selectionMutationPath: `frontAst.nodes[${index}]`,
			selectionId: source.id
		};
	}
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
				folderNode(`${projectName}:ref`, 'References'),
				treeNode(flowEngineId, 'Engine', 'FlowEngine', { children: true }),
				folderNode(`${projectName}/`, 'Files')
			];
		case `${projectName}/`:
			return [...state.files]
				.sort()
				.map((name) => ({ id: `${projectName}//${name}`, name, label: name, icon: 'file' }));
		case flowEngineId:
			return [
				treeNode(frontendBuilderId, 'Svelte frontend', 'FlowVirtualObject', { children: true })
			];
		case frontendBuilderId:
			return [
				treeNode(frontendStructureId, 'Home structure', 'FlowVirtualObject', { children: true })
			];
		case frontendStructureId:
			return state.frontendNodes.map((node) =>
				treeNode(`${frontendStructureId}.${node.id}`, node.label, 'FlowVirtualObject')
			);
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
function filesResponse(params, state) {
	const name = String(params.get('id')).replace(/^.*\//, '');
	const action = params.get('action');
	if (action === 'newFile') {
		state.files = [...state.files, String(params.get('name'))].sort();
		return { done: true, id: `${projectName}//${params.get('name')}` };
	}
	if (action === 'rename') {
		state.files = state.files.map((file) => (file === name ? String(params.get('name')) : file));
		return { done: true, id: `${projectName}//${params.get('name')}` };
	}
	if (action === 'delete') {
		state.files = state.files.filter((file) => file !== name);
		return { done: true };
	}
	return {};
}

/**
 * @param {URLSearchParams} params
 * @param {ReturnType<typeof createStudioState>} state
 */
function contextMenuResponse(params, state) {
	const id = params.get('id') ?? '';
	const items =
		id === frontendBuilderId
			? [
					contextMenuItem(
						'frontbuilder.svelte.dev.start',
						'Start dev mode',
						'Start Vite behind the Studio gateway.',
						'Svelte dev',
						!state.contextMenuDevRunning
					),
					contextMenuItem(
						'frontbuilder.svelte.dev.stop',
						'Stop dev mode',
						'Stop the Vite dev server.',
						'Svelte dev',
						state.contextMenuDevRunning
					),
					contextMenuItem(
						'frontbuilder.svelte.dev.open',
						'Open dev mode',
						'Open the running Vite dev server.',
						'Svelte dev',
						state.contextMenuDevRunning
					),
					contextMenuItem(
						'frontbuilder.svelte.generate',
						'Update generated source',
						'Regenerate the Svelte sources.',
						'Svelte build'
					),
					contextMenuItem(
						'frontbuilder.svelte.build',
						'Build prod',
						'Build DisplayObjects/mobile.',
						'Svelte build'
					),
					contextMenuItem(
						'frontbuilder.svelte.openBuilt',
						'Open built prod',
						'Open the production frontend.',
						'Svelte build'
					)
				]
			: id.startsWith(`${frontendStructureId}.`)
				? [
						contextMenuItem(
							'flow.node.disable',
							'Disable',
							'Skip this Flow node as if it was absent.',
							'Flow'
						),
						contextMenuItem(
							'frontbuilder.svelte.dev.start',
							'Start dev mode',
							'Start Vite behind the Studio gateway.',
							'Svelte dev'
						)
					]
				: [];
	return {
		id,
		menu: {
			ok: true,
			protocol: 'flow.studio.menu.v1',
			label: 'Flow',
			items
		}
	};
}

/**
 * @param {URLSearchParams} params
 * @param {ReturnType<typeof createStudioState>} state
 * @param {string[]=} contextActions
 */
function contextActionResponse(params, state, contextActions) {
	const id = params.get('id') ?? '';
	const action = parseServiceJson(params.get('action'));
	contextActions?.push(action.id);
	if (action.id === 'frontbuilder.svelte.dev.start') {
		state.devRunning = true;
		state.contextMenuDevRunning = true;
		return {
			id,
			result: {
				ok: true,
				title: 'Svelte dev mode',
				message: 'Svelte dev mode started.',
				openUrl: 'http://localhost:28080/convertigo/gw/studio-test-ticket/'
			}
		};
	}
	if (action.id === 'frontbuilder.svelte.dev.stop') {
		state.devRunning = false;
		state.contextMenuDevRunning = false;
		return {
			id,
			result: {
				ok: true,
				title: 'Svelte dev mode',
				message: 'Svelte dev mode stopped.'
			}
		};
	}
	return {
		id,
		result: {
			ok: true,
			openUrl:
				action.id === 'frontbuilder.svelte.dev.open'
					? 'http://localhost:28080/convertigo/gw/studio-test-ticket/'
					: ''
		}
	};
}

function contextMenuItem(id, label, description, group, enabled = true) {
	return { id, label, description, group, enabled, payload: {}, confirm: '', icon: '' };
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
	if (id.startsWith(`${frontendStructureId}.`)) {
		const index = state.frontendNodes.findIndex(
			(node) => node.id === id.slice(frontendStructureId.length + 1)
		);
		if (index >= 0) {
			state.frontendNodes.splice(index, 1);
		}
		return { done: index >= 0 };
	}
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

function paletteResponse(params) {
	if ((params.get('id') ?? '').startsWith(frontendStructureId)) {
		return {
			categories: [
				{
					name: 'Typography',
					items: [
						{
							type: 'FrontendBlock',
							id: 'frontend:Text',
							name: 'Text',
							classname: 'Text',
							block: 'Text',
							insert: { id: 'text', block: 'Text', props: { text: 'New text' } }
						}
					]
				}
			]
		};
	}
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
 * @param {{ id: string }[]} siblings
 * @param {string} target
 * @param {string} position
 */
function frontendInsertionIndex(siblings, target, position) {
	if (position === 'inside') {
		return siblings.length;
	}
	const targetId = target.startsWith(`${frontendStructureId}.`)
		? target.slice(frontendStructureId.length + 1)
		: '';
	const targetIndex = siblings.findIndex((node) => node.id === targetId);
	if (targetIndex < 0) {
		return siblings.length;
	}
	return position === 'before' || position === 'first' ? targetIndex : targetIndex + 1;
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
 * @param {{ children?: boolean | any[], isSourceContainer?: boolean, taggable?: boolean, tagScope?: string }} [options]
 */
function treeNode(id, label, classname, options = {}) {
	return {
		id,
		name: label,
		label,
		classname,
		taggable: options.taggable ?? (id === projectName || id === sequenceId),
		tagScope:
			options.tagScope ??
			(id === projectName ? 'workspaceProjects' : id === sequenceId ? 'projectObjects' : undefined),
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
