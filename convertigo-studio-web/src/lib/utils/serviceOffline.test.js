// @vitest-environment svelte-client
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

vi.mock('$app/navigation', () => ({ goto: vi.fn() }));
vi.mock('@skeletonlabs/skeleton-svelte', () => ({
	createToaster: () => ({ error: vi.fn(), success: vi.fn() })
}));

/** @type {typeof import('./service.js').call} */
let call;

beforeEach(async () => {
	// each test starts with the server reachable
	vi.resetModules();
	vi.stubGlobal('location', { pathname: '/studio/' });
	vi.stubGlobal('localStorage', { getItem: () => null, setItem: () => {} });
	({ call } = await import('./service.js'));
});

afterEach(() => vi.unstubAllGlobals());

it.each([
	['a gateway without its server', async () => new Response('', { status: 503 })],
	[
		'a lost network',
		async () => {
			throw new TypeError('Failed to fetch');
		}
	]
])('tells %s as an error, and the calls not sent after it', async (_, fetch) => {
	const fetched = vi.fn(fetch);
	vi.stubGlobal('fetch', fetched);
	expect(await call('projects.Save')).toMatchObject({ offline: true, isError: true });
	expect(await call('projects.Save')).toMatchObject({ offline: true, isError: true });
	expect(fetched).toHaveBeenCalledOnce();
});

it('tells an instance unreachable from the server as an error', async () => {
	vi.stubGlobal('fetch', async () => {
		return new Response('', { status: 503, headers: { 'X-C8O-Instance-Unreachable': 'route-b' } });
	});
	expect(await call('projects.Save')).toMatchObject({ instanceUnreachable: true, isError: true });
});
