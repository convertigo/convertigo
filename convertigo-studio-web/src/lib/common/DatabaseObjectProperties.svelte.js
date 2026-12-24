import { call } from '$lib/utils/service';
import { SvelteSet } from 'svelte/reactivity';

const _categories = ['Base properties', 'Properties', 'Expert', 'Information'];

/**
 * @param {string | undefined} category
 * @returns {string}
 */
function normalizeCategory(category) {
	if (!category) {
		return 'Base properties';
	}
	return category.startsWith('@') ? category.slice(1) : category;
}

export function createDatabaseObjectProperties() {
	let id = $state('');
	let properties = $state([]);
	let loading = $state(false);
	let selectionLoadSerial = 0;
	let categories = $derived.by(() => {
		const propertyCategories = [
			...new SvelteSet(properties.map((p) => p.category).filter(Boolean))
		];
		const extraCategories = propertyCategories.filter(
			(category) => !_categories.includes(category)
		);
		const orderedCategories = [
			..._categories.filter(
				(category) =>
					category !== 'Properties' || properties.some((property) => property.category === category)
			),
			...extraCategories
		];
		return orderedCategories.map((c) => ({
			category: c,
			properties: properties.filter((p) => p.category == c)
		}));
	});
	let hasChanges = $derived(properties.some(propertyChanged));

	function propertyChanged(property) {
		return (
			property.value != property.originalValue ||
			('mode' in property && property.mode != property.originalMode)
		);
	}

	/** Reads the properties of an object; with keepTyped, the values typed and not saved yet stay. */
	async function onSelectionChange(e, keepTyped = false) {
		const nextId = e.selectedValue[0];
		const serial = ++selectionLoadSerial;
		id = nextId;
		loading = true;
		try {
			const res = await call('studio.properties.Get', {
				id: nextId
			});
			if (serial !== selectionLoadSerial || id !== nextId) {
				return;
			}
			if (keepTyped && !res?.properties) {
				return;
			}
			const typed = keepTyped ? getChanges() : [];
			properties = Object.entries(res?.properties ?? {}).map(([k, p]) => {
				const maskedString = p.isMasked === true && p.class === 'java.lang.String';
				const value = maskedString ? undefined : p.value;
				return {
					...p,
					displayName: k,
					value,
					originalValue: value,
					originalMode: p.mode,
					maskedString,
					hasMaskedValue: maskedString && (p.hasMaskedValue ?? Boolean(p.value)),
					category: normalizeCategory(p.category)
				};
			});
			for (const { name, value, mode } of typed) {
				const property = properties.find((candidate) => candidate.name === name);
				if (property) {
					property.value = value;
					if ('mode' in property) property.mode = mode;
				}
			}
		} finally {
			if (serial === selectionLoadSerial && id === nextId) {
				loading = false;
			}
		}
	}

	function cancel() {
		properties.forEach((p) => {
			p.value = p.originalValue;
			if ('mode' in p) {
				p.mode = p.originalMode;
			}
		});
	}

	function getChanges() {
		return properties.filter(propertyChanged);
	}

	/** @param {{ keepRefused?: boolean }} options keepRefused: the values the engine refuses stay typed, to correct them */
	async function save({ keepRefused = false } = {}) {
		const changes = getChanges();
		if (changes.length === 0) {
			return true;
		}
		const saveId = id;
		const submitted = changes.map(({ name, value, mode }) => ({ name, value, mode }));
		const res = await call('studio.properties.Set', {
			id: saveId,
			props: JSON.stringify(submitted),
			save: true
		});
		if (res?.done) {
			changes.forEach((p, index) => {
				const { value, mode } = submitted[index];
				if (p.maskedString) {
					p.hasMaskedValue = value !== '';
					if (p.value === value) {
						p.value = undefined;
					}
				} else {
					p.originalValue = value;
				}
				if ('mode' in p) {
					p.originalMode = mode;
				}
			});
			return true;
		}
		if (id === saveId) {
			// some of the values can be applied already
			onSelectionChange({ selectedValue: [saveId] }, keepRefused);
		}
		return false;
	}

	return {
		get id() {
			return id;
		},
		get categories() {
			return categories;
		},
		get properties() {
			return properties;
		},
		get hasChanges() {
			return hasChanges;
		},
		get loading() {
			return loading;
		},
		onSelectionChange: (e) => onSelectionChange(e),
		cancel,
		getChanges,
		save
	};
}
