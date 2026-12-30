import { describe, expect, it } from 'vitest';
import { nativeColorValue } from './nativeColor.js';

describe('native color input', () => {
	it('shows the colors it can write and never black for another one', () => {
		expect(nativeColorValue('#1a2B3c')).toBe('#1a2B3c');
		expect(nativeColorValue('#fa0')).toBe('#ffaa00');
		expect(nativeColorValue('rgba(1, 2, 300, 0.5)')).toBe('#0102ff');
		expect(nativeColorValue('')).toBe('#000000');
		for (const value of ['primary', 'var(--accent)', '#12', 'light-dark(#fff, #000)']) {
			expect(nativeColorValue(value), value).toBe(null);
		}
	});
});
