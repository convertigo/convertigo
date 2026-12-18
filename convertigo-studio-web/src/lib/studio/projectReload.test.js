import { describe, expect, it } from 'vitest';
import { mustConfirmProjectReload, projectReloadQuestion } from './projectReload.js';

describe('Reload of a project with unsaved changes', () => {
	it('is confirmed only when the reloaded project has unsaved changes', () => {
		expect(mustConfirmProjectReload('Project', new Set(['Project']))).toBe(true);
		expect(mustConfirmProjectReload('Project', new Set(['Other', 'Project']))).toBe(true);
		// the unsaved changes of another project are not lost by this reload
		expect(mustConfirmProjectReload('Project', new Set(['Other']))).toBe(false);
		expect(mustConfirmProjectReload('Project', new Set())).toBe(false);
		expect(mustConfirmProjectReload('Project', undefined)).toBe(false);
		expect(mustConfirmProjectReload('', new Set(['']))).toBe(false);
	});

	it('asks with the name of the project and tells that its unsaved changes will be lost', () => {
		const question = projectReloadQuestion('Project');
		expect(question).toContain('"Project"');
		expect(question).toMatch(/unsaved changes/);
		expect(question).toMatch(/lost/);
	});
});
