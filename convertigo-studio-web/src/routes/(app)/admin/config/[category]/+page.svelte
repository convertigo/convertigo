<script>
	import { getAdminConfigDocHref } from '#lib/admin/AdminDocumentation.svelte.js';
	import Card from '#lib/admin/components/Card.svelte';
	import PropertyType from '#lib/admin/components/PropertyType.svelte';
	import SaveCancelButtons from '#lib/admin/components/SaveCancelButtons.svelte';
	import Configuration from '#lib/admin/Configuration.svelte.js';
	import AccordionGroup from '#lib/common/components/AccordionGroup.svelte';
	import AccordionSection from '#lib/common/components/AccordionSection.svelte';
	import AutoPlaceholder from '#lib/utils/AutoPlaceholder.svelte';
	import Ico from '#lib/utils/Ico.svelte';
	import { beforeNavigate, goto } from '$app/navigation';
	import { page } from '$app/state';
	import { guardUnsavedChanges } from '#lib/common/ServiceHelper.svelte.js';
	import { getContext, onDestroy, onMount } from 'svelte';
	import { fade } from 'svelte/transition';
	import RightPart from '../../RightPart.svelte';
	import Last from '../Last.svelte';

	let { categories, refresh, updateConfigurations, init } = $derived(Configuration);

	let selectedIndex = $derived(
		Math.max(
			0,
			categories.findIndex(({ name }) => name == page.params.category)
		)
	);
	let category = $derived(categories[selectedIndex] ?? {});
	let categoryDocHref = $derived(getAdminConfigDocHref(category?.name));
	let normalProperties = $derived(
		category.property?.filter(({ isAdvanced }) => isAdvanced != 'true') ?? []
	);
	let advancedProperties = $derived(
		category.property?.filter(({ isAdvanced }) => isAdvanced == 'true') ?? []
	);
	let hasNormalSystemOverride = $derived(normalProperties.some(hasSystemOverride));
	let hasAdvancedSystemOverride = $derived(advancedProperties.some(hasSystemOverride));

	RightPart.snippet = rightPart;
	onDestroy(() => {
		RightPart.snippet = undefined;
		Configuration.stop();
	});
	onMount(() => guardUnsavedChanges(() => hasChanges, modalYesNo));

	beforeNavigate(async (nav) => {
		if (nav.shallow && nav.type === 'goto') return;

		if (nav.type == 'goto') {
			return;
		}
		if (hasChanges) {
			nav.cancel();
			if (
				await modalYesNo.open({
					title: 'You have unsaved changes!',
					message: 'Are you sure you want to continue?'
				})
			) {
				refresh();
				goto(nav.to?.url ?? '');
			} else {
				return;
			}
		}
	});

	$effect(() => {
		Last.category = page.params.category ?? '_';
	});

	async function saveChanges(event) {
		const toSave = categories[selectedIndex]?.property
			?.filter(({ value, originalValue }) => value != originalValue)
			.map(({ name, value }) => ({
				'@_key': name,
				'@_value': value
			}));
		const confirmed = await modalYesNo.open({
			event,
			title: `Are you sure you want to save ${toSave.length} propert${toSave.length == 1 ? 'y' : 'ies'}?`
		});
		if (confirmed) {
			updateConfigurations(toSave);
		}
	}

	let hasChanges = $derived(
		categories[selectedIndex]?.property?.some(({ value, originalValue }) => value != originalValue)
	);

	let modalYesNo = getContext('modalYesNo');

	function hasSystemOverride(property) {
		return property?.systemPropertyOverride === true || property?.systemPropertyOverride == 'true';
	}
</script>

{#snippet rightPart()}
	<nav
		class="h-full w-full bg-surface-100-900 max-md:grid max-md:grid-cols-[repeat(auto-fit,minmax(9rem,1fr))] max-md:gap-1 md:layout-y-stretch-none md:w-52"
	>
		{#each categories as { name, displayName }, i (`${name ?? displayName ?? 'cat'}-${i}`)}
			{@const isSelected = i == selectedIndex}
			<a
				href="../{name ? name : '_'}/"
				aria-current={isSelected ? 'page' : undefined}
				class="rail-link"
			>
				{#if isSelected}
					<span class="absolute inset-0 rounded-sm bg-primary-100/70 dark:bg-primary-500/20"></span>
				{/if}
				<AutoPlaceholder loading={displayName == null}>
					<span
						class="z-10 w-full text-[14px] {isSelected
							? 'font-medium rail-active'
							: 'font-normal text-strong'}"
					>
						{displayName}
					</span>
				</AutoPlaceholder>
			</a>
		{/each}
	</nav>
{/snippet}

{#key selectedIndex}
	<div class="layout-y-stretch" in:fade>
		<Card title={category.displayName} docHref={categoryDocHref}>
			{#snippet cornerOption()}
				<SaveCancelButtons
					onSave={saveChanges}
					onCancel={refresh}
					changesPending={hasChanges}
					disabled={!init}
				/>
			{/snippet}

			<div class="config-properties layout-cols-2 w-full">
				{#each normalProperties as property (property.name ?? property.key ?? property)}
					<PropertyType
						{...property}
						bind:value={property.value}
						loading={property.description == null}
					/>
				{/each}
			</div>
			{#if hasNormalSystemOverride}
				<p class="config-legend">* will be reset at JVM restart</p>
			{/if}
		</Card>

		{#if advancedProperties.length > 0}
			<AccordionGroup
				collapsible
				bind:value={
					() => (Last.advanced ? ['advanced'] : []),
					(v) => {
						Last.advanced = v.length > 0;
					}
				}
			>
				<AccordionSection
					value="advanced"
					class="accordion-item"
					triggerClass="accordion-trigger"
					panelClass="accordion-panel"
					title="Advanced Properties"
				>
					{#snippet lead()}
						<Ico icon="mdi:star-three-points-outline" class="text-lg" />
					{/snippet}
					{#snippet panel()}
						<div class="config-properties layout-cols-2 w-full">
							{#each advancedProperties as property (property.name ?? property.key ?? property)}
								<PropertyType
									{...property}
									bind:value={property.value}
									loading={property.description == null}
								/>
							{/each}
						</div>
						{#if hasAdvancedSystemOverride}
							<p class="config-legend">* will be reset at JVM restart</p>
						{/if}
					{/snippet}
				</AccordionSection>
			</AccordionGroup>
		{/if}
	</div>
{/key}

<style lang="postcss">
	@reference "../../../../../app.css";

	.config-properties {
		position: relative;
		--config-separator-color: light-dark(var(--color-surface-400), var(--color-surface-600));
	}

	.config-legend {
		margin-top: calc(var(--spacing) * 2);
		font-size: 0.75rem;
		line-height: 1rem;
		color: light-dark(var(--color-surface-600), var(--color-surface-400));
	}

	@media (min-width: 1024px) {
		.config-properties::before {
			content: '';
			position: absolute;
			top: 0;
			bottom: 0;
			left: 50%;
			width: 1px;
			background-color: var(--config-separator-color);
			pointer-events: none;
		}
	}
</style>
