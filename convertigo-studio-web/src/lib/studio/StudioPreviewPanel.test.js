import { render } from 'svelte/server';
import { beforeEach, expect, it, vi } from 'vitest';
import StudioPreviewPanel from './StudioPreviewPanel.svelte';

/** what the panel hands to the line of its private calls, and the projects the Studio knows */
const { handed, projects } = vi.hoisted(() => ({
	handed: /** @type {any[]} */ ([]),
	projects: /** @type {any[]} */ ([])
}));
// the line is rendered as it is: only what it receives is kept
vi.mock('./StudioPrivateCallsNotice.svelte', async (importOriginal) => {
	const original = /** @type {any} */ (await importOriginal());
	return {
		default: (/** @type {any} */ renderer, /** @type {any} */ props) => {
			handed.push(props);
			return original.default(renderer, props);
		}
	};
});
vi.mock('#lib/common/Projects.svelte.js', () => ({ default: { projects } }));

const replay = { requestable: 'Shop.Replay', project: 'Shop', name: 'Replay', sources: [] };
/** what the builder of Shop told at the last refresh of the project */
const told = { projectName: 'Shop', calls: [replay] };
/** the application served by its development server */
const served = 'http://localhost:28080/convertigo/gw/ticket/';
const show = (/** @type {Record<string, any>} */ props) =>
	render(StudioPreviewPanel, { props }).body;

beforeEach(() => {
	handed.length = 0;
	projects.length = 0;
});

it('tells the private calls of the application it shows, in a line of its toolbar', () => {
	const body = show({ projectName: 'Shop', previewUrlOverride: served, privateCalls: told });
	expect(handed).toHaveLength(1);
	expect(handed[0].notice.names.map((/** @type {any} */ name) => name.id)).toEqual([
		'Shop.sq:Replay'
	]);
	// above the frame of the application, which it does not cover
	const toolbar = body.slice(body.indexOf('studio-preview__bar'), body.indexOf('</form>'));
	expect(toolbar).toContain('studio-private-calls');
	expect(toolbar).toContain(
		'is private: the users of this application are refused until its Accessibility is Hidden or Public.'
	);
});

it('tells nothing for an application that calls no private requestable', () => {
	const body = show({
		projectName: 'Shop',
		previewUrlOverride: served,
		privateCalls: { projectName: 'Shop', calls: [] }
	});
	expect(handed).toHaveLength(0);
	expect(body).toContain('studio-preview__bar');
	expect(body).not.toContain('studio-private-calls');
});

it('tells them no more once the application stops', () => {
	// its development server stopped, and the project has no built application
	projects.push({ name: 'Shop', hasFrontend: 'false' });
	const body = show({ projectName: 'Shop', launch: { status: 'idle' }, privateCalls: told });
	expect(body).toContain('The application of Shop is not started.');
	expect(handed).toHaveLength(0);
	expect(body).not.toContain('studio-private-calls');
});

it('tells them no more when another project is previewed', () => {
	const body = show({ projectName: 'Other', previewUrlOverride: served, privateCalls: told });
	expect(body).toContain('studio-preview__bar');
	expect(handed).toHaveLength(0);
	expect(body).not.toContain('studio-private-calls');
});

it('selects the requestable in the tree when its name is chosen', () => {
	const onRevealRequestable = vi.fn();
	show({
		projectName: 'Shop',
		previewUrlOverride: served,
		privateCalls: told,
		onRevealRequestable
	});
	// what the button of a name calls, with the id of its requestable
	handed[0].onReveal(handed[0].notice.names[0].id);
	expect(onRevealRequestable).toHaveBeenCalledExactlyOnceWith('Shop.sq:Replay');
});
