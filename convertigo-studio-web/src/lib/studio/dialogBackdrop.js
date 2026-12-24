import { tick } from 'svelte';

const FIELDS =
	'a[href], button:enabled, input:enabled, select:enabled, textarea:enabled, iframe, [tabindex="0"]';

/**
 * The backdrop of a dialog, whose click closes it. The dialog takes the focus as it opens, for its keys (Escape,
 * Tab) not to go to the page behind, and gives it back as it closes. A click counts only when it began on the
 * backdrop: a text selected in a field and released out of the dialog does not close it.
 * @param {HTMLElement} node
 */
export function dialogBackdrop(node) {
	const page = node.ownerDocument;
	const previous = /** @type {HTMLElement | null} */ (page.activeElement);
	let pressed = false;
	/** @param {Event} event */
	function press(event) {
		pressed = event.target === node;
	}
	/** @param {Event} event */
	function click(event) {
		if (event.target === node && !pressed) {
			event.stopPropagation();
		}
	}
	/** @param {KeyboardEvent} event the Tab key stays in the dialog */
	function turn(event) {
		if (event.key !== 'Tab') {
			return;
		}
		const fields = Array.from(
			/** @type {NodeListOf<HTMLElement>} */ (node.querySelectorAll(FIELDS))
		).filter((field) => field.getClientRects().length);
		const [first, last] = [fields[0], fields.at(-1)];
		const active = page.activeElement;
		// the dialog itself has the focus as it opens
		const box = node.querySelector('[role="dialog"]');
		if (event.shiftKey ? active === first || active === box : active === last) {
			event.preventDefault();
			(event.shiftKey ? last : first)?.focus();
		}
	}
	node.addEventListener('keydown', turn, true);
	node.addEventListener('pointerdown', press, true);
	node.addEventListener('click', click, true);
	void tick().then(() => {
		if (node.isConnected && !node.contains(page.activeElement)) {
			/** @type {HTMLElement | null} */ (
				node.querySelector('[autofocus]') ?? node.querySelector('[role="dialog"]')
			)?.focus();
		}
	});
	return {
		destroy() {
			// the field which had the focus may be gone already
			const active = page.activeElement;
			const lost = !active || active === page.body || node.contains(active);
			if (lost && previous?.isConnected) {
				previous.focus({ preventScroll: true });
			}
		}
	};
}
