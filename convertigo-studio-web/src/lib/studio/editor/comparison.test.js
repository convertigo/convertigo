import { expect, it } from 'vitest';
import { comparedTexts } from './comparison.js';

it('gives the two texts of a file compared with all its lines', () => {
	const diff = [
		'diff --git a/P/a.js b/P/a.js',
		'--- a/P/a.js',
		'+++ b/P/a.js',
		'@@ -1,3 +1,3 @@',
		' one',
		'-two',
		'+2',
		' ',
		'+--- three',
		'\\ No newline at end of file',
		''
	].join('\n');
	expect(comparedTexts(diff)).toEqual({ before: 'one\ntwo\n', after: 'one\n2\n\n--- three' });
});

it('gives a side without text for a file added or removed, and nothing for one without lines', () => {
	expect(comparedTexts('--- /dev/null\n+++ b/a\n@@ -0,0 +1 @@\n+one\n')).toEqual({
		before: '',
		after: 'one'
	});
	expect(comparedTexts('Binary files a/a.png and b/a.png differ\n')).toBeNull();
	expect(comparedTexts('')).toBeNull();
});
