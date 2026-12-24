import { randomUUID } from 'node:crypto';
import { call } from '#lib/utils/service.js';
import { describe, expect, it, vi } from 'vitest';
import Authentication from './Authentication.svelte.js';
import { createDatabaseObjectProperties } from './DatabaseObjectProperties.svelte.js';

vi.mock('#lib/utils/service.js', () => ({
	call: vi.fn()
}));
vi.mock('./Authentication.svelte.js', () => ({ default: { webStudio: true } }));

function deferred() {
	/** @type {(value: any) => void} */
	let resolve = () => {};
	const promise = new Promise((done) => {
		resolve = done;
	});
	return { promise, resolve };
}

function propertiesResponse(value) {
	return {
		properties: {
			Comment: {
				name: 'comment',
				category: 'Base properties',
				class: 'java.lang.String',
				value
			}
		}
	};
}

describe('createDatabaseObjectProperties', () => {
	it('retains invalid picker drafts, blocks submission and accepts a corrected value', async () => {
		vi.mocked(call).mockResolvedValueOnce(propertiesResponse('local.answer'));
		const model = createDatabaseObjectProperties();
		await model.onSelectionChange({ selectedValue: ['Project.flow.block'] });
		model.updateDraft('comment', 'input.readOnly', { valid: false, error: 'Read-only scope' });
		expect(model.hasChanges).toBe(true);
		expect(model.valid).toBe(false);
		const calls = vi.mocked(call).mock.calls.length;
		expect(await model.save()).toBe(false);
		expect(vi.mocked(call).mock.calls).toHaveLength(calls);
		model.updateDraft('comment', 'local.changed', { valid: true, error: '' });
		expect(model.valid).toBe(true);
		vi.mocked(call).mockResolvedValueOnce({ done: true });
		expect(await model.save()).toBe(true);
		const submitted = JSON.parse(vi.mocked(call).mock.calls.at(-1)?.[1]?.props);
		expect(submitted[0]).not.toHaveProperty('validation');
		expect(model.properties[0].validation).toEqual({
			valid: true,
			error: '',
			value: 'local.changed'
		});
	});

	it('keeps what is typed while a change is applied or read again, not a refused value', async () => {
		const both = (comment, label) => ({
			properties: {
				...propertiesResponse(comment).properties,
				Label: { name: 'label', class: 'java.lang.String', value: label }
			}
		});
		const [comment, label] = [0, 1];
		vi.mocked(call).mockResolvedValueOnce(both('old', ''));
		const model = createDatabaseObjectProperties();
		await model.onSelectionChange({ selectedValue: ['Project.first'] });

		// read again as the label is typed
		model.properties[comment].value = 'new';
		vi.mocked(call).mockResolvedValueOnce({ done: true });
		await model.save();
		const answer = deferred();
		vi.mocked(call).mockReturnValueOnce(answer.promise);
		const reading = model.onSelectionChange({ selectedValue: ['Project.first'] });
		model.properties[label].value = 'typed';
		answer.resolve(both('new', ''));
		await reading;
		expect(model.properties.map(({ value }) => value)).toEqual(['new', 'typed']);
		expect(model.getChanges().map(({ name }) => name)).toEqual(['label']);

		// the engine refuses the label as the comment is typed
		const refusal = deferred();
		vi.mocked(call).mockReturnValueOnce(refusal.promise);
		const saving = model.save();
		model.properties[comment].value = 'typed too';
		vi.mocked(call).mockResolvedValueOnce(both('new', ''));
		refusal.resolve({ error: 'Refused', isError: true });
		expect(await saving).toBe(false);
		await vi.waitFor(() => expect(model.loading).toBe(false));
		expect(model.properties.map(({ value }) => value)).toEqual(['typed too', '']);

		// another object has its own values
		vi.mocked(call).mockResolvedValueOnce(both('other', 'other'));
		await model.onSelectionChange({ selectedValue: ['Project.second'] });
		expect(model.properties.map(({ value }) => value)).toEqual(['other', 'other']);
	});

	it('keeps the code of a step the engine refuses with its reason, and applies the other changes', async () => {
		const step = (key, output) => ({
			properties: {
				Key: { name: 'key', flowKind: 'expression', value: key },
				Output: { name: 'output', flowKind: 'path', value: output }
			}
		});
		const sent = () =>
			vi
				.mocked(call)
				.mock.calls.filter(([service]) => service === 'studio.properties.Set')
				.map(([, { id, props }]) => [id, JSON.parse(props).map(({ value }) => value)]);
		/** answers as the service does, the option told of an error included */
		const answers = (/** @type {any[]} */ ...contents) =>
			vi.mocked(call).mockImplementation(async (_service, _data, /** @type {any} */ options) => {
				const content = contents.shift();
				return content.error && options?.silentError?.(content.error.message, content)
					? { ...content, silentError: true }
					: content;
			});
		const refused = {
			error: {
				exception: 'com.twinsoft.convertigo.engine.EngineException',
				message: 'Flow virtual mutation failed: Unexpected x'
			}
		};
		vi.mocked(call).mockClear();
		answers(step('{}', 'local.a'), refused, { done: true, id: 'Project.b' });
		const model = createDatabaseObjectProperties();
		await model.onSelectionChange({ selectedValue: ['Project.a'] });
		const [key, output] = model.properties;
		key.value = '{}x';
		output.value = 'local.b';
		expect(await model.save({ showRefused: true })).toBe(false);
		expect(sent()).toEqual([
			['Project.a', ['{}x']],
			['Project.a', ['local.b']]
		]);
		expect(model.properties.map(({ value }) => value)).toEqual(['{}x', 'local.b']);
		expect(model.properties[0].validation).toMatchObject({ valid: false, error: 'Unexpected x' });
		expect(model.getChanges().map(({ name }) => name)).toEqual(['key']);

		// its cause corrected elsewhere, the same text is applied again
		expect(model.valid).toBe(true);
		answers({ done: true, id: 'Project.a' });
		expect(await model.save({ showRefused: true })).toBe(true);
		expect(model.hasChanges).toBe(false);

		// an error of the engine itself, or a caller that shows no reason, is told as before
		for (const [message, showRefused] of /** @type {[string, boolean][]} */ ([
			['Unable to apply Flow virtual mutation.', true],
			['Flow virtual mutation failed: Unexpected x', false]
		])) {
			model.properties[0].value = 'other';
			const failure = { error: { ...refused.error, message }, isError: true };
			answers(failure, step('{}x', 'local.b'));
			expect(await model.save({ showRefused })).toBe(false);
			await vi.waitFor(() => expect(model.loading).toBe(false));
			expect(model.properties[0].value).toBe('{}x');
		}
		vi.mocked(call).mockReset();
	});

	it('keeps the refused values when asked, to correct them', async () => {
		vi.mocked(call).mockResolvedValueOnce(propertiesResponse('old'));
		const model = createDatabaseObjectProperties();
		await model.onSelectionChange({ selectedValue: ['Project.first'] });
		model.properties[0].value = 'typed';
		vi.mocked(call).mockResolvedValueOnce({ error: 'Refused', isError: true });
		vi.mocked(call).mockResolvedValueOnce(propertiesResponse('old'));
		expect(await model.save({ keepRefused: true })).toBe(false);
		await vi.waitFor(() => expect(model.loading).toBe(false));
		expect(model.properties[0].value).toBe('typed');
		expect(model.hasChanges).toBe(true);
	});

	it('keeps the properties of the object when they cannot be read again, not those of another', async () => {
		vi.mocked(call).mockResolvedValueOnce(propertiesResponse('old'));
		const model = createDatabaseObjectProperties();
		await model.onSelectionChange({ selectedValue: ['Project.first'] });
		model.properties[0].value = 'typed';
		vi.mocked(call).mockResolvedValueOnce({ error: 'Failed', isError: true });
		await model.onSelectionChange({ selectedValue: ['Project.first'] });
		expect(model.properties.map(({ value }) => value)).toEqual(['typed']);
		expect(model.loading).toBe(false);

		vi.mocked(call).mockResolvedValueOnce({ error: 'Failed', isError: true });
		await model.onSelectionChange({ selectedValue: ['Project.second'] });
		expect(model.properties).toEqual([]);
		vi.mocked(call).mockResolvedValueOnce(propertiesResponse('second'));
		await model.onSelectionChange({ selectedValue: ['Project.second'] });
		expect(model.properties.map(({ value }) => value)).toEqual(['second']);
	});

	it('clears validation on cancel, selection and replacement of the validated value', async () => {
		vi.mocked(call).mockResolvedValueOnce(propertiesResponse('before'));
		const model = createDatabaseObjectProperties();
		await model.onSelectionChange({ selectedValue: ['Project.first'] });
		model.updateDraft('comment', 'invalid', { valid: false });
		model.cancel();
		expect(model.valid).toBe(true);
		expect(model.hasChanges).toBe(false);
		model.updateDraft('comment', 'invalid', { valid: false });
		model.properties[0].value = 'different inline edit';
		expect(model.valid).toBe(true);
		model.updateDraft('comment', 'invalid', { valid: false });
		vi.mocked(call).mockResolvedValueOnce(propertiesResponse('next'));
		await model.onSelectionChange({ selectedValue: ['Project.second'] });
		expect(model.valid).toBe(true);
	});

	it('reads the problems of the selected object with its properties, and none for another', async () => {
		const problem = { severity: 'warning', message: 'Not declared', property: 'comment' };
		vi.mocked(call).mockResolvedValueOnce({
			...propertiesResponse('page'),
			diagnostics: [problem]
		});
		const model = createDatabaseObjectProperties();
		await model.onSelectionChange({ selectedValue: ['Project.page.parameter'] });
		expect(model.diagnostics).toEqual([problem]);
		vi.mocked(call).mockResolvedValueOnce(propertiesResponse('sequence'));
		await model.onSelectionChange({ selectedValue: ['Project.sq:Sequence'] });
		expect(model.diagnostics).toEqual([]);
	});

	it.each([undefined, { persist: false }, { persist: true }])(
		'keeps Admin persistence by default and allows Studio drafts: %j',
		async (options) => {
			vi.mocked(call).mockResolvedValueOnce(propertiesResponse('before'));
			const model = createDatabaseObjectProperties();
			await model.onSelectionChange({ selectedValue: ['Project.old'] });
			model.properties[0].value = 'after';
			const result = {
				done: true,
				id: 'Project.new',
				projectedRootPath: 'nodes',
				previousId: 'Project.old'
			};
			vi.mocked(call).mockResolvedValueOnce(result);
			const onSaved = vi.fn();
			expect(await model.save({ ...options, onSaved })).toBe(true);
			expect(call).toHaveBeenLastCalledWith('studio.properties.Set', {
				id: 'Project.old',
				props: expect.any(String),
				save: options?.persist ?? true
			});
			expect(onSaved).toHaveBeenCalledWith('Project.old', result);
			expect(model.getChanges()).toHaveLength(0);
		}
	);

	it('applies the changes to the other selected objects of the same type, their name apart', async () => {
		vi.mocked(call).mockResolvedValueOnce({
			properties: {
				Comment: { name: 'comment', category: 'Base properties', value: 'before' },
				Name: { name: 'name', category: 'Base properties', value: 'first' }
			}
		});
		const model = createDatabaseObjectProperties();
		await model.onSelectionChange({ selectedValue: ['Project.sq:First'] });
		model.properties[0].value = 'after';
		model.properties[1].value = 'renamed';
		vi.mocked(call).mockResolvedValueOnce({ done: true });
		vi.mocked(call).mockResolvedValueOnce({ done: true });
		const onSaved = vi.fn();
		expect(await model.save({ persist: false, onSaved, alsoIds: ['Project.sq:Second'] })).toBe(
			true
		);
		const [, other] = vi.mocked(call).mock.calls.at(-1) ?? [];
		expect(other).toMatchObject({ id: 'Project.sq:Second', sameAs: 'Project.sq:First' });
		expect(JSON.parse(other?.props ?? '[]').map((/** @type {any} */ p) => p.name)).toEqual([
			'comment'
		]);
		expect(onSaved).toHaveBeenCalledWith('Project.sq:Second', { done: true });
	});

	it('saves a value set to null and cancels it', async () => {
		vi.mocked(call).mockResolvedValueOnce({
			properties: {
				Value: {
					name: 'value',
					category: 'Base properties',
					value: 'text',
					nillable: true,
					isNull: false
				}
			}
		});
		const model = createDatabaseObjectProperties();
		await model.onSelectionChange({ selectedValue: ['Project.sq:Sequence.vr:v'] });
		const row = model.properties[0];
		row.isNull = true;
		row.value = '';
		expect(model.hasChanges).toBe(true);
		model.cancel();
		expect(row.isNull).toBe(false);
		expect(row.value).toBe('text');
		row.isNull = true;
		vi.mocked(call).mockResolvedValueOnce({ done: true });
		expect(await model.save({ persist: false })).toBe(true);
		expect(JSON.parse(vi.mocked(call).mock.calls.at(-1)?.[1]?.props ?? '[]')[0]).toMatchObject({
			isNull: true
		});
		expect(model.hasChanges).toBe(false);
	});

	it('gives a null value the text typed in it, and makes it null again with its original text', async () => {
		vi.mocked(call).mockResolvedValueOnce({
			properties: {
				'Default value': {
					name: 'value',
					category: 'Base properties',
					class: 'java.lang.String',
					value: '',
					nillable: true,
					isNull: true
				}
			}
		});
		const model = createDatabaseObjectProperties();
		await model.onSelectionChange({ selectedValue: ['Project.sequence.variable'] });
		const [row] = model.properties;
		model.setValue(row, 'typed');
		expect(row.isNull).toBe(false);
		model.setValue(row, '');
		expect(row.isNull).toBe(true);
		expect(model.hasChanges).toBe(false);
		model.setValue(row, 'typed');
		vi.mocked(call).mockResolvedValueOnce({ done: true });
		expect(await model.save()).toBe(true);
		expect(JSON.parse(vi.mocked(call).mock.calls.at(-1)?.[1]?.props ?? '[]')[0]).toMatchObject({
			name: 'value',
			value: 'typed',
			isNull: false
		});
		expect(model.hasChanges).toBe(false);
	});

	it('changes a property that cannot be null without giving it a null state', async () => {
		vi.mocked(call).mockResolvedValueOnce(propertiesResponse('before'));
		const model = createDatabaseObjectProperties();
		await model.onSelectionChange({ selectedValue: ['Project.first'] });
		model.setValue(model.properties[0], 'after');
		expect(model.properties[0].value).toBe('after');
		expect(model.properties[0]).not.toHaveProperty('isNull');
	});

	it('offers to create the undefined global symbols of the saved properties', async () => {
		vi.mocked(call).mockResolvedValueOnce(propertiesResponse('before'));
		const model = createDatabaseObjectProperties();
		await model.onSelectionChange({ selectedValue: ['Project.cn:Http'] });
		model.properties[0].value = '${server}';
		vi.mocked(call).mockResolvedValueOnce({ done: true, undefinedSymbols: ['server'] });
		vi.mocked(call).mockResolvedValueOnce({ symbols: ['server'] });
		const confirm = vi.fn(() => true);
		vi.stubGlobal('window', { confirm });
		try {
			expect(await model.save({ persist: false })).toBe(true);
		} finally {
			vi.unstubAllGlobals();
		}
		expect(confirm).toHaveBeenCalledWith(expect.stringContaining('server is undefined'));
		expect(call).toHaveBeenLastCalledWith('studio.project.DeclareSymbols', {
			projectName: 'Project',
			symbols: '["server"]'
		});
	});

	it.each([true, false])(
		'offers to delete the unused variables only when the server can: %j',
		async (webStudio) => {
			vi.mocked(Authentication).webStudio = webStudio;
			vi.mocked(call).mockResolvedValueOnce(propertiesResponse('before'));
			const model = createDatabaseObjectProperties();
			await model.onSelectionChange({ selectedValue: ['Project.cn:Sql.query'] });
			model.properties[0].value = 'after';
			vi.mocked(call).mockClear();
			vi.mocked(call).mockResolvedValueOnce({
				done: true,
				unusedVariables: ['Project.cn:Sql.query:id']
			});
			const confirm = vi.fn(() => true);
			vi.stubGlobal('window', { confirm });
			try {
				expect(await model.save()).toBe(true);
			} finally {
				vi.unstubAllGlobals();
			}
			expect(confirm).toHaveBeenCalledTimes(webStudio ? 1 : 0);
			expect(vi.mocked(call).mock.calls.map(([service]) => service)).toEqual(
				webStudio ? ['studio.properties.Set', 'studio.dbo.Remove'] : ['studio.properties.Set']
			);
		}
	);

	it('acknowledges only submitted values and keeps the original target during a slow save', async () => {
		vi.mocked(call).mockResolvedValueOnce(propertiesResponse('before'));
		const model = createDatabaseObjectProperties();
		await model.onSelectionChange({ selectedValue: ['Project.first'] });
		const row = model.properties[0];
		row.value = 'submitted';
		const pending = deferred();
		vi.mocked(call).mockReturnValueOnce(pending.promise);
		const onSaved = vi.fn();
		const saving = model.save({ persist: false, onSaved });
		row.value = 'newer edit';
		vi.mocked(call).mockResolvedValueOnce(propertiesResponse('second'));
		await model.onSelectionChange({ selectedValue: ['Project.second'] });
		const result = { done: true, id: 'Project.renamed' };
		pending.resolve(result);
		await saving;
		expect(row.originalValue).toBe('submitted');
		expect(row.value).toBe('newer edit');
		expect(model.id).toBe('Project.second');
		expect(model.properties[0].value).toBe('second');
		expect(onSaved).toHaveBeenCalledWith('Project.first', result);
	});

	it('ignores property responses from stale selections', async () => {
		const first = deferred();
		const second = deferred();
		vi.mocked(call).mockImplementation((_service, params) => {
			if (params.id === 'Project.sq:First') {
				return first.promise;
			}
			return second.promise;
		});
		const dboProperties = createDatabaseObjectProperties();

		const firstLoad = dboProperties.onSelectionChange({
			selectedValue: ['Project.sq:First']
		});
		expect(dboProperties.loading).toBe(true);

		const secondLoad = dboProperties.onSelectionChange({
			selectedValue: ['Project.sq:Second']
		});
		expect(dboProperties.loading).toBe(true);

		second.resolve(propertiesResponse('second value'));
		await secondLoad;
		expect(dboProperties.id).toBe('Project.sq:Second');
		expect(dboProperties.loading).toBe(false);
		expect(dboProperties.properties).toEqual([
			expect.objectContaining({
				displayName: 'Comment',
				originalValue: 'second value',
				value: 'second value'
			})
		]);

		first.resolve(propertiesResponse('first value'));
		await firstLoad;
		expect(dboProperties.id).toBe('Project.sq:Second');
		expect(dboProperties.loading).toBe(false);
		expect(dboProperties.properties).toEqual([
			expect.objectContaining({
				displayName: 'Comment',
				originalValue: 'second value',
				value: 'second value'
			})
		]);
	});

	it('shows the label of a property the engine keys by its name, as two properties have this label', async () => {
		vi.mocked(call).mockResolvedValue({
			properties: {
				Type: { name: 'type', value: 'string' },
				P_Type: { name: 'P_Type', displayName: 'Type', value: 'field' }
			}
		});
		const dboProperties = createDatabaseObjectProperties();
		await dboProperties.onSelectionChange({ selectedValue: ['Project.sq:Sequence'] });
		expect(dboProperties.properties.map((p) => [p.name, p.displayName])).toEqual([
			['type', 'Type'],
			['P_Type', 'Type']
		]);
	});

	it('keeps engine property categories and normalizes studio category labels', async () => {
		vi.mocked(call).mockResolvedValue({
			properties: {
				Visible: {
					category: '@Properties',
					kind: 'ion',
					name: 'visible',
					value: 'true'
				},
				Custom: {
					category: 'Mobile',
					name: 'custom',
					value: 'x'
				}
			}
		});
		const dboProperties = createDatabaseObjectProperties();

		await dboProperties.onSelectionChange({
			selectedValue: ['Project.MobileApplication.Application']
		});

		expect(dboProperties.properties).toEqual([
			expect.objectContaining({ displayName: 'Visible', category: 'Properties' }),
			expect.objectContaining({ displayName: 'Custom', category: 'Mobile' })
		]);
		expect(dboProperties.categories.map(({ category }) => category)).toEqual([
			'Base properties',
			'Properties',
			'Expert',
			'Information',
			'Mobile'
		]);
		expect(
			dboProperties.categories.find(({ category }) => category === 'Properties')?.properties
		).toEqual([expect.objectContaining({ displayName: 'Visible' })]);
	});
	it('omits an untouched masked property when saving another edit', async () => {
		vi.mocked(call)
			.mockResolvedValueOnce({
				properties: {
					...propertiesResponse('old comment').properties,
					'SMTP password': {
						class: 'java.lang.String',
						name: 'smtpPassword',
						isMasked: true,
						hasMaskedValue: true
					}
				}
			})
			.mockResolvedValueOnce({ done: true });
		const editor = createDatabaseObjectProperties();
		await editor.onSelectionChange({ selectedValue: ['Project.Sequence.SendMail'] });
		const [comment, masked] = editor.properties;

		expect(masked.value).toBeUndefined();
		expect(editor.getChanges()).toEqual([]);
		comment.name = 'comment';
		comment.value = 'new comment';
		await editor.save();
		const sent = JSON.parse(vi.mocked(call).mock.lastCall?.[1].props);
		expect(sent.map(({ name }) => name)).toEqual(['comment']);
		expect(sent[0].value).toBe('new comment');
	});

	it('distinguishes an explicit clear from an unchanged masked value and discards saved drafts', async () => {
		vi.mocked(call)
			.mockResolvedValueOnce({
				properties: {
					'SMTP password': {
						class: 'java.lang.String',
						name: 'smtpPassword',
						isMasked: true,
						hasMaskedValue: true
					}
				}
			})
			.mockResolvedValue({ done: true });
		const editor = createDatabaseObjectProperties();
		await editor.onSelectionChange({ selectedValue: ['Project.Sequence.SendMail'] });
		const [masked] = editor.properties;

		masked.value = '';
		expect(editor.hasChanges).toBe(true);
		editor.cancel();
		expect(editor.hasChanges).toBe(false);
		masked.value = '';
		await editor.save();
		expect(JSON.parse(vi.mocked(call).mock.lastCall?.[1].props)).toEqual([
			{ name: 'smtpPassword', value: '' }
		]);
		expect(masked.hasMaskedValue).toBe(false);

		for (const replacement of [randomUUID(), '${mail.fixture.secret}']) {
			masked.value = replacement;
			await editor.save();
			expect(JSON.parse(vi.mocked(call).mock.lastCall?.[1].props)[0].value === replacement).toBe(
				true
			);
			expect(masked.hasMaskedValue).toBe(true);
			expect(masked.value).toBeUndefined();
			expect(editor.hasChanges).toBe(false);
		}
	});
});
