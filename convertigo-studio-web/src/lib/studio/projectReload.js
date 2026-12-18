/**
 * A reload replaces what the Studio holds of a project by its files: the changes applied in the Studio and
 * not saved yet are lost, so the reload of a project that has some is confirmed first.
 * @param {string} projectName the project to reload
 * @param {{ has: (projectName: string) => boolean } | undefined} dirtyProjects the projects with unsaved
 *  changes, the ones the tree marks as modified
 * @returns {boolean} whether the user must confirm the reload
 */
export function mustConfirmProjectReload(projectName, dirtyProjects) {
	return Boolean(projectName && dirtyProjects?.has(projectName));
}

/**
 * @param {string} projectName
 * @returns {string} the question asked before the reload of a project with unsaved changes
 */
export function projectReloadQuestion(projectName) {
	return `The project "${projectName}" has unsaved changes.\n\nReload it? Its unsaved changes will be lost.`;
}
