import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { URI } from 'monaco-editor/base/common/uri.js';
import { MarkerService } from 'monaco-editor/platform/markers/common/markerService.js';
import { describe, expect, it, vi } from 'vitest';
import {
	blockDeclarations,
	flowHeader,
	flowScriptDeclaration,
	flowScriptSupport,
	isFlowParameterHint,
	schemaType,
	scopeMemberAt,
	scopeMembers,
	SCRIPT_LIBRARY,
	scriptLibraryHolder
} from './flowScript.js';

/** blocks as studio.source.Blocks answers them, copied from the catalog of the Flow library */
const BLOCKS = [
	{
		id: 'http.get',
		description: 'Shortcut for http.request with method GET.',
		properties: {
			url: {
				label: 'URL',
				kind: 'template',
				type: 'string',
				description: 'HTTP URL template to call.'
			},
			query: { label: 'Query', kind: 'expression', type: 'object' },
			timeoutMs: { type: 'integer', default: 30000, description: 'Time allowed, in ms.' }
		},
		outputs: {
			out: {
				type: 'object',
				properties: {
					status: { type: 'integer' },
					headers: { type: 'object' },
					body: { type: 'unknown' },
					text: { type: 'string' }
				}
			}
		}
	},
	{
		id: 'http.post',
		description: 'Shortcut for http.request with method POST.',
		properties: { url: { type: 'string', required: true }, body: { type: 'unknown' } },
		outputs: { out: { type: 'object', properties: { status: { type: 'integer' } } } }
	},
	{
		id: 'crypto.uuid',
		description: 'Makes a random identifier.',
		properties: {},
		outputs: { out: { type: 'string' } }
	},
	{
		id: 'flow.call',
		description: 'Executes a Flow of the project.',
		longDescription: 'Its result is the result of the called Flow.',
		properties: {
			flow: { type: 'string', description: 'Project Flow to execute.' },
			onError: {
				type: 'string',
				enum: ['raise', 'return'],
				default: 'raise',
				description: 'When the called Flow fails.'
			}
		},
		outputs: { out: { type: 'unknown' } }
	},
	{
		id: 'entity.model.read',
		description: 'Reads an entity.',
		properties: { id: { type: 'string' } },
		outputs: { out: { type: 'object', properties: { values: { type: 'object' } } } }
	},
	{
		id: 'log',
		description: 'Writes a line in the log.',
		properties: {
			message: { type: 'string', description: 'What to write.' },
			level: { type: 'string', enum: ['debug', 'info', 'warn'], default: 'info' }
		},
		outputs: { out: { type: 'unknown', hidden: true } }
	},
	{
		id: 'forEachChunk',
		description: 'Runs a slot on each chunk of a source.',
		properties: { source: { type: 'array|string' }, size: { type: 'integer', default: 100 } },
		slots: [
			{ name: 'each', params: ['chunk'], description: 'Runs once per chunk.' },
			{ name: 'reduce', params: ['acc', 'value'] }
		],
		outputs: { out: { type: 'array', items: { type: 'unknown' } } }
	},
	{
		id: 'if',
		description: 'Runs then or else.',
		properties: { condition: { type: 'boolean' } },
		slots: [{ name: 'then' }, { name: 'else' }]
	},
	{ id: 'return', description: 'Ends the Flow.', properties: { value: { type: 'unknown' } } }
];

/** a valid Flow, as an author writes it */
const SOURCE = `const _flow = {
  sourceVersion: 3,
  inputs: {
    status: { type: "string", default: "open", description: "The status of the orders to list." },
    limit: { type: "number" },
    // the customer whose orders are listed
    customer: { type: "object", properties: { id: { type: "string" }, vip: { type: "boolean" } } },
  },
  config: { api: { url: "https://example.org/orders", retries: 3 }, ops: 'ops@example.org' },
}

const { get: httpGet } = flow.import("http")

function ListOrders({ input, config, result }) {
  const page = httpGet({ url: config.api.url, query: { status: input.status } })
  if (page.status != 200) {
    throw { code: "ORDERS_UNAVAILABLE", message: "orders source answered " + page.status }
  }
  local.key = crypto.uuid({})
  log({ message: "listed" })
  return { orders: page.body.orders, key: local.key }
}
`;

describe('The type of a schema of the catalog', () => {
	it('is the TypeScript type of its values', () => {
		expect(schemaType({ type: 'string' })).toBe('string');
		expect(schemaType({ type: 'integer' })).toBe('number');
		expect(schemaType({ type: 'array|string' })).toBe('any[] | string');
		expect(schemaType({ type: 'string', enum: ['raise', 'return'] })).toBe('"raise" | "return"');
		expect(schemaType({ type: 'array', items: { type: 'string', enum: ['a', 'b'] } })).toBe(
			'("a" | "b")[]'
		);
		expect(schemaType({ type: 'object' })).toBe('Record<string, any>');
	});

	it('is any for what the catalog does not type', () => {
		expect(schemaType({ type: 'unknown' })).toBe('any');
		expect(schemaType({ kind: 'path' })).toBe('any');
		expect(schemaType(undefined)).toBe('any');
		expect(schemaType({ type: 'requestable' })).toBe('any');
	});

	it('gives the fields of an output, and leaves the fields of a property optional', () => {
		const schema = { type: 'object', properties: { id: { type: 'string' }, 'x-y': {} } };
		expect(schemaType(schema, true)).toBe('{ id: string; "x-y": any; [key: string]: any }');
		expect(schemaType(schema)).toBe('{ id?: string; "x-y"?: any; [key: string]: any }');
	});

	it('stops in a schema that holds itself', () => {
		/** @type {any} */
		const tree = { type: 'object', properties: {} };
		tree.properties.child = tree;
		expect(schemaType(tree)).toMatch(/child\?: any; /);
	});
});

describe('The declaration of FlowScript generated from the catalog', () => {
	const declaration = flowScriptDeclaration(BLOCKS);

	it('declares each namespace with its blocks, their properties and their output', () => {
		expect(declaration).toContain('"http": {');
		expect(declaration).toContain('\t\t\t/** Shortcut for http.request with method GET. */\n');
		expect(declaration).toContain(
			'\t\t\t\t/** HTTP URL template to call. */\n\t\t\t\turl?: string;'
		);
		expect(declaration).toContain('/** Time allowed, in ms. Default: 30000. */');
		// a property without description is told by its label
		expect(declaration).toContain('\t\t\t\t/** Query */\n\t\t\t\tquery?: Record<string, any>;');
		expect(declaration).toContain(
			'}): { status: number; headers: Record<string, any>; body: any; text: string; [key: string]: any };'
		);
		// a required property is not optional
		expect(declaration).toMatch(/post\(properties: \{\n\t+url: string;/);
		expect(declaration).toContain('declare const http: FlowScript.Namespaces["http"];');
	});

	it('gives the long description of a block after its description', () => {
		expect(declaration).toContain(
			' * Executes a Flow of the project.\n\t\t\t *\n\t\t\t * Its result is the result of the called Flow.\n'
		);
	});

	it('gives the namespace under another one as a member of it', () => {
		expect(declaration).toContain('"entity": {\n\t\t\tmodel: Namespaces["entity.model"];');
		expect(declaration).toContain('declare const entity: FlowScript.Namespaces["entity"];');
		expect(declaration).not.toContain('declare const entity.model');
	});

	it('declares the blocks without namespace as functions, with their slots', () => {
		expect(declaration).toContain('declare function log(properties: {');
		expect(declaration).toContain('level?: "debug" | "info" | "warn";');
		expect(declaration).toContain('$$each?: (scope: { chunk: any }) => any;');
		expect(declaration).toContain('$$reduce?: (scope: { acc: any; value: any }) => any;');
	});

	it('writes the control blocks from flow, and no statement as a function', () => {
		expect(declaration).toMatch(
			/interface Flow \{[^]*\n\t\tif\(properties: \{[^]*\$\$then\?: \(\) => any;/
		);
		expect(declaration).not.toContain('declare function if');
		expect(declaration).not.toContain('declare function return');
		expect(declaration).toContain(
			'declare const flow: FlowScript.Flow & FlowScript.Namespaces["flow"];'
		);
	});

	it('joins the blocks of crypto to the crypto of a page, which cannot be declared twice', () => {
		expect(declaration).toContain('interface Crypto extends FlowScript.Crypto {}');
		expect(declaration).not.toContain('declare const crypto');
	});

	it('declares nothing but flow and its scopes without blocks', () => {
		const empty = flowScriptDeclaration([]);
		expect(empty).toContain('declare const flow: FlowScript.Flow;');
		expect(empty).toContain('declare const local: Record<string, any>;');
		expect(empty.match(/^declare /gm)).toHaveLength(4);
	});
});

describe('The JavaScript checker of the editor, given the declaration', () => {
	// the checker Monaco runs is the TypeScript language service on a JavaScript file, with these options
	const require = createRequire(import.meta.url);
	const ts = require('typescript');
	const libraries = require.resolve('typescript').replace(/[^/\\]+$/, '');
	const MODEL = 'inmemory://model/1';
	/** @type {Record<string, string>} */
	const files = {};
	let version = 0;
	const service = ts.createLanguageService({
		getCompilationSettings: () => ({
			allowNonTsExtensions: true,
			allowJs: true,
			target: ts.ScriptTarget.ESNext
		}),
		getScriptFileNames: () => Object.keys(files),
		getScriptVersion: (/** @type {string} */ name) => (name in files ? String(version) : '0'),
		getScriptSnapshot: (/** @type {string} */ name) => {
			const text =
				files[name] ?? (ts.sys.fileExists(name) ? readFileSync(name, 'utf8') : undefined);
			return text === undefined ? undefined : ts.ScriptSnapshot.fromString(text);
		},
		getScriptKind: (/** @type {string} */ name) =>
			name.endsWith('.d.ts') ? ts.ScriptKind.TS : ts.ScriptKind.JS,
		getCurrentDirectory: () => '',
		getDefaultLibFileName: () => `${libraries}lib.esnext.full.d.ts`,
		fileExists: (/** @type {string} */ name) => name in files || ts.sys.fileExists(name),
		readFile: (/** @type {string} */ name) => files[name] ?? ts.sys.readFile(name)
	});
	const declaration = flowScriptDeclaration(BLOCKS);

	/**
	 * @param {string} source a script, with ¦ where the author is
	 * @param {boolean} [known] whether the checker holds the declaration
	 */
	function open(source, known = true) {
		version++;
		files[MODEL] = source.replace('¦', '');
		if (known) files[SCRIPT_LIBRARY] = declaration;
		else delete files[SCRIPT_LIBRARY];
		return source.indexOf('¦');
	}

	/** @returns {string[]} the hints the editor shows, with what they mark */
	function hints() {
		return [
			...service.getSyntacticDiagnostics(MODEL),
			...service.getSuggestionDiagnostics(MODEL)
		].map(
			(/** @type {any} */ hint) =>
				`${hint.code} ${files[MODEL].slice(hint.start, hint.start + hint.length)}`
		);
	}

	/** @param {string} source @returns {string[]} what is proposed at ¦ */
	function proposed(source) {
		const at = open(source);
		return (service.getCompletionsAtPosition(MODEL, at, {})?.entries ?? []).map(
			(/** @type {any} */ entry) => entry.name
		);
	}

	/** @param {string} source @returns {string} what the hover tells at ¦ */
	function hover(source) {
		const info = service.getQuickInfoAtPosition(MODEL, open(source));
		return `${ts.displayPartsToString(info?.displayParts)}\n${ts.displayPartsToString(info?.documentation)}`;
	}

	it('is valid for the checker', () => {
		open('');
		const program = /** @type {any} */ (service.getProgram());
		const library = program.getSourceFile(SCRIPT_LIBRARY);
		expect([
			...program.getSyntacticDiagnostics(library),
			...program.getSemanticDiagnostics(library)
		]).toEqual([]);
	});

	it('finds nothing to say of a valid Flow, but of the parameters of its function', () => {
		open(SOURCE, false);
		// what the editor showed before: flow is not a name it knows
		expect(hints()).toEqual(['2570 flow', '6133 result']);
		open(SOURCE);
		expect(hints()).toEqual(['6133 result']);
		// and that hint is the one the editor drops
		expect(isFlowParameterHint('6133', 'result')).toBe(true);
	});

	it('still tells a syntax error, and a local never read', () => {
		open(SOURCE.replace('local.key = crypto.uuid({})', 'const unused = = 1'));
		expect(hints()).toContain('1109 =');
		open(SOURCE.replace('local.key = crypto.uuid({})', 'const unused = 1'));
		expect(hints()).toContain('6133 unused');
		expect(isFlowParameterHint('6133', 'unused')).toBe(false);
	});

	it('proposes the namespaces in flow.import', () => {
		expect(proposed('const { get } = flow.import("¦")\n').sort()).toEqual([
			'crypto',
			'entity',
			'entity.model',
			'flow',
			'http'
		]);
	});

	it('proposes the blocks of the namespace where they are imported, and after its name', () => {
		expect(proposed('const { ¦ } = flow.import("http")\n')).toEqual(
			expect.arrayContaining(['get', 'post'])
		);
		expect(proposed('const { ¦ } = flow.import("http")\n')).not.toContain('uuid');
		expect(proposed('function F({ input }) {\n  local.page = http.¦\n}\n').slice(0, 2)).toEqual([
			'get',
			'post'
		]);
		expect(proposed('function F({ input }) {\n  local.e = entity.model.¦\n}\n')[0]).toBe('read');
		expect(proposed('function F({ input }) {\n  local.id = crypto.¦\n}\n')).toContain('uuid');
		expect(proposed('function F({ input }) {\n  flow.¦\n}\n')).toEqual(
			expect.arrayContaining(['call', 'default', 'if', 'import'])
		);
	});

	it('proposes the properties and the slots of a block in its call, and the fields of its output', () => {
		const imported = 'const { get } = flow.import("http")\nfunction F({ input }) {\n';
		expect(proposed(`${imported}  const page = get({ ¦ })\n}\n`).slice(0, 3)).toEqual([
			'query',
			'timeoutMs',
			'url'
		]);
		expect(
			proposed(`${imported}  const page = get({ url: "x" })\n  return page.¦\n}\n`).slice(0, 4)
		).toEqual(['body', 'headers', 'status', 'text']);
		expect(proposed('function F({ input }) {\n  forEachChunk({ ¦ })\n}\n')).toEqual(
			expect.arrayContaining(['source', 'size', '$$each', '$$reduce'])
		);
		expect(proposed('function F({ input }) {\n  lo¦\n}\n')).toEqual(
			expect.arrayContaining(['local', 'log'])
		);
	});

	it('tells a block and its properties with their type and their documentation', () => {
		const call = 'const { get } = flow.import("http")\nfunction F({ input }) {\n  const page = ';
		const block = hover(`${call}g¦et({ url: "x" })\n}\n`);
		expect(block).toContain('url?: string');
		expect(block).toContain('Shortcut for http.request with method GET.');
		const property = hover(`${call}get({ timeo¦utMs: 3 })\n}\n`);
		expect(property).toContain('timeoutMs?: number');
		expect(property).toContain('Time allowed, in ms. Default: 30000.');
		expect(hover('function F({ input }) {\n  flow.ca¦ll({ flow: "Other" })\n}\n')).toContain(
			'Its result is the result of the called Flow.'
		);
		// a block imported under another name keeps its documentation
		const renamed = hover(
			'const { get: httpGet } = flow.import("http")\nfunction F({ input }) {\n  const page = http¦Get({})\n}\n'
		);
		expect(renamed).toContain('url?: string');
		expect(renamed).toContain('Shortcut for http.request with method GET.');
	});

	it('knows none of it in a JavaScript that is not a Flow, when it does not hold the declaration', () => {
		const at = open('function onStep() {\n  ¦\n}\n', false);
		const names = (service.getCompletionsAtPosition(MODEL, at, {})?.entries ?? []).map(
			(/** @type {any} */ entry) => entry.name
		);
		expect(names).toContain('onStep');
		for (const name of ['flow', 'http', 'entity', 'local', 'current', 'log', 'forEachChunk']) {
			expect(names).not.toContain(name);
		}
	});
});

describe('The declaration held by the JavaScript checker', () => {
	/** the JavaScript defaults of Monaco: the libraries their checker holds */
	function checker() {
		/** @type {Map<string, string>} */
		const libraries = new Map();
		return {
			libraries,
			addExtraLib: vi.fn((/** @type {string} */ content, /** @type {string} */ path) => {
				libraries.set(path, content);
				return { dispose: () => void (libraries.get(path) === content && libraries.delete(path)) };
			})
		};
	}

	it('is the one of the Flow shown, once it is read', () => {
		const javascript = checker();
		const show = scriptLibraryHolder();
		show(javascript, 'code', '', true);
		expect(javascript.libraries.size).toBe(0);
		show(javascript, 'code', 'declare const flow: any;');
		expect([...javascript.libraries]).toEqual([[SCRIPT_LIBRARY, 'declare const flow: any;']]);
		// the same declaration is not given again, as the editor tells what it shows at each change
		show(javascript, 'code', 'declare const flow: any;');
		expect(javascript.addExtraLib).toHaveBeenCalledTimes(1);
		// the blocks of the project changed
		show(javascript, 'code', 'declare const flow: any; declare const orders: any;');
		expect([...javascript.libraries.values()]).toEqual([
			'declare const flow: any; declare const orders: any;'
		]);
	});

	it('leaves the checker when the editor shows another JavaScript, another language, or closes', () => {
		const javascript = checker();
		const show = scriptLibraryHolder();
		show(javascript, 'code', 'declare const flow: any;', true);
		expect(javascript.libraries.size).toBe(1);
		// the tab of the JavaScript of a step
		show(javascript, 'code', null, true);
		expect(javascript.libraries.size).toBe(0);
		show(javascript, 'code', 'declare const flow: any;', true);
		// the tab of a page, in HTML
		show(javascript, 'code', undefined);
		expect(javascript.libraries.size).toBe(0);
		show(javascript, 'code', 'declare const flow: any;', true);
		expect(javascript.libraries.size).toBe(1);
		show(javascript, 'code', undefined);
		expect(javascript.libraries.size).toBe(0);
	});

	it('is never known in another JavaScript editor that is used', () => {
		const javascript = checker();
		const show = scriptLibraryHolder();
		show(javascript, 'code', 'declare const flow: any;', true);
		// the editor of a JavaScript property opens over the Flow
		show(javascript, 'property', null, true);
		expect(javascript.libraries.size).toBe(0);
		// the Flow read again behind it, as after a refresh, does not take the checker back
		show(javascript, 'code', 'declare const flow: any;');
		expect(javascript.libraries.size).toBe(0);
		// the property editor closes: the Flow is the JavaScript shown
		show(javascript, 'property', undefined);
		expect(javascript.libraries.size).toBe(1);
		// a debugged script is shown, then the author goes back to the Flow
		show(javascript, 'debug', null, true);
		expect(javascript.libraries.size).toBe(0);
		show(javascript, 'code', 'declare const flow: any;', true);
		expect(javascript.libraries.size).toBe(1);
		// and clicks in the debugged script
		show(javascript, 'debug', null, true);
		expect(javascript.libraries.size).toBe(0);
	});
});

describe('The header of a Flow', () => {
	it('declares its inputs and its config', () => {
		const header = flowHeader(SOURCE);
		expect(Object.keys(header.inputs)).toEqual(['status', 'limit', 'customer']);
		expect(header.inputs.status).toEqual({
			type: 'string',
			default: 'open',
			description: 'The status of the orders to list.'
		});
		expect(header.config).toEqual({
			api: { url: 'https://example.org/orders', retries: 3 },
			ops: 'ops@example.org'
		});
	});

	it('is read as the literal it is: quotes, lists, comments, numbers', () => {
		const header = flowHeader(
			`// c8o\r\nconst _flow = {\r\n  "sourceVersion": 2, /* v2 */\r\n  inputs: { 'a-b': { type: \`string\`, default: "it's \\"x\\"" }, n: { default: -1.5 }, on: { default: true }, no: { default: null }, tags: { default: ["a", 2,] } },\r\n}\r\nfunction F() {}`
		);
		expect(header.inputs).toEqual({
			'a-b': { type: 'string', default: 'it\'s "x"' },
			n: { default: -1.5 },
			on: { default: true },
			no: { default: null },
			tags: { default: ['a', 2] }
		});
		expect(
			flowHeader('const _flow = { inputs: { a: { description: "two\\nlines" } } }').inputs.a
				.description
		).toBe('two\nlines');
		expect(header.config).toEqual({});
	});

	it('declares nothing while it is missing or being written', () => {
		const nothing = { inputs: {}, config: {} };
		expect(flowHeader('function F({ input }) {}')).toEqual(nothing);
		expect(flowHeader('const _flow = { sourceVersion: 3, inputs: { status: { type: ')).toEqual(
			nothing
		);
		expect(flowHeader('const _flow = { inputs: { status: someCall() } }')).toEqual(nothing);
		expect(flowHeader('const _flow = { inputs: ["a"], config: 3 }')).toEqual(nothing);
		expect(flowHeader('')).toEqual(nothing);
	});
});

describe('The inputs and the config of the header', () => {
	it('are proposed after input. with their type, their description and their default', () => {
		expect(scopeMembers(SOURCE, '  const x = input.')).toEqual([
			{
				name: 'status',
				path: 'input.status',
				type: 'string',
				documentation: 'The status of the orders to list. Default: "open".'
			},
			{ name: 'limit', path: 'input.limit', type: 'number', documentation: '' },
			{
				name: 'customer',
				path: 'input.customer',
				type: '{ id: string; vip: boolean; [key: string]: any }',
				documentation: ''
			}
		]);
		// while a name is written
		expect(scopeMembers(SOURCE, '  httpGet({ query: { s: input.sta')?.map((m) => m.name)).toEqual([
			'status',
			'limit',
			'customer'
		]);
		expect(scopeMembers(SOURCE, '  return input.customer.')?.map((m) => m.path)).toEqual([
			'input.customer.id',
			'input.customer.vip'
		]);
		// a description without its full stop, then a default alone
		const header =
			'const _flow = { inputs: { n: { description: "How many", default: 5 }, on: { default: true } } }';
		expect(scopeMembers(header, 'input.')?.map((m) => m.documentation)).toEqual([
			'How many. Default: 5.',
			'Default: true.'
		]);
	});

	it('are proposed after config. at any depth', () => {
		expect(scopeMembers(SOURCE, '  const url = config.')).toEqual([
			{ name: 'api', path: 'config.api', type: 'object', documentation: '' },
			{
				name: 'ops',
				path: 'config.ops',
				type: 'string',
				documentation: 'Declared in the header: "ops@example.org".'
			}
		]);
		expect(scopeMembers(SOURCE, '  const url = config.api.u')?.map((m) => m.name)).toEqual([
			'url',
			'retries'
		]);
		expect(scopeMembers(SOURCE, '  config.ops.')).toEqual([]);
		expect(scopeMembers(SOURCE, '  config.missing.')).toEqual([]);
	});

	it('are not proposed elsewhere', () => {
		expect(scopeMembers(SOURCE, '  const x = page.')).toBeNull();
		expect(scopeMembers(SOURCE, '  const x = input')).toBeNull();
		expect(scopeMembers(SOURCE, '  const x = other.input.')).toBeNull();
		expect(scopeMembers(SOURCE, '  const x = myinput.')).toBeNull();
		expect(scopeMembers(SOURCE, '')).toBeNull();
	});

	it('are told where they are read', () => {
		const line = '  const page = httpGet({ url: config.api.url, query: { status: input.status } })';
		expect(scopeMemberAt(SOURCE, line, line.indexOf('input.status') + 'input.st'.length)).toEqual({
			name: 'status',
			path: 'input.status',
			type: 'string',
			documentation: 'The status of the orders to list. Default: "open".',
			startColumn: line.indexOf('input.status') + 'input.'.length + 1,
			endColumn: line.indexOf('input.status') + 'input.status'.length + 1
		});
		expect(scopeMemberAt(SOURCE, line, line.indexOf('api.url') + 'api.'.length + 1)?.path).toBe(
			'config.api.url'
		);
		expect(scopeMemberAt(SOURCE, line, line.indexOf('api.url') + 1)?.path).toBe('config.api');
		// the scope itself, a name the header does not declare, another name
		expect(scopeMemberAt(SOURCE, line, line.indexOf('input.status') + 2)).toBeNull();
		expect(scopeMemberAt(SOURCE, '  return input.unknown', 18)).toBeNull();
		expect(scopeMemberAt(SOURCE, line, line.indexOf('httpGet') + 2)).toBeNull();
	});
});

describe('The hint of a parameter never read', () => {
	it('is dropped for the parameters every Flow function declares', () => {
		expect(isFlowParameterHint('6133', 'config')).toBe(true);
		expect(isFlowParameterHint(6133, 'input')).toBe(true);
		expect(isFlowParameterHint({ value: '6133', target: {} }, 'result')).toBe(true);
		expect(isFlowParameterHint('6198', '{ input, config, result }')).toBe(true);
		expect(isFlowParameterHint('6198', '{input,config}')).toBe(true);
	});

	it('is kept for another name, and for another hint', () => {
		expect(isFlowParameterHint('6133', 'total')).toBe(false);
		expect(isFlowParameterHint('6198', '{ rows, input }')).toBe(false);
		expect(isFlowParameterHint('2570', 'input')).toBe(false);
		expect(isFlowParameterHint(undefined, 'config')).toBe(false);
	});
});

describe('The declaration of the blocks of a project', () => {
	it('is read once, then again only when the engine answers other blocks', async () => {
		const call = vi
			.fn()
			.mockResolvedValueOnce({ revision: 'r1', blocks: BLOCKS })
			.mockResolvedValueOnce({ revision: 'r1' })
			.mockResolvedValueOnce({ revision: 'r2', blocks: [BLOCKS[0]] })
			.mockResolvedValueOnce({ revision: 'r9', blocks: [] });
		const declarationOf = blockDeclarations(call);

		const first = await declarationOf('Orders.ListOrders');
		expect(first).toBe(flowScriptDeclaration(BLOCKS));
		expect(call).toHaveBeenLastCalledWith('studio.source.Blocks', {
			id: 'Orders.ListOrders',
			revision: ''
		});

		// another Flow of the project: asked with the revision, answered without the blocks
		expect(await declarationOf('Orders.OtherFlow')).toBe(first);
		expect(call).toHaveBeenLastCalledWith('studio.source.Blocks', {
			id: 'Orders.OtherFlow',
			revision: 'r1'
		});

		// a block of the project changed
		expect(await declarationOf('Orders.ListOrders')).toBe(flowScriptDeclaration([BLOCKS[0]]));

		// another project has its own blocks
		expect(await declarationOf('Billing.Invoice')).toBe(flowScriptDeclaration([]));
		expect(call).toHaveBeenLastCalledWith('studio.source.Blocks', {
			id: 'Billing.Invoice',
			revision: ''
		});
	});

	it('is empty when the blocks cannot be read', async () => {
		const declarationOf = blockDeclarations(vi.fn().mockResolvedValue({ error: 'refused' }));
		expect(await declarationOf('Orders.ListOrders')).toBe('');
	});
});

describe('What Monaco gets for the FlowScript of an editor', () => {
	/** @param {string} source @returns {any} a model of Monaco, as far as it is read */
	function modelOf(source) {
		const lines = source.split('\n');
		return {
			uri: 'inmemory://model/1',
			getValue: () => source,
			getLineContent: (/** @type {number} */ line) => lines[line - 1],
			getWordUntilPosition: (/** @type {any} */ position) => {
				const before = lines[position.lineNumber - 1].slice(0, position.column - 1);
				const word = /[\w$]*$/.exec(before)?.[0] ?? '';
				return { word, startColumn: position.column - word.length, endColumn: position.column };
			},
			getValueInRange: (/** @type {any} */ range) =>
				lines[range.startLineNumber - 1].slice(range.startColumn - 1, range.endColumn - 1)
		};
	}

	/** @param {() => any} getModel @returns {any} Monaco, as far as it is used, and what it was given */
	function monacoFor(getModel) {
		/** @type {any} */
		const given = { markers: [], disposed: 0 };
		const registration = { dispose: () => void given.disposed++ };
		const Monaco = {
			languages: {
				CompletionItemKind: { Field: 3 },
				registerCompletionItemProvider: (
					/** @type {string} */ language,
					/** @type {any} */ provider
				) => {
					given.completion = { language, provider };
					return registration;
				},
				registerHoverProvider: (/** @type {string} */ language, /** @type {any} */ provider) => {
					given.hover = { language, provider };
					return registration;
				}
			},
			editor: {
				onDidChangeMarkers: (/** @type {any} */ listener) => {
					given.markersChanged = listener;
					return registration;
				},
				getModelMarkers: (/** @type {any} */ filter) =>
					given.markers.filter((/** @type {any} */ marker) => marker.owner === filter.owner),
				setModelMarkers: vi.fn(
					(/** @type {any} */ model, /** @type {string} */ owner, /** @type {any[]} */ kept) => {
						given.markers = [
							...given.markers.filter((/** @type {any} */ marker) => marker.owner !== owner),
							...kept
						];
					}
				)
			}
		};
		given.registrations = flowScriptSupport(Monaco, getModel);
		return { Monaco, given };
	}

	const model = modelOf(SOURCE);
	const lines = SOURCE.split('\n');
	const callLine = lines.findIndex((line) => line.includes('httpGet({')) + 1;

	it('proposes the inputs of the header where the author writes one', () => {
		const { given } = monacoFor(() => model);
		expect(given.completion.language).toBe('javascript');
		expect(given.completion.provider.triggerCharacters).toEqual(['.']);
		const column = lines[callLine - 1].indexOf('input.status') + 'input.st'.length + 1;
		const { suggestions } = given.completion.provider.provideCompletionItems(model, {
			lineNumber: callLine,
			column
		});
		expect(suggestions[0]).toEqual({
			label: 'status',
			kind: 3,
			insertText: 'status',
			detail: 'string',
			documentation: 'The status of the orders to list. Default: "open".',
			sortText: ' status',
			// what is written of the name is replaced
			range: {
				startLineNumber: callLine,
				endLineNumber: callLine,
				startColumn: column - 2,
				endColumn: column
			}
		});
		expect(suggestions.map((/** @type {any} */ suggestion) => suggestion.label)).toEqual([
			'status',
			'limit',
			'customer'
		]);
		// elsewhere, the JavaScript checker alone proposes
		expect(
			given.completion.provider.provideCompletionItems(model, { lineNumber: callLine, column: 3 })
		).toBeNull();
	});

	it('tells an input or a config key under the pointer', () => {
		const { given } = monacoFor(() => model);
		const column = lines[callLine - 1].indexOf('api.url') + 'api.u'.length + 1;
		expect(given.hover.provider.provideHover(model, { lineNumber: callLine, column })).toEqual({
			range: {
				startLineNumber: callLine,
				endLineNumber: callLine,
				startColumn: column - 1,
				endColumn: column + 2
			},
			contents: [
				{ value: '```typescript\nconfig.api.url: string\n```' },
				{ value: 'Declared in the header: "https://example.org/orders".' }
			]
		});
		expect(
			given.hover.provider.provideHover(model, { lineNumber: callLine, column: 4 })
		).toBeNull();
	});

	const signature = lines.findIndex((line) => line.startsWith('function ListOrders')) + 1;
	/** @param {string} name @returns {any} where the signature of the function writes a name */
	const at = (name) => ({
		startLineNumber: signature,
		endLineNumber: signature,
		startColumn: lines[signature - 1].indexOf(name) + 1,
		endColumn: lines[signature - 1].indexOf(name) + name.length + 1
	});
	/** once what was queued while Monaco told a change of markers is done */
	const told = () => new Promise((resolve) => setTimeout(resolve));

	it('drops the hints about the parameters of the Flow function, and keeps the others', async () => {
		const { Monaco, given } = monacoFor(() => model);
		const unused = { owner: 'javascript', code: '6133', ...at('result') };
		const other = { owner: 'javascript', code: '6133', ...at('ListOrders') };
		const warning = { owner: 'studio', code: 'FLOWSCRIPT_HARDCODED_SERVICE_URL', ...at('result') };
		given.markers = [unused, other, warning];
		given.markersChanged(['inmemory://model/1']);
		await told();
		expect(given.markers).toEqual([warning, other]);
		// nothing left to drop: the markers are not set again, which would call back for ever
		given.markersChanged(['inmemory://model/1']);
		await told();
		expect(Monaco.editor.setModelMarkers).toHaveBeenCalledTimes(1);
		// the markers of another model are not read
		given.markers = [unused];
		given.markersChanged(['file:///Other/step.js']);
		await told();
		expect(given.markers).toEqual([unused]);
	});

	it('leaves no dropped hint drawn: what draws the markers of Monaco is told they are dropped', async () => {
		// the markers of Monaco itself, which tells their changes together, later, to what draws them
		const markers = new MarkerService();
		const script = { ...model, uri: URI.parse('inmemory://model/1') };
		/** @type {string[][]} what is drawn at each change: the markers of the model, by the text they mark */
		const drawn = [];
		const draw = () =>
			drawn.push(
				markers.read({ resource: script.uri }).map((marker) => script.getValueInRange(marker))
			);
		// the editor draws the markers, before the support of the script is registered or after it
		markers.onMarkerChanged(draw);
		flowScriptSupport(
			{
				languages: { registerCompletionItemProvider: vi.fn(), registerHoverProvider: vi.fn() },
				editor: {
					onDidChangeMarkers: markers.onMarkerChanged,
					getModelMarkers: (/** @type {any} */ filter) => markers.read(filter),
					setModelMarkers: (
						/** @type {any} */ changed,
						/** @type {string} */ owner,
						/** @type {any[]} */ kept
					) => markers.changeOne(owner, changed.uri, kept)
				}
			},
			() => script
		);
		markers.onMarkerChanged(draw);

		// the JavaScript checker: `config` and `result` are never read, nor a local
		const hint = (/** @type {string} */ name) => ({
			code: '6133',
			message: 'Never read.',
			...at(name)
		});
		markers.changeOne('javascript', script.uri, [
			hint('config'),
			hint('result'),
			hint('ListOrders')
		]);
		await told();
		expect(drawn.at(-1)).toEqual(['ListOrders']);
		expect(drawn.at(-2)).toEqual(['ListOrders']);

		// and the parameters alone, as in a script that reads only its input
		markers.changeOne('javascript', script.uri, [hint('config'), hint('result')]);
		await told();
		expect(drawn.at(-1)).toEqual([]);
		expect(drawn.at(-2)).toEqual([]);
		expect(markers.read({ resource: script.uri })).toEqual([]);
		markers.dispose();
	});

	it('leaves the other JavaScript editors alone, and this one when it shows another JavaScript', async () => {
		const { Monaco, given } = monacoFor(() => null);
		const position = { lineNumber: callLine, column: lines[callLine - 1].indexOf('input.') + 7 };
		expect(given.completion.provider.provideCompletionItems(model, position)).toBeNull();
		expect(given.hover.provider.provideHover(model, position)).toBeNull();
		given.markers = [{ owner: 'javascript', code: '6133', ...at('result') }];
		given.markersChanged(['inmemory://model/1']);
		await told();
		expect(Monaco.editor.setModelMarkers).not.toHaveBeenCalled();
		// the model of another editor, while this one shows a FlowScript
		const mine = monacoFor(() => modelOf(SOURCE));
		expect(mine.given.completion.provider.provideCompletionItems(model, position)).toBeNull();
		expect(mine.given.hover.provider.provideHover(model, position)).toBeNull();
	});

	it('is disposed with the editor', () => {
		const { given } = monacoFor(() => model);
		expect(given.registrations).toHaveLength(3);
		for (const registration of given.registrations) registration.dispose();
		expect(given.disposed).toBe(3);
	});
});

describe('The tab of a FlowScript in the code editor', () => {
	const panel = readFileSync(new URL('../StudioEditorPanel.svelte', import.meta.url), 'utf8');

	// Execute the functions of the panel itself: the checks cover its wiring, not a copy of it.
	/** @param {string} name @param {Record<string, any>} env */
	function panelFunction(name, env) {
		const start = panel.search(new RegExp(`(async )?function ${name}\\(`));
		const end = panel.indexOf('\n\t}', start) + '\n\t}'.length;
		expect(start).toBeGreaterThan(-1);
		return Function('env', `with (env) { return (${panel.slice(start, end)}); }`)(env);
	}

	it('is known from the answer of the source service, and only from it', () => {
		const showStoredSource = panelFunction('showStoredSource', {});
		/** @type {Record<string, any>} */
		const tab = {};
		showStoredSource(
			tab,
			{ content: 'function F() {}', language: 'javascript', flowScript: true },
			1
		);
		expect(tab.flowScript).toBe(true);
		// the JavaScript of a block, or a page in HTML
		showStoredSource(tab, { content: 'function f() {}', language: 'javascript' }, 2);
		expect(tab.flowScript).toBe(false);
		expect(panel).toContain('flowScript: response?.flowScript === true,');
	});

	it('gets the declaration of the blocks of its project, which the editor is given', async () => {
		/** @type {Record<string, any>} */
		const env = {
			blockDeclaration: vi.fn().mockResolvedValue('declare const flow: any;'),
			blockDeclarationOf: {}
		};
		await panelFunction('readBlockDeclaration', env)('Orders.ListOrders');
		expect(env.blockDeclaration).toHaveBeenCalledWith('Orders.ListOrders');
		expect(env.blockDeclarationOf).toEqual({ Orders: 'declare const flow: any;' });
		expect(panel).toMatch(
			/flowScript=\{activeTab\.flowScript\s*\? \{ declaration: blockDeclarationOf\[activeTab\.id\.split\(\/\[\.:\/\]\/\)\[0\]\] \?\? '' \}\s*: null\}/
		);
	});
});
