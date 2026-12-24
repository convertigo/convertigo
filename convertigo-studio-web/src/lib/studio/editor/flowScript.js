/**
 * What the code editor knows of FlowScript, the JavaScript subset of the source of a Flow: the blocks a Flow
 * calls, as a TypeScript declaration generated from the block catalog of its project (the catalog its palette
 * lists), and the inputs and the config its `_flow` header declares. Without Monaco: what needs it is given.
 */

/**
 * A block as studio.source.Blocks gives it, from the catalog: its properties and its output are schemas.
 * @typedef {{ id: string, description?: string, longDescription?: string, properties?: Record<string, any>, outputs?: { out?: any }, slots?: { name?: string, description?: string, params?: string[] }[] }} ScriptBlock
 */

/** the control blocks, which the call form of FlowScript writes `flow.if`, `flow.while`, `flow.forEach`, `flow.try` */
const CONTROL_BLOCKS = new Set(['if', 'while', 'forEach', 'try']);
/** the blocks that are JavaScript statements, never called */
const STATEMENT_BLOCKS = new Set(['return', 'throw']);
/**
 * The namespaces a browser page already names, by the type of that name: the editor checks a script as the code
 * of a page, where a second declaration of the name is ignored, so their blocks join that type.
 */
const BROWSER_NAMES = /** @type {Record<string, string>} */ ({ crypto: 'Crypto' });
const IDENTIFIER = /^[A-Za-z_$][\w$]*$/;
/** a schema is followed this deep: the output of a block may hold itself */
const MAX_DEPTH = 5;

/**
 * @param {string} name
 * @returns {string} the name as the key of a TypeScript member
 */
function memberKey(name) {
	return IDENTIFIER.test(name) ? name : JSON.stringify(name);
}

/**
 * @param {any} schema the schema of a property, of an output or of an input
 * @param {boolean} [given] whether its fields are all there, as the ones of an output
 * @param {number} [depth]
 * @returns {string} its TypeScript type; what the schema does not type is `any`
 */
export function schemaType(schema, given = false, depth = 0) {
	if (!schema || typeof schema != 'object' || depth > MAX_DEPTH) {
		return 'any';
	}
	if (Array.isArray(schema.enum) && schema.enum.length) {
		return schema.enum.map((/** @type {any} */ choice) => JSON.stringify(choice)).join(' | ');
	}
	const types = String(schema.type ?? '')
		.split('|')
		.map((type) => {
			switch (type.trim()) {
				case 'string':
					return 'string';
				case 'number':
				case 'integer':
					return 'number';
				case 'boolean':
					return 'boolean';
				case 'null':
					return 'null';
				case 'array': {
					const item = schemaType(schema.items, given, depth + 1);
					return item.includes(' | ') ? `(${item})[]` : `${item}[]`;
				}
				case 'object': {
					const fields = Object.entries(
						schema.properties && typeof schema.properties == 'object' ? schema.properties : {}
					);
					if (!fields.length) {
						return 'Record<string, any>';
					}
					return `{ ${fields
						.map(
							([name, field]) =>
								`${memberKey(name)}${given || field?.required === true ? '' : '?'}: ${schemaType(field, given, depth + 1)}; `
						)
						.join('')}[key: string]: any }`;
				}
				default:
					return 'any';
			}
		});
	return types.includes('any') ? 'any' : [...new Set(types)].join(' | ');
}

/**
 * @param {any} schema the schema of a property or of an input
 * @returns {string} what it says of itself in one line: its description, then its default value
 */
function schemaDoc(schema) {
	const description = String(schema?.description ?? schema?.label ?? '').trim();
	const fallback =
		schema?.default === undefined || schema.default === ''
			? ''
			: `Default: ${JSON.stringify(schema.default)}.`;
	const separator = /[.!?:]$/.test(description) ? ' ' : '. ';
	return description && fallback
		? `${description}${separator}${fallback}`
		: description || fallback;
}

/**
 * @param {string[]} lines the lines of a documentation
 * @param {string} indent
 * @returns {string} their JSDoc comment, or nothing
 */
function jsDoc(lines, indent) {
	const text = lines
		.flatMap((line) => String(line ?? '').split(/\r?\n/))
		.map((line) => line.replaceAll('*/', '*\\/').trimEnd());
	while (text.length && !text.at(-1)) {
		text.pop();
	}
	if (!text.length) {
		return '';
	}
	return text.length == 1
		? `${indent}/** ${text[0]} */\n`
		: `${indent}/**\n${text.map((line) => `${indent} * ${line}`.trimEnd()).join('\n')}\n${indent} */\n`;
}

/**
 * @param {ScriptBlock} block
 * @param {string} name the name the block is called by
 * @param {string} indent
 * @returns {string} the block as a method: its properties as the fields of its only argument, each with its
 *  type and its description, its slots as `$$` functions, and its output as its result
 */
function blockMethod(block, name, indent) {
	const inner = `${indent}\t`;
	let fields = '';
	for (const [key, property] of Object.entries(block.properties ?? {})) {
		fields += jsDoc([schemaDoc(property)], inner);
		fields += `${inner}${memberKey(key)}${property?.required === true ? '' : '?'}: ${schemaType(property)};\n`;
	}
	for (const slot of block.slots ?? []) {
		if (!slot?.name) continue;
		const scope = (slot.params ?? []).map((param) => `${memberKey(param)}: any`).join('; ');
		fields += jsDoc([slot.description ?? ''], inner);
		fields += `${inner}${memberKey(`$$${slot.name}`)}?: (${scope ? `scope: { ${scope} }` : ''}) => any;\n`;
	}
	const doc = jsDoc(
		[block.description ?? '', ...(block.longDescription ? ['', block.longDescription] : [])],
		indent
	);
	const properties = fields ? `properties: {\n${fields}${indent}}` : 'properties?: {}';
	return `${doc}${indent}${memberKey(name)}(${properties}): ${schemaType(block.outputs?.out, true)};\n`;
}

/**
 * The TypeScript declaration of FlowScript for the blocks of a project: `flow` with its imports typed by
 * namespace (`const { get } = flow.import("http")`), each namespace under its name (`http.get`), the blocks
 * without namespace as functions, and the `local` and `current` scopes. Its types are in the FlowScript
 * namespace; the names it declares are the ones a Flow reads without declaring them.
 * @param {ScriptBlock[]} blocks the blocks of the catalog
 * @returns {string}
 */
export function flowScriptDeclaration(blocks) {
	/** @type {Map<string, ScriptBlock[]>} the blocks of each namespace, "" for the blocks without one */
	const namespaces = new Map();
	for (const block of blocks ?? []) {
		const id = String(block?.id ?? '');
		if (!id) continue;
		const namespace = id.slice(0, Math.max(id.lastIndexOf('.'), 0));
		// a namespace under another one is a member of it, as entity.model under entity
		for (let end = namespace.indexOf('.'); end > 0; end = namespace.indexOf('.', end + 1)) {
			if (!namespaces.has(namespace.slice(0, end))) namespaces.set(namespace.slice(0, end), []);
		}
		namespaces.set(namespace, [...(namespaces.get(namespace) ?? []), block]);
	}
	const named = [...namespaces.keys()].filter(Boolean);
	const root = namespaces.get('') ?? [];
	let text =
		'// FlowScript: the blocks of the project, generated from its block catalog\ndeclare namespace FlowScript {\n';
	text +=
		'\t/** the blocks of each namespace, as flow.import gives them */\n\tinterface Namespaces {\n';
	for (const namespace of named) {
		text += `\t\t${JSON.stringify(namespace)}: {\n`;
		for (const block of namespaces.get(namespace) ?? []) {
			text += blockMethod(block, block.id.slice(namespace.length + 1), '\t\t\t');
		}
		for (const child of named) {
			if (child.startsWith(`${namespace}.`) && !child.slice(namespace.length + 1).includes('.')) {
				text += `\t\t\t${memberKey(child.slice(namespace.length + 1))}: Namespaces[${JSON.stringify(child)}];\n`;
			}
		}
		text += '\t\t};\n';
	}
	text += '\t}\n';
	text += '\t/** what flow gives besides the blocks of its own namespace */\n\tinterface Flow {\n';
	text += jsDoc(
		[
			'Imports blocks of a namespace, at the top of the source:',
			'`const { get, post: httpPost } = flow.import("http")`, or the namespace itself:',
			'`const http = flow.import("http")`.'
		],
		'\t\t'
	);
	text +=
		'\t\timport<Namespace extends keyof Namespaces>(namespace: Namespace): Namespaces[Namespace];\n';
	text += jsDoc(['`fallback` when `value` is null, undefined or "".'], '\t\t');
	text += '\t\tdefault<Value, Fallback>(value: Value, fallback: Fallback): Value | Fallback;\n';
	for (const block of root.filter((block) => CONTROL_BLOCKS.has(block.id))) {
		text += blockMethod(block, block.id, '\t\t');
	}
	text += '\t}\n';
	for (const namespace of named.filter((namespace) => BROWSER_NAMES[namespace])) {
		text += `\ttype ${BROWSER_NAMES[namespace]} = Namespaces[${JSON.stringify(namespace)}];\n`;
	}
	text += '}\n';
	text += jsDoc(['The blocks and the functions of FlowScript.'], '');
	text += `declare const flow: FlowScript.Flow${namespaces.has('flow') ? ' & FlowScript.Namespaces["flow"]' : ''};\n`;
	text += jsDoc(
		['The locals of the function: `local.x` is the `x` that `const x` or `let x` declares.'],
		''
	);
	text += 'declare const local: Record<string, any>;\n';
	text += jsDoc(['The item a list block or `flow.forEach` is running on.'], '');
	text += 'declare const current: any;\n';
	for (const namespace of named) {
		if (BROWSER_NAMES[namespace]) {
			text += `interface ${BROWSER_NAMES[namespace]} extends FlowScript.${BROWSER_NAMES[namespace]} {}\n`;
		} else if (namespace != 'flow' && IDENTIFIER.test(namespace)) {
			text += `declare const ${namespace}: FlowScript.Namespaces[${JSON.stringify(namespace)}];\n`;
		}
	}
	for (const block of root) {
		if (
			!CONTROL_BLOCKS.has(block.id) &&
			!STATEMENT_BLOCKS.has(block.id) &&
			IDENTIFIER.test(block.id)
		) {
			text += blockMethod(block, block.id, '').replace(/^(?=[\w$]+\()/m, 'declare function ');
		}
	}
	return text;
}

/**
 * Reads a JavaScript literal as the header of a Flow holds: an object, a list, a text, a number, true, false
 * or null, with comments and trailing commas. It is read, never evaluated.
 * @param {string} text
 * @param {number} from where the literal starts
 * @returns {any} its value
 * @throws {SyntaxError} when the text is not such a literal, as a header being written
 */
function readLiteral(text, from) {
	let at = from;
	const refused = () => new SyntaxError(`not a literal at ${at}`);
	const skip = () => {
		for (;;) {
			while (at < text.length && /\s/.test(text[at])) at++;
			const end = text.startsWith('//', at) ? '\n' : text.startsWith('/*', at) ? '*/' : '';
			if (!end) return;
			const found = text.indexOf(end, at + 2);
			at = found < 0 ? text.length : found + end.length;
		}
	};
	const word = () => {
		const match = /^[-+]?[\w$.]+/.exec(text.slice(at, at + 64));
		if (!match) throw refused();
		at += match[0].length;
		return match[0];
	};
	const quoted = () => {
		const quote = text[at++];
		let value = '';
		for (; at < text.length && text[at] != quote; at++) {
			if (text[at] == '\\') {
				at++;
				value += { n: '\n', t: '\t' }[text[at]] ?? text[at] ?? '';
			} else {
				value += text[at];
			}
		}
		if (at >= text.length) throw refused();
		at++;
		return value;
	};
	/** @returns {any} */
	const value = () => {
		skip();
		const open = text[at] ?? '';
		if (open == '{' || open == '[') {
			const close = open == '{' ? '}' : ']';
			/** @type {any} */
			const holder = open == '{' ? {} : [];
			at++;
			for (;;) {
				skip();
				if (text[at] == close) {
					at++;
					return holder;
				}
				if (open == '[') {
					holder.push(value());
				} else {
					const key = /["'`]/.test(text[at] ?? '') ? quoted() : word();
					skip();
					if (text[at++] != ':') throw refused();
					holder[key] = value();
				}
				skip();
				if (text[at] == ',') at++;
				else if (text[at] != close) throw refused();
			}
		}
		if (/["'`]/.test(open)) {
			return quoted();
		}
		const token = word();
		if (token == 'true' || token == 'false') return token == 'true';
		if (token == 'null') return null;
		if (token == 'undefined') return undefined;
		if (Number.isNaN(Number(token))) throw refused();
		return Number(token);
	};
	return value();
}

/**
 * @param {string} source a FlowScript
 * @returns {{ inputs: Record<string, any>, config: Record<string, any> }} the inputs its `_flow` header
 *  declares, each with its schema, and the config it declares; none while the header cannot be read
 */
export function flowHeader(source) {
	const header = /\bconst\s+_flow\s*=\s*(?=\{)/.exec(source ?? '');
	/** @type {any} */
	let declared = null;
	if (header) {
		try {
			declared = readLiteral(source, header.index + header[0].length);
		} catch {
			// a header being written declares nothing yet
		}
	}
	const object = (/** @type {any} */ value) =>
		value && typeof value == 'object' && !Array.isArray(value) ? value : {};
	return { inputs: object(declared?.inputs), config: object(declared?.config) };
}

/**
 * @typedef {{ name: string, path: string, type: string, documentation: string }} ScopeMember
 */

/**
 * What the header of a FlowScript declares where a member of `input` or of `config` is written: the inputs
 * after `input.`, with their type, their description and their default, and the keys of the config after
 * `config.`, at any depth (`config.api.`).
 * @param {string} source the FlowScript
 * @param {string} before the text of the line, up to the member or to what is written of it
 * @returns {ScopeMember[] | null} null where no member of `input` or `config` is written
 */
export function scopeMembers(source, before) {
	const access = /(?:^|[^\w$.])(input|config)((?:\.[\w$]+)*)\.$/.exec(
		before.replace(/[\w$]*$/, '')
	);
	if (!access) {
		return null;
	}
	const header = flowHeader(source);
	const inputs = access[1] == 'input';
	/** @type {any} */
	let members = inputs ? header.inputs : header.config;
	for (const name of access[2].split('.').filter(Boolean)) {
		members = inputs ? members?.[name]?.properties : members?.[name];
	}
	if (!members || typeof members != 'object' || Array.isArray(members)) {
		return [];
	}
	return Object.entries(members).map(([name, declared]) => ({
		name,
		path: `${access[1]}${access[2]}.${name}`,
		type: inputs
			? schemaType(declared, true)
			: Array.isArray(declared)
				? 'any[]'
				: declared === null
					? 'null'
					: typeof declared,
		documentation: inputs
			? schemaDoc(declared)
			: declared !== null && typeof declared == 'object'
				? ''
				: `Declared in the header: ${JSON.stringify(declared)}.`
	}));
}

/**
 * @param {string} source the FlowScript
 * @param {string} line a line of it
 * @param {number} column a column of the line, from 1
 * @returns {(ScopeMember & { startColumn: number, endColumn: number }) | null} the input or the config key
 *  the header declares for the name at the column, with the columns of that name
 */
export function scopeMemberAt(source, line, column) {
	const start = line.slice(0, column - 1).search(/[\w$]*$/);
	const name = /^[\w$]*/.exec(line.slice(start))?.[0] ?? '';
	const member = name
		? scopeMembers(source, line.slice(0, start))?.find((candidate) => candidate.name == name)
		: null;
	return member ? { ...member, startColumn: start + 1, endColumn: start + 1 + name.length } : null;
}

/** the parameters every Flow function declares, alone or together between their braces */
const FLOW_PARAMETERS = /^\{?\s*(?:(?:input|config|result)\s*,?\s*)+\}?$/;

/**
 * The function of a Flow always declares `{ input, config, result }`: the hint of the JavaScript checker that
 * one of them, or all, is never read (6133, 6198) says nothing of a Flow. A local never read keeps its hint.
 * @param {unknown} code the code of a marker of the JavaScript checker
 * @param {string} text the text it marks
 * @returns {boolean} whether it is such a hint
 */
export function isFlowParameterHint(code, text) {
	const value = String(/** @type {any} */ (code)?.value ?? code);
	return (value == '6133' || value == '6198') && FLOW_PARAMETERS.test(text);
}

/**
 * The object of a property, `{ note: local.note }`: a value, that the JavaScript checker reads as a block of
 * statements and underlines.
 * @param {string} text
 */
export function isObjectExpression(text) {
	if (!text.trimStart().startsWith('{')) return false;
	try {
		// parsed only, never called
		new Function(`return (${text}\n)`);
		return true;
	} catch {
		return false;
	}
}

/**
 * Drops the markers of the JavaScript checker that do not apply to the model of an editor.
 * @param {any} Monaco
 * @param {() => any} getModel the model of the editor while its markers are read again, null otherwise
 * @param {(marker: any, model: any) => boolean} keeps
 * @returns {{ dispose: () => void }}
 */
function dropMarkers(Monaco, getModel, keeps) {
	return Monaco.editor.onDidChangeMarkers((/** @type {any[]} */ resources) => {
		const model = getModel();
		if (!model || !resources.some((resource) => String(resource) === String(model.uri))) return;
		// once Monaco has told this change: it tells nothing of the markers set while it tells one, and
		// what draws the markers would keep the hints dropped here, their parameters faded
		queueMicrotask(() => {
			const markers = Monaco.editor.getModelMarkers({ resource: model.uri, owner: 'javascript' });
			const kept = markers.filter((/** @type {any} */ marker) => keeps(marker, model));
			if (kept.length < markers.length) {
				Monaco.editor.setModelMarkers(model, 'javascript', kept);
			}
		});
	});
}

/**
 * Leaves the object of a property without the errors of a block of statements.
 * @param {any} Monaco
 * @param {() => any} getModel the model of the editor while it shows the value of a property, null otherwise
 */
export function objectExpressionSupport(Monaco, getModel) {
	return dropMarkers(Monaco, getModel, (_marker, model) => !isObjectExpression(model.getValue()));
}

/**
 * Gives Monaco what the header of the FlowScript of an editor declares: its inputs and the keys of its config
 * are proposed after `input.` and `config.`, and told by the hover of their name. Drops also the hints of the
 * JavaScript checker about the parameters of the Flow function. All of it for the model of that editor only:
 * Monaco asks the providers of a language for each of its editors.
 * @param {any} Monaco
 * @param {() => any} getModel the model of the editor while it shows a FlowScript, null otherwise
 * @returns {{ dispose: () => void }[]} what is registered, to dispose with the editor
 */
export function flowScriptSupport(Monaco, getModel) {
	return [
		Monaco.languages.registerCompletionItemProvider('javascript', {
			triggerCharacters: ['.'],
			provideCompletionItems(/** @type {any} */ model, /** @type {any} */ position) {
				if (model !== getModel()) return null;
				const line = position.lineNumber;
				const members = scopeMembers(
					model.getValue(),
					model.getLineContent(line).slice(0, position.column - 1)
				);
				if (!members) return null;
				const word = model.getWordUntilPosition(position);
				return {
					suggestions: members.map((member) => ({
						label: member.name,
						kind: Monaco.languages.CompletionItemKind.Field,
						insertText: member.name,
						detail: member.type,
						documentation: member.documentation,
						// before the names of the document, which the checker proposes for a parameter
						sortText: ` ${member.name}`,
						range: {
							startLineNumber: line,
							endLineNumber: line,
							startColumn: word.startColumn,
							endColumn: word.endColumn
						}
					}))
				};
			}
		}),
		Monaco.languages.registerHoverProvider('javascript', {
			provideHover(/** @type {any} */ model, /** @type {any} */ position) {
				if (model !== getModel()) return null;
				const line = position.lineNumber;
				const member = scopeMemberAt(model.getValue(), model.getLineContent(line), position.column);
				if (!member) return null;
				return {
					range: {
						startLineNumber: line,
						endLineNumber: line,
						startColumn: member.startColumn,
						endColumn: member.endColumn
					},
					contents: [
						{ value: `\`\`\`typescript\n${member.path}: ${member.type}\n\`\`\`` },
						...(member.documentation ? [{ value: member.documentation }] : [])
					]
				};
			}
		}),
		dropMarkers(
			Monaco,
			getModel,
			(marker, model) => !isFlowParameterHint(marker.code, model.getValueInRange(marker))
		)
	];
}

/** the name of the declaration in the JavaScript checker */
export const SCRIPT_LIBRARY = 'ts:flowscript.d.ts';

/**
 * Holds the declaration of FlowScript in the JavaScript checker of Monaco. All the JavaScript editors of the
 * application share that one checker, where what is declared for one document is known in all of them: the
 * declaration is held only while the JavaScript editor used last shows a FlowScript, so that `flow`, `http`
 * or `log` are never proposed nor known in the JavaScript of a step, of a view or of a debugged script. The
 * TypeScript editors have another checker, which never gets it.
 * @returns {(javascript: { addExtraLib: (content: string, path: string) => { dispose: () => void } }, editor: unknown, declaration: string | null | undefined, used?: boolean) => void}
 *  tells what a JavaScript editor shows, to the JavaScript defaults of Monaco: the declaration of its
 *  FlowScript ("" before it is read), null for another JavaScript, undefined once the editor is closed or
 *  shows another language; and whether it is used now: shown, given another document, or focused
 */
export function scriptLibraryHolder() {
	/** @type {Map<unknown, string | null>} what the JavaScript editors show, the one used last at the end */
	const editors = new Map();
	/** @type {{ declaration: string, registration: { dispose: () => void } } | null} */
	let held = null;
	return (javascript, editor, declaration, used = false) => {
		if (declaration === undefined || used) {
			editors.delete(editor);
		}
		if (declaration !== undefined) {
			editors.set(editor, declaration);
		}
		const wanted = [...editors.values()].at(-1) || '';
		if (wanted !== (held?.declaration ?? '')) {
			held?.registration.dispose();
			held = wanted
				? { declaration: wanted, registration: javascript.addExtraLib(wanted, SCRIPT_LIBRARY) }
				: null;
		}
	};
}

/** the holder of the editors of the application */
export const scriptLibrary = scriptLibraryHolder();

/**
 * Reads the declaration of the blocks of projects: once for a project, then again only when its blocks
 * changed. The engine answers the blocks with their revision, and without them when asked with that revision.
 * @param {(service: string, data: Record<string, string>) => Promise<any>} call the call of a service
 * @returns {(id: string) => Promise<string>} gives the declaration for the project of a Flow, by its id
 */
export function blockDeclarations(call) {
	/** @type {Map<string, { revision: string, declaration: string }>} */
	const known = new Map();
	return async (id) => {
		const project = id.split(/[.:/]/)[0];
		const response = await call('studio.source.Blocks', {
			id,
			revision: known.get(project)?.revision ?? ''
		});
		if (Array.isArray(response?.blocks)) {
			known.set(project, {
				revision: String(response.revision ?? ''),
				declaration: flowScriptDeclaration(response.blocks)
			});
		}
		return known.get(project)?.declaration ?? '';
	};
}
