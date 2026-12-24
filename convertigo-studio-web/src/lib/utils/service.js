import { createToaster } from '@skeletonlabs/skeleton-svelte';
import Instances from '#lib/admin/Instances.svelte.js';
import Authentication from '#lib/common/Authentication.svelte.js';
import ServerConnection, {
	isServerUnavailableStatus
} from '#lib/common/ServerConnection.svelte.js';
import { javascriptDebugParameters } from '#lib/studio/javascriptDebugRequest.js';
import { resolve } from '#lib/utils/route.js';
import { browser, building, dev } from '$app/env';
import { goto } from '$app/navigation';
import { XMLBuilder, XMLParser } from 'fast-xml-parser';
import { splitMultipartForm } from './multipartForm';
import {
	isInvalidatedSessionError,
	requestStudioSessionRecovery
} from './studioSessionRecovery.js';

export const toaster = createToaster();

let offlineUntil = 0;
let offlineBackoff = 1000;
let authToastAt = 0;
const OFFLINE_BACKOFF_MAX = 30000;
const AUTH_TOAST_COOLDOWN = 10000;
const SERVER_CONNECTION_TOAST_ID = 'server-connection';
const pendingCalls = new Set();
const adminInstance = browser
	? // @ts-ignore
		(globalThis.__c8oAdminInstance ??= `${Date.now()}-${Math.random().toString(16).slice(2)}`)
	: '';

/**
 * @typedef {{
 * 	adminInstance?: string,
 * 	instance?: string,
 * 	silentStatuses?: number[],
 * 	silentNetworkAfterMs?: number,
 * 	silentError?: (error: string, response: any) => boolean,
 * 	signal?: AbortSignal,
 * 	timeoutMs?: number,
 * 	showFeedback?: boolean,
 * 	textValues?: boolean
 * }} CallOptions textValues: preserves whitespace and skips type conversion in XML text.
 */

let modalAlert;
export function setModalAlert(alert) {
	modalAlert = alert;
}

export function abortPendingCalls() {
	for (const controller of pendingCalls) {
		controller.abort();
	}
	pendingCalls.clear();
}

function markServerUnavailable(status, statusText) {
	const now = Date.now();
	const changed = ServerConnection.markUnavailable(status, statusText);
	if (changed || now >= offlineUntil) {
		offlineBackoff = Math.min(OFFLINE_BACKOFF_MAX, Math.round(offlineBackoff * 1.5 + 250));
		offlineUntil = now + offlineBackoff;
	}
	if (changed) {
		toaster.error({
			id: SERVER_CONNECTION_TOAST_ID,
			description: 'Server unavailable. Retrying…',
			duration: 3000
		});
	}
}

/**
 * @returns {number} the milliseconds before a call goes to the server again, while it is marked unavailable:
 *          a retry sooner is answered offline without being sent
 */
export function serverRetryDelay() {
	return offlineUntil ? Math.max(0, offlineUntil - Date.now()) : 0;
}

function markServerReachable() {
	offlineUntil = 0;
	offlineBackoff = 1000;
	if (ServerConnection.markReachable()) {
		toaster.success({
			id: SERVER_CONNECTION_TOAST_ID,
			description: 'Server connection restored.',
			duration: 3000
		});
	}
}

/**
 * @param {string} service
 * @param {any} data
 * @param {CallOptions} options
 */
export async function call(service, data = {}, options = {}) {
	if (!browser) {
		return {};
	}
	if (offlineUntil && Date.now() < offlineUntil) {
		return {
			error: 'Server unreachable',
			offline: true,
			isError: true,
			retryAfterMs: offlineUntil - Date.now()
		};
	}
	let dataContent;
	let responseStatus;
	let responseStatusText;
	const startedAt = Date.now();
	const controller = new AbortController();
	let timedOut = false;
	let timeoutId;
	const abortFromCaller = () => controller.abort(options.signal?.reason);
	if (options.signal?.aborted) {
		abortFromCaller();
	} else {
		options.signal?.addEventListener('abort', abortFromCaller, { once: true });
	}
	if (Number(options.timeoutMs) > 0) {
		timeoutId = setTimeout(() => {
			timedOut = true;
			controller.abort();
		}, Number(options.timeoutMs));
	}
	pendingCalls.add(controller);
	try {
		let url = getUrl() + service;
		let body;
		let headers = {
			'Admin-Instance': options.adminInstance ?? adminInstance,
			'x-xsrf-token': localStorage.getItem('x-xsrf-token') ?? 'Fetch'
		};
		const instanceRevision = Instances.apply(headers, options.instance);
		if (data instanceof FormData) {
			const { files, fields } = splitMultipartForm(data);
			data = fields;
			if (!files.keys().next().done) {
				body = files;
				// @ts-ignore
				let query = new URLSearchParams(data).toString();
				if (query.length) {
					url += `${url.includes('?') ? '&' : '?'}${query}`;
				}
			}
		} else if (data?.['@_xml']) {
			body = new XMLBuilder({ ignoreAttributes: false, suppressBooleanAttributes: false }).build(
				data
			);
			headers['Content-Type'] = 'application/xml';
		}

		if (!body) {
			body = new URLSearchParams(data);
			headers['Content-Type'] = 'application/x-www-form-urlencoded';
		}

		let res = await fetch(url, {
			method: 'POST',
			headers,
			body,
			credentials: 'include',
			signal: controller.signal
		});
		responseStatus = res.status;
		responseStatusText = res.statusText;
		const wasUnreachable = Instances.unreachable;
		if (options.instance === undefined && Instances.update(res, instanceRevision)) {
			if (!wasUnreachable && Instances.unreachable) void Instances.refresh(true);
			// this server answered: only the instance chosen in the console is unreachable from it
			markServerReachable();
			return {
				error: 'Instance unreachable',
				instanceUnreachable: true,
				isError: true,
				status: res.status,
				statusText: res.statusText,
				elapsed: Date.now() - startedAt
			};
		}
		if (options.silentStatuses?.includes(res.status)) {
			if (!isServerUnavailableStatus(res.status)) {
				markServerReachable();
			}
			return {
				status: res.status,
				statusText: res.statusText,
				silentStatus: true,
				elapsed: Date.now() - startedAt
			};
		}
		if (isServerUnavailableStatus(res.status)) {
			markServerUnavailable(res.status, res.statusText);
			return {
				error: 'Server unreachable',
				offline: true,
				isError: true,
				status: res.status,
				statusText: res.statusText,
				elapsed: Date.now() - startedAt,
				retryAfterMs: offlineBackoff
			};
		}
		var xsrf = res.headers.get('x-xsrf-token');
		if (xsrf != null) {
			localStorage.setItem('x-xsrf-token', xsrf);
		}

		const disposition = /filename=("|')?(.*)\1/.exec(res.headers.get('content-disposition') ?? '');
		if (disposition) {
			markServerReachable();
			const link = document.createElement('a');
			link.href = URL.createObjectURL(await res.blob());
			link.download = disposition[2];
			link.click();
			URL.revokeObjectURL(link.href);
			return {};
		}

		if (res.status === 401 || res.status === 403) {
			dataContent = { error: { message: 'Authentication failure' }, status: res.status };
		} else {
			const contentType = res.headers.get('content-type');
			if (contentType?.includes('xml')) {
				const parser = new XMLParser({
					ignoreAttributes: false,
					attributeNamePrefix: '',
					parseTagValue: !options.textValues,
					trimValues: !options.textValues,
					// Admin services return same-origin XML payloads with encoded descriptions.
					processEntities: {
						enabled: true,
						maxEntitySize: Infinity,
						maxExpansionDepth: Infinity,
						maxTotalExpansions: Infinity,
						maxExpandedLength: Infinity,
						maxEntityCount: Infinity
					},
					// numeric references, as the &#10; of a multi-line description, that addEntity('#10', ...)
					// no longer decodes in recent fast-xml-parser versions
					htmlEntities: true
				});
				dataContent = parser.parse(await res.text());
			} else {
				dataContent = await res.json();
			}
		}
		markServerReachable();
	} catch (err) {
		const message = String(err instanceof Error ? err.message : (err ?? ''));
		const errorName = err instanceof Error ? err.name : '';
		if (errorName === 'AbortError' || /aborted/i.test(message)) {
			return { aborted: true, timedOut, elapsed: Date.now() - startedAt };
		}
		if (
			message.includes('Failed to fetch') ||
			message.includes('NetworkError') ||
			message.includes('Load failed')
		) {
			const elapsed = Date.now() - startedAt;
			if (options.silentNetworkAfterMs && elapsed >= options.silentNetworkAfterMs) {
				return { transportError: true, elapsed };
			}
			markServerUnavailable(responseStatus, responseStatusText);
			dataContent = {
				error: 'Server unreachable',
				offline: true,
				isError: true,
				status: responseStatus,
				statusText: responseStatusText
			};
		} else {
			dataContent = { error: message, status: responseStatus, statusText: responseStatusText };
		}
	} finally {
		if (timeoutId) {
			clearTimeout(timeoutId);
		}
		options.signal?.removeEventListener('abort', abortFromCaller);
		pendingCalls.delete(controller);
	}

	if (dataContent?.aborted) {
		return dataContent;
	}
	const silentError = options.silentError;
	if (typeof silentError === 'function') {
		const error = findDeepKeys(dataContent, ['error', 'errorMessage']);
		if (error && silentError(stringilight(error), dataContent)) {
			return { ...dataContent, silentError: true, elapsed: Date.now() - startedAt };
		}
	}
	handleStateMessage(dataContent, service, options.showFeedback);
	return dataContent;
}

export async function callRequestable(mode, project, data = {}) {
	const debug = javascriptDebugParameters();
	if (data instanceof FormData && Object.keys(debug).length) {
		const copy = new FormData();
		for (const [key, value] of data.entries()) copy.append(key, value);
		data = copy;
		for (const [key, value] of Object.entries(debug)) data.set(key, value);
	} else if (!(data instanceof FormData)) {
		data = { ...data, ...debug };
	}
	let url = getUrl(`projects/${project}/.${mode.toLowerCase()}`);
	let body;
	let headers = {
		'Admin-Instance': adminInstance,
		'x-xsrf-token': localStorage.getItem('x-xsrf-token') ?? 'Fetch'
	};
	const instanceRevision = Instances.apply(headers);
	if (data instanceof FormData) {
		const { files, fields } = splitMultipartForm(data);
		data = fields;
		if (!files.keys().next().done) {
			body = files;
			// @ts-ignore
			let query = new URLSearchParams(data).toString();
			if (query.length) {
				url += `${url.includes('?') ? '&' : '?'}${query}`;
			}
		}
	}

	if (!body) {
		body = new URLSearchParams(data);
		headers['Content-Type'] = 'application/x-www-form-urlencoded';
	}

	let res = await fetch(url, {
		method: 'POST',
		headers,
		body,
		credentials: 'include'
	});

	var xsrf = res.headers.get('x-xsrf-token');
	if (xsrf != null) {
		localStorage.setItem('x-xsrf-token', xsrf);
	}
	Instances.update(res, instanceRevision);

	return res;
}

export function findDeepKeys(obj, keys, depth = 3) {
	let res = null;
	for (const key of keys) {
		res = findDeepKey(obj, key, depth);
		if (res != null) {
			break;
		}
	}
	return res;
}

function findDeepKey(obj, key, depth = 3) {
	if (depth < 0 || obj == null || typeof obj !== 'object') {
		return null;
	}
	if (obj[key]) {
		return obj[key];
	}
	for (let k in obj) {
		if (typeof obj[k] == 'object') {
			let res = findDeepKey(obj[k], key, depth - 1);
			if (res) {
				return res;
			}
		}
	}
	return null;
}

function stringilight(obj) {
	if (Array.isArray(obj)) {
		return obj.map(stringilight).filter(Boolean).join('\n');
	}
	return typeof obj == 'object' ? JSON.stringify(obj).replace(/(^\W+)|(\W+$)/g, '') : obj;
}

function handleStateMessage(res, service, showFeedback = true) {
	try {
		if (!toaster) {
			return;
		}
		if (res?.offline) {
			return;
		}

		let error = findDeepKeys(res, ['error', 'errorMessage', 'problem']);
		if (!error && findDeepKeys(res, ['state']) == 'error') {
			error = findDeepKeys(res, ['message']);
		}
		if (error) {
			if (service == 'mobiles.GetBuildStatus' && res.admin?.build?.error) {
				return;
			}
			res.isError = true;
			const errorText = stringilight(error);
			if (
				browser &&
				!Authentication.loggingOut &&
				(isInvalidatedSessionError(error) || /authentication failure/i.test(errorText)) &&
				requestStudioSessionRecovery(window)
			) {
				return;
			}
			if (/authentication failure/i.test(errorText)) {
				if (Authentication.loggingOut) {
					return;
				}
				const hadSession = Authentication.authenticated;
				Authentication.checkAuthentication().finally(() => {
					if (!browser) {
						return;
					}
					if (Authentication.loggingOut) {
						return;
					}
					const isLoginRoute = location.pathname.includes('/login');
					const isAdminRoute = location.pathname.startsWith(resolve('/admin/'));
					const isDashboardRoute = location.pathname.startsWith(resolve('/dashboard/'));
					if (!Authentication.authenticated) {
						if (!isLoginRoute) {
							if (hadSession) {
								toaster.error({
									id: 'session-ended',
									description: 'Your session has ended. Log in again to go on.',
									duration: 15000
								});
							}
							const redirect = encodeURIComponent(location.pathname + location.search);
							goto(`${resolve('/login/')}${redirect ? `?redirect=${redirect}` : ''}`);
						}
						return;
					}
					const mustRedirectToLogin =
						(!Authentication.canAccessDashboard && !Authentication.canAccessAdmin) ||
						(isAdminRoute && !Authentication.canAccessAdmin) ||
						(isDashboardRoute && !Authentication.authenticated);

					if (!isLoginRoute && mustRedirectToLogin) {
						const redirect = encodeURIComponent(location.pathname + location.search);
						goto(`${resolve('/login/')}${redirect ? `?redirect=${redirect}` : ''}`);
						return;
					}

					const now = Date.now();
					if (now - authToastAt > AUTH_TOAST_COOLDOWN) {
						toaster.error({
							description: 'Authentication failure',
							duration: 3000
						});
						authToastAt = now;
					}
				});
				return;
			}

			if (!showFeedback || !Authentication.canAccessDashboard) {
				return;
			}

			const { message, stacktrace, exception } = error;
			if (stacktrace || exception) {
				modalAlert.open({ message, exception, stacktrace });
			} else {
				toaster.error({
					description: errorText,
					// the toast reads the error itself: its message and its hint, the rest as its details
					meta: { error },
					duration: 10000
				});
			}
			return;
		}

		if (!showFeedback) return;

		if (
			/(^engine\.Authenticate$|CheckAuthentication|Monitor|Status|List|Options|CronCalculator|ShowProperties|ListInstances|\.Get.*)$/.exec(
				service
			)
		) {
			return;
		}

		if (/^studio\.git\./.test(service)) {
			// the Git views of the Studio tell their results themselves: the status of a change is not a message
			return;
		}

		if (service == 'studio.treeview.ContextAction' && typeof res?.result?.ok == 'boolean') {
			// the Studio tells the result of an object action itself, as a success or an error
			return;
		}

		if (service == 'studio.source.Set' && res?.check) {
			// the code editor shows the check of an applied FlowScript, each problem at its line
			return;
		}

		let message = findDeepKeys(res, ['success', 'message', 'status']);

		if (message) {
			if (message == 'ok' && service == 'configuration.Update') {
				message = 'GC performed successfully';
			}
		}
		if (message) {
			message = stringilight(message);
			toaster.success({
				description: message,
				duration: 3000
			});
			return;
		}

		if (/(logs.Purge)$/.exec(service)) {
			return;
		}

		console.log('service without toast message', service);
		return;
	} catch (err) {
		console.error('Error handling state message:', err);
	}
}

export function getUrl(path = 'admin/services/') {
	let prefix = resolve('/');
	if (dev) {
		prefix += 'convertigo/';
	}
	return `${prefix}${path}`;
}

export function getQuery(query) {
	return `?${new URLSearchParams(query).toString()}`;
}

export function getFrontendUrl(projectName) {
	return getUrl(`projects/${projectName}/DisplayObjects/mobile/index.html`);
}

export function getThumbnailUrl(projectName) {
	// Avoid prerender crawler hitting backend-only thumbnails during static build.
	if (building) {
		return '';
	}
	return `${getUrl()}projects.Thumbnail?projectName=${encodeURIComponent(projectName ?? '')}`;
}

export function toXml() {
	let xml = '<?xml version="1.0" encoding="UTF-8"?>';
	xml += '<configurations>';
	xml += '</configurations>';
	return xml;
}

/* studio.dbo service methods */

/**
 * @param {string} target - the id of the parent dbo in tree
 * @param {string} position - the position relative to target inside|first|before|after
 * @param {any} data - the json data object
 * @param {Parameters<typeof call>[2]=} options
 */
export async function addDbo(
	target = '',
	position = 'inside',
	data = { kind: '', data: { id: '' } },
	options = {}
) {
	let result = await call(
		'studio.dbo.Add',
		{ target, position, data: JSON.stringify(data) },
		options
	);
	return result;
}

/**
 * @param {string} target - the id of the parent dbo in tree
 * @param {string} position - the position relative to target inside|first|before|after
 * @param {any} data - the json data object
 * @param {Parameters<typeof call>[2]=} options
 */
export async function moveDbo(
	target = '',
	position = 'inside',
	data = { kind: '', data: { id: '' } },
	options = {}
) {
	let result = await call(
		'studio.dbo.Move',
		{ target, position, data: JSON.stringify(data) },
		options
	);
	return result;
}

/**
 * @param {string} projectName - the project to export to disk
 * @param {string=} id - a selected dbo id used as fallback by older engines
 * @param {Parameters<typeof call>[2] & { readme?: boolean }=} options readme: writes the readme.md file
 * of the project again
 */
export async function saveDboProject(projectName = '', id = '', options = {}) {
	// readme: the save writes the readme.md file of the project again
	const { readme, ...callOptions } = /** @type {Record<string, any>} */ (options);
	options = callOptions;
	let result = await call(
		'studio.dbo.Save',
		{ projectName, id, ...(readme ? { readme: 'true' } : {}) },
		{
			...options,
			silentError: (error, response) =>
				isUnknownStudioSaveService(error) || Boolean(options.silentError?.(error, response))
		}
	);
	if (isUnknownStudioSaveService(JSON.stringify(result))) {
		const fallbackId = normalizeSaveDboId(id);
		if (fallbackId) {
			result = await call(
				'database_objects.Set',
				{ '@_xml': true, object: { '@_qname': fallbackId } },
				options
			);
		}
	}
	return result;
}

/**
 * @param {string} error
 * @returns {boolean}
 */
function isUnknownStudioSaveService(error) {
	return /Unknown admin service 'studio\.dbo\.Save/i.test(error);
}

/**
 * @param {string} id
 * @returns {string}
 */
function normalizeSaveDboId(id = '') {
	if (!id || !id.includes('.')) {
		return '';
	}
	const match = id.match(/^(.*):([a-z]{2,4})$/);
	if (
		match?.[1] &&
		['sq', 'cn', 'tr', 'st', 'vr', 'tc', 'ref', 'url', 'app', 'mob'].includes(match[2])
	) {
		return match[1];
	}
	return id;
}

/**
 * @param {string} action - the drag action (move|copy)
 * @param {string} target - the id of the parent dbo in tree
 * @param {string} position - the position relative to target inside|first|before|after
 * @param {any} data - the json data object
 */
export async function acceptDbo(
	action = 'move',
	target = '',
	position = 'inside',
	data = { kind: '', data: { id: '' } }
) {
	let result = await call('studio.dbo.Accept', {
		action,
		target,
		position,
		data: JSON.stringify(data)
	});
	return result;
}

/**
 * @param {string} id - the id of the dbo in tree
 */
export async function removeDbo(id = '') {
	/** @type {Record<string, string>} */
	const linked = {};
	if (/\.(cn|pf):[^.:]+$/.test(id) && typeof window !== 'undefined') {
		// the folders and the database of a connector or a mobile platform, which the Eclipse Studio offers
		// to remove too
		const check = await call('studio.dbo.Remove', { id, check: 'true' });
		if (!Array.isArray(check?.folders)) {
			return check;
		}
		const folders = check.folders.filter((/** @type {string} */ folder) =>
			window.confirm(`Also delete the folder linked to the deleted object?\n\n${folder}`)
		);
		if (folders.length) {
			linked.folders = JSON.stringify(folders);
		}
		if (
			check.database &&
			window.confirm(
				`Do you want to delete the "${check.database}" database from the CouchDb server?`
			)
		) {
			linked.dropDatabase = 'true';
		}
	}
	return call('studio.dbo.Remove', { id, ...linked });
}

/**
 * @param {string} id - the id of the selected tree object
 * @param {Parameters<typeof call>[2]=} options
 */
export async function getStudioContextMenu(id = '', options = {}) {
	return call('studio.treeview.ContextMenu', { id }, options);
}

/**
 * @param {string} id - the id of the selected tree object
 * @param {Record<string, any>} action - an item returned by getStudioContextMenu
 * @param {Parameters<typeof call>[2]=} options
 */
export async function runStudioContextAction(id = '', action = {}, options = {}) {
	const response = await call(
		'studio.treeview.ContextAction',
		{ id, action: JSON.stringify(action) },
		options
	);
	return response?.result ?? response;
}

/**
 * @param {any} ids - the array of tree dbo ids
 */
export async function cutDbo(ids = []) {
	let result = await call('studio.dbo.Cut', { ids });
	return result;
}

/**
 * @param {any} ids - the array of tree dbo ids
 */
export async function copyDbo(ids = []) {
	let result = await call('studio.dbo.Copy', { ids });
	return result;
}

/**
 * @param {string} target - the id of the target dbo in tree
 * @param {string} xml - the xml string
 */
export async function pasteDbo(target = '', xml = '', position = 'inside') {
	let result = await call('studio.dbo.Paste', { target, xml, position });
	return result;
}

/**
 * @param {string} id - the id of the target dbo in tree
 * @param {string} name - the dbo new name
 * @param {string} update - UPDATE_ALL | UPDATE_LOCAL | UPDATE_NONE
 * @param {Parameters<typeof call>[2]=} options
 */
export async function renameDbo(id = '', name = '', update = 'UPDATE_NONE', options = {}) {
	let result = await call('studio.dbo.Rename', { id, name, update }, options);
	return result;
}

/**
 * @param {any} obj
 */
export function copyObj(obj) {
	return JSON.parse(JSON.stringify(obj));
}

/**
 * @param {any} o1
 * @param {any} o2
 */
export function equalsObj(o1, o2) {
	return JSON.stringify(o1) == JSON.stringify(o2);
}

export function createFormDataFromParent(parent) {
	const formData = new FormData();
	const formElements = parent.querySelectorAll('input, select, textarea');
	formElements.forEach((element) => {
		if (element.type === 'checkbox' || element.type === 'radio') {
			if (element.checked) {
				formData.append(element.name, element.value);
			}
		} else {
			formData.append(element.name, element.value);
		}
	});
	return formData;
}

/**
 * @param {any} array
 */
export function checkArray(array) {
	return Array.isArray(array) ? array : (array ?? false) ? [array] : [];
}

export function getNestedProperty(obj, path) {
	return path.split('.').reduce((acc, key) => acc?.[key], obj);
}

export function setNestedProperty(obj, path, value) {
	const keys = path.split('.');
	let current = obj;

	for (let i = 0; i < keys.length - 1; i++) {
		const key = keys[i];

		if (!current[key] || typeof current[key] !== 'object') {
			current[key] = {};
		}
		current = current[key];
	}

	current[keys[keys.length - 1]] = value;
}

export function deepObject(obj) {
	for (let key in obj) {
		if (!key.startsWith('@_')) {
			try {
				obj[key] = checkArray(obj[key]).reduce((acc, obj) => {
					if (!('@_name' in obj)) {
						throw 'break';
					}
					acc[obj['@_name']] = obj;
					return acc;
				}, {});
				for (let item of Object.values(obj[key])) {
					deepObject(item);
				}
			} catch {
				// keep original shape when properties are not list-like
			}
		}
	}
	return obj;
}

export function capitalize(str) {
	return str.charAt(0).toUpperCase() + str.slice(1);
}

export function debounce(fn, delay) {
	let timeout;
	return (...args) => {
		if (delay >= 0) {
			clearTimeout(timeout);
			timeout = setTimeout(() => {
				fn(...args);
			}, delay);
		} else {
			fn(...args);
		}
	};
}

export function addInArray(array, value) {
	if (!array.includes(value)) array.push(value);
}

export function removeInArray(array, value) {
	const index = array.indexOf(value);
	if (index !== -1) array.splice(index, 1);
}
