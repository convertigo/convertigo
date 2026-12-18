import { describe, expect, it } from 'vitest';
import Time, { toIntlTimeZone } from './Time.svelte.js';

// offset ids ('+05:30') are only known by recent browsers and runtimes
const offsetSupported = (() => {
	try {
		new Intl.DateTimeFormat(undefined, { timeZone: '+05:30' });
		return true;
	} catch {
		return false;
	}
})();

describe('server time zone', () => {
	it('keeps the identifiers Intl knows', () => {
		expect(toIntlTimeZone('Asia/Dubai')).toBe('Asia/Dubai');
		expect(toIntlTimeZone('Europe/Paris')).toBe('Europe/Paris');
		expect(toIntlTimeZone('UTC')).toBe('UTC');
	});

	it.each([
		['GMT+04:00', 'Etc/GMT-4'],
		['UTC+04:00', 'Etc/GMT-4'],
		['UTC−03:00', 'Etc/GMT+3'],
		['UTC+08:00', 'Etc/GMT-8'],
		['GMT-10', 'Etc/GMT+10']
	])('turns the custom id %s into a time zone Intl accepts', (id, expected) => {
		expect(toIntlTimeZone(id)).toBe(expected);
		expect(
			() => new Intl.DateTimeFormat(undefined, { timeZone: toIntlTimeZone(id) })
		).not.toThrow();
	});

	it.runIf(offsetSupported).each([
		['GMT+05:30', '+05:30'],
		['UTC-13:00', '-13:00']
	])('maps the custom id %s to the offset %s', (id, expected) => {
		expect(toIntlTimeZone(id)).toBe(expected);
	});

	it('ignores what Intl cannot use instead of throwing', () => {
		expect(toIntlTimeZone('')).toBe('');
		expect(toIntlTimeZone(undefined)).toBe('');
		expect(toIntlTimeZone('Not/AZone')).toBe('');
		expect(toIntlTimeZone('UTC+99:00')).toBe('');
	});

	it('does not break the server time on a custom id', () => {
		Time.serverTimezone = 'GMT+04:00';
		expect(Time.serverTimezone).toBe('Etc/GMT-4');
		expect(Time.serverTimezoneLabel).toBe('GMT+04:00');
		expect(() => Time.serverTime).not.toThrow();
		expect(() => Time.isSameTime).not.toThrow();
		Time.serverTimezone = 'Not/AZone';
		expect(Time.serverTimezone).toBe('');
		expect(Time.serverTimezoneLabel).toBe('');
		expect(() => Time.serverTime).not.toThrow();
	});
});
