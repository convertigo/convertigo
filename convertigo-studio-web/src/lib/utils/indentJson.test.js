import { expect, it } from 'vitest';
import { indentJson } from './indentJson';

it('indents a JSON answer written on one line', () => {
	expect(indentJson('{"count":1,"rows":[{"day":"2026-12-24"}]}')).toBe(
		'{\n  "count": 1,\n  "rows": [\n    {\n      "day": "2026-12-24"\n    }\n  ]\n}'
	);
});

it('leaves an answer it would change', () => {
	for (const content of [
		'{"id":12345678901234567890}',
		'{"a":1,"a":2}',
		'Loading ...',
		'{\n "a": 1\n}'
	]) {
		expect(indentJson(content)).toBe(content);
	}
});
