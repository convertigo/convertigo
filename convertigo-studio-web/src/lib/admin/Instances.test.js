import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('#lib/utils/service.js', () => ({
	call: vi.fn(),
	getUrl: () => '/convertigo/admin/services/'
}));

const pods = [
	{ instanceId: 'convertigo-pod-a', routingId: 'route-a' },
	{ instanceId: 'convertigo-pod-b', routingId: 'route-b' }
];
let Instances;
let call;

beforeEach(async () => {
	vi.resetModules();
	({ default: Instances } = await import('./Instances.svelte.js'));
	call = vi.mocked((await import('#lib/utils/service.js')).call);
	call.mockReset();
	call.mockResolvedValue({ storeMode: 'redis', instances: pods, localRoutingId: 'route-a' });
});

const response = (headers) => ({
	headers: new Headers(typeof headers === 'string' ? { 'X-C8O-Instance': headers } : headers)
});

describe('Administration instance routing', () => {
	it('keeps the pod names as metadata and sends only the routing address', async () => {
		await Instances.refresh();
		expect(call).toHaveBeenCalledWith('engine.ListInstances', {}, { instance: '' });
		expect(Instances.instances).toEqual(pods);
		expect(Instances.activeName).toBe('convertigo-pod-a');
		const headers = {};
		Instances.apply(headers);
		expect(headers).toEqual({ 'x-c8o-instance': 'route-a' });
	});

	it('distinguishes the chosen target from the last pod that answered', async () => {
		await Instances.refresh();
		Instances.current = 'route-b';
		expect(Instances.activeName).toBe('convertigo-pod-a');
		const revision = Instances.apply({});
		Instances.update(response('route-b'), revision);
		expect(Instances.activeName).toBe('convertigo-pod-b');
	});

	it('ignores delayed replies from requests sent before a selection change', async () => {
		await Instances.refresh();
		const previous = Instances.apply({});
		Instances.current = 'route-b';
		Instances.update(response('route-a'), previous);
		expect(Instances.current).toBe('route-b');
		Instances.update(response('route-b'));
		expect(Instances.activeName).toBe('convertigo-pod-b');
	});

	it('keeps a target whose discovery entry expired among the options instead of switching to the local pod', async () => {
		await Instances.refresh();
		Instances.current = 'route-b';
		call.mockResolvedValue({ storeMode: 'redis', instances: [pods[0]], localRoutingId: 'route-a' });
		await Instances.refresh(true);
		expect(Instances.instances).toEqual([pods[0]]);
		expect(Instances.current).toBe('route-b');
		expect(Instances.options).toEqual([
			{ value: 'route-a', text: 'convertigo-pod-a' },
			{ value: 'route-b', text: 'convertigo-pod-b' }
		]);
	});

	it('names an instance as the selector does, even once its discovery entry expired', async () => {
		expect(Instances.nameOf('route-b')).toBe('route-b');
		await Instances.refresh();
		call.mockResolvedValue({ storeMode: 'redis', instances: [pods[0]], localRoutingId: 'route-a' });
		await Instances.refresh(true);
		expect(Instances.nameOf('route-a')).toBe('convertigo-pod-a');
		expect(Instances.nameOf('route-b')).toBe('convertigo-pod-b');
		Instances.reset();
		expect(Instances.nameOf('route-b')).toBe('route-b');
	});

	it('does not lose the selection when discovery fails', async () => {
		await Instances.refresh();
		Instances.current = 'route-b';
		call.mockResolvedValue({ error: 'Authentication failure' });
		await Instances.refresh(true);
		expect(Instances.current).toBe('route-b');
		expect(Instances.instances).toEqual(pods);
	});

	it('uses the opaque selection in the EventSource query', async () => {
		await Instances.refresh();
		Instances.current = 'route-b';
		const { adminEventsUrl } = await import('./adminEvents.js');
		const url = new URL(adminEventsUrl('*', { origin: 'http://localhost', xsrfToken: 'token' }));
		expect(url.searchParams.get('__instance')).toBe('route-b');
		expect(url.href).not.toContain('convertigo-pod');
	});

	it('keeps the chosen routing address when forwarding fails', async () => {
		await Instances.refresh();
		Instances.current = 'route-b';
		expect(
			Instances.update(
				response({
					'X-C8O-Instance': 'route-b',
					'X-C8O-Instance-Unreachable': 'route-b',
					'X-C8O-Instance-Local': 'route-a',
					'X-C8O-Instance-Error': 'SocketTimeoutException: Connect timed out'
				})
			)
		).toBe(true);
		expect(Instances.current).toBe('route-b');
		expect(Instances.activeName).toBe('convertigo-pod-a');
		expect(Instances.unreachable).toEqual({
			instance: 'route-b',
			local: 'route-a',
			cause: 'SocketTimeoutException: Connect timed out'
		});
	});

	it('clears the report when the chosen instance answers again', () => {
		Instances.current = 'route-b';
		Instances.update(response({ 'X-C8O-Instance-Unreachable': 'route-b' }));
		expect(Instances.update(response('route-b'))).toBe(false);
		expect(Instances.unreachable).toBe(null);
	});

	it('clears the report when another instance is chosen', () => {
		Instances.current = 'route-b';
		Instances.update(response({ 'X-C8O-Instance-Unreachable': 'route-b' }));
		Instances.current = 'route-a';
		expect(Instances.unreachable).toBe(null);
	});

	it('ignores unreachable reports from requests sent before a selection change', async () => {
		await Instances.refresh();
		const revision = Instances.apply({});
		Instances.current = 'route-b';
		expect(Instances.update(response({ 'X-C8O-Instance-Unreachable': 'route-a' }), revision)).toBe(
			true
		);
		expect(Instances.current).toBe('route-b');
		expect(Instances.unreachable).toBe(null);
	});
	it.each([
		{ error: 'Instance unreachable' },
		{ error: 'Server unreachable', offline: true },
		{},
		null
	])('preserves the selector state when refreshing fails: %j', async (failure) => {
		await Instances.refresh();
		Instances.current = 'route-b';
		Instances.update(
			response({ 'X-C8O-Instance-Unreachable': 'route-b', 'X-C8O-Instance-Local': 'route-a' })
		);
		call.mockResolvedValue(failure);
		await Instances.refresh(true);
		expect(Instances.storeMode).toBe('redis');
		expect(Instances.instances).toEqual(pods);
		expect(Instances.current).toBe('route-b');
		expect(Instances.unreachable?.instance).toBe('route-b');
		expect(Instances.loading).toBe(false);
	});

	it('does not mistake a local or unidentified response for recovery of the chosen target', async () => {
		await Instances.refresh();
		Instances.current = 'route-b';
		Instances.update(response({ 'X-C8O-Instance-Unreachable': 'route-b' }));
		for (const headers of [{ 'X-C8O-Instance': 'route-a' }, {}]) {
			expect(Instances.update(response(headers))).toBe(Boolean(headers['X-C8O-Instance']));
			expect(Instances.current).toBe('route-b');
			expect(Instances.unreachable?.instance).toBe('route-b');
		}
		expect(Instances.update(response('route-b'))).toBe(false);
		expect(Instances.unreachable).toBe(null);
	});

	it('ignores a late outage response after the user explicitly selects the local instance', async () => {
		await Instances.refresh();
		Instances.current = 'route-a';
		expect(Instances.update(response({ 'X-C8O-Instance-Unreachable': 'route-b' }))).toBe(true);
		expect(Instances.current).toBe('route-a');
		expect(Instances.unreachable).toBe(null);
	});
	it('keeps the login and logout pages when a session is refused or ends, and mounts the others again', () => {
		const key = (route) => Instances.viewKey(route);
		const before = ['/(root)/login', '/(root)/logout', '/(app)/admin/symbols'].map(key);
		Instances.reset();
		expect(key('/(root)/login')).toBe(before[0]);
		expect(key('/(root)/logout')).toBe(before[1]);
		expect(key('/(app)/admin/symbols')).not.toBe(before[2]);
	});

	it('resets routing, discovery and the outage when a session ends', () => {
		const revision = Instances.revision;
		Instances.reset();
		const headers = {};
		Instances.apply(headers);
		expect(headers).toEqual({});
		expect(Instances.current).toBe('');
		expect(Instances.options).toEqual([]);
		expect(Instances.storeMode).toBe('');
		expect(Instances.unreachable).toBe(null);
		expect(Instances.revision).toBeGreaterThan(revision);
	});

	it('discovers instances without forwarding to the removed target', async () => {
		await Instances.refresh();
		Instances.current = 'route-b';
		vi.mocked(call).mockResolvedValueOnce({
			storeMode: 'redis',
			instances: [{ instanceId: 'pod-c', routingId: 'route-c' }]
		});
		await Instances.refresh(true);
		expect(call).toHaveBeenLastCalledWith('engine.ListInstances', {}, { instance: '' });
		expect(Instances.options).toEqual([
			{ value: 'route-c', text: 'pod-c' },
			{ value: 'route-b', text: 'convertigo-pod-b' }
		]);
	});

	it('ignores discovery and routing responses from a previous session', async () => {
		const revision = Instances.revision;
		/** @type {(value: any) => void} */
		let resolve = () => {
			throw new Error('Pending response was not initialized');
		};
		vi.mocked(call).mockImplementationOnce(
			() =>
				new Promise((done) => {
					resolve = done;
				})
		);
		const refreshing = Instances.refresh(true);
		Instances.reset();
		resolve({ storeMode: 'redis', instances: [{ instanceId: 'old-pod' }] });
		await refreshing;
		Instances.update(response({ 'X-C8O-Instance': 'old-pod' }), revision);
		expect(Instances.current).toBe('');
		expect(Instances.options).toEqual([]);
		expect(Instances.loading).toBe(false);
	});
});
