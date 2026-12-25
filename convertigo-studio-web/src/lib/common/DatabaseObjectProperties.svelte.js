import { call, toaster } from '#lib/utils/service.js';
import { SvelteSet } from 'svelte/reactivity';
import Authentication from './Authentication.svelte.js';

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

/**
 * Why the engine refuses a value, without the name of the layer that tells it.
 * @param {any} content the answer
 * @returns {string} empty for another failure, as a lost session or an error of the engine itself
 */
function refusal(content) {
	const message = String(content?.error?.message ?? '');
	return String(content?.error?.exception ?? '').endsWith('.EngineException') &&
		!message.startsWith('Unable to ')
		? message.replace(/^Flow \w+ mutation failed: /, '')
		: '';
}

export function createDatabaseObjectProperties() {
	let id = $state('');
	let properties = $state([]);
	/** the object of these properties, until those of the object selected are read */
	let propertiesId = '';
	/** the errors and warnings the engine tells on the object, as the object of a frontend page has them */
	let diagnostics = $state([]);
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
	let valid = $derived(
		properties.every(
			(property) =>
				property.validation?.value !== property.value ||
				property.validation?.valid !== false ||
				// refused by the engine: it can be applied again, as once its cause is corrected elsewhere
				property.validation.refused
		)
	);

	function updateDraft(name, value, validation = {}) {
		const property = properties.find((candidate) => candidate.name === name);
		if (!property) return;
		property.value = value;
		property.validation = { ...validation, value };
	}

	function propertyChanged(property) {
		// a table or a source is an array: it changed when its content changed
		const valueChanged =
			Array.isArray(property.value) || Array.isArray(property.originalValue)
				? JSON.stringify(property.value) !== JSON.stringify(property.originalValue)
				: property.value != property.originalValue;
		return (
			valueChanged ||
			('mode' in property && property.mode != property.originalMode) ||
			// a nillable value set to null or given a value again
			('isNull' in property && property.isNull !== property.originalIsNull)
		);
	}

	/** Changes the value of a property: typing in a null value gives it one, the original value makes it null again. */
	function setValue(property, value) {
		property.value = value;
		if ('isNull' in property) {
			property.isNull = property.originalIsNull && value == property.originalValue;
		}
	}

	/** Reads the properties of an object; those of the object shown keep the values typed and not applied yet. */
	async function onSelectionChange(e) {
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
			if (!res?.properties) {
				// not read: the properties of this object stay, those of another one go
				if (propertiesId !== nextId) {
					propertiesId = '';
					properties = [];
					diagnostics = [];
				}
				return;
			}
			diagnostics = Array.isArray(res.diagnostics) ? res.diagnostics : [];
			const typed = propertiesId === nextId ? getChanges() : [];
			propertiesId = nextId;
			properties = Object.entries(res.properties).map(([k, p]) => {
				const maskedString = p.isMasked === true && p.class === 'java.lang.String';
				const value = maskedString ? undefined : p.value;
				return {
					...p,
					displayName: p.displayName || k,
					value,
					originalValue: value,
					originalMode: p.mode,
					originalIsNull: p.isNull,
					maskedString,
					hasMaskedValue: maskedString && (p.hasMaskedValue ?? Boolean(p.value)),
					category: normalizeCategory(p.category)
				};
			});
			for (const { name, value, mode, isNull, validation } of typed) {
				const property = properties.find((candidate) => candidate.name === name);
				if (property) {
					Object.assign(property, { value, validation });
					if ('mode' in property) property.mode = mode;
					if ('isNull' in property) property.isNull = isNull;
				}
			}
		} finally {
			if (serial === selectionLoadSerial && id === nextId) {
				loading = false;
			}
		}
	}

	function cancel(changes = properties) {
		changes.forEach((p) => {
			p.value = p.originalValue;
			delete p.validation;
			if ('mode' in p) {
				p.mode = p.originalMode;
			}
			if ('isNull' in p) {
				p.isNull = p.originalIsNull;
			}
		});
	}

	function getChanges() {
		return properties.filter(propertyChanged);
	}

	/**
	 * @param {{ persist?: boolean, onSaved?: (id: string, result: any) => void | Promise<void>, alsoIds?: string[], keepRefused?: boolean, showRefused?: boolean }} options
	 *  alsoIds: the other selected objects, which get the same properties when they are of the same type,
	 *  as the properties of the Eclipse Studio for several selected objects, their name apart
	 *  keepRefused: the values the engine refuses stay typed, to correct them
	 *  showRefused: the caller shows the validation of the properties; the code of a step the engine
	 *  refuses stays in its field with the reason, and the other changes are applied without it
	 */
	async function save({ showRefused = false, ...options } = {}) {
		if (!valid) return false;
		const changes = getChanges();
		if (changes.length === 0) {
			return true;
		}
		if (!showRefused || !changes.every((property) => property.flowKind)) {
			return saveChanges(changes, options);
		}
		// the object may be left meanwhile: its changes still go to it, also once one of them renamed it
		let saveId = propertiesId;
		const onSaved = async (savedId, result) => {
			if (savedId === saveId) saveId = result.selectedId || result.id || saveId;
			await options.onSaved?.(savedId, result);
		};
		let done = true;
		for (const property of changes) {
			done = (await saveChanges([property], { ...options, onSaved, saveId, showRefused })) && done;
		}
		return done;
	}

	/**
	 * @param {any[]} changes
	 * @param {any} options those of save, and the object the changes are for
	 */
	async function saveChanges(
		changes,
		{
			persist = true,
			onSaved,
			alsoIds = [],
			keepRefused = false,
			showRefused = false,
			saveId = propertiesId
		}
	) {
		const submitted = changes.map((property) => {
			if (property.maskedString) {
				const { name, value, mode, isNull } = property;
				return { name, value: value ?? '', mode, isNull };
			}
			const copy = { ...property };
			delete copy.validation;
			return copy;
		});
		const res = await call(
			'studio.properties.Set',
			{
				id: saveId,
				props: JSON.stringify(submitted),
				save: persist
			},
			...(showRefused ? [{ silentError: (_text, content) => !!refusal(content) }] : [])
		);
		if (res?.done) {
			changes.forEach((p, index) => {
				const { value, mode, isNull } = submitted[index];
				if (p.maskedString) {
					p.hasMaskedValue = !isNull && value !== '';
					if (p.value === value) {
						p.value = undefined;
					}
				} else {
					p.originalValue = value;
					// the text of the reference it held before
					delete p.valueText;
				}
				if ('mode' in p) {
					p.originalMode = mode;
				}
				if ('isNull' in p) {
					p.originalIsNull = isNull;
				}
			});
			await createUndefinedSymbols(saveId, res.undefinedSymbols);
			await deleteUnusedVariables(res.unusedVariables);
			if (res.notice) {
				// what the change does beyond the object, as a template changed deletes the packages
				toaster.info({ description: String(res.notice) });
			}
			await onSaved?.(saveId, res);
			const shared = submitted.filter((property) => property.name !== 'name');
			for (const otherId of shared.length ? alsoIds : []) {
				const other = await call('studio.properties.Set', {
					id: otherId,
					props: JSON.stringify(shared),
					save: persist,
					sameAs: saveId
				});
				if (other?.done) {
					await onSaved?.(otherId, other);
				}
			}
			return true;
		}
		if (res?.silentError) {
			for (const { name, value } of submitted) {
				// the properties can have been read again since
				const property = id === saveId && properties.find((shown) => shown.name === name);
				if (property) {
					property.validation = { value, valid: false, refused: true, error: refusal(res) };
				}
			}
			return false;
		}
		if (id === saveId) {
			if (!keepRefused) {
				// refused: its value comes back, unless another one was typed since
				cancel(
					changes.filter((property, index) => (property.value ?? '') === submitted[index].value)
				);
			}
			onSelectionChange({ selectedValue: [saveId] });
		}
		return false;
	}

	/**
	 * Offers to create the global symbols the properties use and the engine does not know, as the Eclipse
	 * Studio does after a property is set: the symbols get an empty value, their project is marked else.
	 * @param {string} objectId
	 * @param {any} symbols
	 */
	/**
	 * Offers to delete the variables a changed SQL query or HTTP path no longer uses, as the Eclipse Studio asks.
	 * Only the web Studio deletes objects: without it, the administration does not ask.
	 * @param {any} variables the full names of the variables
	 */
	async function deleteUnusedVariables(variables) {
		const ids = Array.isArray(variables) ? variables.map(String) : [];
		if (
			!ids.length ||
			!Authentication.webStudio ||
			typeof window === 'undefined' ||
			!window.confirm(
				`The variable${ids.length > 1 ? 's' : ''} ${ids.map((variable) => variable.split(/[.:]/).pop()).join(', ')} ${ids.length > 1 ? 'are' : 'is'} no longer used.\n\nDelete ${ids.length > 1 ? 'them' : 'it'}?`
			)
		) {
			return;
		}
		for (const variable of ids) {
			await call('studio.dbo.Remove', { id: variable });
		}
	}

	async function createUndefinedSymbols(objectId, symbols) {
		const names = Array.isArray(symbols) ? symbols.map(String) : [];
		if (
			!names.length ||
			typeof window === 'undefined' ||
			!window.confirm(
				`The global symbol${names.length > 1 ? 's' : ''} ${names.join(', ')} ${names.length > 1 ? 'are' : 'is'} undefined.\n\nCreate ${names.length > 1 ? 'them' : 'it'} with an empty value?`
			)
		) {
			return;
		}
		await call('studio.project.DeclareSymbols', {
			projectName: objectId.split(/[.:/]/)[0],
			symbols: JSON.stringify(names)
		});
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
		get diagnostics() {
			return diagnostics;
		},
		get hasChanges() {
			return hasChanges;
		},
		get valid() {
			return valid;
		},
		get loading() {
			return loading;
		},
		onSelectionChange,
		updateDraft,
		setValue,
		cancel,
		getChanges,
		save
	};
}
