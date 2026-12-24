/**
 * Copies a text, also on a page served over plain HTTP, which gets no clipboard from its browser.
 * @param {string} text
 */
export async function copyText(text) {
	const clipboard = globalThis.navigator?.clipboard;
	if (clipboard) {
		await clipboard.writeText(text);
		return;
	}
	const focused = document.activeElement;
	const field = document.createElement('textarea');
	field.value = text;
	field.style.position = 'fixed';
	field.style.opacity = '0';
	document.body.append(field);
	field.select();
	const copied = document.execCommand('copy');
	field.remove();
	if (focused instanceof HTMLElement) {
		focused.focus();
	}
	if (!copied) {
		throw new Error('The browser refuses the copy.');
	}
}
