import Instances from '#lib/admin/Instances.svelte.js';
import Authentication from '#lib/common/Authentication.svelte.js';
import { call, checkArray, getNestedProperty, setNestedProperty } from '#lib/utils/service.js';
import { browser } from '$app/env';
import { untrack } from 'svelte';
import { createSubscriber } from 'svelte/reactivity';

const getErrorText = (error) => {
	const raw = error?.error?.message ?? error?.message ?? error?.error ?? error?.errorMessage ?? '';
	return typeof raw == 'string' ? raw : JSON.stringify(raw);
};

const isAuthFailure = (error) => /authentication failure/i.test(getErrorText(error));

/** The stores read by a mounted component, that is the data of the displayed page. */
const observed = [];
/** Checks asked before refreshing the page, each one can keep it as is (unsaved changes). */
const guards = [];

const remove = (array, item) => {
	const index = array.indexOf(item);
	if (index >= 0) {
		array.splice(index, 1);
	}
};

const pageVisible = () => document.visibilityState != 'hidden';

if (browser) {
	document.addEventListener('visibilitychange', () => {
		for (const store of observed) {
			store.syncPoll(true);
		}
	});
}

/**
 * Registers a check for refreshPage and askGuards: it answers false, or a promise of false, to keep the page as is,
 * for instance to keep unsaved changes. It is called with true when the page is only refreshed.
 * @param {(refreshing: boolean) => boolean | Promise<boolean>} guard
 * @returns {() => void} removes the check
 */
export function guardRefresh(guard) {
	guards.push(guard);
	return () => remove(guards, guard);
}

/**
 * Asks for a confirmation before refreshing the page while it has unsaved changes, as when leaving it.
 * @param {(refreshing: boolean) => boolean} hasChanges
 * @param {{ open: (params: any) => Promise<any> }} modalYesNo
 * @returns {() => void} removes the check
 */
export function guardUnsavedChanges(hasChanges, modalYesNo) {
	return guardRefresh(
		async (refreshing) =>
			!hasChanges(refreshing) ||
			Boolean(
				await modalYesNo.open({
					title: 'You have unsaved changes!',
					message: 'Are you sure you want to continue?'
				})
			)
	);
}

/**
 * Asks the checks registered with guardRefresh, before the page is refreshed, closed or mounted again.
 * @param {boolean} refreshing true when the page is only refreshed
 * @returns {Promise<boolean>} false if a check keeps the page as is
 */
export async function askGuards(refreshing = false) {
	for (const guard of [...guards]) {
		if (!(await guard(refreshing))) {
			return false;
		}
	}
	return true;
}

/**
 * Reloads the data of the displayed page, after the checks registered with guardRefresh: the stores
 * keep their values until the new ones arrive.
 * @param {...(() => any)} others other reloads to run with it, once the checks have passed
 * @returns {Promise<boolean>} false if a check kept the page as is
 */
export async function refreshPage(...others) {
	if (!(await askGuards(true))) {
		return false;
	}
	await Promise.all([
		...others.map((other) => other()),
		...observed.map((store) => store.load(true))
	]);
	return true;
}

/**
 * pageRefresh: false keeps the store out of refreshPage, when its values hold the user's input.
 * @param {{values?: any, defValues?: any, service?: any, params?: any, delay?: number, arrays?: any[], mapping?: any, beforeUpdate?: (data: any) => any, needAuth?: boolean | (() => boolean), onInstanceChange?: () => void, pageRefresh?: boolean}} param0
 */
export default function ({
	values = {},
	defValues = {},
	service = false,
	params = {},
	delay = -1,
	arrays = [],
	mapping = {},
	beforeUpdate = (data) => data,
	needAuth = true,
	onInstanceChange = () => {},
	pageRefresh = true
}) {
	let interval;
	let _delay = $state(-1);
	let _values = $state({ ...defValues });
	let _needRefresh = $state(Boolean(service));
	let _calling = $state(false);
	let _background = $state(false);
	let _instanceRevision = $state(Instances.revision);
	let _authRevision = $state(Authentication.revision);
	let _callSerial = 0;
	let _pending = Promise.resolve();
	let _observed = false;
	/** poll periods asked by the mounted pages, see values.poll */
	const _polls = [];
	const store = { load: (background) => (pageRefresh ? load(background) : undefined), syncPoll };
	const observe = createSubscriber(() => {
		_observed = true;
		observed.push(store);
		syncPoll();
		return () => {
			_observed = false;
			remove(observed, store);
			syncPoll();
		};
	});
	const resetValues = (next = defValues) => {
		_values = { ...next };
	};
	const hasRequiredAuth = () => {
		if (typeof needAuth == 'function') {
			return needAuth();
		}
		return !needAuth || Authentication.authenticated;
	};
	/** Polls while a component reads the store and the browser tab is visible. */
	function syncPoll(resume = false) {
		if (!browser) {
			return;
		}
		window.clearInterval(interval);
		interval = undefined;
		const period = Math.min(...untrack(() => [_delay, ..._polls]).filter((value) => value > 0));
		if (_observed && period < Infinity && pageVisible()) {
			interval = window.setInterval(() => load(true), period);
			if (resume) {
				untrack(() => load(true));
			}
		}
	}
	const stopInterval = () => {
		_delay = -1;
		syncPoll();
	};
	const resetForInstanceChange = () => {
		stopInterval();
		resetValues();
		_calling = false;
		_needRefresh = Boolean(service);
		_callSerial += 1;
		onInstanceChange();
	};
	const resetForAuthenticationChange = () => {
		stopInterval();
		resetValues();
		_calling = false;
		_needRefresh = Boolean(service);
		_callSerial += 1;
	};

	if (browser) {
		$effect.root(() => {
			$effect(() => {
				const revision = Instances.revision;
				if (revision === _instanceRevision) {
					return;
				}
				_instanceRevision = revision;
				resetForInstanceChange();
			});
		});
	}
	if (browser) {
		$effect.root(() => {
			$effect(() => {
				const revision = Authentication.revision;
				if (revision === _authRevision) {
					return;
				}
				_authRevision = revision;
				resetForAuthenticationChange();
			});
		});
	}

	values.reset = () => {
		resetValues();
	};
	Object.defineProperty(values, 'loading', {
		get() {
			observe();
			return _needRefresh || (_calling && !_background);
		}
	});
	Object.defineProperty(values, 'init', {
		get() {
			observe();
			return !_needRefresh;
		}
	});
	/**
	 * Calls the service. A first load or a background one (poll, page refresh) joins the call in
	 * progress; an explicit refresh, after a change, replaces it.
	 * @param {boolean} background keeps loading false: the page keeps showing its values
	 */
	function load(background = false) {
		if (!browser || !service) {
			return Promise.resolve();
		}
		if (_calling && (background || _needRefresh)) {
			return _pending;
		}
		if (!hasRequiredAuth()) {
			return Promise.resolve();
		}
		_pending = callService(background);
		return _pending;
	}
	async function callService(background) {
		_calling = true;
		_background = background;
		const callSerial = ++_callSerial;
		const callInstanceRevision = _instanceRevision;
		const callAuthRevision = _authRevision;
		const outdated = () =>
			callSerial != _callSerial ||
			callInstanceRevision != _instanceRevision ||
			callAuthRevision != _authRevision;
		let res = {};
		try {
			res = await (typeof service == 'string' ? call(service, params) : service(params));
			if (res?.aborted) {
				return;
			}
			if (outdated()) {
				return;
			}
			// no usable answer: keep the current values and keep polling
			if (res?.offline || res?.instanceUnreachable) {
				if (_needRefresh) {
					values.delay = delay;
					_needRefresh = false;
				}
				return;
			}
			if (res) {
				if (res.isError) {
					throw res;
				} else {
					for (const array of arrays) {
						let prop = getNestedProperty(res, array);
						prop = checkArray(prop);
						setNestedProperty(res, array, prop);
					}
					if (Object.keys(mapping).length) {
						let _res = {};
						for (const key in mapping) {
							if (key == '') {
								_res = getNestedProperty(res, mapping[key]);
							} else {
								_res[key] = getNestedProperty(res, mapping[key]);
							}
						}
						_values = beforeUpdate(_res) ?? _res;
					} else {
						_values = beforeUpdate(res) ?? res;
					}
					if (_needRefresh) {
						values.delay = delay;
						_needRefresh = false;
					}
				}
			}
		} catch (error) {
			if (outdated()) {
				return;
			}
			if (error != res) {
				console.error('ServiceHelper error', error);
			}
			values.stop();
			resetValues({ ...defValues, res });
			_needRefresh = false;
			if (!isAuthFailure(error)) {
				window.setTimeout(() => (_needRefresh = true), 10000);
			}
		} finally {
			// a newer call, or a reset, owns the flag
			if (callSerial == _callSerial) {
				_calling = false;
			}
		}
	}
	values.refresh = () => load();
	Object.keys(defValues).forEach((key) => {
		Object.defineProperty(values, key, {
			get() {
				observe();
				if (_needRefresh) {
					untrack(load);
				}
				return _values?.[key];
			},
			set(v) {
				_values[key] = v;
			}
		});
	});
	Object.defineProperty(values, 'delay', {
		get() {
			return _delay;
		},
		set(value) {
			_delay = browser && value > 0 ? value : -1;
			syncPoll();
		}
	});
	/**
	 * Polls the store every period ms while the calling page is displayed, the browser tab visible.
	 * @param {number} period
	 * @returns {() => void} stops this poll, to call when the page is destroyed
	 */
	values.poll = (period) => {
		_polls.push(period);
		syncPoll();
		return () => {
			remove(_polls, period);
			syncPoll();
		};
	};
	values.stop = () => {
		stopInterval();
		if (service) {
			_needRefresh = true;
		}
	};
	return values;
}
