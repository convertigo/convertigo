<script>
	import Ico from '#lib/utils/Ico.svelte';
	import { PROBLEM_ICONS, PROBLEM_LABELS, problemsOf } from './problems.js';

	/**
	 * Diagnostics of the selected object, above its properties.
	 * @type {{ diagnostics?: any[], properties?: any[] }}
	 *  properties: the rows of the Properties panel, which name a property a problem is about
	 */
	let { diagnostics = [], properties = [] } = $props();

	let problems = $derived(problemsOf(diagnostics));

	/**
	 * @param {string} name
	 * @returns {string} the name the Properties panel shows for a property
	 */
	function propertyLabel(name) {
		const row = properties.find((property) => property?.name === name);
		return String(row?.displayName ?? name);
	}
</script>

{#if problems.length}
	<section class="studio-problems" aria-label="Diagnostics">
		{#each problems as problem, index (index)}
			<div
				class={[
					'studio-problems__item',
					{
						'studio-problems__item--error': problem.severity === 'error',
						'studio-problems__item--warning': problem.severity === 'warning',
						'studio-problems__item--info': problem.severity === 'info'
					}
				]}
				data-problem={problem.severity}
			>
				<span class="studio-problems__icon">
					<Ico icon={PROBLEM_ICONS[problem.severity]} size={3.6} />
				</span>
				<div class="studio-problems__text">
					<p>
						<strong>
							{PROBLEM_LABELS[problem.severity]}{problem.property
								? ` on ${propertyLabel(problem.property)}`
								: ''}{problem.line ? `, line ${problem.line}` : ''}:
						</strong>
						{problem.message}
					</p>
					{#if problem.hint}
						<p class="studio-problems__hint">{problem.hint}</p>
					{/if}
				</div>
			</div>
		{/each}
	</section>
{/if}

<style>
	.studio-problems {
		display: grid;
		gap: 0.35rem;
		margin: 0.4rem 0.5rem 0.6rem;
		font-size: 0.76rem;
	}

	.studio-problems__item {
		display: grid;
		grid-template-columns: auto minmax(0, 1fr);
		align-items: start;
		gap: 0.4rem;
		border: 1px solid;
		border-radius: 0.45rem;
		padding: 0.45rem 0.6rem;
	}

	.studio-problems__item--error {
		border-color: color-mix(in oklab, var(--color-error-500) 45%, transparent);
		background: color-mix(in oklab, var(--color-error-500) 8%, transparent);
	}

	.studio-problems__item--warning {
		border-color: color-mix(in oklab, var(--color-warning-500) 55%, transparent);
		background: color-mix(in oklab, var(--color-warning-500) 8%, transparent);
	}

	.studio-problems__item--info {
		border-color: color-mix(in oklab, currentColor 25%, transparent);
		background: color-mix(in oklab, currentColor 5%, transparent);
	}

	.studio-problems__item--error .studio-problems__icon {
		color: var(--color-error-500);
	}

	.studio-problems__item--warning .studio-problems__icon {
		color: var(--color-warning-500);
	}

	.studio-problems__text {
		display: grid;
		gap: 0.2rem;
		min-width: 0;
		overflow-wrap: anywhere;
	}

	.studio-problems__hint {
		opacity: 0.8;
	}
</style>
