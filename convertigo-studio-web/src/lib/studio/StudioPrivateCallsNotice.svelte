<script>
	import Ico from '#lib/utils/Ico.svelte';

	/**
	 * The private requestables the application of the preview calls, in one sentence: each name selects its
	 * requestable in the tree, where its Accessibility is set.
	 * @type {{ notice: import('./frontendPrivateCalls').PrivateCallsNotice, onReveal?: (id: string) => void | Promise<void> }}
	 */
	let { notice, onReveal } = $props();
</script>

<p class="studio-private-calls" role="status" title={notice.hint}>
	<Ico icon="mdi:alert-outline" size={3.4} class="studio-private-calls__icon" />
	<span>
		{#each notice.names as name (name.requestable)}
			{name.before}{#if name.id}<button
					type="button"
					class="studio-private-calls__name"
					title={name.title}
					onclick={() => onReveal?.(name.id)}
				>
					{name.label}
				</button>{:else}<span title={name.title}>{name.label}</span>{/if}
		{/each}{#if notice.more}<span title={notice.moreTitle}>{notice.more}</span>{/if}{notice.text}
	</span>
</p>

<style>
	/* reads as the warnings of the editor */
	.studio-private-calls {
		display: flex;
		min-width: 0;
		align-items: flex-start;
		gap: 0.35rem;
		margin: 0;
		padding: 0 0.2rem;
		color: var(--color-warning-700-300);
		font-size: 0.75rem;
		line-height: 1.35;
		/* a long qualified name breaks rather than widen a narrow preview */
		overflow-wrap: anywhere;
	}

	.studio-private-calls :global(.studio-private-calls__icon) {
		flex: none;
		margin-top: 0.08rem;
	}

	.studio-private-calls__name {
		text-decoration: underline dotted;
		cursor: pointer;
	}
</style>
