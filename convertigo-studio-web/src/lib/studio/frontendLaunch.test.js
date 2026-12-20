import { readableError } from '#lib/utils/readableError.js';
import { describe, expect, it, vi } from 'vitest';
import {
	frontendDevActions,
	frontendDevTarget,
	frontendLaunchAfter,
	frontendLaunchEnd,
	frontendPreviewState,
	servesFrontend,
	startsFrontend
} from './frontendLaunch.js';

const open = { id: 'frontbuilder.svelte.dev.open', enabled: true };
const start = { id: 'frontbuilder.svelte.dev.start', enabled: true };
const off = (/** @type {any} */ action) => ({ ...action, enabled: false });
/** the context menu of a builder whose development server runs, and of one whose server is stopped */
const running = { menu: { items: [off(start), open] } };
const stopped = { menu: { items: [start, off(open)] } };
const none = { menu: { items: [] } };

describe('The preview of the application of a project', () => {
	it('shows the application that is served or built', () => {
		expect(frontendPreviewState({ projectName: 'P', served: true, built: true })).toBe(
			'application'
		);
		expect(frontendPreviewState({ projectName: 'P', served: false, built: true })).toBe(
			'application'
		);
		// the development server of a project that was never built
		expect(frontendPreviewState({ projectName: 'P', served: true, built: false })).toBe(
			'application'
		);
		expect(
			frontendPreviewState({ projectName: 'P', served: true, built: false, launch: 'idle' })
		).toBe('application');
	});

	it('tells a frontend that is not started apart from a project without frontend', () => {
		expect(
			frontendPreviewState({ projectName: 'P', served: false, built: false, launch: 'idle' })
		).toBe('stopped');
		expect(frontendPreviewState({ projectName: 'P', served: false, built: false })).toBe('none');
		expect(
			frontendPreviewState({ projectName: 'P', served: false, built: false, launch: '' })
		).toBe('none');
	});

	it('shows the built application rather than tell its development server is stopped', () => {
		expect(
			frontendPreviewState({ projectName: 'P', served: false, built: true, launch: 'idle' })
		).toBe('application');
	});

	it.each(['starting', 'failed'])(
		'tells a launch %s, even over the application known before: its build, or an older address',
		(launch) => {
			const told = /** @type {'starting' | 'failed'} */ (launch);
			expect(
				frontendPreviewState({ projectName: 'P', served: false, built: false, launch: told })
			).toBe(launch);
			expect(
				frontendPreviewState({ projectName: 'P', served: false, built: true, launch: told })
			).toBe(launch);
			// the address of a development server that stopped by itself, whose start was just asked: an answer
			// that serves the application ends a failed launch, see what is known after an action
			expect(
				frontendPreviewState({ projectName: 'P', served: true, built: true, launch: told })
			).toBe(launch);
		}
	);

	it('asks for a project when none is chosen', () => {
		expect(frontendPreviewState({ projectName: '', served: false, built: true })).toBe('project');
		expect(frontendPreviewState({ served: false, built: false, launch: 'failed' })).toBe('project');
	});
});

describe('The development server a frontend builder offers', () => {
	it('is read from the menu of the builder, whatever wraps its items', () => {
		expect(frontendDevActions(running)).toEqual({ open, start: null });
		expect(frontendDevActions({ items: [start] })).toEqual({ open: null, start });
		expect(frontendDevActions(none)).toEqual({ open: null, start: null });
		expect(frontendDevActions(undefined)).toEqual({ open: null, start: null });
	});

	it('takes an action without a state as offered', () => {
		expect(frontendDevActions({ items: [{ id: start.id }] }).start).toEqual({ id: start.id });
	});

	it('knows the action that starts a server from the one that shows it', () => {
		expect(startsFrontend(start)).toBe(true);
		expect(startsFrontend(open)).toBe(false);
		expect(startsFrontend(undefined)).toBe(false);
	});
});

describe('The development server of a project', () => {
	/** @param {Record<string, any>} menus the menu of each builder */
	const menuOf = (menus) => vi.fn(async (/** @type {string} */ id) => menus[id] ?? none);

	it('is shown when a builder runs it, even one tried after a stopped one', async () => {
		const menu = menuOf({ first: stopped, second: running });
		expect(await frontendDevTarget(['first', 'second'], menu, false)).toEqual({
			nodeId: 'second',
			action: open
		});
		expect(menu.mock.calls).toEqual([['first'], ['second']]);
	});

	it('is known as stopped when no builder runs it: the first one that can start it', async () => {
		const menu = menuOf({ second: stopped, third: stopped });
		expect(await frontendDevTarget(['first', 'second', 'third'], menu, false)).toEqual({
			nodeId: 'second',
			action: start
		});
		expect(menu).toHaveBeenCalledTimes(3);
	});

	it('starts on the first builder that offers it, without asking the next ones', async () => {
		const menu = menuOf({ first: stopped, second: running });
		expect(await frontendDevTarget(['first', 'second'], menu, true)).toEqual({
			nodeId: 'first',
			action: start
		});
		expect(menu.mock.calls).toEqual([['first']]);
	});

	it('shows the server of the first builder rather than start it again', async () => {
		const menu = menuOf({ first: running });
		expect(await frontendDevTarget(['first', 'second'], menu, true)).toEqual({
			nodeId: 'first',
			action: open
		});
		expect(menu.mock.calls).toEqual([['first']]);
	});

	it.each([true, false])(
		'is none for a project without frontend builder (start when stopped: %s)',
		async (startWhenStopped) => {
			expect(await frontendDevTarget(['first', 'second'], menuOf({}), startWhenStopped)).toBeNull();
			expect(await frontendDevTarget([], menuOf({}), startWhenStopped)).toBeNull();
		}
	);
});

describe('The end of the launch of an application', () => {
	it('is idle once the application is served', () => {
		expect(frontendLaunchEnd({ ok: true, openUrl: '/viewer/' })).toEqual({ status: 'idle' });
	});

	it('is idle when the start answers nothing to show, as a request given up', () => {
		expect(frontendLaunchEnd({ aborted: true })).toEqual({ status: 'idle' });
		expect(frontendLaunchEnd(undefined)).toEqual({ status: 'idle' });
	});

	it('fails with the line of the failed step as its reason, the rest as its details', () => {
		const launch = frontendLaunchEnd({
			ok: false,
			title: 'Provider',
			message: 'Provider action failed: install.',
			refresh: false,
			details: {
				action: 'install',
				steps: [
					{ action: 'installBuilder', ok: true, exitCode: 0, skipped: true },
					{ action: 'generate', ok: false, exitCode: 1, stdout: 'DECLARATION_DUPLICATE: a in b\n' }
				]
			}
		});
		expect(launch.status).toBe('failed');
		const readable = readableError(launch.failure);
		expect(readable).toMatchObject({
			title: 'Provider action failed: install.',
			message: 'DECLARATION_DUPLICATE: a in b',
			hint: ''
		});
		// what the preview shows folded: the steps of the launch, the failed one among them
		expect(readable.details).toContain('"action": "generate"');
	});

	it('fails with the code and the hint a refused start gives', () => {
		const launch = frontendLaunchEnd({
			ok: false,
			error: {
				code: 'RESOURCE_ROOT_NOT_FOUND',
				operation: 'frontbuilder',
				path: '',
				message: 'The resources of the builder are unavailable.',
				hint: 'Load the project of the builder.'
			}
		});
		expect(launch.status).toBe('failed');
		expect(readableError(launch.failure)).toMatchObject({
			message: 'The resources of the builder are unavailable.',
			hint: 'Load the project of the builder.',
			code: 'RESOURCE_ROOT_NOT_FOUND'
		});
	});

	it('fails with the error of a service that did not run the start', () => {
		const launch = frontendLaunchEnd({ error: 'Unable to reach the builder', isError: true });
		expect(launch.status).toBe('failed');
		expect(readableError(launch.failure).message).toBe('Unable to reach the builder');
	});
});

describe('What is known of a launch after an action of the development server', () => {
	const failed = /** @type {const} */ ({ status: 'failed', failure: { message: 'no' } });
	const served = { ok: true, openUrl: '/viewer/' };

	it('is how a start ended', () => {
		expect(frontendLaunchAfter({ status: 'starting' }, start, served)).toEqual({ status: 'idle' });
		expect(frontendLaunchAfter(undefined, start, served)).toEqual({ status: 'idle' });
		expect(frontendLaunchAfter({ status: 'starting' }, start, { ok: false })?.status).toBe(
			'failed'
		);
	});

	it('ends a failed launch once the server is found running, as one started from elsewhere', () => {
		expect(servesFrontend(open, served)).toBe(true);
		expect(frontendLaunchAfter(failed, open, served)).toEqual({ status: 'idle' });
		// the preview then shows the application the answer serves
		expect(
			frontendPreviewState({
				projectName: 'P',
				served: true,
				built: false,
				launch: frontendLaunchAfter(failed, open, served)?.status
			})
		).toBe('application');
	});

	it('keeps a failed launch when the server is not shown', () => {
		expect(servesFrontend(open, { ok: false, message: 'not running' })).toBe(false);
		expect(frontendLaunchAfter(failed, open, { ok: false, message: 'not running' })).toBe(failed);
		expect(frontendLaunchAfter(failed, open, { error: 'unreachable', isError: true })).toBe(failed);
		// an answer without the address of the application
		expect(servesFrontend(open, { ok: true })).toBe(false);
		expect(frontendLaunchAfter(failed, open, { ok: true })).toBe(failed);
	});

	it('keeps what is known after another action', () => {
		const starting = /** @type {const} */ ({ status: 'starting' });
		expect(frontendLaunchAfter(starting, open, served)).toBe(starting);
		expect(frontendLaunchAfter(failed, { id: 'frontbuilder.svelte.build' }, served)).toBe(failed);
		expect(frontendLaunchAfter(undefined, open, served)).toBeUndefined();
		expect(servesFrontend({ id: 'frontbuilder.svelte.build' }, served)).toBe(false);
		expect(servesFrontend(start, served)).toBe(true);
	});
});
