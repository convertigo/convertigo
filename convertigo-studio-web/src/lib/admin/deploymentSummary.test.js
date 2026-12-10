import { describe, expect, it } from 'vitest';
import { deploymentSummary, uniqueTexts } from './deploymentSummary';

const projects = (statuses) =>
	Object.entries(statuses).map(([name, status]) => ({ name, version: '1.0', status }));

describe('deploymentSummary', () => {
	it('tells the deployed, running and waiting projects, empty groups left out', () => {
		const summary = deploymentSummary(
			projects({ a: 'deployed', b: 'deployed', x: 'loading', c: 'pending', d: 'pending' })
		);
		expect(summary).toEqual([
			{ key: 'done', label: 'Done', alert: false, count: 2, text: 'a, b' },
			{ key: 'running', label: 'In progress', alert: false, count: 1, text: 'x' },
			{ key: 'waiting', label: 'Waiting', alert: false, count: 2, text: 'c, d' }
		]);
	});

	it('gathers the failed and stopped projects first, telling the status of each', () => {
		const summary = deploymentSummary(
			projects({ a: 'deployed', x: 'failed', c: 'not_attempted', d: 'not_attempted' })
		);
		expect(summary).toEqual([
			{
				key: 'stopped',
				label: 'Failed or stopped',
				alert: true,
				count: 3,
				text: 'Failed: x; Not attempted: c, d'
			},
			{ key: 'done', label: 'Done', alert: false, count: 1, text: 'a' }
		]);
	});

	it('lists a single failure status without repeating it', () => {
		expect(deploymentSummary(projects({ x: 'interrupted', y: 'interrupted' }))).toEqual([
			{ key: 'stopped', label: 'Failed or stopped', alert: true, count: 2, text: 'x, y' }
		]);
	});

	it('keeps the projects of an unknown status in their own group', () => {
		expect(deploymentSummary(projects({ a: 'deployed', z: 'paused' }))).toEqual([
			{ key: 'done', label: 'Done', alert: false, count: 1, text: 'a' },
			{ key: 'paused', label: 'paused', alert: false, count: 1, text: 'z' }
		]);
	});

	it('is empty without projects', () => {
		expect(deploymentSummary([])).toEqual([]);
	});
});

describe('uniqueTexts', () => {
	it('tells each warning once, keeping the different ones in their order', () => {
		expect(
			uniqueTexts([
				'Ignored archive metadata files',
				{ '#text': 'Missing dependency lib_a' },
				'Ignored archive metadata files',
				'',
				{ '#text': 'Missing dependency lib_b' }
			])
		).toEqual([
			'Ignored archive metadata files',
			'Missing dependency lib_a',
			'Missing dependency lib_b'
		]);
	});
});
