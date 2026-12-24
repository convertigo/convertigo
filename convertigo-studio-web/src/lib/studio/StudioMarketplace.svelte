<script>
	import Projects from '#lib/common/Projects.svelte.js';
	import Ico from '#lib/utils/Ico.svelte';
	import { call } from '#lib/utils/service.js';
	import { onMount } from 'svelte';
	import { dialogBackdrop } from './dialogBackdrop.js';
	import { studioPreferences } from './studioPreferences.svelte.js';

	/**
	 * The Convertigo Marketplace, as the Marketplace view of the Eclipse Studio: the site shows the
	 * libraries and starters, and asks the Studio to install them, which imports their project, a starter
	 * in a new Git repository when the Studio preferences ask for one, a library as it is. In the desktop Studio, the site talks to it as to the Eclipse Studio, through
	 * the window.java its frame is given; in a browser, the site only copies the path of a project, which is
	 * imported here.
	 *
	 * @type {{ onInstalled?: (projectName: string, starter: boolean) => void | Promise<void>, onClose?: () => void }}
	 */
	let { onInstalled, onClose } = $props();

	// the site of the Marketplace, from the Studio preferences
	const MARKETPLACE_URL = studioPreferences.marketplaceUrl;
	const origin = new URL(MARKETPLACE_URL).origin;

	/** @type {HTMLIFrameElement | undefined} */
	let frame = $state();
	let src = $state(MARKETPLACE_URL);
	let installing = $state('');
	let projectPath = $state('');
	/** the desktop Studio gives the frame of the site the window.java of the Eclipse Studio */
	const desktop = typeof window !== 'undefined' && 'convertigoStudio' in window;
	/** @type {string} */
	let version = '';

	/**
	 * @param {Record<string, any>} message
	 */
	function post(message) {
		frame?.contentWindow?.postMessage(message, origin);
	}

	/**
	 * @param {string} name
	 */
	function installed(name) {
		return (Projects.projects ?? []).find((project) => project?.name === name) ?? null;
	}

	/**
	 * Tells the site, in the desktop Studio, that it is in a Studio and its version, as the Eclipse Studio
	 * does once it is loaded: it then proposes to add the projects rather than to copy their path.
	 */
	async function init() {
		if (!desktop) {
			return;
		}
		if (!version) {
			const status = await call('engine.JsonStatus');
			version = String(status?.product ?? '');
		}
		post({ type: 'init', version });
	}

	/**
	 * @param {string} url the project to import, as "Name=git or archive URL"
	 * @param {boolean} [starter] a starter, which gets a Git repository of its own
	 */
	async function install(url, starter = false) {
		installing = url.split('=')[0];
		try {
			const result = await call('projects.ImportURL', { url });
			const project = String(result?.admin?.success ?? '').match(/project '([^']+)'/)?.[1];
			if (project) {
				await Projects.refresh();
			}
			post({
				type: 'postInstall',
				installed: Boolean(project),
				project,
				version: project ? (installed(project)?.version ?? '') : ''
			});
			if (project) {
				// a starter gets a Git repository of its own, as in the Eclipse Studio, a library none
				await onInstalled?.(project, starter);
			}
		} finally {
			installing = '';
		}
	}

	onMount(() => {
		/**
		 * @param {MessageEvent} event
		 */
		function onMessage(event) {
			if (event.origin !== origin || event.source !== frame?.contentWindow) {
				return;
			}
			const data = event.data;
			if (data?.type === 'install' && typeof data.url === 'string') {
				void install(data.url, data.starter === true);
			} else if (data?.type === 'get' && typeof data.project === 'string') {
				const project = installed(data.project);
				post({
					type: 'postGet',
					project: data.project,
					installed: Boolean(project),
					version: project?.version ?? ''
				});
			}
		}
		window.addEventListener('message', onMessage);
		return () => window.removeEventListener('message', onMessage);
	});
</script>

<div class="studio-marketplace" role="presentation" use:dialogBackdrop onclick={() => onClose?.()}>
	<div
		class="studio-marketplace__box"
		role="dialog"
		aria-modal="true"
		aria-label="Marketplace"
		tabindex="-1"
		onclick={(event) => event.stopPropagation()}
		onkeydown={(event) => {
			event.stopPropagation();
			if (event.key === 'Escape') onClose?.();
		}}
	>
		<header class="studio-marketplace__header">
			<Ico icon="mdi:store-outline" size={4} />
			<strong>Marketplace</strong>
			{#if !desktop}
				<form
					class="studio-marketplace__import"
					onsubmit={async (event) => {
						event.preventDefault();
						if (projectPath.trim() && !installing) {
							await install(projectPath.trim());
							projectPath = '';
						}
					}}
				>
					<input
						class="input-common"
						aria-label="Project path"
						placeholder="Paste the project path copied from the marketplace"
						bind:value={projectPath}
					/>
					<button
						type="submit"
						class="button-secondary"
						disabled={!projectPath.trim() || Boolean(installing)}
					>
						Import
					</button>
				</form>
			{:else}
				<span class="studio-marketplace__spacer"></span>
			{/if}
			{#if installing}
				<span class="studio-marketplace__status">
					<Ico icon="mdi:sync" size={4} /> Installing {installing}…
				</span>
			{/if}
			<button
				type="button"
				class="studio-marketplace__icon"
				title="Home"
				aria-label="Home"
				onclick={() => (src = `${MARKETPLACE_URL}?home=${Date.now()}`)}
			>
				<Ico icon="mdi:home-outline" size={4} />
			</button>
			<a
				class="studio-marketplace__icon"
				href={MARKETPLACE_URL}
				target="_blank"
				rel="noopener"
				title="Open in a new tab"
				aria-label="Open in a new tab"
			>
				<Ico icon="mdi:open-in-new" size={4} />
			</a>
			<button
				type="button"
				class="studio-marketplace__icon"
				title="Close"
				aria-label="Close"
				onclick={() => onClose?.()}
			>
				<Ico icon="mdi:close" size={4} />
			</button>
		</header>
		<!-- the site talks to its parent with messages; told "init", it calls window.java instead, which only
		     the frame of the desktop Studio has -->
		<iframe
			bind:this={frame}
			{src}
			title="Convertigo Marketplace"
			name="convertigo-marketplace"
			allow="clipboard-write"
			onload={() => {
				void init();
				// again once the site listens, as its application starts after its page
				setTimeout(() => void init(), 1500);
			}}
		></iframe>
	</div>
</div>

<style>
	.studio-marketplace {
		position: fixed;
		inset: 0;
		z-index: 90;
		display: grid;
		place-items: center;
		background: color-mix(in oklab, black 45%, transparent);
		padding: 1.5rem;
	}

	.studio-marketplace__box {
		display: grid;
		width: min(78rem, 100%);
		height: min(52rem, 100%);
		grid-template-rows: auto minmax(0, 1fr);
		overflow: hidden;
		border: 1px solid var(--studio-line);
		border-radius: 0.5rem;
		background: var(--studio-chrome-bg);
		box-shadow: 0 1.5rem 4rem color-mix(in oklab, black 35%, transparent);
		color: var(--studio-text);
	}

	.studio-marketplace__header {
		display: flex;
		align-items: center;
		gap: 0.4rem;
		border-bottom: 1px solid var(--studio-line);
		padding: 0.5rem 0.6rem 0.5rem 1rem;
	}

	.studio-marketplace__spacer {
		flex: 1;
	}

	.studio-marketplace__import {
		display: flex;
		min-width: 0;
		flex: 1;
		justify-content: flex-end;
		gap: 0.4rem;
		margin: 0 0.4rem;
	}

	.studio-marketplace__import input {
		width: min(26rem, 100%);
		min-width: 0;
		height: 1.8rem;
		padding-block: 0;
		padding-inline: 0.55rem;
		font-size: 0.75rem;
	}

	.studio-marketplace__import button {
		height: 1.8rem;
		padding-block: 0;
		font-size: 0.75rem;
	}

	.studio-marketplace__header strong {
		color: var(--studio-text-strong);
		font-size: 0.9rem;
		font-weight: 600;
	}

	.studio-marketplace__status {
		display: inline-flex;
		align-items: center;
		gap: 0.3rem;
		color: var(--studio-text-idle);
		font-size: 0.75rem;
	}

	.studio-marketplace__icon {
		display: inline-grid;
		width: 1.8rem;
		height: 1.8rem;
		place-items: center;
		border: 0;
		border-radius: 0.3rem;
		background: transparent;
		color: var(--studio-text-idle);
		padding: 0;
	}

	.studio-marketplace__icon:hover {
		background: var(--studio-hover-bg);
		color: var(--studio-text-strong);
	}

	iframe {
		width: 100%;
		height: 100%;
		border: 0;
		background: white;
	}
</style>
