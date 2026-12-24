import { readFileSync } from 'node:fs';
import { describe, expect, it, vi } from 'vitest';
import { SOURCE_CHANGED_ELSEWHERE, storedSourceAction } from './sourceSync.js';

describe('A source of the code editor changed elsewhere', () => {
	it('is shown again by a tab without changes', () => {
		expect(storedSourceAction({ revision: 'a', storedRevision: 'b', dirty: false })).toBe('reload');
		expect(storedSourceAction({ revision: 'a', storedRevision: 'b' })).toBe('reload');
	});

	it('never replaces the changes of a tab, which warns instead', () => {
		expect(storedSourceAction({ revision: 'a', storedRevision: 'b', dirty: true })).toBe('warn');
	});

	it('leaves a tab that shows the stored source as it is, with or without changes', () => {
		expect(storedSourceAction({ revision: 'a', storedRevision: 'a', dirty: false })).toBe('none');
		// the changes of the tab still apply: nothing to tell
		expect(storedSourceAction({ revision: 'a', storedRevision: 'a', dirty: true })).toBe('none');
	});

	it('tells nothing when a revision is not known', () => {
		expect(storedSourceAction({ revision: 'a', storedRevision: '', dirty: false })).toBe('none');
		expect(storedSourceAction({ revision: 'a', dirty: true })).toBe('none');
		expect(storedSourceAction({ revision: '', storedRevision: 'b', dirty: false })).toBe('none');
		expect(storedSourceAction({ storedRevision: 'b', dirty: true })).toBe('none');
	});

	it('is told in one line that names the way out', () => {
		expect(SOURCE_CHANGED_ELSEWHERE).not.toMatch(/\n/);
		expect(SOURCE_CHANGED_ELSEWHERE).toMatch(/changed elsewhere/);
		expect(SOURCE_CHANGED_ELSEWHERE).toMatch(/Apply code will be refused/);
		expect(SOURCE_CHANGED_ELSEWHERE).toMatch(/Cancel/);
	});
});

const panel = readFileSync(new URL('./StudioEditorPanel.svelte', import.meta.url), 'utf8');

// Execute the functions of the panel itself: the checks must cover its wiring, not a copy of it.
function panelFunction(name, env) {
	const start = panel.search(new RegExp(`(async )?function ${name}\\(`));
	const end = panel.indexOf('\n\t}', start) + '\n\t}'.length;
	expect(start).toBeGreaterThan(-1);
	return Function('env', `with (env) { return (${panel.slice(start, end)}); }`)(env);
}

/** @param {any} [stored] the answer of studio.source.Get */
function environment(stored) {
	/** @type {Record<string, any>} */
	const env = { call: vi.fn().mockResolvedValue(stored), storedSourceAction };
	env.showStoredSource = panelFunction('showStoredSource', env);
	env.syncSourceDocument = panelFunction('syncSourceDocument', env);
	return env;
}

/**
 * @param {Record<string, any>} [changes] what the tab holds since
 * @returns {Record<string, any>} a source tab as it was opened, at the revision "a"
 */
function openedTab(changes = {}) {
	return {
		id: 'Project.sq:Sequence',
		sourceDocument: true,
		content: 'old',
		originalValue: 'old',
		revision: 'a',
		language: 'javascript',
		check: null,
		...changes
	};
}

describe('The tab of a source read again by the code editor', () => {
	const changed = { content: 'new', revision: 'b', language: 'javascript', check: { valid: true } };

	it('shows the stored source when it has no changes', async () => {
		const env = environment(changed);
		const tab = openedTab();
		await env.syncSourceDocument(tab, 3);
		expect(env.call).toHaveBeenCalledWith(
			'studio.source.Get',
			{ id: 'Project.sq:Sequence' },
			expect.anything()
		);
		expect(tab).toMatchObject({
			content: 'new',
			originalValue: 'new',
			revision: 'b',
			check: { valid: true },
			sourceSerial: 3,
			changedElsewhere: false
		});
	});

	it('keeps its changes and tells the source changed, until they are cancelled', async () => {
		const env = environment(changed);
		const tab = openedTab({ content: 'typed' });
		await env.syncSourceDocument(tab, 3);
		expect(tab).toMatchObject({
			content: 'typed',
			originalValue: 'old',
			revision: 'a',
			sourceSerial: 3,
			changedElsewhere: true
		});

		// Cancel gives back the text the tab was opened with: the stored source replaces it
		tab.content = tab.originalValue;
		await env.syncSourceDocument(tab, 3);
		expect(tab).toMatchObject({
			content: 'new',
			originalValue: 'new',
			revision: 'b',
			changedElsewhere: false
		});
	});

	it('stays as it is while the stored source is the one it was opened with', async () => {
		const env = environment({ content: 'old', revision: 'a' });
		const tab = openedTab({ content: 'typed', changedElsewhere: true });
		await env.syncSourceDocument(tab, 4);
		// the source is back as the tab knows it: its changes apply again
		expect(tab).toMatchObject({
			content: 'typed',
			originalValue: 'old',
			revision: 'a',
			changedElsewhere: false
		});
	});

	it.each(['old', 'typed'])(
		'refreshes diagnostics at the same revision with content %s',
		async (content) => {
			const check = { valid: true, diagnostics: [] };
			const env = environment({ content: 'old', revision: 'a', check });
			const tab = openedTab({
				content,
				check: {
					valid: false,
					diagnostics: [{ severity: 'error', line: 2, message: 'Private requestable' }]
				}
			});
			await env.syncSourceDocument(tab, 4);
			expect(tab).toMatchObject({
				content,
				originalValue: 'old',
				revision: 'a',
				sourceSerial: 4,
				check
			});
		}
	);

	it('stays as it is when its source cannot be read', async () => {
		const env = environment({ error: { message: 'The selected object has no source.' } });
		const tab = openedTab();
		await env.syncSourceDocument(tab, 5);
		expect(tab).toEqual(openedTab({ sourceSerial: 5 }));
	});

	it('ignores an answer older than its last Apply', async () => {
		const env = environment(changed);
		const tab = openedTab({ content: 'typed' });
		env.call.mockImplementation(async () => {
			// applied while the source was read
			tab.originalValue = tab.content;
			tab.revision = 'c';
			return changed;
		});
		await env.syncSourceDocument(tab, 6);
		expect(tab).toMatchObject({ content: 'typed', originalValue: 'typed', revision: 'c' });
		expect(tab.changedElsewhere).toBeUndefined();
	});

	it.each([
		['the older answer first', [0, 1]],
		['the newer answer first', [1, 0]]
	])('ends on the last stored source when two readings cross, %s', async (_title, order) => {
		const env = environment();
		/** @type {((stored: any) => void)[]} */
		const answer = [];
		env.call.mockImplementation(() => new Promise((resolve) => answer.push(resolve)));
		const tab = openedTab();
		// the source changed twice before the first reading was answered
		const readings = [env.syncSourceDocument(tab, 1), env.syncSourceDocument(tab, 2)];
		const stored = [
			{ content: 'between', revision: 'b' },
			{ content: 'last', revision: 'c' }
		];
		for (const index of order) {
			answer[index](stored[index]);
			await readings[index];
		}
		expect(env.call).toHaveBeenCalledTimes(2);
		expect(tab).toMatchObject({
			content: 'last',
			originalValue: 'last',
			revision: 'c',
			sourceSerial: 2
		});
	});

	it('is read again after a refused Apply, whose cause no refresh may have told', async () => {
		const env = environment();
		const refusal = 'The source changed since it was opened; reopen it before saving.';
		env.call.mockImplementation(async (service) =>
			service === 'studio.source.Set' ? { error: { message: refusal } } : changed
		);
		Object.assign(env, {
			saving: false,
			error: '',
			refreshSerial: 7,
			onMutationBusyChange: vi.fn()
		});
		/** @type {Promise<void> | undefined} */
		let reading;
		const syncSourceDocument = env.syncSourceDocument;
		env.syncSourceDocument = vi.fn((...args) => (reading = syncSourceDocument(...args)));
		const tab = openedTab({ content: 'typed', sourceSerial: 7 });
		await panelFunction('saveSourceDocument', env)(tab);
		await reading;
		expect(env.syncSourceDocument).toHaveBeenCalledWith(tab, 7);
		// the refusal stays and the changes are kept; the tab tells why, and Cancel shows the stored source
		expect(env).toMatchObject({ error: refusal, saving: false });
		expect(tab).toMatchObject({
			content: 'typed',
			originalValue: 'old',
			revision: 'a',
			changedElsewhere: true
		});
	});

	it.each([false, true])(
		'uses the applied text as the reference after normalization, typed again: %s',
		async (typeAgain) => {
			const tab = openedTab({ content: '' });
			const env = environment();
			Object.assign(env, {
				saving: false,
				error: '',
				COMPONENT_CODE: /~never$/,
				onMutationBusyChange: vi.fn(),
				onSave: vi.fn()
			});
			env.call.mockImplementation(async () => {
				if (typeAgain) tab.content = 'typed during Apply';
				return { dirty: true, revision: 'default revision', content: 'default script' };
			});
			await panelFunction('saveSourceDocument', env)(tab);
			expect(tab).toMatchObject({
				content: typeAgain ? 'typed during Apply' : 'default script',
				originalValue: 'default script',
				revision: 'default revision'
			});
		}
	);
});
