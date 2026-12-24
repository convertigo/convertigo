<script>
	import PropertyType from '#lib/admin/components/PropertyType.svelte';
	import Configuration from '#lib/admin/Configuration.svelte.js';
	import { dialogBackdrop } from './dialogBackdrop.js';

	/**
	 * The proxy of the engine, as the "Configure proxy" step of the Convertigo Setup wizard of the Eclipse
	 * Studio: the Proxy settings of the engine, which it uses to reach the Internet (the Node.js and npm of the
	 * builds, the agent stack, the Marketplace, Git); the Studio window uses the proxy of the system.
	 *
	 * @type {{ onClose?: () => void }}
	 */
	let { onClose } = $props();

	let saving = $state(false);
	let levels = $derived(
		Configuration.categories
			.flatMap((/** @type {any} */ category) => category?.property ?? [])
			.filter((/** @type {any} */ property) => property?.name?.startsWith('PROXY_SETTINGS'))
	);
	/** @type {Record<string, any>} the values typed, which the configuration gets once saved only */
	let typed = $state({});
	let changed = $derived(
		levels.filter(
			(/** @type {any} */ property) =>
				property.name in typed && typed[property.name] != property.originalValue
		)
	);

	async function save() {
		if (!changed.length || saving) {
			return;
		}
		saving = true;
		try {
			const saved = await Configuration.updateConfigurations(
				changed.map((/** @type {any} */ property) => ({
					'@_key': property.name,
					'@_value': typed[property.name]
				}))
			);
			if (saved) {
				onClose?.();
			}
		} finally {
			saving = false;
		}
	}
</script>

<div
	class="studio-dialog"
	role="presentation"
	use:dialogBackdrop
	onclick={() => !saving && onClose?.()}
>
	<div
		class="studio-dialog__box"
		role="dialog"
		aria-modal="true"
		aria-labelledby="studio-proxy-title"
		tabindex="-1"
		onclick={(event) => event.stopPropagation()}
		onkeydown={(event) => {
			event.stopPropagation();
			if (event.key === 'Escape' && !saving) onClose?.();
		}}
	>
		<header class="studio-dialog__header">
			<strong id="studio-proxy-title">Network proxy</strong>
		</header>
		<div class="studio-dialog__body">
			{#each levels as property (property.name)}
				<div class="studio-proxy__property">
					<PropertyType
						{...property}
						bind:value={
							() => (property.name in typed ? typed[property.name] : property.value),
							(value) => (typed[property.name] = value)
						}
					/>
				</div>
			{:else}
				<p class="studio-dialog__hint">Loading the proxy settings…</p>
			{/each}
		</div>
		<footer class="studio-dialog__footer">
			<button type="button" class="button-secondary" disabled={saving} onclick={() => onClose?.()}>
				Cancel
			</button>
			<button
				type="button"
				class="button-primary"
				disabled={saving || !changed.length}
				onclick={() => void save()}
			>
				Save
			</button>
		</footer>
	</div>
</div>

<style>
	.studio-dialog {
		position: fixed;
		inset: 0;
		z-index: 90;
		display: grid;
		place-items: center;
		background: color-mix(in oklab, black 45%, transparent);
		padding: 1rem;
	}

	.studio-dialog__box {
		display: grid;
		width: min(40rem, 100%);
		max-height: 100%;
		grid-template-rows: auto minmax(0, 1fr) auto;
		overflow: hidden;
		border: 1px solid var(--studio-line);
		border-radius: 0.5rem;
		background: var(--studio-chrome-bg);
		box-shadow: 0 1.5rem 4rem color-mix(in oklab, black 35%, transparent);
		color: var(--studio-text);
	}

	.studio-dialog__header,
	.studio-dialog__footer {
		display: flex;
		align-items: center;
		justify-content: flex-end;
		gap: 0.6rem;
		padding: 0.75rem 1rem;
	}

	.studio-dialog__header {
		justify-content: flex-start;
		border-bottom: 1px solid var(--studio-line);
	}

	.studio-dialog__header strong {
		color: var(--studio-text-strong);
		font-size: 0.9rem;
		font-weight: 600;
	}

	.studio-dialog__footer {
		border-top: 1px solid var(--studio-line);
	}

	.studio-dialog__body {
		display: grid;
		min-height: 0;
		grid-template-columns: repeat(auto-fill, minmax(16rem, 1fr));
		gap: 0.6rem;
		overflow-y: auto;
		padding: 1rem;
		font-size: 0.8rem;
	}

	.studio-dialog__hint {
		margin: 0;
		color: var(--studio-text-idle);
	}
</style>
