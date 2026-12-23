<script>
	import {
		additionPlace,
		additionsByHand,
		additionsBySource,
		sureAdditions
	} from './fieldAdditions.js';
	import { usagesBySource } from './renameUsages.js';

	/**
	 * The lines that add a field to the Flows of its project beside another field, before they are written: the
	 * sure ones are checked, the others say why they are not.
	 * @type {{
	 *   additions: import('./fieldAdditions.js').FieldAdditions,
	 *   busy?: boolean,
	 *   onLike: (field: string) => void | Promise<void>,
	 *   onAnswer: (changes: string[] | null) => void
	 * }}
	 */
	let { additions, busy = false, onLike, onAnswer } = $props();

	let sources = $derived(additionsBySource(additions.changes));
	let byHand = $derived(usagesBySource(additionsByHand(additions.changes)));
	let rules = $derived(usagesBySource(additions.rules));
	let whole = $derived(usagesBySource(additions.whole));
	let chosen = $derived(sureAdditions(additions.changes));

	/** @param {string} id */
	function toggle(id) {
		chosen = chosen.includes(id) ? chosen.filter((one) => one !== id) : [...chosen, id];
	}

	/**
	 * A refused field gives the list back the one whose lines are shown.
	 * @param {Event & { currentTarget: HTMLSelectElement }} event
	 */
	async function changeLike(event) {
		const select = event.currentTarget;
		await onLike(select.value);
		select.value = additions.like;
	}

	/** @param {HTMLElement} node */
	function focus(node) {
		node.focus();
	}
</script>

{#snippet notes(/** @type {ReturnType<typeof usagesBySource>} */ list)}
	<ul class="studio-field-additions__notes">
		{#each list as source (source.file)}
			<li title={source.file}>
				<strong>{source.label}</strong>
				{#each source.lines as { line, text } (line)}
					<code title={text}>{line}: {text}</code>
				{/each}
			</li>
		{/each}
	</ul>
{/snippet}

<div class="studio-field-additions layout-y-stretch-low">
	<label class="studio-field-additions__like">
		<span>Like which field?</span>
		<select
			class="input-common"
			value={additions.like}
			disabled={busy}
			use:focus
			onchange={changeLike}
		>
			{#each additions.fields ?? [] as name (name)}
				<option value={name}>{name}</option>
			{/each}
		</select>
	</label>
	{#if sources.length}
		<p>
			Each line is written at once, just after the one of '{additions.like}'; a Flow you have not
			saved yet still needs a Save. One Undo removes them all.
		</p>
		<ul class="studio-field-additions__list">
			{#each sources as source (source.file)}
				<li title={source.file}>
					<strong>{source.label}</strong>
					{#each source.changes as change (change.id)}
						<label class="studio-field-additions__change">
							<input
								type="checkbox"
								checked={chosen.includes(change.id)}
								disabled={busy}
								onchange={() => toggle(change.id)}
							/>
							<span>
								<span>{additionPlace(change)}</span>
								{#each change.lines as { line, like, text }, index (index)}
									<code title={`After line ${line}: ${like}`}>{line}: + {text}</code>
								{/each}
								{#if !change.sure}
									<em>Not sure: {change.reason}</em>
								{/if}
							</span>
						</label>
					{/each}
				</li>
			{/each}
		</ul>
	{:else}
		<p>
			Nothing to add{byHand.length
				? ' by itself: see the places to look at by hand.'
				: `: no Flow has '${additions.like}' without '${additions.field}' beside it.`}
		</p>
	{/if}
	{#if rules.length}
		<div class="studio-field-additions__rules">
			<p>
				Checks and uses of '{additions.like}', not copied. Add yours if '{additions.field}' needs
				some:
			</p>
			{@render notes(rules)}
		</div>
	{/if}
	{#if byHand.length}
		<details>
			<summary>To look at by hand</summary>
			{@render notes(byHand)}
		</details>
	{/if}
	{#if whole.length}
		<details>
			<summary>Nothing to add: the whole record goes there</summary>
			{@render notes(whole)}
		</details>
	{/if}
	<footer class="layout-x-end-low">
		<button type="button" class="button-secondary" onclick={() => onAnswer(null)}>
			{sources.length ? 'Cancel' : 'Close'}
		</button>
		{#if sources.length}
			<button
				type="button"
				class="button-primary"
				disabled={busy || !chosen.length}
				onclick={() => onAnswer(chosen)}
			>
				Add
			</button>
		{/if}
	</footer>
</div>

<style>
	.studio-field-additions {
		font-size: 0.78rem;
	}

	.studio-field-additions__like {
		display: flex;
		align-items: center;
		gap: 0.5rem;
	}

	.studio-field-additions__like select {
		width: auto;
	}

	.studio-field-additions__list,
	.studio-field-additions__notes {
		display: grid;
		gap: 0.5rem;
		overflow: auto;
		border: 1px solid var(--color-surface-200-800);
		border-radius: var(--radius-base);
		padding: 0.5rem 0.65rem;
	}

	.studio-field-additions__list {
		max-height: 40vh;
	}

	.studio-field-additions__notes {
		max-height: 16vh;
	}

	.studio-field-additions__change {
		display: grid;
		grid-template-columns: auto minmax(0, 1fr);
		gap: 0.5rem;
		padding-top: 0.25rem;
	}

	.studio-field-additions code {
		display: block;
		overflow: hidden;
		color: var(--color-surface-500-400);
		font-size: 0.7rem;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.studio-field-additions__change code {
		color: inherit;
	}

	.studio-field-additions em {
		color: var(--color-warning-700-300);
		font-style: normal;
	}
</style>
