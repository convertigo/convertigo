import { readFileSync } from 'node:fs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { areEquivalentDboObjectIds } from './dnd.js';
import { COMPONENT_CODE, isEditorTargetOf, lineOfPath } from './editorTarget.js';
import { asEditorValue } from './propertyEditors.js';

vi.mock('#lib/utils/service.js', () => ({ acceptDbo: vi.fn(), addDbo: vi.fn(), moveDbo: vi.fn() }));

const script = 'Project.sq:Replay';
const sequence = 'Project.sq:NewSequence';
const file = 'Project//_flow/flows/Replay.flow.js';

describe('What the code editor is asked to show', () => {
	it('is asked for the selected object: a property, its source, a line of it', () => {
		expect(isEditorTargetOf({ id: script, propertyName: 'comment' }, script)).toBe(true);
		expect(isEditorTargetOf({ id: script, sourceDocument: true }, script)).toBe(true);
		expect(isEditorTargetOf({ id: file, sourceDocument: true, line: 12 }, file)).toBe(true);
	});

	it('is asked for the selected NGX component by a code document of it', () => {
		const component = 'Project.mb:App.pg:Home';
		for (const document of ['class', 'action', 'html', 'style']) {
			expect(isEditorTargetOf({ id: `${component}#${document}` }, component)).toBe(true);
		}
		expect(isEditorTargetOf({ id: `${component}#other` }, component)).toBe(false);
	});

	it('is not asked for another object, nor without a selection', () => {
		expect(isEditorTargetOf({ id: script, sourceDocument: true }, sequence)).toBe(false);
		expect(isEditorTargetOf({ id: script, sourceDocument: true }, `${script}.flow`)).toBe(false);
		expect(isEditorTargetOf({ id: script }, '')).toBe(false);
		expect(isEditorTargetOf({}, '')).toBe(false);
		expect(isEditorTargetOf(null, script)).toBe(false);
	});
});

const page = readFileSync(
	new URL('../../routes/studio/[[qname]]/+page.svelte', import.meta.url),
	'utf8'
);
const panel = readFileSync(new URL('./StudioEditorPanel.svelte', import.meta.url), 'utf8');

/**
 * @param {string} source
 * @param {string} from
 * @param {string} to
 * @returns {string} the code of a component from a text to another one
 */
function between(source, from, to) {
	const start = source.indexOf(from);
	const end = source.indexOf(to, start);
	expect(start).toBeGreaterThan(-1);
	expect(end).toBeGreaterThan(start);
	return source.slice(start, end);
}

// Execute the effects of the page and of the code editor themselves, in their order: the replay must
// cover their wiring, not a copy of it.
/** what the selection asks the code editor, from the files of a project down to the source of an object */
const selectionEffects = between(page, '\tfunction isProjectFileId(', '\t// Go to target:');
const sourceComment = '// the source of the selected object, or the TypeScript class';
/** the code editor opening the source it is asked */
const sourceEffect = between(
	panel.slice(panel.lastIndexOf('\t$effect(() => {', panel.indexOf(sourceComment))),
	'\t$effect(() => {',
	'\n\n'
);

function studio() {
	/** @type {(() => void)[]} */
	const effects = [];
	let clock = 0;
	/** @type {Record<string, any>} */
	const env = {
		$effect: (/** @type {() => void} */ effect) => effects.push(effect),
		untrack: (/** @type {() => void} */ run) => run(),
		// each request of the page has its own serial
		Date: { now: () => ++clock },
		selectedId: '',
		selectedTrail: [],
		profile: 'backend',
		editorTarget: null,
		projectFileFolders: new Set(),
		setWorkPanel: vi.fn(),
		setFrontendResult: vi.fn(),
		areEquivalentDboObjectIds,
		isEditorTargetOf,
		active: true,
		COMPONENT_CODE,
		lastSourceRequest: '',
		openSourceDocument: vi.fn()
	};
	Function('env', `with (env) { ${selectionEffects}\n${sourceEffect} }`)(env);
	/**
	 * Selects an object as the tree does, with its node, or as an action that asks for its code at once.
	 * @param {string} id
	 * @param {Record<string, any>} [node] what the tree knows of the object
	 * @param {Record<string, any>} [target] what the action asks the code editor
	 */
	env.select = (id, node = {}, target) => {
		env.selectedId = id;
		env.selectedTrail = [{ id, ...node }];
		if (target) {
			env.editorTarget = { id, ...target };
		}
		env.run();
	};
	/**
	 * Selects an object the tree does not show, or not yet: an object of a project it hides or of a branch
	 * it did not read, reached by a reference, a search or its definition. The tree keeps the trail it has.
	 * @param {string} id
	 * @param {any[]} [trail]
	 */
	env.selectUnshown = (id, trail = env.selectedTrail) => {
		env.selectedId = id;
		env.selectedTrail = trail;
		env.run();
	};
	env.run = () => effects.forEach((effect) => effect());
	return env;
}

describe('The code editor of the Studio', () => {
	/** @type {Record<string, any>} */
	let env;
	beforeEach(() => {
		env = studio();
	});

	it('shows the source of an object again when its selection comes back', () => {
		env.select(script, { source: true });
		expect(env.openSourceDocument.mock.calls).toEqual([[script, 0]]);

		// a sequence, or an input of the script: the editor shows one of its properties
		env.select(sequence);
		expect(env.openSourceDocument).toHaveBeenCalledOnce();

		env.select(script, { source: true });
		expect(env.editorTarget).toMatchObject({ id: script, sourceDocument: true });
		expect(env.openSourceDocument.mock.calls).toEqual([
			[script, 0],
			[script, 0]
		]);
	});

	it('shows the source again after an object the tree does not show', () => {
		env.select(script, { source: true });
		env.selectUnshown('lib_Hidden.sq:Called', []);
		expect(env.editorTarget).toBeNull();

		env.select(script, { source: true });
		expect(env.editorTarget).toMatchObject({ id: script, sourceDocument: true });
		expect(env.openSourceDocument.mock.calls).toEqual([
			[script, 0],
			[script, 0]
		]);
	});

	it('shows the source again when it is selected before the tree shows the other object', () => {
		env.select(script, { source: true });
		// the tree still shows the trail of the script
		env.selectUnshown(sequence);
		expect(env.editorTarget).toBeNull();

		env.select(script, { source: true });
		expect(env.openSourceDocument).toHaveBeenCalledTimes(2);
	});

	it('shows a file of a project again when its selection comes back', () => {
		env.select(file);
		env.select(sequence);
		env.select(file);
		expect(env.openSourceDocument.mock.calls).toEqual([
			[file, 0],
			[file, 0]
		]);
		expect(env.setWorkPanel).toHaveBeenCalledTimes(2);
	});

	it('opens a source once for a selection, whatever refreshes the views', () => {
		env.select(script, { source: true });
		env.select(script, { source: true, comment: 'read again' });
		env.active = false;
		env.run();
		env.active = true;
		env.run();
		expect(env.openSourceDocument).toHaveBeenCalledOnce();
	});

	it('keeps the line asked with the selection of a file, as a line a search found', () => {
		env.select(file, {}, { sourceDocument: true, serial: 99, line: 12 });
		expect(env.editorTarget).toMatchObject({ serial: 99, line: 12 });
		expect(env.openSourceDocument.mock.calls).toEqual([[file, 12]]);

		// asked once: the file selected again later opens where its tab is
		env.select(sequence);
		env.select(file);
		expect(env.openSourceDocument).toHaveBeenLastCalledWith(file, 0);
	});

	it('keeps the source asked with the selection of its object, as its definition revealed', () => {
		env.select(script, { source: true }, { sourceDocument: true, serial: 99 });
		expect(env.editorTarget.serial).toBe(99);
		expect(env.openSourceDocument.mock.calls).toEqual([[script, 0]]);
	});

	it('lets a property edited as code replace the source until another object is selected', () => {
		env.select(script, { source: true });
		// Properties: "edit as code", on the same object
		env.select(script, { source: true }, { propertyName: 'comment', serial: 99 });
		expect(env.editorTarget).toMatchObject({ propertyName: 'comment', serial: 99 });
		expect(env.openSourceDocument).toHaveBeenCalledOnce();

		env.select(sequence);
		env.select(script, { source: true });
		expect(env.editorTarget).toMatchObject({ id: script, sourceDocument: true });
		expect(env.openSourceDocument).toHaveBeenCalledTimes(2);
	});

	it('opens the class of an NGX component asked with its selection', () => {
		const component = 'Project.mb:App.pg:Home';
		env.select(component);
		env.editorTarget = { id: `${component}#class`, sourceDocument: true, serial: 99 };
		env.run();
		expect(env.openSourceDocument.mock.calls).toEqual([[`${component}#class`, 0]]);
	});
});

// Execute the functions of the panel itself, as the checks of a source changed elsewhere do.
function panelFunction(name, env) {
	const start = panel.search(new RegExp(`(async )?function ${name}\\(`));
	const end = panel.indexOf('\n\t}', start) + '\n\t}'.length;
	expect(start).toBeGreaterThan(-1);
	return Function('env', `with (env) { return (${panel.slice(start, end)}); }`)(env);
}

describe('A tab whose text goes on being typed while it is applied', () => {
	it.each(['saveSourceDocument', 'saveEditor'])('stays not applied: %s', async (name) => {
		const tab = {
			id: script,
			propertyName: 'comment',
			content: 'sent',
			originalValue: 'read',
			stored: 'read'
		};
		const typeMore = async () => {
			tab.content = 'sent and typed';
			return { done: true };
		};
		const env = {
			activeTab: tab,
			activeTabDirty: true,
			saving: false,
			error: '',
			refreshSerial: 0,
			properties: {},
			COMPONENT_CODE: /~never$/,
			onMutationBusyChange: vi.fn(),
			call: vi.fn(typeMore),
			save: vi.fn(typeMore),
			loadProperties: vi.fn().mockResolvedValue(true),
			findEditorProperty: () => ({}),
			readStoredProperty: vi.fn().mockResolvedValue(undefined),
			asEditorValue,
			getPropertyLanguage: () => 'text'
		};
		await panelFunction(name, env)(tab);
		expect(tab).toMatchObject({ content: 'sent and typed', originalValue: 'sent' });
	});

	it('is not applied over a property changed elsewhere, unless it is applied again', async () => {
		const tab = {
			id: script,
			propertyName: 'comment',
			displayName: 'Comment',
			content: 'typed here',
			originalValue: 'read',
			stored: 'read'
		};
		const env = {
			activeTab: tab,
			activeTabDirty: true,
			saving: false,
			error: '',
			loadedId: script,
			properties: {},
			onMutationBusyChange: vi.fn(),
			save: vi.fn().mockResolvedValue(true),
			loadProperties: vi.fn().mockResolvedValue(true),
			findEditorProperty: () => ({ value: 'read' }),
			readStoredProperty: vi.fn().mockResolvedValue({ value: 'typed elsewhere' }),
			asEditorValue,
			getPropertyLanguage: () => 'text'
		};
		await panelFunction('saveEditor', env)();
		expect(env.save).not.toHaveBeenCalled();
		expect(env.loadedId).toBe('');
		expect(env.error).toContain('changed elsewhere');
		expect(tab).toMatchObject({ content: 'typed here', originalValue: 'typed elsewhere' });
		await panelFunction('saveEditor', env)();
		expect(env.save).toHaveBeenCalledOnce();
	});
});

it('reads the properties of the selected object again when its code is asked again', () => {
	const at = panel.indexOf('const serial = editorTarget?.serial;');
	const effect = between(
		panel.slice(panel.lastIndexOf('\t$effect(() => {', at)),
		'\t$effect(() => {',
		'\n\n'
	);
	const env = {
		$effect: (/** @type {() => void} */ run) => run(),
		untrack: (/** @type {() => void} */ run) => run(),
		active: true,
		selectedId: script,
		editorTarget: { id: script, propertyName: 'comment', serial: 1 },
		isSourceTarget: () => false,
		loadedId: '',
		loadedSerial: undefined,
		loadProperties: vi.fn()
	};
	const run = () => Function('env', `with (env) { ${effect} }`)(env);
	run();
	env.loadedId = script;
	run();
	expect(env.loadedId).toBe(script);
	// the property was changed in the properties, then its code is asked
	env.editorTarget = { ...env.editorTarget, serial: 2 };
	run();
	expect(env.loadedId).toBe('');
});

describe('A source tab with changes not applied', () => {
	const tabs = () => [
		{
			key: `${script}:source`,
			id: script,
			sourceDocument: true,
			content: 'typed',
			originalValue: 'read',
			focused: false
		},
		{ key: `${sequence}:comment`, id: sequence, content: '', originalValue: '', focused: false }
	];

	it('stays open when the editor shows another object', () => {
		const env = { editorTabs: tabs(), codeTabs: { activeKey: `${script}:source` } };
		panelFunction('closeUnfocusedEditorTabs', env)('Project.sq:Other:comment');
		expect(env.editorTabs.map((tab) => tab.key)).toEqual([`${script}:source`]);
	});

	it('is shown as it is when its source is asked again, without reading it', async () => {
		const env = {
			editorTabs: tabs(),
			codeTabs: { activeKey: `${sequence}:comment` },
			error: 'An older message',
			call: vi.fn(),
			showAskedTab: (/** @type {string} */ key) => (env.codeTabs.activeKey = key)
		};
		await panelFunction('loadSourceDocument', env)(script);
		expect(env.call).not.toHaveBeenCalled();
		expect(env).toMatchObject({ codeTabs: { activeKey: `${script}:source` }, error: '' });
		expect(env.editorTabs[0]).toMatchObject({ content: 'typed', originalValue: 'read' });
		expect(env.editorTabs[0].revealLine).toBeUndefined();
	});
});

describe('A source tab without changes, asked again', () => {
	/**
	 * @param {(tab: any) => void} [typing] what the user does in the tab while its source is read
	 * @returns {Promise<any>} the tab, once the source the engine holds is read
	 */
	async function askedAgain(typing = () => {}) {
		/** @type {(value: any) => void} */
		let answer = () => {};
		/** @type {Record<string, any>} */
		const env = {
			editorTabs: [],
			codeTabs: { activeKey: '' },
			error: '',
			loading: false,
			sourceToken: 0,
			refreshSerial: 3,
			selectedId: script,
			call: vi.fn(() => new Promise((resolve) => (answer = resolve))),
			selectObject: vi.fn(),
			showAskedTab: (/** @type {string} */ key) => (env.codeTabs.activeKey = key)
		};
		for (const name of [
			'normalizePropertyName',
			'createTabKey',
			'closeUnfocusedEditorTabs',
			'showStoredSource'
		]) {
			env[name] = panelFunction(name, env);
		}
		const tab = {
			key: env.createTabKey(script, 'source:_flow/flows/Replay.flow.js'),
			id: script,
			sourceDocument: true,
			content: 'read',
			originalValue: 'read',
			revision: 'a',
			focused: true
		};
		env.editorTabs.push(tab);
		env.codeTabs.activeKey = tab.key;
		const reading = panelFunction('loadSourceDocument', env)(script);
		typing(tab);
		answer({
			content: 'stored',
			revision: 'b',
			fileName: 'Replay.flow.js',
			relativePath: '_flow/flows/Replay.flow.js',
			language: 'javascript',
			readOnly: false
		});
		await reading;
		expect(env).toMatchObject({
			editorTabs: [tab],
			codeTabs: { activeKey: tab.key },
			loading: false
		});
		return tab;
	}

	it('shows the source the engine holds', async () => {
		expect(await askedAgain()).toMatchObject({
			content: 'stored',
			originalValue: 'stored',
			revision: 'b',
			sourceSerial: 3
		});
	});

	it('keeps what is typed while its source is read, on the source it was read at', async () => {
		const tab = await askedAgain((shown) => (shown.content = 'read and typed'));
		// its revision too: an Apply over a source stored since is still refused
		expect(tab).toMatchObject({ content: 'read and typed', originalValue: 'read', revision: 'a' });
	});
});

describe('A source read slowly', () => {
	const other = `${sequence}Other`;
	it.each([
		['selects its object', true, undefined, script, 1, 1],
		['leaves the object selected since, and its view', true, undefined, other, 0, 0],
		['leaves the view of the object selected since an entity', false, undefined, other, 0, 0],
		['shows for the debugger whatever is selected', false, '', other, 1, 0]
	])('%s', async (_, select, shownFor, selectedSince, tabs, times) => {
		const { env, open, answer } = slowSource();
		const reading = open(script, 0, select, '', shownFor);
		env.selectedId = selectedSince;
		answer();
		await reading;
		expect(env.editorTabs).toHaveLength(tabs);
		expect(env.selectObject).toHaveBeenCalledTimes(times);
	});

	it.each([
		['another object of the file', undefined],
		['the debugger', '']
	])('shows for %s which asks it before the answer', async (_, shownFor) => {
		const { env, open, answer } = slowSource();
		const reading = open(script, 0, true);
		env.selectedId = other;
		const joined = open(script, 0, false, '', shownFor);
		answer();
		await Promise.all([reading, joined]);
		expect(env.editorTabs).toHaveLength(1);
	});

	it('shows the line of the object selected last', async () => {
		const { env, open, answer } = slowSource();
		const first = open(script, 4, false);
		const last = open(script, 9, false);
		answer();
		await Promise.all([first, last]);
		expect(env.editorTabs[0].revealLine).toBe(9);
	});

	/** The panel with a source whose answer waits. */
	function slowSource() {
		/** @type {(value: any) => void} */
		let resolveCall = () => {};
		/** @type {Record<string, any>} */
		const env = {
			editorTabs: [],
			codeTabs: { activeKey: '' },
			sourceToken: 0,
			refreshSerial: 0,
			sourceLoads: {},
			selectedId: script,
			call: () => new Promise((resolve) => (resolveCall = resolve)),
			selectObject: vi.fn(),
			showAskedTab: (/** @type {string} */ key) => (env.codeTabs.activeKey = key)
		};
		for (const name of [
			'normalizePropertyName',
			'createTabKey',
			'closeUnfocusedEditorTabs',
			'loadSourceDocument'
		]) {
			env[name] = panelFunction(name, env);
		}
		return {
			env,
			open: panelFunction('openSourceDocument', env),
			answer: () => resolveCall({ content: 'read', relativePath: '_flow/flows/Replay.flow.js' })
		};
	}
});

describe('The line of an entry of a model', () => {
	const json = JSON.stringify(
		{
			version: 2,
			entities: {
				Book: { display: { title: 'title' }, fields: { title: {}, year: {} } },
				Loan: { fields: { title: {} } }
			}
		},
		null,
		2
	);
	const yaml = [
		'entities:',
		'  Book:',
		'    display: {title: title}',
		'    fields:',
		'      title: string',
		'  Loan:',
		'    fields:',
		'      title: string'
	].join('\n');

	it('follows the names one level after the other, in JSON as in YAML', () => {
		const line = (/** @type {string} */ path) =>
			json.split('\n')[lineOfPath(json, path) - 1]?.trim();
		expect(line('entities.Book.fields.year')).toBe('"year": {}');
		expect(line('entities.Loan')).toBe('"Loan": {');
		expect(lineOfPath(yaml, 'entities.Book.fields.title')).toBe(5);
		expect(lineOfPath(yaml, 'entities.Loan.fields.title')).toBe(8);
	});

	it('stops at the last entry the file has', () => {
		expect(lineOfPath(yaml, 'entities.Book.display.title')).toBe(3);
		expect(lineOfPath(yaml, 'missing')).toBe(0);
	});
});
