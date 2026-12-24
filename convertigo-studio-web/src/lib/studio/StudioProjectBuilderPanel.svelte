<script>
	import Authentication from '#lib/common/Authentication.svelte.js';
	import { readProjectTreeChildren } from '#lib/common/ProjectsTree.svelte.js';
	import ServerConnection from '#lib/common/ServerConnection.svelte.js';
	import { call, getStudioContextMenu } from '#lib/utils/service.js';
	import { untrack } from 'svelte';
	import StudioActionBuilderPanel from './StudioActionBuilderPanel.svelte';
	import { resolveStudioBuilder } from './studioBuilder';
	import StudioBuilderPanel from './StudioBuilderPanel.svelte';

	/** @type {Record<string, any>} */
	let { projectName = '', ...props } = $props();
	/** the last request, and whether it failed */
	let asked = 0;
	let failed = false;
	let attempt = $state(0);
	let result = $derived.by(() => {
		void attempt;
		const request = ++asked;
		failed = false;
		return resolveStudioBuilder(projectName, {
			menu: getStudioContextMenu,
			children
		}).catch((error) => {
			failed ||= request === asked;
			throw error;
		});
	});

	function askAgain() {
		if (failed) {
			attempt += 1;
		}
	}

	// a builder which could not be asked is asked again until the server answers
	$effect(() => {
		if (!ServerConnection.unavailable) {
			untrack(askAgain);
			return;
		}
		const timer = setInterval(askAgain, 3000);
		return () => clearInterval(timer);
	});

	/**
	 * The objects of the project the tree read, as it does once the project is selected, else asked.
	 * @param {string} id
	 */
	async function children(id) {
		const read = await readProjectTreeChildren(id);
		return read ? { children: read } : call('studio.treeview.Get', { id });
	}
</script>

{#key projectName}
	{#if !Authentication.serverBuild}
		<p class="p">
			This server does not run the builds started from the web Studio (server_build studio or all in
			the configuration).
		</p>
	{:else}
		{#await result}
			<p class="p">Connecting to the builder…</p>
		{:then descriptor}
			{#if descriptor.transport === 'ngx'}
				<StudioBuilderPanel {projectName} {...props} />
			{:else if descriptor.transport === 'actions'}
				<StudioActionBuilderPanel {projectName} builders={descriptor.builders} {...props} />
			{:else}
				<p class="p">The project {projectName || 'selected'} has no frontend builder.</p>
			{/if}
		{:catch error}
			<p class="p" role="alert">Unable to connect to the builder: {error.message}</p>
		{/await}
	{/if}
{/key}
