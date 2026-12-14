// How a device of the frontend previews turns, shared by the dashboard and the web Studio.
// Only the transform of its frame moves: the frame keeps its layout box, so nothing around it
// lays out again while it turns, and the browser runs the turn on its compositor.

/** How long a quarter turn lasts, in milliseconds. */
export const TURN_MS = 450;

/** The keyframes of a turn, close enough that the device stays whole between two of them. */
const TURN_STEPS = 90;

/**
 * A phone or a tablet turns a quarter turn to landscape and back; a computer does not turn.
 * @param {{ type?: string } | undefined} device
 */
export function canTurn(device) {
	return device?.type === 'phone' || device?.type === 'tablet' || device?.type === 'custom';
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
 * The scale that shows a box whole in the room around it, the box turned by an angle in degrees.
 * @param {{ width: number, height: number }} box
 * @param {{ width: number, height: number }} room
 * @param {number} [angle]
 */
export function fitScale(box, room, angle = 0) {
	if (!box.width || !box.height) {
		return 1;
	}
	const radians = (angle * Math.PI) / 180;
	const cos = Math.abs(Math.cos(radians));
	const sin = Math.abs(Math.sin(radians));
	return Math.min(
		room.width / (box.width * cos + box.height * sin),
		room.height / (box.width * sin + box.height * cos)
	);
}

/**
 * An easing that goes about a tenth past its end and comes back, as a turned device settles.
 * @param {number} time from 0 to 1
 */
export function backOut(time) {
	const past = 1.70158;
	return 1 + (past + 1) * (time - 1) ** 3 + past * (time - 1) ** 2;
}

/**
 * The screen of a turned device gets the size of the turned screen and turns forward a quarter
 * in the frame, so that the application stays upright; upright, the screen keeps its size.
 * @param {{ iframe?: { width?: number, height?: number } }} device
 * @param {boolean} turned
 */
export function screenTurn(device, turned) {
	if (!turned) {
		return null;
	}
	return {
		width: device?.iframe?.height ?? 0,
		height: device?.iframe?.width ?? 0,
		transformOrigin: '0 0',
		transform: 'rotate(90deg) translate(0, -100%)'
	};
}

/** @type {WeakMap<HTMLElement, { id?: string, angle: number, animation?: Animation }>} */
const shown = new WeakMap();

/**
 * The angle the frame shows now, while it turns too.
 * @param {HTMLElement} frame
 */
function shownAngle(frame) {
	const [a, b] = new DOMMatrix(getComputedStyle(frame).transform).toFloat64Array();
	return (Math.atan2(b, a) * 180) / Math.PI;
}

/**
 * Shows a device whole in its room by the transform of its frame alone. When only its angle
 * changed, it turns to it in TURN_MS, past its end and back, whole in its room at every frame.
 * @param {HTMLElement} frame the element of the device, its screen inside
 * @param {object} options
 * @param {any} options.device
 * @param {boolean} options.turned
 * @param {{ width: number, height: number }} options.room
 * @param {number} [options.zoom] a zoom over the fit
 * @param {number} [options.min] the smallest fit
 * @param {number} [options.max] the largest fit
 * @param {string} [options.before] the transforms that place the frame before it turns
 */
export function showDevice(
	frame,
	{ device, turned, room, zoom = 1, min = 0.01, max = Infinity, before = '' }
) {
	const box = frameBox(device, false);
	const transform = (/** @type {number} */ angle) => {
		const scale = Math.min(max, Math.max(min, fitScale(box, room, angle))) * zoom;
		return `${before} rotate(${angle}deg) scale(${scale})`.trim();
	};
	const angle = turned ? -90 : 0;
	const last = shown.get(frame);
	const sameDevice = last !== undefined && last.id === device?.id;
	let animation = sameDevice ? last?.animation : undefined;
	if (!sameDevice) {
		last?.animation?.cancel();
	}
	if (sameDevice && last?.angle !== angle) {
		// turning back while it turns starts where it shows, else where it stands
		const from = animation?.playState === 'running' ? shownAngle(frame) : last.angle;
		animation?.cancel();
		animation = matchMedia('(prefers-reduced-motion: reduce)').matches
			? undefined
			: frame.animate(
					Array.from({ length: TURN_STEPS + 1 }, (_, step) => ({
						transform: transform(from + (angle - from) * backOut(step / TURN_STEPS))
					})),
					{ duration: TURN_MS }
				);
	}
	frame.style.transform = transform(angle);
	shown.set(frame, { id: device?.id, angle, animation });
}
