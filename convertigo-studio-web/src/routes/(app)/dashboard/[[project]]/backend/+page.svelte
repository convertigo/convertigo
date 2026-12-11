<script lang="ts">
	import Button from '#lib/admin/components/Button.svelte';
	import Card from '#lib/admin/components/Card.svelte';
	import RequestableExecution from '#lib/admin/components/RequestableExecution.svelte';
	import AccordionGroup from '#lib/common/components/AccordionGroup.svelte';
	import AccordionSection from '#lib/common/components/AccordionSection.svelte';
	import InputGroup from '#lib/common/components/InputGroup.svelte';
	import RichText from '#lib/common/components/RichText.svelte';
	import { commentSummary } from '#lib/common/docBlocks.js';
	import TestPlatform from '#lib/common/TestPlatform.svelte.js';
	import AutoPlaceholder from '#lib/utils/AutoPlaceholder.svelte';
	import Ico from '#lib/utils/Ico.svelte';
	import { flip } from 'svelte/animate';
	import { fly } from 'svelte/transition';
	import type { PageProps } from './$types';

	let { params }: PageProps = $props();
	let project = $derived.by(() => TestPlatform(params.project));

	let searchQuery = $state('');

	const modes = ['JSON', 'XML', 'BIN', 'CXML'];
	let mode = $state(modes[0]);

	const accessibilities = $state({
		Private: {
			accent: 'preset-filled-success-200-800',
			chip: 'preset-filled-success-50-950 odd:preset-filled-success-100-900',
			filterChip: 'preset-filled-success-100-900',
			soft: 'preset-outlined-success-50-950',
			tone: 'text-success-600-400',
			icon: 'mdi:lock',
			enabled: true
		},
		Hidden: {
			accent: 'preset-filled-warning-200-800',
			chip: 'preset-filled-warning-50-950 odd:preset-filled-warning-100-900',
			filterChip: 'preset-filled-warning-100-900',
			soft: 'preset-outlined-warning-50-950',
			tone: 'text-warning-600-400',
			icon: 'mdi:eye-off',
			enabled: true
		},
		Public: {
			accent: 'preset-filled-error-200-800',
			chip: 'preset-filled-error-50-950 odd:preset-filled-error-100-900',
			filterChip: 'preset-filled-error-100-900',
			soft: 'preset-outlined-error-50-950',
			tone: 'text-error-600-400',
			icon: 'mdi:lock-open-variant',
			enabled: true
		}
	});

	let parts = $derived.by(() => {
		if (!project) {
			return [];
		}
		const baseParts = [
			{
				name: 'Sequences',
				requestables: project.sequence ?? [],
				comment: 'high level requestables'
			},
			...(project.connector ?? []).map((connector) => ({
				name: connector.name,
				comment: connector.comment,
				// the default connector of the project, which a project may not have
				isDefault: connector.default == 'true',
				requestables: connector.transaction ?? []
			}))
		];
		const query = searchQuery.toLowerCase();
		return baseParts
			.map((part) => ({
				...part,
				requestables: part.requestables.filter(({ accessibility, name }) => {
					const status = accessibilities[accessibility];
					return status?.enabled && name?.toLowerCase().includes(query);
				})
			}))
			.filter((part) => part.requestables.length > 0);
	});
	let partsOpened = $state(['Sequences']);
	const [duration, y] = [200, -50];
	/** the chip of the default connector of the project and of the default transaction of a connector */
	const defaultChipClass =
		'shrink-0 rounded-full preset-filled-success-100-900 px-2 py-0.5 text-[10px] font-semibold tracking-wide uppercase text-success-700-300';
	const defaultTitles = {
		connector: 'Default connector: used when a request names none',
		transaction: 'Default transaction: run when a request names none'
	};
	const selectableTitleClass = 'text-sm font-semibold text-strong';
	const selectableSubtitleClass = 'text-xs text-surface-600-400';
	const selectableTextEvents = {
		onclick: stopSelectableTextToggle,
		ondblclick: stopSelectableTextToggle
	};

	function stopSelectableTextToggle(event: Event) {
		event.stopPropagation();
	}
</script>

<!-- the chip of the default connector of the project and of the default transaction of a connector, beside its name -->
{#snippet defaultChip(/** @type {string} */ title)}
	<span class={defaultChipClass} {title}>Default</span>
{/snippet}

{#snippet defaultConnectorChip()}
	{@render defaultChip(defaultTitles.connector)}
{/snippet}

<Card title={project?.name ?? null} cornerOptionClass="flex-1 min-w-[18rem] max-w-[72rem]">
	{#snippet cornerOption()}
		<InputGroup
			id="search"
			type="search"
			placeholder="Search requestable..."
			autofocus
			class="w-full"
			actionsClass="pr-1"
			icon="mdi:magnify"
			bind:value={searchQuery}
		>
			{#snippet actions()}
				{#each Object.entries(accessibilities) as [name, accessibility], idx (name)}
					<Button
						full={false}
						type="button"
						size={3}
						icon={accessibility.icon}
						class={`layout-x h-full gap-none rounded-none p-2 text-[11px] font-semibold tracking-wide uppercase transition-all duration-200 ${accessibility.filterChip} ${accessibility.tone} ${
							idx === 0 ? 'rounded-l' : ''
						} ${idx === 2 ? 'rounded-r' : ''} ${!accessibility.enabled ? 'opacity-50' : ''}`}
						title={`${accessibility.enabled ? 'Hide' : 'Show'} ${name} requestables`}
						ariaLabel={`${accessibility.enabled ? 'Hide' : 'Show'} ${name} requestables`}
						onclick={() => {
							accessibility.enabled = !accessibility.enabled;
						}}
					/>
				{/each}
			{/snippet}
		</InputGroup>
	{/snippet}
	<AutoPlaceholder loading={!project}>
		<RichText source={project?.comment} collapsible />
	</AutoPlaceholder>

	<AccordionGroup
		class="-mx-low"
		multiple
		value={searchQuery.length ? parts.map(({ name }) => name) : partsOpened}
		onValueChange={({ value }) => {
			if (!searchQuery.length) {
				partsOpened = value;
			}
		}}
	>
		{#each parts as part, partIdx (part.name)}
			{@const { name, requestables, comment, isDefault } = part}
			<div transition:fly={{ duration, y }}>
				<AccordionSection
					value={part.name}
					class="accordion-item"
					triggerClass="accordion-trigger"
					panelClass="accordion-panel"
					title={name}
					subtitle={commentSummary(comment)}
					count={requestables.length}
					titleAfter={isDefault ? defaultConnectorChip : undefined}
					titleClass={selectableTitleClass}
					subtitleClass={selectableSubtitleClass}
					selectableHeaderText
				>
					{#snippet panel()}
						<div class="space-y-3">
							{#if part.name !== 'Sequences' && comment}
								<RichText source={comment} collapsible />
							{/if}
							<AccordionGroup multiple>
								{#each requestables as requestable, requestableIdx (requestable.name)}
									{@const { name, accessibility, comment } = requestable}
									<div animate:flip={{ duration }} transition:fly={{ duration, y }}>
										<AccordionSection
											value={`${part.name}.${name}`}
											class="relative overflow-hidden rounded-xl border border-surface-200-800/40 bg-surface-50-950/60 shadow-sm shadow-surface-900/5 transition-surface data-[state=open]:border-surface-300-700"
											triggerClass="w-full rounded-xl px-0 py-0 text-left"
											panelClass="px-0 py-0 bg-transparent"
											selectableHeaderText
										>
											{#snippet control()}
												<div
													class="layout-x-stretch w-full rounded-xl px-3 py-3 transition-soft group-hover:bg-surface-100-900/70 group-data-[state=open]:bg-surface-100-900/60"
												>
													<span
														aria-hidden="true"
														class={`hidden w-1.5 shrink-0 rounded-full ${accessibilities[accessibility].accent} sm:block`}
													></span>
													<span
														class={`grid h-10 w-10 shrink-0 place-content-center rounded-full border border-surface-200-800/50 bg-surface-100-900 shadow-sm ${accessibilities[accessibility].chip}`}
													>
														<Ico
															icon={accessibilities[accessibility].icon}
															size={4}
															class={accessibilities[accessibility].tone}
														/>
													</span>
													<div class="layout-y-start-low min-w-0 flex-1 justify-center text-left">
														<span class="layout-x-low min-w-0 items-center">
															<span
																class="cursor-text text-sm leading-tight font-semibold text-strong select-text"
																{...selectableTextEvents}
															>
																{name}
															</span>
															{#if requestable.default == 'true'}
																{@render defaultChip(defaultTitles.transaction)}
															{/if}
														</span>
														{#if comment?.length}
															<span
																class="cursor-text truncate text-xs text-surface-600-400 transition-opacity duration-150 select-text group-data-[state=open]:opacity-70"
																{...selectableTextEvents}
															>
																{commentSummary(comment)}
															</span>
														{/if}
													</div>
												</div>
											{/snippet}
											{#snippet panel()}
												<!-- a sequence runs in a context of its own, removed at its end: sequences started together never wait for each other in the default context of the session; a transaction keeps the context of its connector -->
												<RequestableExecution
													projectName={project.name}
													requestable={parts[partIdx].requestables[requestableIdx]}
													kind={part.name == 'Sequences' ? 'sequence' : 'transaction'}
													connectorName={part.name == 'Sequences' ? '' : part.name}
													freshContext={part.name == 'Sequences'}
													bind:mode
													{modes}
													showComment={true}
													testcaseValue={`${part.name}.${requestableIdx}.testcases`}
													stickyActions={true}
													class="layout-y-stretch px-3 pt-3 pb-4"
												/>
											{/snippet}
										</AccordionSection>
									</div>
								{/each}
							</AccordionGroup>
						</div>
					{/snippet}
				</AccordionSection>
			</div>
		{/each}
	</AccordionGroup>
</Card>
