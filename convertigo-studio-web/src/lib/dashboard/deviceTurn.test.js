import { describe, expect, it } from 'vitest';
import Bezels from './Bezels.js';
import { canTurn, fitScale, frameBox, turnTransforms } from './deviceTurn.js';

describe('deviceTurn', () => {
	it('turns the phones and the tablets, not the computers', () => {
		for (const device of Object.values(Bezels)) {
			expect(canTurn(device)).toBe(device.type === 'phone' || device.type === 'tablet');
		}
		expect(canTurn({ type: 'custom' })).toBe(true);
	});

	it('fits a turned device whole in the room', () => {
		const phone = { bezel: { width: 400, height: 800 } };
		expect(frameBox(phone, false)).toEqual({ width: 400, height: 800 });
		expect(frameBox(phone, true)).toEqual({ width: 800, height: 400 });
		expect(fitScale(frameBox(phone, true), { width: 400, height: 1000 })).toBe(0.5);
	});

	it('turns the frame back a quarter and its screen forward', () => {
		const phone = { iframe: { width: 390, height: 844 } };
		expect(turnTransforms(phone, { current: 0, target: 0 })).toEqual({
			frame: 'rotate(0deg)',
			screen: null
		});
		const turned = turnTransforms(phone, { current: 1, target: 1 });
		expect(turned.frame).toBe('rotate(-90deg)');
		expect(turned.screen).toMatchObject({ width: 844, height: 390 });
	});
});
