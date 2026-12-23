import { render } from 'svelte/server';
import { expect, it } from 'vitest';
import { sourceLabel, usagesBySource } from './renameUsages.js';
import StudioRenameUsages from './StudioRenameUsages.svelte';

const page = '_flow/frontbuilder/svelte/model/Shop/src/routes/orders/[id]/+page.flow.svelte';
const usage = (file, line, text = 'due') => ({ file, line, text });
const show = (usages) =>
	render(StudioRenameUsages, { props: { usages, name: 'due', onAnswer: () => {} } }).body;

it('names a source as the tree does', () => {
	expect(sourceLabel(page)).toBe('Page /orders/[id]');
	expect(sourceLabel('_flow/frontbuilder/svelte/model/Shop/src/routes/+layout.flow.svelte')).toBe(
		'Layout /'
	);
	expect(sourceLabel('_flow/flows/order_create.flow.js')).toBe('Flow order_create');
	expect(sourceLabel('_flow/blocks/app/entityAccess.block.js')).toBe(
		'blocks/app/entityAccess.block.js'
	);
});

it('tells each line once, by source', () => {
	expect(
		usagesBySource([usage(page, 3), usage('a.js', 1), usage(page, 3), usage(page, 9)])
	).toEqual([
		{
			file: page,
			label: 'Page /orders/[id]',
			lines: [
				{ line: 3, text: 'due' },
				{ line: 9, text: 'due' }
			]
		},
		{ file: 'a.js', label: 'a.js', lines: [{ line: 1, text: 'due' }] }
	]);
});

it('offers to rename everywhere, and only when every usage is sure', () => {
	const sure = show({ change: [usage(page, 3)], unsure: [], other: [usage('a.js', 1)] });
	expect(sure).toContain('Rename everywhere');
	expect(sure).toContain('Data already saved does not change.');
	expect(sure).toContain('which this rename leaves as they are');
	const refused = show({ change: [usage(page, 3)], unsure: [usage('b.js', 2)], other: [] });
	expect(refused).not.toContain('Rename everywhere');
	expect(refused).toContain('b.js');
	expect(refused).not.toContain('Page /orders/[id]');
});
