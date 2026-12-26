<script>
	import StudioIconButton from './StudioIconButton.svelte';

	/**
	 * A list of the Properties view, told by the names of its items: its text is what a reader has to decode.
	 * A click opens the editor of its rows.
	 * @type {{
	 *  names: string[],
	 *  label: string,
	 *  open?: boolean,
	 *  onOpen: () => void,
	 *  buttons?: { icon: string, title: string, active?: boolean, ariaExpanded?: boolean, disabled?: boolean, onclick: () => void }[]
	 * }}
	 */
	let { names, label, open = false, onOpen, buttons = [] } = $props();

	const SHOWN = 12;
	let left = $derived(names.length - SHOWN);
</script>

<div class="studio-list">
	<button
		type="button"
		class="studio-list__items"
		aria-label={`Edit the list ${label}: ${names.join(', ') || 'no item'}`}
		aria-expanded={open}
		onclick={onOpen}
	>
		{#each names.slice(0, SHOWN) as name, index (index)}
			<span class="studio-list__item">{name}</span>
		{:else}
			<span class="studio-list__none">No item: click to add one</span>
		{/each}
		{#if left > 0}
			<span class="studio-list__none">and {left} more</span>
		{/if}
	</button>
	<div class="studio-list__buttons">
		{#each buttons as button (button.title)}
			<StudioIconButton
				icon={button.icon}
				size="xs"
				title={button.title}
				ariaLabel={button.title}
				active={button.active}
				aria-expanded={button.ariaExpanded}
				disabled={button.disabled}
				onclick={button.onclick}
			/>
		{/each}
	</div>
</div>

<style>
	.studio-list {
		display: flex;
		min-width: 0;
		align-items: center;
		gap: 0.35rem;
	}

	.studio-list__items {
		display: flex;
		min-width: 0;
		min-height: 2rem;
		flex: 1 1 auto;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.25rem;
		border: 1px solid var(--color-surface-200-800);
		border-radius: var(--radius-base);
		background: var(--color-surface-100-900);
		padding: 0.3rem 0.4rem;
		cursor: pointer;
		text-align: start;
	}

	.studio-list__items:hover,
	.studio-list__items:focus-visible {
		border-color: var(--color-primary-500);
	}

	.studio-list__item {
		overflow: hidden;
		max-width: 100%;
		border-radius: var(--radius-base);
		background: var(--color-surface-200-800);
		padding: 0.1rem 0.4rem;
		font-size: 0.75rem;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.studio-list__none {
		color: var(--studio-text-idle, var(--color-surface-600-400));
		font-size: 0.75rem;
	}

	.studio-list__buttons {
		display: flex;
		flex: none;
		gap: 0.15rem;
	}
</style>
