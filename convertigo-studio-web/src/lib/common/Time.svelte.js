// Plain $state and getters, without SvelteDate nor module-level $derived: those create derived
// values owned by the first component that reads them, and they freeze ("derived_inert") once
// that component is destroyed, as the login page is after signing in.
let now = $state(Date.now());
let serverDiff = $state(0);
let serverTimezone = $state('');
let serverTimezoneLabel = $state('');

setInterval(() => {
	now = Date.now();
}, 1000);

const canFormat = (timeZone) => {
	try {
		new Intl.DateTimeFormat(undefined, { timeZone });
		return true;
	} catch {
		return false;
	}
};

// Intl refuses the custom ids of a server without a named time zone (GMT+04:00, UTC-03:00, ...):
// give back a time zone it accepts, or '' to fall back on the browser one.
export function toIntlTimeZone(tz) {
	tz = typeof tz == 'string' ? tz.trim() : '';
	if (!tz) {
		return '';
	}
	if (canFormat(tz)) {
		return tz;
	}
	const custom = /^(?:GMT|UTC)?([+\-\u2212])(\d{1,2})(?::?(\d{2}))?$/.exec(tz);
	if (!custom) {
		return '';
	}
	const [, sign, hours, minutes = '00'] = custom;
	const candidates = [];
	if (minutes == '00') {
		// Etc/GMT-4 is UTC+04:00: the sign of the Etc zones is inverted
		candidates.push(`Etc/GMT${sign == '+' ? '-' : '+'}${+hours}`);
	}
	candidates.push(`${sign == '+' ? '+' : '-'}${hours.padStart(2, '0')}:${minutes}`);
	return candidates.find(canFormat) ?? '';
}

const serverDate = () => new Date(now - serverDiff);
// same output as Date.toLocaleTimeString(undefined, options), from a timestamp
const formatTime = (timestamp, options = {}) =>
	new Intl.DateTimeFormat(undefined, {
		hour: 'numeric',
		minute: 'numeric',
		second: 'numeric',
		...options
	}).format(timestamp);

export default {
	get isSameTime() {
		return (
			!serverTimezone ||
			formatTime(now) == formatTime(now - serverDiff, { timeZone: serverTimezone })
		);
	},
	get browserTime() {
		return formatTime(now);
	},
	get server() {
		return serverDate();
	},
	get serverTime() {
		return formatTime(now - serverDiff, { timeZone: serverTimezone || undefined });
	},
	set serverTimestamp(timestamp) {
		const diff = Date.now() - timestamp;
		serverDiff = diff > 2000 ? diff : 0;
	},
	get serverTimezone() {
		return serverTimezone;
	},
	// what the engine sent, for display
	get serverTimezoneLabel() {
		return serverTimezoneLabel;
	},
	set serverTimezone(tz) {
		serverTimezone = toIntlTimeZone(tz);
		serverTimezoneLabel = serverTimezone ? tz : '';
	}
};
