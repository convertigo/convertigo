import { randomUUID } from 'node:crypto';
import { call } from '$lib/utils/service';
import { describe, expect, it, vi } from 'vitest';
import { createDatabaseObjectProperties } from './DatabaseObjectProperties.svelte.js';

vi.mock('$lib/utils/service', () => ({
	call: vi.fn()
}));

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
				category: 'Base properties',
				class: 'java.lang.String',
				value
			}
		}
	};
}

describe('createDatabaseObjectProperties', () => {
	it('shows the values applied before a refused one', async () => {
		const response = (/** @type {any} */ first) => ({
			properties: {
				First: { ...propertiesResponse(first).properties.Comment, name: 'first' },
				Second: { ...propertiesResponse('old').properties.Comment, name: 'second' }
			}
		});
		vi.mocked(call).mockResolvedValueOnce(response('old'));
		const model = createDatabaseObjectProperties();
		await model.onSelectionChange({ selectedValue: ['Project.first'] });
		model.properties[0].value = 'applied';
		model.properties[1].value = 'refused';
		vi.mocked(call).mockResolvedValueOnce({ error: 'Refused', isError: true });
		vi.mocked(call).mockResolvedValueOnce(response('applied'));
		expect(await model.save({ keepRefused: true })).toBe(false);
		await vi.waitFor(() => expect(model.loading).toBe(false));
		expect(model.properties.map(({ value }) => value)).toEqual(['applied', 'refused']);
		model.cancel();
		expect(model.properties.map(({ value }) => value)).toEqual(['applied', 'old']);
	});

	it('reads the object again after a refusal unless the values are kept', async () => {
		vi.mocked(call).mockResolvedValueOnce(propertiesResponse('old'));
		const model = createDatabaseObjectProperties();
		await model.onSelectionChange({ selectedValue: ['Project.first'] });
		model.properties[0].value = 'typed';
		vi.mocked(call).mockResolvedValueOnce({ error: 'Refused', isError: true });
		vi.mocked(call).mockResolvedValueOnce(propertiesResponse('old'));
		expect(await model.save()).toBe(false);
		await vi.waitFor(() => expect(model.loading).toBe(false));
		expect(model.properties[0].value).toBe('old');
	});

	it('keeps the refused values, to correct them', async () => {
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
		// the same when the object cannot be read again
		vi.mocked(call).mockResolvedValueOnce({ error: 'Refused', isError: true });
		vi.mocked(call).mockResolvedValueOnce({ error: 'Failed', isError: true });
		expect(await model.save({ keepRefused: true })).toBe(false);
		await vi.waitFor(() => expect(model.loading).toBe(false));
		expect(model.properties[0].value).toBe('typed');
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
		expect(JSON.parse(vi.mocked(call).mock.lastCall?.[1].props)).toEqual([
			{ name: 'comment', value: 'new comment' }
		]);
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
