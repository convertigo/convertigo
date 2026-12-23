import { afterEach, describe, expect, it, vi } from 'vitest';
import { randomId } from './randomId.js';

afterEach(() => vi.unstubAllGlobals());

describe('randomId', () => {
	it('uses the browser generator when there is one', () => {
		vi.stubGlobal('crypto', { randomUUID: () => 'from-the-browser' });
		expect(randomId()).toBe('from-the-browser');
	});

	it.each([[{}], [undefined]])('gives distinct identifiers over plain HTTP: %j', (crypto) => {
		vi.stubGlobal('crypto', crypto);
		const ids = Array.from({ length: 50 }, randomId);
		expect(new Set(ids).size).toBe(50);
		expect(ids.every((id) => /^[a-z0-9]+-[a-z0-9]+$/.test(id))).toBe(true);
	});
});
