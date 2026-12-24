import { browser } from '$app/env';

/**
 * The tabs of the code editor, out of its view: closed with its view, a change of layout or the login page
 * an expired session shows, the tabs whose text is not applied come back as they were with the view.
 */
export const codeTabs = $state({
	/** @type {any[]} */
	tabs: [],
	activeKey: '',
	/** the comparison shown last, and what the code editor was asked to show then */
	compared: { serial: 0, over: '' }
});
let user = '';

/** @param {any} tab */
export function isUnapplied(tab) {
	return !tab.readOnly && tab.content !== tab.originalValue;
}

/**
 * The text another user typed in this page is not for the one who logged in since.
 * @param {string} current the user logged in, empty while it is not known
 */
export function ownCodeTabs(current) {
	if (user && current && user !== current) {
		codeTabs.tabs = [];
	}
	user = current || user;
}

/** The view closes: only the tabs with a text not applied stay. */
export function closeCodeTabs() {
	codeTabs.tabs = codeTabs.tabs.filter(isUnapplied);
	if (!codeTabs.tabs.some((tab) => tab.key === codeTabs.activeKey)) {
		codeTabs.activeKey = codeTabs.tabs[0]?.key ?? '';
	}
}

/** The browser asks before it leaves with a text not applied, also while its view is closed. */
if (browser) {
	window.addEventListener('beforeunload', (event) => {
		if (codeTabs.tabs.some(isUnapplied)) {
			event.preventDefault();
			event.returnValue = '';
		}
	});
}
