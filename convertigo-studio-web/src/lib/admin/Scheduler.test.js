// @vitest-environment svelte-client
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

vi.mock('@skeletonlabs/skeleton-svelte', () => ({ createToaster: () => ({}) }));
vi.mock('$app/navigation', () => ({ goto: vi.fn() }));
vi.mock('$app/paths', () => ({ resolve: (path) => path }));
vi.mock('#lib/common/Authentication.svelte.js', () => ({
	default: { authenticated: true, revision: 0 }
}));

const { default: Scheduler } = await import('./Scheduler.svelte.js');

const job = `<admin service="List">
	<element type="SequenceConvertigoJob" category="jobs" name="job" enabled="true">
		<parameter name="code"><value>01000</value></parameter>
		<parameter name="price"><value>1.10</value><value>2</value></parameter>
		<parameter name="flag"><value>true</value></parameter>
		<parameter name="empty"><value/></parameter>
		<parameter name="spaces"><value>  ABC  </value><value>  </value></parameter>
	</element>
</admin>`;

beforeEach(() => {
	vi.stubGlobal('localStorage', { getItem: () => null, setItem() {} });
	vi.stubGlobal(
		'fetch',
		vi.fn(async () => new Response(job, { headers: { 'content-type': 'text/xml' } }))
	);
});

afterEach(() => vi.unstubAllGlobals());

it('reads the parameters of a job as they were typed', async () => {
	await Scheduler.refresh();
	expect(Scheduler.jobs[0].parameterMap).toEqual({
		code: ['01000'],
		price: ['1.10', '2'],
		flag: ['true'],
		empty: [''],
		spaces: ['  ABC  ', '  ']
	});
});

it('changes the state of a job without sending what the list read', async () => {
	await Scheduler.refresh();
	vi.mocked(fetch).mockClear();
	await Scheduler.setEnabled(Scheduler.jobs[0], false);
	const [url, request] = vi.mocked(fetch).mock.calls[0];
	expect(url).toContain('scheduler.CreateScheduledElements');
	expect(String(request?.body)).toBe(
		'edit=true&stateOnly=true&exname=job&type=schedulerNewSequenceConvertigoJob&enabled=false'
	);
});
