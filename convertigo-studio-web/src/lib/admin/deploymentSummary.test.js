import { describe, expect, it } from 'vitest';
import { deploymentLanes, uniqueTexts } from './deploymentSummary';

const projects = (statuses) =>
	Object.entries(statuses).map(([name, status]) => ({ name, version: '1.0', status }));

/** The lanes as `key: names`, to read them at a glance. */
const lanesOf = (statuses) =>
	deploymentLanes(projects(statuses)).map(
		({ key, projects }) => `${key}: ${projects.map((project) => project.name).join(', ')}`
	);

describe('deploymentLanes', () => {
	it('tells the four lanes top down, empty ones kept', () => {
		expect(
			lanesOf({ a: 'deployed', b: 'deployed', x: 'loading', c: 'pending', d: 'pending' })
		).toEqual(['pending: c, d', 'running: x', 'success: a, b', 'error: ']);
	});

	it('labels the four lanes', () => {
		expect(deploymentLanes([]).map(({ label, aside }) => ({ label, aside }))).toEqual([
			{ label: 'Pending', aside: false },
			{ label: 'In progress', aside: false },
			{ label: 'Success', aside: false },
			{ label: 'Error', aside: false }
		]);
	});

	it('gathers installing and loading as in progress, in the deployment order', () => {
		expect(lanesOf({ b: 'loading', a: 'installing' })).toEqual([
			'pending: ',
			'running: b, a',
			'success: ',
			'error: '
		]);
	});

	it('gathers the failed, unfinished, interrupted and not attempted projects as errors', () => {
		expect(
			lanesOf({ a: 'deployed', x: 'failed', y: 'installed', z: 'interrupted', c: 'not_attempted' })
		).toEqual(['pending: ', 'running: ', 'success: a', 'error: x, y, z, c']);
	});

	it('keeps the projects of the given objects, their details with them', () => {
		const failed = { name: 'x', version: '1.0', status: 'failed', detail: 'no space left' };
		expect(deploymentLanes([failed])[3].projects).toEqual([failed]);
	});

	it('tells the skipped projects and those of an unknown status aside', () => {
		const lanes = deploymentLanes(
			projects({ a: 'deployed', s: 'skipped', z: 'paused', t: 'skipped' })
		);
		expect(lanes.slice(4)).toEqual([
			{
				key: 'aside-skipped',
				label: 'Skipped',
				aside: true,
				projects: projects({ s: 'skipped', t: 'skipped' })
			},
			{ key: 'aside-paused', label: 'paused', aside: true, projects: projects({ z: 'paused' }) }
		]);
		expect(lanes[2].projects.map((project) => project.name)).toEqual(['a']);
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
