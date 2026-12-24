import { describe, expect, it } from 'vitest';
import { awaitsFilteredLines, toServerFilter } from './logFilter.js';

describe('toServerFilter', () => {
	it('keeps the filters of a column together when several columns are filtered', () => {
		expect(
			toServerFilter({
				Level: [{ mode: 'level', levels: ['ERROR', 'warn'] }],
				Message: [
					{ mode: 'includes', value: 'Timeout' },
					{ mode: 'startsWith', value: 'Job', sensitive: true, not: true }
				],
				Thread: [{ mode: 'equals', value: 'main' }]
			})
		).toBe(
			'(level == "ERROR" or level == "WARN")' +
				' and (message.toLowerCase().includes("timeout") or !message.startsWith("Job"))' +
				' and thread.toLowerCase() == "main"'
		);
	});

	it('ignores the dates, which have their own fields, and the empty filters', () => {
		expect(
			toServerFilter({
				DateTime: [{ mode: 'range', start: '2026-12-23' }],
				Message: [{ mode: 'includes', value: '' }],
				Level: [{ mode: 'level', levels: ['INFO'] }]
			})
		).toBe('level == "INFO"');
		expect(toServerFilter({})).toBe('');
	});

	it('writes any text as a value of the expression', () => {
		expect(
			toServerFilter({
				Message: [{ mode: 'includes', value: 'l\'erreur "C:\\temp"\nsuite', sensitive: true }]
			})
		).toBe('message.includes("l\'erreur \\"C:\\\\temp\\"\\nsuite")');
	});

	it('keeps Delta on the client when copying filters to the server', () => {
		const Delta = [{ mode: 'equals', value: '0ms' }];
		expect(toServerFilter({ Delta })).toBe('');
		expect(toServerFilter({ Delta, Level: [{ mode: 'level', levels: ['INFO'] }] })).toBe(
			'level == "INFO"'
		);
	});

	it('keeps the operators of the server out of the texts', () => {
		const filter = toServerFilter({ Message: [{ mode: 'equals', value: 'stop and go or wait' }] });
		expect(filter).toBe('message.toLowerCase() == "stop\\u0020and go\\u0020or wait"');
		expect(JSON.parse(filter.slice(filter.indexOf('"')))).toBe('stop and go or wait');
	});

	it('does not copy the disabled filters', () => {
		expect(
			toServerFilter({
				Level: [{ mode: 'level', levels: ['ERROR'], disabled: true }],
				Message: [
					{ mode: 'includes', value: 'one' },
					{ mode: 'includes', value: 'two', disabled: true }
				]
			})
		).toBe('message.toLowerCase().includes("one")');
	});
});

describe('awaitsFilteredLines', () => {
	const result = (filteredRows, others = {}) => ({
		active: true,
		canceled: false,
		filteredRows,
		...others
	});

	it('goes on while the filters hide the lines received', () => {
		expect(awaitsFilteredLines(result(0), 0, 0)).toBe(true);
		expect(awaitsFilteredLines(result(30), 30, 29)).toBe(true);
	});

	it('leaves it to the list when its rows change', () => {
		expect(awaitsFilteredLines(result(31), 30, 29)).toBe(false);
	});

	it('waits while older rows are read', () => {
		expect(awaitsFilteredLines(result(300), 300, 120)).toBe(false);
	});

	it('does nothing without a filter or for a filtering that was replaced', () => {
		expect(awaitsFilteredLines(result(30, { active: false }), 30, 29)).toBe(false);
		expect(awaitsFilteredLines(result(30, { canceled: true }), 30, 29)).toBe(false);
		expect(awaitsFilteredLines(undefined, 30, 29)).toBe(false);
	});
});
