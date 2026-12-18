<script>
	import Button from '#lib/admin/components/Button.svelte';
	import { readableError, readableErrorText } from '#lib/utils/readableError.js';
	import { toaster } from '#lib/utils/service.js';

	/**
	 * An error as a sentence to read: its hint on its own line, then its code and what else the service
	 * answered behind a disclosure, with a copy of the whole error for a report.
	 * @type {{ error: unknown, fallback?: string, open?: boolean, class?: string }}
	 */
	let { error, fallback = '', open = false, class: cls = '' } = $props();

	let readable = $derived(readableError(error, fallback));
	/** the error whose text was copied: another error offers the copy again */
	let copiedError = $state.raw();
	let copied = $derived(copiedError === readable);

	/** a page served over plain HTTP gets no clipboard from its browser: no copy is offered there */
	const clipboard = globalThis.navigator?.clipboard;
	const canCopy = typeof clipboard?.writeText === 'function';

	async function copy() {
		const current = readable;
		try {
			await clipboard.writeText(readableErrorText(current));
			copiedError = current;
		} catch {
			copiedError = undefined;
			toaster.error({ description: 'The error cannot be copied.' });
		}
	}
</script>

<div class={['readable-error', cls]}>
	{#if readable.title}
		<strong class="readable-error__title">{readable.title}</strong>
	{/if}
	<span class="readable-error__message">{readable.message}</span>
	{#if readable.hint}
		<span class="readable-error__hint">{readable.hint}</span>
	{/if}
	{#if readable.code || readable.details}
		<details class="readable-error__details" {open}>
			<summary>Details</summary>
			{#if readable.code}
				<code class="readable-error__code">{readable.code}</code>
			{/if}
			{#if readable.details}
				<pre class="readable-error__rest">{readable.details}</pre>
			{/if}
			{#if canCopy}
				<Button
					label={copied ? 'Copied' : 'Copy'}
					icon={copied ? 'mdi:check' : 'mdi:content-copy'}
					size={4}
					class="readable-error__copy button"
					full={false}
					onclick={copy}
				/>
			{/if}
		</details>
	{/if}
</div>

<style>
	/* the colors follow the text of the place that shows the error: a toast, a dialog or a panel */
	.readable-error {
		display: grid;
		min-width: 0;
		gap: 0.3rem;
	}

	.readable-error__title {
		font-weight: 600;
	}

	.readable-error__message,
	.readable-error__hint {
		max-height: 12rem;
		overflow: auto;
		overflow-wrap: anywhere;
		white-space: pre-wrap;
	}

	.readable-error__hint {
		opacity: 0.85;
	}

	.readable-error__details {
		min-width: 0;
		font-size: 0.92em;
		text-align: start;
	}

	.readable-error__details > summary {
		width: fit-content;
		cursor: pointer;
		font-weight: 600;
	}

	.readable-error__code {
		display: block;
		margin-top: 0.3rem;
		overflow-wrap: anywhere;
	}

	.readable-error__rest {
		max-height: 14rem;
		margin: 0.3rem 0;
		overflow: auto;
		border: 1px solid color-mix(in oklab, currentColor 22%, transparent);
		border-radius: 0.35rem;
		padding: 0.4rem 0.5rem;
		overflow-wrap: anywhere;
		white-space: pre-wrap;
	}

	.readable-error__details :global(.readable-error__copy) {
		width: fit-content;
		margin-top: 0.3rem;
		border-color: color-mix(in oklab, currentColor 35%, transparent);
	}
</style>
