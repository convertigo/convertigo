import { afterEach, describe, expect, it, vi } from 'vitest';
import Bezels from './Bezels.js';
import {
	canTurn,
	fitScale,
	frameBox,
	screenTurn,
	showDevice,
	TURN_EASING,
	TURN_MS
} from './deviceTurn.js';

/** A frame that keeps the turns asked of it, each finished when told. */
function fakeFrame() {
	/** @type {{ keyframes: { transform: string }[], timing: any, finish: () => void }[]} */
	const turns = [];
	const frame = {
		style: /** @type {Record<string, string>} */ ({}),
		animate(/** @type {any} */ keyframes, /** @type {any} */ timing) {
			const animation = { playState: 'running', finished: Promise.resolve(), cancel() {} };
			/** @type {() => void} */
			let finish = () => {};
			animation.finished = new Promise(
				(resolve) =>
					(finish = () => {
						animation.playState = 'finished';
						resolve(undefined);
					})
			);
			turns.push({ keyframes, timing, finish });
			return animation;
		}
	};
	return { frame: /** @type {any} */ (frame), turns };
}

describe('deviceTurn', () => {
	it('turns the phones and the tablets, not the computers', () => {
		for (const device of Object.values(Bezels)) {
			expect(canTurn(device)).toBe(device.type === 'phone' || device.type === 'tablet');
		}
		expect(canTurn({ type: 'custom' })).toBe(true);
	});

	it('fits a device whole in the room at every angle', () => {
		const phone = { bezel: { width: 400, height: 800 } };
		expect(frameBox(phone, false)).toEqual({ width: 400, height: 800 });
		expect(frameBox(phone, true)).toEqual({ width: 800, height: 400 });
		const room = { width: 400, height: 1000 };
		expect(fitScale(frameBox(phone, true), room)).toBe(0.5);
		expect(fitScale(frameBox(phone, false), room, -90)).toBeCloseTo(0.5);
		// half turned, the device takes more room than upright or turned
		const half = fitScale(frameBox(phone, false), room, -45);
		expect(half).toBeCloseTo(400 / (1200 * Math.SQRT1_2));
		expect(half).toBeLessThan(0.5);
	});

	afterEach(() => {
		vi.unstubAllGlobals();
	});

	it('turns a device along the curve of the browser, whole in its room at every angle', async () => {
		vi.stubGlobal('matchMedia', () => ({ matches: false }));
		const { frame, turns } = fakeFrame();
		const device = { id: 'phone', bezel: { width: 430, height: 900 } };
		const box = frameBox(device, false);
		for (const room of [
			{ width: 1000, height: 650 },
			{ width: 500, height: 800 }
		]) {
			showDevice(frame, { device, turned: false, room });
			showDevice(frame, { device, turned: true, room });
			const { keyframes, timing, finish } = /** @type {any} */ (turns.at(-1));
			// it stands at its start until the turn runs: its end is already in its style
			expect(timing).toEqual({ duration: TURN_MS, easing: TURN_EASING, fill: 'backwards' });
			expect(frame.style.willChange).toBe('transform');
			const path = keyframes.map(({ transform }) =>
				transform
					.match(/rotate\((.+)deg\) scale\((.+)\)/)
					.slice(1)
					.map(Number)
			);
			expect(path[0]).toEqual([0, fitScale(box, room, 0)]);
			expect(path.at(-1)).toEqual([-90, fitScale(box, room, -90)]);
			// between two keyframes too, the device takes at most a thousandth more than its room
			for (let step = 1; step < path.length; step++) {
				const [[fromAngle, fromScale], [toAngle, toScale]] = [path[step - 1], path[step]];
				for (let part = 0; part <= 10; part++) {
					const angle = fromAngle + ((toAngle - fromAngle) * part) / 10;
					const scale = fromScale + ((toScale - fromScale) * part) / 10;
					expect(scale).toBeLessThanOrEqual(fitScale(box, room, angle) * 1.001);
				}
			}
			finish();
			await Promise.resolve();
			expect(frame.style.willChange).toBe('');
			showDevice(frame, { device, turned: false, room });
			turns.at(-1)?.finish();
			await Promise.resolve();
		}
	});

	it('turns a device at once when the motion is reduced', () => {
		vi.stubGlobal('matchMedia', () => ({ matches: true }));
		const { frame, turns } = fakeFrame();
		const device = { id: 'phone', bezel: { width: 430, height: 900 } };
		const room = { width: 1000, height: 650 };
		showDevice(frame, { device, turned: false, room });
		showDevice(frame, { device, turned: true, room });
		expect(turns).toHaveLength(0);
		expect(frame.style.transform).toBe(
			`rotate(-90deg) scale(${fitScale(frameBox(device, false), room, -90)})`
		);
		expect(frame.style.willChange ?? '').toBe('');
	});

	it('turns the screen forward a quarter with the size of the turned screen', () => {
		const phone = { iframe: { width: 390, height: 844 } };
		expect(screenTurn(phone, false)).toBeNull();
		expect(screenTurn(phone, true)).toMatchObject({ width: 844, height: 390 });
	});
});
