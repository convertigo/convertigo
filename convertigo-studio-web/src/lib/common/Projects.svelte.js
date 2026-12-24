import Authentication from '#lib/common/Authentication.svelte.js';
import { call, checkArray } from '#lib/utils/service.js';
import { decode } from 'html-entities';
import ServiceHelper from './ServiceHelper.svelte';

const defValues = {
	accessDenied: false,
	projects: new Array(10).fill({
		name: null,
		comment: null,
		exported: null,
		exportedTs: null,
		deployDate: null,
		deployDateTs: null,
		version: null,
		hasFrontend: null,
		hasPlatform: null,
		ref: []
	})
};

let waiting = $state(false);

async function doCall(action, param) {
	try {
		waiting = true;
		param?.preventDefault?.();
		const res = await call(
			`projects.${action}`,
			param?.target ? new FormData(param?.target) : param
		);
		if (!res?.isError) {
			await values.refresh();
			return true;
		}
		return false;
	} finally {
		waiting = false;
	}
}

/**
 * Uploads the chosen archives and answers with their deployment, which goes on after the answer:
 * a single archive goes to projects.Deploy (a project or a bundle), several to projects.DeployBundle.
 */
async function deployUpload(event) {
	event.preventDefault();
	waiting = true;
	try {
		const data = new FormData(event.currentTarget);
		data.set('async', 'true');
		const several =
			data.getAll('file').filter((file) => file instanceof File && file.name).length > 1;
		return await call(several ? 'projects.DeployBundle' : 'projects.Deploy', data, {
			showFeedback: false
		});
	} finally {
		waiting = false;
	}
}

/** A deployment by its id, or the recent deployments for an empty id. */
async function deploymentStatus(id = '') {
	return await call('projects.Deploy', { status: id }, { showFeedback: false });
}

let values = {
	deploy: deployUpload,
	deploymentStatus,
	async previewBundle(params) {
		try {
			waiting = true;
			const res = await call('projects.PreviewBundle', params);
			return res?.isError || !res?.admin?.bundle ? null : checkArray(res.admin.bundle.project);
		} finally {
			waiting = false;
		}
	},
	async exportBundle(params) {
		return await doCall('ExportBundle', params);
	},
	async exportProject(event) {
		return await doCall('Export', event);
	},
	async importURL(event) {
		return await doCall('ImportURL', event);
	},
	async remove(projectName) {
		await doCall('Delete', { projectName });
	},
	async reload(projectName) {
		await doCall('Reload', { projectName });
	},
	async exportOptions(projectName) {
		const res = await call('projects.ExportOptions', { projectName });
		return checkArray(res?.admin?.options?.option);
	},
	async undefinedSymbols(projectName) {
		const res = await call('projects.GetUndefinedSymbols', { projectName });
		return checkArray(res?.admin?.undefined_symbols?.symbol);
	},
	async createSymbols(projectName) {
		return await call('global_symbols.Create', { projectName });
	},
	get waiting() {
		return waiting;
	}
};

export default ServiceHelper({
	defValues,
	values,
	needAuth: false,
	service: async () => {
		const res = await call('projects.List');
		if (
			res?.isError &&
			Authentication.authenticated &&
			!Authentication.canAccessDashboard &&
			/authentication failure/i.test(
				String(res?.error?.message ?? res?.message ?? res?.error ?? '')
			)
		) {
			return {
				accessDenied: true,
				admin: { projects: { project: [] } }
			};
		}
		return res;
	},
	arrays: ['admin.projects.project'],
	mapping: { projects: 'admin.projects.project', accessDenied: 'accessDenied' },
	beforeUpdate: (res) => {
		for (const project of res.projects) {
			project.comment = decode(project.comment);
			project.ref = checkArray(project.ref);
		}
	}
});
