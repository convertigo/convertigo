<script>
	import { usagesBySource } from './renameUsages.js';

	/**
	 * What names a renamed object in the pages and the Flows of its project: the rename changes them all, or
	 * none when a usage is not sure.
	 * @type {{
	 *   usages: import('./renameUsages.js').RenameUsages,
	 *   name: string,
	 *   onAnswer: (renamed: boolean) => void
	 * }}
	 */
	let { usages, name, onAnswer } = $props();

	let refused = $derived(usages.unsure.length > 0);
	let shown = $derived(usagesBySource(refused ? usages.unsure : usages.change));
	let kept = $derived(usagesBySource(usages.other));

	/** @param {HTMLButtonElement} node */
	function focus(node) {
		node.focus();
	}
</script>

{#snippet sources(/** @type {ReturnType<typeof usagesBySource>} */ list)}
	<ul class="studio-rename-usages__list">
		{#each list as source (source.file)}
			<li title={source.file}>
				<strong>{source.label}</strong>
				{#each source.lines as { line, text } (line)}
					<code>{line}: {text}</code>
				{/each}
			</li>
		{/each}
	</ul>
{/snippet}

<div class="studio-rename-usages layout-y-stretch-low">
	<p>
		{#if refused}
			Nothing says whether '{name}' is this field in these places. Change the name there first, then
			rename the field.
		{:else}
			Data already saved does not change. These places change with it at once; what you have not
			saved yet still needs a Save.
		{/if}
	</p>
	{@render sources(shown)}
	{#if kept.length}
		<details>
			<summary>Other things also named '{name}', which this rename leaves as they are</summary>
			{@render sources(kept)}
		</details>
	{/if}
	<footer class="layout-x-end-low">
		<button type="button" class="button-secondary" use:focus onclick={() => onAnswer(false)}>
			{refused ? 'Close' : 'Cancel'}
		</button>
		{#if !refused}
			<button type="button" class="button-primary" onclick={() => onAnswer(true)}>
				Rename everywhere
			</button>
		{/if}
	</footer>
</div>

<style>
	.studio-rename-usages {
		font-size: 0.78rem;
	}

	.studio-rename-usages__list {
		display: grid;
		max-height: 40vh;
		gap: 0.5rem;
		overflow: auto;
		border: 1px solid var(--color-surface-200-800);
		border-radius: var(--radius-base);
		padding: 0.5rem 0.65rem;
	}

	.studio-rename-usages__list code {
		display: block;
		overflow: hidden;
		color: var(--color-surface-500-400);
		font-size: 0.7rem;
		text-overflow: ellipsis;
		white-space: nowrap;
	}
</style>
