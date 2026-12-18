/**
 * An error as a person reads it.
 * @typedef {Object} ReadableError
 * @property {string} title what failed, when the error tells it apart from its message: the text written
 *  before a structured error, or the message of a response that announces its error
 * @property {string} message the sentence of the error
 * @property {string} hint what to do, as the error tells it
 * @property {string} code the code of the error
 * @property {string} details everything the error holds that is not above, pretty-printed
 */

/** @type {ReadableError} */
const EMPTY = { title: '', message: '', hint: '', code: '', details: '' };

/** the starts of a structured error tried in a text, which bounds the reading of a long one */
const MAX_JSON_STARTS = 8;

/**
 * Reads what a service answered, or what the Studio shows of it, as an error to display: the sentence of
 * the error first, without the JSON written around it for tools. Nothing is lost: what is not the title,
 * the message, the hint or the code stays in the details. The texts of the service are not changed.
 * @param {unknown} error an Error, a text that may hold a JSON object or array after a prefix, the object
 *  of an error, as { code, message, hint }, { message, exception, stacktrace } or { error, reason }, a
 *  response that holds one as its error, or an array of them
 * @param {string} [fallback] the message when the error has no sentence
 * @returns {ReadableError}
 */
export function readableError(error, fallback = '') {
	try {
		return sentence(error, fallback);
	} catch {
		// what cannot be read, as a text nested too deep or an object that holds itself, is shown as it is
		const own = typeof error === 'string' ? error : /** @type {any} */ (error)?.message;
		return {
			...EMPTY,
			message: (typeof own === 'string' && own) || fallback || Object.prototype.toString.call(error)
		};
	}
}

/**
 * @param {unknown} error
 * @param {string} fallback
 * @returns {ReadableError}
 */
function sentence(error, fallback) {
	const readable = read(error);
	if (readable.message) {
		return readable.title === readable.message ? { ...readable, title: '' } : readable;
	}
	if (fallback) {
		return { ...readable, message: fallback };
	}
	// no sentence: the error itself, as it is
	const empty = error == null || error === '' || (typeof error === 'object' && !hasKeys(error));
	return { ...EMPTY, message: empty ? '' : stringify(error, 0) };
}

/**
 * @param {ReadableError} readable
 * @returns {string} the whole error as a text, to copy
 */
export function readableErrorText(readable) {
	return [readable.title, readable.message, readable.hint, readable.code, readable.details]
		.filter(Boolean)
		.join('\n');
}

/**
 * @param {unknown} value
 * @returns {ReadableError} without message when the value has no sentence
 */
function read(value) {
	if (value == null) {
		return EMPTY;
	}
	if (value instanceof Error) {
		return readText(value.message || String(value));
	}
	if (typeof value === 'string') {
		return readText(value);
	}
	if (Array.isArray(value)) {
		return readList(value);
	}
	if (typeof value === 'object') {
		return readObject(/** @type {Record<string, unknown>} */ (value));
	}
	return { ...EMPTY, message: String(value) };
}

/**
 * A text is its own message, unless it is a structured error, alone or after the words that announce it.
 * @param {string} text
 * @returns {ReadableError}
 */
function readText(text) {
	const found = embeddedJson(text);
	// after a prefix only the object of an error counts: "one of [1,2,3]" is a sentence
	if (found && (!found.prefix || isPayload(found.value))) {
		const readable = read(found.value);
		if (readable.message) {
			return withTitle(readable, found.prefix);
		}
	}
	return { ...EMPTY, message: text };
}

/**
 * @param {string} text
 * @returns {{ prefix: string, value: object } | null} the JSON object or array that ends the text, and
 *  the words before it
 */
function embeddedJson(text) {
	const starts = /[{[]/g;
	for (let tried = 0; tried < MAX_JSON_STARTS && starts.exec(text); tried++) {
		const index = starts.lastIndex - 1;
		try {
			const value = JSON.parse(text.slice(index));
			if (value && typeof value === 'object') {
				// the words before it, without the colon that announces it
				const words = text.slice(0, index).trim();
				return { prefix: words.replace(/[\s:]+$/, ''), value };
			}
		} catch {
			// not the start of a structured error
		}
	}
	return null;
}

/**
 * @param {unknown} value
 * @returns {boolean} whether the value is the object of an error, or an array of them
 */
function isPayload(value) {
	const isObject = (/** @type {unknown} */ item) =>
		Boolean(item) && typeof item === 'object' && !Array.isArray(item);
	return Array.isArray(value) ? value.length > 0 && value.every(isObject) : isObject(value);
}

/**
 * @param {unknown[]} list
 * @returns {ReadableError} the errors of the list together; the list itself is their details
 */
function readList(list) {
	const items = list.map((item) =>
		typeof item === 'string' || (item && typeof item === 'object') ? read(item) : EMPTY
	);
	if (items.length === 1) {
		return items[0];
	}
	// texts are shown as they are; structured errors once each, as the list stays in the details
	const plain = list.every(
		(item, index) => typeof item === 'string' && items[index].message === item
	);
	const all = (/** @type {keyof ReadableError} */ key) =>
		items.map((item) => item[key]).filter(Boolean);
	const distinct = (/** @type {keyof ReadableError} */ key) => [...new Set(all(key))];
	const titles = distinct('title');
	return {
		title: titles.length === 1 ? titles[0] : '',
		message: (plain ? all('message') : distinct('message')).join('\n'),
		hint: distinct('hint').join('\n'),
		code: distinct('code').join(', '),
		details: plain ? '' : stringify(list)
	};
}

/**
 * @param {Record<string, unknown>} payload the object of an error, or a response that holds one
 * @returns {ReadableError}
 */
function readObject(payload) {
	const rest = { ...payload };
	/** @param {string} key a text of the payload shown up front, which leaves the details */
	const take = (key) => {
		const value = rest[key];
		if (typeof value !== 'string' && typeof value !== 'number') {
			return '';
		}
		delete rest[key];
		return String(value);
	};
	// the error of a response is the error to read: the message of the response announces it
	let readable = EMPTY;
	const nested = rest.error;
	if (typeof nested === 'string' ? nested.trim() : nested && typeof nested === 'object') {
		const inner = read(nested);
		if (inner.message) {
			readable = inner;
			delete rest.error;
		}
	}
	const own = take('message');
	const hasReason = typeof rest.reason === 'string' && rest.reason.trim() !== '';
	if (hasReason && !own && readable.message === nested) {
		// an error that only names itself, as { error: "conflict", reason: "…" }, tells its sentence as its reason
		readable = withTitle(readText(take('reason')), readable.message);
	} else if (readable.message) {
		readable = announced(readable, own);
	} else {
		// the error of the engine tells its exception when it has no message, another one its reason
		readable = readText(own || take('exception') || (hasReason ? take('reason') : ''));
	}
	// what the error already tells is not replaced: the same field of the response stays in the details
	const hint = readable.hint ? '' : take('hint');
	const code = readable.code ? '' : take('code');
	const title = readable.title ? '' : take('title');
	return {
		title: readable.title || title,
		message: readable.message,
		hint: readable.hint || (hint.trim() ? hint : ''),
		code: readable.code || code,
		details: joinDetails(readable.details, pretty(rest))
	};
}

/**
 * @param {ReadableError} readable the error of a response
 * @param {string} sentence the message of the response, as "Unable to start: " then the message of the error
 * @returns {ReadableError} the error under the title its response gives it
 */
function announced(readable, sentence) {
	if (!sentence || sentence === readable.message) {
		return readable;
	}
	return withTitle(
		readable,
		sentence.endsWith(readable.message)
			? sentence.slice(0, -readable.message.length).replace(/[\s:]+$/, '')
			: sentence
	);
}

/**
 * @param {ReadableError} readable
 * @param {string} title the title shown; the one it replaces stays in the details
 * @returns {ReadableError}
 */
function withTitle(readable, title) {
	if (!title || title === readable.title) {
		return readable;
	}
	return {
		...readable,
		title,
		details: joinDetails(readable.details, readable.title && stringify({ title: readable.title }))
	};
}

/**
 * @param {Record<string, unknown>} rest what an error holds beside what is shown up front
 * @returns {string} as indented JSON; a text of several lines, as a stack trace or the output of a
 *  command, follows under its name, readable
 */
function pretty(rest) {
	/** @type {Record<string, unknown>} */
	const json = {};
	const texts = [];
	for (const [key, value] of Object.entries(rest)) {
		if (typeof value === 'string' && value.includes('\n')) {
			texts.push(`${key}:\n${value}`);
		} else if (value !== undefined) {
			json[key] = value;
		}
	}
	return joinDetails(hasKeys(json) ? stringify(json) : '', ...texts);
}

/**
 * @param {...string} parts
 * @returns {string}
 */
function joinDetails(...parts) {
	return parts.filter(Boolean).join('\n\n');
}

/**
 * @param {object} value
 * @returns {boolean}
 */
function hasKeys(value) {
	return Object.keys(value).length > 0;
}

/**
 * @param {unknown} value
 * @param {number} [indent]
 * @returns {string} as JSON, or as a text when it cannot be written as JSON
 */
function stringify(value, indent = 2) {
	try {
		return JSON.stringify(value, null, indent) ?? String(value);
	} catch {
		return String(value);
	}
}
