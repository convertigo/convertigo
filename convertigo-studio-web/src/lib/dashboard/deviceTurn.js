import { Spring } from 'svelte/motion';

// How a device of the frontend previews turns, shared by the dashboard and the web Studio.

/**
 * A phone or a tablet turns a quarter turn to landscape and back; a computer does not turn.
 * @param {{ type?: string } | undefined} device
 */
export function canTurn(device) {
	return device?.type === 'phone' || device?.type === 'tablet' || device?.type === 'custom';
}

/**
 * The quarter turn of a device, from 0 upright to 1 turned, which ends with a small shake: it
 * goes about a tenth past its end and comes back. The default spring no longer does it since
 * Svelte limits the time of a frame, which used to throw it past its end.
 * Call it while a component initializes.
 * @param {() => boolean} turned
 */
export function deviceTurn(turned) {
	return Spring.of(() => (turned() ? 1 : 0), { stiffness: 0.15, damping: 0.4 });
}

/**
 * The box of a framed device as it stands, upright or turned.
 * @param {{ bezel?: { width?: number, height?: number } }} device
 * @param {boolean} turned
 */
export function frameBox(device, turned) {
	const { width = 0, height = 0 } = device?.bezel ?? {};
	return turned ? { width: height, height: width } : { width, height };
}

/**
 * The scale that shows a box whole in the room around it.
 * @param {{ width: number, height: number }} box
 * @param {{ width: number, height: number }} room
 */
export function fitScale(box, room) {
	if (!box.width || !box.height) {
		return 1;
	}
	return Math.min(room.width / box.width, room.height / box.height);
}

/**
 * The frame turns back a quarter while its screen turns forward, so that the application stays
 * upright and gets the size of the turned screen.
 * @param {{ iframe?: { width?: number, height?: number } }} device
 * @param {{ current: number, target: number }} turn
 */
export function turnTransforms(device, turn) {
	const frame = `rotate(${turn.current * -90}deg)`;
	if (turn.target !== 1) {
		return { frame, screen: null };
	}
	return {
		frame,
		screen: {
			width: device?.iframe?.height ?? 0,
			height: device?.iframe?.width ?? 0,
			transformOrigin: '0 0',
			transform: 'rotate(90deg) translate(0, -100%)'
		}
	};
}
