<script>
	import { getAdminPageDocHref } from '#lib/admin/AdminDocumentation.svelte.js';
	import Cache from '#lib/admin/Cache.svelte.js';
	import Card from '#lib/admin/components/Card.svelte';
	import PropertyType from '#lib/admin/components/PropertyType.svelte';
	import ResponsiveButtons from '#lib/admin/components/ResponsiveButtons.svelte';
	import { guardUnsavedChanges } from '#lib/common/ServiceHelper.svelte.js';
	import { getContext, onDestroy, onMount } from 'svelte';
	import { slide } from 'svelte/transition';

	let { clear, cancel, configure, conf, confDefault, confOriginal, loading, hasChanged } =
		$derived(Cache);
	const cacheDocHref = getAdminPageDocHref('/admin/cache');

	onDestroy(Cache.stop);
	const modalYesNo = getContext('modalYesNo');
	onMount(() => guardUnsavedChanges(() => hasChanged, modalYesNo));
</script>

<form onsubmit={configure}>
	<fieldset disabled={loading} class="layout-y-stretch">
		<Card title="Cache Type" docHref={cacheDocHref}>
			{#snippet cornerOption()}
				<ResponsiveButtons
					buttons={[
						{
							label: 'Clear entries',
							icon: 'mdi:delete-outline',
							cls: 'button-primary',
							onclick: clear
						}
					]}
				/>
			{/snippet}
			<p>Choose the desired cache type</p>
			<div class="layout-x-wrap-low w-full justify-around!">
				<PropertyType
					name="cacheType"
					item={[
						{ text: 'File', value: 'com.twinsoft.convertigo.engine.cache.FileCacheManager' },
						{ text: 'Database', value: 'com.twinsoft.convertigo.engine.cache.DatabaseCacheManager' }
					]}
					type="segment"
					bind:value={conf.cacheType}
					{loading}
					defaultValue={confDefault?.cacheType}
					originalValue={confOriginal?.cacheType}
					fit={true}
				/>
				<ResponsiveButtons
					class="h-full grow"
					buttons={[
						{
							label: 'Apply',
							type: 'submit',
							icon: 'mdi:check-all',
							cls: 'button-primary'
						},
						{
							label: 'Create Table and Apply',
							type: 'submit',
							icon: 'mdi:table',
							cls: 'button-primary',
							hidden: !conf?.cacheType.endsWith('DatabaseCacheManager')
						},
						{
							label: 'Cancel',
							icon: 'mdi:close-circle-outline',
							cls: 'button-secondary',
							disabled: !hasChanged,
							onclick: cancel
						}
					]}
				/>
			</div>
		</Card>

		{#if conf?.cacheType.endsWith('DatabaseCacheManager')}
			{@const item = [
				{ value: 'sqlserver', text: 'SQLServer' },
				{ value: 'mysql', text: 'MySQL' },
				{ value: 'mariadb', text: 'MariaDB' },
				{ value: 'postgresql', text: 'PostgreSQL' },
				{ value: 'oracle', text: 'Oracle' }
			]}
			<div class="grid grid-cols-1 gap md:grid-cols-2" transition:slide>
				<Card title="Database Used">
					<PropertyType
						name="databaseType"
						{item}
						type="segment"
						bind:value={conf.databaseType}
						orientation="vertical"
						{loading}
						defaultValue={confDefault?.databaseType}
						originalValue={confOriginal?.databaseType}
					/>
				</Card>

				{#if true}
					{@const sections = [
						{
							title: 'Access Configuration',
							fields: [
								{ label: 'Server Name', name: 'serverName' },
								{ label: 'Access Port', name: 'port' }
							]
						},
						{
							title: 'Configuration of the Identification',
							fields: [
								{ label: 'User Name', name: 'userName' },
								{ label: 'User Password', name: 'userPassword', type: 'password' }
							]
						},
						{
							title: 'Cache Table',
							fields: [
								{ label: 'Database / Service Name', name: 'databaseName' },
								{ label: 'Table Name', name: 'cacheTableName' }
							]
						}
					]}
					{#each sections as { title, fields } (title)}
						<Card {title}>
							{#each fields as field (field.name)}
								<PropertyType
									{...field}
									{loading}
									defaultValue={confDefault[field.name]}
									originalValue={confOriginal[field.name]}
									bind:value={conf[field.name]}
								/>
							{/each}
						</Card>
					{/each}
				{/if}
			</div>
		{/if}
	</fieldset>
</form>
