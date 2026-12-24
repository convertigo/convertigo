const MAX_RETURNS = 5;

/**
 * Keeps the keyboard where the user works. The application of a preview may focus a field by itself when it loads or
 * reloads, as a sign-in page does: the shortcuts of the tree, and what is typed next, would go to it, even while the
 * preview is hidden behind another panel. The focus stays in the application when the user put it there: the pointer is
 * over it, or the Tab key was just pressed.
 *
 * @param {HTMLIFrameElement} frame
 * @returns {() => void}
 */
export function keepFocusOutOfPreview(frame) {
	const view = frame.ownerDocument.defaultView;
	if (!view) {
		return () => {};
	}
	/** @type {HTMLElement | null} the element the focus left last */
	let left = null;
	let tabbing = false;
	/** how many times in a row the focus was taken back, and when last */
	let returns = 0;
	let returned = 0;
	const listeners = new AbortController();
	const options = { capture: true, signal: listeners.signal };
	view.addEventListener(
		'focusout',
		({ target }) => {
			left = target instanceof view.HTMLElement ? target : null;
			// the user left it for nothing else, a click beside the fields: the focus does not go back to it
			setTimeout(() => {
				if (view.document.activeElement === view.document.body) {
					left = null;
				}
			});
		},
		options
	);
	view.addEventListener('focusin', () => (left = null), options);
	view.addEventListener(
		'keydown',
		({ key }) => {
			if (key === 'Tab') {
				tabbing = true;
				setTimeout(() => (tabbing = false));
			}
		},
		options
	);
	view.addEventListener(
		'blur',
		({ target }) => {
			if (
				target !== view ||
				view.document.activeElement !== frame ||
				tabbing ||
				frame.matches(':hover')
			) {
				return;
			}
			// an application that takes the focus again each time it loses it keeps it
			const now = Date.now();
			returns = now - returned < 1000 ? returns + 1 : 1;
			returned = now;
			if (returns > MAX_RETURNS) {
				return;
			}
			const back = left;
			// the browser gives the keyboard to the frame after this event
			setTimeout(() => {
				if (view.document.activeElement !== frame) {
					return;
				}
				if (back?.isConnected) {
					back.focus({ preventScroll: true });
				}
				// nothing to go back to, or something hidden since
				if (view.document.activeElement === frame) {
					frame.blur();
				}
			});
		},
		options
	);
	return () => listeners.abort();
}
