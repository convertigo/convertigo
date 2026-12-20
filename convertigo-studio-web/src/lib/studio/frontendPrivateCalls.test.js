import { describe, expect, it, vi } from 'vitest';
import {
	frontendPrivateCalls,
	latestPrivateCalls,
	privateCallsNotice,
	privateCallsOf,
	requestableTreeId
} from './frontendPrivateCalls.js';

const routes = '_flow/frontbuilder/svelte/model/Shop/src/routes';
/** what the state of a builder tells: a script-based requestable, a transaction, one of another project */
const replay = {
	requestable: 'Shop.Replay',
	project: 'Shop',
	name: 'Replay',
	sources: [`${routes}/+page.flow.svelte`, `${routes}/orders/+page.flow.svelte`]
};
const stock = {
	requestable: 'Shop.Erp.Stock',
	project: 'Shop',
	connector: 'Erp',
	name: 'Stock',
	sources: [`${routes}/+page.flow.svelte`]
};
const me = { requestable: 'lib_Users.Me', project: 'lib_Users', name: 'Me', sources: [] };
const audit = { requestable: 'Shop.Audit', project: 'Shop', name: 'Audit', sources: [] };
/** the context menu of a builder, as the service answers it */
const menuOf = (/** @type {any[]} */ ...states) => ({
	menu: { ok: true, items: [], builders: states.map((state) => ({ id: 'svelte', state })) }
});
/** the whole sentence the preview shows */
const sentence = (/** @type {any} */ notice) =>
	notice.names.map((/** @type {any} */ name) => name.before + name.label).join('') +
	notice.more +
	notice.text;

describe('The private requestables the application of a project calls', () => {
	it('are the ones the state of its frontend builder tells', () => {
		expect(privateCallsOf(menuOf({ serving: true, privateCalls: [replay, stock] }))).toEqual([
			replay,
			stock
		]);
		// the menu itself, without the answer of the service around it
		expect(privateCallsOf({ builders: [{ state: { privateCalls: [me] } }] })).toEqual([me]);
	});

	it('are none while the builder does not tell them, as with a source that does not parse', () => {
		expect(privateCallsOf(menuOf({ serving: true }))).toEqual([]);
		expect(privateCallsOf(menuOf({ privateCalls: [] }))).toEqual([]);
		expect(privateCallsOf({ menu: { ok: true, items: [] } })).toEqual([]);
		expect(privateCallsOf(undefined)).toEqual([]);
	});

	it('are told once for the applications of several builders', () => {
		expect(
			privateCallsOf(menuOf({ privateCalls: [replay, stock] }, {}, { privateCalls: [me, replay] }))
		).toEqual([replay, stock, me]);
	});

	it('are asked to the first builder that answers its state', async () => {
		const menu = vi.fn(async (/** @type {string} */ id) =>
			id === 'Shop.FlowEngine.frontends.builder_svelte'
				? menuOf({ privateCalls: [replay] })
				: { menu: { ok: true, items: [] } }
		);
		await expect(
			frontendPrivateCalls(
				['Shop.Other', 'Shop.FlowEngine.frontends.builder_svelte', 'Shop.x'],
				menu
			)
		).resolves.toEqual([replay]);
		expect(menu.mock.calls.map(([id]) => id)).toEqual([
			'Shop.Other',
			'Shop.FlowEngine.frontends.builder_svelte'
		]);
	});

	it('are none for a project without frontend builder', async () => {
		const menu = vi.fn(async () => ({ menu: { ok: true, items: [] } }));
		await expect(frontendPrivateCalls(['Ngx.FlowEngine', 'Ngx.Engine'], menu)).resolves.toEqual([]);
		expect(menu).toHaveBeenCalledTimes(2);
	});
});

describe('The private calls of the shown application, read in the background', () => {
	/** a read whose answer comes when the test gives it */
	function pending() {
		/** @type {Map<string, { resolve: (calls: any[]) => void, reject: (error: Error) => void }>} */
		const answers = new Map();
		const read = vi.fn(
			(/** @type {string} */ projectName) =>
				new Promise((resolve, reject) => answers.set(projectName, { resolve, reject }))
		);
		return { read, answers };
	}

	it('tell the latest read only: an answer that comes after a later read began is dropped', async () => {
		const { read, answers } = pending();
		const readCalls = latestPrivateCalls(read);
		const first = readCalls('Shop');
		const second = readCalls('Other');
		answers.get('Other')?.resolve([me]);
		answers.get('Shop')?.resolve([replay]);
		await expect(second).resolves.toEqual({ projectName: 'Other', calls: [me] });
		await expect(first).resolves.toBeNull();
	});

	it('are none when no application is shown, which clears what a read still running would tell', async () => {
		const { read, answers } = pending();
		const readCalls = latestPrivateCalls(read);
		const shown = readCalls('Shop');
		const hidden = readCalls('');
		answers.get('Shop')?.resolve([replay]);
		await expect(hidden).resolves.toEqual({ projectName: '', calls: [] });
		await expect(shown).resolves.toBeNull();
		expect(read).toHaveBeenCalledTimes(1);
	});

	it('are none, without an error, when the read fails', async () => {
		const readCalls = latestPrivateCalls(async () => {
			throw new Error('service unavailable');
		});
		await expect(readCalls('Shop')).resolves.toEqual({ projectName: 'Shop', calls: [] });
	});
});

describe('The requestable of a private call', () => {
	it('has the id of a sequence or of a transaction in the tree', () => {
		expect(requestableTreeId(replay)).toBe('Shop.sq:Replay');
		expect(requestableTreeId(stock)).toBe('Shop.cn:Erp.tr:Stock');
		expect(requestableTreeId(me)).toBe('lib_Users.sq:Me');
	});

	it('has none when its names are not told', () => {
		expect(requestableTreeId({ requestable: 'Shop.Replay' })).toBe('');
	});
});

describe('The sentence of the preview for the private calls of its application', () => {
	it('is not shown for an application that calls no private requestable', () => {
		expect(privateCallsNotice([], 'Shop')).toBeNull();
		expect(privateCallsNotice(undefined, 'Shop')).toBeNull();
	});

	it('names one requestable, tells what happens to the users and what to do', () => {
		const notice = privateCallsNotice([replay], 'Shop');
		expect(sentence(notice)).toBe(
			'Replay is private: the users of this application are refused until its Accessibility is Hidden or Public.'
		);
		expect(notice?.names).toEqual([
			{
				before: '',
				label: 'Replay',
				requestable: 'Shop.Replay',
				id: 'Shop.sq:Replay',
				title:
					'Select Shop.Replay in the tree\nCalled by routes/+page.flow.svelte, routes/orders/+page.flow.svelte'
			}
		]);
		// what each accessibility allows, as the engine applies them
		expect(notice?.hint.split('\n')).toEqual([
			'Private: from a browser, only an administration session allowed to run private requestables can call it; the server itself still can.',
			'Hidden: a browser can call it; the Test Platform lists it for the administration only, the WSDL does not.',
			'Public: a browser can call it; the Test Platform and the WSDL list it.'
		]);
	});

	it('names several requestables, the ones of another project with their project', () => {
		expect(sentence(privateCallsNotice([replay, me], 'Shop'))).toBe(
			'Replay and lib_Users.Me are private: the users of this application are refused until their Accessibility is Hidden or Public.'
		);
		const notice = privateCallsNotice([replay, stock, me], 'Shop');
		expect(sentence(notice).split(' are private')[0]).toBe('Replay, Erp.Stock and lib_Users.Me');
		expect(notice?.names.map((name) => name.id)).toEqual([
			'Shop.sq:Replay',
			'Shop.cn:Erp.tr:Stock',
			'lib_Users.sq:Me'
		]);
		// a call the check tells for the whole application has no source to name
		expect(notice?.names[2].title).toBe('Select lib_Users.Me in the tree');
	});

	it('names the first three and counts the others, which come as these are opened', () => {
		const four = privateCallsNotice([replay, stock, me, audit], 'Shop');
		expect(sentence(four).split(' are private')[0]).toBe(
			'Replay, Erp.Stock, lib_Users.Me and 1 other'
		);
		expect(four?.moreTitle).toBe('Audit');
		const five = privateCallsNotice(
			[replay, stock, me, audit, { requestable: 'Shop.Purge' }],
			'Shop'
		);
		expect(five?.more).toBe(' and 2 others');
		expect(five?.moreTitle).toBe('Audit, Purge');
		expect(five?.names).toHaveLength(3);
	});

	it('names a requestable whose names are not told, without a node to select', () => {
		const notice = privateCallsNotice([{ requestable: 'Shop.Replay' }], 'Shop');
		expect(notice?.names).toEqual([
			{ before: '', label: 'Replay', requestable: 'Shop.Replay', id: '', title: 'Shop.Replay' }
		]);
	});

	it('tells each requestable apart when their names are written the same', () => {
		// a transaction of a connector Erp of the project, and a sequence of a project Erp
		const sequence = { requestable: 'Erp.Stock', project: 'Erp', name: 'Stock' };
		const notice = privateCallsNotice([stock, sequence], 'Shop');
		expect(notice?.names.map((name) => name.label)).toEqual(['Erp.Stock', 'Erp.Stock']);
		expect(notice?.names.map((name) => name.requestable)).toEqual(['Shop.Erp.Stock', 'Erp.Stock']);
	});

	it('names a source from the src folder of its application, a folder of its own named src kept', () => {
		const notice = privateCallsNotice(
			[{ ...replay, sources: [`${routes}/src/+page.flow.svelte`] }],
			'Shop'
		);
		expect(notice?.names[0].title).toBe(
			'Select Shop.Replay in the tree\nCalled by routes/src/+page.flow.svelte'
		);
	});
});
