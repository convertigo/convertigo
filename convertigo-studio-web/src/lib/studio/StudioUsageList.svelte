<script>
	import AutoSvg from '#lib/utils/AutoSvg.svelte';
	import Ico from '#lib/utils/Ico.svelte';
	import { getUrl } from '#lib/utils/service.js';
	import { usagesByHolder } from './renameUsages.js';

	/**
	 * The lines that use an object of the data model: each opens its source at this line, and the Flow or the
	 * object that holds them is selected in the tree. A doubtful line is told as such.
	 * @type {{
	 *   name: string,
	 *   usages?: import('./renameUsages.js').ObjectUsage[],
	 *   others?: import('./renameUsages.js').ObjectUsage[],
	 *   searched?: boolean,
	 *   onSelect?: (id: string) => void,
	 *   onSelectFile?: (id: string, line: number) => void
	 * }}
	 */
	let { name, usages = [], others = [], searched = true, onSelect, onSelectFile } = $props();
</script>

{#snippet holders(/** @type {ReturnType<typeof usagesByHolder>} */ list)}
	{#each list as holder (holder.key)}
		<button
			type="button"
			class="studio-usages__row studio-usages__row--holder"
			onclick={() =>
				holder.object
					? onSelect?.(holder.object.id)
					: onSelectFile?.(holder.id, holder.lines[0]?.line ?? 1)}
		>
			{#if holder.object}
				<AutoSvg class="h-4 w-4" fill="currentColor" src="{getUrl()}{holder.object.icon}" alt="" />
			{:else}
				<Ico icon="mdi:file-code-outline" size={4} />
			{/if}
			<span>{holder.label}</span>
		</button>
		{#each holder.lines as usage (usage.line)}
			<button
				type="button"
				class="studio-usages__row"
				title="Open line {usage.line} of {usage.file}"
				onclick={() => onSelectFile?.(usage.id, usage.line ?? 1)}
			>
				<small>{usage.line}</small>
				<code>{usage.text}</code>
				{#if usage.sure === false}
					<em title="Nothing proves that this line uses '{name}'.">not sure</em>
				{/if}
			</button>
		{/each}
	{/each}
{/snippet}

{#if !searched}
	<p>The Studio does not search what uses this kind of object.</p>
{:else if !usages.length}
	<p>No use of it was found in this project.</p>
{/if}
{@render holders(usagesByHolder(usages))}
{#if others.length}
	<details>
		<summary>Other things also named '{name}'</summary>
		{@render holders(usagesByHolder(others))}
	</details>
{/if}

<style>
	p,
	summary {
		margin: 0;
		color: var(--studio-text-idle);
		padding: 0.2rem 0.85rem;
		font-size: 0.75rem;
	}

	.studio-usages__row {
		display: flex;
		width: 100%;
		min-width: 0;
		align-items: center;
		gap: 0.35rem;
		border: 0;
		background: transparent;
		color: var(--studio-text);
		padding: 0.15rem 0.85rem 0.15rem 1.9rem;
		font-size: 0.78rem;
		text-align: left;
	}

	.studio-usages__row--holder {
		padding-left: 0.85rem;
		font-weight: 600;
	}

	.studio-usages__row:hover {
		background: var(--studio-hover-bg);
	}

	.studio-usages__row small,
	.studio-usages__row em {
		flex: none;
		color: var(--studio-text-idle);
		font-size: 0.7rem;
	}

	.studio-usages__row code {
		overflow: hidden;
		font-size: 0.7rem;
		text-overflow: ellipsis;
		white-space: nowrap;
	}
</style>
