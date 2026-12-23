/**
 * The source a tab of the code editor shows can change elsewhere: a block added from the palette, a property
 * edited in the Properties panel, a rename or a deletion in the tree, an undo, an agent. Once the stored
 * source is read again, tells what its tab does: a tab without changes shows it, a tab with changes keeps
 * them and warns, as applying them is refused. A revision that is not known tells nothing.
 * @param {{ revision?: string, storedRevision?: string, dirty?: boolean }} state the revision the tab was
 *  read or applied at, the revision of the stored source, and whether the tab holds changes not applied
 * @returns {'reload' | 'warn' | 'none'}
 */
export function storedSourceAction({ revision, storedRevision, dirty }) {
	if (!revision || !storedRevision || storedRevision === revision) {
		return 'none';
	}
	return dirty ? 'warn' : 'reload';
}

/** the line a tab with changes shows once its source changed elsewhere */
export const SOURCE_CHANGED_ELSEWHERE =
	'This source was changed elsewhere while you were editing it: Apply code will be refused. Cancel drops your changes and shows the current source.';
