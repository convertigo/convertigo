import { describe, expect, it } from 'vitest';
import { applyProjectTreeChildren, normalizeProjectTreeChildren } from './ProjectsTree.svelte.js';

describe('ProjectsTree', () => {
	it('reuses existing nodes when qname aliases are equivalent', () => {
		const previousField = {
			id: 'Project.sq:Sequence.st:object.field',
			name: '"field"',
			children: [{ id: 'Project.sq:Sequence.st:object.field.child', name: 'child' }]
		};

		const children = normalizeProjectTreeChildren(
			[
				{
					id: 'Project.sq:Sequence.st:object.st:field',
					name: '"field"',
					children: true
				}
			],
			[previousField],
			{
				equivalentIds: (id) =>
					id === 'Project.sq:Sequence.st:object.st:field'
						? [id, 'Project.sq:Sequence.st:object.field']
						: id
							? [id]
							: []
			}
		);

		expect(children[0]).toBe(previousField);
		expect(children[0].id).toBe('Project.sq:Sequence.st:object.st:field');
		expect(children[0].children).toEqual([
			{ id: 'Project.sq:Sequence.st:object.field.child', name: 'child' }
		]);
	});

	it('drops the marks an object no longer has', () => {
		const previous = {
			id: 'Project.cn:Http',
			name: 'Http',
			default: 'Default connector',
			modified: true,
			comment: 'old',
			enabled: false
		};
		const [node] = normalizeProjectTreeChildren(
			[{ id: 'Project.cn:Http', name: 'Http', comment: 'new', children: true }],
			[previous]
		);

		expect(node).toBe(previous);
		expect(node.default).toBeUndefined();
		expect(node.modified).toBeUndefined();
		expect(node.enabled).toBeUndefined();
		expect(node.comment).toBe('new');
	});

	it('drops the problems an object of a page no longer has, and keeps the ones it still has', () => {
		const id = 'Project.engine.frontends.builder_svelte.authoring_call';
		const parameter = `${id}.authoring_parameter`;
		const warning = { severity: 'warning', code: 'UNDECLARED', message: 'Not declared' };
		const previous = [
			{ id, name: 'call', diagnosticsBelow: 'warning', children: [] },
			{ id: parameter, name: 'parameter', diagnostics: [warning] }
		];
		const [call, fixed] = normalizeProjectTreeChildren(
			[
				{ id, name: 'call', children: [] },
				{ id: parameter, name: 'parameter' }
			],
			previous
		);
		expect(call.diagnosticsBelow).toBeUndefined();
		expect(fixed.diagnostics).toBeUndefined();

		const [still] = normalizeProjectTreeChildren(
			[{ id: parameter, name: 'parameter', diagnostics: [warning] }],
			[fixed]
		);
		expect(still.diagnostics).toEqual([warning]);
	});

	it('normalizes labels and names for new nodes', () => {
		const children = normalizeProjectTreeChildren([{ id: 'Project', label: 'Project' }]);

		expect(children[0].name).toBe('Project');
		expect(children[0].label).toBe('Project');
	});

	it('preserves a loaded branch when a refresh has no children payload', () => {
		const existingChild = { id: 'Project.child', name: 'child', children: false };
		const node = { id: 'Project', children: [existingChild] };

		expect(applyProjectTreeChildren(node, undefined)).toBe(false);
		expect(applyProjectTreeChildren(node, { error: 'Server unreachable' })).toBe(false);
		expect(node.children).toEqual([existingChild]);
	});

	it('still applies an authoritative empty branch', () => {
		const node = {
			id: 'Project',
			children: [{ id: 'Project.child', name: 'child', children: false }]
		};

		expect(applyProjectTreeChildren(node, [])).toBe(true);
		expect(node.children).toEqual([]);
	});
});
