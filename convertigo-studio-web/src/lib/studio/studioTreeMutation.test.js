import { readFileSync } from 'node:fs';
import { createProjectTree } from '#lib/common/ProjectsTree.svelte.js';
import { call } from '#lib/utils/service.js';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { areEquivalentDboObjectIds, equivalentDboObjectIds, mutationDboContextIds } from './dnd';
import { COMPONENT_CODE } from './editorTarget.js';
import {
	applyProjectedTreeMutation,
	changedBranchIds,
	loadedBranchIds,
	remapExpandedTreeIds
} from './studioTreeMutation';

vi.mock('#lib/utils/service.js', () => ({
	call: vi.fn(),
	acceptDbo: vi.fn(),
	addDbo: vi.fn(),
	moveDbo: vi.fn()
}));

describe('rename expansion', () => {
	it.each(['Project.meteo.Flow', 'Project.FlowEngine.Frontends.page'])(
		'retains open descendants under %s',
		(root) => {
			const expanded = new Set([root, `${root}.eq`, `${root}.eq.nested`, `${root}.eqOther`]);
			remapExpandedTreeIds(
				expanded,
				{ done: true, previousId: `${root}.eq`, id: `${root}.equi` },
				equivalentDboObjectIds
			);
			expect(expanded.has(root)).toBe(true);
			expect(expanded.has(`${root}.eqOther`)).toBe(true);
			expect(expanded.has(`${root}.eq`)).toBe(false);
			expect(expanded.has(`${root}.equi`)).toBe(true);
			expect(expanded.has(`${root}.equi.nested`)).toBe(true);
		}
	);
	it('ignores failed renames and ordinary mutations', () => {
		const expanded = new Set(['Project.eq']);
		remapExpandedTreeIds(
			expanded,
			{ done: false, previousId: 'Project.eq', id: 'Project.equi' },
			equivalentDboObjectIds
		);
		remapExpandedTreeIds(
			expanded,
			{ done: true, target: 'Project.eq', id: 'Project.copy' },
			equivalentDboObjectIds
		);
		expect([...expanded]).toEqual(['Project.eq']);
	});
});

const idsEqual = (left, right) => left === right;

describe('Studio projected tree mutations', () => {
	it('inserts a confirmed palette block before the requested sibling', () => {
		const card = {
			id: 'Project.frontends.home.card',
			children: [
				{ id: 'Project.frontends.home.card.badge', label: 'Badge' },
				{ id: 'Project.frontends.home.card.title', label: 'Title' }
			]
		};
		const updated = applyProjectedTreeMutation(
			[card],
			{
				done: true,
				selectedId: 'Project.frontends.home.card.spinner',
				selectionId: 'spinner',
				selectionSourcePath: '/workspace/project/+page.flow.svelte',
				parentId: card.id,
				target: 'Project.frontends.home.card.title',
				position: 'before',
				payload: {
					type: 'paletteData',
					data: { name: 'Spinner', insert: { label: 'Loading' }, iconFile16: 'spinner.svg' }
				}
			},
			idsEqual
		);

		expect(updated).toBe(true);
		expect(card.children.map((node) => node.id)).toEqual([
			'Project.frontends.home.card.badge',
			'Project.frontends.home.card.spinner',
			'Project.frontends.home.card.title'
		]);
		expect(card.children[1]).toMatchObject({ label: 'Loading', icon: 'spinner.svg' });
	});

	it('reorders an existing projected node after its sibling', () => {
		const spinner = { id: 'Project.frontends.home.card.spinner', label: 'Loading' };
		const card = {
			id: 'Project.frontends.home.card',
			children: [spinner, { id: 'Project.frontends.home.card.title', label: 'Title' }]
		};
		const updated = applyProjectedTreeMutation(
			[card],
			{
				done: true,
				selectedId: spinner.id,
				selectionSourcePath: '/workspace/project/+page.flow.svelte',
				parentId: card.id,
				target: 'Project.frontends.home.card.title',
				position: 'after',
				payload: { type: 'treeData', data: { id: spinner.id } }
			},
			idsEqual
		);

		expect(updated).toBe(true);
		expect(card.children.map((node) => node.label)).toEqual(['Title', 'Loading']);
		expect(card.children[1]).toBe(spinner);
	});

	it('leaves non-projected and unloaded parents untouched', () => {
		const roots = [{ id: 'Project.frontends.home', children: true }];
		expect(
			applyProjectedTreeMutation(
				roots,
				{
					done: true,
					parentId: 'Project.frontends.home.card',
					payload: { type: 'paletteData', data: { name: 'Text' } }
				},
				idsEqual
			)
		).toBe(false);
	});

	it('accepts the loaded target parent as the mutation root', () => {
		const card = {
			id: 'Project.frontends.home.card',
			children: [{ id: 'Project.frontends.home.card.title', label: 'Title' }]
		};
		expect(
			applyProjectedTreeMutation(
				[card],
				{
					done: true,
					selectedId: 'Project.frontends.home.card.text',
					selectionSourcePath: '/workspace/project/+page.flow.svelte',
					parentId: card.id,
					target: card.children[0].id,
					position: 'before',
					payload: {
						type: 'paletteData',
						data: { name: 'Text', insert: { label: 'New text' } }
					}
				},
				idsEqual
			)
		).toBe(true);
		expect(card.children.map((node) => node.label)).toEqual(['New text', 'Title']);
	});

	it('projects a frontend palette placeholder before the server responds', () => {
		const card = {
			id: 'Project.frontends.home.card',
			children: [{ id: 'Project.frontends.home.card.title', label: 'Title' }]
		};
		expect(
			applyProjectedTreeMutation(
				[card],
				{
					done: true,
					optimistic: true,
					selectedId: `${card.id}.__pending_spinner`,
					parentId: card.id,
					target: card.children[0].id,
					position: 'before',
					payload: {
						type: 'paletteData',
						data: { type: 'FrontendBlock', name: 'Spinner', insert: { label: 'Loading' } }
					}
				},
				idsEqual
			)
		).toBe(true);
		expect(card.children[0]).toMatchObject({ label: 'Loading', pending: true });
	});

	it('keeps an optimistic frontend container droppable and reuses its palette icon', () => {
		const card = { id: 'Project.frontends.home.card', children: [] };
		expect(
			applyProjectedTreeMutation(
				[card],
				{
					done: true,
					optimistic: true,
					selectedId: `${card.id}.__pending_columnLayout`,
					parentId: card.id,
					position: 'inside',
					payload: {
						type: 'paletteData',
						data: {
							type: 'FrontendBlock',
							name: 'Column layout',
							iconify: 'mdi:view-agenda-outline',
							canContainChildren: true,
							insert: { id: 'columnLayout' }
						}
					}
				},
				idsEqual
			)
		).toBe(true);
		expect(card.children[0]).toMatchObject({
			iconify: 'mdi:view-agenda-outline',
			children: true,
			pending: true
		});
	});

	it('recognizes an Iconify palette icon before the authoritative tree reload', () => {
		const card = { id: 'Project.frontends.home.card', children: [] };
		expect(
			applyProjectedTreeMutation(
				[card],
				{
					done: true,
					optimistic: true,
					selectedId: `${card.id}.__pending_spinner`,
					parentId: card.id,
					position: 'inside',
					payload: {
						type: 'paletteData',
						data: { name: 'Spinner', icon: 'mdi:loading' }
					}
				},
				idsEqual
			)
		).toBe(true);
		expect(card.children[0]).toMatchObject({
			iconify: 'mdi:loading',
			icon: 'folder',
			pending: true
		});
	});

	it('atomically replaces an optimistic placeholder with the confirmed node', () => {
		const pendingId = 'Project.frontends.home.card.__pending_spinner';
		const card = {
			id: 'Project.frontends.home.card',
			children: [
				{ id: pendingId, label: 'Loading', pending: true },
				{ id: 'Project.frontends.home.card.title', label: 'Title' }
			]
		};
		expect(
			applyProjectedTreeMutation(
				[card],
				{
					done: true,
					pendingId,
					selectedId: 'Project.frontends.home.card.spinner',
					selectionSourcePath: '/workspace/project/+page.flow.svelte',
					parentId: card.id,
					target: card.children[1].id,
					position: 'before',
					payload: {
						type: 'paletteData',
						data: { type: 'FrontendBlock', name: 'Spinner', insert: { label: 'Loading' } }
					}
				},
				idsEqual
			)
		).toBe(true);
		expect(card.children.map((child) => child.id)).toEqual([
			'Project.frontends.home.card.spinner',
			'Project.frontends.home.card.title'
		]);
		expect(card.children[0].pending).toBe(false);
	});
});

const script = 'Project.sq:Replay';
const flow = `${script}.flow`;
const applied = { done: true, id: script, payload: { type: 'sourceData', data: { id: script } } };

describe('The branches of the tree to read again once a source is applied', () => {
	const tree = () => [
		{
			id: 'Project',
			children: [
				{
					id: 'Project:sq',
					children: [
						{
							id: script,
							children: [
								{ id: `${script}.vr:input`, children: false },
								{
									id: flow,
									children: [
										{ id: `${flow}.first`, children: false },
										{ id: `${flow}.loop`, children: [{ id: `${flow}.loop.inside`, children: 0 }] },
										{ id: `${flow}.branch`, children: true }
									]
								}
							]
						},
						{ id: 'Project.sq:Other', children: [{ id: 'Project.sq:Other.flow', children: [] }] }
					]
				}
			]
		}
	];

	it('are the object and each branch read below it, the object first', () => {
		expect(changedBranchIds(tree(), applied, idsEqual)).toEqual([script, flow, `${flow}.loop`]);
	});

	it('are none while the object was not opened, as its branches are read when it opens', () => {
		/** @type {any[]} */
		const roots = tree();
		roots[0].children[0].children[0].children = true;
		expect(changedBranchIds(roots, applied, idsEqual)).toEqual([]);
		expect(changedBranchIds([], applied, idsEqual)).toEqual([]);
	});

	it('are none for another change, as a property of the object', () => {
		const property = { ...applied, payload: { type: 'propertyData', data: { id: script } } };
		expect(changedBranchIds(tree(), property, idsEqual)).toEqual([]);
		expect(changedBranchIds(tree(), null, idsEqual)).toEqual([]);
	});

	it('are the same ones for a property of an object of a page: a loop names what its content reads', () => {
		const loop = 'Project.FlowEngine.frontends.builder.authoring_page.authoring_loop';
		const property = {
			done: true,
			id: loop,
			payload: { type: 'propertyData', data: { id: loop } }
		};
		const roots = [
			{
				id: 'Project',
				children: [{ id: loop, children: [{ id: `${loop}.authoring_card`, children: [] }] }]
			}
		];
		expect(changedBranchIds(roots, property, idsEqual)).toEqual([loop, `${loop}.authoring_card`]);
	});

	it('are read once for an object shown several times, as under the tags that group it', () => {
		const [project] = tree();
		const occurrence = { id: script, children: [{ id: flow, children: true }] };
		const roots = [
			{ id: 'tag:one', tagGroup: true, children: [project] },
			{ id: 'tag:two', tagGroup: true, children: [occurrence] }
		];
		expect(changedBranchIds(roots, applied, idsEqual)).toEqual([script, flow, `${flow}.loop`]);
	});
});

const sources = {
	page: readFileSync(
		new URL('../../routes/studio/[[qname]]/+page.svelte', import.meta.url),
		'utf8'
	),
	editor: readFileSync(new URL('./StudioEditorPanel.svelte', import.meta.url), 'utf8'),
	tree: readFileSync(new URL('./StudioTreePanel.svelte', import.meta.url), 'utf8')
};

// Execute the functions of the page, of the code editor and of the tree themselves: the replay must cover
// their wiring, from the Apply of the editor to the branches the tree reads, not a copy of it.
/**
 * @param {keyof typeof sources} component
 * @param {string} name
 * @param {Record<string, any>} env
 */
function componentFunction(component, name, env) {
	const source = sources[component];
	const start = source.search(new RegExp(`(async )?function ${name}\\(`));
	const end = source.indexOf('\n\t}', start) + '\n\t}'.length;
	expect(start).toBeGreaterThan(-1);
	return Function('env', `with (env) { return (${source.slice(start, end)}); }`)(env);
}

it('refreshes the loaded page branches after editing a call target in Properties', async () => {
	const projectionId = 'Project.Engine';
	const page = `${projectionId}.frontends.builder.routes.home`;
	const target = 'Project.sq:Target';
	const env = {
		rootChildren: [
			{
				id: 'Project',
				children: [
					{
						id: projectionId,
						children: [
							{ id: page, children: [{ id: `${page}.actions`, children: [] }] },
							{ id: `${page}.unopened`, children: true }
						]
					},
					{ id: target, children: [] }
				]
			},
			{ id: 'Other.Engine', children: [] }
		],
		expandedNodeIds: new Set(),
		equivalentDboObjectIds,
		areEquivalentDboObjectIds,
		remapExpandedTreeIds,
		mutationDboContextIds,
		changedBranchIds,
		loadedBranchIds,
		keepParentsExpanded: vi.fn(),
		refreshAffectedParents: vi.fn(),
		refreshTagRoots: vi.fn(),
		lastRefreshMutationSerial: 1,
		dataSerial: 0
	};
	const mutation = {
		target,
		selectedId: target,
		requestableProjectionId: projectionId,
		payload: { type: 'propertyData', data: { id: target } }
	};
	env.projectionBranchIds = componentFunction('tree', 'projectionBranchIds', env);
	await componentFunction('tree', 'refreshMutationContext', env)(1, mutation);
	expect(env.refreshAffectedParents).toHaveBeenCalledWith(
		expect.arrayContaining([projectionId, page, `${page}.actions`])
	);
	expect(env.refreshAffectedParents.mock.calls[0][0]).not.toContain(`${page}.unopened`);
	expect(env.refreshAffectedParents.mock.calls[0][0]).not.toContain('Other.Engine');
	expect(env.refreshTagRoots).toHaveBeenCalledOnce();
});

describe('The tree of the Studio after an Apply of the code editor', () => {
	const step = (/** @type {string} */ name, /** @type {any} */ children = false) => ({
		id: `${flow}.${name}`,
		label: name,
		children
	});
	/** @type {Record<string, any[]>} the children the engine answers for each object, one level */
	let engine;
	/** @type {any} the project as the tree shows it */
	let project;
	/** @type {Record<string, any>} */
	let page;
	/** @type {Record<string, any>} */
	let editor;
	/** @type {Record<string, any>} */
	let tree;
	/** @type {Promise<void> | undefined} */
	let treeRefresh;

	const node = (/** @type {string} */ id, nodes = [project]) => {
		for (const candidate of nodes) {
			const found =
				candidate.id === id
					? candidate
					: Array.isArray(candidate.children) && node(id, candidate.children);
			if (found) return found;
		}
	};
	const labels = (/** @type {string} */ id) =>
		node(id).children.map((/** @type {any} */ child) => child.label);
	/** the ids the tree asked the engine for last */
	const lastRead = () => {
		const parameters = vi.mocked(call).mock.calls.findLast(([name]) => name.endsWith('Get'))?.[1];
		return parameters?.ids ? JSON.parse(parameters.ids) : [parameters?.id];
	};

	/** the tree follows the changes the page tells, as the effect of its panel does */
	async function followPage() {
		tree.refreshMutationSerial = page.studioMutationSerial;
		tree.refreshMutation = page.lastStudioMutation;
		treeRefresh = undefined;
		tree.effect();
		await treeRefresh;
	}

	beforeEach(async () => {
		engine = {
			Project: [{ id: 'Project:sq', label: 'Sequences', children: true }],
			'Project:sq': [
				{ id: script, label: 'Replay', children: [{ id: flow, label: 'Flow', children: true }] },
				{ id: 'Project.sq:NewSequence', label: 'NewSequence', children: true }
			],
			[script]: [{ id: flow, label: 'Flow', children: true }],
			[flow]: [step('first'), step('loop', true), step('return')],
			[`${flow}.loop`]: [step('loop.inside')]
		};
		vi.mocked(call).mockReset();
		vi.mocked(call).mockImplementation(async (service, /** @type {any} */ parameters) => {
			if (service === 'studio.source.Set') {
				// the script applied has one more statement, and one more in its loop
				engine[flow] = [step('first'), step('loop', true), step('extra'), step('return')];
				engine[`${flow}.loop`] = [step('loop.inside'), step('loop.added')];
				return { id: parameters.id, revision: 'b', dirty: true, check: { valid: true } };
			}
			const children = (/** @type {string} */ id) => structuredClone(engine[id] ?? []);
			return parameters.ids
				? Object.fromEntries(
						JSON.parse(parameters.ids).map((/** @type {string} */ id) => [id, children(id)])
					)
				: { id: parameters.id, children: children(parameters.id) };
		});

		// the tree opened down to the steps of the script and of its loop
		const { checkNodes } = createProjectTree({ equivalentIds: equivalentDboObjectIds });
		project = { id: 'Project', label: 'Project', children: true };
		for (const id of ['Project', 'Project:sq', flow, `${flow}.loop`]) {
			await checkNodes([node(id)], true);
		}
		expect(labels(flow)).toEqual(['first', 'loop', 'return']);

		page = {
			selectedId: script,
			lastStudioMutation: null,
			studioMutationSerial: 0,
			propertiesRefreshSerial: 0,
			scheduleTreeDiffRefresh: vi.fn(),
			scheduleTreeMergeRefresh: vi.fn(),
			onStudioMutation: vi.fn(),
			refreshStudioProject: vi.fn().mockResolvedValue(undefined),
			markProjectDirty: vi.fn(),
			refreshStudioViews: vi.fn()
		};
		page.refreshTreeContext = componentFunction('page', 'refreshTreeContext', page);
		page.refreshAfterPropertySave = componentFunction('page', 'refreshAfterPropertySave', page);

		editor = {
			call,
			COMPONENT_CODE,
			saving: false,
			error: '',
			refreshSerial: 0,
			onMutationBusyChange: vi.fn(),
			syncSourceDocument: vi.fn(),
			onSave: page.refreshAfterPropertySave
		};
		editor.saveSourceDocument = componentFunction('editor', 'saveSourceDocument', editor);

		tree = {
			rootChildren: [project],
			expandedNodeIds: new Set(),
			refreshMutation: null,
			refreshMutationSerial: 0,
			lastRefreshMutationSerial: 0,
			dataSerial: 0,
			SvelteSet: Set,
			checkNodes,
			keepParentsExpanded: vi.fn(),
			remapExpandedTreeIds,
			changedBranchIds,
			mutationDboContextIds,
			equivalentDboObjectIds,
			areEquivalentDboObjectIds,
			untrack: (/** @type {() => void} */ run) => run(),
			$effect: (/** @type {() => void} */ effect) => (tree.effect = effect)
		};
		for (const name of [
			'treeContainerDepth',
			'compareTreeContainerDepth',
			'refreshAffectedParents',
			'projectionBranchIds'
		]) {
			tree[name] = componentFunction('tree', name, tree);
		}
		const refreshMutationContext = componentFunction('tree', 'refreshMutationContext', tree);
		tree.refreshMutationContext = (/** @type {any[]} */ ...args) =>
			(treeRefresh = refreshMutationContext(...args));
		const effect = sources.tree.indexOf(
			'\t$effect(() => {\n\t\tconst serial = refreshMutationSerial;'
		);
		expect(effect).toBeGreaterThan(-1);
		Function(
			'env',
			`with (env) { ${sources.tree.slice(effect, sources.tree.indexOf('\n\n', effect))} }`
		)(tree);
	});

	it('shows the steps of a script whose source was applied, down its open branches', async () => {
		const tab = { id: script, sourceDocument: true, content: 'new', originalValue: 'old' };
		await editor.saveSourceDocument(tab);
		expect(tab).toMatchObject({ originalValue: 'new', revision: 'b', check: { valid: true } });
		expect(page.markProjectDirty).toHaveBeenCalledWith(script);
		expect(editor.onMutationBusyChange).toHaveBeenLastCalledWith(false, true);

		await followPage();
		expect(lastRead()).toEqual(['Project', 'Project:sq', script, flow, `${flow}.loop`]);
		expect(labels(flow)).toEqual(['first', 'loop', 'extra', 'return']);
		expect(labels(`${flow}.loop`)).toEqual(['loop.inside', 'loop.added']);
		// a sequence that was not opened is read when it opens
		expect(node('Project.sq:NewSequence').children).toBe(true);
		expect(tree.dataSerial).toBe(1);
	});

	it('reads again what holds an object whose property was applied, not what it holds', async () => {
		await page.refreshAfterPropertySave(script);
		await followPage();
		expect(lastRead()).toEqual(['Project', 'Project:sq']);
		expect(labels(flow)).toEqual(['first', 'loop', 'return']);
	});

	it('reads nothing below the component whose class was applied', async () => {
		const component = 'Project.mb:App.pg:Home';
		vi.mocked(call).mockResolvedValueOnce({ done: true, changed: true, revision: 'b' });
		await editor.saveSourceDocument({ id: `${component}#class`, sourceDocument: true });
		expect(page.lastStudioMutation).toMatchObject({
			id: component,
			source: 'properties',
			payload: { type: 'propertyData' }
		});
		await followPage();
		expect(lastRead()).toEqual(['Project']);
	});
});
