import { call } from '#lib/utils/service.js';
import { FOLDER_TYPE_IDS } from './folderTypes.js';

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
 * @property {string=} targetPath
 * @property {{ id?: string, label?: string }=} targetSlot
 * @property {{ id: string, label: string, path: string, slot: { id: string, label?: string } }=} addTarget
 */

/**
 * @typedef {Object} PaletteCategory
 * @property {string=} name
 * @property {PaletteItem[]=} items
 */

/**
 * @typedef {Object} PaletteSlot
 * @property {string} id
 * @property {string} label
 */

/**
 * Where a new object goes: next to the selected step of a Flow, or to a slot of the selection.
 * @typedef {{ id: string, label: string, position?: 'before' | 'after', slotId?: string }} PalettePlace
 */

/**
 * @typedef {{ categories: PaletteCategory[], positions?: string[], notice?: string }} PaletteAnswer positions: where a
 * new step goes next to this one, when it is a step of a Flow; notice: what is still to do to see all the objects
 */

/**
 * @param {string} id
 * @param {{ signal?: AbortSignal, timeoutMs?: number }} [options]
 * @returns {Promise<PaletteAnswer>}
 */
async function loadPaletteCategories(id, options = {}) {
	if (!id) {
		return { categories: [] };
	}
	// the palette shows its own error: a dialog at each selection would only repeat it
	const response = await call(
		'studio.palette.Get',
		{ id },
		{ ...options, silentError: () => true }
	);
	if (response?.aborted) {
		const error = new Error(
			response.timedOut ? 'Palette request timed out' : 'Palette request cancelled'
		);
		error.name = response.timedOut ? 'TimeoutError' : 'AbortError';
		throw error;
	}
	if (response?.isError || response?.error || response?.transportError || response?.offline) {
		const message = response?.error?.message ?? response?.error ?? 'Unable to load palette';
		throw new Error(String(message));
	}
	return {
		categories: Array.isArray(response?.categories) ? response.categories : [],
		positions: response?.positions?.length ? response.positions : undefined,
		...(response?.notice ? { notice: String(response.notice) } : {})
	};
}

/**
 * @param {string} id
 * @param {(id: string, options?: { signal?: AbortSignal, timeoutMs?: number }) => Promise<PaletteAnswer | PaletteCategory[]>} [loadCategories]
 * @param {{ signal?: AbortSignal, timeoutMs?: number }} [options]
 * @returns {Promise<{ id: string, fallbackFrom: string, categories: PaletteCategory[], positions?: string[], notice?: string }>}
 */
async function loadPaletteContext(id, loadCategories = loadPaletteCategories, options = {}) {
	const visited = [];
	let currentId = id;
	/** @type {string[] | undefined} */
	let positions;
	let notice = '';
	while (currentId && !visited.includes(currentId)) {
		visited.push(currentId);
		const answer = await loadCategories(currentId, options);
		const categories = Array.isArray(answer) ? answer : answer.categories;
		if (currentId === id && !Array.isArray(answer)) {
			positions = answer.positions;
			notice = answer.notice ?? '';
		}
		if (hasPaletteItems(categories)) {
			return {
				id: currentId,
				fallbackFrom: currentId === id ? '' : id,
				categories,
				positions,
				...(notice ? { notice } : {})
			};
		}
		currentId = parentPaletteId(currentId);
	}
	return { id, fallbackFrom: '', categories: [] };
}

/**
 * @param {PaletteCategory[]} categories
 * @returns {boolean}
 */
function hasPaletteItems(categories) {
	return categories.some((category) => (category.items ?? []).length > 0);
}

/**
 * The key of a palette item is the one of its block: the selection, the favorites and the last used
 * objects follow it, and the entries of a block offered for several slots share it.
 * @param {PaletteItem | null | undefined} item
 * @returns {string}
 */
function paletteItemKey(item) {
	return item?.id || item?.classname || item?.name || '';
}

/**
 * @param {PaletteItem[]} [items]
 * @returns {PaletteItem[]} the items without the ones whose key is already listed, which a keyed list refuses
 */
function uniquePaletteItems(items = []) {
	const keys = new Set();
	return items.filter((item) => {
		const key = paletteItemKey(item);
		if (keys.has(key)) {
			return false;
		}
		keys.add(key);
		return true;
	});
}

/**
 * @param {PaletteCategory[]} [categories]
 * @returns {PaletteSlot[]} the distinct slots of the target the items go to, in the order the service gives them
 */
function paletteSlots(categories = []) {
	/** @type {Map<string, PaletteSlot>} */
	const slots = new Map();
	for (const item of categories.flatMap((category) => category.items ?? [])) {
		const id = String(item?.targetSlot?.id ?? '');
		if (id && !slots.has(id)) {
			slots.set(id, { id, label: String(item.targetSlot?.label || id) });
		}
	}
	return [...slots.values()];
}

/**
 * The slots to choose among are the ones of the object the palette is computed for. The palette of a
 * parent, shown for a selection without its own, offers none: a block added to the selection does not
 * go to a slot of the parent.
 * @param {{ id?: string, fallbackFrom?: string, categories?: PaletteCategory[] }} context
 * @returns {PaletteSlot[]}
 */
function paletteChoosableSlots(context) {
	return context?.fallbackFrom ? [] : paletteSlots(context?.categories);
}

/**
 * The places offered for the selection, the default one first. A new step goes after the selected step of a Flow
 * unless another place is chosen: before it, or in one of its branches. Any other object takes it inside, in one
 * of its slots.
 * @param {{ id?: string, fallbackFrom?: string, categories?: PaletteCategory[], positions?: string[] }} context
 * @returns {PalettePlace[]}
 */
function palettePlaces(context) {
	const slots = paletteChoosableSlots(context);
	if (!context?.positions?.length) {
		return slots.map(({ id, label }) => ({ id, label, slotId: id }));
	}
	return [
		...context.positions.map((position) => ({
			id: `:${position}`,
			label: position === 'before' ? 'Before' : 'After',
			position: /** @type {'before' | 'after'} */ (position)
		})),
		...slots.map(({ id, label }) => ({ id, label: `In ${label}`, slotId: id }))
	];
}

/**
 * @param {{ id: string, fallbackFrom?: string, positions?: string[] }} context
 * @param {PalettePlace | undefined} place
 * @param {{ id: string, label: string }[]} [trail] the nodes from the project to the selection, as the tree names them
 * @returns {string} where the Add button of the palette adds, as "after Save", "in Else of If" or "to Flow"
 */
function palettePlaceLabel(context, place, trail) {
	const step = paletteTargetLabel(context.fallbackFrom || context.id, trail);
	if (place?.position) {
		return `${place.position} ${step}`;
	}
	return context.positions?.length && place
		? `${place.label[0].toLowerCase()}${place.label.slice(1)} of ${step}`
		: `to ${paletteTargetLabel(context.id, trail)}`;
}

/**
 * @param {PaletteItem | undefined} item
 * @param {{ id: string, fallbackFrom?: string, positions?: string[] }} context
 * @param {PalettePlace | undefined} place
 * @param {string} selectedId
 * @param {{ id: string, label: string }[]} trail
 * @returns {{ item: PaletteItem | undefined, parentId: string, position: 'inside' | 'before' | 'after',
 *  label: string }}
 */
function resolvePaletteAdd(item, context, place, selectedId, trail) {
	const addTarget = item?.addTarget;
	if (addTarget && !place?.position && !context.fallbackFrom && context.id === selectedId) {
		return {
			item: { ...item, targetPath: addTarget.path, targetSlot: addTarget.slot },
			parentId: addTarget.id,
			position: /** @type {const} */ ('inside'),
			label: `to ${addTarget.label}`
		};
	}
	const targetId = place?.position ? context.fallbackFrom || context.id : context.id;
	return {
		item,
		parentId: targetId === selectedId ? '' : targetId,
		position: place?.position ?? 'inside',
		label: palettePlaceLabel(context, place, trail)
	};
}

/**
 * @param {PaletteSlot[]} slots
 * @param {string} [chosen]
 * @returns {string} the slot the palette lists its blocks for: the chosen one, the first one by default, and none
 * unless the target offers several slots
 */
function paletteSlotId(slots, chosen = '') {
	if (slots.length < 2) {
		return '';
	}
	return slots.some((slot) => slot.id === chosen) ? chosen : slots[0].id;
}

/**
 * A target with several slots, as the branches of a condition, is offered each block once per slot.
 * @param {PaletteCategory[]} [categories]
 * @param {string} [slotId] the slot chosen among several ones
 * @returns {(PaletteCategory & { items: PaletteItem[] })[]} the categories with each block once: its entry for
 * the slot, or the one of no slot
 */
function paletteCategoriesForSlot(categories = [], slotId = '') {
	return categories.map((category) => ({
		...category,
		items: uniquePaletteItems(
			(category.items ?? []).filter(
				(item) => !slotId || !item?.targetSlot?.id || item.targetSlot.id === slotId
			)
		)
	}));
}

/**
 * @param {PaletteCategory[]} categories the categories of the chosen slot
 * @param {string} key the key of a block
 * @returns {PaletteItem | undefined} the entry of the block the palette adds to its target
 */
function findPaletteItem(categories, key) {
	return key
		? categories
				.flatMap((category) => category.items ?? [])
				.find((item) => paletteItemKey(item) === key)
		: undefined;
}

/**
 * @param {PaletteCategory[]} categories
 * @param {string} key the key of the selected block
 * @param {PaletteCategory[]} shown the categories as the palette shows them
 * @returns {PaletteItem | undefined} the selected block, or the only one shown: it needs no choice
 */
function paletteItemToAdd(categories, key, shown = categories) {
	const items = uniquePaletteItems(shown.flatMap((category) => category.items ?? []));
	return findPaletteItem(categories, key) ?? (items.length === 1 ? items[0] : undefined);
}

/**
 * @param {string | undefined} name the block to add, whose name may say it already ("Add input")
 * @param {string} place
 * @returns {string}
 */
function paletteAddText(name, place) {
	return name && /^add\b/i.test(name)
		? `${name} ${place}`
		: `Add ${name ? `${name} ` : ''}${place}`;
}

/**
 * The categories that hold what is searched, the ones where a name holds it first, and these names first in each.
 * @template {{ name?: string, items?: PaletteItem[] }} T
 * @param {T[]} categories
 * @param {string} query
 * @returns {T[]}
 */
function searchPaletteCategories(categories, query) {
	const needle = query.trim().toLowerCase();
	/** @param {(string | undefined)[]} texts */
	const holds = (...texts) =>
		texts
			.map((text) => text ?? '')
			.join(' ')
			.toLowerCase()
			.includes(needle);
	/** @param {PaletteItem} item */
	const named = (item) => Number(!holds(item.name));
	return categories
		.map((category) => ({
			...category,
			items: (category.items ?? [])
				.filter((item) =>
					holds(category.name, item.name, item.classname, item.shortDescriptionText)
				)
				.sort((a, b) => named(a) - named(b))
		}))
		.filter((category) => category.items.length > 0)
		.sort((a, b) => named(a.items[0]) - named(b.items[0]));
}

/**
 * Resolved assets take precedence over the symbolic icon name of a descriptor.
 * An Iconify identifier is not a file accepted by studio.dbo.GetIcon.
 * @param {PaletteItem} item
 * @returns {string}
 */
function paletteIconPath(item) {
	return (
		[item.iconSvg, item.iconFile32, item.iconFile16, item.iconFile, item.icon].find(
			(icon) =>
				typeof icon === 'string' &&
				icon.trim() &&
				!/^[A-Za-z][A-Za-z0-9_-]*:[A-Za-z0-9_.-]+$/.test(icon)
		) ?? ''
	);
}

/**
 * @param {string} id
 * @returns {string}
 */
function paletteContextLabel(id) {
	const segment =
		String(id ?? '')
			.split('.')
			.at(-1) ?? '';
	const name = (segment.includes(':') ? segment.slice(segment.indexOf(':') + 1) : segment)
		.replace(/^authoring_(?:route_)?/, '')
		.replaceAll('_', ' ')
		.replace(/([a-z0-9])([A-Z])/g, '$1 $2')
		.trim();
	return name ? `${name[0].toUpperCase()}${name.slice(1)}` : 'selection';
}

/**
 * The object the blocks of the palette are added to, a folder of the tree being the selection itself. The id of an
 * object of a page tells its file, and a name is not spelled another way: the name the tree gives it is told.
 * @param {string} id
 * @param {{ id: string, label: string }[]} [trail]
 * @returns {string}
 */
function paletteTargetLabel(id, trail = []) {
	const shown = trail.find((node) => node.id === id)?.label;
	// a step reads as a whole sentence in the tree: its own name is shorter
	if (shown && !/\.flow\.(?!.*\.authoring_)/.test(id)) {
		// without the properties it shows after its name
		return shown.split(' · ')[0];
	}
	return !id || /:[a-z]{2,4}$/.test(id)
		? 'selection'
		: paletteContextLabel(id.replace(/\.(?:entity|field)_([^.]+)$/, '.$1'));
}

/**
 * @param {string} id
 * @returns {string}
 */
function parentPaletteId(id) {
	if (!id) {
		return '';
	}
	const virtualFolder = id.match(/^(.*):([a-z]{2,4})$/);
	if (virtualFolder?.[1] && FOLDER_TYPE_IDS.has(virtualFolder[2])) {
		return virtualFolder[1];
	}
	const typedObject = id.match(/^(.*)\.([a-z]{2,4}):[^.:]+$/);
	if (typedObject?.[1] && FOLDER_TYPE_IDS.has(typedObject[2])) {
		if (typedObject[2] === 'st' && typedObject[1].includes('.st:')) {
			return typedObject[1];
		}
		return `${typedObject[1]}:${typedObject[2]}`;
	}
	const complexTypedObject = id.match(/^(.*)\.([a-z]{2,4}):(.+)$/);
	if (complexTypedObject?.[1] && FOLDER_TYPE_IDS.has(complexTypedObject[2])) {
		const parentId = complexTypedObject[1];
		const objectName = complexTypedObject[3];
		if (!objectName.includes('.')) {
			if (complexTypedObject[2] === 'st' && parentId.includes('.st:')) {
				return parentId;
			}
			return `${parentId}:${complexTypedObject[2]}`;
		}
	}
	const lastDot = id.lastIndexOf('.');
	if (lastDot > 0) {
		return id.slice(0, lastDot);
	}
	const lastColon = id.lastIndexOf(':');
	if (lastColon > 0) {
		return id.slice(0, lastColon);
	}
	return '';
}

export {
	findPaletteItem,
	hasPaletteItems,
	loadPaletteCategories,
	loadPaletteContext,
	paletteAddText,
	paletteCategoriesForSlot,
	paletteChoosableSlots,
	paletteContextLabel,
	paletteTargetLabel,
	paletteIconPath,
	paletteItemToAdd,
	paletteItemKey,
	palettePlaceLabel,
	palettePlaces,
	paletteSlotId,
	paletteSlots,
	parentPaletteId,
	resolvePaletteAdd,
	uniquePaletteItems,
	searchPaletteCategories
};
