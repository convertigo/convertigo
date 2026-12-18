import { render } from 'svelte/server';
import { afterEach, expect, it, vi } from 'vitest';
import ReadableError from './ReadableError.svelte';

afterEach(() => {
	vi.unstubAllGlobals();
});

const payload = {
	code: 'ENGINE_ERROR',
	operation: 'authoringPalette',
	message: 'No palette for <this> focus',
	hint: 'Select another object.'
};

it('shows the sentence and the hint, the code and the rest behind a closed disclosure with a copy', () => {
	vi.stubGlobal('navigator', { clipboard: { writeText: vi.fn() } });
	const html = render(ReadableError, {
		props: { error: `Unable to compute the palette: ${JSON.stringify(payload)}` }
	}).body;
	for (const text of [
		'Unable to compute the palette</strong>',
		'No palette for &lt;this> focus',
		'Select another object.',
		'>Details</summary>',
		'ENGINE_ERROR</code>',
		'"operation": "authoringPalette"',
		'Copy'
	]) {
		expect(html).toContain(text);
	}
	expect(html).not.toContain('{"code"');
	expect(html).not.toMatch(/<details[^>]* open/);
	// the sentence comes before the hint, and both before the details
	expect(html.indexOf('No palette for')).toBeLessThan(html.indexOf('Select another object.'));
	expect(html.indexOf('Select another object.')).toBeLessThan(html.indexOf('<details'));
});

it('shows a text as it is, without disclosure', () => {
	const html = render(ReadableError, {
		props: { error: new Error('Palette request timed out') }
	}).body;
	expect(html).toContain('Palette request timed out');
	expect(html).not.toContain('<details');
	expect(html).not.toContain('<strong');
});

it('opens the details when asked, as for the stack trace of a build', () => {
	const html = render(ReadableError, {
		props: { error: { message: 'Build Error', stacktrace: 'line 1\nline 2' }, open: true }
	}).body;
	expect(html).toMatch(/<details[^>]* open/);
	expect(html).toContain('stacktrace:\nline 1\nline 2');
});

it('offers no copy where the browser gives no clipboard, as on a page served over plain HTTP', () => {
	for (const navigator of [{}, { clipboard: {} }, undefined]) {
		vi.stubGlobal('navigator', navigator);
		const html = render(ReadableError, { props: { error: JSON.stringify(payload) } }).body;
		expect(html).toContain('>Details</summary>');
		expect(html).toContain('ENGINE_ERROR</code>');
		expect(html).not.toContain('readable-error__copy');
		expect(html).not.toContain('<button');
	}
});
