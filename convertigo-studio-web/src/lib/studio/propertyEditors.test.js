import { describe, expect, it } from 'vitest';
import {
	asEditorValue,
	canOpenCodeProperty,
	choiceControl,
	findPrimaryEditorProperty,
	flowBindingExpression,
	flowBindingLiteralFieldText,
	flowBindingLiteralInput,
	flowBindingLiteralText,
	flowBindingLiteralTyped,
	flowBindingPreview,
	flowBindingRowPreview,
	flowExpressionBinding,
	flowLiteralBinding,
	getPropertyLanguage,
	hasOwnEditor,
	hasPropertyPossibleValues,
	isCodeEditorProperty,
	isIonProperty,
	isLongLine,
	isMonacoProperty,
	isPlainColor,
	isSamePropertyPickerTarget,
	isSemanticColorProperty,
	isSmartSourceProperty,
	isTypedReference,
	listItemNames,
	propertyHelp,
	proposesValues,
	SMART_TYPE_MODES,
	togglePropertyPickerTarget,
	writtenBooleanValues
} from './propertyEditors';

describe('Studio property editor language detection', () => {
	it('reads and writes the expression of a property, and nothing else, as its source has it', () => {
		const binding = JSON.stringify({ mode: 'expression', expression: 'page.total > 3' });
		expect(flowBindingExpression(binding)).toBe('page.total > 3');
		expect(flowBindingPreview(binding)).toBe('page.total > 3');
		expect(flowExpressionBinding('page.total > 3')).toBe(binding);
		expect(flowBindingExpression(flowExpressionBinding(' '))).toBeNull();
		expect(flowExpressionBinding(' @page.total')).toBe('@page.total');
		for (const other of [
			'text',
			{ mode: 'literal', value: 'a' },
			{ mode: 'expression', parts: [{ kind: 'expression', expression: 'a' }] }
		]) {
			expect(flowBindingExpression(other)).toBeNull();
		}
	});

	it('opens Convertigo expressions as JavaScript even before they contain code', () => {
		const row = {
			name: 'expression',
			displayName: 'Expression',
			class: 'java.lang.String',
			value: ''
		};

		expect(getPropertyLanguage(row, 'Project.sq:Sequence.st:Init')).toBe('javascript');
		expect(isMonacoProperty(row, 'Project.sq:Sequence.st:Init')).toBe(true);
		expect(isCodeEditorProperty(row, 'Project.sq:Sequence.st:Init')).toBe(true);
	});

	it('opens Convertigo conditions as JavaScript', () => {
		expect(
			getPropertyLanguage(
				{
					name: 'condition',
					displayName: 'Condition',
					class: 'java.lang.String',
					value: 'context.getAuthenticatedUser() != null'
				},
				'Project.sq:Sequence.st:if'
			)
		).toBe('javascript');
	});

	it('opens an object of a step as JavaScript, or as the JSON a picker gives', () => {
		const row = { name: 'values', flowKind: 'expression' };
		expect(getPropertyLanguage({ ...row, value: '{ id: input.id }' })).toBe('javascript');
		expect(getPropertyLanguage({ ...row, value: '{"id":"${input.id}"}' })).toBe('json');
		// the headers of a request, the columns of a table
		for (const flowKind of ['template', 'value', 'array']) {
			expect(getPropertyLanguage({ name: 'headers', flowKind, value: '[{ id: input.id }]' })).toBe(
				'javascript'
			);
		}
		expect(getPropertyLanguage({ name: 'headers', value: '{ id: input.id }' })).toBe('json');
	});

	it('keeps stronger structured language hints before expression defaults', () => {
		expect(
			getPropertyLanguage({
				displayName: 'XPath expression',
				class: 'java.lang.String',
				value: '/document/item'
			})
		).toBe('xml');
		expect(
			getPropertyLanguage({
				displayName: 'SQL query',
				class: 'java.lang.String',
				value: 'select * from table'
			})
		).toBe('sql');
		expect(
			getPropertyLanguage({
				displayName: 'JSON body',
				class: 'java.lang.String',
				value: '{}'
			})
		).toBe('json');
	});

	it('keeps the choices among values out of the code editor', () => {
		const rows = [
			{
				name: 'comment',
				displayName: 'Comment',
				class: 'java.lang.String',
				value: 'A sample',
				isMultiline: true
			},
			{
				name: 'jsonRoot',
				displayName: 'JSON object output',
				class: 'java.lang.String',
				value: 'docChildNodes',
				values: ['docNode', 'docChildNodes', 'docElement']
			}
		];

		expect(isMonacoProperty(rows[1], 'sampleKitchenSink')).toBe(false);
		expect(canOpenCodeProperty(rows[1], 'sampleKitchenSink')).toBe(false);
		expect(findPrimaryEditorProperty(rows, 'sampleKitchenSink')?.name).toBe('comment');
	});

	it('keeps step sources out of the code editor, which would save them as text', () => {
		const row = {
			name: 'sourceDefinition',
			displayName: 'Source definition',
			class: 'xmlizable',
			value: ['Project.sq:Sequence.st:Step', './document/item']
		};

		expect(isMonacoProperty(row, 'Project.sq:Sequence.st:Step')).toBe(false);
		expect(isCodeEditorProperty(row, 'Project.sq:Sequence.st:Step')).toBe(false);
		expect(canOpenCodeProperty(row, 'Project.sq:Sequence.st:Step')).toBe(false);
	});

	it('opens step SmartType script values as JavaScript', () => {
		const row = {
			name: 'value',
			displayName: 'Value',
			class: 'xmlizable',
			smartType: true,
			mode: 'script',
			value: 'context.getAuthenticatedUser()'
		};

		expect(getPropertyLanguage(row, 'Project.sq:Sequence.st:field')).toBe('javascript');
		expect(canOpenCodeProperty(row, 'Project.sq:Sequence.st:field')).toBe(true);
	});

	it('keeps structured Flow bindings out of the raw code editor', () => {
		const row = {
			name: 'loadingText',
			displayName: 'Loading text',
			class: 'java.lang.String',
			editorClass: 'flow-binding-editor',
			description: 'Literal, source or composed loading text',
			value: JSON.stringify({ mode: 'literal', value: 'Loading signature pad…' })
		};

		expect(isMonacoProperty(row, 'Project.frontend.SignaturePad')).toBe(false);
		expect(canOpenCodeProperty(row, 'Project.frontend.SignaturePad')).toBe(false);
	});

	it('treats NGX smart sources and scripted Ion properties as smart source values', () => {
		expect(
			isSmartSourceProperty({
				editorClass: 'NgxSmartSourcePropertyDescriptor',
				mode: 'script'
			})
		).toBe(true);
		expect(
			isSmartSourceProperty({
				kind: 'ion',
				mode: 'source'
			})
		).toBe(true);
		expect(
			isSmartSourceProperty({
				kind: 'ion',
				mode: 'plain'
			})
		).toBe(false);
	});

	it('detects Ion properties', () => {
		expect(isIonProperty({ kind: 'ion' })).toBe(true);
		expect(isIonProperty({ kind: 'dbo' })).toBe(false);
	});

	it('uses the Convertigo SmartType mode labels', () => {
		expect(SMART_TYPE_MODES.map((mode) => mode.text)).toEqual(['TX', 'JS', 'SC']);
	});
});

describe('Studio inline property picker', () => {
	it('does not repeat a root source selector but keeps named homonyms', () => {
		for (const category of ['route', 'event', 'props', 'theme']) {
			expect(
				flowBindingPreview({
					mode: 'source',
					source: { category, value: category },
					path: [
						{ kind: 'property', name: 'params' },
						{ kind: 'property', name: 'id' }
					]
				})
			).toBe(`${category}.params.id`);
		}
		for (const source of [
			{ category: 'local', name: 'local' },
			{ category: 'requestable', actionId: 'requestable' },
			{ category: 'iteration', scopeId: 'iteration' }
		]) {
			expect(flowBindingPreview({ mode: 'source', source, path: [] })).toBe(
				`${source.category}.${source.category}`
			);
		}
		expect(
			flowBindingPreview({ mode: 'source', source: { category: 'route', value: 'query' } })
		).toBe('route.query');
		expect(
			flowBindingPreview({
				mode: 'source',
				source: { category: 'route', value: 'route', label: 'Current route' }
			})
		).toBe('Current route');
	});

	it('shows the reference of the source until another one is chosen', () => {
		const value = JSON.stringify({ mode: 'source', source: { category: 'local', name: 'reason' } });
		const row = { value, originalValue: value, valueText: '@page.reason' };
		expect(flowBindingRowPreview(row)).toBe('@page.reason');
		const other = JSON.stringify({ mode: 'source', source: { category: 'local', name: 'note' } });
		expect(flowBindingRowPreview({ ...row, value: other })).toBe('local.note');
	});

	it('knows a typed reference from a text', () => {
		for (const text of [
			'@page.reason',
			' @row.key.id ',
			'@.orders_list.rows[0].total',
			'@.a#b.c',
			'@value'
		]) {
			expect(isTypedReference(text), text).toBe(true);
		}
		for (const text of ['@', 'anna@page.org', '@page.', '@page.reason now', '', 12]) {
			expect(isTypedReference(text), String(text)).toBe(false);
		}
	});

	it('takes the default of a property left alone as a literal, neither a reference nor a list', () => {
		expect(flowLiteralBinding('Label')).toEqual({ mode: 'literal', value: 'Label' });
		expect(flowBindingLiteralText('false')).toBe('false');
		expect(flowBindingLiteralText('@page.reason')).toBe('@page.reason');
		expect(flowLiteralBinding('')).toEqual({ mode: 'literal', value: '' });
		expect(flowLiteralBinding('@page.item')).toBeNull();
		expect(flowLiteralBinding('[{"label":"Title"}]')).toBeNull();
		expect(flowLiteralBinding({ mode: 'expression', expression: 'page.item' })).toBeNull();
	});

	it('names the row of a table and the item of a loop as the tree does', () => {
		const path = [{ kind: 'property', name: 'id' }];
		const read = (/** @type {string} */ scopeId) =>
			flowBindingPreview({
				mode: 'source',
				source: { category: 'iteration', scopeId, value: 'item' },
				path
			});
		expect(read('frontAst.slots.structure.children[0].slots.actions.children:row')).toBe('row.id');
		expect(read('books')).toBe('books.item.id');
	});

	it('renders source and composed bindings as human-readable expressions', () => {
		expect(
			flowBindingPreview({
				mode: 'source',
				source: { category: 'local', name: 'language' },
				path: []
			})
		).toBe('local.language');
		expect(
			flowBindingPreview({
				mode: 'expression',
				parts: [
					{ kind: 'source', source: { category: 'local', name: 'language' }, path: [] },
					{ kind: 'literal', value: ' is ok !' }
				]
			})
		).toBe('local.language + " is ok !"');
	});

	it('closes when the same property button is clicked again', () => {
		const current = { id: 'Project.Page.Text', propertyName: 'text', serial: 1 };

		expect(isSamePropertyPickerTarget(current, current)).toBe(true);
		expect(togglePropertyPickerTarget(current, current, 2)).toBeNull();
	});

	it('moves to another property without exposing a global property list', () => {
		const current = { id: 'Project.Page.Text', propertyName: 'text', serial: 1 };
		const next = { id: 'Project.Page.Text', propertyName: 'classes', value: '' };

		expect(togglePropertyPickerTarget(current, next, 2)).toEqual({ ...next, serial: 2 });
	});

	it('moves between the cells of a table and closes on the same cell', () => {
		const current = {
			id: 'P.sq:S.st:concat',
			propertyName: 'sourcesDefinition',
			row: 0,
			column: 1
		};
		const next = { ...current, row: 1 };

		expect(togglePropertyPickerTarget(current, next, 2)).toEqual({ ...next, serial: 2 });
		expect(togglePropertyPickerTarget(current, { ...current }, 2)).toBeNull();
	});
});

describe('Studio code property', () => {
	it('opens the code of a property in the code editor, whatever its name and length', () => {
		const row = {
			name: 'calculation',
			displayName: 'Calculation',
			class: 'java.lang.String',
			category: 'Base properties',
			editorClass: 'flow-text-editor',
			flowType: 'string',
			value: 'return rows;'
		};
		expect(canOpenCodeProperty(row)).toBe(false);
		expect(canOpenCodeProperty({ ...row, flowKind: 'code' })).toBe(true);
		expect(isCodeEditorProperty({ ...row, flowKind: 'code' })).toBe(true);
		expect(getPropertyLanguage({ ...row, flowKind: 'code' })).toBe('javascript');
		expect(canOpenCodeProperty({ ...row, flowKind: 'code', isDisabled: true })).toBe(false);
	});
});

describe('Studio color property', () => {
	it('keeps the color input for the only colors it can show', () => {
		expect(isPlainColor('#1a2B3c')).toBe(true);
		for (const value of ['primary', '', null, undefined, '#fff', 'var(--accent)', '#11223344']) {
			expect(isPlainColor(value), String(value)).toBe(false);
		}
	});
});

describe('Studio property choices', () => {
	it('uses declared choices for plain and literal binding values', () => {
		expect(hasPropertyPossibleValues({ value: 'medium', values: ['small', 'medium'] })).toBe(true);
		expect(
			hasPropertyPossibleValues({
				editorClass: 'flow-binding-editor',
				value: JSON.stringify({ mode: 'literal', value: 'medium' }),
				values: ['small', 'medium']
			})
		).toBe(true);
	});

	it('shows the few short choices side by side and the others in a list', () => {
		expect(choiceControl(['verbose', 'useType'])).toBe('segment');
		expect(choiceControl(['JXPath', 'Xalan'])).toBe('segment');
		expect(choiceControl(['all', 'docLiteral', 'rpc'])).toBe('combo');
		expect(choiceControl(['docNode', 'docChildNodes', 'docAttrAndChildNodes'])).toBe('combo');
		expect(
			choiceControl([
				{ value: '0', text: 'none' },
				{ value: '1', text: 'all' }
			])
		).toBe('segment');
		expect(choiceControl(['a', 'b', 'c', 'd'])).toBe('combo');
		// no value has no text to show on a button
		expect(choiceControl(['', 'low', 'high'])).toBe('combo');
	});

	it('chooses a boolean of a step written as true or false, and keeps the text of an expression', () => {
		const row = {
			flowType: 'boolean',
			flowKind: 'expression',
			value: 'true',
			originalValue: 'true'
		};
		expect(writtenBooleanValues(row)).toEqual(['false', 'true']);
		expect(writtenBooleanValues({ ...row, flowKind: 'value', value: 'false' })).toEqual([
			'false',
			'true'
		]);
		expect(writtenBooleanValues({ ...row, value: 'input.all' })).toBeNull();
		// typing over an expression does not lose its field in the middle of a word
		expect(writtenBooleanValues({ ...row, originalValue: 'input.all' })).toBeNull();
		expect(writtenBooleanValues({ ...row, value: '' })).toBeNull();
		expect(writtenBooleanValues({ ...row, flowType: 'string' })).toBeNull();
		// a boolean of the engine has its check box
		expect(writtenBooleanValues({ ...row, class: 'java.lang.Boolean' })).toBeNull();
	});

	it('takes a typed text beside the values a property proposes', () => {
		// the name of a parameter of a call: the inputs its requestable declares, and a name of its own
		const name = {
			name: 'name',
			class: 'java.lang.String',
			freeText: true,
			value: 'region',
			values: [
				{ value: 'minTotal', text: 'number, default 0' },
				{ value: 'limit', text: 'integer, default 10' },
				'region'
			]
		};
		expect(proposesValues(name)).toBe(true);
		// a name typed that is none of the proposals is no closed choice either
		expect(proposesValues({ ...name, value: 'country' })).toBe(true);
		expect(hasPropertyPossibleValues({ ...name, value: 'country' })).toBe(false);
		// a closed vocabulary, and a property that proposes nothing, stay what they were
		expect(proposesValues({ value: 'medium', values: ['small', 'medium'] })).toBe(false);
		expect(proposesValues({ freeText: true, value: 'medium', values: [] })).toBe(false);
		expect(proposesValues({ freeText: true, value: 'medium' })).toBe(false);
	});

	it('tells the whole help of a property at the foot of the panel', () => {
		// a property of a source: a bar is a character of its text
		expect(propertyHelp({ flowKind: 'enum', shortDescription: 'Sort order: asc | desc.' })).toBe(
			'Sort order: asc | desc.'
		);
		// a bean of the engine: a short text, then a long one written in HTML
		expect(
			propertyHelp({
				shortDescription:
					'Defines the timeout.|<p>In <b>seconds</b>.</p><ul><li>0: none</li><li>30: usual</li></ul>'
			})
		).toBe('Defines the timeout.\nIn seconds.\n0: none\n30: usual');
		expect(propertyHelp({ shortDescription: 'Same|Same' })).toBe('Same');
		expect(propertyHelp({})).toBe('');
	});

	it('keeps legacy values editable when they are outside a closed vocabulary', () => {
		expect(hasPropertyPossibleValues({ value: 'legacy', values: ['small', 'medium'] })).toBe(false);
	});

	it('keeps the text field of a value outside the vocabulary while one of its values is typed', () => {
		const row = { value: 'small', originalValue: 'legacy', values: ['small', 'smaller'] };
		expect(hasPropertyPossibleValues(row)).toBe(false);
		expect(hasPropertyPossibleValues({ ...row, originalValue: 'smaller' })).toBe(true);
		const literal = (/** @type {string} */ value) => JSON.stringify({ mode: 'literal', value });
		const binding = { ...row, editorClass: 'flow-binding-editor', value: literal('small') };
		expect(hasPropertyPossibleValues({ ...binding, originalValue: literal('legacy') })).toBe(false);
		// a reference is typed over in the same field
		expect(hasPropertyPossibleValues({ ...binding, originalValue: '@page.size' })).toBe(false);
		// a source replaced by a value in the editor of the property is no text being typed
		const source = JSON.stringify({ mode: 'source', source: 'input.size' });
		expect(hasPropertyPossibleValues({ ...binding, originalValue: source })).toBe(true);
	});

	it('recognizes semantic color vocabularies without property-name heuristics', () => {
		expect(
			isSemanticColorProperty({
				value: 'primary',
				values: ['neutral', 'primary', 'secondary', 'success', 'warning', 'danger']
			})
		).toBe(true);
		expect(
			isSemanticColorProperty({ value: 'primary', values: ['primary', 'outline', 'ghost'] })
		).toBe(false);
	});
});

describe('Studio literal of a binding', () => {
	const columns = [
		{ path: 'id', label: 'Order' },
		{ path: 'total', label: 'Total' }
	];
	const columnsText = '[{"path":"id","label":"Order"},{"path":"total","label":"Total"}]';
	/** @param {any} value @param {Record<string, any>} [row] */
	const literalRow = (value, row = {}) => ({
		editorClass: 'flow-binding-editor',
		value: JSON.stringify({ mode: 'literal', value }),
		...row
	});
	/** the binding the row stores for the text typed in its field, as the properties panel writes it */
	const stored = (input, row) =>
		JSON.stringify({ mode: 'literal', value: flowBindingLiteralInput(input, row) });

	it('displays an array or an object as compact JSON, never as its string coercion', () => {
		const row = literalRow(columns, { flowType: 'array' });
		expect(String(JSON.parse(row.value).value)).toBe('[object Object],[object Object]');
		expect(flowBindingLiteralText(row.value)).toBe(columnsText);
		expect(flowBindingLiteralText(literalRow({ path: 'id', visible: true }).value)).toBe(
			'{"path":"id","visible":true}'
		);
		expect(flowBindingLiteralText(literalRow(['a', 'b']).value)).toBe('["a","b"]');
		expect(flowBindingLiteralText(literalRow([]).value)).toBe('[]');
		expect(flowBindingLiteralText({ mode: 'literal', value: columns })).toBe(columnsText);
	});

	it('displays a scalar as today', () => {
		expect(flowBindingLiteralText(literalRow('Loading…').value)).toBe('Loading…');
		expect(flowBindingLiteralText(literalRow(12).value)).toBe(12);
		expect(flowBindingLiteralText(literalRow(false).value)).toBe(false);
		expect(flowBindingLiteralText(literalRow(null).value)).toBe('');
		expect(flowBindingLiteralText('')).toBe('');
		expect(flowBindingLiteralText(undefined)).toBe('');
		expect(flowBindingLiteralText('Label')).toBe('Label');
		expect(flowBindingLiteralText('@page.item')).toBe('@page.item');
		// a check box gives its text: the literal of a boolean stays a boolean
		expect(flowBindingLiteralInput('false', { flowType: 'boolean', value: 'true' })).toBe(false);
	});

	it('previews an array or an object as compact JSON', () => {
		expect(flowBindingPreview(literalRow(columns).value)).toBe(`Literal: ${columnsText}`);
		expect(flowBindingPreview({ mode: 'literal', value: { path: 'id' } })).toBe(
			'Literal: {"path":"id"}'
		);
		expect(flowBindingPreview({ mode: 'literal', value: [] })).toBe('Literal: []');
		expect(flowBindingPreview({ mode: 'literal', value: 'Loading…' })).toBe('Literal: Loading…');
		expect(flowBindingPreview({ mode: 'literal', value: 12 })).toBe('Literal: 12');
		expect(flowBindingPreview({ mode: 'literal', value: '' })).toBe('Literal: empty');
	});

	it('stores the JSON typed for an array or an object as a value of that kind', () => {
		const row = literalRow(columns, { flowType: 'array' });
		const edited = columnsText.replace('Order', 'Orders');
		expect(flowBindingLiteralInput(edited, row)).toEqual([
			{ path: 'id', label: 'Orders' },
			{ path: 'total', label: 'Total' }
		]);
		expect(stored(edited, row)).toBe(`{"mode":"literal","value":${edited}}`);
		expect(flowBindingLiteralInput(' [ ] ', row)).toEqual([]);
		// the kind of the current literal, without a declared type
		expect(flowBindingLiteralInput('["id"]', literalRow(columns))).toEqual(['id']);
		expect(flowBindingLiteralInput('{"path":"id"}', literalRow({ path: 'total' }))).toEqual({
			path: 'id'
		});
		expect(
			flowBindingLiteralInput('{"path":"id"}', literalRow('', { flowType: 'Object' }))
		).toEqual({ path: 'id' });
	});

	it('keeps as text what is not JSON of that kind, as today', () => {
		const row = literalRow(columns, { flowType: 'array' });
		for (const text of ['[{"path":', '', 'id, total', '{"path":"id"}', '12', '"id"', 'null']) {
			expect(flowBindingLiteralInput(text, row)).toBe(text);
		}
		expect(stored('[{"path":', row)).toBe('{"mode":"literal","value":"[{\\"path\\":"}');
		expect(flowBindingLiteralInput('[1]', literalRow({ path: 'id' }, { flowType: 'object' }))).toBe(
			'[1]'
		);
	});

	it('finds the kind again once the text typed is JSON again', () => {
		// the text that did not parse is the current literal: the declared type, else the original literal, tell the kind
		expect(flowBindingLiteralInput('[1,2]', literalRow('[1,', { flowType: 'array' }))).toEqual([
			1, 2
		]);
		expect(
			flowBindingLiteralInput('[1,2]', literalRow('[1,', { originalValue: literalRow([1]).value }))
		).toEqual([1, 2]);
		expect(flowBindingLiteralInput('[1,2]', literalRow('', { flowType: 'array' }))).toEqual([1, 2]);
		expect(flowBindingLiteralInput('[1,2]', { flowType: 'array' })).toEqual([1, 2]);
	});

	it('stores a scalar as today', () => {
		const text = literalRow('Loading…', { flowType: 'string' });
		expect(flowBindingLiteralInput('[1,2]', text)).toBe('[1,2]');
		expect(flowBindingLiteralInput('{"a":1}', text)).toBe('{"a":1}');
		expect(flowBindingLiteralInput('12', literalRow(5, { flowType: 'number' }))).toBe('12');
		expect(flowBindingLiteralInput(12, literalRow(5, { flowType: 'number' }))).toBe(12);
		expect(flowBindingLiteralInput(true, literalRow(false, { flowType: 'boolean' }))).toBe(true);
		expect(flowBindingLiteralInput('[1,2]', literalRow('medium'))).toBe('[1,2]');
		expect(flowBindingLiteralInput('[1,2]', {})).toBe('[1,2]');
		// a value that is not text is stored as it is, whatever the kind
		expect(flowBindingLiteralInput(true, literalRow(columns, { flowType: 'array' }))).toBe(true);
	});

	it('lets a declared scalar type win over a structured original literal', () => {
		const original = literalRow([1, 2]).value;
		for (const flowType of ['string', 'number', 'integer', 'boolean', 'String']) {
			const row = literalRow('abc', { flowType, originalValue: original });
			expect(flowBindingLiteralInput('[1]', row)).toBe('[1]');
			expect(stored('[1]', row)).toBe('{"mode":"literal","value":"[1]"}');
		}
		// no declared type: the original literal tells the kind
		expect(flowBindingLiteralInput('[1]', literalRow('abc', { originalValue: original }))).toEqual([
			1
		]);
	});

	describe('text shown by the field', () => {
		/** types a text in the field of the row, as the properties panel does: stores, then remembers */
		const type = (row, text) => {
			row.value = stored(text, row);
			return flowBindingLiteralTyped(text, row);
		};
		const numbers = () => {
			const row = literalRow([1], { flowType: 'array' });
			return { ...row, originalValue: row.value };
		};

		it('shows the compact JSON of a literal nobody typed', () => {
			const row = numbers();
			expect(flowBindingLiteralFieldText(row, undefined)).toBe('[1]');
			expect(flowBindingLiteralFieldText(literalRow('Loading…'), undefined)).toBe('Loading…');
		});

		it('keeps the text typed while it denotes the stored literal', () => {
			const row = numbers();
			// 1.05 typed digit by digit inside a closed array, with a space
			for (const text of ['[1.]', '[1.0]', '[1.05]', '[1.05, 2]', '[ 1.05, 2 ]']) {
				const typed = type(row, text);
				expect(flowBindingLiteralFieldText(row, typed)).toBe(text);
			}
			expect(row.value).toBe('{"mode":"literal","value":[1.05,2]}');
			// the same literal as the original one, typed another way
			const same = numbers();
			expect(flowBindingLiteralFieldText(same, type(same, '[1.0]'))).toBe('[1.0]');
			expect(same.value).toBe(same.originalValue);
		});

		it('shows the compact JSON again once the changes are applied', () => {
			const row = numbers();
			const typed = type(row, '[1, 2]');
			expect(flowBindingLiteralFieldText(row, typed)).toBe('[1, 2]');
			row.originalValue = row.value;
			expect(flowBindingLiteralFieldText(row, typed)).toBe('[1,2]');
		});

		it('shows the compact JSON again once the value is changed from elsewhere', () => {
			const row = numbers();
			const typed = type(row, '[1, 2]');
			// cancelled
			row.value = row.originalValue;
			expect(flowBindingLiteralFieldText(row, typed)).toBe('[1]');
			// another binding chosen in the picker
			row.value = JSON.stringify({ mode: 'literal', value: [3] });
			expect(flowBindingLiteralFieldText(row, typed)).toBe('[3]');
			// reset to the original value, as its compact JSON
			expect(flowBindingLiteralFieldText(row, type(row, '[1]'))).toBe('[1]');
		});

		it('shows a text that is not JSON and a scalar as they are typed, as today', () => {
			const row = numbers();
			expect(flowBindingLiteralFieldText(row, type(row, '[1,'))).toBe('[1,');
			const text = literalRow('abc', { flowType: 'string' });
			expect(flowBindingLiteralFieldText(text, type(text, 'abcd'))).toBe('abcd');
			const number = literalRow(5, { flowType: 'number' });
			expect(flowBindingLiteralFieldText(number, type(number, 12))).toBe(12);
			const flag = literalRow(false, { flowType: 'boolean' });
			expect(flowBindingLiteralFieldText(flag, type(flag, true))).toBe(true);
		});
	});

	it('opens an array holding objects as JSON in an editor, and lines as lines', () => {
		expect(asEditorValue(['first', 'second'])).toBe('first\nsecond');
		expect(asEditorValue([1, 2])).toBe('1\n2');
		expect(asEditorValue([{ path: 'id' }])).toBe(JSON.stringify([{ path: 'id' }], null, 2));
		expect(asEditorValue([['id']])).toBe(JSON.stringify([['id']], null, 2));
		expect(asEditorValue({ path: 'id' })).toBe(JSON.stringify({ path: 'id' }, null, 2));
		expect(asEditorValue(null)).toBe('');
		expect(asEditorValue(12)).toBe('12');
	});
});

describe('Studio editor of a provider beside the field of a property', () => {
	const row = (editorClass, flowType, more = {}) => ({ editorClass, flowType, value: '', ...more });

	it('is not offered when it would repeat the field', () => {
		expect(hasOwnEditor(row('flow-text-editor', 'string'))).toBe(false);
		expect(hasOwnEditor(row('flow-boolean-editor', 'boolean', { value: false }))).toBe(false);
		for (const type of ['string', 'number', 'integer', 'boolean']) {
			expect(hasOwnEditor(row('flow-literal-editor', type))).toBe(false);
		}
		const values = [{ value: 'context' }, { value: 'engine' }];
		expect(hasOwnEditor(row('flow-literal-editor', '', { value: 'engine', values }))).toBe(false);
		expect(hasOwnEditor(row('null', 'string'))).toBe(false);
		expect(hasOwnEditor({ editorClass: 'NgxSmartSourcePropertyDescriptor' })).toBe(false);
	});

	it('is offered to choose a source, to compose an expression and to edit a type of its own', () => {
		for (const kind of ['binding', 'expression', 'value', 'template']) {
			expect(hasOwnEditor(row(`flow-${kind}-editor`, 'boolean', { value: false }))).toBe(true);
			expect(hasOwnEditor(row(`flow-${kind}-editor`, 'string'))).toBe(true);
		}
		for (const kind of ['array', 'icon', 'color', 'path', 'schema', 'requestable', 'theme']) {
			expect(hasOwnEditor(row(`flow-${kind}-editor`, 'string'))).toBe(true);
		}
		for (const type of ['object', 'array', '']) {
			expect(hasOwnEditor(row('flow-literal-editor', type))).toBe(true);
		}
	});
});

describe('isLongLine', () => {
	it('gives the whole width to a text its half of the panel would cut', () => {
		expect(isLongLine('combo-text', 'current.values.dueDate < local.day')).toBe(true);
		expect(isLongLine('text', 'https://example.org/orders/list')).toBe(true);
		expect(isLongLine('text', 'local.orders')).toBe(false);
		expect(isLongLine('text', null)).toBe(false);
		expect(isLongLine('combo', 'a choice shown by its own control')).toBe(false);
	});
});

describe('listItemNames', () => {
	it('names the items of a list as its reader knows them', () => {
		expect(
			listItemNames(
				'[\n  { path: "label", label: "Dossier, ouvert", cellSlot: "cell2" },\n  { "path": "dueDate", "tones": { "a": "b" } },\n  "text",\n  3,\n]'
			)
		).toEqual(['Dossier, ouvert', 'dueDate', 'text', '3']);
		expect(listItemNames('[]')).toEqual([]);
		expect(listItemNames('[{ field: "status", value: "\\"]" }]')).toEqual(['status']);
	});
	it('leaves any other text as it is written', () => {
		for (const text of [
			'',
			'local.rows',
			'[...local.rows, "a"]',
			'["a"].concat(b)',
			'["a"',
			'{ a: 1 }'
		]) {
			expect(listItemNames(text)).toBeNull();
		}
	});
});

describe('the code of an error', () => {
	const row = { class: 'java.lang.String', category: 'Base properties', value: 'NOT_FOUND' };
	it('is a name, not a source', () => {
		expect(isMonacoProperty({ ...row, name: 'code', displayName: 'Error code' })).toBe(false);
		expect(canOpenCodeProperty({ ...row, name: 'status', displayName: 'Status code' })).toBe(false);
		expect(isMonacoProperty({ ...row, name: 'code', displayName: 'Code' })).toBe(true);
	});
});
