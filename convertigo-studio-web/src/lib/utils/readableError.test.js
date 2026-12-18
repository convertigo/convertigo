import { describe, expect, it } from 'vitest';
import { readableError, readableErrorText } from './readableError.js';

const refused = {
	code: 'RENDER_CHANGED_PROGRAM',
	operation: 'authoringMutate',
	path: '',
	message: 'This object cannot be written without changing its definition: differs at 304',
	hint: 'Nothing was written. Edit the text with code-patch or code-set.',
	details: { offset: 304, expected: 'a', actual: 'b' }
};

describe('readableError', () => {
	it('keeps a text that is not structured unchanged', () => {
		for (const text of [
			'The object cannot be moved: its name is taken',
			'  two lines\nof text  ',
			'Expected one of [1,2,3]',
			'Missing fields ["name","type"]',
			'Unable to compute the palette: null',
			'Saved: {"count":3}',
			'{not json}'
		]) {
			expect(readableError(text)).toEqual({
				title: '',
				message: text,
				hint: '',
				code: '',
				details: ''
			});
		}
	});

	it('reads the message, the hint and the code of a payload and keeps the rest as details', () => {
		expect(readableError(refused)).toEqual({
			title: '',
			message: refused.message,
			hint: refused.hint,
			code: 'RENDER_CHANGED_PROGRAM',
			details: JSON.stringify(
				{ operation: 'authoringMutate', path: '', details: refused.details },
				null,
				2
			)
		});
	});

	it('reads a payload written as a text, as the array a refused action answers', () => {
		expect(readableError(JSON.stringify([refused]))).toEqual(readableError(refused));
		expect(readableError(JSON.stringify(refused))).toEqual(readableError(refused));
	});

	it('takes the text before an embedded payload as the title', () => {
		const payload = {
			code: 'ENGINE_ERROR',
			operation: 'authoringPalette',
			message: 'No palette for this focus',
			hint: 'Select another object.'
		};
		expect(
			readableError(`Unable to compute authoring palette: ${JSON.stringify(payload)}`)
		).toEqual({
			title: 'Unable to compute authoring palette',
			message: 'No palette for this focus',
			hint: 'Select another object.',
			code: 'ENGINE_ERROR',
			details: JSON.stringify({ operation: 'authoringPalette' }, null, 2)
		});
		// the text before an array of payloads too, whatever brackets it holds itself
		expect(readableError(`Unable to add [first] {x}: ${JSON.stringify([payload])}`).title).toBe(
			'Unable to add [first] {x}'
		);
	});

	it('reads the message of an Error', () => {
		expect(readableError(new Error('Palette request timed out')).message).toBe(
			'Palette request timed out'
		);
		expect(
			readableError(new Error(`Unable to rename: ${JSON.stringify({ message: 'Name taken' })}`))
		).toMatchObject({ title: 'Unable to rename', message: 'Name taken' });
	});

	it('reads the error of the engine and keeps its exception and its stack trace readable', () => {
		const stacktrace = 'EngineException: Unable to compute\n\tat A.b(A.java:1)\n\tat C.d(C.java:2)';
		const readable = readableError({
			message: `Unable to compute authoring palette: ${JSON.stringify(refused)}`,
			exception: 'com.twinsoft.convertigo.engine.EngineException',
			stacktrace
		});
		expect(readable).toMatchObject({
			title: 'Unable to compute authoring palette',
			message: refused.message,
			hint: refused.hint,
			code: refused.code
		});
		expect(readable.details).toBe(
			[
				JSON.stringify(
					{ operation: 'authoringMutate', path: '', details: refused.details },
					null,
					2
				),
				JSON.stringify({ exception: 'com.twinsoft.convertigo.engine.EngineException' }, null, 2),
				`stacktrace:\n${stacktrace}`
			].join('\n\n')
		);
		// an error without message tells its exception
		expect(readableError({ exception: 'NullPointerException' })).toMatchObject({
			message: 'NullPointerException',
			details: ''
		});
	});

	it('reads the error a response holds, announced by the message of the response', () => {
		expect(
			readableError({
				title: 'Dev mode',
				message: 'Preparation failed: Setup was interrupted.',
				error: { message: 'Setup was interrupted.' },
				details: { status: 'failed' }
			})
		).toEqual({
			title: 'Preparation failed',
			message: 'Setup was interrupted.',
			hint: '',
			code: '',
			details: JSON.stringify({ title: 'Dev mode', details: { status: 'failed' } }, null, 2)
		});
		expect(readableError({ ok: false, message: 'Refused', error: refused })).toMatchObject({
			title: 'Refused',
			message: refused.message,
			hint: refused.hint
		});
		// the message that only repeats the error is not a title
		expect(readableError({ message: refused.message, error: refused }).title).toBe('');
		// a text as error, as the reason a failed step gives
		expect(
			readableError({ message: 'The action failed: install.', error: 'DUPLICATE: a in b' })
		).toMatchObject({ title: 'The action failed: install.', message: 'DUPLICATE: a in b' });
	});

	it('reads every error of an array and keeps the array as details', () => {
		const other = { code: 'OTHER', message: 'Second refusal', hint: refused.hint };
		expect(readableError([refused, other])).toEqual({
			title: '',
			message: `${refused.message}\nSecond refusal`,
			hint: refused.hint,
			code: 'RENDER_CHANGED_PROGRAM, OTHER',
			details: JSON.stringify([refused, other], null, 2)
		});
		// texts are all shown: nothing is left for the details
		expect(readableError(['First', 'Second', 'First'])).toEqual({
			title: '',
			message: 'First\nSecond\nFirst',
			hint: '',
			code: '',
			details: ''
		});
		expect(readableError('["The object cannot be moved"]').message).toBe(
			'The object cannot be moved'
		);
	});

	it('never drops what it does not show up front', () => {
		const payload = { ...refused, status: 409, ok: false, title: 'Refused action' };
		const readable = readableError(`Unable to paste: ${JSON.stringify(payload)}`);
		expect(readable.title).toBe('Unable to paste');
		const shown = [readable.title, readable.message, readable.hint, readable.code];
		for (const [key, value] of Object.entries(payload)) {
			if (!shown.includes(String(value))) {
				expect(readable.details).toContain(`"${key}"`);
			}
		}
		expect(readable.details).toContain('"title": "Refused action"');
		// a hint or a code the error of a response already gives stays in the details
		expect(readableError({ hint: 'Outer hint', code: 'OUTER', error: refused }).details).toContain(
			JSON.stringify({ hint: 'Outer hint', code: 'OUTER' }, null, 2)
		);
	});

	it('falls back when there is nothing to read as a sentence', () => {
		expect(readableError(undefined)).toEqual({
			title: '',
			message: '',
			hint: '',
			code: '',
			details: ''
		});
		expect(readableError('', 'Unable to load').message).toBe('Unable to load');
		expect(readableError(null, 'Unable to load').message).toBe('Unable to load');
		expect(readableError({ status: 42 })).toMatchObject({ message: '{"status":42}', details: '' });
		expect(readableError({ status: 42 }, 'The action failed.')).toMatchObject({
			message: 'The action failed.',
			details: JSON.stringify({ status: 42 }, null, 2)
		});
		expect(readableError(404).message).toBe('404');
		expect(readableError({ code: 500, message: 'Failure' })).toMatchObject({
			code: '500',
			message: 'Failure'
		});
	});

	it('reads the reason of an error that only names itself', () => {
		expect(readableError('{"error":"conflict","reason":"Document update conflict."}')).toEqual({
			title: 'conflict',
			message: 'Document update conflict.',
			hint: '',
			code: '',
			details: ''
		});
		expect(readableError({ reason: 'No database', status: 404 })).toMatchObject({
			title: '',
			message: 'No database',
			details: JSON.stringify({ status: 404 }, null, 2)
		});
		// the message of an error stays its sentence: its reason is then one of its details
		expect(readableError({ message: 'Refused', reason: 'locked' })).toMatchObject({
			message: 'Refused',
			details: JSON.stringify({ reason: 'locked' }, null, 2)
		});
		expect(readableError({ error: { message: 'Refused' }, reason: 'locked' })).toMatchObject({
			title: '',
			message: 'Refused',
			details: JSON.stringify({ reason: 'locked' }, null, 2)
		});
	});

	it('never throws: an error it cannot read is shown as it is', () => {
		const nested = `Refused: ${'['.repeat(2000)}${']'.repeat(2000)}`;
		for (const text of [nested, nested.slice('Refused: '.length), '['.repeat(100000)]) {
			expect(readableError(text)).toEqual({
				title: '',
				message: text,
				hint: '',
				code: '',
				details: ''
			});
		}
		// an error that holds itself
		const self = { message: 'Refused' };
		self.error = self;
		expect(readableError(self).message).toBe('Refused');
		const nameless = { status: 500 };
		nameless.error = nameless;
		expect(readableError(nameless).message).not.toBe('');
		expect(readableError(nameless, 'The action failed.').message).not.toBe('');
		const bare = Object.create(null);
		bare.error = bare;
		expect(() => readableError(bare)).not.toThrow();
	});

	it('survives a payload that cannot be written as JSON', () => {
		const loop = { message: 'Loop' };
		loop.self = loop;
		expect(readableError(loop)).toMatchObject({ message: 'Loop' });
		expect(readableError(loop).details).not.toBe('');
	});
});

describe('readableErrorText', () => {
	it('gives the whole error as a text to copy', () => {
		expect(readableErrorText(readableError(`Unable to paste: ${JSON.stringify(refused)}`))).toBe(
			[
				'Unable to paste',
				refused.message,
				refused.hint,
				'RENDER_CHANGED_PROGRAM',
				JSON.stringify(
					{ operation: 'authoringMutate', path: '', details: refused.details },
					null,
					2
				)
			].join('\n')
		);
		expect(readableErrorText(readableError('Plain text'))).toBe('Plain text');
	});
});
