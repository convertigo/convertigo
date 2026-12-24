import { call } from '#lib/utils/service.js';
import { expect, it, vi } from 'vitest';
import { loadStepPaletteGroups } from './palette';

vi.mock('#lib/utils/service.js', () => ({ call: vi.fn() }));

it('asks the palette again after an answer the server did not give', async () => {
	vi.mocked(call)
		.mockResolvedValueOnce({ error: 'Server unreachable', offline: true, isError: true })
		.mockResolvedValue({ categories: [] });
	await expect(loadStepPaletteGroups('Project.sq:Sequence')).rejects.toThrow('Server unreachable');
	await expect(loadStepPaletteGroups('Project.sq:Sequence')).resolves.toBeDefined();
	await loadStepPaletteGroups('Project.sq:Sequence');
	expect(call).toHaveBeenCalledTimes(2);
});
