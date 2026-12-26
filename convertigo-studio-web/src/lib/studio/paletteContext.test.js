import { describe, expect, it } from 'vitest';
import {
	findPaletteItem,
	loadPaletteContext,
	paletteAddText,
	paletteCategoriesForSlot,
	paletteChoosableSlots,
	paletteContextLabel,
	paletteIconPath,
	paletteItemKey,
	paletteItemToAdd,
	palettePlaceLabel,
	palettePlaces,
	paletteSlotId,
	paletteSlots,
	paletteTargetLabel,
	parentPaletteId,
	resolvePaletteAdd,
	searchPaletteCategories,
	uniquePaletteItems
} from './paletteContext';

describe('Studio palette add target', () => {
	const id = 'Project.Engine.frontends.web.authoring_orders';
	const trail = [{ id, label: 'Commandes' }];
	const slot = { id: 'children', label: 'Content' };
	const addTarget = {
		id: `${id}.structure.authoring_pageShell`,
		label: 'pageShell',
		path: 'frontends.web.orders.structure.pageShell',
		slot
	};
	const item = { id: 'select', targetSlot: { id: 'structure' }, addTarget };

	it('uses the same destination for the label and the mutation', () => {
		expect(resolvePaletteAdd(item, { id }, undefined, id, trail)).toEqual({
			item: { ...item, targetPath: addTarget.path, targetSlot: slot },
			parentId: addTarget.id,
			position: 'inside',
			label: 'to pageShell'
		});
		expect(item.targetSlot.id).toBe('structure');
	});

	it('keeps the normal label and target without an applicable destination', () => {
		const event = { id: 'mount' };
		expect(resolvePaletteAdd(event, { id }, undefined, id, trail)).toMatchObject({
			item: event,
			parentId: '',
			label: 'to Commandes'
		});
		const explicitId = `${id}.authoring_text`;
		expect(
			resolvePaletteAdd(item, { id, fallbackFrom: explicitId }, undefined, explicitId, trail)
		).toMatchObject({ item, parentId: id, label: 'to Commandes' });
	});

	it('adds to the advertised parent when the palette is revealed from a child', () => {
		const outerCard = `${id}.structure.authoring_outerCard`;
		const innerCard = `${outerCard}.authoring_innerCard`;
		const text = { id: 'text' };
		expect(
			resolvePaletteAdd(text, { id: outerCard }, undefined, innerCard, [
				{ id: outerCard, label: 'Outer card' },
				{ id: innerCard, label: 'Inner card' }
			])
		).toEqual({ item: text, parentId: outerCard, position: 'inside', label: 'to Outer card' });
	});
});

describe('Studio palette icon assets', () => {
	it('uses a resolved SVG instead of the descriptor symbolic icon', () => {
		expect(
			paletteIconPath({
				icon: 'mdi:equal',
				iconify: 'mdi:equal',
				iconSvg: '/cache/flow-icons-v2/equal.svg',
				iconFile32: '/cache/flow-icons-v2/equal_32x32.png'
			})
		).toBe('/cache/flow-icons-v2/equal.svg');
	});

	it('supports resolved raster assets and ordinary DBO icons', () => {
		expect(paletteIconPath({ icon: 'mdi:equal', iconFile32: '/cache/equal_32x32.png' })).toBe(
			'/cache/equal_32x32.png'
		);
		expect(paletteIconPath({ icon: '/beans/images/sequence_32x32.png' })).toBe(
			'/beans/images/sequence_32x32.png'
		);
		expect(paletteIconPath({ icon: 'workspace:cache/example.svg' })).toBe(
			'workspace:cache/example.svg'
		);
	});

	it('never sends a symbolic icon identifier to the image service', () => {
		expect(paletteIconPath({ icon: 'mdi:equal' })).toBe('');
		expect(paletteIconPath({ iconFile32: 'mdi:equal', iconFile: '/cache/equal.svg' })).toBe(
			'/cache/equal.svg'
		);
		expect(paletteIconPath({})).toBe('');
	});
});

describe('Studio palette parent context', () => {
	it('uses visible typed folders before their owning database object', () => {
		expect(parentPaletteId('Project.sq:Sequence.st:Step')).toBe('Project.sq:Sequence:st');
		expect(parentPaletteId('Project.sq:Sequence:st')).toBe('Project.sq:Sequence');
		expect(parentPaletteId('Project.sq:Sequence')).toBe('Project:sq');
		expect(parentPaletteId('Project:sq')).toBe('Project');
	});

	it('keeps structured children below their source container first', () => {
		expect(parentPaletteId('Project.sq:Sequence.st:"field1" : ""')).toBe('Project.sq:Sequence:st');
		expect(parentPaletteId('Project.sq:Sequence.st:object.field')).toBe(
			'Project.sq:Sequence.st:object'
		);
		expect(parentPaletteId('Project.sq:Sequence.st:object.st:field')).toBe(
			'Project.sq:Sequence.st:object'
		);
		expect(parentPaletteId('Project.sq:Sequence.st:object')).toBe('Project.sq:Sequence:st');
	});

	it('formats the pending target without exposing virtual authoring prefixes', () => {
		expect(paletteContextLabel('Project.FlowEngine.frontends.authoring_route_large_lists')).toBe(
			'Large lists'
		);
		expect(paletteContextLabel('Project.FlowEngine.frontends.authoring_introTitle')).toBe(
			'Intro Title'
		);
	});

	it('names the object the blocks are added to', () => {
		expect(paletteTargetLabel('Project.FlowEngine.entities.entity_TrackedItem')).toBe(
			'Tracked Item'
		);
		expect(paletteTargetLabel('Project.sq:Sequence')).toBe('Sequence');
		expect(paletteTargetLabel('Project:sq')).toBe('selection');
		const page = 'P.FlowEngine.frontends.web.authoring_page_src_routes_page_flow_svelte';
		const trail = [
			{ id: 'P', label: 'P' },
			{ id: page, label: 'Orders' }
		];
		expect(paletteTargetLabel(page, trail)).toBe('Orders');
		expect(paletteTargetLabel(`${page}.authoring_title`, trail)).toBe('Title');
		const table = {
			id: `${page}.authoring_items`,
			label: 'items · entity: Order · columns: Title'
		};
		expect(paletteTargetLabel(table.id, [...trail, table])).toBe('items');
		expect(paletteTargetLabel('')).toBe('selection');
		// a name is told as its author wrote it, a step by its name
		const named = [
			{ id: 'Shop2_dev', label: 'Shop2_dev' },
			{ id: 'Shop2_dev.sq:client_orders', label: 'client_orders' },
			{ id: 'Shop2_dev.sq:client_orders.flow.list', label: 'list Order -> local.page' }
		];
		expect(named.map(({ id }) => paletteTargetLabel(id, named))).toEqual([
			'Shop2_dev',
			'client_orders',
			'List'
		]);
	});

	it('tells what the button adds, once', () => {
		expect(paletteAddText('If', 'after Save')).toBe('Add If after Save');
		expect(paletteAddText('Add input', 'to Inputs')).toBe('Add input to Inputs');
		expect(paletteAddText('Address', 'to Form')).toBe('Add Address to Form');
		expect(paletteAddText(undefined, 'to Form')).toBe('Add to Form');
	});

	it('shows first the blocks whose name holds what is searched', () => {
		const categories = [
			{
				name: 'Core',
				items: [
					{ id: 'try', name: 'try', shortDescriptionText: 'Catches the error of a call.' },
					{ id: 'log', name: 'log' }
				]
			},
			{
				name: 'Requests',
				items: [
					{ id: 'caller', name: 'caller', shortDescriptionText: 'Who calls.' },
					{ id: 'wait', name: 'wait', shortDescriptionText: 'Waits after a call.' },
					{ id: 'call', name: 'requestable.call' }
				]
			}
		];
		const shown = (query) =>
			searchPaletteCategories(categories, query).map(
				({ name, items }) => `${name}: ${items.map(({ id }) => id)}`
			);
		expect(shown(' Call ')).toEqual(['Requests: caller,call,wait', 'Core: try']);
		expect(shown('')).toEqual(['Core: try,log', 'Requests: caller,wait,call']);
		expect(shown('nothing')).toEqual([]);
	});

	it('adds the selected block, or the only one there is without a choice', () => {
		const field = { id: 'entity.field.create', name: 'Field' };
		const other = { id: 'core.set', name: 'Set' };
		expect(paletteItemToAdd([{ name: 'Data model', items: [field] }], '')).toBe(field);
		expect(paletteItemToAdd([{ name: 'Flow', items: [field, other] }], '')).toBe(undefined);
		expect(paletteItemToAdd([{ name: 'Flow', items: [field, other] }], 'core.set')).toBe(other);
		expect(paletteItemToAdd([], 'core.set')).toBe(undefined);
		// hidden or left out by the search, it is not added
		expect(paletteItemToAdd([{ name: 'Data model', items: [field] }], '', [])).toBe(undefined);
	});

	it('falls back until the first parent with palette items', async () => {
		const calls = [];
		const categoriesById = new Map([
			['Project.sq:Sequence.st:Step', []],
			['Project.sq:Sequence:st', [{ name: 'Steps', items: [{ name: 'Simple step' }] }]]
		]);

		const context = await loadPaletteContext('Project.sq:Sequence.st:Step', async (id) => {
			calls.push(id);
			return categoriesById.get(id) ?? [];
		});

		expect(calls).toEqual(['Project.sq:Sequence.st:Step', 'Project.sq:Sequence:st']);
		expect(context).toEqual({
			id: 'Project.sq:Sequence:st',
			fallbackFrom: 'Project.sq:Sequence.st:Step',
			categories: [{ name: 'Steps', items: [{ name: 'Simple step' }] }]
		});
	});

	it('forwards cancellation and timeout options through parent fallback requests', async () => {
		const controller = new AbortController();
		const calls = [];
		const options = { signal: controller.signal, timeoutMs: 20_000 };

		await loadPaletteContext(
			'Project.sq:Sequence.st:Step',
			async (id, receivedOptions) => {
				calls.push({ id, options: receivedOptions });
				return id.endsWith(':st') ? [{ name: 'Steps', items: [{ name: 'Simple step' }] }] : [];
			},
			options
		);

		expect(calls).toEqual([
			{ id: 'Project.sq:Sequence.st:Step', options },
			{ id: 'Project.sq:Sequence:st', options }
		]);
	});
});

describe('Where the palette adds next to a step of a Flow', () => {
	const step = 'P.sq:S.flow.if';
	const categories = [
		{
			name: 'Core',
			items: ['then', 'else'].map((id) => ({ id: 'log', targetSlot: { id, label: id } }))
		}
	];

	it('goes after the step by default, before it or in a branch on demand', () => {
		const own = { id: step, fallbackFrom: '', categories, positions: ['after', 'before'] };
		const places = palettePlaces(own);
		expect(places.map(({ label }) => label)).toEqual(['After', 'Before', 'In then', 'In else']);
		expect(places.map((place) => palettePlaceLabel(own, place))).toEqual([
			'after If',
			'before If',
			'in then of If',
			'in else of If'
		]);
		expect(places[3].slotId).toBe('else');
	});

	it('goes next to a step that holds nothing, not at the end of its parent', async () => {
		const context = await loadPaletteContext('P.sq:S.flow.save', async (id) =>
			id.endsWith('.save')
				? { categories: [], positions: ['after', 'before'] }
				: { categories: [{ name: 'Core', items: [{ id: 'log' }] }] }
		);
		expect(context.id).toBe('P.sq:S.flow');
		expect(palettePlaceLabel(context, palettePlaces(context)[0])).toBe('after Save');
	});

	it('is the target itself for any other object', () => {
		const flow = { id: 'P.sq:S.flow', fallbackFrom: '', categories };
		expect(palettePlaces(flow).map(({ label }) => label)).toEqual(['then', 'else']);
		expect(palettePlaceLabel(flow, palettePlaces(flow)[0])).toBe('to Flow');
	});
});

describe('Studio palette slots', () => {
	const then = { id: 'then', label: 'Then', accepts: ['statement'] };
	const otherwise = { id: 'else', label: 'Else', accepts: ['statement'] };
	const body = { id: 'body', label: 'Body' };
	/** @param {string} id @param {object} [targetSlot] */
	const block = (id, targetSlot) => ({
		id,
		name: id.split('.').at(-1),
		...(targetSlot ? { targetPath: 'steps[0]', targetSlot } : {})
	});
	// an object with two slots is offered every block once per slot, in the same category
	const twoSlots = [
		{
			name: 'Logic',
			items: [
				block('core.log', then),
				block('core.set', then),
				block('core.log', otherwise),
				block('core.set', otherwise)
			]
		},
		{ name: 'Data', items: [block('core.query', then), block('core.query', otherwise)] }
	];
	const oneSlot = [{ name: 'Logic', items: [block('core.log', body), block('core.set', body)] }];
	const keys = (categories) =>
		categories.map((category) => (category.items ?? []).map((item) => paletteItemKey(item)));

	it('keys an item by its block, whatever the slot it goes to', () => {
		expect(paletteItemKey(block('core.log', then))).toBe('core.log');
		expect(paletteItemKey(block('core.log', otherwise))).toBe('core.log');
		expect(paletteItemKey({ classname: 'com.example.Step', name: 'Step' })).toBe(
			'com.example.Step'
		);
		expect(paletteItemKey({ name: 'Step' })).toBe('Step');
		expect(paletteItemKey(null)).toBe('');
	});

	it('lists the distinct slots in the order the service gives them', () => {
		expect(paletteSlots(twoSlots)).toEqual([
			{ id: 'then', label: 'Then' },
			{ id: 'else', label: 'Else' }
		]);
		expect(paletteSlots(oneSlot)).toEqual([{ id: 'body', label: 'Body' }]);
		expect(paletteSlots([{ name: 'Steps', items: [{ name: 'Simple step' }] }])).toEqual([]);
		expect(paletteSlots([{ name: 'Logic', items: [block('core.log', { id: 'then' })] }])).toEqual([
			{ id: 'then', label: 'then' }
		]);
		expect(paletteSlots([])).toEqual([]);
	});

	it('chooses the first slot by default, and no slot unless several are offered', () => {
		const slots = paletteSlots(twoSlots);
		expect(paletteSlotId(slots)).toBe('then');
		expect(paletteSlotId(slots, 'else')).toBe('else');
		expect(paletteSlotId(slots, 'body')).toBe('then');
		expect(paletteSlotId(paletteSlots(oneSlot), 'body')).toBe('');
		expect(paletteSlotId([])).toBe('');
	});

	it('lists each block once, as its entry for the chosen slot', () => {
		const forElse = paletteCategoriesForSlot(twoSlots, 'else');
		expect(keys(forElse)).toEqual([['core.log', 'core.set'], ['core.query']]);
		expect(
			forElse.flatMap((category) => category.items).map((item) => item.targetSlot?.id)
		).toEqual(['else', 'else', 'else']);
		expect(forElse.map((category) => category.name)).toEqual(['Logic', 'Data']);
		const forThen = paletteCategoriesForSlot(twoSlots, paletteSlotId(paletteSlots(twoSlots)));
		expect(keys(forThen)).toEqual([['core.log', 'core.set'], ['core.query']]);
		expect(forThen[0].items[0]).toBe(twoSlots[0].items[0]);
	});

	it('keeps a block offered for one slot only, and an item without a slot for every slot', () => {
		const categories = [
			{
				name: 'Logic',
				items: [block('core.break', then), block('core.log', otherwise), block('core.comment')]
			}
		];
		expect(keys(paletteCategoriesForSlot(categories, 'then'))).toEqual([
			['core.break', 'core.comment']
		]);
		expect(keys(paletteCategoriesForSlot(categories, 'else'))).toEqual([
			['core.log', 'core.comment']
		]);
	});

	it('changes nothing for the items of a single slot or of no slot', () => {
		expect(paletteCategoriesForSlot(oneSlot, paletteSlotId(paletteSlots(oneSlot)))).toEqual(
			oneSlot
		);
		const steps = [{ name: 'Steps', items: [{ name: 'Simple step' }, { name: 'Complex step' }] }];
		expect(paletteCategoriesForSlot(steps)).toEqual(steps);
	});

	it('never gives two items of a category the same key, whatever the service returns', () => {
		expect(keys(twoSlots)[0]).toEqual(['core.log', 'core.set', 'core.log', 'core.set']);
		// without a chosen slot, as a keyed list that would refuse the two entries of a block
		for (const categories of [
			paletteCategoriesForSlot(twoSlots),
			paletteCategoriesForSlot(twoSlots, 'then'),
			paletteCategoriesForSlot(twoSlots, 'unknown'),
			paletteCategoriesForSlot([
				{ name: 'Logic', items: [block('core.log', then), block('core.log', then), {}, {}] }
			])
		]) {
			for (const category of keys(categories)) {
				expect(new Set(category).size).toBe(category.length);
			}
		}
		expect(keys(paletteCategoriesForSlot(twoSlots))).toEqual([
			['core.log', 'core.set'],
			['core.query']
		]);
		const first = block('core.log', then);
		expect(uniquePaletteItems([first, block('core.log', otherwise), block('core.set')])).toEqual([
			first,
			block('core.set')
		]);
		expect(uniquePaletteItems()).toEqual([]);
	});

	it('offers no slot to choose in the palette of a parent, whose slots the selection does not have', () => {
		const id = 'Project.sq:Sequence.st:condition';
		const own = { id, fallbackFrom: '', categories: twoSlots };
		const ofParent = { id, fallbackFrom: `${id}.st:log`, categories: twoSlots };
		expect(paletteChoosableSlots(own)).toEqual(paletteSlots(twoSlots));
		expect(paletteChoosableSlots(ofParent)).toEqual([]);
		expect(paletteChoosableSlots({ id, fallbackFrom: '', categories: oneSlot })).toEqual(
			paletteSlots(oneSlot)
		);
		expect(paletteChoosableSlots({ id: '', fallbackFrom: '', categories: [] })).toEqual([]);
		// a slot chosen before is not applied: each block once, as the first entry the service gives
		const slotId = paletteSlotId(paletteChoosableSlots(ofParent), 'else');
		expect(slotId).toBe('');
		const listed = paletteCategoriesForSlot(ofParent.categories, slotId);
		expect(keys(listed)).toEqual([['core.log', 'core.set'], ['core.query']]);
		expect(findPaletteItem(listed, 'core.set')).toBe(twoSlots[0].items[1]);
	});

	it('sends the entry of the chosen slot for the selected block', () => {
		const selected = paletteItemKey(block('core.set', then));
		expect(findPaletteItem(paletteCategoriesForSlot(twoSlots, 'else'), selected)).toBe(
			twoSlots[0].items[3]
		);
		expect(findPaletteItem(paletteCategoriesForSlot(twoSlots, 'then'), selected)).toBe(
			twoSlots[0].items[1]
		);
		expect(findPaletteItem(paletteCategoriesForSlot(twoSlots, 'else'), 'core.query')).toBe(
			twoSlots[1].items[1]
		);
		expect(findPaletteItem(paletteCategoriesForSlot(twoSlots, 'else'), 'core.unknown')).toBe(
			undefined
		);
		expect(findPaletteItem(paletteCategoriesForSlot(twoSlots, 'else'), '')).toBe(undefined);
	});

	it('tells what is still to do to see all the blocks, whichever object gives them', async () => {
		const notice = 'Save the project to add the blocks of lib_orders.';
		const categories = [{ name: 'Steps', items: [{ id: 'log' }] }];
		const answers = { 'P.flow.step': { categories: [], notice }, 'P.flow': { categories } };
		const load = async (id) => answers[id];
		expect(await loadPaletteContext('P.flow.step', load)).toMatchObject({ id: 'P.flow', notice });
		expect(await loadPaletteContext('P.flow', load)).not.toHaveProperty('notice');
	});
});
