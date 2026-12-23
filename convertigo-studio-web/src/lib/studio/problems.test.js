import { readFileSync } from 'node:fs';
import { render } from 'svelte/server';
import { describe, expect, it } from 'vitest';
import { problemMarks, problemsOf, sourceProblemsSummary } from './problems.js';
import StudioProblems from './StudioProblems.svelte';

const undeclared = {
	severity: 'warning',
	code: 'FRONTEND_CALLSEQUENCE_VARIABLE_UNKNOWN',
	message: 'CallSequence variable "region" is not an input declared by .Orders',
	hint: 'Choose a declared input, or declare "region" in its inputs.',
	property: 'name'
};
const refused = {
	severity: 'error',
	code: 'FRONTEND_CALLSEQUENCE_PRIVATE',
	message: 'CallSequence calls .Internal, which is Private',
	hint: 'Make it Hidden.',
	property: 'requestable',
	line: 8
};

const information = { severity: 'info', message: 'Reads one page of records.' };

describe('problems of an object of a frontend page', () => {
	it('orders errors, warnings and information by severity', () => {
		expect(problemsOf([undeclared, information, refused, null])).toEqual([
			refused,
			undeclared,
			information
		]);
		expect(problemsOf(undefined)).toEqual([]);
	});

	it('marks a row with its worst problem, and with the worst below when it is worse', () => {
		const own = problemMarks({ diagnostics: [undeclared] });
		expect(own.severity).toBe('warning');
		expect(own.title).toBe(`Warning: ${undeclared.message}\n${undeclared.hint}`);
		expect(own.below).toBe('');
		expect(problemMarks({ diagnosticsBelow: 'warning' })).toMatchObject({
			severity: '',
			below: 'warning',
			belowTitle: 'An object below has a warning'
		});
		expect(problemMarks({ diagnostics: [undeclared], diagnosticsBelow: 'error' })).toMatchObject({
			severity: 'warning',
			below: 'error',
			belowTitle: 'An object below has an error to fix'
		});
		expect(problemMarks({ diagnostics: [refused], diagnosticsBelow: 'warning' }).below).toBe('');
		expect(problemMarks({ diagnostics: [information], diagnosticsBelow: 'warning' })).toMatchObject(
			{
				severity: 'info',
				below: 'warning'
			}
		);
		expect(problemMarks({ diagnosticsBelow: 'info' }).below).toBe('');
		expect(problemMarks({ id: 'Project.sq:Sequence' })).toEqual({
			severity: '',
			title: '',
			below: '',
			belowTitle: '',
			belowId: ''
		});
		const diagnosticBelow = { id: 'P.engine.call', label: 'loadOrders', ...undeclared };
		expect(problemMarks({ diagnosticsBelow: 'warning', diagnosticBelow })).toMatchObject({
			belowId: 'P.engine.call',
			belowTitle: `Warning below, on loadOrders: ${undeclared.message}\n${undeclared.hint}\nClick to go to it.`
		});
	});

	it('says how many problems the code editor marks in a source', () => {
		expect(sourceProblemsSummary(2, 1)).toBe(
			'1 error in this source: the tree marks the objects to fix'
		);
		expect(sourceProblemsSummary(2, 0)).toBe(
			'2 warnings in this source: the tree marks the objects concerned'
		);
	});
});

describe('the Properties panel says the problems', () => {
	it('says each problem, the property it is about, its line and what to do', () => {
		const { body } = render(StudioProblems, {
			props: {
				diagnostics: [information, undeclared, refused],
				properties: [{ name: 'name', displayName: 'Parameter name' }]
			}
		});
		expect(body).toContain('aria-label="Diagnostics"');
		expect(body.indexOf('data-problem="warning"')).toBeLessThan(
			body.indexOf('data-problem="info"')
		);
		expect(body).toContain('Information:');
		expect(body.indexOf('data-problem="error"')).toBeLessThan(
			body.indexOf('data-problem="warning"')
		);
		expect(body).toMatch(
			/Error on requestable, line 8:\s*<\/strong>\s*CallSequence calls \.Internal/
		);
		expect(body).toMatch(/Warning on Parameter name:\s*<\/strong>/);
		expect(body).toContain('Choose a declared input, or declare "region" in its inputs.');
	});

	it('says nothing for an object without problems', () => {
		expect(render(StudioProblems, { props: { diagnostics: [] } }).body).not.toContain(
			'aria-label="Diagnostics"'
		);
	});
});

it('gives each Code tab problem a bounded row and a full-text title', () => {
	const panel = readFileSync(new URL('./StudioEditorPanel.svelte', import.meta.url), 'utf8');
	expect(panel).toMatch(/\.studio-editor\s*\{[^}]*grid-template-columns: minmax\(0, 1fr\)/);
	expect(panel).toMatch(/\.studio-editor__problems\s*\{[^}]*min-width: 0;[^}]*overflow: hidden/);
	expect(panel).toMatch(
		/\.studio-editor__problem\s*\{[^}]*flex: 0 1 100%;[^}]*min-width: 0;[^}]*overflow: hidden;[^}]*text-overflow: ellipsis;[^}]*white-space: nowrap/
	);
	expect(panel).toMatch(
		/<button\s+type="button"\s+class="studio-editor__problem"\s+title=\{\[problemText, problem\.hint\][\s\S]*?>\s*\{problemText\}\s*<\/button>/
	);
});
