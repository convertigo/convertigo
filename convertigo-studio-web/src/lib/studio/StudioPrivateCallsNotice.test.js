import { render } from 'svelte/server';
import { expect, it } from 'vitest';
import { privateCallsNotice } from './frontendPrivateCalls.js';
import StudioPrivateCallsNotice from './StudioPrivateCallsNotice.svelte';

const replay = {
	requestable: 'Shop.Replay',
	project: 'Shop',
	name: 'Replay',
	sources: ['_flow/frontbuilder/svelte/model/Shop/src/routes/+page.flow.svelte']
};
const stock = { requestable: 'Shop.Erp.Stock', project: 'Shop', connector: 'Erp', name: 'Stock' };
const me = { requestable: 'lib_Users.Me', project: 'lib_Users', name: 'Me' };
const audit = { requestable: 'Shop.Audit', project: 'Shop', name: 'Audit' };

/** what is read of the rendered notice, without its icon */
const read = (/** @type {any[]} */ calls) => {
	const notice = /** @type {NonNullable<ReturnType<typeof privateCallsNotice>>} */ (
		privateCallsNotice(calls, 'Shop')
	);
	const html = render(StudioPrivateCallsNotice, { props: { notice } }).body;
	const text = html
		.replace(/<svg[\s\S]*?<\/svg>/g, '')
		.replace(/<!--[\s\S]*?-->/g, '')
		.replace(/<[^>]+>/g, '')
		.replace(/&amp;/g, '&')
		.trim();
	return { html, text };
};

it('shows one sentence that begins with the name of the private requestable', () => {
	const { html, text } = read([replay]);
	expect(text).toBe(
		'Replay is private: the users of this application are refused until its Accessibility is Hidden or Public.'
	);
	expect(html).toContain('role="status"');
	// the name selects its requestable in the tree, and tells the page that calls it
	expect(html).toMatch(/<button type="button"[^>]*title="Select Shop\.Replay in the tree\s/);
	expect(html).toContain('Called by routes/+page.flow.svelte');
	// what each accessibility allows is told over the sentence
	expect(html).toContain('Hidden: a browser can call it');
});

it('writes several names as a sentence, without a space before a comma', () => {
	expect(read([replay, stock]).text).toMatch(
		/^Replay and Erp\.Stock are private: the users of this application are refused until their /
	);
	expect(read([replay, stock, me]).text).toMatch(
		/^Replay, Erp\.Stock and lib_Users\.Me are private: /
	);
	const { html, text } = read([replay, stock, me, audit]);
	expect(text).toMatch(/^Replay, Erp\.Stock, lib_Users\.Me and 1 other are private: /);
	expect(html.match(/<button /g)).toHaveLength(3);
	expect(html).toContain('title="Audit"');
});

it('names a requestable it cannot select without a button', () => {
	const { html, text } = read([{ requestable: 'Shop.Replay' }]);
	expect(text).toMatch(/^Replay is private: /);
	expect(html).not.toContain('<button');
});

it('shows two requestables whose names are written the same', () => {
	// a transaction of a connector Erp of the project, and a sequence of a project Erp
	const { html, text } = read([stock, { requestable: 'Erp.Stock', project: 'Erp', name: 'Stock' }]);
	expect(text).toMatch(/^Erp\.Stock and Erp\.Stock are private: /);
	expect(html.match(/<button /g)).toHaveLength(2);
});
