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

it('sets the next dates of the schedules at once, each on its own schedule', async () => {
	const list = (/** @type {string[]} */ names) =>
		`<admin>${names.map((name) => `<element type="ScheduleCron" category="schedules" name="${name}" enabled="true" cron="0 0 0 * * ?" info="${name} [0 0 0 * * ?]"/>`).join('')}</admin>`;
	let names = ['removed', 'first', 'last'];
	/** @type {Record<string, () => void>} */
	const answer = {};
	const xml = (/** @type {string} */ body) =>
		new Response(body, { headers: { 'content-type': 'text/xml' } });
	vi.mocked(fetch).mockImplementation(async (url, request) => {
		if (!String(url).includes('CronCalculator')) return xml(list(names));
		const name = String(new URLSearchParams(String(request?.body)).get('name'));
		await new Promise((resolve) => (answer[name] = () => resolve(undefined)));
		return xml(`<admin><crons><nextTime>date of ${name}</nextTime></crons></admin>`);
	});
	const dates = () => Scheduler.schedules.map(({ next }) => next);
	const pause = () => new Promise((resolve) => setTimeout(resolve, 20));
	await Scheduler.refresh();
	answer.first();
	answer.removed();
	await pause();
	expect(dates()).toEqual([null, null, null]);
	// the list is read again meanwhile, without its first schedule
	const { last } = answer;
	names = ['first', 'last'];
	await Scheduler.refresh();
	last();
	await pause();
	expect(dates()).toEqual([['date of first'], ['date of last']]);
});
