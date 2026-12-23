import { render } from 'svelte/server';
import { describe, expect, it, vi } from 'vitest';
import Page from './+page.svelte';

// the dialogs of the page, rendered as if they were open
vi.mock('#lib/common/components/ModalDynamic.svelte', () => ({
	default: (renderer, { children }) => children?.(renderer, { close() {}, params: {} })
}));

describe('Projects page', () => {
	it('shows the expected form of the URL to import a project from', () => {
		const { body } = render(Page);
		const text = body
			.replace(/<[^>]*>/g, '')
			.replace(/&lt;/g, '<')
			.replace(/\s+/g, ' ');
		expect(text).toContain(
			'<project name>=<git or http URL>[:path=<optional subpath>][:branch=<optional branch>]'
		);
	});
});
