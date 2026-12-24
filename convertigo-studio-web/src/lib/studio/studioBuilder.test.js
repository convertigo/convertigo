import { readableError } from '#lib/utils/readableError.js';
import { describe, expect, it, vi } from 'vitest';
import {
	refreshStudioBuilder,
	resolveStudioBuilder,
	runStudioBuilderCommand,
	studioBuilderFailure,
	studioBuilderOperation
} from './studioBuilder';

const builder = {
	id: 'custom',
	target: 'Project.Owner',
	commands: {
		serve: { id: 'provider.custom.serve', enabled: true, payload: { custom: 'contract' } },
		build: { id: 'provider.custom.build', enabled: false }
	}
};

describe('Studio builder discovery', () => {
	it('retains the existing NGX transport when its execute capability is offered', async () => {
		const children = vi.fn();
		const result = await resolveStudioBuilder('Project', {
			menu: vi.fn().mockResolvedValue({ menu: { items: [{ id: 'frontend.execute' }] } }),
			children
		});
		expect(result.transport).toBe('ngx');
		expect(children).not.toHaveBeenCalled();
	});
	it('does not take a server which does not answer for a project without builder', async () => {
		const unreachable = { error: 'Server unreachable', offline: true, isError: true };
		const none = { menu: { items: [] } };
		const objects = { children: [{ id: 'Project.Owner' }] };
		for (const [project, children, object] of [
			[unreachable, objects, none],
			[none, unreachable, none],
			[none, objects, unreachable]
		]) {
			const menu = async (id) => (id === 'Project' ? project : object);
			await expect(
				resolveStudioBuilder('Project', { menu, children: async () => children })
			).rejects.toThrow('Server unreachable');
		}
	});
	it('discovers custom names on immediate objects, not folders or files, without guessing an engine QName', async () => {
		const menu = vi.fn(async (id) => ({
			menu: { builders: id === 'Project.Owner' ? [builder] : [] }
		}));
		const result = await resolveStudioBuilder('Project', {
			menu,
			children: async () => ({
				children: [{ id: 'Project:se' }, { id: 'Project/' }, { id: 'Project.Owner' }]
			})
		});
		expect(result).toEqual({ transport: 'actions', builders: [builder] });
		expect(menu.mock.calls).toEqual([['Project'], ['Project.Owner']]);
	});
	it('accepts project-level descriptors and multiple builders', async () => {
		const builders = [builder, { ...builder, id: 'second' }];
		expect(
			await resolveStudioBuilder('Project', {
				menu: async () => ({ builders }),
				children: vi.fn()
			})
		).toEqual({ transport: 'actions', builders });
	});
	it('does not connect an unsupported project to the NGX socket', async () => {
		expect(
			await resolveStudioBuilder('Project', {
				menu: async () => ({ menu: { items: [] } }),
				children: async () => ({ children: [] })
			})
		).toEqual({ transport: 'none', builders: [] });
	});
	it('propagates discovery failures instead of silently falling back to NGX', async () => {
		await expect(
			resolveStudioBuilder('Project', {
				menu: async () => {
					throw new Error('offline');
				},
				children: vi.fn()
			})
		).rejects.toThrow('offline');
	});
});

describe('Opaque builder commands', () => {
	it('attachment is read-only and never starts a stopped server', () => {
		expect(studioBuilderOperation({ state: { serving: false } }, 'attach')).toBeNull();
		expect(studioBuilderOperation({ state: { serving: true } }, 'attach')).toBe('open');
		expect(studioBuilderOperation({ state: { serving: true } }, 'serve')).toBe('open');
		expect(studioBuilderOperation({ state: { serving: false } }, 'serve')).toBe('serve');
	});
	it('forwards the advertised target and action unchanged', async () => {
		const run = vi.fn().mockResolvedValue({ ok: true, openUrl: '/viewer/' });
		expect(await runStudioBuilderCommand(builder, 'serve', run)).toEqual({
			ok: true,
			openUrl: '/viewer/'
		});
		expect(run).toHaveBeenCalledWith(builder.target, builder.commands.serve);
	});
	it.each(['build', 'watch'])('never invents an unavailable %s command', async (command) => {
		const run = vi.fn();
		await expect(runStudioBuilderCommand(builder, command, run)).rejects.toThrow('unavailable');
		expect(run).not.toHaveBeenCalled();
	});
	it.each([
		{ ok: false, error: { message: 'compile error' } },
		{ isError: true, message: 'compile error' }
	])('does not report a failed result as a completed build', async (result) => {
		await expect(runStudioBuilderCommand(builder, 'serve', async () => result)).rejects.toThrow(
			'compile error'
		);
	});
	it('keeps the failed result with the error it throws', async () => {
		const result = { ok: false, message: 'compile error', details: { steps: [] } };
		const error = await runStudioBuilderCommand(builder, 'serve', async () => result).catch(
			(cause) => cause
		);
		expect(error.cause).toBe(result);
	});
	it('refreshes state by both provider id and owner', async () => {
		const updated = { ...builder, state: { serving: true } };
		expect(
			await refreshStudioBuilder(builder, async () => ({ menu: { builders: [updated] } }))
		).toEqual(updated);
		expect(
			await refreshStudioBuilder(builder, async () => ({
				builders: [{ ...updated, target: 'Other' }]
			}))
		).toBeNull();
	});
});

describe('Failed builder action', () => {
	const failed = {
		ok: false,
		title: 'Provider',
		message: 'Provider action failed: install.',
		refresh: false,
		details: {
			action: 'install',
			steps: [
				{ action: 'installBuilder', ok: true, exitCode: 0 },
				{ action: 'generate', ok: false, exitCode: 1, stdout: 'DECLARATION_DUPLICATE: a in b\n' }
			]
		}
	};
	it('gives the one line a failed step tells as the reason, under the message of the action', () => {
		const readable = readableError(studioBuilderFailure(failed));
		expect(readable).toMatchObject({
			title: 'Provider action failed: install.',
			message: 'DECLARATION_DUPLICATE: a in b',
			hint: '',
			code: ''
		});
		// what the provider answered stays whole in the details, but the flag the failure was read from
		expect(readable.details).toBe(
			JSON.stringify({ title: 'Provider', refresh: false, details: failed.details }, null, 2)
		);
	});
	it('keeps a longer output as a readable text of the details', () => {
		const output = 'npm error code E404\nnpm error 404 Not Found';
		const result = {
			...failed,
			details: { steps: [{ action: 'installApp', ok: false, exitCode: 1, output }] }
		};
		const readable = readableError(studioBuilderFailure(result));
		expect(readable).toMatchObject({ title: 'Provider', message: failed.message });
		expect(readable.details).toContain(`output:\n${output}`);
		expect(readable.details).toContain('"steps"');
	});
	it('prefers what the failed step wrote as errors to its other output', () => {
		const step = { action: 'generate', ok: false, exitCode: 1 };
		const result = (/** @type {Record<string, string>} */ texts) => ({
			...failed,
			details: { steps: [{ ...step, ...texts }] }
		});
		expect(
			readableError(
				studioBuilderFailure(
					result({ stdout: 'Generating 12 pages', stderr: 'DUPLICATE: a in b\n' })
				)
			)
		).toMatchObject({ title: failed.message, message: 'DUPLICATE: a in b' });
		const readable = readableError(
			studioBuilderFailure(result({ stdout: 'Generating', stderr: 'Error: x\n    at y (z.js:1)' }))
		);
		expect(readable).toMatchObject({ title: 'Provider', message: failed.message });
		expect(readable.details).toContain('output:\nError: x\n    at y (z.js:1)');
		expect(readable.details).toContain('"stdout": "Generating"');
	});
	it.each([
		'npm warn deprecated glob@7.2.3: Glob versions prior to v9 are no longer supported',
		'npm WARN deprecated glob@7.2.3',
		'npm notice New major version of npm available!',
		'(node:4242) ExperimentalWarning: Type Stripping is an experimental feature',
		'(node:4242) [DEP0040] DeprecationWarning: The `punycode` module is deprecated.',
		'warning: the lock file is outdated',
		'WARN  Issues with peer dependencies found'
	])('does not give a line that only warns as the reason: %s', (line) => {
		for (const texts of [{ stdout: line }, { stderr: line }, { output: `${line}\n` }]) {
			const result = {
				...failed,
				details: { steps: [{ action: 'installApp', ok: false, exitCode: 1, ...texts }] }
			};
			const readable = readableError(studioBuilderFailure(result));
			// the message of the action stays the message, the line stays in the details
			expect(readable).toMatchObject({ title: 'Provider', message: failed.message });
			expect(readable.details).toContain(JSON.stringify(line).slice(0, -1));
		}
	});
	it.each(['npm error code E404', 'Warnings are treated as errors', 'WARN_AS_ERROR: a in b'])(
		'still gives a line that tells an error as the reason: %s',
		(line) => {
			const result = {
				...failed,
				details: { steps: [{ action: 'installApp', ok: false, exitCode: 1, stderr: line }] }
			};
			expect(readableError(studioBuilderFailure(result))).toMatchObject({
				title: failed.message,
				message: line
			});
		}
	);
	it('invents no reason when no failed step tells one', () => {
		const { ok, ...shown } = failed;
		expect(ok).toBe(false);
		for (const steps of [undefined, [], [{ action: 'generate', ok: false, exitCode: 1 }]]) {
			const result = { ...failed, details: { ...failed.details, steps } };
			expect(studioBuilderFailure(result)).toEqual({ ...shown, details: result.details });
		}
		expect(studioBuilderFailure(undefined)).toBeUndefined();
	});
	it('reads the failed step of the action a failed preparation gives as its error', () => {
		const readable = readableError(
			studioBuilderFailure({
				ok: false,
				title: 'Dev mode',
				message: `Preparation failed: ${failed.message}`,
				error: { message: failed.message, details: failed.details }
			})
		);
		expect(readable).toMatchObject({
			title: `Preparation failed: ${failed.message}`,
			message: 'DECLARATION_DUPLICATE: a in b'
		});
		for (const kept of ['"Dev mode"', `"${failed.message}"`, '"steps"']) {
			expect(readable.details).toContain(kept);
		}
	});
	it('keeps the error a failed action already gives', () => {
		const error = { code: 'RESOURCE_ROOT_NOT_FOUND', message: 'Unavailable', hint: 'Load it.' };
		expect(
			readableError(studioBuilderFailure({ ...failed, message: 'Unavailable', error }))
		).toMatchObject({ message: 'Unavailable', hint: 'Load it.', code: 'RESOURCE_ROOT_NOT_FOUND' });
	});
});
