import { render } from 'svelte/server';
import { expect, it } from 'vitest';
import {
	additionPlace,
	additionsByHand,
	additionsBySource,
	sureAdditions
} from './fieldAdditions.js';
import StudioFieldAdditions from './StudioFieldAdditions.svelte';

const line = (number, text) => ({ line: number, like: 'label: row.values.label', text });
const change = (id, more = {}) => ({
	id,
	file: '_flow/flows/order_create.flow.js',
	line: 4,
	place: 'response',
	name: 'label',
	like: 'label: row.values.label',
	sure: true,
	lines: [line(4, 'due: row.values.due')],
	...more
});
const doubt = change('b', {
	file: '_flow/flows/b.flow.js',
	sure: false,
	reason: 'It is computed.'
});
const hand = change('c', { sure: false, reason: 'A fixed value is saved here.', lines: [] });
const additions = (changes, more = {}) => ({
	entity: 'Order',
	field: 'due',
	like: 'label',
	fields: ['label', 'amount'],
	changes,
	rules: [],
	whole: [],
	...more
});
const show = (value) =>
	render(StudioFieldAdditions, {
		props: { additions: value, onLike: () => {}, onAnswer: () => {} }
	}).body;

it('groups the lines to write by source and chooses the sure ones', () => {
	expect(additionsBySource([change('a'), doubt, hand]).map(({ label }) => label)).toEqual([
		'Flow order_create',
		'Flow b'
	]);
	expect(sureAdditions([change('a'), doubt, hand])).toEqual(['a']);
	expect(additionsByHand([change('a'), doubt, hand])).toEqual([
		{
			file: hand.file,
			line: 4,
			text: 'label: row.values.label — A fixed value is saved here.'
		}
	]);
	expect(additionPlace(change('a', { place: 'save', lines: [line(1, 'x'), line(4, 'y')] }))).toBe(
		'Input and saved value'
	);
});

it('checks a sure place, not a doubtful one, which says why', () => {
	const body = show(
		additions([change('a'), doubt], { rules: [{ file: 'a.js', line: 9, text: 'if (!label)' }] })
	);
	expect(body.match(/type="checkbox"/g)).toHaveLength(2);
	expect(body.match(/type="checkbox" checked/g)).toHaveLength(1);
	expect(body).toContain('4: + due: row.values.due');
	expect(body).toContain('Not sure: It is computed.');
	expect(body).toContain('9: if (!label)');
	expect(body).toContain('not copied');
});

it('says when there is nothing to add', () => {
	const body = show(additions([]));
	expect(body).toContain('Nothing to add');
	expect(body).not.toContain('>Add<');
});
