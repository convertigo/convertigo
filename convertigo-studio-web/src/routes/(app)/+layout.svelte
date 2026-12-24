<script>
	import { Dialog, Portal } from '@skeletonlabs/skeleton-svelte';
	import PagesRailToggle from '#lib/admin/components/PagesRailToggle.svelte';
	import Topbar from '#lib/admin/components/Topbar.svelte';
	import partsAdmin from '#lib/admin/PagesRail.svelte.js';
	import PagesRail from '#lib/common/components/PagesRail.svelte';
	import partsDashboard from '#lib/dashboard/PagesRail.svelte.js';
	import { browser } from '$app/env';
	import { page } from '$app/state';
	import { fade, slide } from 'svelte/transition';
	import RightPart from './admin/RightPart.svelte';

	/** @type {{children?: import('svelte').Snippet}} */
	let { children } = $props();

	let parts = $derived(
		page.route?.id?.startsWith('/(app)/admin') ? partsAdmin.parts : partsDashboard.parts
	);
	let areaTitle = $derived(
		`Convertigo ${page.route?.id?.startsWith('/(app)/admin') ? 'Admin Console' : 'Dashboard'}`
	);
	/** the page, what it shows, then the console: the tabs of a browser cut the end */
	let title = $derived(
		[
			page.params.project ?? page.params.database,
			parts[0].findLast(({ page: path }) => page.route?.id?.startsWith(path))?.title,
			areaTitle
		]
			.filter(Boolean)
			.join(' - ')
	);
	let rightPartSnippet = $derived(RightPart.snippet);
	let hasSecondaryRail = $derived(Boolean(rightPartSnippet));
	let showLeft = $state(true);
	let showDrawer = $state(false);
</script>

<svelte:head>
	{#if page.route?.id != '/(app)/javascript-debugger'}<title>{title}</title>{/if}
</svelte:head>

<Dialog open={showDrawer} onOpenChange={(e) => (showDrawer = e.open)}>
	<Dialog.Trigger class="hidden" />
	<Portal>
		<Dialog.Backdrop class="fixed inset-0 z-30 bg-surface-50-950/30 backdrop-blur-sm" />
		<Dialog.Positioner class="fixed inset-0 z-30 layout-x-stretch-none justify-start">
			<Dialog.Content
				class="h-full max-h-screen w-40 max-w-[85vw] -translate-x-full overflow-y-auto border-r border-color bg-surface-100-900 p-0 transition-transform duration-200 data-[state=open]:translate-x-0"
			>
				<PagesRailToggle bind:state={showDrawer} class="h-fit! w-fit! px-5 py-low" />
				<PagesRail {parts} />
			</Dialog.Content>
		</Dialog.Positioner>
	</Portal>
</Dialog>

<div class="layout-y-stretch-none min-h-screen" class:blur-xs={!browser}>
	<Topbar bind:showLeft bind:showDrawer {hasSecondaryRail} />

	<div class="layout-y-stretch grow gap-0! md:layout-x-stretch">
		{#if showLeft}
			<aside class="shrink-0 max-md:hidden" transition:slide={{ axis: 'x' }}>
				<PagesRail {parts} />
			</aside>
		{/if}
		{#if hasSecondaryRail}
			<aside
				class="w-full shrink-0 border-b border-color bg-surface-100-900 md:w-auto md:border-r md:border-b-0"
				transition:slide={{ axis: window?.matchMedia('(min-width: 768px)').matches ? 'x' : 'y' }}
			>
				{@render rightPartSnippet?.()}
			</aside>
		{/if}
		{#key page.route.id}
			<main class="relative min-h-full w-full min-w-0 grow py px" in:fade>
				{@render children?.()}
			</main>
		{/key}
	</div>
</div>
