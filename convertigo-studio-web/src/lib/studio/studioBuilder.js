import { serviceErrorMessage } from '#lib/utils/serviceError.js';

/** Discover declared builders on the project's immediate objects, never by guessed Flow QNames. */
export async function resolveStudioBuilder(projectName, { menu, children }) {
	if (!projectName) return { transport: 'none', builders: [] };
	const project = answered(await menu(projectName));
	const definition = project?.menu ?? project;
	if (definition?.items?.some((item) => item.id === 'frontend.execute')) {
		return { transport: 'ngx', builders: [] };
	}
	let builders = definition?.builders ?? [];
	if (!builders.length) {
		const response = answered(await children(projectName));
		// Folder and file ids are not DatabaseObjects and cannot have context actions.
		// The pages and the entities shown under the project are parts of one of these objects.
		const nodes = response?.children ?? [];
		const objects = nodes.filter(
			(node) => node.id && !node.id.includes(':') && !node.id.includes('/') && !node.display
		);
		const menus = await Promise.all(objects.map(async (node) => answered(await menu(node.id))));
		builders = menus.flatMap((response) => (response?.menu ?? response)?.builders ?? []);
	}
	return { transport: builders.length ? 'actions' : 'none', builders };
}

/** A project whose server does not answer is not one without a builder. */
function answered(response) {
	if (response?.isError && response.error) {
		throw new Error(serviceErrorMessage(response.error, 'The server did not answer.'));
	}
	return response;
}

/** Refresh permissions/state through the same descriptor, without inventing fallback commands. */
export async function refreshStudioBuilder(builder, menu) {
	const response = await menu(builder.target);
	return (
		(response?.menu ?? response)?.builders?.find(
			(candidate) => candidate.id === builder.id && candidate.target === builder.target
		) ?? null
	);
}

/** Attaching never starts a server; serving is idempotent when it is already active. */
export function studioBuilderOperation(builder, command) {
	if (command === 'attach') return builder?.state?.serving ? 'open' : null;
	return command === 'serve' && builder?.state?.serving ? 'open' : command;
}

/** Provider actions are opaque. The host owns only semantic command selection and error handling. */
export async function runStudioBuilderCommand(builder, command, run) {
	const action = builder?.commands?.[command];
	if (!action || action.enabled === false)
		throw new Error(`Builder command unavailable: ${command}`);
	const result = await run(builder.target, action);
	if (!result || result.ok === false || result.isError) {
		// the failed result goes with the error: it holds the reason, as the output of the failed step
		throw new Error(result?.error?.message ?? result?.message ?? 'The builder action failed.', {
			cause: result
		});
	}
	return result;
}

/** a line of a command that warns or informs, as npm and Node write them */
const ONLY_WARNS = /^(?:npm (?:warn|notice)|\(node:\d+\) (?:\[\w+\] )?\w*warning|warn(?:ing)?)\b/i;

/**
 * What a failed action answered, to show as an error: the message of the action only names the action,
 * the reason is the output of its failed step, as the message of a generator. Nothing is invented: a
 * result without such an output is shown as it is.
 * @param {any} result the result of a failed action
 * @returns {any} the result without the flag that told the failure, with the output of its failed step,
 *  what it wrote as errors first, as its error when it is one line that does not only warn, or as a text
 *  beside its details when it is longer
 */
export function studioBuilderFailure(result) {
	if (!result || typeof result !== 'object') return result;
	const failure = { ...result };
	delete failure.ok;
	if (failure.error && typeof failure.error === 'object' && !Array.isArray(failure.error)) {
		// the error of a preparation that failed is what its failed action answered, with its steps
		failure.error = studioBuilderFailure(failure.error);
		return failure;
	}
	const steps = Array.isArray(result.details?.steps) ? result.details.steps : [];
	const failed = steps.filter((step) => step?.ok === false).at(-1);
	// what the step wrote as errors tells more than its other output
	const output = String(failed?.stderr || failed?.stdout || failed?.output || '').trim();
	if (!output || failure.error) return failure;
	if (output.includes('\n')) return { ...failure, output };
	// a line that only warns is not the reason of the failure: it stays in the steps
	return ONLY_WARNS.test(output) ? failure : { ...failure, error: output };
}
