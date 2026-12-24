<script>
	import { loadMonaco } from './monaco.js';

	/**
	 * Two versions of a file, side by side, or one above the other in a narrow view: the lines that do not
	 * change are folded.
	 * @type {{ before: string, after: string, path?: string, theme?: string }}
	 */
	let { before, after, path = '', theme = 'vs-dark' } = $props();

	/** @param {HTMLElement} node */
	function compare(node) {
		const texts = { before, after };
		const file = path.replace(/\.svelte$/, '.html');
		let disposed = false;
		/** @type {any[]} */
		let made = [];
		void loadMonaco().then((Monaco) => {
			if (disposed) return;
			const language = Monaco.languages
				.getLanguages()
				.find((/** @type {any} */ { extensions }) =>
					extensions?.some((/** @type {string} */ extension) => file.endsWith(extension))
				)?.id;
			const original = Monaco.editor.createModel(texts.before, language);
			const modified = Monaco.editor.createModel(texts.after, language);
			const editor = Monaco.editor.createDiffEditor(node, {
				readOnly: true,
				automaticLayout: true,
				hideUnchangedRegions: { enabled: true },
				// a change of indentation is a change, as in YAML
				ignoreTrimWhitespace: false,
				minimap: { enabled: false },
				scrollBeyondLastLine: false,
				wordWrap: 'on'
			});
			editor.setModel({ original, modified });
			made = [editor, original, modified];
		});
		return () => {
			disposed = true;
			made.forEach((item) => item.dispose());
		};
	}

	$effect(() => {
		const name = theme;
		void loadMonaco().then((Monaco) => Monaco.editor.setTheme(name));
	});
</script>

<div class="studio-comparison" {@attach compare}></div>

<style>
	.studio-comparison {
		width: 100%;
		height: 100%;
		min-height: 0;
	}
</style>
