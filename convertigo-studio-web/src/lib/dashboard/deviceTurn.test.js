import { describe, expect, it } from 'vitest';
import Bezels from './Bezels.js';
import { backOut, canTurn, fitScale, frameBox, screenTurn } from './deviceTurn.js';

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

	it('eases a turn a tenth past its end and back', () => {
		expect(backOut(0)).toBeCloseTo(0);
		expect(backOut(1)).toBe(1);
		const steps = Array.from({ length: 101 }, (_, step) => backOut(step / 100));
		expect(Math.max(...steps)).toBeCloseTo(1.1, 2);
	});

	it('turns the screen forward a quarter with the size of the turned screen', () => {
		const phone = { iframe: { width: 390, height: 844 } };
		expect(screenTurn(phone, false)).toBeNull();
		expect(screenTurn(phone, true)).toMatchObject({ width: 844, height: 390 });
	});
});
