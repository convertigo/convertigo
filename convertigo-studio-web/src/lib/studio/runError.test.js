import { expect, it } from 'vitest';
import { runError } from './runError.js';

const read = (/** @type {any} */ value) =>
	runError({ content: JSON.stringify(value), language: 'json' });

it('reads the step and the line of the error of a run', () => {
	expect(
		read({
			error: { code: 'SQL_ERROR', message: 'It failed.', path: 'rows', sourceLine: 6 }
		})
	).toEqual({ message: 'It failed.', step: 'rows', line: 6 });
});

it('tells nothing of an error without a line, of a result and of a text', () => {
	expect(read({ error: { message: 'It failed.', path: 'call:sql.query' } })).toBeNull();
	expect(read({ rows: [{ sourceLine: 6 }] })).toBeNull();
	expect(read(null)).toBeNull();
	expect(runError({ content: '"sourceLine" {', language: 'json' })).toBeNull();
	expect(runError({ content: '<error>"sourceLine"</error>', language: 'xml' })).toBeNull();
});
