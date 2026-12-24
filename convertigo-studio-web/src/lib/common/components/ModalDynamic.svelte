<script>
	import { Dialog, Portal } from '@skeletonlabs/skeleton-svelte';
	import { browser } from '$app/env';
	import { onDestroy, setContext } from 'svelte';

	/** @type {{class?: string, children?: import('svelte').Snippet<[any]>}} */
	let { class: cls = '', children } = $props();
	let opened = $state(false);
	let result = $state();
	let params = $state();
	let resolve;
	let reject;
	let opener;
	const titleId = $props.id();
	setContext('modalTitleId', titleId);

	export async function open(p) {
		// the focus comes back there once the dialog is closed
		opener = document.activeElement;
		p?.currentTarget?.blur?.();
		p?.event?.currentTarget?.blur?.();
		params = p;
		// the answer of a previous opening must not be the one of this opening when it is closed without one
		result = undefined;
		opened = true;
		return await new Promise((ok) => {
			resolve = ok;
		});
	}

	function finalize() {
		if (!resolve) return;
		resolve(result);
		resolve = reject = undefined;
	}

	function clearParams() {
		params = undefined;
	}

	$effect(() => {
		if (!browser) return;
		const previousOverflow = document.body.style.overflow;
		if (opened) {
			document.body.style.overflow = 'hidden';
		} else {
			document.body.style.overflow = '';
		}
		return () => {
			document.body.style.overflow = previousOverflow;
		};
	});

	onDestroy(() => {
		if (reject) {
			reject();
			resolve = reject = undefined;
		}
	});

	export function setResult(value) {
		result = value;
	}

	export function close(value) {
		if (typeof result == 'undefined' || typeof value != 'undefined') {
			result = value;
		}
		opened = false;
		clearParams();
		finalize();
	}
</script>

<Dialog
	open={opened}
	finalFocusEl={() => (opener?.isConnected ? opener : null)}
	onOpenChange={(e) => {
		opened = e.open;
		if (!opened) {
			clearParams();
			finalize();
		}
	}}
>
	<Dialog.Trigger class="hidden" />
	<Portal>
		<Dialog.Backdrop class="fixed inset-0 z-50 bg-surface-950/60 backdrop-blur-sm" />
		<Dialog.Positioner class="fixed inset-0 z-50 layout-x-none justify-center p-low">
			<Dialog.Content
				aria-labelledby={titleId}
				class={`relative max-h-full overflow-auto modal-panel ${cls}`}
			>
				{#if params}
					{@render children?.({ setResult, close, params })}
				{/if}
			</Dialog.Content>
		</Dialog.Positioner>
	</Portal>
</Dialog>
