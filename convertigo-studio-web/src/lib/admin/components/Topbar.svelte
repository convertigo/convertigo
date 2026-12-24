<script>
	import Button from '#lib/admin/components/Button.svelte';
	import PropertyType from '#lib/admin/components/PropertyType.svelte';
	import Instances from '#lib/admin/Instances.svelte.js';
	import Authentication from '#lib/common/Authentication.svelte.js';
	import LightSwitch from '#lib/common/components/LightSwitch.svelte';
	import { askGuards, refreshPage } from '#lib/common/ServiceHelper.svelte.js';
	import Time from '#lib/common/Time.svelte.js';
	import Ico from '#lib/utils/Ico.svelte';
	import { resolve } from '#lib/utils/route.js';
	import { page } from '$app/state';
	import { onMount, untrack } from 'svelte';
	import PagesRailToggle from './PagesRailToggle.svelte';

	let {
		showLeft = $bindable(),
		showDrawer = $bindable(),
		variant = 'app',
		title = undefined,
		hasSecondaryRail = false
	} = $props();
	let eclipseStudio = $state(false);
	let refreshing = $state(false);

	const computedTitle = $derived(
		title ??
			(variant === 'studio'
				? 'Convertigo Studio'
				: `Convertigo ${page.route.id?.includes('dashboard') ? 'Dashboard' : 'Admin Console'}`)
	);
	const leftOffsetClass = $derived.by(() => {
		if (variant === 'studio') return '';
		if (showLeft && hasSecondaryRail) {
			return 'md:w-92';
		}
		if (showLeft) {
			return 'md:w-40';
		}
		if (hasSecondaryRail) {
			return 'md:w-52';
		}
		return 'md:w-auto';
	});

	onMount(() => {
		const win = /** @type {any} */ (window);
		eclipseStudio = Boolean(win.java?.receiveFromJS);
	});

	$effect(() => {
		if (variant === 'studio' || !Authentication.authenticated) {
			return;
		}
		untrack(Instances.refresh);
	});

	/** Reloads the instances and the data of the displayed page, keeping its values meanwhile. */
	async function refresh() {
		refreshing = true;
		try {
			await refreshPage(() => Authentication.authenticated && Instances.refresh(true));
		} finally {
			refreshing = false;
		}
	}

	const instanceOptions = $derived(Instances.options);
	/** the instance shown by the selector, while the page may refuse to leave the current one */
	let instanceChoice = $derived(Instances.current);

	/** Another instance mounts the page again: its unsaved changes are asked first. */
	async function chooseInstance(value) {
		instanceChoice = value;
		if (value !== Instances.current && (await askGuards())) {
			Instances.current = value;
		}
		instanceChoice = Instances.current;
	}

	const isDashboardRoute = $derived(page.route.id?.includes('dashboard') ?? false);
	const dashboardLoginHref = $derived.by(() => {
		const redirect = encodeURIComponent(page.url.pathname + page.url.search + page.url.hash);
		return `${resolve('/login/')}${redirect ? `?redirect=${redirect}` : ''}`;
	});
</script>

<header
	class="sticky top-0 z-20 grid grid-cols-[auto_1fr_auto] items-center border-b border-color bg-surface-100-900 shadow-sm/10 shadow-surface-900-100 backdrop-blur-md"
>
	{#if variant === 'studio'}
		<section class="layout-x pl-5">
			<Ico icon="convertigo:logo" alt="logo convertigo" size={7} />
			<h1 class="font-medium">{computedTitle}</h1>
		</section>

		<section class="layout-x-p py-low!">
			<a class="button-primary h-fit! py-none px-low text-sm" href="../admin/">Admin console</a>
			{#if Time.isSameTime}
				<span class="monitor-time">{Time.browserTime}</span>
			{:else}
				<span class="monitor-time max-md:hidden">you {Time.browserTime}</span>
				<span class="monitor-time">server {Time.serverTime} {Time.serverTimezoneLabel}</span>
			{/if}
			{#if !eclipseStudio}
				<LightSwitch />
			{/if}
		</section>
	{:else}
		<section class="layout-x pl-2 md:pl-5 {leftOffsetClass}">
			<PagesRailToggle class="md:hidden" bind:state={showDrawer} />
			<PagesRailToggle class="max-md:hidden" bind:state={showLeft} />
		</section>

		<section class="layout-x justify-center text-primary-500 md:justify-start md:pl-3">
			<Ico icon="convertigo:logo" alt="logo convertigo" size={7} />
			<h2 class="font-medium max-md:hidden">{computedTitle}</h2>
		</section>

		<section class="layout-x-p py-low!">
			<a
				href="https://github.com/convertigo/convertigo"
				target="_blank"
				class="layout-x-low max-md:hidden"
			>
				<p class="font-medium">Star us on</p>
				<Ico icon="mdi:github" size={8} />
			</a>
			{#if isDashboardRoute && !Authentication.authenticated}
				<Button
					href={dashboardLoginHref}
					icon="mdi:login-variant"
					label="Log in"
					full={false}
					class="button-secondary text-sm"
					title="Authenticate to access hidden and private objects"
				/>
			{/if}
			{#if Authentication.authenticated && Instances.storeMode === 'redis' && ((Instances.current ?? '').trim() || Instances.instances.length)}
				<div class="layout-x-low max-md:hidden">
					<span class="text-xs font-medium opacity-70">Instance</span>
					<div class="layout-y-stretch-none">
						<PropertyType
							type="combo"
							multiple={false}
							fit
							item={instanceOptions}
							disabled={Instances.loading}
							class="select h-fit! input-common w-48 px-2 py-none text-sm lg:w-64 xl:w-80 2xl:w-100"
							bind:value={() => instanceChoice, chooseInstance}
							aria-label="Target pod"
						/>
						{#if Instances.activeName}
							<span
								class="truncate text-xs"
								title={`Current pod: ${Instances.activeName}`}
								aria-live="polite"
							>
								Current: {Instances.activeName}
							</span>
						{/if}
					</div>
				</div>
			{/if}
			<Button
				icon="mdi:refresh"
				full={false}
				disabled={refreshing}
				cls="button-ico-primary h-fit! px-2 py-none"
				title="Refresh this page"
				ariaLabel="Refresh this page"
				onclick={refresh}
			/>
			{#if Time.isSameTime}
				<span class="monitor-time">{Time.browserTime}</span>
			{:else}
				<span class="monitor-time max-md:hidden">you {Time.browserTime}</span>
				<span class="monitor-time">server {Time.serverTime} {Time.serverTimezoneLabel}</span>
			{/if}
			{#if !eclipseStudio}
				<LightSwitch />
			{/if}
		</section>
	{/if}
</header>

<style lang="postcss">
	@reference "../../../app.css";

	.monitor-time {
		@apply p-1 font-mono text-xs text-nowrap;
	}
</style>
