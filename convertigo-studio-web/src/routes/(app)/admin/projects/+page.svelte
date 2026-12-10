<script>
	import { Progress } from '@skeletonlabs/skeleton-svelte';
	import { getAdminPageDocHref } from '#lib/admin/AdminDocumentation.svelte.js';
	import ActionBar from '#lib/admin/components/ActionBar.svelte';
	import Button from '#lib/admin/components/Button.svelte';
	import Card from '#lib/admin/components/Card.svelte';
	import CheckState from '#lib/admin/components/CheckState.svelte';
	import FileUploadField from '#lib/admin/components/FileUploadField.svelte';
	import ProjectEditor from '#lib/admin/components/ProjectEditor.svelte';
	import PropertyType from '#lib/admin/components/PropertyType.svelte';
	import ResponsiveButtons from '#lib/admin/components/ResponsiveButtons.svelte';
	import TableAutoCard from '#lib/admin/components/TableAutoCard.svelte';
	import { deploymentLabels, deploymentLanes, uniqueTexts } from '#lib/admin/deploymentSummary.js';
	import Authentication from '#lib/common/Authentication.svelte.js';
	import InputGroup from '#lib/common/components/InputGroup.svelte';
	import ModalDynamic from '#lib/common/components/ModalDynamic.svelte';
	import Projects from '#lib/common/Projects.svelte.js';
	import { resolve } from '#lib/utils/route.js';
	import { checkArray } from '#lib/utils/service.js';
	import { browser } from '$app/env';
	import { goto } from '$app/navigation';
	import { page } from '$app/state';
	import { getContext, onDestroy, onMount, tick } from 'svelte';
	import { persistedState } from 'svelte-persisted-state';
	import { flip } from 'svelte/animate';
	import { quintOut } from 'svelte/easing';
	import { prefersReducedMotion } from 'svelte/motion';
	import { crossfade } from 'svelte/transition';

	let {
		projects,
		deploy,
		deploymentStatus,
		exportBundle,
		previewBundle,
		exportProject,
		importURL,
		remove,
		refresh,
		reload,
		exportOptions,
		undefinedSymbols,
		createSymbols,
		waiting,
		init
	} = $derived(Projects);
	const projectsDocHref = getAdminPageDocHref('/admin/projects');
	let exportChoices = $state({});
	let selectingExport = $state(false);
	let selectedProjects = $state({});
	let bundleDependencies = $state('false');
	let dependencyCandidates = $state([]);
	let dependencyChoices = $state({});
	let bundlePreviewReady = $state(false);
	/** @type {{ projects: string[], excluded: string[] } | null} */
	let bundleExportReport = $state(null);
	let includedDependencies = $derived(
		dependencyCandidates
			.filter((project) => dependencyChoices[project.name] === 'true')
			.map((project) => project.name)
	);
	let excludedDependencies = $derived(
		dependencyCandidates
			.filter((project) => dependencyChoices[project.name] !== 'true')
			.map((project) => project.name)
	);

	const loadBundleDependencies = async (names) => {
		bundlePreviewReady = false;
		const preview = await previewBundle({
			projects: JSON.stringify(names),
			includeDependencies: 'true'
		});
		if (!preview) return;
		dependencyCandidates = preview.filter((project) => !names.includes(project.name));
		dependencyChoices = Object.fromEntries(
			dependencyCandidates.map((project) => [project.name, 'true'])
		);
		bundlePreviewReady = true;
	};
	/** The deployment followed by this page, its id kept across reloads until dismissed. */
	const followedDeployment = persistedState('admin.projects.deployment', '', { syncTabs: false });
	let deployment = $state(/** @type {Record<string, any> | null} */ (null));
	let deploymentError = $state('');
	let deploymentEnded = $derived(
		!!deployment && deployment.state !== 'preparing' && deployment.state !== 'running'
	);
	/** @type {ReturnType<typeof setTimeout> | undefined} */
	let deploymentTimer;
	/** How long a project takes to change lane, none when a reduced motion is preferred. */
	const laneMotion = (/** @type {number} */ ms) => (prefersReducedMotion.current ? 0 : ms);
	const [sendProject, receiveProject] = crossfade({
		duration: (distance) => laneMotion(Math.max(400, Math.sqrt(distance * 200))),
		fallback: () => ({
			duration: laneMotion(400),
			easing: quintOut,
			css: (t) => `opacity: ${t}; transform: scale(${t})`
		})
	});
	/**
	 * The chips of each lane: the ended ones in the strongest light and dark pairs of the theme.
	 * @type {Record<string, string>}
	 */
	const laneChipClasses = {
		pending: 'bg-surface-200-800',
		running: 'preset-filled-primary-200-800',
		success: 'preset-filled-success-800-200',
		error: 'preset-filled-error-800-200'
	};
	const projectChipClass = (/** @type {string} */ lane, /** @type {string} */ status) =>
		status === 'not_attempted'
			? 'preset-outlined-error-800-200 text-error-800-200'
			: (laneChipClasses[lane] ??
				'border border-dashed border-surface-400-600 text-surface-600-400');
	/** When the followed deployment was last told, 0 if not yet in this page. */
	let deploymentToldAt = 0;
	/** How long an unknown deployment is asked again, as in the Studio: the instance asked may not see it yet. */
	const unknownDeploymentMs = 180000;
	let selectedNames = $derived(
		projects
			.filter((project) => selectedProjects[project.name] === 'true')
			.map((project) => project.name)
	);

	const openBundleExport = async () => {
		if (!selectedNames.length) return;
		const options = await exportOptions(selectedNames[0]);
		exportChoices = Object.fromEntries(options.map((option) => [option.name, 'true']));
		bundleDependencies = 'false';
		dependencyCandidates = [];
		dependencyChoices = {};
		bundlePreviewReady = false;
		modalExport.open({ bundle: true, names: [...selectedNames], options });
	};

	onDestroy(Projects.stop);
	onMount(() => Projects.poll(10000));

	let modalYesNo = getContext('modalYesNo');
	let modalExport = $state();
	let modalDeployUpload = $state();
	let modalDeployURL = $state();
	let modalSymbols;

	const errorText = (result) => {
		const error = result?.error ?? result?.admin?.error ?? result?.errorMessage;
		return typeof error === 'string' ? error : (error?.message ?? error?.['#text'] ?? '');
	};

	/** Reads the followed deployment until its end, through instance restarts and lost answers. */
	async function pollDeployment() {
		clearTimeout(deploymentTimer);
		const id = followedDeployment.current;
		if (!id) return;
		const result = await deploymentStatus(id);
		if (followedDeployment.current !== id) return;
		const status = result?.admin?.deployment;
		const error = errorText(result);
		if (status?.id) {
			deploymentToldAt = Date.now();
			const wasRunning = !deployment || !deploymentEnded;
			deployment = status;
			if (status.state === 'preparing' || status.state === 'running') {
				deploymentTimer = setTimeout(pollDeployment, 1500);
			} else if (wasRunning) {
				await refresh();
			}
		} else if (/authentication failure/i.test(error)) {
			// not allowed to follow the deployments: stop asking, the id is kept for a next visit
		} else if (
			/unknown deployment/i.test(error) &&
			Date.now() - deploymentToldAt > unknownDeploymentMs
		) {
			if (deploymentToldAt) {
				followedDeployment.current = '';
				deployment = {
					file: deployment?.file ?? [],
					state: 'unknown',
					reason: 'The server no longer knows this deployment: its end cannot be followed.'
				};
				await refresh();
			} else {
				// followed before this page and forgotten since
				dismissDeployment();
			}
		} else {
			// the answer was lost or the instance asked does not see the deployment yet: ask again
			deploymentTimer = setTimeout(pollDeployment, 3000);
		}
	}

	function followDeployment(id) {
		followedDeployment.current = id;
		deployment = null;
		deploymentToldAt = Date.now();
		pollDeployment();
	}

	function dismissDeployment() {
		clearTimeout(deploymentTimer);
		followedDeployment.current = '';
		deployment = null;
	}

	/**
	 * A deployment running on the server: the one of these archives if named, else any, whoever
	 * started it.
	 * @param {string[]} [names]
	 */
	async function findDeployment(names) {
		const recent = checkArray((await deploymentStatus(''))?.admin?.deployments?.deployment);
		const running = recent.filter((item) => item.state === 'preparing' || item.state === 'running');
		if (!names) return running[0]?.id;
		return running.find((item) => {
			const files = checkArray(item.file).map((file) => file.name);
			return names.every((name) => files.includes(name));
		})?.id;
	}

	async function submitDeployment(event) {
		deploymentError = '';
		const names = new FormData(event.currentTarget)
			.getAll('file')
			.filter((file) => file instanceof File && file.name)
			.map((file) => /** @type {File} */ (file).name);
		const result = await deploy(event);
		const accepted = result?.admin?.deployment;
		let id = !result?.isError && accepted?.id;
		for (let attempt = 0; !id && result?.offline && attempt < 3; attempt++) {
			// the answer was lost: the server may have received the archives
			await new Promise((resolve) => setTimeout(resolve, 2000));
			id = await findDeployment(names);
		}
		if (!id && !result?.isError && typeof result?.admin?.message === 'string') {
			// deployed before the answer
			dismissDeployment();
			deployment = {
				state: 'succeeded',
				message: result.admin.message,
				file: names.map((name) => ({ name }))
			};
			modalDeployUpload?.close();
			await refresh();
			return;
		}
		if (!id) {
			deploymentError =
				errorText(result) || 'Deployment failed. No deployment result was received.';
			return;
		}
		followDeployment(id);
		modalDeployUpload?.close();
	}

	onMount(() => {
		// the deployments are told to the users allowed to deploy
		if (!['WEB_ADMIN', 'TRIAL', 'PROJECTS_CONFIG'].some((role) => Authentication.hasRole(role))) {
			return;
		}
		if (followedDeployment.current) {
			pollDeployment();
		} else {
			findDeployment().then((id) => {
				if (id && !followedDeployment.current) followDeployment(id);
			});
		}
	});

	onDestroy(() => clearTimeout(deploymentTimer));

	const filterState = persistedState('admin.projects.filter', '', { syncTabs: false });

	let fprojects = $derived(
		projects.filter((s) =>
			JSON.stringify(s).toLowerCase().includes(filterState.current.toLowerCase())
		)
	);

	let editedProject = $state('');
	let scrollJob = 0;

	const findProjectRow = (project) => {
		return [...document.querySelectorAll('.projects-table tr[data-custom]')].find(
			(row) => row.getAttribute('data-custom') === project
		);
	};

	/** @param {Element} element @param {ScrollBehavior} [behavior='smooth'] */
	const centerInViewport = (element, behavior = 'smooth') => {
		const { top, height } = element.getBoundingClientRect();
		const offset = Math.max(0, (window.innerHeight - height) / 2);
		window.scrollTo({
			top: Math.max(0, window.scrollY + top - offset),
			behavior
		});
	};

	/** @param {string} project @param {{behavior?: ScrollBehavior, retries?: number, delayMs?: number}} [options] */
	const scrollToProjectRow = async (
		project,
		{ behavior = 'smooth', retries = 120, delayMs = 50 } = {}
	) => {
		if (!browser || !project) return false;
		const currentJob = ++scrollJob;
		for (let attempt = 0; attempt < retries; attempt++) {
			if (currentJob !== scrollJob) return false;
			await tick();
			const row = findProjectRow(project);
			if (row) {
				const anchor = row.querySelector('table tbody tr') ?? row;
				centerInViewport(anchor, behavior);
				return true;
			}
			await new Promise((resolve) => setTimeout(resolve, delayMs));
		}
		return false;
	};

	const syncEditFromRoute = () => {
		const fromRoute = page.params.project ?? '';
		if (fromRoute === editedProject) return;
		editedProject = fromRoute;
		if (fromRoute) {
			void scrollToProjectRow(fromRoute, { behavior: 'auto' });
		}
	};

	const setEditedProject = async (project) => {
		const next = editedProject == project ? '' : project;
		editedProject = next;
		const nextUrl = next
			? resolve('/(app)/admin/projects/[project]', { project: next })
			: resolve('/(app)/admin/projects');
		const currentUrl = `${page.url.pathname}${page.url.search}${page.url.hash}`;
		if (nextUrl !== currentUrl) {
			await goto(nextUrl, {
				replace: true,
				reset: false,
				refreshAll: false
			});
		}
		if (next) {
			void scrollToProjectRow(next);
		}
	};

	$effect(() => {
		page.params.project;
		syncEditFromRoute();
	});
</script>

<ModalDynamic bind:this={modalExport}>
	{#snippet children({ close, params: { options = [], project, bundle = false, names = [] } = {} })}
		<Card
			title={bundle ? `Exporting ${names.length} projects as a bundle` : `Exporting ${project}`}
		>
			<fieldset disabled={waiting} class="layout-y-stretch">
				{#if bundle}
					<CheckState
						bind:value={
							() => bundleDependencies,
							(value) => {
								bundleDependencies = value;
								if (value === 'true') void loadBundleDependencies(names);
							}
						}
					>
						Include declared dependencies
					</CheckState>
					{#if bundleDependencies === 'true'}
						{#if bundlePreviewReady}
							{#each dependencyCandidates as dependency (dependency.name)}
								<CheckState bind:value={dependencyChoices[dependency.name]}>
									{dependency.name}
									{dependency.version}
								</CheckState>
							{/each}
							<p role="status">
								{names.length + includedDependencies.length} projects to export. Excluded dependencies:
								{excludedDependencies.join(', ') || 'none'}.
							</p>
							{#if excludedDependencies.length}<p class="text-sm text-muted">
									Excluded dependencies must already be available on the destination server.
								</p>{/if}
						{:else}
							<p role="status">
								{waiting
									? 'Loading dependencies...'
									: 'Dependencies could not be listed. Disable and re-enable this option to retry.'}
							</p>
						{/if}
					{/if}
					<p class="text-sm text-muted">
						A ZIP bundle contains one CAR per project and a manifest with versions and dependency
						order.
					</p>
				{/if}
				{#each options as { name, display } (name)}
					<CheckState {name} bind:value={exportChoices[name]}>{display}</CheckState>
				{/each}
				<ActionBar>
					<Button
						icon={waiting ? 'mdi:sync' : 'mdi:export'}
						label={waiting ? 'Exporting...' : 'Export'}
						class="button-primary w-fit!"
						disabled={waiting || (bundle && bundleDependencies === 'true' && !bundlePreviewReady)}
						onclick={async () => {
							if (
								await (bundle
									? exportBundle({
											projects: JSON.stringify(names),
											includeDependencies: bundleDependencies,
											includeProjects: JSON.stringify(
												bundleDependencies === 'true' ? includedDependencies : []
											),
											excludeProjects: JSON.stringify(
												bundleDependencies === 'true' ? excludedDependencies : []
											),
											exportOptions: JSON.stringify(exportChoices)
										})
									: exportProject({
											projectName: project,
											exportOptions: JSON.stringify(exportChoices)
										}))
							) {
								if (bundle) {
									bundleExportReport = {
										projects: [
											...names,
											...(bundleDependencies === 'true' ? includedDependencies : [])
										],
										excluded: bundleDependencies === 'true' ? [...excludedDependencies] : []
									};
									selectingExport = false;
									selectedProjects = {};
								}
								close();
							}
						}}
					/>
					<Button
						icon="mdi:close-circle-outline"
						label="Cancel"
						class="button-secondary w-fit!"
						disabled={waiting}
						onclick={close}
					/>
				</ActionBar>
			</fieldset>
		</Card>
	{/snippet}
</ModalDynamic>

<ModalDynamic bind:this={modalDeployUpload}>
	<Card title="Drop or choose .car/.zip files and Deploy">
		<form onsubmit={submitDeployment}>
			{#if deploymentError}
				<p role="alert" class="rounded-sm preset-tonal-error p break-words">{deploymentError}</p>
			{/if}
			<fieldset disabled={waiting} class="layout-y-stretch">
				<p class="text-sm text-muted">
					Choose one or several CAR/ZIP files, or one distribution ZIP. Several projects are
					deployed in the order of their dependencies; a failure stops the remaining ones, and
					installed sources and deployed projects are kept. The deployment goes on on the server
					once the files are sent, even if this page is closed.
				</p>
				<FileUploadField
					name="file"
					maxFiles={64}
					accept={{ 'application/zip': ['.car', '.zip'] }}
					required
					allowDrop
					dropIcon="mdi:application-outline"
					title="Drop or choose .car/.zip files or a bundle"
					hint="Up to 64 files and 1 GiB in total, then press Deploy"
				/>
				<CheckState name="bAssembleXsl" value="false"
					>Assemble XSL files included in style sheets when deploying</CheckState
				>
