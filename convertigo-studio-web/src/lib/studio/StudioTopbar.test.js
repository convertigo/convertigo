import { render } from 'svelte/server';
import { describe, expect, it } from 'vitest';
import StudioTopbar from './StudioTopbar.svelte';

/** @param {string[]} names */
const path = (...names) => {
	const { body } = render(StudioTopbar, {
		props: {
			profile: 'backend',
			profiles: [],
			collapsedPanels: {},
			breadcrumbs: names.map((label, index) => ({ id: `id${index}`, label, title: label }))
		}
	});
	return [
		...body.matchAll(/studio-topbar__breadcrumb-item[^>]*?title="([^"]*)"[^>]*>([^<]*)</g)
	].map(([, title, label]) => [label.trim(), title]);
};

describe('the path of the selection', () => {
	it('shows every name of a short path', () => {
		expect(path('Shop', 'Pages', 'Home').map(([label]) => label)).toEqual([
			'Shop',
			'Pages',
			'Home'
		]);
	});

	it('keeps the first and the last names of a deep object, the others on hover', () => {
		const shown = path(
			'Shop',
			'Pages',
			'items',
			'[id]',
			'Detail',
			'Structure',
			'table',
			'Actions',
			'approve'
		);
		expect(shown.map(([label]) => label)).toEqual([
			'Shop',
			'…',
			'Detail',
			'Structure',
			'table',
			'Actions',
			'approve'
		]);
		expect(shown[1][1]).toBe('Pages > items > [id]');
	});
});
