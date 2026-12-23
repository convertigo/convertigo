import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { expect, it } from 'vitest';

const LIB = join(import.meta.dirname, '..');
// the services of the Studio name the icons of the actions of a menu
const SERVICES = join(
	import.meta.dirname,
	'../../../../engine/src/com/twinsoft/convertigo/engine/admin/services/studio'
);

it('knows each icon the pages and the services name: an unknown one shows as a cube', () => {
	const known = readFileSync(join(LIB, 'utils/Ico.svelte'), 'utf8');
	const unknown = [LIB, SERVICES].flatMap((root) =>
		readdirSync(root, { recursive: true, encoding: 'utf8' })
			.filter((file) => /(?<!\.test)\.(js|svelte|java)$/.test(file))
			.flatMap((file) =>
				[...readFileSync(join(root, file), 'utf8').matchAll(/['"](mdi:[a-z0-9-]+)['"]/g)]
					.map(([, icon]) => icon)
					.filter((icon) => !known.includes(`'${icon}':`))
					.map((icon) => `${icon} in ${file}`)
			)
	);
	expect(unknown).toEqual([]);
});
