#!/usr/bin/env node
import { execSync } from 'child_process';
import { existsSync } from 'fs';
import fs from 'fs/promises';
import path from 'path';
import { fileURLToPath } from 'url';
import sharp from 'sharp';
import { generateThumbnail } from './generate-thumbnails.mjs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const rootDir = path.resolve(__dirname, '..');

const configPath = path.join(rootDir, 'config', 'device-catalog.json');
const staticDir = path.join(rootDir, 'static', 'bezels');
const thumbsDir = path.join(staticDir, 'thumbnails');
const cacheDir = path.join(rootDir, '.cache');
const repoDir = path.join(cacheDir, 'mockup-device-frames');
const repoUrl = 'https://github.com/jamesjingyi/mockup-device-frames.git';

const OUTPUT_IMAGE_EXT = '.webp';

const identifierRegex = /^[A-Za-z_$][0-9A-Za-z_$]*$/;

const toLiteral = (value, depth = 1) => {
	const pad = '\t'.repeat(depth);
	if (Array.isArray(value)) {
		if (!value.length) return '[]';
		const inner = value.map((item) => `${pad}\t${toLiteral(item, depth + 1)}`).join(',\n');
		return `[\n${inner}\n${pad}]`;
	}
	if (value && typeof value === 'object') {
		const entries = Object.entries(value)
			.filter(([, v]) => v !== undefined)
			.map(([key, v]) => {
				const safeKey = identifierRegex.test(key) ? key : `'${key}'`;
				return `${pad}\t${safeKey}: ${toLiteral(v, depth + 1)}`;
			});
		if (!entries.length) return '{}';
		return `{
${entries.join(',\n')}\n${pad}}`;
	}
	if (typeof value === 'string') {
		return `'${value.replace(/\\/g, '\\\\').replace(/'/g, "\\'")}'`;
	}
	if (typeof value === 'number' && Number.isFinite(value)) {
		return String(value);
	}
	if (typeof value === 'boolean') return value ? 'true' : 'false';
	return 'null';
};

const readCatalog = async () => {
	const raw = await fs.readFile(configPath, 'utf8');
	return JSON.parse(raw);
};

const needsRepo = (catalog) =>
	catalog.some((spec) => !spec.source.startsWith('assets/') && !spec.source.startsWith('static/'));

const ensureRepo = async () => {
	await fs.mkdir(cacheDir, { recursive: true });
	if (!existsSync(repoDir)) {
		console.log('Cloning device frames...');
		execSync(`git clone --depth 1 ${repoUrl} ${repoDir}`, { stdio: 'inherit' });
		return;
	}
	console.log('Updating device frames...');
	execSync('git fetch -q origin main', { cwd: repoDir, stdio: 'inherit' });
	execSync('git reset --hard origin/main', { cwd: repoDir, stdio: 'inherit' });
};

const analyzeTransparency = ({ data, width, height, channels }) => {
	const threshold = 10;
	const mask = new Uint8Array(width * height);
	for (let y = 0; y < height; y++) {
		for (let x = 0; x < width; x++) {
			const alpha = data[(y * width + x) * channels + (channels - 1)];
			if (alpha <= threshold) mask[y * width + x] = 1;
		}
	}

	const visited = new Uint8Array(mask.length);
	const stack = [];
	let bounds = null;
	for (let y = 0; y < height && !bounds; y++) {
		for (let x = 0; x < width && !bounds; x++) {
			const pos = y * width + x;
			if (!mask[pos] || visited[pos]) continue;
			stack.push(pos);
			visited[pos] = 1;
			let minRow = y;
			let maxRow = y;
			let minCol = x;
			let maxCol = x;
			let touchesEdge = false;
			while (stack.length) {
				const current = stack.pop();
				const cy = Math.trunc(current / width);
				const cx = current - cy * width;
				if (cy < minRow) minRow = cy;
				if (cy > maxRow) maxRow = cy;
				if (cx < minCol) minCol = cx;
				if (cx > maxCol) maxCol = cx;
				if (cy === 0 || cx === 0 || cy === height - 1 || cx === width - 1) touchesEdge = true;

				const neighbours = [current - width, current + width, current - 1, current + 1];
				for (const next of neighbours) {
					if (next < 0 || next >= mask.length) continue;
					if (!mask[next] || visited[next]) continue;
					visited[next] = 1;
					stack.push(next);
				}
			}
			if (!touchesEdge) bounds = { minRow, maxRow, minCol, maxCol };
		}
	}
	if (!bounds) throw new Error('Unable to detect screen cut-out');

	const { minRow, maxRow, minCol, maxCol } = bounds;
	const screenWidth = maxCol - minCol + 1;
	const screenHeight = maxRow - minRow + 1;

	let radius = 0;
	const sampleDepth = Math.min(160, Math.floor(screenHeight / 3));
	for (let row = minRow; row < minRow + sampleDepth; row++) {
		let first = -1;
		for (let col = minCol; col <= maxCol; col++) {
			if (mask[row * width + col]) {
				first = col;
				break;
			}
		}
		if (first === -1) continue;
		const offset = first - minCol;
		if (offset > radius) radius = offset;
	}

	return {
		pngWidth: width,
		pngHeight: height,
		screenWidth,
		screenHeight,
		paddingLeft: minCol,
		paddingTop: minRow,
		paddingRight: width - maxCol - 1,
		paddingBottom: height - maxRow - 1,
		radiusPx: radius
	};
};

const readMetrics = async (imagePath) => {
	const { data, info } = await sharp(imagePath)
		.ensureAlpha()
		.raw()
		.toBuffer({ resolveWithObject: true });
	return analyzeTransparency({
		data,
		width: info.width,
		height: info.height,
		channels: info.channels
	});
};

const scaleMetrics = (metrics, targetWidth) => {
	const scale = metrics.screenWidth / targetWidth;
	const round = (value) => Math.round(value / scale);
	return {
		iframeWidth: targetWidth,
		iframeHeight: round(metrics.screenHeight),
		marginTop: round(metrics.paddingTop),
		marginLeft: round(metrics.paddingLeft),
		marginBottom: round(metrics.paddingBottom),
		marginRight: round(metrics.paddingRight),
		bezelWidth: round(metrics.pngWidth),
		bezelHeight: round(metrics.pngHeight),
		borderRadius: round(metrics.radiusPx)
	};
};

const resolveSourcePath = (spec) => {
	if (spec.source.startsWith('assets/') || spec.source.startsWith('static/')) {
		return path.join(rootDir, spec.source);
	}
	return path.join(repoDir, spec.source);
};

async function main() {
	const catalog = await readCatalog();
	await fs.mkdir(staticDir, { recursive: true });
	await fs.mkdir(thumbsDir, { recursive: true });

	if (needsRepo(catalog)) await ensureRepo();

	const usedImages = new Set();
	const usedThumbs = new Set();
	const devices = {};
	let index = 0;

	for (const spec of catalog) {
		const sourcePath = resolveSourcePath(spec);
		if (!existsSync(sourcePath)) {
			throw new Error(`Missing source for ${spec.id}: ${sourcePath}`);
		}

		const metrics = await readMetrics(sourcePath);
		const scaled = scaleMetrics(metrics, spec.viewport.width);
		const borderRadius = spec.borderRadius ?? scaled.borderRadius;

		const targetWebp = path.join(staticDir, `${spec.id}${OUTPUT_IMAGE_EXT}`);
		await sharp(sourcePath).webp({ quality: 95 }).toFile(targetWebp);
		usedImages.add(targetWebp);

		devices[spec.id] = {
			title: spec.title,
			type: spec.type ?? 'phone',
			iframe: {
				width: scaled.iframeWidth,
				height: scaled.iframeHeight,
				marginTop: scaled.marginTop,
				marginLeft: scaled.marginLeft,
				borderRadius
			},
			bezel: {
				width: scaled.bezelWidth,
				height: scaled.bezelHeight
			},
			id: spec.id,
			index,
			category: spec.category ?? undefined
		};
		index += 1;
	}

	const entries = Object.entries(devices).sort(([, a], [, b]) => a.index - b.index);
	const deviceLines = entries.map(([id, cfg]) => `\t'${id}': ${toLiteral(cfg)}`).join(',\n');

	const bezelsSource = `/*
 * This file is generated by npm run update:bezels.
 * Update config/device-catalog.json then rerun the script.
 */
const devices = {
${deviceLines},
	none: {
		title: 'None',
		iframe: { width: '100%', height: '100%', position: 'relative' },
		bezel: { width: '100%', height: '100%', position: 'relative' },
		type: 'desktop',
		id: 'none',
		index: ${entries.length}
	}
};

export default devices;
`;

	await fs.writeFile(
		path.join(rootDir, 'src', 'lib', 'dashboard', 'Bezels.js'),
		bezelsSource,
		'utf8'
	);

	for (const [, cfg] of entries) {
		usedThumbs.add(await generateThumbnail(cfg));
	}

	const existingImages = await fs.readdir(staticDir);
	for (const file of existingImages) {
		if (file === 'thumbnails') continue;
		const fullPath = path.join(staticDir, file);
		if (!usedImages.has(fullPath)) await fs.unlink(fullPath).catch(() => {});
	}

	const existingThumbs = await fs.readdir(thumbsDir);
	for (const file of existingThumbs) {
		const fullPath = path.join(thumbsDir, file);
		if (!usedThumbs.has(fullPath)) await fs.unlink(fullPath).catch(() => {});
	}

	console.log(`Updated bezels for ${entries.length} devices.`);
}

main().catch((err) => {
	console.error(err);
	process.exit(1);
});
