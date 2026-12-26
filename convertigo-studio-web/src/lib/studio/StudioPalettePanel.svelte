<script>
	import Button from '#lib/admin/components/Button.svelte';
	import AccordionGroup from '#lib/common/components/AccordionGroup.svelte';
	import InputGroup from '#lib/common/components/InputGroup.svelte';
	import ReadableError from '#lib/common/components/ReadableError.svelte';
	import AutoSvg from '#lib/utils/AutoSvg.svelte';
	import { draggedData } from '#lib/utils/dndStore.js';
	import Ico from '#lib/utils/Ico.svelte';
	import { getUrl, serverRetryDelay } from '#lib/utils/service.js';
	import { onDestroy, tick, untrack } from 'svelte';
	import { experimentalFeatures } from './experimentalFeatures.svelte.js';
	import {
		paletteItemKey as itemKey,
		loadPaletteContext,
		paletteCategoriesForSlot,
		paletteChoosableSlots,
		paletteContextLabel,
		paletteIconPath,
		paletteItemToAdd,
		palettePlaces,
		paletteSlotId,
		resolvePaletteAdd,
		uniquePaletteItems
	} from './paletteContext';
	import {
		paletteMemory,
		rememberPaletteUse,
		togglePaletteFavorite,
		togglePaletteVisibility
	} from './paletteMemory.svelte';
	import StudioEmptyState from './StudioEmptyState.svelte';
	import StudioIconButton from './StudioIconButton.svelte';
	import StudioSection from './StudioSection.svelte';

	const PALETTE_RETRY_DELAY_MS = 160;
	const PALETTE_TIMEOUT_MS = 20_000;

	/**
	 * @typedef {Object} PaletteItem
	 * @property {string=} id
	 * @property {string=} name
	 * @property {string=} classname
	 * @property {string=} description
	 * @property {string=} shortDescriptionHtml
	 * @property {string=} longDescriptionText
	 * @property {string=} longDescriptionHtml
	 * @property {string=} shortDescriptionText
	 * @property {string=} propertiesDescriptionHtml
	 * @property {string=} icon
	 * @property {string=} iconSvg
	 * @property {string=} iconFile32
	 * @property {string=} iconFile16
	 * @property {string=} iconFile
	 * @property {string=} iconify
	 * @property {boolean=} builtin
	 * @property {boolean=} additional
	 */
	/**
	 * @typedef {Object} PaletteCategory
	 * @property {string=} name
	 * @property {PaletteItem[]=} items
	 */

	/**
	 * @type {{
	 * 	selectedId?: string,
	 * 	trail?: { id: string, label: string }[],
	 * 	active?: boolean,
	 * 	selectedPaletteItem?: PaletteItem | null,
	 * 	revealRequest?: { key?: string, contextId?: string, serial?: number },
	 * 	refreshSerial?: number,
	 * 	unsaved?: boolean,
	 * 	onPaletteItemSelect?: (item: PaletteItem) => void,
	 * 	onPaletteItemAdd?: (item: PaletteItem, parentId?: string, position?: 'inside' | 'before' | 'after') => Promise<void>
	 * }}
	 */
	let {
		selectedId = '',
		trail = [],
		active = true,
		selectedPaletteItem = null,
		revealRequest = { key: '', contextId: '', serial: 0 },
		refreshSerial = 0,
		unsaved = false,
		onPaletteItemSelect,
		onPaletteItemAdd
	} = $props();

	let query = $state('');
	/** @type {{ id: string, fallbackFrom: string, categories: PaletteCategory[], positions?: string[], notice?: string }} */
	let paletteContext = $state(emptyPaletteContext());
	let paletteLoading = $state(false);
	let paletteError = $state('');
	let adding = $state(false);
	let addError = $state('');
	/** the slots of the target a block may go to, as the branches of a condition, chosen here when several */
	let slots = $derived(paletteChoosableSlots(paletteContext));
	/** where a block goes: after or before the selected step of a Flow, or in a slot */
	let places = $derived(palettePlaces(paletteContext));
	let chosenPlaceId = $state('');
	let place = $derived(places.find((entry) => entry.id === chosenPlaceId) ?? places[0]);
	let slotId = $derived(paletteSlotId(slots, place?.slotId));
	/** each block once, as its entry for the chosen slot: the one the palette adds and drags */
	let slotCategories = $derived(paletteCategoriesForSlot(paletteContext.categories, slotId));
	let addableItem = $derived(
		paletteItemToAdd(slotCategories, itemKey(selectedPaletteItem), filterCategories(slotCategories))
	);
	let paletteAdd = $derived(
		resolvePaletteAdd(addableItem, paletteContext, place, selectedId, trail)
	);
	let paletteRequestId = $state('');
	let paletteLoadSerial = 0;
	let paletteExperimentalSerial = 0;
	let paletteTreeSerial = 0;
	/** @type {AbortController | null} */
	let paletteRequestController = null;
	let openedCategories = $state(/** @type {string[]} */ ([]));
	let paletteCategoriesTouched = $state(false);
	let handledRevealSerial = 0;
	/** the favorite and the last used objects the palette of the selection has, as in Eclipse */
	let memoryCategories = $derived.by(() => {
		if (query.trim()) {
			return [];
		}
		/** @type {Map<string, PaletteItem>} */
		const byKey = new Map();
		for (const item of slotCategories.flatMap((category) => category.items ?? [])) {
			if (visible(item) && !byKey.has(itemKey(item))) {
				byKey.set(itemKey(item), item);
			}
		}
		const favorites = paletteMemory.favorites;
		return [
			{
				name: 'Favorites',
				items: uniquePaletteItems(
					favorites.map((key) => byKey.get(key)).filter((item) => item !== undefined)
				)
			},
			{
				name: 'Last used',
				items: uniquePaletteItems(
					paletteMemory.history
						.filter((key) => !favorites.includes(key))
						.map((key) => byKey.get(key))
						.filter((item) => item !== undefined)
				).slice(0, 8)
			}
		].filter((category) => category.items.length > 0);
	});
	let filteredCategories = $derived([...memoryCategories, ...filterCategories(slotCategories)]);
	let favoriteSelected = $derived(
		Boolean(addableItem && paletteMemory.favorites.includes(itemKey(addableItem)))
	);
	let selectedPaletteItemKey = $derived(itemKey(selectedPaletteItem));
	let paletteOpenValues = $derived.by(() => {
		const keys = filteredCategories.map((category, index) => categoryKey(category, index));
		if (query.trim()) {
			return keys;
		}
		if (paletteCategoriesTouched) {
			const available = new Set(keys);
			return openedCategories.filter((value) => available.has(value));
		}
		return keys.slice(0, 3);
	});

	$effect(() => {
		const nextId = active ? revealRequest?.contextId || selectedId : '';
		// the palette offers the experimental steps or not, as the preference changes
		const experimentalSerial = experimentalFeatures.serial;
		// Editing the frontend can change the default insertion target without changing the selection.
		const treeSerial = nextId.includes('.frontends.') ? refreshSerial : 0;
		if (!active) {
			cancelPaletteRequest();
			paletteRequestId = '';
			paletteLoading = false;
			return;
		}
		if (
			nextId === paletteRequestId &&
			experimentalSerial === paletteExperimentalSerial &&
			treeSerial === paletteTreeSerial
		) {
			return;
		}
		paletteExperimentalSerial = experimentalSerial;
		paletteTreeSerial = treeSerial;
		cancelPaletteRequest();
		paletteRequestId = nextId;
		const serial = ++paletteLoadSerial;
		if (!nextId) {
			paletteContext = emptyPaletteContext();
			paletteError = '';
			paletteLoading = false;
			return;
		}
		paletteRequestController = new AbortController();
		void loadPalette(nextId, serial, 0, paletteRequestController);
	});

	onDestroy(cancelPaletteRequest);

	$effect(() => {
		const serial = Number(revealRequest?.serial ?? 0);
		const key = String(revealRequest?.key ?? '');
		if (!serial || serial === handledRevealSerial || !key || !active) {
			return;
		}
		const categoryIndex = paletteContext.categories.findIndex((category) =>
			(category.items ?? []).some((item) => itemKey(item) === key)
		);
		if (categoryIndex < 0) {
			return;
		}
		handledRevealSerial = serial;
		query = '';
		const category = paletteContext.categories[categoryIndex];
		openedCategories = [categoryKey(category, categoryIndex)];
		paletteCategoriesTouched = true;
		void tick().then(() => {
			const escaped = typeof CSS !== 'undefined' && CSS.escape ? CSS.escape(key) : key;
			// the item in its open category, focused, as the selection the palette shows
			const element = /** @type {HTMLElement | null} */ (
				document.querySelector(`[data-palette-item-key="${escaped}"]`)
			);
			element?.scrollIntoView({ block: 'center', inline: 'nearest' });
			element?.focus({ preventScroll: true });
		});
	});

	$effect(() => {
		// a change of the project may have repaired what the palette could not read
		if (refreshSerial && untrack(() => paletteError)) {
			untrack(retryPalette);
		}
	});

	$effect(() => {
		// the save of the project brings the blocks the notice tells about
		if (!unsaved && untrack(() => paletteContext.notice)) {
			untrack(retryPalette);
		}
	});

	function emptyPaletteContext() {
		return { id: '', fallbackFrom: '', categories: [] };
	}

	/**
	 * @param {string} nextId
	 * @param {number} serial
	 * @param {number} attempt
	 * @param {AbortController} controller
	 */
	async function loadPalette(nextId, serial, attempt = 0, controller) {
		paletteLoading = true;
		paletteError = '';
		try {
			const context = await loadPaletteContext(nextId, undefined, {
				signal: controller.signal,
				timeoutMs: PALETTE_TIMEOUT_MS
			});
			if (serial === paletteLoadSerial) {
				// the same blocks offered for another object go to that object and to its slots:
				// only the categories stay as they are opened
				const sameBlocks = samePaletteContext(paletteContext, context);
				if (
					(context.fallbackFrom || context.id) !==
					(paletteContext.fallbackFrom || paletteContext.id)
				) {
					chosenPlaceId = '';
				}
				paletteContext = context;
				if (!sameBlocks) {
					openedCategories = [];
					paletteCategoriesTouched = false;
				}
			}
		} catch (err) {
			if (err instanceof Error && err.name === 'AbortError') {
				return;
			}
			if (
				attempt === 0 &&
				serial === paletteLoadSerial &&
				active &&
				(revealRequest?.contextId || selectedId) === nextId
			) {
				// a server marked unavailable answers offline until its delay is over
				await new Promise((resolve) =>
					setTimeout(resolve, Math.max(PALETTE_RETRY_DELAY_MS, serverRetryDelay()))
				);
				if (
					serial === paletteLoadSerial &&
					active &&
					(revealRequest?.contextId || selectedId) === nextId
				) {
					await loadPalette(nextId, serial, attempt + 1, controller);
					return;
				}
			}
			if (serial === paletteLoadSerial) {
				paletteContext = emptyPaletteContext();
				openedCategories = [];
				paletteCategoriesTouched = false;
				paletteError = String(err instanceof Error ? err.message : err);
			}
		} finally {
			if (serial === paletteLoadSerial) {
				paletteLoading = false;
				if (paletteRequestController === controller) {
					paletteRequestController = null;
				}
			}
		}
	}

	function cancelPaletteRequest() {
		paletteRequestController?.abort();
		paletteRequestController = null;
		paletteLoadSerial += 1;
	}

	function retryPalette() {
		const nextId = active ? revealRequest?.contextId || selectedId : '';
		if (!nextId || paletteLoading) {
			return;
		}
		cancelPaletteRequest();
		paletteRequestId = nextId;
		const serial = ++paletteLoadSerial;
		paletteRequestController = new AbortController();
		void loadPalette(nextId, serial, 0, paletteRequestController);
	}

	/**
	 * @param {PaletteCategory} category
	 * @param {number} index
	 * @returns {string}
	 */
	function categoryKey(category, index) {
		return `${category.name ?? 'Category'}:${index}`;
	}

	/**
	 * @param {PaletteCategory[]} categories
	 * @returns {PaletteCategory[]}
	 */
	function filterCategories(categories = []) {
		const needle = query.trim().toLowerCase();
		return categories
			.map((category) => ({
				...category,
				items: (category.items ?? []).filter((item) => {
					if (!visible(item)) {
						return false;
					}
					if (!needle) {
						return true;
					}
					return `${category.name ?? ''} ${item.name ?? ''} ${item.classname ?? ''} ${item.shortDescriptionText ?? ''}`
						.toLowerCase()
						.includes(needle);
				})
			}))
			.filter((category) => category.items.length > 0);
	}

	/**
	 * @param {{ id: string, fallbackFrom: string, categories: PaletteCategory[] }} current
	 * @param {{ id: string, fallbackFrom: string, categories: PaletteCategory[] }} next
	 * @returns {boolean}
	 */
	function samePaletteContext(current, next) {
		return paletteFingerprint(current.categories) === paletteFingerprint(next.categories);
	}

	/**
	 * @param {PaletteCategory[]} categories
	 * @returns {string}
	 */
	function paletteFingerprint(categories = []) {
		return categories
			.map((category) =>
				[category.name ?? '', ...(category.items ?? []).map((item) => itemKey(item))].join('\u001f')
			)
			.join('\u001e');
	}

	/** @param {PaletteItem} item */
	function iconSource(item) {
		const icon = paletteIconPath(item);
		if (!icon) {
			return '';
		}
		return `${getUrl()}studio.dbo.GetIcon?iconPath=${encodeURIComponent(icon)}`;
	}

	/**
	 * @param {PaletteItem} item
	 * @returns {boolean} whether the palette shows the object, a built-in one or one shared by a project
	 */
	function visible(item) {
		return item.builtin === false ? paletteMemory.shared : paletteMemory.builtin;
	}

	/**
	 * @param {PaletteItem} item
	 * @returns {string}
	 */
	function itemDisplayName(item) {
		return item.name || item.classname || 'Component';
	}

	/**
	 * @param {PaletteItem} item
	 * @returns {string}
	 */
	function itemTitle(item) {
		return [itemDisplayName(item), item.classname, item.shortDescriptionText]
			.filter(Boolean)
			.join('\n');
	}

	function onDragStart(event, item) {
		const paletteData = { type: 'paletteData', data: item, options: {} };
		event.dataTransfer?.setData('text/plain', JSON.stringify(paletteData));
		event.dataTransfer?.setData('palettedata', JSON.stringify(paletteData));
		if (event.dataTransfer) {
			event.dataTransfer.effectAllowed = 'copy';
		}
		$draggedData = paletteData;
	}

	/**
	 * @param {PaletteItem} item
	 */
	function selectPaletteItem(item) {
		addError = '';
		onPaletteItemSelect?.(item);
	}

	async function addSelectedItem() {
		const { item, parentId, position } = paletteAdd;
		if (!item || adding || paletteLoading || !onPaletteItemAdd) return;
		adding = true;
		addError = '';
		try {
			await onPaletteItemAdd(item, parentId, position);
			rememberPaletteUse(itemKey(item));
		} catch (error) {
			addError = error instanceof Error ? error.message : String(error);
		} finally {
			adding = false;
		}
	}
</script>

<div class="studio-palette layout-y-stretch">
	<div class="studio-palette__search studio-panel-toolbar">
		<div class="studio-palette__filter">
			<InputGroup
				id="studio-palette-search"
				type="search"
				placeholder="Search component..."
				class="w-full"
				icon="mdi:magnify"
				bind:value={query}
			/>
			<StudioIconButton
				icon="convertigo:logo"
				title={paletteMemory.builtin ? 'Hide the built-in objects' : 'Show the built-in objects'}
				ariaLabel="Built-in objects"
				active={paletteMemory.builtin}
				aria-pressed={paletteMemory.builtin}
				onclick={() => togglePaletteVisibility('builtin')}
			/>
			<StudioIconButton
				icon="mdi:share-variant-outline"
				title={paletteMemory.shared
					? 'Hide the objects shared by the projects'
					: 'Show the objects shared by the projects'}
				ariaLabel="Shared objects"
				active={paletteMemory.shared}
				aria-pressed={paletteMemory.shared}
				onclick={() => togglePaletteVisibility('shared')}
			/>
		</div>
		{#if places.length > 1}
			<div class="studio-palette__slots">
				<span id="studio-palette-slots-label">Where to add</span>
				<div
					class="studio-palette__slot-choices"
					role="radiogroup"
					aria-labelledby="studio-palette-slots-label"
				>
					{#each places as entry (entry.id)}
						<label class="studio-palette__slot studio-ellipsis" title={entry.label}>
							<input
								type="radio"
								class="sr-only"
								name="studio-palette-slot"
								value={entry.id}
								checked={entry.id === place?.id}
								onchange={() => (chosenPlaceId = entry.id)}
							/>
							{entry.label}
						</label>
					{/each}
				</div>
			</div>
		{/if}
		{#if paletteContext.categories.length > 0}
			<!-- shown with the list, for the block selected in it: selecting one does not move the others -->
			<div class="studio-palette__actions">
				{#if onPaletteItemAdd}
					<Button
						label={adding
							? 'Adding…'
							: `Add ${addableItem ? `${itemDisplayName(addableItem)} ` : ''}${paletteAdd.label}`}
						icon="mdi:plus"
						class={addableItem ? 'button-primary' : 'button-secondary'}
						disabled={!addableItem || adding || paletteLoading}
						onclick={addSelectedItem}
					/>
				{/if}
				<Button
					full={false}
					icon={favoriteSelected ? 'mdi:star' : 'mdi:star-outline'}
					class="studio-palette__star button-secondary"
					title={favoriteSelected ? 'Remove from the favorites' : 'Add to the favorites'}
					ariaLabel={favoriteSelected ? 'Remove from the favorites' : 'Add to the favorites'}
					disabled={!addableItem}
					onclick={() => togglePaletteFavorite(itemKey(addableItem))}
				/>
			</div>
		{/if}
		{#if addError}<div role="alert"><ReadableError error={addError} /></div>{/if}
	</div>

	<div class="studio-palette__content" aria-busy={paletteLoading}>
		{#if paletteContext.notice}
			<p class="studio-palette__notice" role="status">{paletteContext.notice}</p>
		{/if}
		{#if paletteLoading && paletteContext.categories.length > 0}
			<div class="studio-palette__pending layout-x-start-low" role="status">
				<span class="studio-spinner" aria-hidden="true"></span>
				<span>Updating palette for {paletteContextLabel(paletteRequestId)}</span>
			</div>
		{/if}
		{#if paletteLoading && paletteContext.categories.length === 0}
			<StudioEmptyState
				message={`Loading palette for ${paletteContextLabel(paletteRequestId)}`}
				loading
			/>
		{:else if paletteError}
			<StudioEmptyState>
				<div class="studio-palette__error layout-y-center-low" role="alert">
					<ReadableError error={paletteError} />
					<Button
						label="Retry"
						icon="mdi:refresh"
						class="button-secondary"
						full={false}
						onclick={retryPalette}
					/>
				</div>
			</StudioEmptyState>
		{:else if !selectedId}
			<StudioEmptyState message="No object selected" icon="mdi:cursor-default-click-outline" />
		{:else if filteredCategories.length === 0}
			{#if query.trim() && paletteContext.categories.length > 0}
				<!-- the search stays while objects are selected one after the other: what it hides here is told -->
				<StudioEmptyState icon="mdi:magnify">
					<span>No component matches “{query.trim()}” here</span>
					<Button
						label="Show all components"
						icon="mdi:close"
						class="button-secondary"
						full={false}
						onclick={() => (query = '')}
					/>
				</StudioEmptyState>
			{:else}
				<StudioEmptyState message="No component available" />
			{/if}
		{:else}
			<AccordionGroup
				class="studio-palette__categories"
				value={paletteOpenValues}
				onValueChange={({ value }) => {
					openedCategories = value;
					paletteCategoriesTouched = !query.trim();
				}}
				multiple
			>
				{#each filteredCategories as category, index (categoryKey(category, index))}
					<StudioSection
						value={categoryKey(category, index)}
						title={category.name}
						count={category.items?.length ?? 0}
						countVariant="number"
					>
						{#snippet panel()}
							<div class="studio-palette__items layout-grid-none-[8.2rem]">
								{#each category.items ?? [] as item (itemKey(item))}
									{@const selected = itemKey(item) === selectedPaletteItemKey}
									<button
										type="button"
										class="studio-palette__item layout-x-start-low"
										class:studio-palette__item--selected={selected}
										aria-label={itemDisplayName(item)}
										data-palette-item-key={itemKey(item)}
										aria-pressed={selected}
										title={itemTitle(item)}
										disabled={paletteLoading}
										draggable={paletteLoading ? 'false' : 'true'}
										onclick={() => selectPaletteItem(item)}
										ondblclick={addSelectedItem}
										ondragstart={(event) => onDragStart(event, item)}
										ondragend={(event) => {
											$draggedData = undefined;
											if (
												event.dataTransfer?.dropEffect &&
												event.dataTransfer.dropEffect !== 'none'
											) {
												rememberPaletteUse(itemKey(item));
											}
										}}
									>
										<span class="studio-palette__icon">
											{#if iconSource(item)}
												<AutoSvg src={iconSource(item)} alt="" class="h-5 w-5 object-contain" />
											{:else}
												<Ico icon={item.iconify || item.icon || 'mdi:cube-outline'} size={4} />
											{/if}
										</span>
										<span class="studio-palette__item-main">
											<span class="studio-palette__item-name studio-ellipsis">
												{itemDisplayName(item)}
											</span>
										</span>
										{#if paletteMemory.favorites.includes(itemKey(item))}
											<span class="studio-palette__favorite" aria-label="Favorite">
												<Ico icon="mdi:star" size={3} />
											</span>
										{/if}
									</button>
								{/each}
							</div>
						{/snippet}
					</StudioSection>
				{/each}
			</AccordionGroup>
		{/if}
	</div>
</div>

<style>
	.studio-palette {
		height: 100%;
		min-height: 0;
	}

	.studio-palette__content {
		min-height: 0;
		flex: 1;
		overflow: auto;
		padding: 0;
	}

	.studio-palette__error {
		max-width: 20rem;
	}

	.studio-palette__notice {
		border-bottom: 1px solid color-mix(in oklab, var(--color-warning-500) 30%, transparent);
		background: color-mix(in oklab, var(--color-warning-500) 12%, transparent);
		padding: 0.45rem 0.7rem;
		font-size: 0.75rem;
	}

	.studio-palette__pending {
		position: sticky;
		top: 0;
		z-index: 1;
		min-height: 2rem;
		border-bottom: 1px solid color-mix(in oklab, var(--color-primary-500) 22%, transparent);
		background: color-mix(in oklab, var(--color-surface-50-950) 94%, transparent);
		color: var(--color-surface-600-400);
		padding: 0.35rem 0.7rem;
		font-size: 0.72rem;
	}

	:global(.studio-palette__categories) {
		width: 100%;
	}

	.studio-palette__items {
		gap: 0.18rem;
		padding: 0.35rem;
	}

	.studio-palette__item {
		width: 100%;
		min-height: 2.25rem;
		border: 1px solid transparent;
		border-radius: 0.35rem;
		background: transparent;
		color: var(--color-surface-900-100);
		padding: 0.24rem 0.34rem;
		text-align: left;
	}

	.studio-palette__item:hover,
	.studio-palette__item--selected {
		border-color: color-mix(in oklab, var(--color-primary-500) 35%, transparent);
		background: color-mix(in oklab, var(--color-primary-500) 9%, transparent);
	}

	.studio-palette__item--selected {
		color: var(--color-primary-700-300);
	}

	.studio-palette__item:disabled {
		cursor: wait;
		opacity: 0.55;
	}

	.studio-palette__icon {
		display: grid;
		width: 1.35rem;
		height: 1.35rem;
		place-items: center;
		color: var(--color-primary-600-400);
	}

	.studio-palette__item-main {
		min-width: 0;
	}

	.studio-palette__filter {
		display: flex;
		align-items: center;
		gap: 0.2rem;
	}

	/* the slot of the target the blocks are added into, as a segmented control */
	.studio-palette__slots {
		display: flex;
		align-items: center;
		gap: 0.4rem;
		margin-top: 0.4rem;
		color: var(--studio-text-idle, var(--color-surface-700-300));
		font-size: 0.74rem;
		white-space: nowrap;
	}

	.studio-palette__slot-choices {
		display: flex;
		min-width: 0;
		flex: 1;
		flex-wrap: wrap;
		gap: 0.2rem;
	}

	.studio-palette__slot {
		position: relative;
		min-width: 0;
		flex: 1 1 auto;
		border: 1px solid var(--studio-line, var(--color-surface-200-800));
		border-radius: 0.25rem;
		padding: 0.15rem 0.4rem;
		text-align: center;
		cursor: pointer;
	}

	.studio-palette__slot:has(input:checked) {
		border-color: var(--color-primary-500);
		color: var(--studio-text-strong, var(--color-surface-950-50));
	}

	.studio-palette__slot:has(input:focus-visible) {
		outline: 2px solid var(--color-primary-500);
		outline-offset: 1px;
	}

	.studio-palette__actions {
		display: flex;
		align-items: stretch;
		gap: 0.35rem;
		margin-top: 0.4rem;
	}

	.studio-palette__actions :global(.studio-palette__star) {
		flex: 0 0 auto;
		height: auto;
	}

	.studio-palette__favorite {
		display: inline-flex;
		margin-left: auto;
		color: var(--color-warning-500);
	}

	.studio-palette__item-name {
		display: block;
		font-size: 0.72rem;
		font-weight: 650;
	}
</style>
