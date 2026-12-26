<script>
	import Button from '#lib/admin/components/Button.svelte';
	import Light from '#lib/common/Light.svelte.js';
	import { call, serverRetryDelay } from '#lib/utils/service.js';
	import { themeContextFromMessage } from './flowAuthoring';
	import { pickerFont, pickerLook } from './flowPickerLook';
	import { editorPage, knownEditorRevisions, pickerRequest } from './flowPickerRequests';
	import StudioEmptyState from './StudioEmptyState.svelte';

	const FLOW_PICKER_RETRY_DELAY_MS = 160;

	/**
	 * @typedef {{
	 *  id: string,
	 *  propertyName?: string,
	 *  displayName?: string,
	 *  value?: any,
	 *  serial?: number
	 * }} PickerTarget
	 */
	/**
	 * @type {{
	 *  active?: boolean,
	 *  embedded?: boolean,
	 *  pickerTarget?: PickerTarget | null,
	 *  frontendThemeContext?: { mode: string, palette: string, tokens: any[] } | null,
	 *  onChange?: (value: any, validation?: {valid: boolean, error: string}) => void
	 * }}
	 */
	let {
		active = true,
		embedded = false,
		pickerTarget = null,
		frontendThemeContext = null,
		onChange = () => {}
	} = $props();

	let host = $state(/** @type {HTMLElement | null} */ (null));
	let frame = $state(/** @type {HTMLIFrameElement | null} */ (null));
	let payload = $state(/** @type {any} */ (null));
	let loading = $state(false);
	let error = $state('');
	let bridgeId = $state('');
	/** the height the editor needs, that the properties give it as far as they can */
	let contentHeight = $state(0);
	let loadSerial = 0;

	$effect(() => {
		function onMessage(event) {
			if (
				event.source !== frame?.contentWindow ||
				event.data?.channel !== 'convertigo-flow-picker' ||
				event.data?.bridgeId !== bridgeId
			) {
				return;
			}
			if (typeof event.data.height === 'number') {
				contentHeight = event.data.height;
				return;
			}
			if (event.data.request) {
				void answer(String(event.data.request), String(event.data.message ?? ''));
				return;
			}
			void receive(String(event.data.message ?? ''));
		}
		window.addEventListener('message', onMessage);
		return () => window.removeEventListener('message', onMessage);
	});

	$effect(() => {
		function onViewerTheme(event) {
			if (event.origin !== window.location.origin || event.source === frame?.contentWindow) {
				return;
			}
			const context = themeContextFromMessage(event.data);
			if (!context || !frame?.contentWindow || !bridgeId) {
				return;
			}
			postContext(frame, bridgeId, context);
		}
		window.addEventListener('message', onViewerTheme);
		return () => window.removeEventListener('message', onViewerTheme);
	});

	$effect(() => {
		const context = frontendThemeContext;
		const targetFrame = frame;
		const id = bridgeId;
		if (!targetFrame?.contentWindow || !id || !payload?.html || !context) {
			return;
		}
		postContext(targetFrame, id, context);
		// A reactive parent update can coincide with a srcdoc refresh. Repeat once
		// after the browser has committed that frame so the new document cannot
		// miss the context message sent to the previous opaque-origin window.
		const scheduled = requestAnimationFrame(() => postContext(targetFrame, id, context));
		return () => cancelAnimationFrame(scheduled);
	});

	$effect(() => {
		const target = pickerTarget;
		if (!active || !target?.id || !target?.propertyName) {
			payload = null;
			return;
		}
		const serial = ++loadSerial;
		void loadEditor(target, serial);
	});

	$effect(() => {
		const theme = Light.mode;
		if (frame && bridgeId && payload?.html) {
			postTheme(frame, bridgeId, theme);
		}
	});

	/**
	 * The look of the Studio for the pages that take the color of their texts from it too: those of a
	 * former library write in white, whatever the color under them.
	 * @param {any} editorPayload
	 */
	function studioLook(editorPayload) {
		return host && editorPayload?.html?.includes('--flow-editor-selection-text')
			? pickerLook(host)
			: '';
	}

	/**
	 * The colors go with the theme: once built, the styles of the Studio resolve to one theme only.
	 * @param {HTMLIFrameElement} targetFrame
	 * @param {string} id
	 * @param {string} theme
	 */
	function postTheme(targetFrame, id, theme) {
		targetFrame.contentWindow?.postMessage(
			{
				channel: 'convertigo-flow-picker',
				bridgeId: id,
				type: 'theme',
				theme,
				look: studioLook(payload)
			},
			'*'
		);
	}

	/**
	 * @param {HTMLIFrameElement} targetFrame
	 * @param {string} id
	 * @param {{ mode: string, palette: string, tokens: any[] }} context
	 */
	function postContext(targetFrame, id, context) {
		if (targetFrame !== frame || id !== bridgeId || !targetFrame.contentWindow) {
			return;
		}
		targetFrame.contentWindow.postMessage(
			{
				channel: 'convertigo-flow-picker',
				bridgeId: id,
				type: 'context',
				// The parent may supply deeply reactive state; postMessage cannot clone proxies.
				context: $state.snapshot(context)
			},
			'*'
		);
	}

	function syncFrameState() {
		const targetFrame = frame;
		const id = bridgeId;
		if (!targetFrame?.contentWindow || !id || !payload?.html) {
			return;
		}
		postTheme(targetFrame, id, Light.mode);
		if (frontendThemeContext) {
			postContext(targetFrame, id, frontendThemeContext);
		}
		void pickerFont().then((font) => {
			if (font && targetFrame === frame && id === bridgeId) {
				targetFrame.contentWindow?.postMessage(
					{ channel: 'convertigo-flow-picker', bridgeId: id, type: 'font', font },
					'*'
				);
			}
		});
	}

	/**
	 * @param {PickerTarget} target
	 * @param {number} serial
	 */
	async function loadEditor(target, serial, attempt = 0) {
		loading = true;
		error = '';
		try {
			const response = await call(
				'studio.flowpicker.Get',
				{
					id: target.id,
					propertyName: target.propertyName,
					value: editorValue(target.value),
					// a retry asks the page again, whatever this session holds
					htmlRevisions: attempt === 0 ? knownEditorRevisions() : ''
				},
				// the first failure is retried silently, the second one shows its cause once
				{ silentError: () => attempt === 0 }
			);
			if (serial !== loadSerial) {
				return;
			}
			const html = editorPage(response);
			if (!html || !response?.state) {
				throw new Error(
					response?.error?.message || response?.message || 'Flow picker is not available'
				);
			}
			bridgeId = crypto.randomUUID();
			payload = {
				...response,
				html,
				state: {
					...response.state,
					mode: 'property',
					embedded: true,
					// an object written as in the code comes back in the form the editors read
					value: response.state.applied?.value ?? editorValue(target.value),
					theme: Light.mode,
					themeContext: frontendThemeContext ?? response.state.themeContext ?? null
				}
			};
		} catch (err) {
			if (
				attempt === 0 &&
				serial === loadSerial &&
				active &&
				pickerTarget?.id === target.id &&
				pickerTarget?.propertyName === target.propertyName
			) {
				// a server marked unavailable answers offline until its delay is over
				await new Promise((resolve) =>
					setTimeout(resolve, Math.max(FLOW_PICKER_RETRY_DELAY_MS, serverRetryDelay()))
				);
				if (
					serial === loadSerial &&
					active &&
					pickerTarget?.id === target.id &&
					pickerTarget?.propertyName === target.propertyName
				) {
					await loadEditor(target, serial, attempt + 1);
					return;
				}
			}
			if (serial === loadSerial) {
				payload = null;
				error = String(err instanceof Error ? err.message : err);
			}
		} finally {
			if (serial === loadSerial) {
				loading = false;
			}
		}
	}

	function retryPicker() {
		const target = pickerTarget;
		if (!active || !target?.id || !target?.propertyName || loading) {
			return;
		}
		void loadEditor(target, ++loadSerial);
	}

	/**
	 * Answers a request an editor sent asynchronously (flowEditor.requestAsync).
	 *
	 * @param {string} requestId
	 * @param {string} message
	 */
	async function answer(requestId, message) {
		const targetFrame = frame;
		const id = bridgeId;
		let response;
		try {
			response = await pickerRequest(pickerTarget, JSON.parse(message || '{}'), (service, data) =>
				call(service, data, { silentError: () => true })
			);
		} catch (err) {
			response = { ok: false, error: String(err instanceof Error ? err.message : err) };
		}
		if (targetFrame !== frame || id !== bridgeId || !targetFrame?.contentWindow) {
			return;
		}
		targetFrame.contentWindow.postMessage(
			{
				channel: 'convertigo-flow-picker',
				bridgeId: id,
				type: 'response',
				request: requestId,
				response: JSON.stringify(response)
			},
			'*'
		);
	}

	/**
	 * @param {string} message
	 */
	async function receive(message) {
		try {
			const event = JSON.parse(message || '{}');
			if (event.type === 'copy') {
				await navigator.clipboard?.writeText(String(event.value ?? ''));
				return;
			}
			if (event.type === 'openExternal' && /^https?:\/\//i.test(String(event.url ?? ''))) {
				window.open(String(event.url), '_blank', 'noopener,noreferrer');
				return;
			}
			if (event.type === 'value') {
				onChange(String(event.value ?? ''), {
					valid: event.valid !== false,
					error: String(event.error ?? '')
				});
			}
		} catch (err) {
			error = String(err instanceof Error ? err.message : err);
		}
	}

	/** @param {any} value */
	function editorValue(value) {
		if (value == null) {
			return '';
		}
		return typeof value === 'string' ? value : JSON.stringify(value);
	}

	/**
	 * @param {any} editorPayload
	 * @param {string} id
	 */
	function frameDocument(editorPayload, id) {
		if (!editorPayload?.html || !editorPayload?.state || !id || !host) {
			return '';
		}
		const data = safeScriptJson({
			bridgeId: id,
			state: editorPayload.state,
			requests: editorPayload.requests ?? {}
		});
		const bootstrap = `<style id="studio-look">${studioLook(editorPayload)}</style><script>(function () {
			var data = ${data};
			var pending = {}, requests = 0;
			function reply(message) {
				window.parent.postMessage({ channel: 'convertigo-flow-picker', bridgeId: data.bridgeId, message: message }, '*');
			}
			window.flowEditor = {
				receive: reply,
				requestAsync: function (message, callback) {
					var id = String(++requests);
					pending[id] = callback;
					window.parent.postMessage({ channel: 'convertigo-flow-picker', bridgeId: data.bridgeId, request: id, message: message }, '*');
				},
				request: function (message) {
					try {
						var request = JSON.parse(message || '{}');
						var name = String(request.name || '');
						if (data.requests[name]) return JSON.stringify(data.requests[name]);
						if (name === 'bindingSources') {
							var property = request.payload && request.payload.property || data.state.property || '';
							var definitions = data.state.info && data.state.info.propertyDefinitions || {};
							var sources = definitions[property] && definitions[property].bindingSources || [];
							return JSON.stringify({ ok: true, bindingSources: sources });
						}
						return JSON.stringify({ ok: false, error: 'Unsupported Flow picker request: ' + name });
					} catch (error) {
						return JSON.stringify({ ok: false, error: String(error) });
					}
				}
			};
			window.addEventListener('message', function (event) {
				var message = event.data || {};
				if (event.source !== window.parent || message.channel !== 'convertigo-flow-picker' || message.bridgeId !== data.bridgeId) return;
				if (message.type === 'font') {
					document.fonts.add(new FontFace('IBM Plex Sans Variable', message.font, { weight: '100 700' }));
				} else if (message.type === 'theme') {
					document.getElementById('studio-look').textContent = message.look;
					data.state.theme = message.theme;
					if (typeof window.flowSetTheme === 'function') window.flowSetTheme(message.theme);
				} else if (message.type === 'context') {
					data.state.themeContext = message.context;
					if (typeof window.flowSetContext === 'function') window.flowSetContext(message.context);
				} else if (message.type === 'response') {
					var callback = pending[message.request];
					delete pending[message.request];
					if (callback) callback(String(message.response || '{}'));
				}
			});
			if (typeof window.receiveFromJava === 'function') window.receiveFromJava(data.state);
			// the editor scrolls in .main: what it holds says the height it needs
			var main = null, sizes = new ResizeObserver(tellHeight);
			function tellHeight() {
				if (!main || !main.lastElementChild) return;
				var style = getComputedStyle(main);
				var height = main.lastElementChild.getBoundingClientRect().bottom - main.getBoundingClientRect().top +
					main.scrollTop + parseFloat(style.paddingBottom) + parseFloat(style.borderBottomWidth);
				window.parent.postMessage({ channel: 'convertigo-flow-picker', bridgeId: data.bridgeId, height: Math.ceil(height) }, '*');
			}
			function followContent() {
				main = document.querySelector('.main');
				sizes.disconnect();
				Array.prototype.forEach.call(main ? main.children : [], function (child) { sizes.observe(child); });
			}
			new MutationObserver(followContent).observe(document.body, { childList: true, subtree: true });
			followContent();
		}());<\/script>`;
		return editorPayload.html.includes('</body>')
			? // the values are not a replacement pattern, whose $ would be read
				editorPayload.html.replace('</body>', () => `${bootstrap}</body>`)
			: `${editorPayload.html}${bootstrap}`;
	}

	/** @param {any} value */
	function safeScriptJson(value) {
		return JSON.stringify(value)
			.replaceAll('<', '\\u003c')
			.replaceAll('\u2028', '\\u2028')
			.replaceAll('\u2029', '\\u2029');
	}
</script>

<div class="studio-flow-picker" bind:this={host}>
	{#if loading}
		<StudioEmptyState message="Loading Flow picker" loading />
	{:else if error && !payload}
		<StudioEmptyState>
			<div class="studio-flow-picker__error" role="alert">
				<span>{error}</span>
				<Button
					label="Retry"
					icon="mdi:refresh"
					class="button-secondary"
					full={false}
					onclick={retryPicker}
				/>
			</div>
		</StudioEmptyState>
	{:else if payload?.html}
		<iframe
			bind:this={frame}
			class="studio-flow-picker__frame"
			style:--flow-picker-content={embedded && contentHeight ? `${contentHeight}px` : null}
			title={`Flow picker for ${pickerTarget?.displayName || pickerTarget?.propertyName || 'property'}`}
			sandbox="allow-scripts"
			srcdoc={frameDocument(payload, bridgeId)}
			onload={syncFrameState}
		></iframe>
		{#if error}
			<div class="studio-flow-picker__status studio-flow-picker__status--error" role="alert">
				{error}
			</div>
		{/if}
	{:else}
		<StudioEmptyState message="No Flow property selected" />
	{/if}
</div>

<style>
	.studio-flow-picker {
		position: relative;
		display: grid;
		height: 100%;
		min-height: 0;
		background: light-dark(var(--color-surface-50), var(--color-surface-950));

		/* the look of the controls of the Studio, for the pages of the pickers: see flowPickerLook.js */
		--flow-editor-ui-font-family: var(--typo-base--font-family);
		--flow-editor-control-font-size: 12.8px;
		--flow-editor-control-min-height: 30px;
		--flow-editor-control-radius: 6.4px;
		--flow-editor-bg: light-dark(var(--color-surface-50), var(--color-surface-950));
		--flow-editor-surface: var(--studio-main-bg);
		--flow-editor-input-bg: var(--studio-control-bg);
		--flow-editor-control-bg: var(--studio-control-bg);
		--flow-editor-secondary-bg: var(--studio-control-bg);
		--flow-editor-border: var(--studio-control-line);
		--flow-editor-divider: var(--studio-control-line);
		--flow-editor-control-border: var(--studio-control-line);
		--flow-editor-border-strong: var(--studio-control-line);
		--flow-editor-secondary-border: var(--studio-control-line);
		--flow-editor-text: var(--studio-text);
		--flow-editor-text-strong: var(--studio-text-strong);
		--flow-editor-control-text: var(--studio-text-strong);
		--flow-editor-secondary-text: var(--studio-text-strong);
		--flow-editor-summary-text: var(--studio-text-strong);
		--flow-editor-label: var(--studio-text-strong);
		--flow-editor-text-muted: light-dark(var(--studio-text-idle), #a3a6a9);
		--flow-editor-link: light-dark(var(--color-primary-900), var(--color-primary-400));
		--flow-editor-icon: light-dark(var(--color-primary-900), var(--color-primary-400));
		--flow-editor-accent: var(--color-primary-500);
		--flow-editor-accent-border: var(--color-primary-500);
		--flow-editor-primary-bg: var(--color-primary-500);
		--flow-editor-primary-active: var(--color-primary-500);
		--flow-editor-primary-text: var(--color-primary-contrast-dark);
		--flow-editor-selection-bg: var(--studio-selection-focus-bg);
		--flow-editor-selection-bg-strong: var(--studio-selection-focus-bg);
		--flow-editor-selection-border: var(--color-primary-500);
		--flow-editor-selection-edge: var(--color-primary-500);
		--flow-editor-selection-text: var(--studio-text-strong);
		--flow-editor-imported-bg: var(--studio-selection-bg);
		--flow-editor-imported-border: var(--studio-control-line);
		--flow-editor-imported-edge: var(--color-primary-500);
		--flow-editor-imported-text: var(--studio-text-strong);
	}

	.studio-flow-picker__frame {
		width: 100%;
		height: 100%;
		/* the whole editor shows when it can: a list cut below the frame is not seen */
		min-height: clamp(18rem, var(--flow-picker-content, 18rem), min(32rem, 62vh));
		border: 0;
		background: light-dark(var(--color-surface-50), var(--color-surface-950));
	}

	.studio-flow-picker__error {
		display: grid;
		justify-items: center;
		gap: 0.75rem;
		max-width: 28rem;
		text-align: center;
	}

	.studio-flow-picker__status {
		position: absolute;
		right: 0.6rem;
		bottom: 0.6rem;
		max-width: calc(100% - 1.2rem);
		border: 1px solid color-mix(in oklab, var(--color-primary-500) 48%, transparent);
		border-radius: 0.45rem;
		background: color-mix(in oklab, var(--color-surface-950) 92%, transparent);
		color: var(--color-surface-50);
		padding: 0.45rem 0.65rem;
		font-size: 0.72rem;
		box-shadow: 0 0.5rem 1.4rem color-mix(in oklab, black 24%, transparent);
	}

	.studio-flow-picker__status--error {
		border-color: color-mix(in oklab, var(--color-error-500) 62%, transparent);
		color: var(--color-error-200);
	}
</style>
