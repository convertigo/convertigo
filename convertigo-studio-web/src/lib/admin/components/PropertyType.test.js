import { render } from 'svelte/server';
import { describe, expect, it } from 'vitest';
import PropertyType from './PropertyType.svelte';

describe('PropertyType', () => {
	it('proposes values with what they are and keeps a typed text that is none of them', () => {
		const { body } = render(PropertyType, {
			props: {
				type: 'combo-text',
				value: 'country',
				item: [
					{ value: 'minTotal', text: 'number, default 0' },
					{ value: 'limit', text: 'integer, default 10' },
					'region'
				]
			}
		});

		// a text field, not a closed list: the typed name stays its value
		const input = body.match(/<input\b[^>]*>/)?.[0] ?? '';
		expect(input).toContain('type="text"');
		expect(input).toContain('value="country"');
		// its proposals, each with its label
		const list = input.match(/\blist="([^"]+)"/)?.[1];
		expect(list).toBeTruthy();
		expect(body).toContain(`<datalist id="${list}">`);
		expect(body).toMatch(/<option value="minTotal">\s*number, default 0\s*<\/option>/);
		expect(body).toMatch(/<option value="limit">\s*integer, default 10\s*<\/option>/);
		expect(body).toMatch(/<option value="region">\s*<\/option>/);
		// and a list of them all beside the field, where the typed text is none of them
		const all = body.match(
			/<select\b[^>]*aria-label="Values proposed"[^>]*>[\s\S]*?<\/select>/
		)?.[0];
		expect(all).toContain('minTotal · number, default 0');
		expect(all).toContain('region');
		expect(all).not.toContain('selected');
	});
});
