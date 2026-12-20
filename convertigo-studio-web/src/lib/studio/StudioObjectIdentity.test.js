import { render } from 'svelte/server';
import { describe, expect, it } from 'vitest';
import StudioObjectIdentity from './StudioObjectIdentity.svelte';

/** @param {Record<string, any>} item @returns {string} the header of an object, as it is drawn */
const header = (item) => render(StudioObjectIdentity, { props: { item } }).body;
/** @param {string} body @returns {string[]} the files the header asks the icon service */
const asked = (body) =>
	[...body.matchAll(/GetIcon\?iconPath=([^"]*)"/g)].map((match) => decodeURIComponent(match[1]));

describe('The icon of the identity header of the Studio', () => {
	it('is drawn from its name for a palette item of a script library, not asked to the icon service', () => {
		for (const icon of ['mdi:variable', 'mdi:format-text']) {
			const body = header({ name: 'Add input', icon });
			expect(asked(body)).toEqual([]);
			expect(body).not.toContain('<img');
			expect(body).toContain('<svg');
		}
		// the name of the icon alone, or beside it
		expect(asked(header({ name: 'comment', iconify: 'mdi:format-text' }))).toEqual([]);
		expect(asked(header({ name: 'comment', icon: 'mdi:equal', iconify: 'mdi:equal' }))).toEqual([]);
	});

	it('is the file resolved for the item, as in the palette', () => {
		const item = { name: 'equal', icon: 'mdi:equal', iconFile32: '/cache/equal_32x32.png' };
		expect(asked(header(item))).toEqual(['/cache/equal_32x32.png']);
		expect(asked(header({ ...item, iconSvg: '/cache/equal.svg' }))).toEqual(['/cache/equal.svg']);
	});

	it('stays the file of a classic object, or the address the tree gives', () => {
		const icon = '/com/twinsoft/convertigo/beans/core/images/sequence_color_32x32.png';
		expect(asked(header({ name: 'Sequence', icon }))).toEqual([icon]);
		const body = header({
			name: 'NewSequence',
			iconUrl: `/services/studio.dbo.GetIcon?iconPath=${icon}`
		});
		expect(asked(body)).toEqual([icon]);
		// and the default icon of an object that tells none
		expect(header({ name: 'Object' })).toContain('<svg');
		expect(asked(header({ name: 'Object' }))).toEqual([]);
	});
});
