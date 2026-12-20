/**
 * A private requestable the application of a project calls, as the state of its frontend builder tells it
 * in its context menu (state.privateCalls): its qualified name, its names, and the sources of the
 * application whose calls name it.
 * @typedef {{ requestable: string, project?: string, connector?: string, name?: string, sources?: string[] }} PrivateCall
 */

/**
 * The private calls told for the application of a project, at the last refresh of this project.
 * @typedef {{ projectName: string, calls: PrivateCall[] }} PrivateCallsTold
 */

/**
 * What the preview tells of these calls: the names that begin its sentence, each with what is written
 * before it, the id of its requestable in the tree and its title; the ones not named; the end of the
 * sentence; and what each accessibility allows.
 * @typedef {{ names: { before: string, label: string, requestable: string, id: string, title: string }[], more: string, moreTitle: string, text: string, hint: string }} PrivateCallsNotice
 */

/** the names the preview shows, as the warnings of the editor: the next ones come as these are opened */
const SHOWN = 3;

/**
 * What the engine allows for each accessibility. Over HTTP, it executes a private requestable only for a
 * session of the administration that may execute them, and a hidden or a public one whatever the
 * session; the calls made inside the server are not checked. The Test Platform lists the hidden ones for
 * the administration only, and the WSDL only has the public ones.
 */
const HINT = [
	'Private: from a browser, only an administration session allowed to run private requestables can call it; the server itself still can.',
	'Hidden: a browser can call it; the Test Platform lists it for the administration only, the WSDL does not.',
	'Public: a browser can call it; the Test Platform and the WSDL list it.'
].join('\n');

/**
 * @param {any} response the context menu of a frontend builder
 * @returns {PrivateCall[]} the private requestables the applications of its builders call, each once; none
 *  when no builder tells them, as while a source of its application does not parse
 */
export function privateCallsOf(response) {
	const builders = (response?.menu ?? response)?.builders;
	/** @type {Map<string, PrivateCall>} */
	const calls = new Map();
	for (const builder of Array.isArray(builders) ? builders : []) {
		const told = builder?.state?.privateCalls;
		for (const call of Array.isArray(told) ? told : []) {
			if (call?.requestable && !calls.has(call.requestable)) {
				calls.set(call.requestable, call);
			}
		}
	}
	return [...calls.values()];
}

/**
 * Asks the private requestables the application of a project calls to the frontend builders it may have.
 * @param {string[]} candidates the ids of these builders, the preferred one first
 * @param {(id: string) => Promise<any>} menu reads the context menu of an object of the tree
 * @returns {Promise<PrivateCall[]>} what the first builder that answers its state tells; none for a
 *  project without frontend builder
 */
export async function frontendPrivateCalls(candidates, menu) {
	for (const nodeId of candidates) {
		const response = await menu(nodeId);
		if ((response?.menu ?? response)?.builders?.length) {
			return privateCallsOf(response);
		}
	}
	return [];
}

/**
 * Reads the private calls of the shown application in the background, the latest read alone being told: an
 * answer that comes after a later read began is dropped, as the project shown or refreshed since.
 * @param {(projectName: string) => Promise<PrivateCall[]>} read reads them for the application of a project
 * @returns {(projectName: string) => Promise<PrivateCallsTold | null>} reads them for a project; null when a
 *  later read began. No project (no application shown) tells no call, and a read that fails tells none either
 */
export function latestPrivateCalls(read) {
	let serial = 0;
	return async (projectName) => {
		const mine = ++serial;
		/** @type {PrivateCall[]} */
		let calls = [];
		try {
			if (projectName) {
				calls = await read(projectName);
			}
		} catch {
			// nothing is told of calls that could not be read
		}
		return mine === serial ? { projectName, calls } : null;
	};
}

/**
 * @param {PrivateCall} call
 * @returns {string} the id of its requestable in the tree, the one of a sequence or of a transaction of a
 *  connector; empty when its names are not told
 */
export function requestableTreeId(call) {
	if (!call?.project || !call?.name) {
		return '';
	}
	return call.connector
		? `${call.project}.cn:${call.connector}.tr:${call.name}`
		: `${call.project}.sq:${call.name}`;
}

/**
 * @param {PrivateCall} call
 * @param {string} projectName the project of the application
 * @returns {string} its name as a call of the application writes it, without its own project
 */
function callLabel(call, projectName) {
	const prefix = `${projectName}.`;
	return projectName && call.requestable.startsWith(prefix)
		? call.requestable.slice(prefix.length)
		: call.requestable;
}

/**
 * The sentence of the preview for the private requestables its application calls. The engine executes a
 * private requestable over HTTP only for a session of the administration that may execute them, and
 * answers the others as for an unknown requestable: the preview may work with the session of the Studio
 * where the users of the application are refused. It says what happens to them and what to change, and
 * nothing of the preview itself, as a session of the Studio that only views is refused too.
 * @param {PrivateCall[] | undefined} calls
 * @param {string} projectName the project of the application
 * @returns {PrivateCallsNotice | null} null when the application calls no private requestable
 */
export function privateCallsNotice(calls, projectName) {
	const all = (Array.isArray(calls) ? calls : []).filter((call) => call?.requestable);
	if (!all.length) {
		return null;
	}
	const shown = all.slice(0, SHOWN);
	const others = all.slice(SHOWN).map((call) => callLabel(call, projectName));
	const one = all.length === 1;
	return {
		names: shown.map((call, index) => {
			const id = requestableTreeId(call);
			// the path of a source in its application, from the src folder of the application on
			const sources = (call.sources ?? []).map((source) => source.replace(/^.*?\/src\//, ''));
			return {
				before: index === 0 ? '' : index === shown.length - 1 && !others.length ? ' and ' : ', ',
				label: callLabel(call, projectName),
				requestable: call.requestable,
				id,
				title: [
					id ? `Select ${call.requestable} in the tree` : call.requestable,
					sources.length ? `Called by ${sources.join(', ')}` : ''
				]
					.filter(Boolean)
					.join('\n')
			};
		}),
		more: others.length ? ` and ${others.length} other${others.length > 1 ? 's' : ''}` : '',
		moreTitle: others.join(', '),
		text: one
			? ' is private: the users of this application are refused until its Accessibility is Hidden or Public.'
			: ' are private: the users of this application are refused until their Accessibility is Hidden or Public.',
		hint: HINT
	};
}
