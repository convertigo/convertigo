<script module>
	/**
	 * The initial values already applied to a requestable: they are not applied again over the typed ones when its
	 * variables are shown again.
	 * @type {WeakMap<object, string>}
	 */
	const appliedInitializationKeys = new WeakMap();
</script>

<script>
	import AccordionGroup from '#lib/common/components/AccordionGroup.svelte';
	import AccordionSection from '#lib/common/components/AccordionSection.svelte';
	import RichText from '#lib/common/components/RichText.svelte';
	import { flip } from 'svelte/animate';
	import { fly } from 'svelte/transition';
	import Button from './Button.svelte';
	import PropertyType from './PropertyType.svelte';
	import TableAutoCard from './TableAutoCard.svelte';

	let { requestable = $bindable(), trClass = undefined } = $props();
	let testcase = $derived(
		requestable.tc
			? requestable.tc.variable.reduce((acc, val) => {
					acc[val.name] = val.value;
					return acc;
				}, {})
			: {}
	);
	let hasComments = $derived.by(() =>
		requestable.variable?.some((variable) => variableHelp(variable).length > 0)
	);
	let initializationKey = $derived.by(() =>
		JSON.stringify({
			testcase: requestable.tc?.variable?.map(({ name, value }) => [name, value]) ?? [],
			variables:
				requestable.variable?.map(({ name, value, isMultivalued }) => [
					name,
					value,
					isMultivalued
				]) ?? []
		})
	);
	let selectedCount = $derived.by(
		() => requestable.variable?.filter((variable) => isVariableSelected(variable)).length ?? 0
	);
	let allSelected = $derived.by(
		() =>
			Boolean(requestable.variable?.length) &&
			requestable.variable.every((variable) => isVariableSelected(variable))
	);

	/**
	 * What a variable is told to expect: its comment, else its description unless it only names it.
	 * @param {{ name?: string, comment?: any, description?: any }} variable
	 * @returns {string}
	 */
	function variableHelp({ name, comment, description }) {
		const text = String(comment ?? '').trim() || String(description ?? '').trim();
		// what the engine gives to a variable nobody described
		return [name, `Flow input ${name}`, 'new variable'].includes(text) ? '' : text;
	}

	/**
	 * @param {{ send?: any }} variable
	 * @returns {boolean}
	 */
	function isVariableSelected(variable) {
		return variable?.send === true || variable?.send == 'true';
	}

	/**
	 * @param {{ send?: any }} variable
	 * @param {boolean} selected
	 */
	function setVariableSelected(variable, selected) {
		variable.send = selected ? 'true' : 'false';
	}

	/**
	 * @param {{ send?: any }} variable
	 */
	function enableVariable(variable) {
		setVariableSelected(variable, true);
	}

	/**
	 * @param {{ send?: any }} variable
	 * @param {{ val?: any }} obj
	 * @param {any} value
	 */
	function setVariableValue(variable, obj, value) {
		obj.val = value;
		enableVariable(variable);
	}

	/**
	 * @param {{ send?: any }} variable
	 * @param {{ val?: any, files?: FileList }} obj
	 */
	function clearFile(variable, obj) {
		obj.files = new DataTransfer().files;
		setVariableValue(variable, obj, '');
	}

	function parse(row, key = 'value') {
		try {
			row.multipleValues = JSON.parse(row[key]).map((val) => ({ val }));
		} catch {
			row.multipleValues = [];
		}
	}

	function setAll(checked) {
		for (const variable of requestable.variable ?? []) {
			setVariableSelected(variable, checked);
		}
	}

	$effect(() => {
		if (requestable.variablesOpened == null) {
			requestable.variablesOpened = (requestable.variable?.length ?? 0) <= 6;
		}
		if (initializationKey == appliedInitializationKeys.get(requestable)) {
			return;
		}
		appliedInitializationKeys.set(requestable, initializationKey);
		for (const variable of requestable.variable ?? []) {
			if (variable.send != 'true' && variable.send != 'false') {
				variable.send = variable.send === true || variable.send == 'true' ? 'true' : 'false';
			}
			if (variable.name in testcase) {
				variable.val = testcase[variable.name];
				variable.send = 'true';
			} else {
				variable.val = variable.value;
			}
			if (variable.isFileUpload == 'true' && variable.files) {
				variable.files = new DataTransfer().files;
			}
			if (variable.isMultivalued == 'true') {
				try {
					variable.multipleValues = JSON.parse(variable.val).map((val) => ({ val }));
				} catch {
					variable.multipleValues = [];
				}
			}
		}
	});
</script>

{#snippet property({ row, obj, defaultValue = undefined })}
	<div class="min-w-0 flex-1">
		{#if row.isFileUpload == 'true'}
			<div class="layout-x-low">
				<input
					type="file"
					name={row.name}
					aria-label={row.name}
					class="h-9 input-common px-3 text-sm"
					bind:files={obj.files}
					onclick={() => enableVariable(row)}
					onchange={(event) => setVariableValue(row, obj, event.currentTarget.files?.[0] ?? '')}
				/>
				{#if row.isMultivalued != 'true'}
					<Button
						full={false}
						type="button"
						icon="mdi:backup-restore"
						title="Restore default value"
						class="button-ico-primary h-7 w-7 min-w-7 justify-center p-0!"
						disabled={!obj.files?.length}
						onclick={() => clearFile(row, obj)}
					/>
				{/if}
			</div>
		{:else}
			<PropertyType
				type={row.isMasked == 'true' ? 'password' : 'text'}
				bind:value={() => obj.val ?? '', (value) => setVariableValue(row, obj, value)}
				{defaultValue}
				name={row.name}
				actionsHorizontal={true}
				onclick={() => enableVariable(row)}
			/>
		{/if}
	</div>
{/snippet}

<AccordionGroup
	collapsible
	value={requestable.variablesOpened ? ['variables'] : []}
	onValueChange={({ value }) => {
		requestable.variablesOpened = (value ?? []).includes('variables');
	}}
	class="rounded-md border border-surface-200-800/40 bg-surface-50-950/45"
>
	<AccordionSection
		value="variables"
		class="rounded-md"
		title={`Variables (${requestable.variable?.length ?? 0})`}
		trailingText={`${selectedCount} selected`}
		triggerClass="w-full rounded-md px-2.5 py-2"
		panelClass="bg-transparent px-2.5 pb-2 pt-0"
	>
		{#snippet panel()}
			<div class="space-y-2">
				{#if (requestable.variable?.length ?? 0) > 1}
					<div class="flex justify-start pl-1">
						<PropertyType
							type="check"
							fit={true}
							label="Send all"
							checked={allSelected}
							onCheckedChange={(event) => setAll(event.checked)}
						/>
					</div>
				{/if}
				<TableAutoCard
					showHeaders={false}
					definition={[
						{ name: 'Variable', custom: true, class: 'w-0' },
						{ name: 'Value', custom: true, class: hasComments ? 'min-w-40' : 'w-full min-w-40' },
						{ name: 'Comment', custom: true, class: 'max-w-40' }
					].filter(({ name }) => hasComments || name != 'Comment')}
					{trClass}
					data={requestable.variable}
					class="-mx-1"
				>
					{#snippet children({ row, def })}
						{#if def.name == 'Variable'}
							<PropertyType
								type="boolean"
								bind:value={row.send}
								fit={true}
								label={row.name}
								tooltip="Send value"
								class="font-medium"
								onCheckedChange={(event) => setVariableSelected(row, event.checked)}
							/>
						{:else if def.name == 'Value'}
							<div class:opacity-50={!isVariableSelected(row)}>
								{#if row.isMultivalued == 'true'}
									<div class="layout-x-low">
										<Button
											full={false}
											type="button"
											icon="mdi:plus"
											title="Add value"
											class="button-ico-primary h-7 w-7 min-w-7 justify-center p-0!"
											onclick={() => row.multipleValues?.push({ val: '' })}
										/>
										<Button
											full={false}
											type="button"
											icon="mdi:backup-restore"
											title="Restore list"
											class="button-ico-primary h-7 w-7 min-w-7 justify-center p-0!"
											onclick={() => parse(row)}
										/>
									</div>
									{#each row.multipleValues ?? [] as obj, i (obj)}
										<div
											class="layout-x-low"
											animate:flip={{ duration: 200 }}
											transition:fly={{ duration: 200, y: -50 }}
										>
											{@render property({ row, obj })}
											<Button
												full={false}
												type="button"
												icon="mdi:delete-outline"
												title="Delete value"
												class="button-ico-primary h-7 w-7 min-w-7 justify-center p-0!"
												onclick={() => row.multipleValues?.splice(i, 1)}
											/>
										</div>
									{/each}
								{:else}
									{@render property({ row, obj: row, defaultValue: row.value })}
								{/if}
							</div>
						{:else if def.name == 'Comment'}
							<RichText
								source={variableHelp(row)}
								collapsible
								collapsedHeight={48}
								class="text-xs text-surface-600-400"
							/>
						{/if}
					{/snippet}
				</TableAutoCard>
			</div>
		{/snippet}
	</AccordionSection>
</AccordionGroup>
