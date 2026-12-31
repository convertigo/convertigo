// How a device of the frontend previews turns, shared by the dashboard and the web Studio.
// Only the transform of its frame moves: the frame keeps its layout box, so nothing around it
// lays out again while it turns, and the browser runs the turn on its compositor.

/** How long a quarter turn lasts, in milliseconds. */
export const TURN_MS = 400;

/**
 * The curve of a turn, run by the browser: it starts softly and slows down to its end, without
 * going past it. The fit of a device is the largest at its end angle, so a device that went past
 * it would leave its room, or would have to rest smaller than it fits.
 */
export const TURN_EASING = 'cubic-bezier(0.2, 0, 0, 1)';

/**
 * The degrees between two keyframes of a turn. They only keep the device whole: its scale follows
 * its angle, the fit dropping fast near its end angles, and one keyframe a degree keeps the device
 * within a thousandth of its fit between two of them, where fewer would let it out of its room.
 */
const TURN_STEP = 1;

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
 * Turns a frame from an angle to another, its transform at each angle given.
 * @param {HTMLElement} frame
 * @param {(angle: number) => string} transform
 * @param {number} from
 * @param {number} to
 */
function turn(frame, transform, from, to) {
	const steps = Math.max(1, Math.ceil(Math.abs(to - from) / TURN_STEP));
	frame.style.willChange = 'transform';
	const animation = frame.animate(
		Array.from({ length: steps + 1 }, (_, step) => ({
			transform: transform(from + ((to - from) * step) / steps)
		})),
		// backwards: the browser may start the turn after the frame that asks it, and would show for that
		// frame the end, already in the style
		{ duration: TURN_MS, easing: TURN_EASING, fill: 'backwards' }
	);
	// the frame stays a layer of its own as long as a turn runs, this one or the next
	const settle = () => {
		const current = shown.get(frame)?.animation;
		if (!current || current === animation) {
			frame.style.willChange = '';
		}
	};
	animation.finished.then(settle, settle);
	return animation;
}

/**
 * Shows a device whole in its room by the transform of its frame alone. When only its angle
 * changed, it turns to it in TURN_MS along TURN_EASING, whole in its room at every frame; the
 * frame is a layer of its own while it turns only.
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
			: turn(frame, transform, from, angle);
	}
	frame.style.transform = transform(angle);
	shown.set(frame, { id: device?.id, angle, animation });
}
