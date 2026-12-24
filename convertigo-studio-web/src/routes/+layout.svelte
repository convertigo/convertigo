<script>
	import '../app.css';
	import { Toast } from '@skeletonlabs/skeleton-svelte';
	import ActionBar from '#lib/admin/components/ActionBar.svelte';
	import Button from '#lib/admin/components/Button.svelte';
	import Card from '#lib/admin/components/Card.svelte';
	import Instances from '#lib/admin/Instances.svelte.js';
	import Authentication from '#lib/common/Authentication.svelte.js';
	import AuthenticationProgress from '#lib/common/components/AuthenticationProgress.svelte';
	import ModalDynamic from '#lib/common/components/ModalDynamic.svelte';
	import ModalYesNo from '#lib/common/components/ModalYesNo.svelte';
	import ReadableError from '#lib/common/components/ReadableError.svelte';
	import Light from '#lib/common/Light.svelte.js';
	import ServerConnection from '#lib/common/ServerConnection.svelte.js';
	import Ico from '#lib/utils/Ico.svelte';
	import { resolve } from '#lib/utils/route.js';
	import { setModalAlert, toaster } from '#lib/utils/service.js';
	import { browser } from '$app/env';
	import { afterNavigate, goto } from '$app/navigation';
	import { asset } from '$app/paths';
	import { page } from '$app/state';
	import { getContext, onMount, setContext } from 'svelte';
	import { slide } from 'svelte/transition';

	/** @type {{children?: import('svelte').Snippet}} */
	let { children } = $props();

	let modalYesNo = $state();

	// last unreachable instance report: the banner keeps showing it while it slides out, after
	// Instances.unreachable is cleared (reading a cleared report there would break the update)
	let lastUnreachable = null;
	let unreachable = $derived.by(() => (lastUnreachable = Instances.unreachable ?? lastUnreachable));
	let authBootstrapped = $state(false);
	let authRun = 0;

	setContext('modalYesNo', {
		open: async (...props) => await modalYesNo.open(...props)
	});

	let modalAlert = $state();
	setContext('modalAlert', {
		open: async (...params) => await modalAlert.open(...params)
	});
	setModalAlert(getContext('modalAlert'));

	async function syncAuthentication() {
		const run = ++authRun;
		if (page.route.id == '/(root)/logout') {
			authBootstrapped = true;
			return;
		}
		var authToken = page.url.hash.match(new RegExp('#authToken=(.*)'));

		if (authToken != null) {
			await Authentication.loginWithToken(authToken[1]);
		} else {
			await Authentication.checkAuthentication();
		}
		const routeId = page.route.id;
		const isLoginRoute = routeId == '/(root)/login';
		const isRootRoute = routeId == null || routeId == '/(root)';
		const isAdminRoute = page.url.pathname.startsWith(resolve('/admin/'));
		const defaultAdminPage = Authentication.defaultAdminPage
			? resolve(/** @type {any} */ (Authentication.defaultAdminPage))
			: null;
		if (isRootRoute) {
			if (Authentication.canAccessAdmin && defaultAdminPage) {
				goto(defaultAdminPage);
			} else if (Authentication.canAccessDashboard) {
				goto(resolve('/dashboard/'));
			} else {
				goto(resolve('/login/'));
			}
			return;
		}
		if (isAdminRoute && !Authentication.canAccessAdmin) {
			const redirect = encodeURIComponent(page.url.pathname + page.url.search);
			if (!Authentication.authenticated) {
				goto(`${resolve('/login/')}${redirect ? `?redirect=${redirect}` : ''}`);
			} else if (Authentication.canAccessDashboard) {
				goto(resolve('/dashboard/'));
			} else {
				goto(`${resolve('/login/')}${redirect ? `?redirect=${redirect}` : ''}`);
			}
			return;
		}
		if (isAdminRoute && routeId && !Authentication.canAccessAdminRoute(routeId)) {
			if (defaultAdminPage) {
				goto(defaultAdminPage);
			} else if (Authentication.canAccessDashboard) {
				goto(resolve('/dashboard/'));
			} else {
				goto(resolve('/login/'));
			}
			return;
		}
		if (!Authentication.canAccessDashboard && !Authentication.canAccessAdmin && !isLoginRoute) {
			if (page.url.pathname.endsWith('.html/') || page.error) {
				goto(resolve('/login/'));
			} else {
				goto(`${resolve('/login/')}?redirect=${encodeURIComponent(page.url.pathname)}`);
			}
			return;
		}
		if (
			isLoginRoute &&
			Authentication.authenticated &&
			Authentication.canAccessAdmin &&
			defaultAdminPage
		) {
			goto(defaultAdminPage);
			return;
		}
		if (isLoginRoute && Authentication.authenticated && Authentication.canAccessDashboard) {
			goto(resolve('/dashboard/'));
			return;
		}

		if (run == authRun) {
			authBootstrapped = true;
		}
	}

	onMount(() => /** @type {any} */ (window).convertigoChunkRecovery?.started());

	afterNavigate(({ shallow, type }) => {
		if (shallow && type === 'goto') return;

		void syncAuthentication();
	});

	const studioTheme =
		browser && page.url.searchParams.get('studioMode') == 'true'
			? page.url.searchParams.get('theme')
			: null;
	if (browser && (studioTheme == 'light' || studioTheme == 'dark')) {
		Light.light = studioTheme == 'light';
	} else {
		Light.light;
	}
</script>

<svelte:head>
	<link rel="icon" href={asset('favicon.png')} />

	<link rel="manifest" href={asset('manifest.webmanifest')} />
</svelte:head>

{#if ServerConnection.unavailable}
	<div
		role="status"
		aria-live="polite"
		class="fixed inset-x-0 top-0 z-[200] layout-x-center-low preset-filled-error-500 py-low px shadow-follow"
		transition:slide={{ axis: 'y', duration: 150 }}
	>
		<Ico icon="mdi:alert-circle-outline" size={5} />
		<strong>Server unavailable</strong>
		<span>Retrying…</span>
	</div>
{/if}

{#if Instances.unreachable && unreachable && !ServerConnection.unavailable}
	<div
		role="status"
		aria-live="polite"
		class="fixed inset-x-0 bottom-0 z-[200] layout-x-center-low preset-filled-warning-500 py-low px shadow-follow"
		transition:slide={{ axis: 'y', duration: 150 }}
	>
		<Ico icon="mdi:alert-circle-outline" size={5} />
		<strong>Instance {Instances.nameOf(unreachable.instance)} unreachable</strong>
		<span>
			{unreachable.local ? `from ${Instances.nameOf(unreachable.local)}` : ''}{unreachable.cause
				? `: ${unreachable.cause}`
				: ''}
		</span>
		{#if unreachable.local}
			<Button
				label="Use {Instances.nameOf(unreachable.local)}"
				full={false}
				class="button-primary"
				onclick={() => {
					const local = unreachable.local;
					Instances.current = local;
				}}
			/>
		{/if}
	</div>
{/if}

<ModalYesNo bind:this={modalYesNo} />
<ModalDynamic bind:this={modalAlert}>
	{#snippet children({ close, params: { message, exception, stacktrace, showStack } })}
		<Card title="Error" class="preset-tonal-error">
			{#snippet cornerOption()}
				<div class="text-end">{exception}</div>
			{/snippet}
			<!-- the sentence of the error; its exception and its stack trace are in its details -->
			<ReadableError error={{ message, exception, stacktrace }} open={Boolean(showStack)} />
			<ActionBar>
				<Button onclick={close} class="button-primary" label="Close" />
			</ActionBar>
		</Card>
	{/snippet}
</ModalDynamic>
{#snippet toastItem(toast)}
	<Toast {toast}>
		<div class="layout-y-low pr-7">
			{#if toast.title}
				<Toast.Title class="text-sm font-semibold">{toast.title}</Toast.Title>
			{/if}
			{#if toast.type === 'error' && (toast.meta?.error ?? toast.description)}
				<!-- an error tells its sentence, then its hint; its code and the rest are its details -->
				<Toast.Description class="text-sm leading-snug">
					<ReadableError error={toast.meta?.error ?? toast.description} />
				</Toast.Description>
			{:else if toast.description}
				<Toast.Description class="text-sm leading-snug">{toast.description}</Toast.Description>
			{/if}
		</div>
		<Toast.CloseTrigger class="absolute right-2 text-error-500">
			<span aria-hidden="true">✕</span>
		</Toast.CloseTrigger>
	</Toast>
{/snippet}
<Toast.Group {toaster}>
	{#snippet children(toast)}
		{@render toastItem(toast)}
	{/snippet}
</Toast.Group>
{#if authBootstrapped}
	{#key Instances.viewKey(page.route.id)}
		{@render children?.()}
	{/key}
{:else}
	<div class="grid min-h-screen place-items-center">
		<AuthenticationProgress />
	</div>
{/if}
