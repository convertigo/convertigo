import { studioBuilderFailure } from './studioBuilder';

/**
 * What the Studio knows of the launch of the application of a project by its frontend builder, which the
 * preview tells while it has no application to show: idle once the builder is known to offer its
 * development server, starting while its start runs, failed with what the start answered.
 * @typedef {{ status: 'idle' | 'starting' | 'failed', failure?: unknown }} FrontendLaunch
 */

const DEV_OPEN = 'frontbuilder.svelte.dev.open';
const DEV_START = 'frontbuilder.svelte.dev.start';

/**
 * @param {any} response the context menu of an object of the tree
 * @returns {{ open: any, start: any }} the actions of the development server a frontend builder offers
 *  there: the one that shows it while it runs, the one that starts it while it is stopped, else null
 */
export function frontendDevActions(response) {
	const items = Array.isArray(response?.menu?.items)
		? response.menu.items
		: Array.isArray(response?.items)
			? response.items
			: [];
	const offered = (/** @type {string} */ id) =>
		items.find((/** @type {any} */ item) => item?.id === id && item?.enabled !== false) ?? null;
	return { open: offered(DEV_OPEN), start: offered(DEV_START) };
}

/**
 * @param {any} action an action of a context menu
 * @returns {boolean} whether it starts a stopped development server, which takes the time of the installs
 *  and of the generation
 */
export function startsFrontend(action) {
	return action?.id === DEV_START;
}

/**
 * Looks for the development server of the application of a project on the frontend builders it may have.
 * @param {string[]} candidates the ids of these builders, the preferred one first
 * @param {(id: string) => Promise<any>} menu reads the context menu of an object of the tree
 * @param {boolean} startWhenStopped whether a stopped server is to start: the first builder that offers
 *  either action is then taken, without asking the next ones
 * @returns {Promise<{ nodeId: string, action: any } | null>} the action that shows the server of the
 *  first builder running one, else the action that starts the first stopped one, else null: the project
 *  has no application a frontend builder can start
 */
export async function frontendDevTarget(candidates, menu, startWhenStopped) {
	/** @type {{ nodeId: string, action: any } | null} */
	let stopped = null;
	for (const nodeId of candidates) {
		const { open, start } = frontendDevActions(await menu(nodeId));
		if (open) {
			return { nodeId, action: open };
		}
		if (start && !stopped) {
			stopped = { nodeId, action: start };
			if (startWhenStopped) {
				break;
			}
		}
	}
	return stopped;
}

/**
 * @param {any} result what the start of a development server answered
 * @returns {FrontendLaunch} how the launch ended: failed with the reason the answer gives, as the output of
 *  its failed step, else idle, as the application is served or its builder offers to start it again
 */
export function frontendLaunchEnd(result) {
	return result?.ok === false || result?.isError
		? { status: 'failed', failure: studioBuilderFailure(result) }
		: { status: 'idle' };
}

/**
 * @param {any} action an action of the menu of a frontend builder, once run
 * @param {any} result what it answered
 * @returns {boolean} whether the answer gives the address of the served application: its development
 *  server started, or was found running, as one started from elsewhere
 */
export function servesFrontend(action, result) {
	return (
		(action?.id === DEV_START || action?.id === DEV_OPEN) &&
		result?.ok !== false &&
		!result?.isError &&
		Boolean(result?.openUrl)
	);
}

/**
 * @param {FrontendLaunch | undefined} launch what is known of the launch of the application of a project
 * @param {any} action an action of the menu of its frontend builder, once run
 * @param {any} result what it answered
 * @returns {FrontendLaunch | undefined} what is known then: how a start ended; a failed launch is over
 *  once the application is served, as by a server started from elsewhere and found running; else the same
 */
export function frontendLaunchAfter(launch, action, result) {
	if (startsFrontend(action)) {
		return frontendLaunchEnd(result);
	}
	return launch?.status === 'failed' && servesFrontend(action, result)
		? { status: 'idle' }
		: launch;
}

/**
 * What the preview shows of the application of a project: the application when it is served or built,
 * else what is known of its launch. A launch that runs or just failed is told first: the application
 * known before, as its build or the address of a server that stopped, is not the one asked. An answer
 * that serves the application ends a failed launch (frontendLaunchAfter). Only a project without a built
 * application and without a frontend builder that offers to start one has none.
 * @param {{ projectName?: string, served?: boolean, built?: boolean, launch?: FrontendLaunch['status'] | '' }} preview
 *  served: an address is given for the application, as the one of its development server; built: the
 *  project has its production build, or is not known to lack it; launch: the launch of its application
 * @returns {'application' | 'starting' | 'failed' | 'stopped' | 'none' | 'project'} project when no
 *  project is chosen
 */
export function frontendPreviewState({ projectName, served, built, launch }) {
	if (projectName && (launch === 'starting' || launch === 'failed')) {
		return launch;
	}
	if (served || (projectName && built)) {
		return 'application';
	}
	if (!projectName) {
		return 'project';
	}
	return launch === 'idle' ? 'stopped' : 'none';
}
