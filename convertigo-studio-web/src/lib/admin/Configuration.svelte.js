import ServiceHelper from '#lib/common/ServiceHelper.svelte.js';
import { call, checkArray } from '#lib/utils/service.js';

const SYMBOL_TOKEN = /\$\{[^}]+\}/;

function normalizeProperty(property) {
	if (property.type?.startsWith('Password') && property.value) {
		return { ...property, hasMaskedValue: true, value: null, originalValue: null };
	}
	if (!SYMBOL_TOKEN.test(property.originalValue)) {
		return { ...property };
	}
	return {
		...property,
		value: property.originalValue,
		title: property.value ? `Resolved value\n${property.value}` : undefined
	};
}

/** @type {any} */
let defValues = {
	categories: new Array(15).fill({
		name: '',
		displayName: null,
		property: new Array(10).fill({
			type: 'Text',
			description: null,
			value: '',
			originalValue: ''
		})
	})
};

let values = {
	/** @returns {Promise<boolean>} whether the engine took the values */
	updateConfigurations: async (property) => {
		const result = await call('configuration.Update', {
			'@_xml': true,
			configuration: { property }
		});
		const saved = result?.admin?.update?.status === 'ok';
		if (saved) {
			await values.refresh();
		}
		return saved;
	}
};

export default ServiceHelper({
	values,
	defValues,
	service: 'configuration.List',
	mapping: { categories: 'admin.category' },
	beforeUpdate: (data) => ({
		...data,
		categories: checkArray(data.categories).map((category) => ({
			...category,
			property: checkArray(category.property).map(normalizeProperty)
		}))
	})
});
