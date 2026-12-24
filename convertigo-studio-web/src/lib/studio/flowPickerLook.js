import fontUrl from '@fontsource-variable/ibm-plex-sans/files/ibm-plex-sans-latin-wght-normal.woff2?url';

/** The names the pages of the pickers read; StudioFlowPickerFrame.svelte gives them their values. */
const LOOK = [
	'ui-font-family',
	'control-font-size',
	'control-min-height',
	'control-radius',
	'bg',
	'surface',
	'input-bg',
	'control-bg',
	'secondary-bg',
	'border',
	'divider',
	'control-border',
	'border-strong',
	'secondary-border',
	'text',
	'text-strong',
	'control-text',
	'secondary-text',
	'summary-text',
	'label',
	'text-muted',
	'link',
	'icon',
	'accent',
	'accent-border',
	'primary-bg',
	'primary-active',
	'primary-text',
	'selection-bg',
	'selection-bg-strong',
	'selection-border',
	'selection-edge',
	'selection-text',
	'imported-bg',
	'imported-border',
	'imported-edge',
	'imported-text'
].map((name) => `--flow-editor-${name}`);

/** @type {Promise<ArrayBuffer | null> | undefined} */
let font;

/**
 * The look of the Studio, as the style of a page that cannot read the styles of the Studio.
 * @param {Element} host
 */
export function pickerLook(host) {
	const style = getComputedStyle(host);
	const values = LOOK.map((name) => [name, style.getPropertyValue(name).trim()]);
	return `:root:root{${values
		.filter(([, value]) => value)
		.map(([name, value]) => `${name}:${value}`)
		.join(';')}}`;
}

/** The font of the Studio: a page without an origin cannot load it by itself. */
export function pickerFont() {
	font ??= fetch(fontUrl)
		.then((response) => (response.ok ? response.arrayBuffer() : null))
		.catch(() => null);
	return font;
}
