// @vitest-environment svelte-client
/* global $effect */
import { flushSync } from 'svelte';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('#lib/utils/service.js', () => ({
	call: vi.fn(),
	abortPendingCalls: vi.fn(),
	checkArray: (value) => (value == null ? [] : Array.isArray(value) ? value : [value]),
	getNestedProperty: vi.fn(),
	setNestedProperty: vi.fn()
}));

const {
	default: ServiceHelper,
	guardRefresh,
	guardUnsavedChanges,
	refreshPage
} = await import('./ServiceHelper.svelte.js');

/** Lets the pending service answers and the effects run. */
async function settle() {
	for (let i = 0; i < 10; i++) {
		await Promise.resolve();
	}
	flushSync();
}

/** A store whose service answers { items: [n] } for the nth call, unless prepared otherwise. */
function createStore(options = {}) {
	const service = vi.fn(async () => /** @type {any} */ ({ items: [service.mock.calls.length] }));
	const store = ServiceHelper({ defValues: { items: [] }, needAuth: false, service, ...options });
	return { store, service };
}

/** Reads the store from an effect, as a displayed component does; returns its unmount. */
function display(store) {
	const unmount = $effect.root(() => {
		$effect(() => {
			store.items;
		});
	});
	flushSync();
	return async () => {
		unmount();
		await settle();
	};
}

function setVisibility(state) {
	Object.assign(document, { visibilityState: state });
	document.dispatchEvent(new Event('visibilitychange'));
}

describe('Page refresh', () => {
	const cleanups = [];

	afterEach(async () => {
		while (cleanups.length) {
			await cleanups.pop()();
		}
		vi.useRealTimers();
		setVisibility('visible');
	});

	it('reloads only the stores read by a displayed component', async () => {
		const shown = createStore();
		const left = createStore();
		const hidden = createStore();
		cleanups.push(display(shown.store));
		const unmountLeft = display(left.store);
		await settle();
		hidden.store.refresh();
		await settle();
		expect([shown, left, hidden].map(({ service }) => service.mock.calls.length)).toEqual([
			1, 1, 1
		]);

		await unmountLeft();
		expect(await refreshPage()).toBe(true);
		expect([shown, left, hidden].map(({ service }) => service.mock.calls.length)).toEqual([
			2, 1, 1
		]);
		expect(shown.store.items).toEqual([2]);
	});

	it('keeps the values until the new ones arrive, without showing a loading state', async () => {
		const { store, service } = createStore();
		cleanups.push(display(store));
		await settle();
		expect(store.items).toEqual([1]);

		/** @type {(value: any) => void} */
		let answer = () => {};
		service.mockImplementationOnce(() => new Promise((resolve) => (answer = resolve)));
		const refreshing = refreshPage();
		await settle();
		expect(service).toHaveBeenCalledTimes(2);
		expect(store.items).toEqual([1]);
		expect(store.loading).toBe(false);
		expect(store.init).toBe(true);

		answer({ items: ['new'] });
		await refreshing;
		expect(store.items).toEqual(['new']);
	});

	it('leaves out a store that holds the user input', async () => {
		const { store, service } = createStore({ pageRefresh: false });
		cleanups.push(display(store));
		await settle();
		await refreshPage();
		expect(service).toHaveBeenCalledTimes(1);
	});

	it('joins a call in progress, and an explicit refresh after a change replaces it', async () => {
		const { store, service } = createStore();
		cleanups.push(display(store));
		await settle();
		const answers = [];
		service.mockImplementation(() => new Promise((resolve) => answers.push(resolve)));
		const background = refreshPage();
		const joined = refreshPage();
		await settle();
		expect(service).toHaveBeenCalledTimes(2);

		const explicit = store.refresh();
		await settle();
		expect(service).toHaveBeenCalledTimes(3);
		expect(store.loading).toBe(true);
		answers[1]({ items: ['after the change'] });
		answers[0]({ items: ['before the change'] });
		await Promise.all([background, joined, explicit]);
		expect(store.items).toEqual(['after the change']);
		expect(store.loading).toBe(false);
	});

	it('calls the service again after an answer without data (server offline)', async () => {
		const { store, service } = createStore();
		cleanups.push(display(store));
		await settle();
		service.mockResolvedValueOnce({ error: 'Server unreachable', offline: true });
		await refreshPage();
		expect(store.items).toEqual([1]);
		await refreshPage();
		expect(service).toHaveBeenCalledTimes(3);
		expect(store.items).toEqual([3]);
	});
});

describe('Poll', () => {
	const cleanups = [];

	beforeEach(() => {
		vi.useFakeTimers();
	});

	afterEach(async () => {
		while (cleanups.length) {
			await cleanups.pop()();
		}
		vi.useRealTimers();
		setVisibility('visible');
	});

	it('polls while the store is displayed and the browser tab visible', async () => {
		const { store, service } = createStore({ delay: 2000 });
		const unmount = display(store);
		await settle();
		expect(service).toHaveBeenCalledTimes(1);
		await vi.advanceTimersByTimeAsync(4000);
		expect(service).toHaveBeenCalledTimes(3);

		setVisibility('hidden');
		await vi.advanceTimersByTimeAsync(10000);
		expect(service).toHaveBeenCalledTimes(3);

		setVisibility('visible');
		await settle();
		expect(service).toHaveBeenCalledTimes(4);
		await vi.advanceTimersByTimeAsync(2000);
		expect(service).toHaveBeenCalledTimes(5);

		await unmount();
		await vi.advanceTimersByTimeAsync(10000);
		expect(service).toHaveBeenCalledTimes(5);
		expect(store.items).toEqual([5]);
	});

	it('polls for the page that asks it, until the page stops it', async () => {
		const { store, service } = createStore();
		cleanups.push(display(store));
		await settle();
		const stop = store.poll(10000);
		await vi.advanceTimersByTimeAsync(20000);
		expect(service).toHaveBeenCalledTimes(3);
		expect(store.items).toEqual([3]);

		stop();
		await vi.advanceTimersByTimeAsync(20000);
		expect(service).toHaveBeenCalledTimes(3);
	});

	it('does not poll a store that is not displayed', async () => {
		const { store, service } = createStore();
		const stop = store.poll(10000);
		await vi.advanceTimersByTimeAsync(30000);
		expect(service).not.toHaveBeenCalled();
		stop();
	});
});

describe('Unsaved changes', () => {
	const cleanups = [];

	afterEach(async () => {
		while (cleanups.length) {
			await cleanups.pop()();
		}
	});

	it('keeps the page as is when a check refuses the refresh', async () => {
		const { store, service } = createStore();
		cleanups.push(display(store));
		await settle();
		const removeGuard = guardRefresh(() => false);
		const other = vi.fn();
		expect(await refreshPage(other)).toBe(false);
		expect(other).not.toHaveBeenCalled();
		expect(service).toHaveBeenCalledTimes(1);

		removeGuard();
		expect(await refreshPage(other)).toBe(true);
		expect(other).toHaveBeenCalledTimes(1);
		expect(service).toHaveBeenCalledTimes(2);
	});

	it('asks for a confirmation only while the page has unsaved changes', async () => {
		const { store, service } = createStore();
		cleanups.push(display(store));
		await settle();
		let hasChanges = false;
		const modalYesNo = { open: vi.fn() };
		cleanups.push(guardUnsavedChanges(() => hasChanges, modalYesNo));

		expect(await refreshPage()).toBe(true);
		expect(modalYesNo.open).not.toHaveBeenCalled();

		hasChanges = true;
		modalYesNo.open.mockResolvedValueOnce(false);
		expect(await refreshPage()).toBe(false);
		expect(modalYesNo.open).toHaveBeenCalledWith({
			title: 'You have unsaved changes!',
			message: 'Are you sure you want to continue?'
		});
		expect(service).toHaveBeenCalledTimes(2);

		modalYesNo.open.mockResolvedValueOnce(true);
		expect(await refreshPage()).toBe(true);
		expect(service).toHaveBeenCalledTimes(3);
	});
});
