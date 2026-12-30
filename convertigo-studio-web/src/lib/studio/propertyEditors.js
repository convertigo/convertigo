const CODE_HINT_RE =
	/(javascript|sequencejs|script|expression|xpath|sql|query|code|source|template|payload|body|json|xml|yaml|html|css|formula|condition)/i;
const NAME_CODE_RE = /\b(error|status|exit|country|currency|language|postal)\s+code\b/i;
const JAVASCRIPT_HINT_RE = /(javascript|sequencejs|typescript|\.js\b|\bjs\b)/i;
const EXPRESSION_HINT_RE = /\b(expression|condition|script|sequencejs)\b/i;
const SEMANTIC_COLOR_VALUES = new Set([
	'current',
	'auto',
	'neutral',
	'primary',
	'secondary',
	'tertiary',
	'success',
	'warning',
	'danger',
	'error',
	'muted'
]);

export const SMART_TYPE_MODES = [
	{ value: 'plain', text: 'TX' },
	{ value: 'script', text: 'JS' },
	{ value: 'source', text: 'SC' }
];

/**
 * @param {any} current
 * @param {any} target
 * @returns {boolean}
 */
export function isSamePropertyPickerTarget(current, target) {
	return (
		Boolean(current?.id) &&
		current.id === target?.id &&
		current.propertyName === target?.propertyName
	);
}

/**
 * Keeps the inline picker exclusive: clicking the same property, or the same cell of a table, closes
 * it, while clicking another property or cell transfers the picker to it.
 *
 * @param {any} current
 * @param {any} target
 * @param {number} serial
 * @returns {any | null}
 */
export function togglePropertyPickerTarget(current, target, serial = Date.now()) {
	if (!target?.id) {
		return current ?? null;
	}
	if (
		isSamePropertyPickerTarget(current, target) &&
		current.row === target.row &&
		current.column === target.column
	) {
		return null;
	}
	return { ...target, serial };
}

/**
 * @param {any} value
 * @returns {string}
 */
export function asEditorValue(value) {
	if (value == null) {
		return '';
	}
	if (Array.isArray(value)) {
		// lines, unless an item is itself an object or an array, which only JSON can show
		return value.some((item) => item && typeof item === 'object')
			? JSON.stringify(value, null, 2)
			: value.join('\n');
	}
	if (typeof value === 'object') {
		return JSON.stringify(value, null, 2);
	}
	return String(value);
}

/**
 * The JSON object or array a text holds, indented for a reader.
 * @param {string} text
 * @returns {string} the indented JSON, or '' when the text is not a JSON object or array
 */
export function indentedJson(text) {
	try {
		const value = JSON.parse(String(text ?? ''));
		return value && typeof value === 'object' ? JSON.stringify(value, null, 2) : '';
	} catch {
		return '';
	}
}

/**
 * The value a property editor opens with: a long JSON object or array kept on one line (the body of
 * an HTTP request of a Flow, for instance) opens indented, when indenting changes nothing but spaces.
 * @param {string} text
 * @returns {string}
 */
export function readableEditorValue(text) {
	const source = String(text ?? '');
	if (source.length < 80 || source.includes('\n')) {
		return source;
	}
	try {
		const value = JSON.parse(source);
		if (!value || typeof value !== 'object' || JSON.stringify(value) !== source.trim()) {
			return source;
		}
		return JSON.stringify(value, null, 2);
	} catch {
		return source;
	}
}

/**
 * Renders a Flow binding as the expression an author recognizes, without
 * exposing the persisted JSON contract.
 *
 * @param {any} binding
 * @returns {string}
 */
export function flowBindingPreview(binding) {
	const parsed = parseFlowBinding(binding);
	if (!parsed) {
		return asEditorValue(binding) || 'empty';
	}
	if (parsed.mode === 'literal') {
		return `Literal: ${asEditorValue(literalText(parsed.value)) || 'empty'}`;
	}
	if (parsed.mode === 'expression' && Array.isArray(parsed.parts)) {
		return expressionPartsPreview(parsed.parts) || 'Expression';
	}
	if (parsed.mode === 'expression' && parsed.expression) {
		return String(parsed.expression);
	}
	if (parsed.mode === 'source') {
		return sourceBindingPreview(parsed);
	}
	return asEditorValue(binding) || 'empty';
}

/**
 * What a property reads: the reference of the source as the tree shows it, or, once another one is
 * chosen and not applied yet, its expression.
 *
 * @param {any} row
 * @returns {string}
 */
export function flowBindingRowPreview(row) {
	return row?.valueText && row.value === row.originalValue
		? row.valueText
		: flowBindingPreview(row?.value);
}

/**
 * Whether a typed text is a reference, as the source of a page writes one: `@page.reason`, `@row.key.id`,
 * `@.orders_list.total`. Stored as a literal, the page would show this text. The provider of the page keeps as a
 * text a single name (`@anna`) that is no value of the page.
 *
 * @param {any} text
 * @returns {boolean}
 */
export function isTypedReference(text) {
	return (
		typeof text === 'string' &&
		/^@(?:[A-Za-z_$][\w$]*(?:\.[A-Za-z_$][\w$]*(?:#[\w$-]+)?|\[\d+\])*|(?:\.[A-Za-z_$][\w$]*(?:#[\w$-]+)?|\[\d+\])+)$/.test(
			text.trim()
		)
	);
}

/**
 * The expression a property of a page holds, as its source writes it (`page.me?.isManager === true`), null for a
 * literal, a reference or a value composed in the picker.
 *
 * @param {any} value the value of the property
 * @returns {string | null}
 */
export function flowBindingExpression(value) {
	const binding = parseFlowBinding(value);
	return binding?.mode === 'expression' && typeof binding.expression === 'string'
		? binding.expression
		: null;
}

/**
 * The value of a property whose field shows an expression, for the text typed in it: a reference stays one. Emptied,
 * it holds nothing.
 *
 * @param {any} text
 * @returns {string}
 */
export function flowExpressionBinding(text) {
	if (isTypedReference(text)) {
		return text.trim();
	}
	return JSON.stringify(
		String(text ?? '').trim()
			? { mode: 'expression', expression: String(text) }
			: { mode: 'literal', value: '' }
	);
}

/** @param {any} value */
function parseFlowBinding(value) {
	try {
		const parsed = typeof value === 'string' ? JSON.parse(value) : value;
		return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? parsed : null;
	} catch {
		return null;
	}
}

/** the declared types of a property whose literal is not an array or an object */
const SCALAR_TYPES = new Set(['string', 'number', 'integer', 'boolean']);

/**
 * @param {any} value
 * @returns {'array' | 'object' | ''} the kind of a literal that only JSON can write, '' for a scalar
 */
function structuredKind(value) {
	if (Array.isArray(value)) {
		return 'array';
	}
	return value && typeof value === 'object' ? 'object' : '';
}

/**
 * @param {any} value a literal
 * @returns {any} an array or an object as compact JSON, a scalar as it is
 */
function literalText(value) {
	return structuredKind(value) ? JSON.stringify(value) : value;
}

/**
 * The literal of a binding as the field of its property shows it: an array or an object as compact
 * JSON, which a text field would otherwise show as "[object Object]", and a scalar as it is. A
 * reference written as such (`@page.reason`) is its own text.
 *
 * @param {any} binding the value of the property
 * @returns {any}
 */
export function flowBindingLiteralText(binding) {
	return isTypedReference(binding)
		? binding.trim()
		: literalText(flowLiteralBinding(binding)?.value ?? '');
}

/**
 * The literal a property holds, null for a source or an expression. A property left alone gives its
 * default as it is (false, a label), which its field shows and changes as any other literal.
 *
 * @param {any} value the value of the property
 * @returns {Record<string, any> | null}
 */
export function flowLiteralBinding(value) {
	const binding = parseFlowBinding(value);
	if (binding) {
		return binding.mode === 'literal' ? binding : null;
	}
	return /^\s*[@[{]/.test(String(value ?? '')) ? null : { mode: 'literal', value: value ?? '' };
}

/**
 * The literal of a binding to store for the value of its field. The text typed for an array or an
 * object is its JSON, as the field shows it: once it is the JSON of a value of that kind, this value
 * is stored, so that typing does not turn the literal into text. The kind is the one of the current
 * literal, else of the declared type, else of the original literal unless a scalar type is declared,
 * which tell it while the text typed is not JSON yet. Any other value is stored as it is.
 *
 * @param {any} input the value of the field
 * @param {any} row the property
 * @returns {any}
 */
export function flowBindingLiteralInput(input, row) {
	const type = String(row?.flowType ?? '').toLowerCase();
	if (type === 'boolean' && ['true', 'false'].includes(input)) {
		return input === 'true';
	}
	const kind =
		structuredKind(parseFlowBinding(row?.value)?.value) ||
		(type === 'array' || type === 'object' ? type : '') ||
		(SCALAR_TYPES.has(type) ? '' : structuredKind(parseFlowBinding(row?.originalValue)?.value));
	if (!kind || typeof input !== 'string') {
		return input;
	}
	try {
		const value = JSON.parse(input);
		return structuredKind(value) === kind ? value : input;
	} catch {
		return input;
	}
}

/**
 * What the properties panel remembers of a text typed in the field of a literal, once it is stored.
 *
 * @param {any} text the value of the field
 * @param {any} row the property, with the literal stored for this text
 * @returns {{ text: any, shown: any, original: any }}
 */
export function flowBindingLiteralTyped(text, row) {
	return { text, shown: flowBindingLiteralText(row?.value), original: row?.originalValue };
}

/**
 * The text the field of a literal shows: the compact JSON of an array or an object, or what was typed
 * in the field, with its spaces and its way to write a number, for as long as this text denotes the
 * stored literal. The compact JSON shows again once the changes are applied, which renews the
 * original value, or once the value is changed from elsewhere.
 *
 * @param {any} row the property
 * @param {{ text: any, shown: any, original: any } | undefined} typed what
 *  {@link flowBindingLiteralTyped} remembered of the text typed last in the field
 * @returns {any}
 */
export function flowBindingLiteralFieldText(row, typed) {
	const shown = flowBindingLiteralText(row?.value);
	return typed && typed.shown === shown && typed.original === row?.originalValue
		? typed.text
		: shown;
}

/**
 * @param {any} row
 * @returns {any}
 */
export function propertyChoiceValue(row) {
	if (row?.editorClass !== 'flow-binding-editor') {
		return row?.value;
	}
	const binding = parseFlowBinding(row?.value);
	return binding?.mode === 'literal' ? binding.value : row?.value;
}

/**
 * Whether the stored value of a binding is a text in the field of its property: a literal or a reference as `@page.rows`,
 * which are typed over there. A source or an expression has a field of its own.
 *
 * @param {any} row
 * @returns {boolean}
 */
export function isStoredBindingText(row) {
	return (
		!!row?.valueText ||
		isTypedReference(row?.originalValue) ||
		flowLiteralBinding(row?.originalValue) != null
	);
}

/**
 * Keeps legacy or externally authored values editable as text while exposing
 * declared closed vocabularies as choices for their valid current values. A
 * value outside the vocabulary keeps its text field until another one is stored:
 * the text typed over it can be one of the values on its way to a longer one.
 *
 * @param {any} row
 * @returns {boolean}
 */
export function hasPropertyPossibleValues(row) {
	if (!Array.isArray(row?.values) || row.values.length === 0) {
		return false;
	}
	const isOption = (/** @type {any} */ value) =>
		row.values.some((option) => String(option?.value ?? option) === String(value));
	if (!isOption(propertyChoiceValue(row))) {
		return false;
	}
	const { editorClass, originalValue } = row;
	return (
		originalValue === undefined ||
		(editorClass === 'flow-binding-editor' && !isStoredBindingText(row)) ||
		isOption(propertyChoiceValue({ editorClass, value: originalValue }))
	);
}

/**
 * A property whose values are proposals: it takes a typed text as well, as an editable combo of the
 * Eclipse Studio. The name of a parameter of a call proposes the inputs its requestable declares and
 * keeps a name that is not one of them.
 *
 * @param {any} row
 * @returns {boolean}
 */
export function proposesValues(row) {
	return Boolean(row?.freeText) && Array.isArray(row?.values) && row.values.length > 0;
}

/**
 * The help of a property, as the foot of the panel shows it: what its descriptor says of it. A bean of
 * the engine separates a short text from a long one, which can hold HTML, with a bar; a property of the
 * source of a page or a step is a plain text, where a bar is a character.
 *
 * @param {any} row
 * @returns {string}
 */
export function propertyHelp(row) {
	const text = String(row?.shortDescription ?? '').trim();
	if (row?.flowKind !== undefined) {
		return text;
	}
	const [short, ...long] = text.split('|');
	const more = long
		.join('|')
		.replace(/<br\s*\/?>|<\/(?:p|li|div)>/gi, '\n')
		.replace(/<[^<>]*>/g, '')
		.replace(/\s*\n\s*/g, '\n')
		.trim();
	return [short.trim(), more === short.trim() ? '' : more].filter(Boolean).join('\n');
}

const BOOLEANS = ['false', 'true'];

/**
 * The values of a boolean of a step written as true or false, which it is chosen among. Another
 * expression, or one being typed, keeps its text; the editor of the property writes one.
 *
 * @param {any} row
 * @returns {string[] | null}
 */
export function writtenBooleanValues(row) {
	return row?.flowType === 'boolean' &&
		['expression', 'value'].includes(row.flowKind) &&
		!String(row.class ?? '').endsWith('Boolean') &&
		BOOLEANS.includes(String(row.value)) &&
		BOOLEANS.includes(String(row.originalValue ?? row.value))
		? BOOLEANS
		: null;
}

/** the characters the choices side by side can take, each as wide as the longest */
const SEGMENT_MAX_TEXT = 20;

/**
 * The control of a choice among values: the few short ones side by side, the others in a list, whose
 * labels would be cut side by side.
 *
 * @param {any[]} values
 * @returns {'segment' | 'combo'}
 */
export function choiceControl(values) {
	const lengths = values.map(
		(option) => String(option?.text ?? option?.['#text'] ?? option?.value ?? option).length
	);
	// the choice of no value has no text a button could show
	return values.length < 4 &&
		!lengths.includes(0) &&
		values.length * Math.max(...lengths) <= SEGMENT_MAX_TEXT
		? 'segment'
		: 'combo';
}

/**
 * The parts between the commas of a list or of an object written as a literal, or null when the text is not one.
 * @param {string} text
 * @param {string} open opening bracket
 * @returns {string[] | null}
 */
function literalParts(text, open) {
	const parts = [];
	let depth = 0;
	let quote = '';
	let from = 1;
	if (text[0] !== open) return null;
	for (let at = 0; at < text.length; at++) {
		const char = text[at];
		if (quote) {
			if (char === '\\') at++;
			else if (char === quote) quote = '';
		} else if ('"\'`'.includes(char)) quote = char;
		else if ('[{('.includes(char)) depth++;
		else if (depth === 1 && char === ',') {
			parts.push(text.slice(from, at).trim());
			from = at + 1;
		} else if (']})'.includes(char) && --depth === 0) {
			if (at < text.length - 1) return null;
			parts.push(text.slice(from, at).trim());
		}
	}
	return depth || quote ? null : parts.filter(Boolean);
}

/** The keys that name an item to its reader, the first found names it. */
const ITEM_NAME_KEYS = ['label', 'title', 'name', 'path', 'field', 'entity', 'id', 'value', 'as'];

/**
 * The names of the items of a list written as a literal: what a reader wants to know of it at first sight.
 * @param {any} text JSON or literal text of the property
 * @returns {string[] | null} null when the text is not a list that can be told: an expression, a spread
 */
export function listItemNames(text) {
	const items = literalParts(String(text ?? '').trim(), '[');
	if (!items || items.some((item) => item.startsWith('...'))) return null;
	const unquoted = (/** @type {string} */ value) => /^(["'])(.*)\1$/s.exec(value)?.[2];
	return items.map((item) => {
		const fields = new Map(
			(literalParts(item, '{') ?? []).map((field) => {
				const [, key = '', value = ''] = /^["']?([\w$]+)["']?\s*:\s*(.*)$/s.exec(field) ?? [];
				return [key, unquoted(value) ?? ''];
			})
		);
		const named = ITEM_NAME_KEYS.find((key) => fields.get(key));
		return (
			unquoted(item) ||
			(named && fields.get(named)) ||
			(item.length > 24 ? `${item.slice(0, 23)}…` : item)
		);
	});
}

/**
 * Whether the text of a one-line field is longer than what its half of the panel shows: it takes the whole width.
 * @param {string} type type of the field
 * @param {any} value stored value, so that the field does not move while it is typed
 */
export function isLongLine(type, value) {
	return (type === 'text' || type === 'combo-text') && String(value ?? '').length > 22;
}

/**
 * Tells whether the native color input can show a color. It only knows #rrggbb and shows black for
 * the rest: the token of a theme, a variable, no value yet. The value to look at is the stored one,
 * so that the control stays the same while a value is typed.
 * @param {any} value
 * @returns {boolean}
 */
export function isPlainColor(value) {
	return /^#[0-9a-f]{6}$/i.test(String(value ?? '').trim());
}

/**
 * Detects a closed semantic color vocabulary from its values rather than from
 * a component or property name. This keeps the presentation metadata-driven.
 *
 * @param {any} row
 * @returns {boolean}
 */
export function isSemanticColorProperty(row) {
	if (!hasPropertyPossibleValues(row)) {
		return false;
	}
	const values = row.values.map((option) => String(option?.value ?? option).toLowerCase());
	return (
		values.some((value) => ['primary', 'secondary', 'tertiary'].includes(value)) &&
		values.every((value) => SEMANTIC_COLOR_VALUES.has(value))
	);
}

/** @param {any[]} parts */
function expressionPartsPreview(parts) {
	let preview = '';
	let previousWasValue = false;
	for (const part of parts) {
		if (part?.kind === 'expression') {
			const expression = String(part.expression ?? '').trim();
			if (expression) {
				preview += `${preview ? ' ' : ''}${expression} `;
				previousWasValue = false;
			}
			continue;
		}
		const value =
			part?.kind === 'source'
				? sourceBindingPreview(part)
				: part?.kind === 'literal'
					? JSON.stringify(part.value ?? '')
					: '';
		if (!value) continue;
		if (previousWasValue) preview += ' + ';
		preview += value;
		previousWasValue = true;
	}
	return preview.trim();
}

/** @param {any} binding */
function sourceBindingPreview(binding) {
	const source = binding?.source ?? {};
	const category = String(source.category ?? '').trim();
	const name = String(
		source.name ?? source.value ?? source.actionId ?? source.scopeId ?? source.operation ?? ''
	).trim();
	// A root selector repeats its category in value; a named producer does not.
	const rootSelector =
		source.name == null &&
		source.actionId == null &&
		source.scopeId == null &&
		source.operation == null &&
		source.value != null &&
		name === category;
	// what a place gives its content is read by its name, as the row of a table; a loop by the name of the loop
	const scope = category === 'iteration' && source.value ? String(source.scopeId ?? '') : '';
	const origin = source.label
		? String(source.label)
		: scope
			? scope.includes(':')
				? scope.slice(scope.lastIndexOf(':') + 1)
				: `${scope}.${name}`
			: [category, rootSelector ? '' : name].filter(Boolean).join('.');
	const path = Array.isArray(binding?.path)
		? binding.path
				.map((part) =>
					part?.kind === 'index' || part?.index != null
						? `[${part.index ?? part.value}]`
						: part?.name != null
							? `.${part.name}`
							: ''
				)
				.join('')
		: '';
	return `${origin || 'Source'}${path}`;
}

/**
 * @param {any} row
 * @returns {string}
 */
function rowHints(row) {
	const label = String(row?.displayName ?? '');
	// the code of an error, of a status or of a country is a name, no source
	const name = NAME_CODE_RE.test(label)
		? label.replace(NAME_CODE_RE, '')
		: [row?.name, label].filter(Boolean).join(' ');
	return [name, row?.class, row?.description, row?.category].filter(Boolean).join(' ');
}

/**
 * @param {any} row
 * @returns {boolean}
 */
function isTextProperty(row) {
	const cls = String(row?.class ?? '');
	if (!cls.startsWith('java.lang.')) {
		return false;
	}
	return !/(Boolean|Integer|Long|Double|Float|Short|Byte)$/.test(cls);
}

/**
 * Whether the editor the provider declares for a property does more than the field of its row: choose
 * a source, compose an expression, or edit a type of its own (columns, icon, color, path, schema…).
 * The editor of a text, of a boolean, or of a literal that is a scalar or a choice, is this field.
 *
 * @param {any} row
 * @returns {boolean}
 */
export function hasOwnEditor(row) {
	const editor = String(row?.editorClass ?? '');
	if (!editor.startsWith('flow-') || ['flow-text-editor', 'flow-boolean-editor'].includes(editor)) {
		return false;
	}
	return !(
		editor === 'flow-literal-editor' &&
		(SCALAR_TYPES.has(String(row.flowType ?? '').toLowerCase()) || hasPropertyPossibleValues(row))
	);
}

/**
 * @param {any} row
 * @returns {boolean}
 */
export function isSmartTypeProperty(row) {
	return row?.smartType === true;
}

/**
 * @param {any} row
 * @returns {boolean}
 */
export function isIonProperty(row) {
	return row?.kind === 'ion';
}

/**
 * @param {any} row
 * @returns {boolean}
 */
export function isNgxSmartSourceProperty(row) {
	return row?.editorClass === 'NgxSmartSourcePropertyDescriptor';
}

/**
 * @param {any} row
 * @returns {boolean}
 */
export function isSmartSourceProperty(row) {
	return (
		isSmartTypeProperty(row) ||
		isNgxSmartSourceProperty(row) ||
		(isIonProperty(row) && ['script', 'source'].includes(row?.mode))
	);
}

/**
 * @param {any} value
 * @returns {boolean}
 */
function isTextEditorValue(value) {
	return (
		value == null ||
		typeof value === 'string' ||
		typeof value === 'number' ||
		typeof value === 'boolean' ||
		Array.isArray(value) ||
		typeof value === 'object'
	);
}

/**
 * @param {string} value
 * @returns {boolean}
 */
function looksLikeJavaScript(value) {
	return /(^|\n)\s*(\/\/|\/\*|include\s*\(|import\s+|export\s+|const\s+|let\s+|var\s+|function\s+|async\s+function|try\s*\{|if\s*\(|for\s*\(|while\s*\(|return\b|console\.|JSON\.|context\.|fsclient\.)/.test(
		value
	);
}

/**
 * @param {any} row
 * @param {string} selectedId
 * @returns {boolean}
 */
export function isMonacoProperty(row, selectedId = '') {
	if (
		!row ||
		row.category === 'Information' ||
		row.editorClass === 'flow-binding-editor' ||
		!isTextProperty(row) ||
		// a choice among values, as the JSON output of a project, is no code
		(Array.isArray(row.values) && row.values.length > 0)
	) {
		return false;
	}
	const value = asEditorValue(row.value);
	const hints = `${selectedId} ${rowHints(row)}`;
	return (
		row.flowKind === 'code' ||
		row.isMultiline ||
		value.includes('\n') ||
		value.length > 140 ||
		CODE_HINT_RE.test(hints)
	);
}

/**
 * @param {any} row
 * @param {string} selectedId
 * @returns {boolean}
 */
export function isCodeEditorProperty(row, selectedId = '') {
	if (!isMonacoProperty(row, selectedId)) {
		return false;
	}
	const hints = `${selectedId} ${rowHints(row)}`;
	return CODE_HINT_RE.test(hints) || getPropertyLanguage(row, selectedId) !== 'text';
}

/**
 * Indicates whether a property can be opened explicitly in the Studio code editor.
 * This is broader than isMonacoProperty because it is only used for user-triggered actions,
 * not for automatic tab selection.
 *
 * @param {any} row
 * @param {string} selectedId
 * @returns {boolean}
 */
export function canOpenCodeProperty(row, selectedId = '') {
	if (!row || row.category === 'Information' || !isTextEditorValue(row.value)) {
		return false;
	}
	// a source of a step, as [priority, xpath], a table, a choice among values, or a property its object
	// does not let change
	if (
		Array.isArray(row.value) ||
		row.sourceLabel !== undefined ||
		row.isDisabled === true ||
		hasPropertyPossibleValues(row)
	) {
		return false;
	}
	// Flow bindings have a structured Literal/Source/Compose editor. Opening
	// their persisted JSON in Monaco exposes an implementation detail and can
	// corrupt an otherwise valid typed binding.
	if (row.editorClass === 'flow-binding-editor') {
		return false;
	}
	if (isSmartSourceProperty(row) && row.mode === 'script') {
		return true;
	}
	if (isMonacoProperty(row, selectedId)) {
		return true;
	}
	const value = asEditorValue(row.value);
	const hints = `${selectedId} ${rowHints(row)}`;
	return value.includes('\n') || value.length > 140 || CODE_HINT_RE.test(hints);
}

/**
 * @param {any[]} properties
 * @param {string} selectedId
 * @returns {any}
 */
export function findPrimaryEditorProperty(properties, selectedId = '') {
	const candidates = (properties ?? []).filter((row) => isMonacoProperty(row, selectedId));
	if (candidates.length === 0) {
		return undefined;
	}
	return candidates
		.map((row) => ({
			row,
			score:
				(CODE_HINT_RE.test(`${selectedId} ${rowHints(row)}`) ? 1000 : 0) +
				(row.isMultiline ? 100 : 0) +
				Math.min(asEditorValue(row.value).length, 500)
		}))
		.sort((a, b) => b.score - a.score)[0].row;
}

/** @param {string} text */
function isJson(text) {
	try {
		JSON.parse(text);
		return true;
	} catch {
		return false;
	}
}

/**
 * An object or a list of a step or of a component is written as in the code: `{ id: input.id }`.
 * @param {any} row
 */
export function isWrittenAsCode(row) {
	const value = asEditorValue(row?.value).trim();
	return Boolean(row?.flowKind) && /^[{[]/.test(value) && !isJson(value);
}

/**
 * @param {any} row
 * @param {string} selectedId
 * @returns {string}
 */
export function getPropertyLanguage(row, selectedId = '') {
	if (isSmartSourceProperty(row) && row?.mode === 'script') {
		return 'javascript';
	}
	// the code of a property (the body of a calculation), whatever its name
	if (row?.flowKind === 'code') {
		return 'javascript';
	}
	const hints = `${selectedId} ${rowHints(row)}`.toLowerCase();
	const value = asEditorValue(row?.value).trim();
	const expressionLike = EXPRESSION_HINT_RE.test(hints);
	if (/typescript/.test(hints)) {
		return 'typescript';
	}
	if (JAVASCRIPT_HINT_RE.test(hints)) {
		return 'javascript';
	}
	if (/(xml|xpath|xsl)/.test(hints) || value.startsWith('<')) {
		return 'xml';
	}
	if (/sql|query/.test(hints)) {
		return 'sql';
	}
	if (/json/.test(hints) || value.startsWith('{') || value.startsWith('[')) {
		return isWrittenAsCode({ ...row, value }) ? 'javascript' : 'json';
	}
	if (/ya?ml/.test(hints)) {
		return 'yaml';
	}
	if (/html/.test(hints)) {
		return 'html';
	}
	if (/css/.test(hints)) {
		return 'css';
	}
	if (expressionLike || looksLikeJavaScript(value)) {
		return 'javascript';
	}
	return 'text';
}
