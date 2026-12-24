import { render } from 'svelte/server';
import { expect, it } from 'vitest';
import { usagesByHolder } from './renameUsages.js';
import StudioUsageList from './StudioUsageList.svelte';

const page = '_flow/frontbuilder/svelte/model/Shop/src/routes/orders/+page.flow.svelte';
const line = (/** @type {string} */ file, /** @type {number} */ line, sure = true) => ({
	id: `Shop//${file}`,
	file,
	line,
	text: 'due',
	sure
});
const relation = {
	id: 'Shop//_flow/data/model.yaml',
	file: '_flow/data/model.yaml',
	path: 'entities.Report.fields.order',
	text: 'Report.order: relation'
};
const show = (/** @type {any} */ props) =>
	render(StudioUsageList, { props: { name: 'due', ...props } }).body;

it('lists the lines by source, and the objects of the model by themselves', () => {
	const found = usagesByHolder([relation, line(page, 3), line(page, 9)]);
	expect(found.map((holder) => [holder.label, holder.lines.length])).toEqual([
		['Report.order: relation', 0],
		['Page /orders', 2]
	]);
});

it('tells a doubtful line as such, and only this one', () => {
	expect(show({ usages: [line(page, 3)] })).not.toContain('not sure');
	expect(show({ usages: [line(page, 3), line(page, 9, false)] }).split('>not sure<')).toHaveLength(
		2
	);
});

it('does not tell an object unused when its usages are not searched', () => {
	expect(show({ usages: [] })).toContain('No use of it was found');
	const unknown = show({ searched: false });
	expect(unknown).toContain('were not searched');
	expect(unknown).not.toContain('No use of it');
});
