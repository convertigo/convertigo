import { applyProjectTreeChildren } from '#lib/common/ProjectsTree.svelte.js';
import { expect, test } from 'vitest';
import { resolveStudioBuilder } from './studioBuilder.js';
import { tagRevealRows } from './tagReveal.js';
import { clickedNodeId, inTreeSection, shownParentIds } from './treeSections.js';

const pages = 'P.FlowEngine.frontends.builder_svelte.authoring_routes';
const settings = { id: 'P.FlowEngine', sections: [pages, 'P.FlowEngine.entities'], children: true };

test('an object the tree shows under the project is not below the settings', () => {
	expect(inTreeSection(settings, 'P.FlowEngine.entities')).toBe(true);
	expect(inTreeSection(settings, `${pages}.home`)).toBe(true);
	expect(inTreeSection(settings, 'P.FlowEngine.entities2')).toBe(false);
	expect(inTreeSection(settings, 'P.FlowEngine.configs')).toBe(false);
	expect(inTreeSection({ id: 'P.FlowEngine' }, 'P.FlowEngine.entities')).toBe(false);
	expect(inTreeSection(settings, undefined)).toBe(false);
});

test('a category takes its place, its label and its icon from its provider', () => {
	/** @type {any} */
	const project = { id: 'P', children: true };
	applyProjectTreeChildren(project, [
		{
			id: pages,
			label: 'Routes',
			display: { under: 'project', label: 'Pages', icon: 'mdi:routes' }
		},
		{ id: 'P.FlowEngine.entities', display: { under: 'project', file: '_flow/data/model.yaml' } },
		{ id: 'P.FlowEngine', label: 'FlowEngine', children: true },
		{ id: 'P:sq', label: 'Sequences', children: true }
	]);
	const [routes, , engine, sequences] = project.children;
	expect(routes).toMatchObject({ label: 'Pages', name: 'Pages', iconify: 'mdi:routes' });
	expect(engine.sections).toEqual([pages, 'P.FlowEngine.entities']);
	expect(sequences.sections).toBeUndefined();
	applyProjectTreeChildren(engine, [{ id: 'P.FlowEngine.frontends', children: true }]);
	expect(engine.children[0].sections).toEqual([pages]);

	// a click on the file of the data model selects its entities, on another file the file
	const model = { id: 'P//_flow/data/model.yaml' };
	expect(clickedNodeId(model)).toBe('P.FlowEngine.entities');
	expect(clickedNodeId({ id: 'P//readme.md' })).toBe('P//readme.md');
	expect(clickedNodeId(undefined)).toBe('');
});

test('grouped by tags, an entity is revealed under the project', () => {
	const nodes = [
		{ id: 'P', children: [settings, { id: 'P.FlowEngine.entities', children: true }] }
	];
	expect([
		...tagRevealRows(nodes, 'P.FlowEngine.entities.entity_Order', { isExpanded: () => true })
	]).toEqual(['P', 'P.FlowEngine.entities']);
});

test('the builder of a project is found once', async () => {
	const asked = [];
	const result = await resolveStudioBuilder('P', {
		menu: async (id) => {
			asked.push(id);
			return id === 'P' ? {} : { builders: [{ id: 'svelte', target: id }] };
		},
		children: async () => ({
			children: [{ id: pages, display: { under: 'project' } }, { id: 'P:sq' }, settings]
		})
	});
	expect(asked).toEqual(['P', 'P.FlowEngine']);
	expect(result.builders).toHaveLength(1);
});

test('a change in a page opens the pages, not the settings that hold them', () => {
	const page = `${pages}.home`;
	const ids = ['P', 'P.FlowEngine', 'P.FlowEngine.frontends', pages, page];
	expect(shownParentIds(ids, [pages, 'P.FlowEngine.entities'])).toEqual(['P', pages, page]);
	expect(shownParentIds(['P', 'P.FlowEngine', 'P.FlowEngine.configs'], [pages])).toEqual([
		'P',
		'P.FlowEngine',
		'P.FlowEngine.configs'
	]);
	expect(shownParentIds(ids, [])).toEqual(ids);
});

test('a project read again without raised categories forgets them', () => {
	const file = 'P//_flow/data/model.yaml';
	const entities = 'P.FlowEngine.entities';
	const project = { id: 'P', children: true };
	applyProjectTreeChildren(project, [
		{ id: entities, display: { under: 'project', file: '_flow/data/model.yaml' } },
		{ id: 'P.FlowEngine', children: true }
	]);
	expect(clickedNodeId({ id: file })).toBe(entities);
	applyProjectTreeChildren(project, [{ id: 'P.FlowEngine', children: true }]);
	expect(clickedNodeId({ id: file })).toBe(file);
	expect(inTreeSection(project.children[0], entities)).toBe(false);
});
