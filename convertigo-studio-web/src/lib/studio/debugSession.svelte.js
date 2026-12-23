import { call } from '#lib/utils/service.js';
import { setJavascriptDebugSession } from './javascriptDebugRequest.js';

/** @typedef {{ url: string, line: number, function: string, kind?: string, location?: {label: string, id?: string, property?: string, offset?: number} }} DebugFrame */
/** @typedef {{ currentLevel?: 1 | 2 | null, nextLevel?: 1 | 2, levels?: boolean, breakpoints?: Record<string, number[]>, rhinoAvailable?: boolean, rhinoRequested?: boolean, targets?: {id: string, label: string, selected: boolean}[], notice?: string, pauseTimeoutMillis?: number, enabled?: boolean, attached: boolean, sessionId?: string, pauseId?: number, running?: boolean, workers?: number, breakOnExceptions: boolean, breakOnEnter?: boolean, breakOnReturn?: boolean, studioRequests?: boolean, applicationRequests?: boolean, serial: number, sources: string[], sourceLocations?: Record<string, {label: string}>, stopped: boolean, frames?: DebugFrame[], events?: {type: string, serial: number}[] }} DebugState */
export const debugSession = $state({
	state: /** @type {DebugState | null} */ (null),
	frameIndex: 0
});
/** @type {ReturnType<typeof setTimeout> | undefined} */
let timer;
let followers = 0;
let generation = 0;
const listeners = new Set();
/** @type {Map<string, Promise<any>>} */
const inspections = new Map();

/** @param {DebugState | null | undefined} state */
export function followDebugger(state) {
	if (state) {
		const previous = debugSession.state;
		if (
			state.sessionId !== previous?.sessionId ||
			state.pauseId !== previous?.pauseId ||
			!state.stopped
		)
			inspections.clear();
		// A slow poll must not overwrite a newer command response.
		if (state.sessionId === previous?.sessionId && state.serial < (previous?.serial ?? -1)) return;
		debugSession.state = state;
		for (const listener of listeners) listener(state);
		setJavascriptDebugSession(state.attached ? state.sessionId : '');
	}
	clearTimeout(timer);
	timer = followers && debugSession.state?.attached ? setTimeout(refreshDebugger, 1000) : undefined;
}
export async function refreshDebugger() {
	clearTimeout(timer);
	timer = undefined;
	const expected = generation;
	const result = await call('studio.debug.Debugger', { action: 'state' });
	if (expected === generation && followers) followDebugger(result?.state);
}
/** The last answer decides on the server: these commands arrive in their order. */
let applicationCommands = Promise.resolve();
/** @param {boolean} value */
function followApplication(value) {
	applicationCommands = applicationCommands
		.then(async () => {
			await call('studio.debug.Debugger', { action: 'applicationRequests', value: String(value) });
		})
		.catch(() => {});
}
/**
 * Follow only while a debugger panel is mounted; abandonment expires on the server.
 * With `application`, the debugger also stops on the calls the developer makes from the application.
 */
export function watchDebugger(onState = (_state) => {}, application = false) {
	/** @param {DebugState} state */
	let asked = false;
	const listener = (state) => {
		if (application && state.attached && state.applicationRequests === false) {
			asked = true;
			followApplication(true);
		}
		onState(state);
	};
	listeners.add(listener);
	if (debugSession.state) listener(debugSession.state);
	followers++;
	void refreshDebugger();
	return () => {
		listeners.delete(listener);
		if (asked || (application && debugSession.state?.applicationRequests)) followApplication(false);
		if (--followers === 0) {
			generation++;
			clearTimeout(timer);
			timer = undefined;
			inspections.clear();
			setJavascriptDebugSession('');
		}
	};
}
/** @param {string} action @param {Record<string, any>} [parameters] */
export async function debugCommand(action, parameters = {}) {
	if (action === 'start' || action === 'stop') generation++;
	const expected = generation;
	const result = await call('studio.debug.Debugger', {
		action,
		pauseId: String(debugSession.state?.pauseId ?? -1),
		...parameters
	});
	if (expected === generation) followDebugger(result?.state);
	return result;
}
/** @param {number} frame */
export function inspectFrame(frame) {
	const state = debugSession.state;
	if (!state?.stopped) return Promise.resolve(null);
	const key = `${state.sessionId}:${state.pauseId}:${frame}`;
	if (!inspections.has(key))
		inspections.set(
			key,
			call('studio.debug.Debugger', {
				action: 'variables',
				pauseId: String(state.pauseId),
				frame: String(frame)
			}).then((result) => {
				const variables = result?.variables ?? null;
				if (variables?.refused) inspections.delete(key);
				return variables;
			})
		);
	return inspections.get(key);
}
export function invalidateInspection() {
	inspections.clear();
}
/** Safe identifier previews, without evaluating getters or arbitrary hover expressions. */
export function variablePreviews(variables) {
	/** @type {Record<string, string>} */
	const values = Object.create(null);
	for (const scope of variables?.scopes ?? []) {
		for (const variable of scope.variables ?? []) {
			if (!Object.hasOwn(values, variable.name)) values[variable.name] = variable.value;
		}
	}
	return values;
}

/** Participant scope groups are opaque; Rhino keeps its local/receiver presentation.
 * @param {any} variables @param {string | undefined} kind
 */
export function frameScopeGroups(variables, kind) {
	if (!variables) return [];
	if (variables.refused || (kind && kind !== 'rhino')) return variables.scopes ?? [];
	return [
		{
			name: 'Local',
			variables: variables.scope ?? [],
			ref: variables.scopeRef,
			nextOffset: variables.scopeNextOffset ?? -1,
			reason: variables.scopeReason ?? ''
		},
		{
			name: 'this',
			variables: variables.this ?? [],
			ref: variables.thisRef,
			nextOffset: variables.thisNextOffset ?? -1,
			reason: variables.thisReason ?? ''
		},
		...(variables.scopes ?? []).slice(1)
	];
}

/** Exact opaque identity shared by tree and graph (URI, revision and JSON Pointer).
 * @param {{url: string} | undefined} target
 */
export function isDebugTargetPaused(target) {
	return Boolean(
		debugSession.state?.stopped &&
		target?.url &&
		debugSession.state.frames?.[debugSession.frameIndex]?.url === target.url
	);
}
