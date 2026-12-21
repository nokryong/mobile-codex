/* Packaged UI only. Native.postMessage is the sole transport; no remote scripts. */
(() => {
  'use strict';
  const L = window.MobileCodexLocale, t = L.t;
  const LEGACY_PRO_MODEL = 'chatgpt-web:gpt-6-pro', LEGACY_PRO_LABEL = 'GPT-6-Pro';
  const $ = id => document.getElementById(id), C = window.UiCore;
  const pending = new Map(), requestQueue = new Map();
  let agentUi = null, library = null, reading = null, codeReview = null, workLog = null, textFind = null;
  let queueSignature='', queueSteerNow=false, queueRequest=null, queueEdit=null, codexClockReceivedAt=0;
  let liveUi = null;
  let reportsUi = null;
  let terminalState = {id:'', revision:-1, running:false, stopping:false}, terminalSending = false;
  const dialogs = [], frame = fn => (window.requestAnimationFrame || (cb => setTimeout(cb, 0)))(fn);
  let following = true, draftScope = '', draftConsultAccount = '', sending = null, configOriginal = '', sidebarFocus = null, openedImage = null;
  let historyView = {threadId:'', hasMore:false, beforeId:'', total:0, loading:false, loaded:false, top:0};
  const imageReads = new Map();
  let viewerImages = [], viewerIndex = 0, viewerGroup = null;
  let seq = 0, state = {messages: [], sessions: [], projects: [], models: [], accounts: [], account: {}, authState:'unknown', rateLimits: {}, workspace: {}}, folder = '', openedFile = null, login = null, inputResolve = null, toastTimer, fileSeq = 0, modelKey = '', modelRefreshGeneration = 0, displayedRequest = null, projectMenuFocus = null, projectMenuActionClosing = false;
  let fileContextGeneration = 0, fileReadSeq = 0, fileInputContext = null, searchTimer;
  let fileTextMode = false, activeFileSearch = '';
  const fileDrafts = new Map();
  let draftContext = {attachments: [], mentions: [], skills: [], consultPro:false}, draftOptions = {model:'', effort:''}, autocomplete = {items: [], index: -1, token: '', type: '', version: 0};
  const handledReceipts = new Set(), handledVoiceReceipts = new Set();
  let dictationState = {phase:'idle'}, dictationTimer = null;
  let voiceStarting = false, voiceActive = false, voiceRecoveryGeneration = 0;
  let chatIconsEnabled = localStorage.getItem('chat-icons') !== 'off', activityIcon = 'thinking';
  let characterState = {folderName:'', folderConfigured:false, selectedPackId:'builtin', packs:[{id:'builtin',name:'Builtin',valid:true,icons:{}}]};
  let instructionsOriginal = '', instructionsLoaded = false, instructionsSaving = false, devtoolsCheckResult = null, devtoolsCheckSummary = '', devtoolsChecking = false, usageLoading = false, accountActionStatus = {text:'', error:false};
  let resetCredits = null, resetCreditBusy = false, resetCreditScope = '', resetCreditIdempotencyKey = '', resetCreditSelectedId = '', usageGeneration = 0;
  const toolCache = [null, null, null];
  let updateState = {}, updateSourceDirty = false, updateRequestPending = false;
  let linuxStatusError = '', linuxRequestPending = false;
  let textSizePercent = 100;
  function call(action, args = {}) {
    return new Promise((resolve, reject) => {
      if (!window.Native) return reject(new Error(t('Android 앱에서 실행해 주세요.')));
      const id = String(++seq);
      const timer = setTimeout(() => { pending.delete(id); reject(new Error(t('요청 시간이 초과되었습니다. 상태를 확인하고 다시 시도해 주세요.'))); }, ['files.mutate','recovery.restore','updates.install','agents.providers.check'].includes(action) ? 610000 : 150000);
      pending.set(id, {resolve, reject, timer});
      window.Native.postMessage(JSON.stringify({id, action, args}));
    });
  }
  const rpc = (method, params = {}) => call('rpc', {method, params});
  const on = (id, fn, event = 'click') => $(id).addEventListener(event, e => { if (event === 'submit') e.preventDefault(); Promise.resolve().then(() => fn(e)).catch(error => toast(error.message)); });
  function node(tag, text, cls) { const n = document.createElement(tag); if (text != null) n.textContent = text; if (cls) n.className = cls; return n; }
  function button(text, fn, cls = 'secondary-button') { const b = node('button', text, cls); b.type = 'button'; b.addEventListener('click', () => { b.disabled = true; Promise.resolve().then(fn).catch(e => toast(e.message)).finally(() => { b.disabled = false; if (b.dataset.restoreFocus === 'true') b.focus(); }); }); return b; }
  function icon(name) { const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg'); const use = document.createElementNS(svg.namespaceURI, 'use'); use.setAttribute('href', '#i-' + name); svg.append(use); return svg; }
  // Network failures may contain a full HTML response or a multi-line diagnostic.
  // Keep those payloads out of user-facing status text.
  function errorText(error, fallback = t('요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.')) {
    const message = String(error?.message ?? error ?? '').trim();
    return message && message.length <= 240 && !/[\r\n<>]/.test(message)
      && !/(?:bearer\s|gh[pousr]_|github_pat_|access_token|refresh_token|client_secret)/i.test(message) ? message : fallback;
  }
  function toast(message) {
    // A body-level toast is behind modal dialogs, regardless of its z-index.
    const dialog = dialogs.map(id => $(id)).filter(item => item?.open).at(-1);
    const target = $('toast');
    if (dialog) dialog.prepend(target); else document.body.append(target);
    target.textContent = errorText(message); target.hidden = false;
    clearTimeout(toastTimer); toastTimer = setTimeout(() => { target.hidden = true; }, 5500);
  }

  function ensureNotificationSettings() {
    const toggle = $('chat-icons-toggle')?.closest('.settings-row');
    if (!toggle) return;
    const make = (id, title, description) => { const row = node('div', null, 'settings-row'), copy = node('span'), strong = node('strong', title), small = node('small', description), label = node('label', null, 'toggle-switch'), input = node('input'); input.id = id; input.type = 'checkbox'; input.setAttribute('role', 'switch'); input.checked = localStorage.getItem(id) !== 'off'; input.addEventListener('change', () => { try { localStorage.setItem(id, input.checked ? 'on' : 'off'); } catch {} call('notifications.configure', {enabled: $('notifications-toggle')?.checked !== false, vibration: $('notification-vibration-toggle')?.checked !== false}).catch(error => toast(error.message)); }); label.append(input, node('span', null, 'toggle-track')); copy.append(strong, small); row.append(copy, label); return row; };
    const parent = toggle.parentElement;
    if (!$('notifications-toggle')) {
      const notifications = make('notifications-toggle', t('작업 알림'), t('답변 완료와 승인 요청을 Android 상단 알림으로 알려줍니다.'));
      const vibration = make('notification-vibration-toggle', t('알림 진동'), t('작업 알림이 도착할 때 진동합니다.'));
      const permission = node('div', null, 'settings-row notification-permission-row');
      const copy = node('span'), title = node('strong', t('Android 알림 권한')), help = node('small', t('시스템 권한이 꺼져 있으면 상단 알림을 받을 수 없습니다.'));
      const open = button(t('Android 알림 설정'), async () => { await call('notifications.openSettings'); setTimeout(refreshNotificationSettings, 250); }, 'secondary-button');
      open.id = 'notification-settings-button'; copy.append(title, help); permission.append(copy, open);
      parent.insertBefore(permission, toggle); parent.insertBefore(vibration, permission); parent.insertBefore(notifications, vibration);
    }
    function apply(value) {
      if (!value) return;
      $('notifications-toggle').checked = value.enabled !== false;
      $('notification-vibration-toggle').checked = value.vibration !== false;
      const permission = document.querySelector('.notification-permission-row');
      if (permission) permission.hidden = value.permission !== false;
    }
    function refreshNotificationSettings() { return call('notifications.state').then(apply).catch(() => {}); }
    window.refreshNotificationSettings = refreshNotificationSettings;
    refreshNotificationSettings();
  }
  function characterPack(value) { const packs = Array.isArray(value?.packs) ? value.packs : characterState.packs; return packs.find(pack => pack.id === (value?.selectedPackId || characterState.selectedPackId)) || packs.find(pack => pack.id === 'builtin') || packs[0]; }
  function characterVisualKey() { const pack = characterPack(); return characterState.selectedPackId + ':' + JSON.stringify(pack?.icons || {}); }
  function characterErrorText(error) { const text = String(error || ''); for (const prefix of ['아이콘이 없습니다: ', '지원하지 않는 이미지입니다: ']) if (text.startsWith(prefix)) return t(prefix) + text.slice(prefix.length); return t(text); }
  function characterPackName(pack) { return pack?.id === 'builtin' ? t('기본 캐릭터') : (pack?.name || pack?.id || ''); }
  function characterIconUrl(name, pack = characterPack()) {
    const folder = pack?.character || pack?.fallbackCharacter || 'gpt';
    const custom = pack?.id && pack.id !== 'builtin' && !pack.character;
    return (custom ? pack.icons?.[name] || pack.icons?.[C.legacyKeyForEmote(name)] : null)
      || C.chatIconUrl(name, folder) || C.chatIconUrl('explaining', folder);
  }
  function setCharacterState(value) { const next = value?.characters || value; if (!next || !Array.isArray(next.packs)) return; characterState = {...characterState, ...next}; renderCharacterPacks(); }
  function characterIcon(name, cls = '', pack = null) {
    const img = node('img', null, 'chat-character ' + cls); img.src = characterIconUrl(name, pack || undefined); img.alt = ''; img.setAttribute('aria-hidden', 'true'); img.width = 96; img.height = 96; img.loading = 'lazy'; img.decoding = 'async';
    img.addEventListener('error', () => { if (img.dataset.fallback) { img.hidden = true; return; } img.dataset.fallback = 'builtin'; const folder = pack?.character || pack?.fallbackCharacter || 'gpt'; img.src = C.chatIconUrl(name, folder) || C.chatIconUrl('explaining', folder); });
    return img;
  }
  function ensureCharacterPackUi() {
    if ($('character-pack-card')) return;
    const toggle = $('chat-icons-toggle')?.closest('.settings-row'); if (!toggle) return;
    const card = node('section', null, 'character-pack-card'); card.id = 'character-pack-card';
    const head = node('div', null, 'settings-row'), copy = node('span'), folderLabel = node('small', '', 'character-pack-folder'); folderLabel.id = 'character-pack-folder'; copy.append(node('strong', t('캐릭터 팩')), folderLabel); const refresh = button(t('새로고침'), refreshCharacterPacks, 'secondary-button'); refresh.id = 'character-pack-refresh'; refresh.dataset.restoreFocus = 'true'; refresh.setAttribute('aria-label', t('캐릭터 팩 새로고침')); head.append(copy, refresh);
    const actions = node('div', null, 'character-pack-actions'); const choose = button(t('폴더 선택'), chooseCharacterPackFolder, 'secondary-button'); choose.id = 'character-pack-folder-button'; const change = button(t('폴더 변경'), chooseCharacterPackFolder, 'secondary-button'); change.id = 'character-pack-change'; actions.append(choose, change);
    const status = node('p', '', 'muted'); status.id = 'character-pack-status'; status.setAttribute('role','status'); const list = node('div', null, 'character-pack-list'); list.id = 'character-pack-list'; card.append(head, actions, status, list); toggle.closest('.settings-card').after(card);
  }
  function renderCharacterPacks() {
    ensureCharacterPackUi(); const card = $('character-pack-card'); if (!card) return;
    const folder = $('character-pack-folder'), status = $('character-pack-status'), list = $('character-pack-list'); folder.textContent = characterState.folderName || t('기본 캐릭터'); status.textContent = characterErrorText(characterState.error) || (characterState.loading ? t('캐릭터 팩을 불러오는 중…') : (characterState.folderConfigured ? t('캐릭터 팩 폴더가 연결되었습니다.') : '')); $('character-pack-change').hidden = !characterState.folderConfigured; $('character-pack-folder-button').hidden = characterState.folderConfigured; $('character-pack-folder-button').disabled = !!characterState.loading; $('character-pack-refresh').disabled = !!characterState.loading; $('character-pack-change').disabled = !!characterState.loading;
    list.replaceChildren(); const packs = characterState.packs || []; if (characterState.folderConfigured && packs.length <= 1) { list.append(node('p', t('폴더 안에 팩 폴더와 mapping.json, 32개 PNG를 넣어 주세요.'), 'empty-note')); }
    for (const pack of packs) { const row = button('', () => selectCharacterPack(pack.id), 'character-pack-option'); row.dataset.packId = pack.id; row.disabled = !pack.valid || !!characterState.loading; const displayName = characterPackName(pack); row.setAttribute('aria-label', t('캐릭터 팩 선택') + ': ' + displayName); row.setAttribute('aria-pressed', String(pack.id === characterState.selectedPackId)); const preview = node('span', null, 'character-pack-preview'); for (const name of C.chatIconNames().slice(0, 3)) { const image = characterIcon(name, 'character-pack-icon', pack); image.classList.remove('chat-character'); preview.append(image); } const info = node('span', null, 'character-pack-info'); info.append(node('strong', displayName), node('small', pack.valid ? t(pack.id === 'builtin' ? '25개 이모티콘' : '32개 상태') : (characterErrorText(pack.error) || t('사용할 수 없음')))); row.append(preview, info, node('span', pack.id === characterState.selectedPackId ? '✓' : '', 'character-pack-check')); list.append(row); }
  }
  let characterListRequest = null;
  async function loadCharacterPacks() {
    if (characterListRequest || characterState.loading) return characterListRequest;
    characterListRequest = characterRequest('characters.list').finally(() => { characterListRequest = null; });
    return characterListRequest;
  }
  async function characterRequest(action, args) {
    if (characterState.loading) return;
    const focusedPack = document.activeElement?.dataset?.packId || '';
    characterState = {...characterState, loading:true, error:''}; renderCharacterPacks();
    try {
      const result = await call(action, args);
      if (!result?.cancelled) { setCharacterState(result); renderDraftContext(); drawStatusIcons(); drawMessages(); agentUi?.render(); }
    } catch (error) { characterState = {...characterState, error:error.message}; }
    finally { characterState = {...characterState, loading:false}; renderCharacterPacks(); const row = focusedPack && document.querySelector(`[data-pack-id="${CSS.escape(focusedPack)}"]`); if (row) row.focus(); }
  }
  async function chooseCharacterPackFolder() { return characterRequest('characters.chooseFolder'); }
  async function refreshCharacterPacks() { return characterRequest('characters.refresh'); }
  async function selectCharacterPack(id) { return characterRequest('characters.select', {id}); }
  function show(id) {
    sidebar(false);
    if (!$(id).open) { dialogs.push(id); $(id).showModal(); }
  }
  function close(id) { $(id).close(); }
  function dismiss(id) {
    if (id === 'report-dialog' && reportsUi) { reportsUi.cancel(); return; }
    const dirty = (id === 'queue-edit-dialog' && queueEdit && $('queue-edit-text').value !== queueEdit.expectedText)
      || (id === 'editor-dialog' && openedFile && $('editor').value !== openedFile.content)
      || (id === 'config-dialog' && $('config-editor').value !== configOriginal)
      || (id === 'settings-dialog' && instructionsLoaded && $('instructions-editor').value !== instructionsOriginal);
    if (dirty && !confirm(t('저장하지 않은 변경 사항을 닫을까요?'))) return;
    if (id === 'editor-dialog' && openedFile) {
      fileDrafts.delete(fileDraftKey(openedFile.context, openedFile.path));
      $('editor').value = openedFile.content;
    }
    // Keep the request in the queue; selecting its conversation can show it again.
    if (id === 'request-dialog') displayedRequest = null;
    close(id);
  }
  function wireSheetGestures() {
    const mobile = matchMedia('(max-width:760px)');
    document.querySelectorAll('dialog .sheet-grip').forEach(grip => {
      const sheet = grip.closest('dialog');
      let drag = null, suppressClickUntil = 0;
      function reset() {
        const previous = drag; drag = null;
        sheet.classList.remove('sheet-dragging'); sheet.style.removeProperty('--sheet-offset');
        if (previous && grip.hasPointerCapture?.(previous.id)) grip.releasePointerCapture(previous.id);
      }
      grip.addEventListener('pointerdown', e => {
        if (!mobile.matches || !sheet.open || e.isPrimary === false || e.button !== 0) return;
        suppressClickUntil = 0;
        sheet.getAnimations?.().forEach(animation => animation.finish());
        drag = {id:e.pointerId, x:e.clientX, y:e.clientY, dx:0, dy:0};
        grip.setPointerCapture?.(e.pointerId); sheet.classList.add('sheet-dragging');
      });
      grip.addEventListener('pointermove', e => {
        if (!drag || drag.id !== e.pointerId) return;
        drag.dx = e.clientX - drag.x; drag.dy = Math.max(0, e.clientY - drag.y);
        const offset = Math.abs(drag.dx) > drag.dy ? 0 : drag.dy;
        sheet.style.setProperty('--sheet-offset', Math.min(offset, sheet.clientHeight * .85 || offset) + 'px');
      });
      grip.addEventListener('pointerup', e => {
        if (!drag || drag.id !== e.pointerId) return;
        const dx = e.clientX - drag.x, dy = e.clientY - drag.y;
        const threshold = Math.min(112, Math.max(72, sheet.clientHeight * .22));
        const moved = Math.hypot(dx, dy) > 8;
        if (moved) suppressClickUntil = performance.now() + 500;
        reset();
        // Reuse the close path so unsaved instructions still require confirmation.
        if (mobile.matches && sheet.open && dy >= threshold && dy > Math.abs(dx) * 1.25) dismiss(sheet.id);
      });
      grip.addEventListener('pointercancel', () => { suppressClickUntil = performance.now() + 500; reset(); });
      grip.addEventListener('lostpointercapture', reset);
      grip.addEventListener('click', e => {
        // A drag is followed by a synthetic click on some WebViews; keep a short drag open.
        if (e.detail > 0 && performance.now() < suppressClickUntil) { e.preventDefault(); e.stopImmediatePropagation(); }
      }, true);
      sheet.addEventListener('close', reset);
      window.addEventListener('resize', reset);
      window.addEventListener('blur', reset);
    });
  }
  function sidebar(open) {
    const wasOpen = document.body.classList.contains('sidebar-open');
    document.body.classList.toggle('sidebar-open', open); $('scrim').hidden = !open;
    if (matchMedia('(max-width:760px)').matches) {
      $('sidebar').inert = !open; document.querySelector('main').inert = open;
      if (open && !wasOpen) { sidebarFocus = document.activeElement; $('new-chat').focus(); }
      else if (!open && wasOpen) sidebarFocus?.focus({preventScroll:true});
    }
    document.querySelectorAll('.sidebar-toggle').forEach(b => b.setAttribute('aria-expanded', String(open)));
  }
  function setTheme() {
    const choice = $('theme').querySelector('input:checked').value;
    try { localStorage.setItem('theme', choice); } catch {}
    document.documentElement.dataset.theme = choice === 'system' ? (matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light') : choice;
    call('ui.theme', {theme:choice}).catch(() => {});
  }
  function applyTextSize(value) {
    const percent = Number(value);
    if (![75,85,100,115,130,150].includes(percent)) return false;
    textSizePercent = percent;
    document.documentElement.dataset.textSize = String(percent);
    // Native text zoom scales glyphs. This factor only reserves layout space;
    // applying it to font-size as well would enlarge every glyph twice.
    document.documentElement.style.setProperty('--text-size-factor', String(percent / 100));
    if ($('text-size')) $('text-size').value = String(percent);
    return true;
  }
  function ensureTextSizeSettings() {
    const languageRow = $('language').closest('.settings-row');
    const row = node('div', null, 'settings-row text-size-row'), label = node('label');
    label.htmlFor = 'text-size'; label.append(node('strong', t('글자 크기')), node('small', t('폰과 태블릿의 앱 화면에 적용됩니다.')));
    const select = node('select'); select.id = 'text-size'; select.setAttribute('aria-label', t('글자 크기'));
    for (const value of [75,85,100,115,130,150]) select.append(new Option(value === 100 ? t('기본 · 100%') : value + '%', String(value)));
    row.append(label, select); languageRow.after(row);
    try { applyTextSize(JSON.parse(window.Native?.textSize?.() || '{}').percent); } catch {}
    applyTextSize(textSizePercent);
    select.addEventListener('change', async () => {
      const requested = Number(select.value), previous = textSizePercent;
      if (![75,85,100,115,130,150].includes(requested)) { select.value = String(previous); return; }
      select.disabled = true;
      try {
        const result = await call('ui.textSize', {percent:requested});
        if (result.percent !== requested) throw new Error(t('글자 크기를 저장하지 못했습니다.'));
        applyTextSize(result.percent); viewportChanged();
      } catch (error) { applyTextSize(previous); toast(error.message); }
      finally { select.disabled = false; }
    });
  }
  function contextScope(scope = draftScope) { return scope ? scope + ':context' : ''; }
  function optionsScope(scope = draftScope) { return scope ? scope + ':options' : ''; }
  function restoreOptions(scope,next=state) { try { const saved=localStorage.getItem(optionsScope(scope)); if(saved===null){const preferred=next.threadId?{model:next.sessionModel||'',effort:next.sessionEffort||'',fastMode:next.fastMode===true}:next.providerDefaults?.codex||{};return {model:preferred.model||'',effort:preferred.effort||'',fastMode:preferred.fastMode===true};} const value = JSON.parse(saved); if (value.model === LEGACY_PRO_MODEL) { value.model = ''; value.effort = ''; localStorage.setItem(optionsScope(scope), JSON.stringify(value)); } return {model:value.model || '', effort:value.effort || '', fastMode:typeof value.fastMode === 'boolean' ? value.fastMode : undefined}; } catch { return {model:'', effort:''}; } }
  function consultAccountScope(snapshot = state) { return (snapshot.accounts || []).find(account => account.active)?.key || snapshot.account?.id || snapshot.account?.email || accountScope(snapshot.account); }
  function consultScope(scope = draftScope, account = draftConsultAccount) { return contextScope(scope) + ':consult-pro:' + JSON.stringify(account); }
  function saveOptions() { if (!draftScope) return; draftOptions = {model:$('model').value, effort:$('effort').value, fastMode:draftOptions.fastMode === true}; try { localStorage.setItem(optionsScope(), JSON.stringify(draftOptions)); } catch {} }
  function saveDraft() {
    if (!draftScope) return;
    try {
      if ($('prompt').value) localStorage.setItem(draftScope, $('prompt').value); else localStorage.removeItem(draftScope);
      const context = {attachments:draftContext.attachments || [], mentions:draftContext.mentions || [], skills:draftContext.skills || []};
      if (context.attachments.length || context.mentions.length || context.skills.length) localStorage.setItem(contextScope(), JSON.stringify(context)); else localStorage.removeItem(contextScope());
      if (draftContext.consultPro) localStorage.setItem(consultScope(), 'true'); else localStorage.removeItem(consultScope());
    } catch {}
  }
  function restoreContext(scope, account = draftConsultAccount) {
    try { const value = JSON.parse(localStorage.getItem(contextScope(scope)) || '{}'); return {attachments:Array.isArray(value.attachments) ? value.attachments : [], mentions:Array.isArray(value.mentions) ? value.mentions : [], skills:Array.isArray(value.skills) ? value.skills : [], consultPro:false}; }
    catch { return {attachments:[], mentions:[], skills:[], consultPro:false}; }
  }
  function migrateDraftToGeneral(sourceScope, targetScope) {
    try {
      const targetHasContent = localStorage.getItem(targetScope) !== null || localStorage.getItem(contextScope(targetScope)) !== null;
      if (localStorage.getItem(targetScope) === null) {
        const text = localStorage.getItem(sourceScope);
        if (text !== null) localStorage.setItem(targetScope, text);
      }
      if (localStorage.getItem(optionsScope(targetScope)) === null) {
        const options = localStorage.getItem(optionsScope(sourceScope));
        if (options !== null) localStorage.setItem(optionsScope(targetScope), options);
      }
      if (localStorage.getItem(contextScope(targetScope)) === null) {
        const context = restoreContext(sourceScope), safe = {attachments:context.attachments, mentions:[], skills:context.skills};
        if (safe.attachments.length || safe.skills.length) localStorage.setItem(contextScope(targetScope), JSON.stringify(safe));
        if (context.mentions.length) toast(t('프로젝트 파일 멘션은 원래 초안에 남겨 두었습니다.'));
      }
      if (!targetHasContent && localStorage.getItem(consultScope(targetScope)) === null && localStorage.getItem(consultScope(sourceScope)) === 'true') localStorage.setItem(consultScope(targetScope), 'true');
    } catch {}
  }
  function draftKeyFor(scope = draftScope) { return scope.replace(/^draft:/, ''); }
  function removeContext(type, value) {
    draftContext[type] = (draftContext[type] || []).filter(item => item.id !== value && item.path !== value && item.name !== value); renderDraftContext(); saveDraft(); updateSend();
  }
  function renderDraftContext() {
    const target = $('draft-context'); target.replaceChildren();
    const items = [
      ...(draftContext.attachments || []).map(item => ({type:'attachments', value:item, label:item.name || t('첨부 파일')})),
      ...(draftContext.mentions || []).map(item => ({type:'mentions', value:item, label:'@' + (item.name || item.path)})),
      ...(draftContext.skills || []).map(item => ({type:'skills', value:item, label:'$' + item.name}))
    ];
    for (const item of items) {
      const chip = node('span', null, 'context-chip'), image = item.value.image || item.value;
      if (item.type === 'attachments' && C.safeImageUrl(image.url)) { const preview = button('', () => previewImage(image), 'context-image'); preview.setAttribute('aria-label', item.label + t(' 미리 보기')); const img = node('img'); img.src = image.url; img.alt = item.label; preview.append(img); chip.append(preview); }
      chip.append(node('span', item.label)); const remove = button('×', () => removeContext(item.type, item.value.id || item.value.path || item.value.name), 'chip-remove'); remove.setAttribute('aria-label', item.label + t(' 제거')); chip.append(remove); target.append(chip);
    }
    target.hidden = !items.length;
    updateComposerExpansion();
  }
  function setDraftScope(next) {
    const workspaceKey = Object.prototype.hasOwnProperty.call(next.workspace || {}, 'key') ? next.workspace.key : (next.cwd || '');
    const scope = 'draft:' + C.draftKey(workspaceKey || '', next.threadId || 'new');
    const consultAccount = consultAccountScope(next);
    if (scope === draftScope && consultAccount === draftConsultAccount) return;
    const previousScope = draftScope, previousWorkspaceKey = state.workspace?.key || '';
    saveDraft();
    if (consultAccount === draftConsultAccount && !workspaceKey && next.workspace?.selected === false && state.threadId && state.threadId === next.threadId && previousWorkspaceKey && previousScope) migrateDraftToGeneral(previousScope, scope);
    const createdBySend = sending && consultAccount === sending.consultAccount && consultAccount === draftConsultAccount && !state.threadId && next.threadId && state.cwd === next.cwd && state.workspace?.key === next.workspace?.key;
    draftScope = scope; draftConsultAccount = consultAccount; hideAutocomplete(); closeComposerAddMenu(false);
    if (createdBySend) { sending.scopes.add(scope); saveDraft(); saveOptions(); }
    else { try { $('prompt').value = localStorage.getItem(scope) || ''; } catch { $('prompt').value = ''; } draftContext = restoreContext(scope); renderDraftContext(); }
    if (!createdBySend) draftOptions = restoreOptions(scope,next);
    modelKey = '';
    if (draftOptions.fastMode === undefined) draftOptions.fastMode = next.fastMode === true;
    $('model').value = [...$('model').options].some(o => o.value === draftOptions.model) ? draftOptions.model : '';
    efforts(); if ([...$('effort').options].some(o => o.value === draftOptions.effort)) $('effort').value = draftOptions.effort;
    sizeComposer();
  }
  const projectWorkBusy = () => !!state.busy || !!state.proBusy || (state.sessions || []).some(session => !!session.busy);
  const generalFolderAvailable = (workspace = state.workspace) => !workspace?.selected && (workspace?.hasLocalFolder === true || workspace?.available === true);
  const workspaceFilesAvailable = (workspace = state.workspace) => workspace?.selected ? workspace.available !== false : generalFolderAvailable(workspace);
  const workspaceFolderLabel = (workspace = state.workspace) => workspace?.selected ? (workspace.name || t('작업 폴더 선택')) : (workspace.name || 'Codex');
  function fastTier() {
    const selected = $('model').value;
    const model = selected ? state.models.find(m => (m.model || m.id) === selected) : state.models.find(m => m.isDefault);
    const tiers = model?.serviceTiers?.length ? model.serviceTiers : (model?.additionalSpeedTiers || []);
    return tiers.map(tier => typeof tier === 'string' ? tier : tier.id).find(id => id === 'fast' || id === 'priority') || '';
  }
  function updateFastButton() {
    const supported = !!fastTier(), enabled = supported && draftOptions.fastMode === true, control = $('fast-mode');
    control.disabled = !supported || !!state.busy || !!state.proBusy || !!sending;
    control.setAttribute('aria-pressed', String(enabled));
    const title = !supported ? t('선택한 모델은 Fast 모드를 지원하지 않습니다.')
      : state.busy || state.proBusy ? t('Fast 모드는 다음 요청부터 변경할 수 있습니다.')
      : enabled ? t('Fast 모드 켜짐 · 사용량·요금이 더 높을 수 있습니다.') : t('Fast 모드 켜기 · 사용량·요금이 더 높을 수 있습니다.');
    control.title = title; control.setAttribute('aria-label', title);
  }
  const queueScope=()=>({expectedThreadId:state.threadId||'',workspaceKey:state.workspace?.key||''});
  const groupBusy=()=>!!state.busy && !!state.agentRun;
  let queueSwitchPending = false;
  function queueHasContext() {return !!(draftContext.attachments.length||draftContext.skills.length||draftContext.mentions.length||draftContext.consultPro);}
  function renderChatQueue() {
    const rows=Array.isArray(state.queuedMessages)?state.queuedMessages:[];
    const host=$('chat-queue'), list=$('chat-queue-list'), header=$('chat-queue-title'), run=$('chat-queue-run');
    host.hidden=!rows.length;
    header.textContent=t(state.queueArmed?'대기 메시지 {count}건':'{count}건 대기 · 일시 중지됨',{count:rows.length});
    $('queue-next').textContent = rows[0]?.status === 'queued' ? rows[0].text : rows.length ? t('전송 여부 확인 필요') : '';
    if (!rows.length && $('queue-dialog').open) close('queue-dialog');
    run.hidden=!rows.length;
    run.disabled=queueSwitchPending||!!sending||(!state.queueArmed&&(rows[0]?.status!=='queued'||!!state.proBusy||!!state.busy&&!groupBusy()));
    run.textContent=state.queueArmed?t('일시 중지'):t('대기열 실행');
    $('queue-switch').textContent=run.textContent;
    $('queue-switch').disabled=run.disabled;
    $('queue-hint').textContent=state.queueArmed?t('편집하거나 순서를 바꾸려면 일시 중지하세요.'):t('자동 전송 일시 중지');
    const key=JSON.stringify([state.threadId,state.workspace?.key,rows,!!state.queueArmed,L.language()]);
    if(key===queueSignature)return;
    queueSignature=key;list.replaceChildren();
    for(const [index,row] of rows.entries()){
      const item=node('div',null,'chat-queue-row');
      const content=node('span',row.text||'','chat-queue-text');content.title=row.text||'';
      const uncertain=row.status!=='queued';
      if(uncertain)content.append(node('small',t('전송 여부 확인 필요'),'chat-queue-uncertain'));
      const copy=button(t('복사'),()=>copyText(row.text||'',copy),'secondary-button');
      const remove=button(t('제거'),async()=>{
        if(uncertain&&!confirm(t('이미 전송되었을 수 있습니다. 대기 기록만 제거할까요?')))return;
        const scope=queueScope();
        if(key!==queueSignature)return;
        await call('chat.queue.remove',{...scope,id:row.id});
      },'secondary-button');
      const controls=node('div',null,'queue-controls');
      if (!uncertain && !state.queueArmed) {
        const target = {...queueScope(), id:row.id, expectedText:row.text};
        for (const step of [-1,1]) {
          const neighbor = rows[index + step];
          if (!neighbor || neighbor.status !== 'queued') continue;
          const move = button('', async () => {
            if (key !== queueSignature) return;
            await call('chat.queue.move',{...target, step, neighborId:neighbor.id});
          }, 'icon-button queue-move');
          move.title = step === -1 ? t('위로 이동') : t('아래로 이동');
          move.setAttribute('aria-label',move.title); move.append(icon(step === -1 ? 'up' : 'down'));
          controls.append(move);
        }
        controls.append(button(t('편집'), () => {
          if (key !== queueSignature) return;
          queueEdit = target;
          $('queue-edit-text').value = row.text;
          show('queue-edit-dialog'); $('queue-edit-text').focus();
        },'secondary-button'));
      }
      controls.append(copy,remove);
      item.classList.toggle('editable', !uncertain && !state.queueArmed);
      item.append(content,controls);list.append(item);
    }
  }
  function formatWorkClock(ms) {
    const sec=Math.max(0,Math.floor((Number(ms)||0)/1000));
    return Math.floor(sec/60)+':'+String(sec%60).padStart(2,'0');
  }
  function updateCodexClock() {
    const host=$('codex-clock'),clock=state.codexClock;
    host.hidden=!clock||!state.busy;
    if(!host.hidden)host.textContent=t('경과 시간 {time}',{time:formatWorkClock(Number(clock.ms)+(clock.running?Math.max(0,performance.now()-codexClockReceivedAt):0))});
  }
  function updateSend() {
    $('voice-input').disabled = !draftScope || voiceStarting || voiceActive || !!sending || !!liveUi?.active();
    liveUi?.update();
    $('voice-input').setAttribute('aria-busy', String(voiceStarting || voiceActive));
    $('send').disabled = ((!$('prompt').value.trim() && !(draftContext.attachments || []).length) || !!sending || voiceStarting || voiceActive || (state.workspace?.selected && state.workspace.available === false));
    const queued=groupBusy(), steering=state.busy && !!state.turnId && !queued;
    const immediate=$('queue-steer-now');
    immediate.hidden=!queued||!state.turnId||!state.agentRun?.active?.includes('codex');
    immediate.disabled=!!sending||!$('prompt').value.trim()||voiceStarting||voiceActive;
    immediate.textContent=t('지금 Codex에게 추가 지시');
    $('send').setAttribute('aria-label',queued?t('메시지를 대기열에 추가'):steering?t('진행 중인 작업에 추가 지시'):t('메시지 보내기'));
    $('send').title=queued?t('대기열에 추가'):steering?t('추가 지시'):t('보내기'); $('composer-attach').disabled=!!sending; updateFastButton();
    renderChatQueue(); syncComposerExpansion();
  }
  function closeComposerAddMenu(restoreFocus = true) {
    if ($('composer-add-menu').hidden) return false;
    $('composer-add-menu').hidden = true; $('add-attachment').setAttribute('aria-expanded', 'false');
    if (restoreFocus) $('add-attachment').focus();
    return true;
  }
  function openComposerAddMenu(last = false) {
    hideAutocomplete(); updateSend(); $('composer-add-menu').hidden = false; $('add-attachment').setAttribute('aria-expanded', 'true');
    const choices = [...$('composer-add-menu').querySelectorAll('button:not(:disabled)')];
    (last ? choices.at(-1) : choices[0])?.focus();
  }
  function scrollLatest() {
    if (reading) finishReading(true);
    following = true;
    $('chat-scroll').scrollTop = $('chat-scroll').scrollHeight;
    historyView.top = $('chat-scroll').scrollTop;
    $('jump-latest').hidden = true;
  }
  function updateComposerExpansion() { syncComposerExpansion(); sizeComposer(); }
  function syncComposerExpansion() {
    const composer = $('composer');
    // Keep task controls reachable while reading messages outside the input.
    composer.classList.toggle('composer-expanded', !!state.busy || !!state.proBusy || !$('dictation').hidden || !$('draft-context').hidden || !$('chat-queue').hidden || $('model-picker').open || composer.contains(document.activeElement));
  }
  function sizeComposer() {
    const field = $('prompt'), cap = Math.max(60, Math.min(160, window.innerHeight * .24));
    field.style.height = '0px';
    field.style.height = Math.max(36, Math.min(field.scrollHeight, cap)) + 'px';
    field.style.overflowY = field.scrollHeight > cap ? 'auto' : 'hidden';
    updateSend();
    if (following) scrollLatest();
  }
  function viewportChanged() {
    // Native already excludes the IME. min() also handles older visual-viewport-only resizing.
    const visual = window.visualViewport, height = visual && visual.scale === 1 ? Math.min(window.innerHeight, visual.height) : window.innerHeight;
    document.documentElement.style.setProperty('--app-height', height + 'px');
    sizeComposer();
    positionModelPicker();
    if (following) frame(() => { if (following) scrollLatest(); });
    if (!matchMedia('(max-width:760px)').matches) {
      document.body.classList.remove('sidebar-open'); $('scrim').hidden = true;
      $('sidebar').inert = false; document.querySelector('main').inert = false;
    } else $('sidebar').inert = !document.body.classList.contains('sidebar-open');
  }
  function optionsSummary() {
    updateFastButton();
    const model = $('model').selectedOptions[0]?.textContent || t('모델 목록 조회 필요');
    const effort = $('effort').selectedOptions[0]?.textContent || t('추론 설정 정보 없음');
    const approval = $('approval-mode').selectedOptions[0]?.textContent || t('자동 검토');
    $('model-summary').textContent = model;
    $('effort-summary').textContent = $('effort').value ? effort : '';
    $('composer-options').setAttribute('aria-label', t('작업 설정: ') + model + t(', 추론 ') + effort + t(', 승인 ') + approval);
    $('composer-options').title = model + ' · ' + effort;
    $('approval-mode').title = t('Codex 승인 방식') + ': ' + approval;
    $('approval-mode').setAttribute('aria-label', t('Codex 승인 방식'));
    $('permission-help').textContent = state.busy ? t('작업이 끝나면 권한을 변경할 수 있습니다.') : ({'read-only':t('파일을 읽고 검토합니다.'), 'workspace-write':t('선택한 프로젝트의 파일을 수정할 수 있습니다.'), 'danger-full-access':t('앱에 허용된 기기 파일과 명령에 접근할 수 있습니다.')}[$('permissions').value] || '');
    const current = state.models.find(m => (m.model || m.id) === $('model').value) || state.models.find(m => m.isDefault);
    $('model-help').textContent = current?.description || (current ? t('연결된 계정에서 사용할 수 있는 모델입니다.') : t('모델 목록을 새로고침해 주세요.'));
    syncReasoningPicker();
  }
  function positionModelPicker() {
    const picker = $('model-picker'); if (!picker.open) return;
    const anchor = $('composer-options').getBoundingClientRect(), viewport = window.visualViewport;
    const left = viewport?.offsetLeft || 0, top = viewport?.offsetTop || 0;
    const width = viewport?.width || innerWidth, height = viewport?.height || innerHeight;
    const availableAbove = anchor.top - top - 20, availableBelow = top + height - anchor.bottom - 20;
    const below = availableAbove < 220 && availableBelow > availableAbove;
    picker.style.left = Math.max(left + 12, Math.min(anchor.left, left + width - picker.offsetWidth - 12)) + 'px';
    picker.style.top = below ? anchor.bottom + 8 + 'px' : 'auto';
    picker.style.bottom = below ? 'auto' : innerHeight - anchor.top + 8 + 'px';
    picker.style.maxHeight = Math.max(100, below ? availableBelow : availableAbove) + 'px';
  }
  function sizeModelPicker() {
    if (!$('model-picker').open) return;
    const panel = $('model-picker').classList.contains('show-models') ? $('model-panel') : $('reasoning-panel');
    $('model-picker-panels').style.height = panel.scrollHeight + 'px';
    positionModelPicker();
  }
  function showModelPanel(models, focus = true) {
    $('model-picker').classList.toggle('show-models', models);
    $('reasoning-panel').inert = models; $('model-panel').inert = !models;
    $('reasoning-panel').setAttribute('aria-hidden', String(models)); $('model-panel').setAttribute('aria-hidden', String(!models));
    $('model-picker-model').setAttribute('aria-expanded', String(models));
    $('model-picker-title').textContent = t(models ? '모델' : '추론 강도');
    sizeModelPicker();
    if (focus) (models ? $('model-list').querySelector('input:checked, input') || $('model-picker-back') : $('model-picker-model')).focus({preventScroll:true});
  }
  function previewReasoning() {
    const options = [...$('effort').options].filter(option => option.value), slider = $('effort-slider');
    const option = options[Number(slider.value)];
    if (option) $('effort-heading').textContent = option.textContent;
    slider.setAttribute('aria-valuetext', option?.textContent || t('추론 강도 조절 미지원'));
    slider.style.setProperty('--effort-fill', (options.length > 1 ? Number(slider.value) / (options.length - 1) * 100 : 0) + '%');
  }
  function syncReasoningPicker() {
    const options = [...$('effort').options].filter(option => option.value), slider = $('effort-slider');
    $('model-heading').textContent = $('model').selectedOptions[0]?.textContent || t('모델 목록 조회 필요');
    $('effort-heading').textContent = $('effort').value ? $('effort').selectedOptions[0].textContent : t('모델');
    slider.max = String(Math.max(0, options.length - 1));
    slider.value = String(Math.max(0, options.findIndex(option => option.value === $('effort').value)));
    slider.disabled = options.length < 2;
    $('reasoning-control').hidden = !options.length; $('effort-unavailable').hidden = !!options.length;
    previewReasoning(); sizeModelPicker();
  }
  function refreshPickerModels() {
    const generation = ++modelRefreshGeneration, status = $('model-refresh-status');
    status.textContent = t('모델 목록 확인 중…'); status.hidden = false;
    call('models.refresh').then(() => {
      if (generation === modelRefreshGeneration) status.hidden = true;
    }).catch(() => {
      if (generation !== modelRefreshGeneration) return;
      status.textContent = t('모델 목록을 갱신하지 못했습니다. 이전 목록을 표시합니다.');
    });
  }
  function syncPermissionControls(mode, disabled = !!state.busy) {
    const value = ['read-only','workspace-write','danger-full-access'].includes(mode) ? mode : 'workspace-write';
    $('permissions').value = value; $('permissions').disabled = disabled;
    document.querySelectorAll('input[name="permission"]').forEach(r => { r.checked = r.value === value; r.disabled = disabled; });
  }
  function syncApprovalControl(disabled = !!state.busy) {
    const select = $('approval-mode'); select.value = state.approvalMode || 'auto-review'; select.disabled = disabled;
  }
  async function setApprovalMode(mode) {
    const previous = state.approvalMode || 'auto-review';
    $('approval-mode').disabled = true;
    try { await call('approvals.set', {mode}); state.approvalMode = mode; }
    catch (error) { $('approval-mode').value = previous; throw error; }
    finally { $('approval-mode').value = state.approvalMode || previous; $('approval-mode').disabled = !!state.busy; optionsSummary(); }
  }
  async function setPermissionMode(mode) {
    const previous = state.permissions || 'workspace-write';
    syncPermissionControls(mode, true); optionsSummary();
    try { await call('permissions.set', {mode}); state.permissions = mode; }
    catch (error) { syncPermissionControls(previous, !!state.busy); throw error; }
    finally { syncPermissionControls(state.permissions, !!state.busy); optionsSummary(); }
  }
  async function insertToken(token, item) {
    const scope = draftScope, field = $('prompt'), start = field.selectionStart, end = field.selectionEnd, original = field.value, selectedToken = (item.kind === 'skill' ? '$' : '@') + item.name, before = original.slice(0, start).replace(/(?:^|\s)[@$][^\s@#$]*$/, m => m.slice(0, m.lastIndexOf(token)) + selectedToken);
    let mention = null;
    if (item.kind === 'mention' && !draftContext.mentions.some(x => x.path === item.path)) {
      mention = item.path.startsWith('app://') ? {name:item.name, path:item.path} : await call('files.mention', {path:item.path});
    }
    if (scope !== draftScope || field.value !== original) return;
    field.value = before + ' ' + original.slice(end); field.selectionStart = field.selectionEnd = before.length + 1;
    if (item.kind === 'skill' && !draftContext.skills.some(x => x.path === item.path || x.name === item.name)) draftContext.skills.push({name:item.name, path:item.path});
    if (mention) draftContext.mentions.push({name:mention.name || item.name, path:mention.path || item.path});
    hideAutocomplete(); renderDraftContext(); saveDraft(); sizeComposer(); field.focus();
  }
  function insertParticipant(id) {
    const field = $('prompt'), start = field.selectionStart, original = field.value;
    const before = original.slice(0, start).replace(/@[^\s@#$]*$/, '@' + id);
    field.value = before + ' ' + original.slice(field.selectionEnd).replace(/^ /, ''); field.selectionStart = field.selectionEnd = before.length + 1;
    hideAutocomplete(); saveDraft(); sizeComposer(); updateSend(); field.focus();
  }
  function addParticipant(id) {
    const field = $('prompt');
    if (field.disabled || field.readOnly || !agentUi?.mentionChoices('').some(p => p.id === id)) return;
    const prefix = '@' + id;
    const value = field.value === prefix || field.value.startsWith(prefix + ' ') ? field.value : prefix + ' ' + field.value;
    if (value.length > field.maxLength) { toast(t('초안이 너무 깁니다. 내용을 줄여 주세요.')); return; }
    field.value = value;
    hideAutocomplete(); saveDraft(); sizeComposer(); updateSend();
    field.focus(); field.setSelectionRange(value.length,value.length);
  }
  function hideAutocomplete() {
    autocomplete = {...autocomplete, version:autocomplete.version + 1, items:[], index:-1};
    $('autocomplete').hidden = true; $('autocomplete').replaceChildren(); $('prompt').setAttribute('aria-expanded', 'false');
  }
  function chooseAutocomplete(item) {
    if (item.run) return item.run();
    return insertToken(autocomplete.token, item);
  }
  function drawAutocomplete(items, messages = []) {
    const target = $('autocomplete'); target.replaceChildren(); autocomplete.items = items; autocomplete.index = items.length ? 0 : -1;
    target.append(node('div', autocomplete.type === '$' ? t('스킬') : t('파일 및 앱'), 'autocomplete-heading'));
    for (const [index, item] of items.entries()) {
      const row = button('', () => chooseAutocomplete(item), 'autocomplete-item'); row.setAttribute('role', 'option');
      row.id = 'context-option-' + index; row.dataset.index = String(index);
      row.append(node('strong', item.label || item.name), node('small', item.detail || item.path || ''));
      target.append(row);
    }
    for (const message of messages) { const status = node('p', message, 'autocomplete-status'); status.setAttribute('role', 'status'); target.append(status); }
    target.hidden = false; $('prompt').setAttribute('aria-expanded', 'true'); updateAutocompleteActive();
  }
  function updateAutocompleteActive() {
    $('autocomplete').querySelectorAll('.autocomplete-item').forEach((el, i) => el.setAttribute('aria-selected', String(i === autocomplete.index)));
    if (autocomplete.index >= 0) $('prompt').setAttribute('aria-activedescendant', 'context-option-' + autocomplete.index);
    else $('prompt').removeAttribute('aria-activedescendant');
  }
  async function queryAutocomplete(directory = '') {
    const field = $('prompt'), before = field.value.slice(0, field.selectionStart), match = before.match(/(?:^|\s)([@$])([^\s@#$]*)$/);
    if (!match) return hideAutocomplete();
    const type = match[1], query = directory ? '' : match[2], version = ++autocomplete.version, scope = draftScope;
    autocomplete.type = type; autocomplete.token = type + query;
    const current = () => version === autocomplete.version && scope === draftScope;
    const retry = {label:t('다시 불러오기'), detail:t('사용 가능한 목록을 새로 확인합니다.'), run:() => queryAutocomplete(directory)};
    drawAutocomplete([], [t('사용 가능한 ') + (type === '$' ? t('스킬') : t('파일 및 앱')) + t('을 불러오는 중…')]);
    if (type === '$') {
      try {
        const result = await rpc('skills/list', {cwds:state.cwd ? [state.cwd] : [], forceReload:true});
        if (!current()) return;
        const items = [], seen = new Set(), messages = [];
        for (const group of result.data || []) {
          for (const error of group.errors || []) messages.push(error.message || t('일부 스킬을 읽지 못했습니다.'));
          for (const skill of group.skills || []) {
            if (skill.enabled === false || !skill.name || !skill.path || seen.has(skill.path)) continue;
            if (query && !(skill.name + ' ' + (skill.description || '')).toLowerCase().includes(query.toLowerCase())) continue;
            seen.add(skill.path); items.push({kind:'skill', name:skill.name, path:skill.path, label:'$' + skill.name, detail:skill.description || skill.path});
          }
        }
        if (!items.length) messages.push(query ? t('일치하는 스킬이 없습니다.') : t('사용 가능한 스킬이 없습니다. 스킬 폴더를 가져와 추가하세요.'));
        drawAutocomplete([...items, {label:t('스킬 가져오기'), detail:t('SKILL.md가 들어 있는 폴더 선택'), run:() => { hideAutocomplete(); $('skill-import').click(); }}], messages);
      } catch (error) {
        if (current()) drawAutocomplete([retry], [t('스킬 목록을 불러오지 못했습니다. ') + error.message]);
      }
      return;
    }
    const sections = {files:[], apps:[]}, messages = {files:t('파일을 불러오는 중…'), apps:t('앱을 불러오는 중…')};
    // Calling a participant is plain text in the message; Engine reads it to pick who answers.
    const people = directory ? [] : (agentUi?.mentionChoices(query) || []).map(p => ({label:'@' + p.id, detail:p.id === 'all' ? t('참가자 모두 호출') : t('{name} 호출', {name:p.name}), run:() => insertParticipant(p.id)}));
    const render = () => { if (current()) drawAutocomplete([...people, ...sections.files, ...sections.apps], Object.values(messages).filter(Boolean)); };
    // Render each source when ready: a slow app connection must not hide local files.
    const filesRequest = state.workspace?.selected
      ? call(query ? 'files.search' : 'files.list', query ? {query} : {path:directory})
      : Promise.resolve({entries:[]});
    filesRequest.then(result => {
      if (!current()) return;
      sections.files = (result.entries || []).filter(x => x.path).map(x => x.directory
        ? {label:x.name + '/', detail:t('폴더 열기'), run:() => queryAutocomplete(x.path)}
        : {kind:'mention', name:x.name || C.basename(x.path), path:x.path, label:'@' + (x.name || C.basename(x.path)), detail:t('파일 · ') + x.path});
      if (directory && !query) sections.files.unshift({label:t('상위 폴더'), detail:directory, run:() => queryAutocomplete(directory.split('/').slice(0,-1).join('/'))});
      messages.files = !state.workspace?.selected ? t('프로젝트를 선택하면 파일 목록도 표시됩니다.') : sections.files.length ? '' : t('일치하는 파일이 없습니다.');
      render();
    }).catch(error => { if (current()) { messages.files = t('파일 목록을 불러오지 못했습니다. ') + error.message; sections.files = [retry]; render(); } });
    rpc('app/list', {}).then(result => {
      if (!current()) return;
      sections.apps = (result.data || result.apps || []).filter(x => x.isAccessible && x.isEnabled && (!query || (x.name || x.id || '').toLowerCase().includes(query.toLowerCase())))
        .map(x => ({kind:'mention', name:x.name || x.id, path:'app://' + x.id, label:'@' + (x.name || x.id), detail:t('연결된 앱')}));
      messages.apps = sections.apps.length ? '' : t('사용 가능한 연결 앱이 없습니다.'); render();
    }).catch(error => { if (current()) { messages.apps = t('앱 목록을 불러오지 못했습니다. ') + error.message; if (!sections.files.includes(retry)) sections.apps = [retry]; render(); } });
  }
  async function chooseAttachment() {
    const key = draftKeyFor(), result = await call('attachments.pick', {draftKey:key});
    acceptPickedAttachments(result, key);
  }
  function acceptPickedAttachments(result, receiptKey) {
    if (!result) return;
    const key = result.draftKey || receiptKey || draftKeyFor(), receipt = result.receiptId || '';
    if (receipt && handledReceipts.has(receipt)) return;
    const scope = 'draft:' + key, context = scope === draftScope ? draftContext : restoreContext(scope), ids = new Set(context.attachments.map(x => x.id));
    context.attachments.push(...(result.attachments || []).filter(x => x?.id && !ids.has(x.id)));
    try { if (context.attachments.length || context.mentions.length || context.skills.length) localStorage.setItem(contextScope(scope), JSON.stringify(context)); }
    catch { toast(t('첨부 초안을 저장할 공간이 부족합니다. 첨부를 줄인 뒤 다시 시도해 주세요.')); return; }
    if (scope === draftScope) { draftContext = context; renderDraftContext(); updateSend(); }
    if (result.errors?.length && !result.cancelled) toast(result.errors.join('\n'));
    if (receipt) { handledReceipts.add(receipt); call('attachments.ack', {receiptId:receipt}).catch(() => {}); }
  }
  async function startVoiceInput() {
    if (voiceStarting || voiceActive || !draftScope || sending) return;
    const field = $('prompt'); saveDraft(); hideAutocomplete();
    const draft = {scope:draftKeyFor(), original:field.value, start:field.selectionStart, end:field.selectionEnd};
    field.blur(); voiceStarting = true; updateSend();
    try { await call('voice.start', draft); }
    finally { voiceStarting = false; updateSend(); await recoverVoiceInput(); }
  }
  function drawDictation(value) {
    dictationState = value || {phase:'idle'};
    const phase = dictationState.phase || 'idle', active = phase !== 'idle';
    $('dictation').hidden = !active;
    $('prompt').readOnly = active;
    $('dictation-status').textContent = ({permission:t('마이크 권한 확인 중'), starting:t('마이크 준비 중…'), listening:t('듣고 있어요…'), transcribing:t('음성을 텍스트로 바꾸는 중…')})[phase] || '';
    $('dictation-preview').textContent = dictationState.partial || '';
    $('dictation-level').value = Number(dictationState.level) || 0;
    $('dictation-done').disabled = phase !== 'listening';
    clearInterval(dictationTimer); dictationTimer = null;
    const base = Date.now(), elapsed = Number(dictationState.elapsedMs) || 0;
    const tick = () => { const seconds = Math.floor((elapsed + (phase === 'listening' ? Date.now() - base : 0)) / 1000); $('dictation-time').textContent = Math.floor(seconds / 60) + ':' + String(seconds % 60).padStart(2,'0'); };
    tick(); if (phase === 'listening') dictationTimer = setInterval(tick, 1000);
    voiceActive = active; updateComposerExpansion(); updateSend(); viewportChanged();
  }
  function mergeVoiceText(current, result) {
    if (!result.text) return current;
    if (current === result.original) {
      const start = Math.max(0, Math.min(current.length, Number.isInteger(result.start) ? result.start : current.length));
      const end = Math.max(start, Math.min(current.length, Number.isInteger(result.end) ? result.end : start));
      return current.slice(0, start) + result.text + current.slice(end);
    }
    return current + (!current || /\s$/.test(current) ? '' : '\n') + result.text;
  }
  function acceptVoiceReceipt(result) {
    if (!result || result.origin !== 'main' || !result.receiptId || !result.scope || handledVoiceReceipts.has(result.receiptId)) return;
    const scope = 'draft:' + result.scope, marker = 'voice-receipt:' + result.receiptId;
    try {
      let journal = JSON.parse(localStorage.getItem(marker) || 'null');
      if (!journal?.done) {
        const current = scope === draftScope ? $('prompt').value : localStorage.getItem(scope) || '';
        if (!journal) {
          journal = {before:current, after:mergeVoiceText(current, result)};
          localStorage.setItem(marker, JSON.stringify(journal));
        }
        // A process restart between saving the draft and its completion marker must not append twice.
        const merged = current === journal.before || current === journal.after ? journal.after : mergeVoiceText(current, {...result, original:null});
        localStorage.setItem(scope, merged);
        localStorage.setItem(marker, JSON.stringify({done:true}));
        if (scope === draftScope) { $('prompt').value = merged; sizeComposer(); }
        if (result.error) toast(result.error);
        else if (result.text && scope !== draftScope) toast(t('원래 대화의 음성 초안을 저장했습니다.'));
      }
      handledVoiceReceipts.add(result.receiptId);
      call('voice.ack', {receiptId:result.receiptId}).then(() => localStorage.removeItem(marker)).catch(() => {});
    } catch { toast(t('음성 초안을 저장하지 못했습니다. 저장 공간을 확인한 뒤 앱을 다시 열어 주세요.')); }
  }
  async function recoverVoiceInput() {
    const generation = ++voiceRecoveryGeneration;
    try {
      const result = await call('voice.recover');
      if (generation !== voiceRecoveryGeneration) return;
      if (result.dictation) drawDictation(result.dictation);
      voiceActive = !!result.active; updateSend();
      for (const receipt of result.receipts || []) acceptVoiceReceipt(receipt);
    } catch { /* Receipts remain native until the next resume or startup. */ }
  }
  function drawUpdates(value) {
    if (!value || (Number.isFinite(value.revision) && value.revision < (updateState.revision || 0))) return;
    updateState = value;
    const busy = !!value.busy || updateRequestPending, release = value.candidate;
    if (value.versionName) { $('update-current').textContent = t('현재 ') + value.versionName + t(' · 빌드 ') + value.versionCode; $('app-version').textContent = value.versionName; }
    if (!updateSourceDirty) { if (value.repository) $('update-repository').value = value.repository; if (typeof value.prereleases === 'boolean') $('update-prereleases').checked = value.prereleases; }
    $('update-repository').disabled = busy; $('update-prereleases').disabled = busy; $('update-check').disabled = busy;
    $('update-status').textContent = value.message || t('공식 업데이트는 앱을 열 때 확인합니다.');
    $('update-cancel').hidden = !value.canCancel; $('update-cancel').disabled = updateRequestPending;
    $('update-progress').hidden = !['downloading','verifying'].includes(value.status);
    const percent = release?.size ? Math.max(0, Math.min(100, 100 * (value.received || 0) / release.size)) : 0;
    $('update-progress').value = percent;
    $('update-release').hidden = !release;
    $('update-version').textContent = release ? t('공개 릴리스 ') + release.versionName : '';
    $('update-size').textContent = release ? (release.size / 1048576).toFixed(1) + ' MiB' + (value.status === 'downloading' ? ' · ' + Math.floor(percent) + '%' : '') : '';
    $('update-notes').textContent = release?.notes || '';
    $('update-download').hidden = !value.available || !!value.ready; $('update-download').disabled = busy || updateSourceDirty;
    $('update-permission').hidden = !value.ready || !!value.canInstall; $('update-permission').disabled = busy;
    $('update-install').hidden = !value.ready; $('update-install').disabled = busy || updateSourceDirty || !value.canInstall || state.busy;
    $('update-clear').hidden = !value.ready && !value.hasDownload; $('update-clear').disabled = busy;
  }
  async function loadUpdates() { try { drawUpdates(await call('updates.state')); } catch(error) { $('update-status').textContent = error.message; } }
  // Only the bundled notes use our bilingual outline. Remote release bodies remain literal text.
  let bundledNotes;
  async function showInstalledNotes() {
    const box = $('installed-notes');
    if (!$('installed-changes').open) return;
    box.textContent = t('불러오는 중…');
    try {
      bundledNotes ??= ((await call('updates.notes')).notes || '').replace(/\r\n?/g, '\n');
      const language = L.language() === 'ko' ? '한국어' : 'English';
      const section = bundledNotes.split(/^## /m).find(part => part.startsWith(language + '\n'));
      const lines = section ? section.split('\n').slice(1) : bundledNotes.split('\n');
      const content = document.createDocumentFragment();
      let list;
      for (const line of lines) {
        if (!line.trim()) continue;
        if (line.startsWith('- ')) {
          if (!list) { list = node('ul'); content.append(list); }
          list.append(node('li',line.slice(2)));
        } else {
          list = null;
          content.append(line.startsWith('### ') ? node('h4',line.slice(4)) : node('p',line));
        }
      }
      if (!content.childNodes.length) content.append(node('p', t('이 빌드에 포함된 릴리즈 노트가 없습니다.')));
      box.replaceChildren(content);
    } catch (error) { box.textContent = error.message; }
  }
  $('installed-changes').addEventListener('toggle',showInstalledNotes);
  async function updateAction(action) {
    if (updateRequestPending) return;
    updateRequestPending = true; drawUpdates(updateState);
    try {
      if (action === 'check' && updateSourceDirty) {
        const result = await call('updates.configure', {repository:$('update-repository').value.trim(), prereleases:$('update-prereleases').checked});
        updateSourceDirty = false; drawUpdates(result);
      }
      const result = await call('updates.' + action, ['download','install'].includes(action) ? {sha256:updateState.candidate?.sha256 || ''} : {});
      if (result.status) drawUpdates(result);
    } finally { updateRequestPending = false; drawUpdates(updateState); }
  }
  function inline(target,text) {
    const pattern = /(`+)([^`\n]+?)\1|\*\*([^*\n]+)\*\*|\[([^\]\r\n]+)\]\((<[^>\r\n]+>|[^)\r\n]+)\)|~~([^~\n]+)~~|(?<!\*)\*([^*\n]+)\*(?!\*)|(?<![\w_])_([^_\n]+)_(?![\w_])/g;
    let position=0;
    for(const m of text.matchAll(pattern)){
      target.append(document.createTextNode(text.slice(position,m.index)));
      if(m[2]!=null)target.append(node('code',m[2]));
      else if(m[3]!=null)target.append(node('strong',m[3]));
      else if(m[4]!=null&&m[5]!=null){
        const dest=m[5].trim();
        const local=C.localFileReference(dest);
        if(/^https?:\/\/[^\s]+$/i.test(dest)){
          const link=button(m[4],()=>call('ui.openLink',{url:dest}),'inline-link');
          link.title=dest;target.append(link);
        } else if(local){
          const scope=fileContext(),thread=state.threadId||'';
          const link=button(m[4],()=>openLocalLink(local,scope,thread),'inline-link local-file-link');
          link.title=local.path+(local.line?':'+local.line:'');target.append(link);
        }else target.append(document.createTextNode(m[0]));
      }else if(m[6]!=null)target.append(node('s',m[6]));
      else target.append(node('em',m[7]??m[8]));
      position=m.index+m[0].length;
    }
    target.append(document.createTextNode(text.slice(position)));
  }
  function imageCard(attachment, label = '', gallery = [attachment], group = null) {
    const figure = node('figure', null, 'image-card');
    if (!C.safeImageUrl(attachment.url)) { figure.append(node('p', t('이미지 주소를 읽을 수 없습니다.'), 'muted')); return figure; }
    const open = button('', () => previewImage(attachment, gallery, group), 'image-open');
    open.setAttribute('aria-label', (label || attachment.name || t('생성 이미지')) + t(' 크게 보기'));
    const img = node('img'); img.src = attachment.url; img.alt = label || attachment.name || t('생성 이미지'); img.loading = 'lazy'; img.decoding = 'async';
    if (attachment.width && attachment.height) { img.width = attachment.width; img.height = attachment.height; }
    const error = node('p', t('이미지를 불러오지 못했습니다.'), 'muted'); error.hidden = true;
    img.addEventListener('load', () => { if (following) scrollLatest(); });
    img.addEventListener('error', () => { error.hidden = false; });
    open.append(img); figure.append(open, error);
    const caption = node('figcaption'); caption.append(node('span', attachment.name || label || t('이미지')));
    if (attachment.id) caption.append(button(t('저장'), () => call('images.export', {id:attachment.id, name:attachment.name})));
    figure.append(caption); return figure;
  }
  function previewImage(attachment, gallery = [attachment], group = null) {
    if (!C.safeImageUrl(attachment.url)) return;
    viewerImages = gallery.filter(a => a && C.safeImageUrl(a.url)); viewerIndex = Math.max(0, viewerImages.indexOf(attachment)); viewerGroup = group;
    updateViewer(); show('image-dialog');
  }
  function updateViewer(reset = true) {
    const attachment = viewerImages[viewerIndex]; if (!attachment) return; openedImage = attachment;
    $('image-title').textContent = attachment.name || t('이미지'); $('image-preview').src = attachment.url;
    $('image-preview').alt = attachment.name || t('이미지'); $('image-save').hidden = !attachment.id;
    $('image-counter').textContent = (viewerIndex + 1) + ' / ' + viewerImages.length;
    $('image-navigation').hidden = viewerImages.length < 2;
    $('image-prev').disabled = viewerIndex === 0; $('image-next').disabled = viewerIndex === viewerImages.length - 1;
    $('image-thumbnails').replaceChildren(); $('image-thumbnails').hidden = viewerImages.length < 2;
    viewerImages.forEach((item, i) => {
      const b = button('', () => { viewerIndex = i; updateViewer(); }, 'image-thumbnail');
      b.setAttribute('aria-label', (i+1) + t('번째 이미지')); b.setAttribute('aria-current', String(i === viewerIndex));
      const img = node('img'); img.src = item.url; img.alt = ''; img.loading = 'lazy'; b.append(img); $('image-thumbnails').append(b);
    });
    if (reset) { $('image-stage').classList.remove('zoomed'); $('image-stage').scrollTop = 0; $('image-stage').scrollLeft = 0; $('image-zoom').setAttribute('aria-pressed', 'false'); }
  }
  function changeImage(delta) {
    const next = viewerIndex + delta;
    if (next < 0 || next >= viewerImages.length) return;
    viewerIndex = next; updateViewer();
  }
  function imageGallery(attachments, group) {
    const gallery = node('div', null, 'image-gallery'); gallery.classList.toggle('multiple', attachments.length > 1);
    gallery.setAttribute('aria-label', t('이미지 ') + attachments.length + t('장'));
    for (const attachment of attachments) gallery.append(imageCard(attachment, '', attachments, group));
    if (viewerGroup === group && $('image-dialog').open) {
      viewerImages = attachments.filter(a => C.safeImageUrl(a.url));
      viewerIndex = Math.max(0, viewerImages.findIndex(a => a.id === openedImage?.id)); updateViewer(false);
    }
    return gallery;
  }
  function sentAttachments(attachments) {
    const wrap = node('div', null, 'sent-attachments');
    for (const attachment of attachments || []) {
      if (attachment.image?.url || attachment.url) wrap.append(imageCard(attachment.image || attachment, attachment.name));
      else {
        const b = button(attachment.name || t('첨부 파일'), () => call('attachments.export', {id:attachment.id, name:attachment.name}), 'attachment-download');
        b.prepend(icon('file')); wrap.append(b);
      }
    }
    return wrap;
  }
  function imageReference(target, path, label) {
    if (!C.localImagePath(path)) { target.append(node('span', label || path)); return; }
    let gallery = target.lastElementChild;
    if (!gallery?.classList.contains('markdown-gallery')) { gallery = node('div', null, 'image-gallery markdown-gallery'); gallery.attachments = []; target.append(gallery); }
    const index = gallery.attachments.length; gallery.attachments.push(null); gallery.classList.toggle('multiple', gallery.attachments.length > 1);
    const placeholder = node('div', t('이미지 불러오는 중…'), 'image-placeholder'); gallery.append(placeholder);
    const key = (state.workspace.key || state.cwd || '') + '\n' + path;
    if (!imageReads.has(key)) {
      const request = call('images.read', {path}); imageReads.set(key, request);
      request.catch(() => imageReads.delete(key));
    }
    imageReads.get(key).then(attachment => {
      if (placeholder.isConnected) { gallery.attachments[index] = attachment; placeholder.replaceWith(imageCard(attachment, label, gallery.attachments)); }
    }).catch(e => { if (placeholder.isConnected) placeholder.textContent = t('이미지를 불러오지 못했습니다: ') + e.message; });
  }
  async function copyText(text, btn, normalText = t('복사'), copiedText = t('복사됨!')) {
    const finish = () => {
      clearTimeout(btn._copyResetTimer);
      btn.classList.add('copied');
      btn.textContent = copiedText;
      btn.prepend(icon('check'));
      btn._copyResetTimer = setTimeout(() => {
        if (btn.isConnected) {
          btn.classList.remove('copied');
          btn.textContent = normalText;
          btn.prepend(icon('copy'));
        }
      }, 2000);
    };
    try {
      let copied = false;
      if (navigator.clipboard?.writeText) {
        try { await navigator.clipboard.writeText(text); copied = true; } catch { /* Try the native clipboard below. */ }
      }
      if (!copied && window.Native) {
        await call('ui.copyCode', {code: text}); copied = true;
      } else if (!copied && document.execCommand) {
        const ta = document.createElement('textarea');
        const focused = document.activeElement;
        ta.value = text;
        ta.style.position = 'fixed';
        ta.style.opacity = '0';
        document.body.appendChild(ta);
        ta.focus();
        ta.select();
        try { copied = document.execCommand('copy'); }
        finally { ta.remove(); focused?.focus(); }
      }
      if (!copied) throw new Error('Clipboard unavailable');
      finish();
    } catch {
      toast(t('클립보드에 복사하지 못했습니다.'));
    }
  }
  function codeCard(lang, codeText, streaming) {
    const card = node('div', null, 'code-card');
    const head = node('div', null, 'code-head');
    const langSpan = node('span', (lang || 'code').trim().toLowerCase(), 'code-lang');
    const copy = button(t('복사'), () => copyText(codeText, copy), 'code-copy-btn');
    copy.setAttribute('aria-label', t('코드 복사'));
    copy.prepend(icon('copy'));
    head.append(langSpan, copy);
    const pre = node('pre');
    const code = node('code', codeText);
    pre.append(code);
    codeReview?.wrapCode(pre, code, head, codeText, lang, streaming);
    card.append(head, pre);
    return card;
  }
  const widgetValues=new Map();
  function renderMobileWidget(raw,messageId,blockIndex){
    const spec=C.parseMobileWidget(raw);if(!spec)return null;
    const key=JSON.stringify([state.threadId||'',messageId,blockIndex,raw]);
    let remembered=widgetValues.get(key);
    if(!remembered){remembered=Object.create(null);widgetValues.set(key,remembered);while(widgetValues.size>64)widgetValues.delete(widgetValues.keys().next().value);}
    const section=node('section',null,'mobile-widget');section.append(node('strong',spec.title,'mobile-widget-title'));
    if(spec.kind==='calculator'){
      const values=Object.create(null),outputs=node('div',null,'mobile-widget-results');
      const resultNodes=spec.outputs.map(result=>{const row=node('div',null,'mobile-widget-result'),value=node('output','');row.append(node('span',result.label),value);outputs.append(row);return {result,value};});
      const update=()=>{for(const {result,value} of resultNodes){const n=C.mobileWidgetValue(result.expr,values);value.textContent=n===null?'—':n.toLocaleString(L.language(),{maximumFractionDigits:4})+(result.unit?' '+result.unit:'');}};
      for(const input of spec.inputs){
        const field=node('label',null,'mobile-widget-input'),heading=node('span',null,'mobile-widget-input-label'),amount=node('output',''),slider=node('input');
        slider.type='range';slider.min=String(input.min);slider.max=String(input.max);slider.step=String(input.step);slider.value=String(typeof remembered[input.id]==='number'?remembered[input.id]:input.value);
        slider.setAttribute('aria-label',input.label);heading.append(node('span',input.label),amount);field.append(heading,slider);section.append(field);
        const sync=()=>{values[input.id]=Number(slider.value);remembered[input.id]=values[input.id];amount.textContent=values[input.id].toLocaleString(L.language(),{maximumFractionDigits:4})+(input.unit?' '+input.unit:'');update();};
        slider.addEventListener('input',sync);sync();
      }
      section.append(outputs);update();
    }else if(spec.kind==='checklist'){
      const progress=node('small',''),items=[];
      const update=()=>{progress.textContent=t('완료 {done}/{total}',{done:items.filter(x=>x.checked).length,total:items.length});};
      section.append(progress);
      spec.items.forEach((item,i)=>{
        const row=node('label',null,'mobile-widget-check'),check=node('input');check.type='checkbox';check.checked=remembered['check'+i]===true;
        check.addEventListener('change',()=>{remembered['check'+i]=check.checked;update();});items.push(check);row.append(check,node('span',item));section.append(row);
      });update();
    }else if(spec.kind==='choice'){
      const select=node('select'),detail=node('p','','mobile-widget-detail');
      spec.options.forEach((option,i)=>select.add(new Option(option.label,String(i))));
      select.setAttribute('aria-label',spec.title);select.value=String(Number.isInteger(remembered.choice)?remembered.choice:0);
      const update=()=>{remembered.choice=Number(select.value)||0;detail.textContent=spec.options[remembered.choice]?.detail||'';};
      select.addEventListener('change',update);section.append(select,detail);update();
    }else if(spec.kind==='bar'){
      const maximum=Math.max(1,...spec.rows.map(row=>row.value));
      for(const item of spec.rows){const row=node('div',null,'mobile-widget-bar'),heading=node('span',null,'mobile-widget-input-label'),bar=node('progress');
        heading.append(node('span',item.label),node('strong',item.value.toLocaleString(L.language(),{maximumFractionDigits:4})));
        bar.max=maximum;bar.value=item.value;bar.setAttribute('aria-label',item.label);row.append(heading,bar);section.append(row);}
    }
    return section;
  }
  function parseMarkdownBlocks(text) {
    const blocks = [];
    const codeFence = /```([^\n]*)\n([\s\S]*?)(?:```|$)/g;
    let lastIndex = 0, match;
    while ((match = codeFence.exec(text)) !== null) {
      if (match.index > lastIndex) {
        blocks.push({type:'prose', content: text.slice(lastIndex, match.index)});
      }
      blocks.push({type:'code',lang:match[1],content:match[2],closed:match[0].endsWith('```')});
      lastIndex = codeFence.lastIndex;
    }
    if (lastIndex < text.length) {
      blocks.push({type:'prose', content: text.slice(lastIndex)});
    }
    return blocks;
  }
  function tableCells(line){
    const s=line.trim(),cells=[''];let hasPipe=false,lastSeparator=-1;
    for(let i=0;i<s.length;i++){
      const ch=s[i];
      if(ch==='\\'&&(s[i+1]==='|'||s[i+1]==='\\')){cells[cells.length-1]+=s[++i];continue;}
      if(ch==='`'){
        let end=i+1;while(s[end]==='`')end++;
        const ticks=s.slice(i,end);let close=end;
        while((close=s.indexOf(ticks,close))!==-1){
          if(s[close-1]!=='`'&&s[close+ticks.length]!=='`')break;
          close+=ticks.length;
        }
        if(close>=0){cells[cells.length-1]+=s.slice(i,close+ticks.length).replace(/\\\|/g,'|');i=close+ticks.length-1;continue;}
        cells[cells.length-1]+=ticks;i=end-1;continue;
      }
      if(ch==='|'){hasPipe=true;lastSeparator=i;cells.push('');}
      else cells[cells.length-1]+=ch;
    }
    if(s.startsWith('|'))cells.shift();
    if(lastSeparator===s.length-1)cells.pop();
    return {cells:cells.map(c=>c.trim()),hasPipe};
  }
  function renderProseLines(target, content) {
    let paragraph = null, list = null;
    const lines = content.split('\n');
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i];
      if (!line.trim()) { paragraph = null; list = null; continue; }
      const image = line.match(/^\s*!\[([^\]]*)\]\((?:<([^>]+)>|([^\n]+))\)\s*$/);
      if (image) { imageReference(target, image[2] || image[3], image[1]); paragraph = null; list = null; continue; }
      const header = tableCells(line);
      const delimiter = tableCells(lines[i + 1] || '');
      if (header.hasPipe && header.cells.length > 0 && header.cells.length <= 20 &&
          header.cells.length === delimiter.cells.length &&
          delimiter.cells.every(cell => /^:?-{3,}:?$/.test(cell))) {
        paragraph = null; list = null;
        const wrap = node('div', null, 'table-wrap');
        const table = node('table', null, 'markdown-table');
        const thead = node('thead'), headerRow = node('tr');
        const alignments = delimiter.cells.map(cell => cell.endsWith(':') ? (cell.startsWith(':') ? 'center' : 'right') : 'left');
        header.cells.forEach((cell, c) => {
          const th = node('th'); th.style.textAlign = alignments[c]; inline(th, cell); headerRow.append(th);
        });
        thead.append(headerRow); table.append(thead);
        i++;
        const tbody = node('tbody');
        while (i + 1 < lines.length && lines[i + 1].trim()) {
          const row = tableCells(lines[i + 1]);
          if (!row.hasPipe) break;
          i++;
          const tr = node('tr');
          for (let c = 0; c < header.cells.length; c++) {
            const td = node('td'); td.style.textAlign = alignments[c]; inline(td, row.cells[c] || ''); tr.append(td);
          }
          tbody.append(tr);
        }
        table.append(tbody); wrap.append(table);
        target.append(wrap);
        continue;
      }
      if (/^\s*(?:---+|\*\*\*+|___+)\s*$/.test(line)) {
        target.append(node('hr', null, 'prose-hr'));
        paragraph = null; list = null;
        continue;
      }
      const item = line.match(/^\s*(?:[-*+] |\d+[.)] )(.*)$/), heading = line.match(/^#{1,6} (.*)$/);
      if (item) {
        const tag = /^\s*\d/.test(line) ? 'ol' : 'ul';
        if (!list || list.tagName.toLowerCase() !== tag) { list = node(tag); target.append(list); }
        const li = node('li'); inline(li, item[1]); list.append(li); paragraph = null;
      } else if (heading || line.startsWith('> ')) {
        const block = node(heading ? 'h3' : 'blockquote'); inline(block, heading ? heading[1] : line.slice(2)); target.append(block); paragraph = null; list = null;
      } else {
        list = null;
        if (!paragraph) { paragraph = node('p', null, 'prose-line'); target.append(paragraph); }
        else paragraph.append(document.createTextNode('\n'));
        inline(paragraph, line);
      }
    }
  }
  function prose(target,text,messageId,streaming){
    target.replaceChildren();
    // Render only complete declarative widget fences in completed assistant messages.
    const blocks=parseMarkdownBlocks(text);
    blocks.forEach((block,index)=>{
      if(block.type==='code'){
        const widget=state.widgetsEnabled!==false&&!streaming&&block.closed&&block.lang.trim().toLowerCase()==='mobile-widget'?renderMobileWidget(block.content,messageId,index):null;
        target.append(widget||codeCard(block.lang,block.content,streaming));
      }else renderProseLines(target,block.content);
    });
  }
  function renderMessageIconTags(target, pack, previousIcons, streaming) {
    // Replace only assistant prose. Code examples and user messages retain their literal text.
    const walker = document.createTreeWalker(target, NodeFilter.SHOW_TEXT);
    const nodes = [];
    while (walker.nextNode()) {
      const textNode = walker.currentNode;
      if (!textNode.parentElement?.closest('code,pre,button,.mobile-widget')) nodes.push(textNode);
    }
    for (const textNode of nodes) {
      const text = textNode.nodeValue || '';
      const pattern = streaming
        ? /\[\[\s*(icon|codepet_emote)\s*:\s*([^\]\r\n]*?)\s*\]\]|\[\[\s*(?:(?:icon|codepet_emote)(?:\s*:\s*[^\]\r\n]*\]?)?|codepet_emot|codepet_emo|codepet_em|codepet_e|codepet_|codepet|codepe|codep|code|ico|cod|ic|co|i|c)?$/gi
        : /\[\[\s*(icon|codepet_emote)\s*:\s*([^\]\r\n]*?)\s*\]\]|\[\[\s*(?:(?:icon|codepet_emote)(?:\s*:\s*[^\]\r\n]*\]?)?|codepet_emot|codepet_emo|codepet_em|codepet_e|codepet_|codepet|codepe|codep|code|ico|cod|ic|co|i|c)$/gi;
      let match, cursor = 0, changed = false;
      const fragment = document.createDocumentFragment();
      while ((match = pattern.exec(text))) {
        changed = true;
        fragment.append(document.createTextNode(text.slice(cursor, match.index)));
        const iconName = match[2] === undefined ? null : (match[1].toLowerCase() === 'codepet_emote' ? C.chatEmoteForTag(match[2]) : C.chatIconForTag(match[2]));
        if (chatIconsEnabled && iconName) {
          const url = characterIconUrl(iconName, pack || undefined);
          const oldIndex = previousIcons.findIndex(image => image.dataset.messageIconKey === iconName && image.getAttribute('src') === url);
          const image = oldIndex < 0 ? characterIcon(iconName, '', pack) : previousIcons.splice(oldIndex, 1)[0];
          image.dataset.messageIconKey = iconName;
          fragment.append(image);
        }
        cursor = match.index + match[0].length;
      }
      if (changed) {
        fragment.append(document.createTextNode(text.slice(cursor)));
        textNode.replaceWith(fragment);
      }
    }
    for (const paragraph of target.querySelectorAll('p.prose-line')) {
      if (!paragraph.textContent.trim() && !paragraph.querySelector('img,button')) paragraph.remove();
    }
  }
  function drawStatusIcons() {
    for (const [id, name] of [['welcome-character','greeting'], ['activity-character',activityIcon]]) {
      const host = $(id); host.hidden = !chatIconsEnabled;
      if (!chatIconsEnabled) host.replaceChildren();
      else if (host.dataset.icon !== name || host.dataset.pack !== characterVisualKey() || !host.firstChild) { host.replaceChildren(characterIcon(name)); host.dataset.icon = name; host.dataset.pack = characterVisualKey(); }
    }
  }
  function setChatIcons() {
    chatIconsEnabled = $('chat-icons-toggle').checked;
    try { localStorage.setItem('chat-icons', chatIconsEnabled ? 'on' : 'off'); } catch { toast(t('아이콘 설정을 저장하지 못했습니다.')); }
    drawStatusIcons(); drawMessages();
    syncChatIcons();
  }
  function syncChatIcons() { call('chat.icons.set', {enabled:chatIconsEnabled}).catch(() => {}); }
  function historyStatus(message = '') {
    let status = $('history-status');
    if (!status) { status = node('p', '', 'history-status'); status.id = 'history-status'; status.setAttribute('role','status'); $('messages').before(status); }
    status.textContent = message; status.hidden = !message;
  }
  function historySnapshot(next, changedThread) {
    const incoming = next.messages || [], meta = next.messageHistory;
    if (changedThread && reading) finishReading(false);
    if (reading?.afterId) {
      // Streaming state describes the tail, not the historical page currently on screen.
      reading.latest = {messages:incoming, messageHistory:meta};
      return {...next, messages:state.messages, messageHistory:state.messageHistory};
    }
    const total = Number(meta?.total) || incoming.length;
    const overlap = incoming.length ? (state.messages || []).findIndex(m => m.id === incoming[0].id) : -1;
    const retain = !changedThread && meta && historyView.loaded && total >= historyView.total && overlap >= 0;
    if (retain) {
      const ids = new Set(incoming.map(m => m.id));
      next = {...next, messages:[...(state.messages || []).slice(0,overlap).filter(m => !ids.has(m.id)), ...incoming]};
      historyView.total = total;
    } else {
      historyView = {threadId:next.threadId || '', hasMore:meta?.hasMore === true, beforeId:meta?.beforeId || '', total,
        loading:false, loaded:false, top:changedThread ? 0 : $('chat-scroll').scrollTop};
      historyStatus();
    }
    return next;
  }
  function finishReading(restore) {
    const view = reading;
    reading = null;
    $('reading-location').hidden = $('load-newer').hidden = true;
    $('messages').querySelector('.search-target')?.classList.remove('search-target');
    if (restore && view?.afterId && view.threadId === state.threadId) {
      state = historySnapshot({...state, ...view.latest}, true);
      drawMessages();
    }
  }
  function revealMessage(id) {
    const area = $('chat-scroll'), el = [...$('messages').children].find(item => item.dataset.id === id);
    if (!el) throw new Error(t('이전 메시지 위치가 오래되었습니다. 대화를 다시 열어 주세요.'));
    el.classList.add('search-target');
    el.tabIndex = -1;
    el.focus({preventScroll:true});
    const offset = Math.min(area.clientHeight / 4, Math.max(8, (area.clientHeight - el.offsetHeight) / 2));
    area.scrollTop += el.getBoundingClientRect().top - area.getBoundingClientRect().top - offset;
    historyView.top = area.scrollTop;
  }
  async function navigateToResult(hit, current) {
    const {threadId, messageId} = hit;
    if (state.threadId !== threadId) await call('chat.resume', {id:threadId});
    if (!current() || state.threadId !== threadId) return;
    if (!messageId) {
      close('library-dialog'); scrollLatest(); nextRequest(); return;
    }
    const page = await call('chat.locate', {threadId, messageId});
    if (!current() || state.threadId !== threadId) return;
    if (page.threadId !== threadId || !page.messageHistory || !page.messages?.some(m => m.id === messageId))
      throw new Error(t('이전 메시지 위치가 오래되었습니다. 대화를 다시 열어 주세요.'));
    const latest = reading?.afterId ? reading.latest : {messages:state.messages, messageHistory:state.messageHistory};
    finishReading(false);
    reading = {threadId, messageId, latest, afterId:page.messageHistory.afterId || ''};
    historyView = {...page.messageHistory, threadId, loaded:true, loading:false, top:0};
    state = {...state, messages:page.messages, messageHistory:page.messageHistory};
    following = false;
    const activity = hit.origin === 'activity';
    close(activity ? 'activity-dialog' : 'library-dialog');
    $('back-to-activity').hidden = !activity;
    $('back-to-results').hidden = activity;
    historyStatus();
    $('reading-location').hidden = false;
    $('load-newer').hidden = !reading.afterId;
    drawMessages(); revealMessage(messageId);
    nextRequest();
  }
  async function loadNewerMessages() {
    const view = reading;
    if (!view?.afterId || view.loading) return;
    view.loading = true; $('load-newer').disabled = true;
    try {
      const result = await call('chat.locate', {threadId:view.threadId, messageId:view.afterId, after:true});
      if (view !== reading || state.threadId !== result.threadId) return;
      if (!result.messages?.length || !result.messageHistory) throw new Error(t('이전 메시지 위치가 오래되었습니다. 대화를 다시 열어 주세요.'));
      const ids = new Set(state.messages.map(m => m.id));
      state.messages = [...state.messages, ...result.messages.filter(m => !ids.has(m.id))];
      view.afterId = result.messageHistory.afterId || '';
      historyView.total = result.messageHistory.total;
      state.messageHistory = {...state.messageHistory, total:historyView.total, afterId:view.afterId};
      $('load-newer').hidden = !view.afterId;
      drawMessages();
      $('messages').querySelector('.search-target')?.classList.remove('search-target');
      revealMessage(result.messages[0].id);
    } finally {
      view.loading = false; $('load-newer').disabled = false;
    }
  }
  function appendQuote(text, speaker) {
    const prompt = $('prompt'), source = String(text || '').trim();
    if (!source || prompt.disabled || prompt.readOnly) return false;
    const clipped = source.length > 2000;
    let excerpt = clipped ? source.slice(0, 2000).replace(/[\uD800-\uDBFF]$/, '') + '…' : source;
    // Keep every line quoted so mentions in cited material cannot dispatch extra participants.
    const label = String(speaker).replace(/[\r\n\u2028\u2029]/g, ' ');
    excerpt = '> ' + label + '\n> ' + excerpt.replace(/\r\n?|\n|\u2028|\u2029/g, '\n> ') + '\n\n';
    const value = (prompt.value ? prompt.value + '\n\n' : '') + excerpt;
    if (value.length > prompt.maxLength) { toast(t('초안이 너무 깁니다. 내용을 줄인 뒤 다시 인용해 주세요.')); return false; }
    prompt.value = value;
    hideAutocomplete(); saveDraft(); sizeComposer(); updateSend();
    frame(() => { if (prompt.value === value) { prompt.focus(); prompt.setSelectionRange(value.length, value.length); } });
    if (clipped) toast(t('긴 메시지의 앞부분 2,000자만 인용했습니다.'));
    return true;
  }
  function visibleMessageAnchor() {
    const area = $('chat-scroll'), top = area.getBoundingClientRect().top;
    const element = [...$('messages').children].find(el => el.getBoundingClientRect().bottom > top);
    return {id:element?.dataset.id, offset:element ? element.getBoundingClientRect().top - top : 0,
      scrollTop:area.scrollTop, height:area.scrollHeight};
  }
  async function loadEarlierMessages() {
    const view = historyView;
    if (view.loading || !view.hasMore || !view.beforeId || !state.threadId) return;
    const hadHistory = view.loaded;
    view.loading = true; view.loaded = true;
    historyStatus(t('이전 대화 불러오는 중…'));
    try {
      const result = await call('chat.history', {threadId:state.threadId, beforeId:view.beforeId, limit:40});
      if (view !== historyView || view.threadId !== state.threadId) return;
      if (result.threadId !== state.threadId || !Array.isArray(result.messages) || !result.messageHistory)
        throw new Error(t('이전 대화를 불러오지 못했습니다. 위로 올려 다시 시도해 주세요.'));
      // Capture at response time so scrolling while the request is pending is respected.
      const anchor = visibleMessageAnchor(), preservePosition = !following;
      const ids = new Set(state.messages.map(m => m.id)), older = [];
      for (const message of result.messages) if (message.id && !ids.has(message.id)) { ids.add(message.id); older.push(message); }
      state.messages = [...older,...state.messages];
      view.beforeId = result.messageHistory.beforeId || '';
      view.hasMore = result.messageHistory.hasMore === true;
      view.total = Math.max(Number(result.messageHistory.total) || 0, view.total);
      historyStatus(); drawMessages();
      if (preservePosition) {
        const area = $('chat-scroll'), element = [...$('messages').children].find(el => el.dataset.id === anchor.id);
        const adjustment = element ? element.getBoundingClientRect().top - area.getBoundingClientRect().top - anchor.offset : area.scrollHeight - anchor.height;
        const behavior = area.style.scrollBehavior; area.style.scrollBehavior = 'auto';
        area.scrollTop = anchor.scrollTop + adjustment; area.style.scrollBehavior = behavior;
        view.top = area.scrollTop;
      }
    } catch (_) {
      if (view !== historyView || view.threadId !== state.threadId) return;
      view.loaded = hadHistory;
      historyStatus(t('이전 대화를 불러오지 못했습니다. 위로 올려 다시 시도해 주세요.'));
    } finally { if (view === historyView) view.loading = false; }
  }
  function messageDate(value) {
    if (value === undefined || value === null || value === '') return null;
    const date = new Date(value);
    if (!Number.isFinite(date.getTime()) || date.getTime() <= 0) return null;
    const pad = value => String(value).padStart(2,'0');
    const time = node('time', `${pad(date.getMonth()+1)}.${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`, 'message-time');
    time.dateTime = date.toISOString(); time.title = date.toLocaleString(L.language());
    time.setAttribute('aria-label', time.title); return time;
  }
  function agentCharacter(id, explicit) {
    if (id === 'codex' || !id) return characterPack();
    const chosen = explicit ?? (state.agents || []).find(a => a.id === id)?.character;
    const folder = C.characterFolder(id) || 'gpt';
    const custom = chosen && chosen !== 'builtin' && characterState.packs.find(p => p.id === chosen && p.valid !== false);
    return custom ? {...custom, fallbackCharacter:folder} : {id:'builtin-'+id, character:folder, icons:{}};
  }
  function agentAvatar(id, name, explicit) {
    const pack = agentCharacter(id, explicit), folder = C.characterFolder(id) || 'gpt';
    if(id==='local'&&!(pack?.id&&!pack.character&&pack.id!=='builtin')){const letter=node('span',name.slice(0,1),'agent-avatar');letter.dataset.agent=id;letter.setAttribute('aria-hidden','true');return letter;}
    const avatar = node('span', null, 'agent-avatar agent-avatar-art');
    avatar.dataset.agent = id; avatar.dataset.character = folder; avatar.setAttribute('aria-hidden', 'true');
    const custom = pack?.id && pack.id !== 'builtin' && !pack.character;
    if (custom) avatar.classList.add('agent-avatar-custom');
    const image = node('img'); image.alt = ''; image.decoding = 'async';
    image.src = custom ? characterIconUrl('idle', pack) : C.characterAvatarUrl(folder);
    image.addEventListener('error', () => {
      if (image.dataset.fallback) { avatar.classList.remove('agent-avatar-art'); avatar.textContent = name.slice(0,1); return; }
      image.dataset.fallback = 'true'; avatar.classList.remove('agent-avatar-custom'); image.src = C.characterAvatarUrl(folder);
    });
    avatar.append(image); return avatar;
  }
  function agentSpeaker(m) {
    const member = m.agent || 'codex';
    const name = m.agentName || (member === 'codex' ? state.codexName || 'Codex' : member);
    const label = node('div', null, 'agent-speaker');
    const avatar = agentAvatar(member, name);
    if (agentUi?.mentionChoices('').some(p => p.id === member)) {
      const reply = button('', () => addParticipant(member), 'agent-reply');
      reply.setAttribute('aria-label', t('{name}에게 답장', {name}));
      reply.append(avatar, node('strong', name), node('span', '@' + member));
      label.append(reply);
    } else label.append(avatar, node('strong', name));
    const callers = Array.isArray(m.callers) ? [...new Set(m.callers)].map(id => ({user:t('사용자'),codex:'Codex',claude:'Claude',gemini:'Gemini',local:'Local'})[id]).filter(Boolean) : [];
    if (callers.length) label.append(node('span',t('호출: {name}',{name:callers.join(', ')}),'agent-call-source'));
    if (typeof m.workMs === 'number' && Number.isFinite(m.workMs) && m.workMs >= 0) {
      const sec=Math.floor(m.workMs/1000),time=Math.floor(sec/60)+':'+String(sec%60).padStart(2,'0');
      label.append(node('span',t(m.workClock==='elapsed'?'경과 시간 {time}':'작업 시간 {time}',{time}),'agent-work-time'));
    }
    return label;
  }
  function drawMessages() {
    const messages = state.messages || [];
    const saved = new Set(state.savedMessageIds || []);
    const elements = new Map(Array.from($('messages').children).map(n => [n.dataset.id, n]));
    const keep = new Set();
    let previous = null;
    const grouped = !!agentUi?.grouped() || messages.some(m => m.agent);
    const membership = agentUi?.mentionChoices('').map(person => person.id).join(',');
    C.groupImageMessages(messages).forEach(m => {
      keep.add(m.id); let el = elements.get(m.id);
      if (!el) { el = node('article', null, 'message ' + (m.role === 'user' ? 'user' : 'assistant')); el.dataset.id = m.id; }
      const position = previous ? previous.nextSibling : $('messages').firstChild;
      if (el !== position) $('messages').insertBefore(el, position);
      previous = el;
      el.classList.toggle('pro-consultation-message', m.kind === 'proConsultation');
      el.classList.toggle('agent-message', !!m.agent);
      el.classList.toggle('quota-handoff-message',m.kind==='quotaDelegation');
      const agentPack = agentCharacter(m.agent || 'codex');
      const streaming = m.status === 'streaming' || (!reading?.afterId && state.busy && m.id === messages[messages.length - 1]?.id);
      const signature = JSON.stringify([m.agent, m.agentName, m.callers, m.workMs, m.workClock, state.codexName, agentPack?.id, agentPack?.character, agentPack?.icons, grouped, m.text, m.kind, m.prompt, m.createdAt, m.status, m.source, m.backend, m.displayModel, m.error, m.images, m.attachments, m.imageStatus, m.imageError, L.language(), chatIconsEnabled, streaming, characterVisualKey(), fileWorkspaceScope(),state.widgetsEnabled]);
      if (el.dataset.signature !== signature || el.dataset.membership !== (membership || '')) {
        el.dataset.membership = membership || '';
        el.dataset.signature = signature;
        if(m.kind==='quotaDelegation'){
          el.replaceChildren(node('strong',t('자동 위임')),node('p',m.text||''));
        }else if (m.role === 'user') {
          const text = m.text || '';
          const body = node('div', text, 'user-message-text');
          const bubble = node('div', null, 'user-bubble');
          bubble.append(body);
          el.replaceChildren(bubble);
          const date = messageDate(m.createdAt); el.classList.toggle('has-date', !!date); if (date) bubble.append(date);
          if (m.attachments?.length) bubble.append(sentAttachments(m.attachments));
          if (m.source === 'ChatGPT Pro' || m.backend === 'chatgpt-web') bubble.prepend(node('span', m.displayModel || LEGACY_PRO_LABEL, 'message-source-badge'));
          if (['not_sent','uncertain','failed'].includes(m.status)) bubble.append(node('p', m.status === 'uncertain' ? t('전송 상태를 확인해야 합니다. 같은 메시지를 다시 보내기 전에 ChatGPT 웹 대화를 확인하세요.') : (m.error || t('보내지 못했습니다.')), 'message-transport-status'));
        }
        else {
          const previousIcons = [...el.querySelectorAll('.chat-character[data-message-icon-key]')];
          prose(el,m.text||'',m.id,streaming);
          renderMessageIconTags(el, agentPack, previousIcons, streaming);
          if (m.kind === 'proConsultation') {
            const status = {completed:t('검토 완료'),failed:t('검토 실패'),cancelled:t('검토 취소됨'),timeout:t('검토 시간 초과')}[m.status];
            el.prepend(node('span', t('Pro 검토 답변'), 'message-source-badge'));
            if (status) { const label = node('p', status, 'message-transport-status'); label.setAttribute('role', 'status'); el.append(label); }
            if (m.prompt?.trim()) { const detail = node('details', null, 'pro-consultation-prompt'); detail.append(node('summary', t('Pro에게 보낸 질문')), node('pre', m.prompt, 'console')); el.append(detail); }
          } else if (m.source === 'ChatGPT Pro' || m.backend === 'chatgpt-web') el.prepend(node('span', 'ChatGPT Pro', 'message-source-badge'));
          const standaloneCodex = agentUi && m.role === 'assistant' && m.kind !== 'proConsultation' && m.source !== 'ChatGPT Pro' && m.backend !== 'chatgpt-web';
          if (grouped || standaloneCodex) el.prepend(agentSpeaker(m));
          else if (Number.isFinite(m.workMs)) el.append(node('small',t(m.workClock==='elapsed'?'경과 시간 {time}':'작업 시간 {time}',{time:formatWorkClock(m.workMs)}),'agent-work-time'));
          if (m.agent && m.status === 'streaming' && !m.text) el.append(node('p', t('응답 중…'), 'agent-pending'));
          if (m.agent && ['error','interrupted'].includes(m.status)) el.append(node('p', m.status === 'interrupted' ? t('중단된 응답입니다.') + (m.error ? ' ' + m.error : '') : (m.error || t('답하지 못했습니다.')), 'message-transport-status'));
          if (m.images?.length) el.append(imageGallery(m.images, m.id));
          if (m.imageStatus === 'generating') el.append(node('p', t('이미지 생성 중…'), 'image-placeholder'));
          if (m.imageError) el.append(node('p', m.imageError, 'image-error'));
          if (m.text?.trim() && m.imageStatus !== 'generating') {
            const actions = node('div', null, 'message-actions');
            const copy = button(t('복사'), () => copyText(m.text, copy), 'msg-copy-btn');
            copy.setAttribute('aria-label', t('메시지 복사'));
            copy.prepend(icon('copy'));
            actions.append(copy);
            el.append(actions);
          }
        }
      }
      const canFork=m.kind!=='quotaDelegation'&&!!state.threadId&&!!m.id&&!streaming&&m.imageStatus!=='generating'&&!['streaming','sending','pending','uncertain'].includes(m.status);
      if (library && canFork && m.text?.trim()) {
        let actions = el.querySelector('.message-actions');
        if (!actions) { actions = node('div', null, 'message-actions'); el.append(actions); }
        library.messageActions(actions, m, state.threadId, saved.has(m.id));
      }
      let fork=el.querySelector('.message-fork');
      if(canFork&&!fork){
        const thread=state.threadId,scope=queueScope();
        fork=button('',()=>forkChat(thread,m.id,scope),'message-fork library-action');
        fork.title=t('여기서 분기'); fork.setAttribute('aria-label',fork.title); fork.append(icon('fork'));
        let actions=el.querySelector('.message-actions');if(!actions){actions=node('div',null,'message-actions');el.append(actions);}
        actions.append(fork);
      }else if(!canFork&&fork){fork.remove();fork=null;}
      if(fork)fork.disabled=projectWorkBusy();
    });
    for (const [id, el] of elements) if (!keep.has(id)) el.remove();
    if (following && !reading) scrollLatest();
    else $('jump-latest').hidden = !!reading || !messages.length;
  }
  function efforts() {
    const selected = state.models.find(m => (m.model || m.id) === $('model').value);
    const previous = $('effort').value, values = selected?.supportedReasoningEfforts || [];
    $('effort').replaceChildren(); $('effort').disabled = !values.length;
    for (const e of values) $('effort').add(new Option(({none:'None',minimal:'Minimal',low:'Light',medium:'Medium',high:'High',xhigh:'Extra High',max:'Max',ultra:'Ultra'})[e.reasoningEffort] || e.reasoningEffort, e.reasoningEffort));
    if (!values.length) $('effort').add(new Option(t('추론 설정 정보 없음'), ''));
    $('effort').value = values.some(e => e.reasoningEffort === previous) ? previous : (values.some(e => e.reasoningEffort === selected?.defaultReasoningEffort) ? selected.defaultReasoningEffort : values[0]?.reasoningEffort || '');
    optionsSummary();
  }
  function renderModelList() {
    const target = $('model-list'), focused = target.contains(document.activeElement) ? document.activeElement.value : null;
    target.replaceChildren();
    const choices = state.models.filter(m => (m.model || m.id) !== LEGACY_PRO_MODEL).map(m => ({id:m.model || m.id, label:m.displayName || m.model || m.id, description:m.description || m.model || m.id}));
    if ($('model').value && !choices.some(m => m.id === $('model').value)) target.append(node('p', $('model').value + ' · ' + t('목록 확인 필요'), 'muted'));
    if (!choices.length) target.append(node('p',t('모델 목록을 새로고침해 주세요.'),'muted'));
    for (const choice of choices) {
      const label = node('label', null, 'model-choice'); const input = node('input'); input.type = 'radio'; input.name = 'model-choice'; input.value = choice.id; input.checked = $('model').value === choice.id;
      input.addEventListener('change', () => { $('model').value = choice.id; $('model').dispatchEvent(new Event('change')); showModelPanel(false); });
      label.addEventListener('click', e => { if ($('model').value === choice.id) { e.preventDefault(); showModelPanel(false); } });
      label.title = choice.description;
      const check = icon('check'); check.setAttribute('aria-hidden', 'true');
      label.append(input, node('strong', choice.label), check); target.append(label);
    }
    if (focused) [...target.querySelectorAll('input')].find(input => input.value === focused)?.focus({preventScroll:true});
    sizeModelPicker();
  }
  function renderDevtools() {
    const info = state.devtools;
    const versions = $('devtools-versions'); versions.replaceChildren();
    if (!info || typeof info !== 'object') {
      $('devtools-status').textContent = t('개발 도구 정보를 제공하지 않는 앱 버전입니다. 실행 확인으로 현재 상태를 점검할 수 있습니다.');
      $('terminal-tools-note').textContent = t('현재 프로젝트 폴더에서 셸 명령을 실행합니다. 개발 도구 상태는 설정 > 도구에서 확인하세요.');
    } else {
      if (info.error) $('devtools-status').textContent = t('준비 오류: ') + info.error;
      else if (!info.bundled) $('devtools-status').textContent = t('번들 개발 도구가 없습니다.');
      else if (info.prepared) $('devtools-status').textContent = t('번들 준비 완료. 아래 실행 확인으로 현재 상태를 검증하세요.');
      else $('devtools-status').textContent = t('번들 개발 도구가 준비 중이거나 아직 확인되지 않았습니다.');
      for (const tool of Array.isArray(info.tools) ? info.tools : []) {
        const row = node('span', (tool?.name || t('도구')) + (tool?.version ? ' ' + tool.version : t(' 버전 확인 전')), 'devtools-version');
        versions.append(row);
      }
      const names = (Array.isArray(info.tools) ? info.tools.map(tool => tool?.name).filter(Boolean) : []).join(' · ');
      $('terminal-tools-note').textContent = info.bundled
        ? t('현재 프로젝트 폴더에서 {tools} 명령을 실행합니다.', {tools:names || 'Python · Node.js · Git · npm · pip'})
        : t('현재 프로젝트 폴더에서 셸 명령을 실행합니다. 번들 개발 도구는 사용할 수 없습니다.');
    }
    if (devtoolsCheckSummary) $('devtools-status').textContent = devtoolsCheckSummary;
    const output = $('devtools-output');
    output.hidden = !devtoolsCheckResult;
    output.textContent = devtoolsCheckResult || '';
    $('devtools-check').disabled = devtoolsChecking;
    $('devtools-check').textContent = devtoolsChecking ? t('실행 확인 중…') : t('도구 실행 확인');
  }
  function linuxStatus(value) {
    return value && typeof value === 'object' ? value : null;
  }
  function linuxBytes(value) { return Number.isFinite(Number(value)) && Number(value) >= 0 ? C.size(Number(value)) : ''; }
  function linuxPhase(info) {
    const phases = {not_installed:t('설치되지 않음'), downloading:t('다운로드 중…'), verifying:t('검증 중…'), extracting:t('압축 해제 중…'), checking:t('확인 중…'), ready:t('준비됨'), error:t('설치 실패'), cancelled:t('설치 취소됨')};
    return phases[info?.state] || '';
  }
  function ensureLinuxUi() {
    if ($('linux-environment-card')) return;
    const tools = document.querySelector('[data-settings-panel="tools"]'); if (!tools) return;
    const card = node('section', null, 'devtools-card linux-environment-card'); card.id = 'linux-environment-card';
    const heading = node('div', null, 'card-heading'); const copy = node('span'), title = node('strong', t('Linux 환경')), description = node('small', t('필요할 때만 내려받아 Codex와 터미널 명령에 사용합니다. 프로젝트 파일은 그대로 유지됩니다.')); title.id = 'linux-environment-title'; description.id = 'linux-environment-description'; copy.append(title, description); heading.append(copy);
    const details = node('p', '', 'muted'); details.id = 'linux-environment-details';
    const status = node('p', '', 'muted'); status.id = 'linux-environment-status'; status.setAttribute('role', 'status'); status.setAttribute('aria-live', 'polite');
    const progress = node('progress'); progress.id = 'linux-environment-progress'; progress.hidden = true; progress.setAttribute('aria-label', t('Linux 환경 설치 진행률'));
    const actions = node('div', null, 'linux-environment-actions');
    const install = node('button', t('설치'), 'primary-button'); install.id = 'linux-install'; install.type = 'button';
    const cancel = node('button', t('취소'), 'secondary-button'); cancel.id = 'linux-cancel'; cancel.type = 'button'; cancel.hidden = true;
    const remove = node('button', t('Linux 환경 삭제'), 'secondary-button subtle-danger'); remove.id = 'linux-remove'; remove.type = 'button'; remove.hidden = true;
    actions.append(install, cancel, remove);
    const enabled = node('input'); enabled.id = 'linux-enabled'; enabled.type = 'checkbox'; enabled.setAttribute('role', 'switch');
    const toggle = node('label', null, 'toggle-switch linux-environment-toggle'); toggle.append(enabled, node('span', null, 'toggle-track'));
    const enableRow = node('div', null, 'settings-row linux-enable-row'); const enableCopy = node('span'), enableTitle = node('strong', t('Linux 환경 사용')), enableDescription = node('small', t('Codex와 기본 터미널에서 Linux 명령을 실행합니다.')); enableTitle.id = 'linux-enable-title'; enableDescription.id = 'linux-enable-description'; enableCopy.append(enableTitle, enableDescription); enableRow.append(enableCopy, toggle);
    const voice = node('input'); voice.id = 'linux-voice-enabled'; voice.type = 'checkbox';
    voice.setAttribute('role', 'switch'); voice.setAttribute('aria-labelledby', 'linux-voice-title');
    const voiceToggle = node('label', null, 'toggle-switch linux-environment-toggle');
    voiceToggle.append(voice, node('span', null, 'toggle-track'));
    const voiceRow = node('div', null, 'settings-row'); voiceRow.id = 'linux-voice-row'; voiceRow.hidden = true;
    const voiceCopy = node('span'), voiceTitle = node('strong', t('Live에 Linux Codex 사용'));
    voiceTitle.id = 'linux-voice-title'; voiceCopy.append(voiceTitle);
    voiceRow.append(voiceCopy, voiceToggle);
    card.append(heading, details, status, progress, actions, enableRow, voiceRow); tools.append(card);
    voice.addEventListener('change', async () => {
      if (linuxRequestPending) return;
      const wanted = voice.checked;
      linuxRequestPending = true;
      try {
        linuxStatusError = ''; renderLinux();
        const result = await call('linux.voice', {enabled: wanted});
        if (linuxStatus(result)) state.linux = result;
      } catch (error) {
        linuxStatusError = error.message || t('Linux 음성 설정을 변경하지 못했습니다.');
      } finally {
        linuxRequestPending = false; renderLinux();
      }
    });
    install.addEventListener('click', async () => { if (linuxRequestPending) return; linuxRequestPending = true; try { linuxStatusError = ''; renderLinux(); const result = await call('linux.install'); if (linuxStatus(result)) state.linux = result; } catch (error) { linuxStatusError = error.message || t('Linux 환경을 설치하지 못했습니다. 다시 시도해 주세요.'); } finally { linuxRequestPending = false; renderLinux(); } });
    cancel.addEventListener('click', async () => { try { await call('linux.cancel'); } catch (error) { linuxStatusError = error.message; renderLinux(); } });
    enabled.addEventListener('change', async () => { if (linuxRequestPending) return; const wanted = enabled.checked; linuxRequestPending = true; try { linuxStatusError = ''; renderLinux(); enabled.checked = wanted; const result = await call('linux.enable', {enabled:wanted}); if (linuxStatus(result)) state.linux = result; } catch (error) { linuxStatusError = error.message || t('Linux 환경을 전환하지 못했습니다.'); } finally { linuxRequestPending = false; renderLinux(); } });
    remove.addEventListener('click', async () => { if (linuxRequestPending || !confirm(t('Linux 환경과 설치된 패키지를 삭제할까요? 프로젝트 파일은 유지됩니다.'))) return; linuxRequestPending = true; try { linuxStatusError = ''; renderLinux(); const result = await call('linux.remove'); if (linuxStatus(result)) state.linux = result; } catch (error) { linuxStatusError = error.message; } finally { linuxRequestPending = false; renderLinux(); } });
  }
  function renderLinux() {
    ensureLinuxUi(); const card = $('linux-environment-card'); if (!card) return;
    const info = linuxStatus(state.linux), supported = !!info && info.supported !== false;
    card.hidden = false;
    const voice = $('linux-voice-enabled');
    const canUseLinuxVoice = supported && info.installed;
    $('linux-voice-title').textContent = t('Live에 Linux Codex 사용');
    voice.checked = !!info?.voiceEnabled;
    $('linux-voice-row').hidden = !info || !Object.hasOwn(info, 'voiceEnabled') || (!voice.checked && !canUseLinuxVoice);
    voice.disabled = !!info?.busy || linuxRequestPending || (!voice.checked && !(canUseLinuxVoice && info.enabled));
    const details = $('linux-environment-details'), status = $('linux-environment-status'), progress = $('linux-environment-progress'), install = $('linux-install'), cancel = $('linux-cancel'), remove = $('linux-remove'), enabled = $('linux-enabled'), enableRow = card.querySelector('.linux-enable-row');
    $('linux-environment-title').textContent = t('Linux 환경'); $('linux-environment-description').textContent = t('필요할 때만 내려받아 Codex와 터미널 명령에 사용합니다. 프로젝트 파일은 그대로 유지됩니다.'); $('linux-enable-title').textContent = t('Linux 환경 사용'); $('linux-enable-description').textContent = t('Codex와 기본 터미널에서 Linux 명령을 실행합니다.'); cancel.textContent = t('취소'); remove.textContent = t('Linux 환경 삭제');
    if (!supported) {
      const error = linuxStatusError || info?.error || '';
      details.textContent = t('이 앱 버전에서는 Linux 환경을 사용할 수 없습니다.'); status.textContent = error; status.classList.toggle('error', !!error); progress.hidden = true; install.hidden = true; cancel.hidden = true; remove.hidden = true; enableRow.hidden = true; return;
    }
    const total = Number(info.totalBytes ?? info.downloadBytes), downloaded = Number(info.downloadedBytes);
    const parts = [info.label || t('Linux 환경')];
    if (Number.isFinite(total) && total > 0) parts.push(t('다운로드 {size}', {size:linuxBytes(total)}));
    if (Number.isFinite(Number(info.requiredFreeBytes))) parts.push(t('필요 공간 {size}', {size:linuxBytes(info.requiredFreeBytes)}));
    if (Number.isFinite(Number(info.availableBytes))) parts.push(t('사용 가능 {size}', {size:linuxBytes(info.availableBytes)}));
    details.textContent = parts.join(' · ');
    const busy = !!info.busy, ready = !!info.installed && info.state === 'ready';
    const progressState = ['downloading','verifying','extracting','checking'].includes(info.state);
    progress.hidden = !progressState;
    if (progressState) { if (info.state === 'downloading' && Number.isFinite(total) && total > 0) { progress.max = total; progress.value = Math.min(Math.max(downloaded || 0, 0), total); } else progress.removeAttribute('value'); }
    status.textContent = linuxStatusError || info.error || linuxPhase(info);
    status.classList.toggle('error', !!(linuxStatusError || info.error || info.state === 'error'));
    install.hidden = !!info.installed || busy;
    install.textContent = info.state === 'error' || info.state === 'cancelled' ? t('다시 시도') : t('설치');
    install.disabled = busy || linuxRequestPending;
    cancel.hidden = !busy; cancel.disabled = !busy;
    remove.hidden = !info.installed && !info.hasFiles; remove.disabled = busy || linuxRequestPending;
    enableRow.hidden = !ready; enabled.checked = !!info.enabled; enabled.disabled = !ready || busy || linuxRequestPending;
    $('terminal-tools-note').textContent = info.enabled && ready
      ? t('{label}에서 현재 프로젝트 폴더로 Linux 명령을 실행합니다.', {label:info.label || t('Linux 환경')})
      : terminalDefaultNote();
  }
  function terminalDefaultNote() {
    const info = state.devtools;
    if (!info || typeof info !== 'object') return t('현재 프로젝트 폴더에서 셸 명령을 실행합니다. 개발 도구 상태는 설정 > 도구에서 확인하세요.');
    const names = (Array.isArray(info.tools) ? info.tools.map(tool => tool?.name).filter(Boolean) : []).join(' · ');
    return info.bundled ? t('현재 프로젝트 폴더에서 {tools} 명령을 실행합니다.', {tools:names || 'Python · Node.js · Git · npm · pip'}) : t('현재 프로젝트 폴더에서 셸 명령을 실행합니다. 번들 개발 도구는 사용할 수 없습니다.');
  }
  async function refreshLinuxStatus() {
    if (!linuxStatus(state.linux) || state.linux.supported === false) return;
    try { const result = await call('linux.status'); if (linuxStatus(result)) { state.linux = result; linuxStatusError = ''; renderLinux(); } }
    catch (_) { /* Older native apps can omit this optional API. */ }
  }
  async function checkDevtools() {
    devtoolsChecking = true; renderDevtools();
    try {
      const result = await call('devtools.check');
      const checks = Array.isArray(result?.checks) ? result.checks : [];
      devtoolsCheckResult = checks.length
        ? checks.map(check => `${check?.ok ? '✓' : '✕'} ${check?.name || t('도구')}\n${check?.output || ''}`).join('\n\n')
        : (result?.ok ? t('도구 실행 확인이 완료되었습니다.') : t('실행 결과를 받지 못했습니다. 다시 시도해 주세요.'));
      devtoolsCheckSummary = result?.ok ? t('도구 실행 확인을 완료했습니다.') : t('일부 도구를 실행하지 못했습니다. 출력에서 원인을 확인한 뒤 다시 시도해 주세요.');
    } catch (error) {
      devtoolsCheckResult = t('실행 확인 실패\n') + (error?.message || t('알 수 없는 오류'));
      devtoolsCheckSummary = t('실행 확인에 실패했습니다. 다시 시도할 수 있습니다.');
    } finally {
      devtoolsChecking = false; renderDevtools();
    }
  }
  async function selectProject(key) {
    await call('projects.select', {key:key || ''}); sidebar(false);
  }
  async function newChat(workspaceKey) {
    await call('chat.new', {workspaceKey:workspaceKey || ''}); sidebar(false);
  }
  async function removeProject(project) {
    const question = project.bindings?.length > 1 ? t('기본 로컬 연결을 해제할까요? 다른 연결과 파일은 그대로 유지됩니다.') : t('프로젝트를 제거할까요? 대화는 일반 대화로 이동해요.\n파일은 그대로 유지됩니다.');
    if (projectRemovalBusy(project) || !confirm(question)) return;
    if (projectRemovalBusy(project)) return;
    await call('projects.remove', {key:project.key});
    toast(t(project.bindings?.length > 1 ? '로컬 연결을 해제했습니다.' : '프로젝트를 제거했습니다. 대화는 일반 대화에 있습니다.'));
  }
  async function renameProject(project) {
    const name = await input(t('프로젝트 이름 변경'), t('새 프로젝트 표시 이름을 입력하세요.'), project.name || '');
    if (!name || !name.trim() || (name.trim() === project.name && !project.nameConflicts?.length)) return;
    const result = await call('projects.rename', {key:project.key, name:name.trim()});
    const projects = (state.projects || []).map(value => value.key === project.key ? {...value, name:result.name || name.trim(), nameConflicts:[]} : value);
    const workspace = projectKeys(project).includes(state.workspace?.key) ? {...state.workspace, name:result.name || name.trim()} : state.workspace;
    render({...state, projects, workspace});
    toast(t('프로젝트 이름을 변경했습니다.'));
  }
  function projectKeys(project) { return project.workspaceKeys || [project.key]; }
  function sessionWorkBusy(session) {
    return !!session.busy || (session.id === state.threadId && (!!state.busy || !!state.proBusy));
  }
  function projectRemovalBusy(project) {
    return (state.sessions || []).some(session => session.workspaceKey === project.key && sessionWorkBusy(session))
      || (state.workspace?.key === project.key && (!!state.busy || !!state.proBusy));
  }
  let projectLinkReturnKey = '', projectLinkPending = false;
  function projectChoices(title, description, choices, returnKey = '') {
    projectLinkReturnKey = returnKey;
    $('project-link-title').textContent = title;
    $('project-link-description').textContent = description;
    $('project-link-choices').replaceChildren(...choices.map(choice => {
      const item = button('', async () => {
        if (projectLinkPending || projectWorkBusy()) return;
        projectLinkPending = true;
        $('project-link-choices').querySelectorAll('button').forEach(b => { b.disabled = true; });
        try { await choice.run(); }
        finally { projectLinkPending = false; $('project-link-choices').querySelectorAll('button').forEach(b => { b.disabled = projectWorkBusy(); }); }
      }, 'secondary-button project-choice');
      item.append(node('span', choice.label));
      if (choice.detail) item.append(node('small', choice.detail, 'muted'));
      item.disabled = projectWorkBusy();
      return item;
    }));
    show('project-link-dialog');
  }
  function addProject() {
    if (projectLinkPending || projectWorkBusy()) return;
    projectChoices(t('프로젝트 추가'), '', [
      {label:t('로컬 폴더 연결'), run:async () => { close('project-link-dialog'); await pickFolder(); }},
      {label:t('내장 저장소 루트 연결'), run:connectStorageRoot},
      {label:t('프로젝트 가져오기'), run:importProjects},
      {label:t('폴더 없이 프로젝트 만들기'), run:async () => {
        close('project-link-dialog');
        const name = await input(t('프로젝트 만들기'), t('프로젝트 이름을 입력하세요.'));
        if (name?.trim() && !projectWorkBusy()) await call('projects.create', {name:name.trim()});
      }}
    ]);
  }
  async function connectStorageRoot() {
    if (projectWorkBusy()) return;
    if (!state.allFilesAccess) {
      if (confirm(t('기기 파일 접근을 허용한 뒤 여기에서 다시 연결해 주세요. 설정을 열까요?'))) await call('ui.storageAccess');
      return;
    }
    if (!confirm(t('내장 저장소 전체를 작업 폴더로 연결할까요? 에이전트가 접근 가능한 개인 파일도 읽거나 변경할 수 있습니다.'))) return;
    await call('projects.storageRoot');
    close('project-link-dialog');
    folder = ''; $('file-query').value = '';
    if (!$('file-panel').hidden) await listFiles();
  }
  function reconnectChoice(project) {
    if (project.storageRoot) return {label:t('기기 파일 접근 허용'), run:() => call('ui.storageAccess')};
    return {label:t(project.hasLocalFolder === false ? '로컬 폴더 연결' : '폴더 다시 연결'), run:() => pickFolder(project.key)};
  }
  async function importProjects() {
    if (projectWorkBusy()) return;
    const picked = await call('ui.projects.importFile');
    if (picked.cancelled) return;
    if (projectWorkBusy()) return;
    const preview = await call('projects.import.preview', {content:picked.content});
    const summary = preview.result.summary;
    const names = summary.projects.map(p => p.name + (p.nameConflicts?.length ? '\n' + t('이름 충돌') + ': ' + p.nameConflicts.join(' / ') : '')).join('\n');
    projectChoices(t('프로젝트 가져오기'), t('새 변경 {count}개 · 병합 이력 {links}개', {count:preview.result.addedEvents, links:summary.linkCount}) + '\n\n' + names, [
      {label:t('가져오기'), detail:t('프로젝트 ID가 같으면 기존 항목을 갱신합니다. 포함된 병합 이력도 적용됩니다.'), run:async () => {
        if (projectWorkBusy()) return;
        const result = await call('projects.import.apply', {content:picked.content, token:preview.token});
        render({...state, ...result}); close('project-link-dialog'); toast(t('프로젝트 정보를 가져왔습니다.'));
      }}
    ]);
  }
  async function exportProject(project) {
    const bundle = await call('projects.export', {key:project.key});
    if (!confirm(t('“{name}”의 프로젝트 ID, 이름, 병합 이력을 내보낼까요?\n\n대화, 파일, 로컬 경로, 인증정보는 포함되지 않습니다.', {name:project.name}))) return;
    await call('ui.projects.exportFile', {content:JSON.stringify(bundle)});
  }
  function resolveProjectName(project) {
    if (projectLinkPending || projectWorkBusy()) return;
    projectChoices(t('이름 충돌 해결'), t('다른 기기에서 동시에 변경된 이름입니다. 사용할 이름을 선택하세요.'), project.nameConflicts.map(name => ({label:name, run:async () => {
      if (projectWorkBusy()) return;
      await call('projects.rename', {key:project.key, name}); close('project-link-dialog');
    }})), project.key);
  }
  function mergeProject(project) {
    if (projectLinkPending || projectWorkBusy()) return;
    const candidates = (state.projects || []).filter(p => p.projectId && p.projectId !== project.projectId);
    projectChoices(t('프로젝트 병합'), t('같은 프로젝트로 묶을 항목을 선택하세요. 폴더와 파일은 그대로 유지됩니다.'), candidates.map(target => ({
      label:target.name,
      detail:(target.bindings || []).map(b => b.uri || t('로컬 폴더 없음')).join('\n'),
      run:async () => {
        if (projectWorkBusy()) return;
        if (!confirm(t('“{source}”와 “{target}”을 같은 프로젝트로 묶을까요?\n\n대상 프로젝트의 이름과 기본 폴더를 사용합니다. 기존 대화는 각자의 폴더에 연결된 채 유지됩니다.', {source:project.name, target:target.name}))) return;
        const result = await call('projects.merge', {sourceKey:project.key, targetKey:target.key});
        if (result.projects) render({...state, projects:result.projects});
        projectLinkReturnKey = target.key;
        close('project-link-dialog');
        toast(t('프로젝트를 병합했습니다.'));
      }
    })), project.key);
  }
  function chooseProjectBinding(project) {
    if (projectLinkPending || projectWorkBusy()) return;
    projectChoices(t('기본 로컬 폴더'), t('새 대화에서 사용할 폴더를 선택하세요. 기존 대화의 폴더는 바뀌지 않습니다.'), (project.bindings || []).map(binding => ({
      label:binding.name,
      detail:(binding.uri || t('로컬 폴더 없음')) + (binding.key === project.key ? '\n' + t('기본 폴더') : ''),
      run:async () => {
        if (projectWorkBusy()) return;
        const result = await call('projects.prefer', {key:binding.key});
        if (result.projects) render({...state, projects:result.projects});
        projectLinkReturnKey = binding.key;
        close('project-link-dialog');
      }
    })), project.key);
  }
  function createWorktree(source) {
    if(projectWorkBusy()||state.permissions==='read-only')return;
    const scope=queueScope();
    const others=(state.projects||[]).filter(p=>p.key!==source.key&&p.available!==false&&p.hasLocalFolder!==false);
    if(!others.length){toast(t('먼저 별도의 빈 폴더를 프로젝트로 연결해 주세요.'));return;}
    projectChoices(t('Worktree 만들기'),t('원본의 현재 커밋에서 새 브랜치를 만듭니다. 별도의 빈 로컬 프로젝트 폴더를 선택하세요. 커밋되지 않은 변경은 복사하지 않습니다.'),others.map(destination=>({label:destination.name||destination.key,
      run:async()=>{
        if(projectWorkBusy()||state.permissions==='read-only'||scope.expectedThreadId!==(state.threadId||'')||scope.workspaceKey!==(state.workspace?.key||''))return;
        if(!confirm(t('이 빈 폴더에 Worktree를 만들까요?')+'\n'+destination.name))return;
        close('project-link-dialog');
        const result=await call('projects.worktree.create',{...scope,sourceKey:source.key,destinationKey:destination.key});
        sidebar(false);toast(t('Worktree 생성: {branch}',{branch:result.branch}));
      }
    })),source.key);
  }
  function projectAction(project, trigger) {
    projectMenuFocus = trigger;
    $('project-actions-title').textContent = project.name || t('프로젝트');
    const action = (label, fn, cls, blocked = projectWorkBusy) => { const item = button(label, async () => { if (blocked()) return; projectMenuActionClosing = true; close('project-actions-dialog'); await fn(); }, cls); item.projectBlocked = blocked; item.disabled = blocked(); return item; };
    const actions = [
      action(t('이름 변경'), () => renameProject(project), undefined, () => false)
    ];
    if (project.projectId) actions.push(action(t('프로젝트 내보내기'), () => exportProject(project), undefined, () => false));
    if (project.nameConflicts?.length) actions.push(action(t('이름 충돌 해결'), () => resolveProjectName(project)));
    if (project.available !== false) {
      actions.unshift(action(t('새 대화'), () => newChat(project.key), undefined, () => false));
      if(project.hasLocalFolder!==false)actions.push(action(t('Worktree 만들기'),()=>createWorktree(project),undefined,()=>projectWorkBusy()||state.permissions==='read-only'));
    }
    if (project.available === false) {
      const choice = reconnectChoice(project);
      actions.push(action(choice.label, choice.run));
    }
    else if (project.hasLocalFolder !== false) actions.push(action(t('폴더 변경'), async () => {
      if (confirm(t('기존 대화의 작업 폴더도 변경됩니다. 폴더를 바꿀까요?'))) await pickFolder(project.key);
    }));
    if (project.projectId && (state.projects || []).some(p => p.projectId && p.projectId !== project.projectId)) actions.push(action(t('프로젝트 병합'), () => mergeProject(project)));
    if (project.bindings?.length > 1) actions.push(action(t('기본 로컬 폴더'), () => chooseProjectBinding(project)));
    actions.push(action(t(project.bindings?.length > 1 ? '기본 로컬 연결 해제' : '프로젝트 목록에서 제거'), () => removeProject(project), 'secondary-button danger', () => projectRemovalBusy(project)));
    $('project-actions').replaceChildren(...actions);
    show('project-actions-dialog');
  }
  async function forkChat(id,untilMessageId='',scope=queueScope()) {
    if(projectWorkBusy()||state.sessionStorage?.recoveryRequired)return;
    if(scope.expectedThreadId!==(state.threadId||'')||scope.workspaceKey!==(state.workspace?.key||''))return;
    await call('chat.fork',{...scope,id,untilMessageId});sidebar(false);toast(t('새 대화로 분기했습니다.'));
  }
  function sessionAction(session) {
    $('session-actions-title').textContent = session.title || t('대화 관리');
    const action = (label, fn, cls) => button(label, async () => { close('session-actions-dialog'); await fn(); }, cls);
    $('session-actions').replaceChildren(
      action(t('이름 변경'), async () => {
        const title = await input(t('대화 이름 변경'), t('새 제목을 입력하세요.'), session.title || '');
        if (title && title.trim()) {
          await call('chat.rename', {id: session.id, title: title.trim()});
          toast(t('대화 이름을 변경했습니다.'));
        }
      }),
      action(t('대화 분기'),async()=>{if(!session.busy)await forkChat(session.id);}),
      ...(library?.sessionActions(session, action) || []),
      action(t('삭제'), async () => {
        if (confirm('"' + (session.title || t('대화')) + t('" 대화를 삭제할까요?') + '\n\n' + t('연결되면 Codex 원본도 삭제됩니다. 나중에 다시 보려면 취소하고 대화 보관을 선택하세요.'))) {
          const result = await call('chat.delete', {id: session.id});
          toast(result.deletionPending ? t('삭제 요청을 저장했습니다. Codex에 연결되면 원본 기록도 삭제합니다.') : t('대화를 삭제했습니다.'));
        }
      }, 'secondary-button danger')
    );
    const actions = $('session-actions').children;
    actions[1].disabled = projectWorkBusy() || !!state.sessionStorage?.recoveryRequired;
    actions[actions.length - 1].disabled = !!session.busy || !!session.approvalPending || state.live?.threadId === session.id;
    show('session-actions-dialog');
  }
  let sidebarSignature = '', firstSessionList = true;
  const seenReplies = new Map();
  function unread(session) {
    return !!session.lastReplyId && session.id !== state.threadId && !session.busy && seenReplies.get(session.id) !== session.lastReplyId;
  }
  function updateSeenReplies(sessions) {
    for (const s of sessions) {
      const key = 'last-seen-reply:' + s.id;
      if (!seenReplies.has(s.id)) {
        let previous = null;
        try { previous = localStorage.getItem(key); } catch {}
        seenReplies.set(s.id, previous ?? '');
        if (previous === null && firstSessionList && !s.busy) {
          seenReplies.set(s.id, s.lastReplyId || '');
          try { localStorage.setItem(key, s.lastReplyId || ''); } catch {}
        }
      }
      if (s.id === state.threadId && !reading && !s.busy && s.lastReplyId && seenReplies.get(s.id) !== s.lastReplyId) {
        seenReplies.set(s.id, s.lastReplyId);
        try { localStorage.setItem(key, s.lastReplyId); } catch {}
      }
    }
    firstSessionList = false;
    const ids = new Set(sessions.map(s => s.id));
    for (const id of seenReplies.keys()) if (!ids.has(id)) {
      seenReplies.delete(id);
      try { localStorage.removeItem('last-seen-reply:' + id); } catch {}
    }
  }
  function listSessions() {
    return (state.sessions || []).filter(s => !s.archived).sort((a, b) => Number(!!b.pinned) - Number(!!a.pinned));
  }
  function projectActivity(sessions) {
    const approval = sessions.some(s => s.approvalPending), busy = sessions.some(s => s.busy);
    if (!approval && !busy && !sessions.some(unread)) return null;
    const indicator = node('span', approval ? '!' : '', 'project-activity ' + (approval ? 'needs-approval' : busy ? 'working' : 'unread'));
    indicator.title = approval ? t('승인 대기 중') : busy ? t('작업 중') : t('새 답변');
    indicator.setAttribute('role', 'img'); indicator.setAttribute('aria-label', indicator.title);
    return indicator;
  }
  function sessionRow(session) {
    const active = session.id === state.threadId;
    const row = node('div', null, 'session-row' + (active ? ' active' : ''));
    const b = button('', async () => { await call('chat.resume', {id:session.id}); if (active && reading) scrollLatest(); sidebar(false); nextRequest(); }, 'session' + (active ? ' active' : ''));
    if (session.pinned) {
      const pin = icon('pin'); pin.classList.add('session-pin'); pin.setAttribute('aria-label', t('고정됨')); b.append(pin);
    }
    b.append(node('span', session.title || t('제목 없는 대화'), 'session-title'));
    if (session.approvalPending) b.append(node('span', '!', 'session-approval-indicator'));
    else if (session.busy) b.append(node('span', '', 'session-progress-indicator'));
    else if (unread(session)) {
      const dot = node('span', null, 'session-unread');
      dot.title = t('새 답변'); dot.setAttribute('role', 'img'); dot.setAttribute('aria-label', dot.title); b.append(dot);
    }
    b.title = session.workspace || t('일반 대화');
    const menu = button('', () => sessionAction(session), 'icon-button session-more');
    menu.setAttribute('aria-label', (session.title || t('대화')) + t(' 관리'));
    menu.append(icon('more'));
    row.append(b, menu);
    return row;
  }
  function renderProjects() {
    const target = $('projects'); target.replaceChildren();
    const projects = state.projects || [];
    const visible = listSessions();
    const workBusy = projectWorkBusy();
    $('add-project').disabled = workBusy;
    for (const project of projects) {
      const expandedKey = 'project-expanded:' + (project.projectId || project.key), expanded = localStorage.getItem(expandedKey) !== 'false';
      const section = node('section', null, 'project-tree' + (project.selected ? ' selected' : ''));
      const row = node('div', null, 'project-row');
      const toggle = button('', () => { const expandedNow = section.classList.toggle('collapsed') === false; localStorage.setItem(expandedKey, String(expandedNow)); toggle.setAttribute('aria-expanded', String(expandedNow)); }, 'tree-toggle'); toggle.setAttribute('aria-label', project.name + t(' 대화 펼치기')); toggle.setAttribute('aria-expanded', String(expanded)); toggle.append(icon('down'));
      const select = button('', () => selectProject(project.key), 'project-button'); select.append(icon('folder'), node('span', project.name || t('이름 없는 프로젝트'))); select.setAttribute('aria-current', String(!!project.selected));
       const menu = button('', () => projectAction(project, menu), 'icon-button project-more'); menu.setAttribute('aria-label', project.name + t(' 메뉴')); menu.dataset.projectMenuKey = project.key; menu.append(icon('more'));
       const projectNew = button('', () => newChat(project.key), 'icon-button project-new'); projectNew.disabled = project.available === false; projectNew.setAttribute('aria-label', project.name + t(' 새 대화')); projectNew.append(icon('plus'));
       row.append(toggle, select, projectNew, menu); section.append(row);
      const children = node('div', null, 'project-sessions');
      if (project.nameConflicts?.length) { const resolve = button(t('이름 충돌 해결'), () => resolveProjectName(project), 'new-thread'); resolve.disabled = workBusy; children.append(resolve); }
      if (project.available === false) {
        const choice = reconnectChoice(project);
        const bind = button(choice.label, choice.run, 'new-thread'); bind.disabled = workBusy; children.append(bind);
      }
      if (project.bindings?.length > 1) { const choose = button(t('기본 로컬 폴더'), () => chooseProjectBinding(project), 'new-thread'); choose.disabled = workBusy; children.append(choose); }
      const projectSessions = visible.filter(s => projectKeys(project).includes(s.workspaceKey));
      const activity = projectActivity(projectSessions);
      if (activity) select.append(activity);
      for (const session of projectSessions) children.append(sessionRow(session));
      section.append(children); if (!expanded) section.classList.add('collapsed'); target.append(section);
    }
    if (!projects.length && !generalFolderAvailable()) target.append(button(t('작업 폴더 선택'), pickFolder, 'project-button'));
  }
  function renderPhone() {
    const phone = state.phone || {};
    $('phone-status').textContent = phone.status || t('접근성 설정에서 Mobile Codex 휴대폰 제어를 켜 주세요.');
    $('phone-enable').disabled = !phone.connected || !!phone.enabled; $('floating-chat').disabled = !phone.connected;
    $('phone-enable').hidden = !!phone.enabled;
    $('phone-disable').hidden = !phone.enabled;
    $('phone-stop-banner').hidden = !phone.enabled;
    $('phone-thread-note').hidden = state.phoneToolsAvailable !== false;
    $('phone-screenshot-note').textContent = phone.screenshotsSupported === false ? t('Android 10에서는 화면 요소를 읽어 조작합니다. 스크린샷은 Android 11 이상에서 지원합니다.') : t('화면 위의 중지 버튼으로 즉시 끌 수 있습니다. 앱 프로세스가 다시 시작되면 제어는 꺼집니다.');
  }
  async function enablePhone() {
    const result = await call('ui.phoneEnable');
    if (!result.cancelled) { state.phone = result; renderPhone(); }
  }
  async function stopPhone() {
    await call('phone.stop');
    state.phone = {...state.phone, enabled:false, status:t('휴대폰 제어 꺼짐')}; renderPhone();
  }
  // Debug-build ADB task intake. Release builds report supported:false and never show the card.
  function renderDelegation() {
    const delegation = state.delegation || {};
    $('delegation-card').hidden = !delegation.supported;
    if (!delegation.supported) return;
    $('delegation-status').textContent = delegation.enabled ? (delegation.busy ? t('작업 수신 켜짐 · 작업 실행 중') : t('작업 수신 켜짐 · 대기 중')) : t('꺼짐');
    $('delegation-enable').hidden = !!delegation.enabled;
    $('delegation-disable').hidden = !delegation.enabled;
  }
  async function enableDelegation() {
    const result = await call('ui.delegationEnable');
    if (!result.cancelled) { state.delegation = result; renderDelegation(); }
  }
  async function disableDelegation() {
    state.delegation = await call('delegation.disable'); renderDelegation();
  }
  function accountNeedsLogin() { return state.authState ? state.authState === 'signed_out' : !!state.ready && !C.isLoggedIn(state.account); }
  function render(next) {
    const previousAccountScope = accountScope(state.account), nextAccountScope = accountScope(next.account);
    if (previousAccountScope !== nextAccountScope) { usageGeneration++; resetCredits = null; resetCreditBusy = false; resetCreditIdempotencyKey = ''; resetCreditSelectedId = ''; resetCreditScope = nextAccountScope; }
    const changedThread = state.threadId !== next.threadId;
    const changedFileContext = fileWorkspaceScope(state) !== fileWorkspaceScope(next);
    if (changedFileContext) resetFileContext();
    setDraftScope(next);
    if(!next.threadId&&!sending&&JSON.stringify(state.providerDefaults?.codex)!==JSON.stringify(next.providerDefaults?.codex)){
      try{if(localStorage.getItem(optionsScope())===null){draftOptions=restoreOptions(draftScope,next);modelKey='';}}catch{}
    }
    state = historySnapshot(next, changedThread); codexClockReceivedAt=performance.now();
    state.models ||= []; state.messages ||= []; state.projects ||= []; state.accounts ||= []; state.workspace ||= {}; state.account ||= {}; state.rateLimits ||= {}; setCharacterState(state.characters);
    const logged = C.isLoggedIn(state.account), selected = state.workspace.selected;
    const name = selected ? state.workspace.name : t('일반 대화');
    $('project-label').textContent = workspaceFolderLabel(); $('context-folder').textContent = workspaceFolderLabel(); $('header-project').textContent = name;
    $('header-title').textContent = (state.sessions || []).find(s => s.id === state.threadId)?.title || t('새 대화');
    $('welcome').hidden = state.messages.length > 0; $('onboarding').hidden = !accountNeedsLogin(); $('suggestions').hidden = accountNeedsLogin();
    $('logout').hidden = !logged && !accountNeedsLogin(); $('logout').textContent = logged ? t('로그아웃') : t('로그인');
    const generalPrompts = [t('작업을 계획하고 필요한 정보를 정리해줘.'),t('아이디어를 구조화하고 다음 단계를 제안해줘.'),t('무엇을 도와줄 수 있는지 알려줘.')];
    document.querySelectorAll('[data-prompt]').forEach((button, i) => { button.dataset.prompt = selected ? [t('이 폴더에 어떤 파일이 있는지 살펴보고 정리해줘.'),t('이 프로젝트를 살펴보고 실행 방법과 개선할 부분을 알려줘.'),t('이 프로젝트의 변경 사항을 검토하고 버그가 있는지 찾아줘.')][i] : generalPrompts[i]; if (button.lastChild?.nodeType === Node.TEXT_NODE) button.lastChild.textContent = selected ? [t('폴더 살펴보기'),t('프로젝트 이해하기'),t('변경 사항 검토')][i] : [t('작업 계획하기'),t('아이디어 정리하기'),t('도움말 보기')][i]; });
    $('login-step').textContent = logged ? '✓' : '1'; $('login-step').classList.toggle('done', logged);
    const folderReady = workspaceFilesAvailable();
    $('folder-step').textContent = folderReady ? '✓' : '2'; $('folder-step').classList.toggle('done', folderReady);
    renderQuota(); renderAccounts(); renderResetCredits(resetCredits);
    $('settings-status').textContent = state.status; $('settings-indicator').textContent = state.ready ? t('연결됨') : t('연결 안 됨'); $('settings-indicator').classList.toggle('online', !!state.ready);
    const pendingDeletes = Number(state.pendingDeletionCount) || 0;
    $('pending-deletions').hidden = pendingDeletes === 0;
    $('pending-deletions').textContent = pendingDeletes ? t('원본 삭제 대기 {count}건. 아래 ‘Codex 시작 / 다시 연결’을 누르면 다시 시도합니다.', {count:pendingDeletes}) : '';
    const anyBusy = !!state.busy || !!state.proBusy;
    $('send').hidden = false; $('stop').hidden = !anyBusy; $('activity').hidden = !anyBusy;
    updateComposerExpansion();
    if (changedThread || !anyBusy)
      $('activity-text').textContent = state.proBusy ? t('Pro 답변 중') : t('Codex 답변 기다리는 중');
    if (state.proBusy) $('activity-text').textContent = t('Pro 답변 중');
    if (!anyBusy) activityIcon = 'thinking';
    drawStatusIcons(); updateCodexClock();
    $('terminal-cwd').textContent = state.cwd || '';
    if (state.terminal) renderTerminal(state.terminal);
    $('storage-status').textContent = state.directWorkspace ? t('선택한 폴더에서 셸 명령을 실행합니다.') : t('폴더의 셸 접근은 기기 파일 권한이 필요합니다. 문서 제공자 폴더는 파일 도구로 접근합니다.');
    $('storage-access').textContent = state.allFilesAccess ? t('기기 파일 접근 설정') : t('기기 파일 접근 허용');
    renderDevtools();
    renderLinux();
    renderPhone();
    renderDelegation();
    if (changesScope !== reviewScope()) {
      changesGeneration++; changesScope = reviewScope(); selectedChange = null; resetHunks();
      $('change-preview').hidden = true; $('change-restore').disabled = true; $('changes-list').replaceChildren();
      $('changes-target').replaceChildren(); $('changes-target-field').hidden = true;
      if ($('changes-dialog').open) $('changes-status').textContent = t('대화 또는 프로젝트가 바뀌었습니다. 새로고침해 주세요.');
    }
    const turnDiff = state.turnDiff || t('이 대화에 기록된 작업 diff가 없습니다.');
    if (codeReview) codeReview.patchText($('changes-turn-diff'), turnDiff);
    else $('changes-turn-diff').textContent = turnDiff;
    if (selectedChange) $('change-restore').disabled = restoringChange || hunkApplying || !selectedChange.data.canRestore || projectWorkBusy() || state.permissions === 'read-only';
    updateHunkControls();
    // Streaming deltas shouldn't replace sidebar buttons, discard focus or reset the scroll position.
    const sidebarKey = JSON.stringify([state.projects, state.sessions, state.threadId, state.workspace, anyBusy, state.cwd, L.language()]);
    if (sidebarSignature !== sidebarKey) {
      sidebarSignature = sidebarKey;
      updateSeenReplies(state.sessions || []);
      const pending = listSessions().reduce((sum, chat) => sum + (chat.pendingFollowUps || 0), 0);
      $('pending-chats').hidden = !pending;
      $('pending-count').textContent = String(pending);
      renderProjects();
      $('sessions').replaceChildren();
      const projectWorkspaceKeys = new Set((state.projects || []).flatMap(projectKeys));
      const general = listSessions().filter(s => !projectWorkspaceKeys.has(s.workspaceKey || (typeof s.workspace === 'string' ? s.workspace : '')));
      for (const session of general) $('sessions').append(sessionRow(session));
      if (!general.length) $('sessions').append(node('p', t('대화를 시작하면 여기에 표시됩니다.'), 'sidebar-empty'));
      const history = document.querySelector('.history-title');
      history.querySelector('.project-activity')?.remove();
      const activity = projectActivity(general);
      if (activity) $('toggle-history').before(activity);
    }
    if ($('project-actions-dialog')?.open) $('project-actions').querySelectorAll('button').forEach(button => { button.disabled = button.projectBlocked(); });
    if ($('project-link-dialog')?.open) $('project-link-choices').querySelectorAll('button').forEach(button => { button.disabled = projectWorkBusy() || projectLinkPending; });
    const key = JSON.stringify(state.models);
    if (key !== modelKey) {
      modelKey = key; const value = draftOptions.model || $('model').value, choices = state.models.filter(m => (m.model || m.id) !== LEGACY_PRO_MODEL);
      $('model').replaceChildren(); for (const m of choices) $('model').add(new Option(m.displayName || m.model || m.id, m.model || m.id));
      if (!choices.length) $('model').add(new Option(t('모델 목록 조회 필요'), ''));
      const savedMissing = draftOptions.model && value !== LEGACY_PRO_MODEL && !choices.some(m => (m.model || m.id) === value);
      if (savedMissing) $('model').add(new Option(value + ' · ' + t('목록 확인 필요'), value));
      $('model').value = savedMissing || choices.some(m => (m.model || m.id) === value) ? value : ((choices.find(m => m.isDefault)?.model || choices.find(m => m.isDefault)?.id) || choices[0]?.model || choices[0]?.id || '');
      efforts(); if (draftOptions.effort && [...$('effort').options].some(o => o.value === draftOptions.effort)) $('effort').value = draftOptions.effort;
    }
    syncPermissionControls(state.permissions, anyBusy);
    syncApprovalControl(anyBusy);
    renderModelList();
    if (changedThread) {
      following = true; $('messages').replaceChildren();
      if ($('queue-dialog').open) close('queue-dialog');
    }
    workLog?.refresh();
    updateSend(); optionsSummary(); drawUpdates(updateState);
    drawMessages();
    agentUi?.render();renderProviderSettings();
    $('prompt').placeholder = agentUi?.grouped() ? t('모두에게 보내기 · @로 한 명만 부르기') : t('Codex에게 물어보기');
    // A request can arrive while another conversation is visible. Once the
    // selected session is restored, show only that session's pending request.
    nextRequest();
    if (logged && $('login-dialog').open) { login = null; close('login-dialog'); }
    if (changedFileContext && !$('file-panel').hidden) listFiles().catch(error => toast(error.message));
  }
  function toolDetails(title, data) {
    $('tool-details-title').textContent = title;
    $('tool-details').textContent = typeof data === 'string' ? data : JSON.stringify(data, null, 2);
    show('tool-details-dialog');
  }
  $('tool-details-dialog').addEventListener('close', () => { $('tool-details').textContent = ''; });
  async function startLogin(add = false) {
    if (C.isLoggedIn(state.account) && !add) return openAccountSettings();
    if (!add && !accountNeedsLogin()) return openAccountSettings();
    $('login-help').textContent = t('로그인이 완료되면 이 화면으로 돌아오세요.');
    show('login-dialog'); $('device-code').textContent = t('연결 준비 중'); $('open-login').disabled = true;
    login = await call(add ? 'auth.add' : 'auth.login');
    if (!C.safeLoginUrl(login?.verificationUrl) || typeof login.userCode !== 'string' || !login.userCode.trim()) {
      call('reports.invalidLoginResponse').catch(() => {});
      throw new Error(t('잘못된 로그인 응답입니다.'));
    }
    $('device-code').textContent = login.userCode; $('open-login').disabled = false;
  }
  function fileWorkspaceScope(snapshot = state) {
    return JSON.stringify([accountScope(snapshot.account), snapshot.workspace?.key || '', !!snapshot.workspace?.selected, snapshot.workspace?.available !== false, snapshot.cwd || '']);
  }
  function fileContext() { return {scope:fileWorkspaceScope(), workspaceKey:state.workspace?.key || '', generation:fileContextGeneration}; }
  function sameFileContext(context) { return !!context && context.scope === fileWorkspaceScope() && context.generation === fileContextGeneration; }
  function requireFileContext(context) { if (!sameFileContext(context)) throw new Error(t('프로젝트가 바뀌었습니다. 다시 열어 주세요.')); }
  function fileDraftKey(context, path) { return JSON.stringify([context.scope, path]); }
  function rememberFileDraft() {
    if (!openedFile) return;
    const key = fileDraftKey(openedFile.context, openedFile.path);
    if ($('editor').value !== openedFile.content) fileDrafts.set(key, {content:$('editor').value, originalContent:openedFile.content, sha256:openedFile.sha256});
    else fileDrafts.delete(key);
  }
  function relocateFileDraft(context, source, destination) {
    if (source === destination) return;
    const relocated = [];
    for (const [key, draft] of fileDrafts) {
      const [scope, path] = JSON.parse(key);
      if (scope === context.scope && (path === source || path.startsWith(source + '/')))
        relocated.push({previousKey:key, nextKey:fileDraftKey(context, destination + path.slice(source.length)), draft});
    }
    // Snapshot first so a directory move cannot remap its own newly written keys.
    for (const entry of relocated) fileDrafts.delete(entry.previousKey);
    for (const entry of relocated) fileDrafts.set(entry.nextKey, entry.draft);
  }
  function resetFileContext() {
    rememberFileDraft(); fileContextGeneration++; fileSeq++; fileReadSeq++;
    cancelFileSearch(); folder = ''; $('file-query').value = '';
    $('breadcrumbs').textContent = ''; $('file-up').disabled = true; $('file-list').replaceChildren();
    openedFile = null; $('editor').value = ''; $('editor-title').textContent = t('파일');
    if ($('editor-dialog').open) close('editor-dialog');
    if ($('file-actions-dialog').open) close('file-actions-dialog');
    if (fileInputContext && $('input-dialog').open) close('input-dialog');
  }
  async function fileInput(context, title, description, value = '') {
    requireFileContext(context); fileInputContext = context;
    try { const result = await input(title, description, value); requireFileContext(context); return result; }
    finally { if (fileInputContext === context) fileInputContext = null; }
  }
  async function pickFolder(projectKey = '') { if (projectWorkBusy()) return; const result = await call('files.pick', projectKey ? {projectKey} : {}); if (!result.cancelled) { folder = ''; $('file-query').value = ''; if (!$('file-panel').hidden) await listFiles(); } }
  function cancelFileSearch() {
    clearTimeout(searchTimer);
    if (activeFileSearch) call('files.cancelSearch', {requestId:activeFileSearch}).catch(() => {});
    activeFileSearch = '';
    $('file-search-submit').hidden = false;
    $('file-search-stop').hidden = true;
  }
  function setFileSearchMode(text) {
    fileTextMode = text;
    $('file-name-mode').setAttribute('aria-pressed', String(!text));
    $('file-text-mode').setAttribute('aria-pressed', String(text));
    const input = $('file-query');
    input.placeholder = text ? t('파일 내용 검색') : t('파일 이름 또는 경로');
    input.setAttribute('aria-label', input.placeholder);
    input.focus();
    return listFiles();
  }
  function textSearchHit(entry, context) {
    const row = button('', () => openFile(entry.path, context, entry), 'file-hit');
    const path = node('span', entry.path), preview = node('code');
    path.append(node('b', ' · ' + t('{line}행', {line:entry.line})));
    const {snippet, offset, length} = entry;
    preview.append(snippet.slice(0, offset), node('mark', snippet.slice(offset, offset + length)), snippet.slice(offset + length));
    row.append(path, preview);
    return row;
  }
  async function listFiles(query = $('file-query').value.trim(), submitted = false) {
    cancelFileSearch();
    const context = fileContext(), requestedFolder = folder, version = ++fileSeq;
    if (!workspaceFilesAvailable()) { $('file-list').replaceChildren(button(t('작업 폴더 선택'), pickFolder)); return; }
    const contents = fileTextMode && !!query;
    $('file-up').disabled = !requestedFolder || !!query;
    if (contents && !submitted) {
      $('breadcrumbs').textContent = workspaceFolderLabel();
      $('file-list').replaceChildren(node('p', t('검색을 누르면 이 프로젝트의 256 KiB 이하 텍스트 파일을 찾습니다. 의존성·빌드 폴더와 일부 설정 파일은 건너뜁니다.'), 'empty-note'));
      return;
    }
    $('file-list').replaceChildren(node('p', t('불러오는 중…'), 'empty-note'));
    let result;
    try {
      if (contents) {
        activeFileSearch = String(version);
        $('file-search-stop').hidden = false;
        $('file-search-submit').hidden = true;
        $('breadcrumbs').textContent = t('파일 내용 검색') + ' · ' + query;
        result = await call('files.searchText', {workspaceKey:context.workspaceKey, query, requestId:activeFileSearch});
      } else {
        result = await call(query ? 'files.search' : 'files.list', {workspaceKey:context.workspaceKey, ...(query ? {query} : {path:requestedFolder})});
      }
    } catch (error) {
      if (version !== fileSeq || !sameFileContext(context)) return;
      $('file-list').replaceChildren(node('p', error.message, 'empty-note'));
      return;
    } finally {
      if (version === fileSeq) {
        activeFileSearch = '';
        $('file-search-submit').hidden = false;
        $('file-search-stop').hidden = true;
      }
    }
    if (version !== fileSeq || !sameFileContext(context) || result.cancelled) return;
    $('breadcrumbs').textContent = query ? t('검색: ') + query : workspaceFolderLabel() + (requestedFolder ? ' / ' + requestedFolder : '');
    $('file-list').replaceChildren();
    if (contents) {
      $('breadcrumbs').textContent = t('파일 {files}개 검색 · {hits}행 일치 · {skipped}개 제외', {files:result.scanned,hits:result.entries.length,skipped:result.skipped});
      for (const entry of result.entries) $('file-list').append(textSearchHit(entry, context));
      if (!result.entries.length) $('file-list').append(node('p', t('일치하는 내용이 없습니다.'), 'empty-note'));
      if (result.truncated) $('file-list').prepend(node('p', t('검색 한도에 도달해 일부 결과만 표시합니다.'), 'empty-note'));
      return;
    }
    for (const entry of result.entries || []) {
      const row = node('div', null, 'file-entry');
      const b = button('', async () => { requireFileContext(context); if (entry.directory) { folder = entry.path; $('file-query').value = ''; await listFiles(); } else await openFile(entry.path, context); }, 'file-row');
      const label = node('span', entry.name);
      if (query && entry.path.includes('/')) label.append(node('small', C.parent(entry.path), 'file-match-path'));
      b.append(icon(entry.directory ? 'folder' : 'file'), label, node('small', entry.directory ? '' : C.size(entry.size))); row.append(b);
      const menu = button('⋯', () => fileAction(entry, context), 'icon-button'); menu.setAttribute('aria-label', entry.name + t(' 관리')); row.append(menu); $('file-list').append(row);
    }
    if (!result.entries?.length) $('file-list').append(node('p', t('항목이 없습니다.'), 'empty-note'));
    if (result.truncated) $('file-list').append(node('p', t('일부 검색 결과입니다. 더 구체적인 이름으로 검색하세요.'), 'empty-note'));
  }
  async function openLocalLink(link,context,thread) {
    requireFileContext(context);
    if(thread!==(state.threadId||''))throw new Error(t('대화가 바뀌었습니다. 현재 대화에서 다시 보내 주세요.'));
    const result=await call('files.resolveLink',{path:link.path,workspaceKey:context.workspaceKey,expectedThreadId:thread});
    requireFileContext(context);
    if(thread!==(state.threadId||''))return;
    if(result.directory){
      setFilePanelOpen(true);sidebar(false);folder=result.path;$('file-query').value='';await listFiles();return;
    }
    await openFile(result.path,context,{line:link.line,thread});
  }
  function selectEditorLine(target) {
    const editor = $('editor'), lines = editor.value.split('\n');
    const line = Math.min(target.line, lines.length);
    const offset = lines.slice(0,line-1).reduce((sum,text) => sum+text.length+1,0) + (target.column || 0);
    editor.focus(); editor.setSelectionRange(offset, offset + (target.length || lines[line-1].length));
    const lineHeight = parseFloat(getComputedStyle(editor).lineHeight) || 20;
    editor.scrollTop = Math.max(0,(line-2)*lineHeight);
  }
  async function openFile(path, context = fileContext(), target = {}) {
    requireFileContext(context); const version = ++fileReadSeq;
    if (/\.(png|jpe?g|webp|gif|bmp|heic|heif|avif)$/i.test(path)) {
      const image = await call('images.read', {path, workspaceKey:context.workspaceKey});
      if (version === fileReadSeq && sameFileContext(context)) previewImage(image);
      return;
    }
    const result = await call('files.read', {path, workspaceKey:context.workspaceKey});
    if (version !== fileReadSeq || !sameFileContext(context) || (target.thread != null && target.thread !== (state.threadId || ''))) return;
    rememberFileDraft();
    const draft = fileDrafts.get(fileDraftKey(context, result.path || path));
    openedFile = {...result, context, ...(draft ? {content:draft.originalContent, sha256:draft.sha256} : {})};
    textFind?.resetEditor();
    $('editor-title').textContent = openedFile.path; $('editor').value = draft ? draft.content : openedFile.content; show('editor-dialog');
    if (target.sha256 && (draft || result.sha256 !== target.sha256)) toast(t('파일이 바뀌었거나 초안이 있어 검색 위치로 이동하지 않았습니다.'));
    else if (target.line) selectEditorLine(target);
  }
  function input(title, description, value = '') {
    if (inputResolve) inputResolve(null);
    $('input-title').textContent = title; $('input-description').textContent = description; $('input-value').value = value; show('input-dialog'); $('input-value').focus();
    return new Promise(resolve => inputResolve = resolve);
  }
  async function mutate(operation, args, context = fileContext(), applied) {
    requireFileContext(context);
    const result = await call('files.mutate', {operation, arguments:args, workspaceKey:context.workspaceKey});
    if (applied) applied(result);
    requireFileContext(context); toast(t('적용했습니다.'));
    if (!$('file-panel').hidden) {
      try { await listFiles($('file-query').value.trim()); }
      catch (error) { if (sameFileContext(context)) toast(error.message); }
    }
    // A failed panel refresh must not hide a completed move from the editor.
    requireFileContext(context); return result;
  }
  function fileAction(entry, context = fileContext()) {
    requireFileContext(context);
    $('file-actions-title').textContent = entry.name;
    const action = (label, fn, cls) => button(label, async () => { close('file-actions-dialog'); await fn(); }, cls);
    $('file-actions').replaceChildren(
      action(t('이름 변경'), async () => { const name = await fileInput(context, t('이름 변경'), t('새 이름'), entry.name); if (name) await mutate('mobile_rename', {path:entry.path, name}, context, result => relocateFileDraft(context, entry.path, result.path || C.join(C.parent(entry.path), name))); }),
      action(t('이동'), async () => { const destination = await fileInput(context, t('이동'), t('작업 폴더 기준 대상 폴더 경로 (루트는 빈칸)')); if (destination !== null) await mutate('mobile_move', {path:entry.path, destination}, context, result => relocateFileDraft(context, entry.path, result.path || C.join(destination, C.basename(entry.path)))); }),
      action(t('삭제'), () => mutate('mobile_delete', {path:entry.path}, context), 'secondary-button danger')
    );
    show('file-actions-dialog');
  }
  function currentEditor() {
    if (!openedFile) throw new Error(t('파일을 읽을 수 없습니다.'));
    requireFileContext(openedFile.context); return openedFile;
  }
  async function saveEditor() {
    const file = currentEditor(), content = $('editor').value;
    const result = await mutate('mobile_write', {path:file.path, expectedSha256:file.sha256, content}, file.context);
    if (openedFile !== file) return;
    const saved = await call('files.read', {path:result.path || file.path, workspaceKey:file.context.workspaceKey});
    if (openedFile !== file || !sameFileContext(file.context)) return;
    openedFile = {...saved, context:file.context}; rememberFileDraft();
  }
  async function relocateEditor(operation) {
    const file = currentEditor();
    const value = await fileInput(file.context, t(operation === 'mobile_rename' ? '이름 변경' : '이동'), t(operation === 'mobile_rename' ? '새 파일 이름' : '대상 폴더 경로 (루트는 빈칸)'), operation === 'mobile_rename' ? C.basename(file.path) : '');
    if (value === null || (operation === 'mobile_rename' && !value)) return;
    if (openedFile !== file) return;
    const args = operation === 'mobile_rename' ? {path:file.path, name:value} : {path:file.path, destination:value};
    await mutate(operation, args, file.context, result => {
      const requestedPath = C.join(operation === 'mobile_rename' ? C.parent(file.path) : value, operation === 'mobile_rename' ? value : C.basename(file.path));
      const path = result.path || requestedPath;
      relocateFileDraft(file.context, file.path, path);
      // Record the successful relocation before refreshing. If the user has
      // switched projects, only migrate that project's draft; never paint it here.
      if (openedFile !== file || !sameFileContext(file.context)) return;
      openedFile = {...file, path}; $('editor-title').textContent = path; rememberFileDraft();
    });
  }
  async function loadInstructions() {
    if (instructionsSaving) return;
    if (instructionsLoaded && $('instructions-editor').value !== instructionsOriginal && !confirm(t('저장하지 않은 지침을 다시 불러올까요?'))) return;
    $('instructions-status').textContent = t('지침을 불러오는 중…');
    $('instructions-editor').disabled = true; $('instructions-save').disabled = true;
    try {
      const result = await call('instructions.read');
      instructionsOriginal = result.content || ''; $('instructions-editor').value = instructionsOriginal;
      instructionsLoaded = true; $('instructions-path').textContent = t('저장 위치: ') + (result.activePath || result.path || '.codex/AGENTS.md');
      $('instructions-status').textContent = result.notice || t('저장된 지침을 편집할 수 있습니다.');
    } catch (error) { $('instructions-status').textContent = t('지침을 불러오지 못했습니다. ') + error.message; }
    finally { $('instructions-editor').disabled = !instructionsLoaded; $('instructions-save').disabled = !instructionsLoaded; }
  }
  async function saveInstructions() {
    if (!instructionsLoaded || instructionsSaving) return;
    const content = $('instructions-editor').value; instructionsSaving = true;
    $('instructions-save').disabled = true; $('instructions-status').textContent = t('저장 중…');
    try {
      const result = await call('instructions.save', {content});
      instructionsOriginal = typeof result.content === 'string' ? result.content : content;
      if ($('instructions-editor').value === content) $('instructions-editor').value = instructionsOriginal;
      if (result.activePath || result.path) $('instructions-path').textContent = t('저장 위치: ') + (result.activePath || result.path);
      $('instructions-status').textContent = t('저장했습니다. 다음 요청부터 적용됩니다.') + (result.notice ? ' ' + result.notice : '');
    } catch (error) { $('instructions-status').textContent = t('저장하지 못했습니다. 작성 내용은 그대로 남아 있습니다. ') + error.message; }
    finally { instructionsSaving = false; $('instructions-save').disabled = false; }
  }
  async function config() { const result = await call('config.read'); configOriginal = result.content; $('config-editor').value = result.content; show('config-dialog'); }
  let changesGeneration = 0, changesScope = '', selectedChange = null, restoringChange = false;
  let hunkGeneration=0,hunkApplying=false,hunkKind='unstaged';
  function resetHunks(visible=false){
    hunkGeneration++;
    $('change-hunks').hidden=!visible;
    $('hunk-list').replaceChildren();
    $('hunk-status').textContent='';
    $('hunk-unstaged').setAttribute('aria-pressed','false');
    $('hunk-staged').setAttribute('aria-pressed','false');
  }
  function updateHunkControls(){
    const blocked=hunkApplying||restoringChange||projectWorkBusy()||state.permissions==='read-only'||!!state.terminal?.running;
    $('hunk-list').querySelectorAll('[data-hunk-action]').forEach(b=>{b.disabled=blocked;});
  }
  async function applyHunk(selection,row,kind,action){
    if(hunkApplying||restoringChange||projectWorkBusy()||state.permissions==='read-only'||selectedChange!==selection)return;
    const scope=reviewScope(),label=t({stage:'이 구간 스테이징',unstage:'이 구간 스테이징 해제',revert:'이 구간 되돌리기'}[action]);
    if(!confirm(selection.data.path+'\n'+label+'?'))return;
    if(scope!==reviewScope()||selection!==selectedChange)return;
    hunkApplying=true;updateHunkControls();
    try{
      await call('changes.hunk.apply',{workspaceKey:selection.workspaceKey,token:row.token,action});
      toast(t('선택한 변경 구간에 적용했습니다.'));
      if(scope===reviewScope()&&selectedChange===selection){
        hunkApplying=false; await previewChange('git',selection.data.path);
        if(selectedChange?.kind==='git'&&selectedChange.data.path===selection.data.path)await loadHunks(kind);
      }
      if(scope===reviewScope()&&!$('file-panel').hidden)await listFiles();
    }catch(error){
      if(scope===reviewScope()&&selectedChange===selection){$('hunk-status').textContent=error.message;$('hunk-list').replaceChildren();}
      else toast(error.message);
    }finally{hunkApplying=false;updateHunkControls();}
  }
  async function loadHunks(kind){
    const selection=selectedChange;if(selection?.kind!=='git'||hunkApplying)return;
    const generation=++hunkGeneration,scope=reviewScope();hunkKind=kind;
    $('hunk-unstaged').setAttribute('aria-pressed',String(kind==='unstaged'));
    $('hunk-staged').setAttribute('aria-pressed',String(kind==='staged'));
    $('hunk-list').replaceChildren();$('hunk-status').textContent=t('불러오는 중…');
    try{
      const result=await call('changes.hunks',{workspaceKey:selection.workspaceKey,path:selection.data.path,kind});
      if(generation!==hunkGeneration||scope!==reviewScope()||selection!==selectedChange)return;
      $('hunk-status').textContent=result.note||(!result.hunks?.length?t('변경 구간이 없습니다.'):t('선택한 구간에만 적용됩니다.'));
      for(const row of result.hunks||[]){
        const item=node('section',null,'git-hunk'),code=node('pre',null,'change-diff'),actions=node('div',null,'git-hunk-actions');
        if (codeReview) codeReview.patchText(code, row.text); else code.textContent = row.text;
        for(const action of kind==='staged'?['unstage']:row.canRevert?['stage','revert']:['stage']){
          const b=button(t({stage:'이 구간 스테이징',unstage:'이 구간 스테이징 해제',revert:'이 구간 되돌리기'}[action]),()=>applyHunk(selection,row,kind,action),action==='revert'?'secondary-button subtle-danger':'secondary-button');
          b.dataset.hunkAction=action;actions.append(b);
        }
        item.append(code,actions);$('hunk-list').append(item);
      }
      updateHunkControls();
    }catch(error){if(generation===hunkGeneration&&scope===reviewScope())$('hunk-status').textContent=error.message;}
  }
  const reviewScope = () => fileWorkspaceScope() + '\0' + (state.threadId || '');
  const reviewArgs = extra => ({workspaceKey:state.workspace?.key || '', ...extra});
  function commentOnDiffLine(selection,line,scope){
    const number=line.kind==='+'?line.newLine:line.oldLine;
    const where=(selection.target ? 'Worktree · '+selection.target.name+' · ' : '')+selection.data.path+' · '+line.kind+number;
    return input(t('변경 줄에 코멘트'),where).then(note=>{
      if(note===null||!note.trim())return;
      if(selectedChange!==selection||scope!==reviewScope())throw new Error(t('변경 사항을 다시 열어 주세요.'));
      const excerpt = String(line.text || '').slice(0,500).replace(/[\uD800-\uDBFF]$/, '');
      const quote = (where+'\n'+line.kind+' '+excerpt).replace(/\r\n?|\n|\u2028|\u2029/g, '\n> ');
      const block='> '+quote+'\n\n'+note.trim();
      const prompt=$('prompt');
      const next = [prompt.value,block].filter(Boolean).join('\n\n');
      if (next.length > prompt.maxLength) return toast(t('초안이 너무 깁니다. 내용을 줄여 주세요.'));
      prompt.value=next;
      close('changes-dialog');saveDraft();sizeComposer();updateSend();prompt.focus();
    });
  }
  function showFileDiff(before, after) {
    const selection = selectedChange, scope = reviewScope();
    if (!codeReview) { $('change-diff').textContent = t('변경 사항을 다시 열어 주세요.'); return; }
    codeReview.preview(C.fileDiff(before, after), ['git','worktree'].includes(selection?.kind)
      ? line => commentOnDiffLine(selection, line, scope) : null);
  }
  async function previewChange(kind, value, target=null) {
    const generation=++changesGeneration, scope=reviewScope();
    const args=target ? {...queueScope(),destinationKey:target.key,reviewId:target.reviewId,path:value}
      : reviewArgs(kind==='git'?{path:value}:{id:value});
    selectedChange=null; resetHunks(); codeReview?.reset(); $('change-preview').hidden=true;
    $('change-restore').hidden=!!target;
    $('local-legend').hidden=!!target; $('worktree-legend').hidden=!target;
    if (kind==='saf') { $('changes-target-field').hidden=true; $('changes-target').replaceChildren(); $('change-details').hidden=false; }
    $('change-restore').disabled=true; $('changes-status').textContent=t('파일 내용을 확인하는 중…');
    const action=target?'changes.worktree.preview':kind==='git'?'changes.preview':kind==='backup'?'changes.backupPreview':'recovery.preview';
    try {
      const data=await call(action,args); if(generation!==changesGeneration || scope!==reviewScope())return;
      if (target) data.canRestore=false;
      selectedChange={kind,data,workspaceKey:args.workspaceKey,target}; resetHunks(kind==='git');
      $('change-path').textContent=data.path; $('change-note').textContent=data.note || '';
      if (data.previewLimited) $('change-diff').textContent = t('텍스트 전체를 표시할 수 없는 파일입니다.\n이전: ') + data.before + '\nSHA-256: ' + data.beforeSha256 + t('\n현재: ') + data.after + '\nSHA-256: ' + data.afterSha256;
      else showFileDiff(data.before,data.after);
      $('change-preview').hidden=false;
      $('change-preview').scrollIntoView?.({block:'nearest'});
      $('change-restore').textContent=data.actionLabel || t('복원'); $('change-restore').disabled=!data.canRestore || state.busy || state.permissions==='read-only';
      $('changes-status').textContent=[target?.summary,data.beforeExists===false?t('이전 파일 없음'):null,
        data.afterExists===false?t('현재 파일 없음'):null].filter(Boolean).join(' · ');
    } catch(error) { if(generation===changesGeneration) $('changes-status').textContent=error.message; }
  }
  function worktreeChoices(key) {
    const select=$('changes-target'), choices=[];
    if (state.workspace?.key && state.workspace.available!==false && state.workspace.hasLocalFolder!==false) {
      for (const project of state.projects || []) {
        const bindings=project.bindings?.length ? project.bindings : [project];
        for (const binding of bindings) {
          if (!binding.key || binding.key===state.workspace.key || binding.available===false || binding.hasLocalFolder===false) continue;
          const name=bindings.length>1 ? [project.name,binding.name].filter(Boolean).join(' · ') : project.name;
          choices.push({key:binding.key,name:name||binding.name||binding.key});
        }
      }
    }
    select.replaceChildren(new Option(t('현재 작업 폴더'),''),...choices.map(item=>new Option('Worktree · '+item.name,item.key)));
    $('changes-target-field').hidden=!choices.length;
    const target=choices.find(item=>item.key===key);
    select.value=target?.key||'';
    $('change-details').hidden=!!target;
    return target;
  }
  async function loadChanges(history=false, targetKey='') {
    const generation=++changesGeneration, scope=reviewScope(); changesScope=scope;
    const target=worktreeChoices(history?'':targetKey);
    const args=target?{...queueScope(),destinationKey:target.key}:reviewArgs({});
    selectedChange=null; resetHunks(); codeReview?.reset(); $('change-preview').hidden=true; $('change-restore').disabled=true;
    show('changes-dialog'); sidebar(false); $('changes-list').replaceChildren(); $('changes-status').textContent=t('불러오는 중…');
    try {
      const result=await call(target?'changes.worktree.list':history?'changes.history':'changes.list',args);
      if(generation!==changesGeneration || scope!==reviewScope())return;
      if (target) {
        target.reviewId=result.reviewId;
        target.summary=t('원본 HEAD {base}와 비교 · 읽기 전용',{base:result.base.slice(0,8)});
        if (result.truncated) target.summary+=' · '+t('변경 파일 500개까지만 표시합니다.');
      }
      $('changes-status').textContent=target?.summary || result.note || (history?t('파일 복원 직전의 사본입니다. 이후 수정된 파일은 자동으로 덮어쓰지 않습니다.'):'');
      for(const entry of result.entries || []) {
        const row=node('div',null,'recovery-item'), desc=node('div');
        desc.append(node('strong',entry.path));
        if (target && entry.overlap) desc.append(node('small',t('원본에서도 수정한 경로'),'review-overlap'));
        if (!target) desc.append(node('small',history?new Date(entry.timestamp).toLocaleString(L.language()):entry.status));
        row.append(desc,button(t('비교'),()=>previewChange(target?'worktree':history?'backup':'git',history?entry.id:entry.path,target)));
        $('changes-list').append(row);
      }
      if(!result.entries?.length) $('changes-list').append(node('p',history?t('복원 사본이 없습니다.'):t('현재 Git 변경 사항이 없습니다.'),'empty-note'));
    } catch(error) { if(generation===changesGeneration) $('changes-status').textContent=error.message+(target?'':t(' 문서 제공자 파일은 복구 사본에서 확인할 수 있습니다.')); }
  }
  async function restoreChange() {
    const selected=selectedChange; if(!selected || !selected.data.canRestore || restoringChange || hunkApplying || projectWorkBusy())return;
    if(selected.workspaceKey!==(state.workspace?.key || ''))throw new Error(t('프로젝트가 바뀌었습니다.'));
    if(!confirm(selected.data.path+'\n'+(selected.data.actionLabel || t('복원'))+t('할까요?')))return;
    restoringChange=true; $('change-restore').disabled=true;
    try {
      const args={workspaceKey:selected.workspaceKey};
      if(selected.kind==='saf')args.id=selected.data.id;else args.token=selected.data.token;
      await call(selected.kind==='saf'?'recovery.restore':'changes.restore',args);
      toast(t('파일 내용을 복원했습니다.'));
      if(selected.workspaceKey===(state.workspace?.key || '')) { if(selected.kind==='saf'){close('changes-dialog');await recovery();}else await loadChanges(); if(!$('file-panel').hidden)await listFiles(); }
    } finally { restoringChange=false; if(selectedChange===selected)$('change-restore').disabled=false; }
  }
  async function recovery() {
    show('recovery-dialog'); const {entries} = await call('recovery.list'); $('recovery-list').replaceChildren();
    for (const entry of entries || []) { const row = node('div', null, 'recovery-item'), desc = node('div'); desc.append(node('strong', entry.path), node('small', new Date(entry.timestamp).toLocaleString(L.language()))); row.append(desc, button(t('비교 / 복원'), async () => { close('recovery-dialog'); show('changes-dialog'); await previewChange('saf',entry.id); }), button(t('다른 위치에 저장'), () => call('recovery.export', {id: entry.id, name: C.basename(entry.path)}))); $('recovery-list').append(row); }
    if (!entries?.length) $('recovery-list').append(node('p', t('저장된 복구 사본이 없습니다.'), 'empty-note'));
  }
  let toolsScope = "", toolsGeneration = 0, toolsTab = 0, toolsQuery = "";
  const currentToolsScope = () => JSON.stringify([state.cwd, state.threadId, state.account]);
  function usageTime(value) {
    if (!Number.isSafeInteger(value) || value <= 0 || value > 8640000000000) return '';
    const date = new Date(value * 1000); if (!Number.isFinite(date.getTime())) return '';
    const options = {month:'short', day:'numeric', hour:'numeric', minute:'2-digit'};
    if (date.getFullYear() !== new Date().getFullYear()) options.year = 'numeric';
    return date.toLocaleString(L.language() === 'ko' ? 'ko-KR' : 'en-US', options);
  }
  function usageDuration(value) {
    if (value === 10080) return t('주간 한도');
    if (value === 300) return t('5시간 한도');
    return t('사용 한도');
  }
  function usageRows(result) {
    const buckets = result?.rateLimitsByLimitId && Object.keys(result.rateLimitsByLimitId).length ? Object.entries(result.rateLimitsByLimitId) : [['codex', result?.rateLimits]];
    return buckets.filter(([, value]) => value && (value.primary || value.secondary)).flatMap(([key, value]) => [[t('기본'), value.primary], [t('보조'), value.secondary]].filter(([, window]) => window && Number.isFinite(window.usedPercent)).map(([label, window]) => {
      const remaining = Math.max(0, Math.min(100, 100 - window.usedPercent));
      const resetTime = usageTime(window.resetsAt);
      return {label:(value.limitName || value.normalModelSlug || key) + ' · ' + label, used:window.usedPercent, remaining,
        duration:usageDuration(window.windowDurationMins), resetTime, reset:resetTime || t('초기화 시각 확인 불가'),
        text:t('사용 ') + window.usedPercent + t('% · 남은 ') + remaining + '% · ' + usageDuration(window.windowDurationMins) + t(' · 재설정 ') + (resetTime || t('초기화 시각 확인 불가'))};
    }));
  }
  function quotaRing(remaining, label, large = false) {
    const ring = node('span', null, 'quota-ring'); ring.style.setProperty('--remaining', String(remaining)); ring.setAttribute('role','img'); ring.setAttribute('aria-label', label);
    ring.append(node('span', large ? Math.round(remaining) + '%' : '')); return ring;
  }
  function renderQuota() {
    const logged = C.isLoggedIn(state.account), rows = usageRows(state.rateLimits), row = rows[0];
    const ring = $('quota-ring'), value = $('quota-ring-value'), percent = $('quota-percent'), caption = $('quota-caption');
    if (!logged) {
      // Saved display metadata is not authentication. Only signed_out invites login.
      const saved = (state.accounts || []).find(profile => profile.active);
      ring.style.setProperty('--remaining','0'); ring.setAttribute('aria-label',t('사용 한도 정보 없음')); value.textContent='';
      percent.textContent = accountNeedsLogin() ? t('계정 연결') : (saved?.email || 'Codex');
      caption.textContent = accountNeedsLogin() ? t('ChatGPT로 로그인') : (saved?.planType || t('계정 설정')); return;
    }
    if (!row) {
      ring.style.setProperty('--remaining','0'); ring.setAttribute('aria-label',t('사용 한도 정보 없음')); value.textContent=''; percent.textContent='–%'; caption.textContent=state.account.email || state.account.planType || t('한도 조회 전'); return;
    }
    const remaining = Math.round(row.remaining);
    ring.style.setProperty('--remaining',String(remaining)); ring.setAttribute('aria-label',t('남은 한도 ') + remaining + '%'); value.textContent='';
    percent.textContent=remaining + '%'; caption.textContent=row.resetTime ? t('{time} 초기화', {time:row.resetTime}) : t('초기화 시각 확인 불가');
  }
  /** One usage limit as a ring gauge; shared by Codex and the invited agents' accounts. */
  function usageGauge(row) {
    const card = node('div', null, 'usage-gauge'), copy = node('span', null, 'usage-gauge-copy');
    const reset = row.resetTime ? t('재설정 {time}', {time:row.resetTime}) : row.reset;
    copy.append(node('strong', row.label), node('small', reset + '\n' + t('남은 ') + Math.round(row.remaining) + '% · ' + row.duration));
    card.append(quotaRing(row.remaining, row.label + ' ' + t('남은 ') + Math.round(row.remaining) + '%', true), copy); return card;
  }
  function renderUsage(rows) { $('usage-limits').replaceChildren(...rows.map(usageGauge)); }
  function accountScope(account = state.account) { return JSON.stringify(account || {}); }
  function resetResetCreditRequest(scope = accountScope()) {
    if (resetCreditScope !== scope) { resetCreditScope = scope; resetCreditIdempotencyKey = ''; resetCreditSelectedId = ''; }
  }
  function earliestResetCredit(data) {
    const count = data?.availableCount, credits = data?.credits;
    // The server can omit or cap details. In that case no client-side choice
    // can guarantee that a hidden credit does not expire sooner.
    if (!Number.isInteger(count) || count <= 0 || !Array.isArray(credits)) return null;
    const available = credits.filter(credit => credit?.status === 'available' && credit.resetType === 'codexRateLimits');
    if (available.length !== count || available.some(credit =>
      typeof credit.id !== 'string' || !credit.id ||
      !Object.prototype.hasOwnProperty.call(credit, 'expiresAt') ||
      (credit.expiresAt !== null && !Number.isSafeInteger(credit.expiresAt)))) return null;
    return available.slice().sort((a, b) =>
      (a.expiresAt ?? Infinity) - (b.expiresAt ?? Infinity) ||
      (a.grantedAt ?? Infinity) - (b.grantedAt ?? Infinity) || a.id.localeCompare(b.id))[0];
  }
  function renderResetCredits(data = resetCredits, status = '') {
    const target = $('reset-credits'); if (!target) return;
    target.replaceChildren(); target.hidden = !C.isLoggedIn(state.account);
    if (target.hidden) return;
    const available = Number.isInteger(data?.availableCount) && data.availableCount >= 0 ? data.availableCount : null;
    const head = node('div', null, 'reset-credits-head'), copy = node('span', null, 'reset-credits-copy');
    const title = node('strong', t('사용 한도 초기화권')); title.id = 'reset-credits-title';
    const choice = earliestResetCredit(data), canRetry = !!(resetCreditIdempotencyKey && resetCreditSelectedId);
    copy.append(title, node('small', available === null ? t('초기화권 정보를 사용할 수 없습니다.') : (available ? t('{count}개 사용 가능', {count:available}) : t('사용 가능한 초기화권이 없습니다.'))));
    if (available > 0 && !choice && !canRetry) copy.append(node('small', t('만료일 전체를 확인할 수 없어 사용을 보류합니다.')));
    else if (choice?.expiresAt != null && !canRetry) copy.append(node('small', t('가장 먼저 만료: ') + (usageTime(choice.expiresAt) || t('알 수 없음'))));
    head.append(copy);
    if (available > 0) {
      const use = button(t('1개 사용'), consumeResetCredit, 'secondary-button'); use.id = 'reset-credit-use'; use.disabled = resetCreditBusy || (!choice && !canRetry); head.append(use);
    }
    target.append(head);
    if (status) { const message = node('p', status.text || status, 'reset-credits-status' + (status.error ? ' error' : '')); message.id = 'reset-credits-status'; message.setAttribute('role','status'); target.append(message); }
  }
  async function consumeResetCredit() {
    if (resetCreditBusy || !Number.isInteger(resetCredits?.availableCount) || resetCredits.availableCount <= 0 || !C.isLoggedIn(state.account)) return;
    const choice = earliestResetCredit(resetCredits);
    if (!choice && !resetCreditSelectedId) return;
    if (!confirm(t('사용 한도 초기화권 1개를 사용할까요?'))) return;
    const scope = accountScope(); resetResetCreditRequest(scope); resetCreditBusy = true; renderResetCredits(resetCredits, {text:t('초기화권을 사용하는 중…')});
    if (!resetCreditIdempotencyKey) {
      resetCreditIdempotencyKey = (crypto.randomUUID ? crypto.randomUUID() : `${Date.now()}-${Math.random().toString(36).slice(2)}`);
      resetCreditSelectedId = choice.id;
    }
    const key = resetCreditIdempotencyKey, creditId = resetCreditSelectedId, generation = usageGeneration;
    try {
      const params = {idempotencyKey:key, creditId};
      const result = await rpc('account/rateLimitResetCredit/consume', params);
      if (generation !== usageGeneration || scope !== accountScope()) return;
      const outcome = result?.outcome || result?.status;
      if (!['reset','alreadyRedeemed','noCredit','nothingToReset'].includes(outcome)) throw new Error(t('초기화권 처리 결과를 확인할 수 없습니다.'));
      resetCreditIdempotencyKey = ''; resetCreditSelectedId = '';
      const message = ['reset','alreadyRedeemed'].includes(outcome) ? t('사용 한도를 초기화했습니다.') : outcome === 'noCredit' ? t('사용 가능한 초기화권이 없습니다.') : t('현재 초기화할 사용 한도가 없습니다.');
      if (['reset','alreadyRedeemed','noCredit'].includes(outcome)) resetCredits = null;
      resetCreditBusy = false; renderResetCredits(resetCredits, {text:message});
      if (['reset','noCredit','nothingToReset','alreadyRedeemed'].includes(outcome)) {
        await loadUsage();
        if (scope === accountScope()) renderResetCredits(resetCredits, {text:message});
      }
    } catch (error) {
      if (generation === usageGeneration && scope === accountScope()) { resetCreditBusy = false; renderResetCredits(resetCredits, {text:t('초기화권을 사용하지 못했습니다. 다시 시도해 주세요.'), error:true}); }
    }
    finally { if (generation === usageGeneration && scope === accountScope()) resetCreditBusy = false; }
  }
  function renderAccounts() {
    const target = $('accounts-list'); if (!target) return; target.replaceChildren();
    const statusText = accountActionStatus.text || state.authError || '';
    const status = node('p', statusText, 'muted account-action-status' + (accountActionStatus.error || state.authError ? ' error' : ''));
    status.id = 'accounts-status'; status.setAttribute('role', 'status'); status.setAttribute('aria-live', 'polite'); status.hidden = !statusText; target.append(status);
    const profiles = Array.isArray(state.accounts) ? state.accounts : [];
    for (const profile of profiles) {
      const row = node('div', null, 'account-profile' + (profile.active ? ' active' : ''));
      const mark = node('span', profile.active ? '✓' : (profile.email || 'C').charAt(0).toUpperCase(), 'account-profile-mark');
      const copy = node('span', null, 'account-profile-copy'); copy.append(node('strong', profile.email || profile.label || t('ChatGPT 계정')), node('small', profile.needsLogin ? t('다시 로그인이 필요합니다') : (profile.planType || (profile.active ? t('현재 사용 중') : t('등록된 계정')))));
      const actions = node('span', null, 'account-profile-actions');
      if (profile.needsLogin) actions.append(button(t('다시 로그인'), () => startLogin(true), 'secondary-button'));
      else if (profile.active) actions.append(node('span', t('사용 중'), 'status-pill online'));
      else {
        actions.append(button(t('전환'), async () => {
          accountActionStatus = {text:t('계정 전환 중…'), error:false}; renderAccounts();
          try {
            const result = await call('auth.switch', {key:profile.key});
            if (result && Array.isArray(result.accounts)) { state = result; render(result); }
            const active = (state.accounts || []).find(value => value.active) || profile;
            accountActionStatus = {text:t('계정을 전환했습니다.') + (active.email ? ' · ' + active.email : ''), error:false}; renderAccounts();
          } catch (error) {
            // The settings dialog is a top-layer modal; the global toast is
            // hidden behind it. Refresh the authoritative state first so a
            // revoked target can expose its needsLogin marker inline.
            try { const latest = await call('state'); if (latest) { state = latest; render(latest); } } catch (_) {}
            accountActionStatus = {text:t('계정 전환에 실패했습니다. ') + (error?.message || t('오류가 발생했습니다.')), error:true}; renderAccounts();
          }
        }, 'secondary-button'));
        actions.append(button(t('삭제'), async () => { if (!confirm((profile.email || profile.label) + '\n' + t('이 기기에 저장된 계정을 삭제할까요?'))) return; await call('auth.remove',{key:profile.key}); }, 'secondary-button subtle-danger'));
      }
      row.append(mark,copy,actions); target.append(row);
    }
    if (!profiles.length) target.append(node('p',t('등록된 계정이 없습니다.'),'empty-note'));
  }
  let providerSettingsSignature='', peerInstructionRevision='', peerInstructionOriginal='', peerInstructionProvider='claude', peerInstructionLoaded=false, peerInstructionBusy=false;
  function providerCatalog(id){
    if(id==='codex')return (state.models||[]).filter(m=>!m.hidden&&(m.model||m.id)!==LEGACY_PRO_MODEL).map(m=>({id:m.model||m.id,label:m.displayName||m.model||m.id,efforts:(m.supportedReasoningEfforts||[]).map(e=>e.reasoningEffort),fast:[...(m.serviceTiers||[]),...(m.additionalSpeedTiers||[])].some(x=>['fast','priority'].includes(typeof x==='string'?x:x.id))}));
    if(id==='local')return (state.localModels||[]).map(m=>({id:m.key,label:m.label+' · '+m.model,efforts:[]}));
    return (state.agentProviders||[]).find(p=>p.id===id)?.models||[];
  }
  function settingsField(label,control){const field=node('label',null,'option-field');field.append(node('span',label),control);return field;}
  function makeSelect(choices,value){
    const select=node('select');
    for(const choice of choices)select.add(new Option(choice.label,choice.id));
    if(value&&!choices.some(x=>x.id===value))select.add(new Option(value+' · '+t('목록 확인 필요'),value));
    select.value=value||'';return select;
  }
  function renderProviderSettings(){
    const host=$('provider-defaults-list'),panel=host.closest('[data-settings-panel]');
    if(panel.hidden)return;
    const key=JSON.stringify([state.providerDefaults,state.localModels,state.models,state.agentProviders,L.language()]);
    if(key!==providerSettingsSignature){
      providerSettingsSignature=key;host.replaceChildren();
      for(const [id,title] of [['codex','Codex'],['claude','Claude Code'],['agy','Gemini / Antigravity'],['local','Local']]){
        const pref=state.providerDefaults?.[id]||{},card=node('section',null,'devtools-card provider-default-card');
        card.dataset.provider=id;card.append(node('strong',title));
        const name=node('input',null,'text-input');name.type='text';name.maxLength=40;name.value=pref.name||({codex:'Codex',claude:'Claude',agy:'Gemini',local:'Local'})[id];
        const alias=node('input',null,'text-input');alias.type='text';alias.maxLength=32;alias.value=pref.alias||'';alias.placeholder='my_agent';
        const catalog=providerCatalog(id),model=makeSelect([{id:'',label:t('자동 선택')},...catalog.map(m=>({id:m.id,label:m.label||m.id}))],pref.model||'');
        const effort=node('select'),fast=node('input');fast.type='checkbox';fast.checked=pref.fastMode===true;
        function levels(value){
          const chosen=catalog.find(m=>m.id===model.value),items=chosen?.efforts||[];
          effort.replaceChildren(new Option(t('자동 선택'),''));
          for(const e of items)effort.add(new Option(e,e));
          if(value&&!items.includes(value))effort.add(new Option(value+' · '+t('목록 확인 필요'),value));
          effort.value=value||'';effort.disabled=id==='local'||!items.length;
          fast.disabled=id!=='codex'||!chosen?.fast;
        }
        levels(pref.effort||'');model.onchange=()=>{fast.checked=false;levels('');};
        card.append(settingsField(t('표시 이름'),name),settingsField(t('호출명 (선택)'),alias),settingsField(t('기본 모델'),model));
        if(id!=='local')card.append(settingsField(t('기본 추론 강도'),effort));
        if(id==='codex')card.append(settingsField(t('기본 Fast 모드'),fast));
        const save=button(t('기본값 저장'),async()=>{
          await call('settings.provider.save',{provider:id,name:name.value,alias:alias.value,model:model.value,effort:id==='local'?'':effort.value,fastMode:id==='codex'&&fast.checked});
          toast(t('새 대화의 기본값을 저장했습니다.'));
        },'secondary-button');
        save.dataset.providerSave=id;card.append(save);host.append(card);
      }
      const rows=$('local-model-list');rows.replaceChildren();
      for(const profile of state.localModels||[]){
        const card=node('div',null,'recovery-item'),desc=node('div');desc.append(node('strong',profile.label),node('small',profile.model+' · '+profile.baseUrl));
        const remove=button(t('제거'),async()=>{if(confirm(t('로컬 모델 등록을 제거할까요? 기존 대화에서 다른 모델로 자동 변경되지 않습니다.')))await call('settings.local.remove',{key:profile.key});});
        remove.dataset.providerSave='local';card.append(desc,remove);rows.append(card);
      }
      if(!rows.childElementCount)rows.append(node('p',t('등록된 로컬 모델이 없습니다.'),'muted'));
    }
    $('widget-enabled').checked=state.widgetsEnabled!==false;
    const delegation=state.quotaDelegation||{enabled:false,threshold:10};
    const signature=JSON.stringify(delegation);
    if($('quota-delegation-enabled').dataset.saved!==signature){
      $('quota-delegation-enabled').dataset.saved=signature;
      $('quota-delegation-enabled').checked=delegation.enabled===true;
      $('quota-delegation-threshold').value=String(delegation.threshold||10);
    }
    const busy=projectWorkBusy();
    $('quota-delegation-enabled').disabled=busy;
    $('quota-delegation-threshold').disabled=busy;
    $('quota-delegation-save').disabled=busy;
    panel.querySelectorAll('[data-provider-save]').forEach(b=>b.disabled=busy);
    $('widget-enabled').disabled=busy;
  }
  async function loadPeerInstructions(provider=peerInstructionProvider){
    if(peerInstructionBusy)return;
    if(peerInstructionLoaded&&$('peer-instructions-editor').value!==peerInstructionOriginal&&!confirm(t('저장하지 않은 지침을 다시 불러올까요?'))){$('peer-instructions-provider').value=peerInstructionProvider;return;}
    peerInstructionBusy=true;peerInstructionLoaded=false;peerInstructionProvider=provider;
    const editor=$('peer-instructions-editor');editor.disabled=true;$('peer-instructions-save').disabled=true;
    $('peer-instructions-provider').disabled=true;
    $('peer-instructions-status').textContent=t('지침을 불러오는 중…');
    try{const result=await call('instructions.provider.read',{provider});
      peerInstructionRevision=result.revision;peerInstructionOriginal=result.content||'';editor.value=peerInstructionOriginal;peerInstructionLoaded=true;
      $('peer-instructions-path').textContent=result.path||'';$('peer-instructions-status').textContent=t('저장된 지침을 편집할 수 있습니다.');
    }catch(error){$('peer-instructions-status').textContent=error.message;editor.value='';$('peer-instructions-path').textContent='';}
    finally{peerInstructionBusy=false;$('peer-instructions-provider').disabled=false;editor.disabled=!peerInstructionLoaded;$('peer-instructions-save').disabled=!peerInstructionLoaded;}
  }
  async function savePeerInstructions(){
    if(peerInstructionBusy||!peerInstructionLoaded)return;
    peerInstructionBusy=true;const editor=$('peer-instructions-editor'),content=editor.value;
    $('peer-instructions-save').disabled=true;$('peer-instructions-provider').disabled=true;
    try{const result=await call('instructions.provider.save',{provider:peerInstructionProvider,revision:peerInstructionRevision,content});
      peerInstructionRevision=result.revision;peerInstructionOriginal=result.content||'';$('peer-instructions-status').textContent=t('저장했습니다. 다음 요청부터 적용됩니다.');
    }catch(error){$('peer-instructions-status').textContent=error.message;}
    finally{peerInstructionBusy=false;$('peer-instructions-provider').disabled=false;$('peer-instructions-save').disabled=false;}
  }
  function selectSettingsTab(name) {
    if (name === 'account') agentUi?.refreshProviders();
    document.querySelectorAll('[data-settings-tab]').forEach(button => {
      const selected = button.dataset.settingsTab === name;
      button.classList.toggle('active', selected);
      if (selected) button.setAttribute('aria-current', 'page');
      else button.removeAttribute('aria-current');
    });
    document.querySelectorAll('[data-settings-panel]').forEach(panel => panel.hidden = panel.dataset.settingsPanel !== name);
    if(name==='ai')renderProviderSettings();
    $('settings-dialog').scrollTop = 0;
    const content = document.querySelector('.settings-content'); if (content) content.scrollTop = 0;
    frame(() => {
      const selected = document.querySelector('.settings-nav button.active'), nav = selected?.parentElement;
      if (!$('settings-dialog').open || !selected || !nav) return;
      const item = selected.getBoundingClientRect(), bounds = nav.getBoundingClientRect();
      if (item.left < bounds.left) nav.scrollLeft -= bounds.left - item.left;
      else if (item.right > bounds.right) nav.scrollLeft += item.right - bounds.right;
    });
  }
  function setFilePanelOpen(open) {
    if (!open) { fileSeq++; fileReadSeq++; cancelFileSearch(); }
    $('file-panel').hidden = !open;
    $('files-toggle').setAttribute('aria-controls', 'file-panel');
    $('files-toggle').setAttribute('aria-expanded', String(open));
  }
  function openAccountSettings() { selectSettingsTab('account'); show('settings-dialog'); sidebar(false); loadUsage(); }
  async function loadUsage() {
    if (usageLoading || resetCreditBusy) return;
    const status = $('usage-status'), target = $('usage-limits');
    if (accountNeedsLogin()) { status.textContent = t('로그인 후 사용 한도를 조회할 수 있습니다.'); target.replaceChildren(); resetCredits = null; renderResetCredits(); return; }
    usageLoading = true; $('usage-refresh').disabled = true; status.textContent = '';
    try {
      let restoredLimits;
      if (!C.isLoggedIn(state.account)) {
        const restored = await call('auth.refresh'); render(restored);
        if (!C.isLoggedIn(state.account)) { status.textContent = t('로그인 후 사용 한도를 조회할 수 있습니다.'); return; }
        restoredLimits = restored.rateLimits;
      }
      const scope = accountScope(), generation = ++usageGeneration; resetResetCreditRequest(scope);
      const result = restoredLimits || await rpc('account/rateLimits/read', {}), rows = usageRows(result);
      if (generation !== usageGeneration || accountScope() !== scope) { target.replaceChildren(); status.textContent = t('계정이 바뀌었습니다. 다시 조회해 주세요.'); return; }
      resetCredits = result?.rateLimitResetCredits ?? null; state.rateLimits = result || {}; renderUsage(rows); renderQuota(); renderResetCredits(resetCredits);
      status.textContent = rows.length ? t('현재 계정의 Codex 사용 한도입니다.') : t('사용 한도 정보가 제공되지 않았습니다.');
    } catch (error) { target.replaceChildren(); status.textContent = t('사용 한도를 조회할 수 없습니다. ') + error.message; }
    finally { usageLoading = false; $('usage-refresh').disabled = false; }
  }
  async function loadTools(force = false) {
    show('tools-dialog'); const target = $('tools-list');
    const scope = currentToolsScope(), generation = ++toolsGeneration;
    if (toolsScope !== scope) { toolCache.fill(null); toolsScope = scope; }
    if (!toolCache.some(Boolean)) target.replaceChildren(node('p', t('불러오는 중…'), 'muted'));
    const cwds = state.cwd ? [state.cwd] : [];
    const results = await Promise.allSettled([rpc('plugin/list', {cwds, ...(force ? {forceRefetch:true} : {})}), rpc('skills/list', {cwds, ...(force ? {forceReload:true} : {})}), rpc('mcpServerStatus/list', {limit: 100, ...(state.threadId ? {threadId: state.threadId} : {})})]);
    if (generation !== toolsGeneration || scope !== currentToolsScope()) return;
    target.replaceChildren();
    // Plugins, skills and MCP servers each get a tab; long lists stay searchable instead of one long scroll.
    const titles = [t('플러그인'), t('스킬'), t('MCP 서버')], counts = [0, 0, 0];
    const tabs = node('div', null, 'tools-tabs'); tabs.setAttribute('role', 'tablist'); tabs.setAttribute('aria-label', t('도구 종류'));
    const search = node('input', null, 'tools-search'); search.type = 'search'; search.placeholder = t('이름 또는 설명 검색'); search.setAttribute('aria-label', t('도구 검색')); search.value = toolsQuery;
    const panels = titles.map((title, i) => { const panel = node('section', null, 'tools-panel'); panel.dataset.toolsPanel = String(i); panel.setAttribute('role', 'tabpanel'); panel.setAttribute('aria-label', title); return panel; });
    const empty = node('p', t('검색 결과가 없습니다.'), 'empty-note tools-no-match'); empty.hidden = true;
    const card = (name, description, parent) => {
      const c = node('div', null, 'tool-card'), main = node('div', null, 'tool-card-main');
      main.append(node('strong', name), node('p', description || '', 'muted')); c.append(main); parent.append(c); return c;
    };
    const actions = (c, ...buttons) => { let row = c.querySelector('.tool-card-actions'); if (!row) { row = node('div', null, 'tool-card-actions'); c.append(row); } row.append(...buttons); return row; };
    const group = (title, parent) => { const g = node('div', null, 'tools-group'); g.append(node('h4', title, 'tools-group-title')); parent.append(g); return g; };
    titles.forEach((title, i) => {
      const panel = panels[i], result = results[i];
      if (result.status === 'fulfilled') toolCache[i] = result.value;
      const data = result.status === 'fulfilled' ? result.value : toolCache[i];
      if (result.status === 'rejected') { card(t('불러오지 못했습니다'), errorText(result.reason) + (data ? t(' 이전 목록을 표시합니다.') : ''), panel).classList.add('tool-card-notice'); if (!data) return; }
      if (i === 0) {
        for (const market of data.marketplaces || []) {
          const parent = group(market.interface?.displayName || market.name, panel);
          for (const plugin of market.plugins || []) {
            counts[0]++;
            const c = card(plugin.interface?.displayName || plugin.name, plugin.interface?.shortDescription || plugin.id, parent);
            if (plugin.installed) c.classList.add(plugin.enabled ? 'is-enabled' : 'is-disabled');
            const params = {pluginName: plugin.name, ...(market.path ? {marketplacePath: market.path} : {remoteMarketplaceName: market.name})};
            actions(c, button(t('상세'), async () => { const detail = await rpc('plugin/read', params); toolDetails(t('플러그인: ') + plugin.name, detail.plugin); }));
            if (plugin.installed) {
              actions(c, button(plugin.enabled ? t('비활성화') : t('활성화'), async () => { await rpc('config/value/write', {keyPath: 'plugins.' + JSON.stringify(plugin.id) + '.enabled', value: !plugin.enabled, mergeStrategy: 'replace'}); await loadTools(); }),
                button(t('제거'), async () => { if (!confirm(plugin.name + t(' 플러그인을 제거할까요?'))) return; await rpc('plugin/uninstall', {pluginId: plugin.id}); await loadTools(); }, 'secondary-button subtle-danger'));
            } else actions(c, button(t('설치'), async () => {
              const detail = await rpc('plugin/read', params);
              const summary = detail.plugin;
              if (!confirm(plugin.name + t(' 설치\n\n') + (summary.description || '') + t('\n\n스킬 ') + (summary.skills?.length || 0) + t('개 · MCP ') + (summary.mcpServers?.length || 0) + t('개 · 훅 ') + (summary.hooks?.length || 0) + t('개'))) return;
              const result = await rpc('plugin/install', params);
              for (const app of result.appsNeedingAuth || []) if (app.installUrl) { const c = card(app.name + t(' 계정 연결'), t('플러그인을 사용하려면 계정 연결이 필요합니다.'), panel); actions(c, button(t('연결'), () => call('ui.externalBrowser', {url: app.installUrl}))); }
              toast(t('플러그인을 설치했습니다.')); if (!result.appsNeedingAuth?.length) await loadTools();
            }, 'primary-button'));
          }
        }
        for (const e of data.marketplaceLoadErrors || []) card(t('마켓플레이스 오류'), errorText(e.message), panel).classList.add('tool-card-notice');
        if (!data.marketplaces?.length) card(t('등록된 플러그인이 없습니다'), t('마켓플레이스를 추가하거나 계정 연결 상태를 확인하세요.'), panel).classList.add('tool-card-notice');
      } else if (i === 1) {
        for (const entry of data.data || []) {
          for (const skill of entry.skills || []) {
            counts[1]++; const c = card(skill.interface?.displayName || skill.name, skill.description, panel);
            c.classList.add(skill.enabled === false ? 'is-disabled' : 'is-enabled');
            c.querySelector('.tool-card-main').append(node('small', skill.path, 'tool-card-path'));
            actions(c, button(t('대화에 사용'), () => { $('prompt').value += '$' + skill.name + ' '; close('tools-dialog'); $('prompt').focus(); }),
              button(skill.enabled ? t('비활성화') : t('활성화'), async () => { await rpc('skills/config/write', {path: skill.path, enabled: !skill.enabled}); await loadTools(); }));
          }
          for (const e of entry.errors || []) card(t('스킬 로드 오류'), errorText(e.message), panel).classList.add('tool-card-notice');
        }
        if (!counts[1]) card(t('설치된 스킬이 없습니다'), t('SKILL.md가 들어 있는 스킬 폴더를 가져오거나 Codex에게 스킬 생성을 요청하세요.'), panel).classList.add('tool-card-notice');
      } else {
        for (const server of data.data || []) {
          counts[2]++;
          const c = card(server.name, (server.runtimeStatus?.status || server.authStatus) + t(' · 도구 ') + Object.keys(server.tools || {}).length + t('개'), panel);
          if (server.toolsError) c.querySelector('.tool-card-main').append(node('p', errorText(server.toolsError), 'muted tool-card-error'));
          actions(c, button(t('도구 보기'), () => toolDetails('MCP: ' + server.name, server)), button(t('로그인'), async () => { const r = await rpc('mcpServer/oauth/login', {name: server.name}); await call('ui.externalBrowser', {url: r.authorizationUrl}); }));
        }
        if (!data.data?.length) card(t('설정된 MCP 서버가 없습니다'), t('서버 설정에서 HTTP 또는 stdio 서버를 추가할 수 있습니다.'), panel).classList.add('tool-card-notice');
        if (data.nextCursor) panel.append(node('p', t('표시된 서버: 처음 100개'), 'muted'));
      }
    });
    const tabButtons = titles.map((title, i) => {
      const b = node('button', null, 'tools-tab'); b.type = 'button'; b.id = 'tools-tab-' + i; b.setAttribute('role', 'tab'); b.dataset.toolsTab = String(i);
      b.append(node('span', title), node('span', String(counts[i]), 'tools-count')); panels[i].setAttribute('aria-labelledby', b.id);
      b.addEventListener('click', () => { toolsTab = i; applyTools(); });
      b.addEventListener('keydown', event => { const step = event.key === 'ArrowRight' ? 1 : event.key === 'ArrowLeft' ? -1 : 0; if (!step) return; event.preventDefault(); toolsTab = (toolsTab + step + titles.length) % titles.length; applyTools(); tabButtons[toolsTab].focus(); });
      tabs.append(b); return b;
    });
    function applyTools() {
      const query = search.value.trim().toLowerCase(); toolsQuery = search.value;
      tabButtons.forEach((b, i) => { const selected = i === toolsTab; b.setAttribute('aria-selected', String(selected)); b.tabIndex = selected ? 0 : -1; panels[i].hidden = !selected; });
      const panel = panels[toolsTab]; let visible = 0;
      for (const c of panel.querySelectorAll('.tool-card:not(.tool-card-notice)')) { const match = !query || c.textContent.toLowerCase().includes(query); c.hidden = !match; if (match) visible++; }
      for (const g of panel.querySelectorAll('.tools-group')) g.hidden = !!query && !g.querySelector('.tool-card:not([hidden])');
      empty.hidden = !query || visible > 0;
    }
    search.addEventListener('input', applyTools);
    target.append(tabs, search, ...panels, empty);
    applyTools();
  }
  function elicitationForm(schema, target) {
    const fields = [];
    for (const [key, spec] of Object.entries(schema.properties || {})) {
      const box = node('div', null, 'question'), label = node('label', spec.title || key);
      const type = Array.isArray(spec.type) ? spec.type.find(t => t !== 'null') : spec.type;
      const choices = spec.enum || spec.oneOf?.map(o => o.const);
      let field, read;
      if (type === 'object') {
        box.append(label); read = elicitationForm(spec, box);
      } else {
        if (choices) {
          field = node('select'); field.add(new Option(t('선택하세요'), ''));
          choices.forEach((value, i) => field.add(new Option(spec.enumNames?.[i] || spec.oneOf?.[i]?.title || String(value), String(i))));
          if (spec.default !== undefined) field.value = String(choices.indexOf(spec.default));
          read = () => field.value === '' ? undefined : choices[Number(field.value)];
        } else if (type === 'boolean') {
          field = node('input'); field.type = 'checkbox'; field.checked = !!spec.default; read = () => field.checked;
        } else if (type === 'array') {
          const values = spec.items?.enum;
          if (values) {
            field = node('select'); field.multiple = true; values.forEach((value, i) => field.add(new Option(spec.items.enumNames?.[i] || String(value), String(i))));
            for (const option of field.options) option.selected = (spec.default || []).includes(values[Number(option.value)]);
            read = () => [...field.selectedOptions].map(o => values[Number(o.value)]);
          } else {
            field = node('textarea'); field.placeholder = t('항목마다 한 줄씩 입력하세요'); field.value = (spec.default || []).join('\n');
            read = () => field.value.split('\n').filter(value => value.length > 0);
          }
        } else {
          field = node('input'); field.type = ['number', 'integer'].includes(type) ? 'number' : spec.format === 'email' ? 'email' : 'text';
          field.value = spec.default ?? ''; field.step = type === 'integer' ? '1' : 'any';
          if (spec.minimum !== undefined) field.min = spec.minimum;
          if (spec.maximum !== undefined) field.max = spec.maximum;
          if (spec.minLength !== undefined) field.minLength = spec.minLength;
          if (spec.maxLength !== undefined) field.maxLength = spec.maxLength;
          read = () => field.value === '' ? undefined : field.type === 'number' ? Number(field.value) : field.value;
        }
        field.required = (schema.required || []).includes(key) && type !== 'boolean';
        field.setAttribute('aria-label', spec.title || key); label.append(field); box.append(label);
      }
      if (spec.description) box.append(node('p', spec.description, 'muted'));
      target.append(box); fields.push({key, field, read});
    }
    return () => {
      const entries = [];
      for (const entry of fields) {
        if (entry.field && !entry.field.reportValidity()) throw new Error(t('입력 내용을 확인해 주세요.'));
        const value = entry.read(); if (value !== undefined) entries.push([entry.key, value]);
      }
      return Object.fromEntries(entries);
    };
  }
  function requestThread(req) { return String(req?.params?.threadId || ''); }
  function closeBackgroundRequest() {
    if (!displayedRequest) return;
    const req = requestQueue.get(displayedRequest), thread = requestThread(req);
    if (thread && thread !== state.threadId) {
      displayedRequest = null;
      if ($('request-dialog').open) close('request-dialog');
    }
  }
  function nextRequest() {
    closeBackgroundRequest();
    if (displayedRequest || !requestQueue.size) return;
    let entry;
    for (const candidate of requestQueue.entries()) {
      const thread = requestThread(candidate[1]);
      if (!thread || thread === state.threadId) { entry = candidate; break; }
    }
    if (!entry) return;
    const [key, req] = entry; displayedRequest = key;
    $('request-title').textContent = req.method.includes('requestUserInput') ? t('Codex 질문') : req.method.includes('requestApproval') ? t('작업 승인') : t('Codex 요청');
    $('request-reason').textContent = req.params.reason || req.params.message || req.method;
    $('request-detail').textContent = JSON.stringify(req.params, null, 2); $('request-fields').replaceChildren(); $('request-actions').replaceChildren();
    const complete = async result => { result = await result; await call('rpc.respond', {key, result}); requestQueue.delete(key); displayedRequest = null; close('request-dialog'); nextRequest(); };
    const add = (text, result, cls) => $('request-actions').append(button(text, () => complete(typeof result === 'function' ? result() : result), cls));
    if (req.method === 'item/commandExecution/requestApproval' || req.method === 'item/fileChange/requestApproval') {
      add(t('거절'), {decision: 'decline'}); add(t('이번 대화에 허용'), {decision: 'acceptForSession'}); add(t('허용'), {decision: 'accept'}, 'primary-button');
    } else if (req.method === 'item/permissions/requestApproval') {
      add(t('거절'), {permissions: {}, scope: 'turn'}); add(t('허용'), {permissions: req.params.permissions, scope: 'turn'}, 'primary-button');
    } else if (req.method === 'item/tool/requestUserInput') {
      const answers = [];
      for (const question of req.params.questions || []) {
        const wrap = node('div', null, 'question'), label = node('label', question.question), field = node('input'); field.type = question.isSecret ? 'password' : 'text'; field.setAttribute('aria-label', question.question); label.append(field); wrap.append(label);
        if (question.options?.length) { const select = node('select'); select.setAttribute('aria-label', question.header || question.question); select.add(new Option(t('선택 또는 직접 입력'), '')); for (const o of question.options) select.add(new Option(o.label + (o.description ? ' — ' + o.description : ''), o.label)); select.addEventListener('change', () => field.value = select.value); wrap.append(select); }
        answers.push([question.id, field]); $('request-fields').append(wrap);
      }
      add(t('답변 보내기'), () => ({answers: Object.fromEntries(answers.map(([id, field]) => [id, {answers: [field.value]}]))}), 'primary-button');
    } else if (req.method === 'mcpServer/elicitation/request') {
      add(t('취소'), {action: 'decline'});
      if (req.params.mode === 'url') {
        $('request-fields').append(button(t('연결 페이지 열기'), () => call('ui.externalBrowser', {url: req.params.url})));
        add(t('완료'), {action: 'accept'}, 'primary-button');
      } else {
        const read = elicitationForm(req.params.requestedSchema || {}, $('request-fields'));
        add(t('전송'), () => ({action: 'accept', content: read()}), 'primary-button');
      }
    } else {
      const field = node('textarea'); field.setAttribute('aria-label', t('프로토콜 응답 JSON')); field.value = '{}'; $('request-fields').append(node('p', t('확장 프로토콜 요청입니다. 응답 JSON을 입력할 수 있습니다.'), 'muted'), field);
      $('request-actions').append(button(t('작업 중지'), async () => { await call('chat.stop'); requestQueue.delete(key); displayedRequest = null; close('request-dialog'); nextRequest(); })); add(t('응답 전송'), () => JSON.parse(field.value), 'primary-button');
    }
    show('request-dialog');
  }
  reportsUi = window.MobileCodexReports?.({document, call, t, show, close});
  window.mobileCodexEvent = (name, data) => {
    if (name === 'reports.available') { reportsUi?.available(data); return; }
    if (name.startsWith('live.')) { liveUi?.event(name, data); return; }
    if (name.startsWith('agents.')) { agentUi?.event(name, data); return; }
    if (name === 'response') { const p = pending.get(data.id); if (p) { clearTimeout(p.timer); pending.delete(data.id); data.error ? p.reject(new Error(data.error)) : p.resolve(data.result || {}); } return; }
    if (name === 'state') render(data);
    else if (name === 'error') { if (!data.threadId || data.threadId === state.threadId) toast(data.message); }
    else if (name === 'notice') toast(data.message);
    else if (name === 'message.delta') {
      if (data.threadId && data.threadId !== state.threadId) return;
      if (reading?.afterId) C.appendDelta(reading.latest.messages, data.id, data.delta);
      else { C.appendDelta(state.messages, data.id, data.delta); drawMessages(); }
    }
    else if (name === 'tool') {
      if (data.threadId && data.threadId !== state.threadId) return;
      activityIcon = /read|list|search/.test(data.name) ? 'inspecting' : 'working'; drawStatusIcons();
      $('activity-text').textContent = [data.name.replace('mobile_', ''), data.path].filter(Boolean).join(' · ');
      workLog?.record(data);
    }
    else if (name === 'activity.step') workLog?.record(data);
    else if (name === 'files.changed' && (!data.threadId || data.threadId === state.threadId) && !$('file-panel').hidden) listFiles().catch(e => toast(e.message));
    else if (name === 'updates.changed') drawUpdates(data);
    else if (name === 'linux.changed') { state.linux = linuxStatus(data); linuxStatusError = ''; renderDevtools(); renderLinux(); }
    else if (name === 'voice.state') drawDictation(data);
    else if (name === 'voice.changed') recoverVoiceInput();
    else if (name === 'attachments.picked') acceptPickedAttachments(data, data.draftKey || '');
    else if (name === 'login.completed') {
      const currentId = login?.loginId, completedId = data.loginId;
      if (typeof currentId === 'string' && currentId.trim() && typeof completedId === 'string' && completedId.trim() && currentId !== completedId) return;
      if (data.success) {
        login = null; close('login-dialog'); toast(t('ChatGPT 계정을 연결했습니다.'));
      } else if ($('login-dialog').open) {
        $('login-help').textContent = data.error || t('로그인이 취소되었습니다. 다시 연결해 주세요.');
      }
    }
    else if (name === 'terminal.state') renderTerminal(data);
    else if (name === 'terminal.inputError' && data.id === terminalState.id && data.revision > terminalState.revision && terminalState.running && !terminalState.stopping) {
      terminalState.revision = data.revision;
      terminalState.inputError = data.reason;
      terminalControls();
    }
    else if (name === 'terminal.output' && data.id === terminalState.id && data.revision > terminalState.revision) {
      terminalState.revision = data.revision;
      terminalState.output = ((terminalState.output || '') + data.text).slice(-1000000);
      displayTerminalOutput(terminalState.output, false);
    }
    else if (name === 'server.request') { requestQueue.set(data.key, data); nextRequest(); }
    else if (name === 'server.resolved') { requestQueue.delete(data.key); if (displayedRequest === data.key) { displayedRequest = null; close('request-dialog'); } nextRequest(); }
    else if (name === 'viewport') { document.body.classList.toggle('keyboard-open', !!data.keyboardVisible); viewportChanged(); }
    else if (name === 'theme') document.documentElement.dataset.theme = data.theme === 'dark' ? 'dark' : 'light';
    else if (name === 'notification.open') { const resume = data.threadId ? call('chat.resume', {id:data.threadId}) : Promise.resolve(); resume.then(() => nextRequest()).catch(error => toast(error.message)); }
    else if (name === 'widget.open') {
      if (data.provider === 'claude' || data.provider === 'agy') {
        selectSettingsTab('account'); show('settings-dialog'); sidebar(false);
        document.querySelector('.provider-account[data-provider="' + data.provider + '"]')?.scrollIntoView({block:'start'});
        agentUi?.refreshProviders();
      } else openAccountSettings();
    }
    else if (name === 'notifications.changed') { window.refreshNotificationSettings?.(); }
    else if (name === 'back') window.mobileCodexBack();
  };
  reportsUi?.refresh();
  window.mobileCodexBack = () => {
    const roomDialog = document.querySelector('.room-dialog[open]');
    if (roomDialog) { roomDialog.close(); return true; }
    if (closeComposerAddMenu()) return true;
    if (textFind?.close()) return true;
    if (dictationState.phase !== 'idle') { call('voice.cancel').catch(error => toast(error.message)); return true; }
    const id = dialogs.at(-1);
    if (id) { dismiss(id); return true; }
    if (document.body.classList.contains('sidebar-open')) { sidebar(false); return true; }
    if (!$('file-panel').hidden) { setFilePanelOpen(false); return true; }
    saveDraft(); return false;
  };
  document.querySelectorAll('dialog').forEach(d => {
    let backdropPointer = null;
    const onBackdrop = e => {
      if (e.target !== d || dialogs.at(-1) !== d.id) return false;
      const rect = d.getBoundingClientRect();
      return e.clientX < rect.left || e.clientX > rect.right || e.clientY < rect.top || e.clientY > rect.bottom;
    };
    d.addEventListener('pointerdown', e => {
      backdropPointer = e.isPrimary !== false && e.button === 0 && onBackdrop(e) ? e.pointerId : null;
    });
    d.addEventListener('pointerup', e => {
      const outside = backdropPointer === e.pointerId && onBackdrop(e);
      backdropPointer = null;
      if (outside) dismiss(d.id);
    });
    d.addEventListener('pointercancel', () => { backdropPointer = null; });
    d.addEventListener('close', () => {
      backdropPointer = null;
      const i = dialogs.indexOf(d.id); if (i !== -1) dialogs.splice(i, 1);
      const actionClosing = projectMenuActionClosing;
      if (d.id === 'project-actions-dialog' && projectMenuFocus && !projectMenuActionClosing) {
        const trigger = projectMenuFocus;
        projectMenuFocus = null;
        if (matchMedia('(max-width:760px)').matches && !document.body.classList.contains('sidebar-open')) sidebar(true);
        const replacement = trigger.isConnected ? trigger : [...document.querySelectorAll('[data-project-menu-key]')].find(button => button.dataset.projectMenuKey === trigger.dataset.projectMenuKey);
        replacement?.focus({preventScroll:true});
      }
      if (d.id === 'project-actions-dialog') { projectMenuActionClosing = false; if (actionClosing) projectMenuFocus = null; }
    });
    d.addEventListener('cancel', e => { e.preventDefault(); dismiss(d.id); });
  });
  wireSheetGestures();
  document.querySelectorAll('[data-close]').forEach(b => b.addEventListener('click', () => dismiss(b.dataset.close)));
  document.querySelectorAll('.sidebar-toggle').forEach(b => b.addEventListener('click', () => { if (matchMedia('(max-width:760px)').matches) sidebar(!document.body.classList.contains('sidebar-open')); else document.body.classList.toggle('sidebar-collapsed'); }));
  document.querySelectorAll('[data-prompt]').forEach(b => b.addEventListener('click', () => {
    const prompt = $('prompt');
    const value = [prompt.value,b.dataset.prompt].filter(Boolean).join('\n\n');
    if (value.length > prompt.maxLength) return toast(t('초안이 너무 깁니다. 내용을 줄여 주세요.'));
    prompt.value = value; saveDraft(); sizeComposer(); updateSend(); prompt.focus();
  }));
  const sidebarSections = [
    ['toggle-projects', 'projects', '프로젝트 접기', '프로젝트 펼치기'],
    ['toggle-history', 'sessions', '일반 대화 접기', '일반 대화 펼치기'],
  ];
  const labelSidebarSection = (button, collapseLabel, expandLabel) =>
    button.setAttribute('aria-label', t(button.getAttribute('aria-expanded') === 'true' ? collapseLabel : expandLabel));
  for (const [buttonId, listId, collapseLabel, expandLabel] of sidebarSections) {
    const button = $(buttonId), list = $(listId);
    const key = 'sidebar-section-' + listId;
    const apply = expanded => {
      button.setAttribute('aria-expanded', String(expanded));
      labelSidebarSection(button, collapseLabel, expandLabel);
      list.hidden = !expanded;
    };
    apply(localStorage.getItem(key) !== 'collapsed');
    on(buttonId, () => { const expanded = button.getAttribute('aria-expanded') !== 'true'; apply(expanded); localStorage.setItem(key, expanded ? 'expanded' : 'collapsed'); });
  }
  on('scrim', () => sidebar(false)); on('new-chat', async () => newChat(''));
  on('add-project', addProject);
  ['choose-folder', 'composer-folder'].forEach(id => on(id, () => pickFolder()));
  $('project-link-dialog').addEventListener('close', () => {
    if (document.querySelector('dialog[open]')) return;
    const key = projectLinkReturnKey;
    const trigger = key ? [...document.querySelectorAll('[data-project-menu-key]')].find(b => b.dataset.projectMenuKey === key) : $('add-project');
    if (matchMedia('(max-width:760px)').matches && !document.body.classList.contains('sidebar-open')) sidebar(true);
    trigger?.focus({preventScroll:true});
  });
   const closeToolMenu = () => { if ($('tool-menu-dialog').open) close('tool-menu-dialog'); };
   on('show-activity', () => { closeToolMenu(); workLog?.open(); });
   on('open-activity', () => workLog?.open());
   setFilePanelOpen(false);
   ['files-toggle'].forEach(id => on(id, async () => { closeToolMenu(); setFilePanelOpen($('file-panel').hidden); sidebar(false); if (!$('file-panel').hidden) await listFiles(); }));
  on('file-close', () => setFilePanelOpen(false)); on('file-up', async () => { folder = C.parent(folder); await listFiles(); });
  on('file-name-mode', () => setFileSearchMode(false));
  on('file-text-mode', () => setFileSearchMode(true));
  on('file-search-stop', () => listFiles());
  const submitFileSearch = () => listFiles($('file-query').value.trim(), true);
  on('file-search-submit', submitFileSearch);
  $('file-query').addEventListener('keydown', event => {
    if (event.key !== 'Enter' || event.isComposing || event.keyCode === 229) return;
    event.preventDefault();
    submitFileSearch().catch(e => toast(e.message));
  });
  $('file-query').addEventListener('input', event => {
    fileSeq++; cancelFileSearch();
    if (event.isComposing) return;
    const refresh = () => listFiles().catch(e => toast(e.message));
    if (fileTextMode) refresh();
    else searchTimer = setTimeout(refresh, 300);
  });
  ['file-new', 'folder-new'].forEach(id => on(id, async () => { const context = fileContext(), destination = folder; const name = await fileInput(context, id === 'file-new' ? t('새 파일') : t('새 폴더'), t('이름을 입력하세요.')); if (name) await mutate(id === 'file-new' ? 'mobile_create' : 'mobile_mkdir', {path:C.join(destination, name), content:''}, context); }));
  on('show-changes', () => { closeToolMenu(); return loadChanges(); });
  $('changes-target').addEventListener('change', () => loadChanges(false,$('changes-target').value));
  on('changes-refresh', () => loadChanges(false,$('changes-target').value));
  on('changes-history', () => loadChanges(true)); on('change-restore', restoreChange);
  on('hunk-unstaged',()=>loadHunks('unstaged')); on('hunk-staged',()=>loadHunks('staged'));
  on('editor-save', saveEditor);
  on('editor-delete', async () => { const file = currentEditor(); await mutate('mobile_delete', {path:file.path}, file.context); if (openedFile === file) { fileDrafts.delete(fileDraftKey(file.context, file.path)); openedFile = null; close('editor-dialog'); } });
  on('editor-rename', () => relocateEditor('mobile_rename'));
  on('editor-move', () => relocateEditor('mobile_move'));
  on('input-confirm', () => { const r = inputResolve; inputResolve = null; const value = $('input-value').value; close('input-dialog'); if (r) r(value); });
  $('input-dialog').addEventListener('close', () => { if (inputResolve) { const r = inputResolve; inputResolve = null; r(null); } });
  on('input-value', e => { if (e.key === 'Enter' && !e.isComposing && e.keyCode !== 229) $('input-confirm').click(); }, 'keydown');
  on('chat-queue-details', () => { if (state.queuedMessages?.length) show('queue-dialog'); });
  $('queue-switch').addEventListener('click', () => $('chat-queue-run').click());
  $('chat-queue-run').addEventListener('click', async () => {
    if (queueSwitchPending) return;
    const action = state.queueArmed ? 'chat.queue.pause' : 'chat.queue.run', scope = queueScope();
    queueSwitchPending = true; renderChatQueue();
    try { await call(action, scope); }
    catch (error) { toast(error.message); }
    finally { queueSwitchPending = false; renderChatQueue(); }
  });
  $('queue-edit-dialog').addEventListener('close', () => { queueEdit = null; $('queue-edit-text').value = ''; });
  on('queue-edit-save', async () => {
    const target = queueEdit, text = $('queue-edit-text').value.trim();
    if (!target || !text) throw new Error(t('대기열에는 모델과 1~50,000자의 메시지가 필요합니다.'));
    if (target.expectedThreadId !== state.threadId || target.workspaceKey !== (state.workspace?.key || ''))
      throw new Error(t('대화가 바뀌었습니다. 현재 대화에서 다시 보내 주세요.'));
    $('queue-edit-save').disabled = true;
    try {
      await call('chat.queue.edit', {...target, text});
      if (target === queueEdit) close('queue-edit-dialog');
    } finally { $('queue-edit-save').disabled = false; }
  });
  on('queue-steer-now',()=>{queueSteerNow=true;$('composer').requestSubmit();});
  window.setInterval(updateCodexClock,1000);
  on('composer', async () => {
    const immediate=queueSteerNow;queueSteerNow=false;
    if (state.workspace?.selected && state.workspace.available === false) { toast(t('먼저 로컬 폴더를 연결해 주세요.')); return; }
    const value = $('prompt').value, text = value.trim();
    if ((!text && !draftContext.attachments.length) || sending || voiceStarting || voiceActive) return;
    if (!state.models.some(m => (m.model || m.id) === $('model').value)) { toast(t('모델 목록을 새로고침해 주세요.')); return; }
    const queueKey=JSON.stringify([state.threadId||'',state.workspace?.key||'',text,$('model').value,$('effort').value,!!draftOptions.fastMode,chatIconsEnabled]);
    const retryQueue=queueRequest?.key===queueKey;
    const queue=(groupBusy()||retryQueue)&&!immediate;
    if(immediate&&(!groupBusy()||!state.turnId||!state.agentRun?.active?.includes('codex'))){toast(t('진행 중인 Codex 작업이 없습니다.'));return;}
    if(queue&&(!text||queueHasContext())){toast(t('대기열은 텍스트 메시지만 지원합니다.'));return;}
    const steer=!!state.busy&&!!state.turnId&&!queue, expectedTurnId=state.turnId||'',expectedThreadId=state.threadId||'',workspaceKey=state.workspace?.key||'';
    if(queue&&queueRequest?.key!==queueKey)queueRequest={key:queueKey,id:window.crypto?.randomUUID?.()||Date.now().toString(36)+'-'+Math.random().toString(36).slice(2)};
    const submitted = {value, context:JSON.parse(JSON.stringify(draftContext)), consultAccount:draftConsultAccount, scopes:new Set([draftScope])}; sending = submitted;
    closeComposerAddMenu(false);
    saveDraft(); updateSend(); scrollLatest();
    try {
      await call(queue?'chat.queue.add':steer?'chat.steer':'chat.send',{text,expectedTurnId,expectedThreadId,workspaceKey,model:$('model').value,effort:$('effort').value,chatIconsEnabled,
        ...(queue?{queueId:queueRequest.id}:{}),...(immediate?{keepPeers:true}:{}),
        ...(!steer?{fastMode:!!fastTier()&&draftOptions.fastMode===true}:{}),
        attachments:submitted.context.attachments.map(x=>x.id),skills:submitted.context.skills,mentions:submitted.context.mentions});
      if(queue)queueRequest=null;
      // Keep text typed during the request, or drafts from a different conversation.
      if (submitted.scopes.has(draftScope) && $('prompt').value === value) {
        $('prompt').value = '';
        for (const type of ['attachments','mentions','skills']) {
          const sentIds = new Set(submitted.context[type].map(x => x.id || x.path));
          draftContext[type] = draftContext[type].filter(x => !sentIds.has(x.id || x.path));
        }
        renderDraftContext();
      }
      for (const scope of submitted.scopes) {
        try { if (localStorage.getItem(scope) === value) localStorage.removeItem(scope); const submittedContext = {attachments:submitted.context.attachments, mentions:submitted.context.mentions, skills:submitted.context.skills}; if (localStorage.getItem(contextScope(scope)) === JSON.stringify(submittedContext)) localStorage.removeItem(contextScope(scope)); if (submitted.context.consultPro) localStorage.removeItem(consultScope(scope, submitted.consultAccount)); } catch {}
      }
      if (submitted.context.consultPro && submitted.scopes.has(draftScope) && draftConsultAccount === submitted.consultAccount) { draftContext.consultPro = false; renderDraftContext(); }
      saveDraft();
    } catch(error) {
      // A definite rejection after the group finished leaves a normal draft.
      // Other errors keep the receipt key for a safe explicit retry.
      if(queue&&String(error.message).includes(t('그룹 작업이 종료되었습니다. 새 메시지로 보내 주세요.')))queueRequest=null;
      throw error;
    } finally { sending = null; sizeComposer(); }
  }, 'submit');
  // Physical keyboards: Ctrl/Cmd+Enter sends, Enter remains useful on touch keyboards.
  $('prompt').addEventListener('keydown', e => {
    if (!e.isComposing && e.keyCode !== 229 && !$('autocomplete').hidden && ['ArrowDown','ArrowUp','Enter','Escape'].includes(e.key)) {
      e.preventDefault();
      if (e.key === 'Escape') hideAutocomplete();
      else if (e.key === 'Enter') { const item = autocomplete.items[autocomplete.index]; if (item) Promise.resolve(chooseAutocomplete(item)).catch(error => toast(error.message)); }
      else if (autocomplete.items.length) { autocomplete.index = (autocomplete.index + (e.key === 'ArrowDown' ? 1 : -1) + autocomplete.items.length) % autocomplete.items.length; updateAutocompleteActive(); }
      return;
    }
    if (e.key === 'Enter' && (e.ctrlKey || e.metaKey) && !e.isComposing && e.keyCode !== 229) { e.preventDefault(); $('composer').requestSubmit(); }
  });
  let autocompleteTimer; $('prompt').addEventListener('input', () => { saveDraft(); sizeComposer(); clearTimeout(autocompleteTimer); hideAutocomplete(); if (/[@$]$/.test($('prompt').value.slice(0, $('prompt').selectionStart))) queryAutocomplete(); else autocompleteTimer = setTimeout(queryAutocomplete, 120); });
  $('prompt').addEventListener('focus', () => { if (following) frame(() => { if (following) scrollLatest(); }); });
  $('composer').addEventListener('focusin', updateComposerExpansion);
  $('composer').addEventListener('focusout', () => frame(updateComposerExpansion));
  $('composer').addEventListener('click', e => { if (!$('composer').classList.contains('composer-expanded') && !e.target.closest('button')) $('prompt').focus(); });
  $('prompt').addEventListener('click', () => queryAutocomplete());
  const topbarEl = document.querySelector('.topbar');
  function syncTopbarElevation() { topbarEl?.classList.toggle('scrolled', $('chat-scroll').scrollTop > 8); }
  $('chat-scroll').addEventListener('scroll', () => {
    const area = $('chat-scroll'), upward = area.scrollTop < historyView.top;
    historyView.top = area.scrollTop; following = !reading && area.scrollHeight - area.scrollTop - area.clientHeight < 80;
    $('jump-latest').hidden = !!reading || following || !state.messages.length;
    syncTopbarElevation();
    if (upward && area.scrollTop <= 160) loadEarlierMessages();
  }, {passive:true});
  $('chat-scroll').addEventListener('wheel', e => { if (e.deltaY < 0 && $('chat-scroll').scrollTop <= 160) { following = false; loadEarlierMessages(); } }, {passive:true});
  on('fast-mode', () => { if ($('fast-mode').disabled) return; draftOptions.fastMode = draftOptions.fastMode !== true; saveOptions(); updateFastButton(); });
  liveUi = window.MobileCodexLive?.create({call, getState:() => state,
    getOptions:() => ({model:$('model').value, effort:$('effort').value, fastMode:draftOptions.fastMode === true}),
    show, close, t, errorText, changed:() => { $('voice-input').disabled = !!liveUi?.active() || voiceStarting || voiceActive; }});
  on('voice-input', startVoiceInput);
  on('dictation-done', () => call('voice.stop'));
  on('dictation-cancel', () => call('voice.cancel'));
  on('exit-reading', scrollLatest);
  on('load-newer', loadNewerMessages);
  on('jump-latest', () => {
    const area = $('chat-scroll');
    if (matchMedia('(prefers-reduced-motion: reduce)').matches || typeof area.scrollTo !== 'function') scrollLatest();
    else area.scrollTo({top: area.scrollHeight, behavior: 'smooth'});
  });
  on('composer-options', () => {
    optionsSummary(); showModelPanel(false, false); show('model-picker');
    $('composer-options').setAttribute('aria-expanded', 'true');
    updateComposerExpansion(); sizeModelPicker(); $('model-picker-model').focus({preventScroll:true});
    refreshPickerModels();
  });
  on('model-picker-model', () => { showModelPanel(true); refreshPickerModels(); });
  on('model-picker-back', () => showModelPanel(false));
  on('model-picker-permissions', () => { close('model-picker'); show('options-dialog'); });
  on('effort-slider', previewReasoning, 'input');
  on('effort-slider', () => {
    const option = [...$('effort').options].filter(option => option.value)[Number($('effort-slider').value)];
    if (option) { $('effort').value = option.value; $('effort').dispatchEvent(new Event('change')); }
  }, 'change');
  $('model-picker').addEventListener('close', () => { $('composer-options').setAttribute('aria-expanded', 'false'); updateComposerExpansion(); });
  if (window.ResizeObserver) {
    const pickerObserver = new ResizeObserver(sizeModelPicker);
    ['reasoning-panel', 'model-panel', 'composer'].forEach(id => pickerObserver.observe($(id)));
  }
  on('image-save', () => openedImage && call('images.export', {id:openedImage.id, name:openedImage.name}));
  on('image-zoom', () => { const zoomed = $('image-stage').classList.toggle('zoomed'); $('image-zoom').setAttribute('aria-pressed', String(zoomed)); });
  on('image-prev', () => changeImage(-1)); on('image-next', () => changeImage(1));
  let imageTouch = null;
  $('image-stage').addEventListener('touchstart', e => { imageTouch = e.touches.length === 1 ? {x:e.touches[0].clientX,y:e.touches[0].clientY,time:Date.now()} : null; }, {passive:true});
  $('image-stage').addEventListener('touchend', e => {
    if (imageTouch && !$('image-stage').classList.contains('zoomed') && e.changedTouches.length === 1) {
      const dx = e.changedTouches[0].clientX - imageTouch.x, dy = e.changedTouches[0].clientY - imageTouch.y;
      if (Math.abs(dx) > 60 && Math.abs(dx) > Math.abs(dy) * 1.5 && Date.now() - imageTouch.time < 800) changeImage(dx < 0 ? 1 : -1);
    }
    imageTouch = null;
  }, {passive:true});
  $('image-stage').addEventListener('touchcancel', () => imageTouch = null, {passive:true});
  on('stop', () => call('chat.stop')); on('model', () => { efforts(); syncPermissionControls(state.permissions, !!state.busy || !!state.proBusy); syncApprovalControl(!!state.busy || !!state.proBusy); saveOptions(); updateSend(); renderModelList(); }, 'change'); on('effort', () => { optionsSummary(); saveOptions(); }, 'change');
  $('add-attachment').addEventListener('click', () => { if (!closeComposerAddMenu()) openComposerAddMenu(); });
  // Focusing the compact plus before pointerup moves it to the expanded row.
  // Keep its target still until the click opens and focuses the menu.
  $('add-attachment').addEventListener('pointerdown', e => { if (e.button === 0) e.preventDefault(); });
  on('composer-attach', () => { closeComposerAddMenu(false); return chooseAttachment(); });
  $('add-attachment').addEventListener('keydown', e => { if (e.key === 'ArrowDown' || e.key === 'ArrowUp') { e.preventDefault(); openComposerAddMenu(e.key === 'ArrowUp'); } });
  $('composer-add-menu').addEventListener('keydown', e => {
    const choices = [...$('composer-add-menu').querySelectorAll('button:not(:disabled)')], current = choices.indexOf(document.activeElement);
    if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); closeComposerAddMenu(); }
    else if (e.key === 'Tab') closeComposerAddMenu(false);
    else if (['ArrowDown','ArrowUp','Home','End'].includes(e.key)) { e.preventDefault(); const index = e.key === 'Home' ? 0 : e.key === 'End' ? choices.length - 1 : (current + (e.key === 'ArrowDown' ? 1 : -1) + choices.length) % choices.length; choices[index]?.focus(); }
    else if ((e.key === 'Enter' || e.key === ' ') && choices.includes(e.target)) { e.preventDefault(); e.target.click(); }
  });
  document.addEventListener('pointerdown', e => { if (!e.target.closest('.composer-add-wrap')) closeComposerAddMenu(false); });
  document.addEventListener('focusin', e => { if (!e.target.closest('.composer-add-wrap')) closeComposerAddMenu(false); });
  on('permissions', () => setPermissionMode($('permissions').value), 'change');
  on('approval-mode', () => setApprovalMode($('approval-mode').value), 'change');
  document.querySelectorAll('input[name="permission"]').forEach(r => r.addEventListener('change', () => setPermissionMode(r.value).catch(error => toast(error.message))));
  ensureCharacterPackUi(); ensureNotificationSettings();
  selectSettingsTab('general');
  on('connect', () => startLogin(false)); on('account-button', openAccountSettings); on('settings', () => { ensureCharacterPackUi(); ensureNotificationSettings(); show('settings-dialog'); sidebar(false); if (document.querySelector('[data-settings-tab="account"].active')) agentUi?.refreshProviders(); if (!characterState.folderConfigured && characterState.packs.length <= 1) loadCharacterPacks(); });
  document.querySelectorAll('[data-settings-tab]').forEach(tab => tab.addEventListener('click', () => {
    const selected = tab.dataset.settingsTab; selectSettingsTab(selected);
    if (selected === 'personal' && !instructionsLoaded) loadInstructions();
    if (selected === 'account') loadUsage();
    if (selected === 'tools') refreshLinuxStatus();
    if (selected === 'updates') loadUpdates();
  }));
  on('device-code', async () => { if (login) { await call('ui.copyCode', {code: login.userCode}); toast(t('코드를 복사했습니다.')); } });
  on('open-login', () => login && call('ui.loginBrowser', {url: login.verificationUrl}));
  $('login-dialog').addEventListener('close', () => { if (login?.loginId) call('auth.cancel', {loginId: login.loginId}).catch(() => {}); login = null; });
  on('account-add', () => startLogin(true));
  on('restart', async () => { await call('runtime.stop'); await call('runtime.start'); }); on('engine-stop', () => call('runtime.stop')); on('logout', async () => { if (!C.isLoggedIn(state.account)) return startLogin(false); if (!confirm(t('현재 계정을 이 기기에서 로그아웃할까요?'))) return; await call('auth.logout'); });
  on('usage-refresh', loadUsage);
  ['check','download','cancel','clear','permission','install'].forEach(action => on('update-' + action, () => updateAction(action)));
  $('update-repository').addEventListener('input', () => { updateSourceDirty = true; drawUpdates(updateState); });
  $('update-prereleases').addEventListener('change', () => { updateSourceDirty = true; drawUpdates(updateState); });
  ensureTextSizeSettings();
  $('language').value = L.choice();
  on('language', async () => {
    const choice = $('language').value;
    try { await call('ui.locale', {language:choice}); } catch (error) { $('language').value = L.choice(); throw error; }
    saveDraft(); saveOptions(); L.set(choice);
    for (const [buttonId, , collapseLabel, expandLabel] of sidebarSections) labelSidebarSection($(buttonId), collapseLabel, expandLabel);
    agentUi?.localize();
    codeReview?.localize();
    textFind?.localize();
    showInstalledNotes();
    const searchLabel = fileTextMode ? t('파일 내용 검색') : t('파일 이름 또는 경로');
    $('file-query').placeholder = searchLabel;
    $('file-query').setAttribute('aria-label',searchLabel);
    const sizeRow = $('text-size').closest('.text-size-row');
    sizeRow.querySelector('strong').textContent = t('글자 크기');
    sizeRow.querySelector('small').textContent = t('폰과 태블릿의 앱 화면에 적용됩니다.');
    $('text-size').setAttribute('aria-label', t('글자 크기')); $('text-size').options[0].textContent = t('기본 · 100%');
    modelKey = ''; render(await call('state')); renderDraftContext(); drawDictation(dictationState); await loadUpdates();
    if (!$('file-panel').hidden) await listFiles();
    if ($('tools-dialog').open) await loadTools(false);
  }, 'change');
  on('chat-icons-toggle', setChatIcons, 'change');
  $('chat-icons-toggle').checked = chatIconsEnabled; drawStatusIcons(); syncChatIcons();
  on('instructions-reload', loadInstructions); on('instructions-save', saveInstructions);
  on('peer-instructions-reload',()=>loadPeerInstructions($('peer-instructions-provider').value));
  on('peer-instructions-provider',()=>loadPeerInstructions($('peer-instructions-provider').value),'change');
  on('peer-instructions-save',savePeerInstructions);
  on('provider-model-refresh',()=>agentUi?.refreshProviders(true));
  on('local-model-discover',async()=>{
    const baseUrl=$('local-model-url').value.trim();const result=await call('agents.local.models',{baseUrl});
    if($('local-model-url').value.trim()!==baseUrl)return;
    $('local-model-options').replaceChildren(...(result.models||[]).map(id=>{const o=node('option');o.value=id;return o;}));
    $('local-model-status').textContent=t('모델 {count}개 확인',{count:result.models?.length||0});
  });
  on('local-model-add',async()=>{
    await call('settings.local.add',{baseUrl:$('local-model-url').value,model:$('local-model-id').value,label:$('local-model-label').value});
    $('local-model-id').value='';$('local-model-label').value='';$('local-model-status').textContent=t('로컬 모델을 등록했습니다.');
  });
  on('quota-delegation-save',async()=>{
    const enabled=$('quota-delegation-enabled').checked,threshold=Number($('quota-delegation-threshold').value);
    if(!Number.isInteger(threshold)||threshold<1||threshold>50)throw new Error(t('자동 위임 기준은 1~50% 사이여야 합니다.'));
    await call('settings.delegation.save',{enabled,threshold});
    toast(t('자동 위임 설정을 저장했습니다.'));
    if(enabled){agentUi?.refreshProviders(true);if(state.ready)call('rpc',{method:'account/rateLimits/read',params:{}}).catch(()=>{});}
  });
  on('widget-enabled',async()=>{const enabled=$('widget-enabled').checked;try{await call('settings.widgets.set',{enabled});}catch(error){$('widget-enabled').checked=state.widgetsEnabled!==false;throw error;}},'change');
  $('settings-dialog').addEventListener('cancel', event => { event.preventDefault(); dismiss('settings-dialog'); });
  on('storage-access', () => call('ui.storageAccess')); on('theme', setTheme, 'change');
  on('devtools-check', checkDevtools);
  on('floating-chat', () => call('ui.floatingChat')); on('phone-settings', () => call('ui.phoneSettings')); on('phone-enable', enablePhone);
  on('phone-disable', stopPhone); on('phone-stop-banner', stopPhone);
  on('delegation-enable', enableDelegation); on('delegation-disable', disableDelegation);
  ['edit-config', 'tools-config'].forEach(id => on(id, config)); on('config-save', async () => { await call('config.save', {content: $('config-editor').value}); configOriginal = $('config-editor').value; await call('runtime.start'); close('config-dialog'); toast(t('설정을 적용했습니다.')); });
  function terminalControls() {
    const running = terminalState.running, input = $('terminal-command');
    const inputFailed = running && !!terminalState.inputError;
    $('terminal-submit').textContent = t(running ? '입력 전송' : '실행');
    $('terminal-submit').disabled = terminalSending || terminalState.stopping || inputFailed;
    $('terminal-stop').disabled = !running || terminalState.stopping;
    input.disabled = terminalSending || terminalState.stopping || inputFailed;
    input.type = running ? 'password' : 'text';
    input.placeholder = t(running ? '입력 후 전송 · 빈 입력은 Enter' : '명령 입력');
    input.setAttribute('aria-label', t(running ? '프로그램 입력' : '셸 명령'));
    if (inputFailed && !terminalState.stopping) $('terminal-status').textContent = t('터미널에 입력을 보내지 못했습니다.');
  }
  function displayTerminalOutput(text, reset) {
    if (textFind) return textFind.output(text, reset);
    $('terminal-output').textContent = text;
    $('terminal-output').scrollTop = $('terminal-output').scrollHeight;
  }
  function renderTerminal(value) {
    if (typeof value.revision !== 'number' || value.revision < terminalState.revision) return;
    if (value.id !== terminalState.id || value.running !== terminalState.running) $('terminal-command').value = '';
    const changedSession = value.id !== terminalState.id;
    terminalState = {...value};
    displayTerminalOutput((value.output || '') + (value.exitCode == null ? '' : t('\n[종료 코드 ') + value.exitCode + ']\n'), changedSession);
    $('terminal-status').textContent = t(value.stopping ? '중지하는 중…' : value.running ? '실행 중인 프로그램에 입력을 보냅니다.' : '');
    terminalControls();
  }
  on('show-recovery', () => { closeToolMenu(); return recovery(); });
  on('show-terminal', async () => { closeToolMenu(); show('terminal-dialog'); sidebar(false); renderTerminal(await call('terminal.state')); });
  on('terminal-stop', async () => { renderTerminal(await call('terminal.stop', {id:terminalState.id})); });
  on('terminal-form', async e => {
    e.preventDefault();
    if (terminalSending || terminalState.stopping || (terminalState.running && terminalState.inputError)) return;
    const text = $('terminal-command').value, session = {...terminalState};
    if (!session.running && !text.trim()) return;
    terminalSending = true; terminalControls();
    try {
      if (session.running) {
        const result = await call('terminal.input', {id:session.id, text});
        if (terminalState.id !== session.id || !terminalState.running || terminalState.stopping) return;
        if (result.ok === false) {
          if (result.reason === 'input_closed') {
            terminalState.inputError = result.reason;
            if (result.revision > terminalState.revision) terminalState.revision = result.revision;
          }
          throw new Error(t(result.reason === 'input_queue_full' ? '터미널 입력 대기열이 가득 찼습니다. 잠시 후 다시 보내 주세요.' : '터미널에 입력을 보내지 못했습니다.'));
        }
        if (terminalState.inputError) return;
        $('terminal-status').textContent = t('입력을 전송했습니다.');
      } else renderTerminal(await call('terminal.run', {command:text}));
      $('terminal-command').value = '';
    } catch (error) {
      // A stale reply must never be retried as a fresh shell command.
      try { const current = await call('terminal.state'); renderTerminal(current); } catch {}
      if (terminalState.id === session.id && !terminalState.stopping) $('terminal-status').textContent = errorText(error.message);
    } finally { terminalSending = false; terminalControls(); $('terminal-command').focus(); }
  }, 'submit');
  on('show-tools', () => show('tool-menu-dialog')); on('show-tools-panel', () => { closeToolMenu(); return loadTools(false); }); on('refresh-tools', () => loadTools(true));
  on('marketplace-add', async () => { const source = await input(t('마켓플레이스 추가'), t('Git URL 또는 기기의 로컬 경로')); if (source) { const result = await rpc('marketplace/add', {source}); toast(result.marketplaceName + t(' 추가 완료')); await loadTools(); } });
  on('skill-import', async () => { const r = await call('skills.import'); if (!r.cancelled) { toast(t('스킬 폴더를 가져왔습니다.')); await loadTools(); } });
  $('request-dialog').addEventListener('cancel', e => e.preventDefault());
  const savedTheme = localStorage.getItem('theme');
  const selectedTheme = Array.from($('theme').querySelectorAll('input')).find(input => input.value === savedTheme);
  if (selectedTheme) selectedTheme.checked = true;
  setTheme();
  matchMedia('(prefers-color-scheme: dark)').addEventListener('change', setTheme);
  window.addEventListener('resize', viewportChanged);
  window.visualViewport?.addEventListener('resize', viewportChanged);
  window.addEventListener('pagehide', saveDraft);
  document.addEventListener('visibilitychange', () => { if (document.hidden) saveDraft(); else recoverVoiceInput(); });
  let edgeSwipe = null;
  document.addEventListener('touchstart', e => {
    if (e.touches.length !== 1 || dialogs.length || !matchMedia('(max-width:760px)').matches) { edgeSwipe = null; return; }
    if (e.target.closest('pre, .table-wrap, input[type="range"]')) { edgeSwipe = null; return; }
    const t0 = e.touches[0], open = document.body.classList.contains('sidebar-open');
    if ((!open && t0.clientX <= 28) || open) edgeSwipe = {x: t0.clientX, y: t0.clientY, open, time: Date.now()};
    else edgeSwipe = null;
  }, {passive:true});
  document.addEventListener('touchend', e => {
    if (!edgeSwipe || e.changedTouches.length !== 1) { edgeSwipe = null; return; }
    const t1 = e.changedTouches[0], dx = t1.clientX - edgeSwipe.x, dy = t1.clientY - edgeSwipe.y, dt = Date.now() - edgeSwipe.time;
    const gesture = edgeSwipe; edgeSwipe = null;
    if (dt > 550 || Math.abs(dx) < 48 || Math.abs(dx) < Math.abs(dy) * 1.4) return;
    if (!gesture.open && dx > 0) sidebar(true);
    else if (gesture.open && dx < 0) sidebar(false);
  }, {passive:true});
  document.addEventListener('touchcancel', () => { edgeSwipe = null; }, {passive:true});
  document.addEventListener('keydown', e => {
    if (textFind?.keydown(e)) return;
    if (dialogs.at(-1) === 'image-dialog' && !$('image-stage').classList.contains('zoomed') && (e.key === 'ArrowLeft' || e.key === 'ArrowRight')) { e.preventDefault(); changeImage(e.key === 'ArrowRight' ? 1 : -1); }
    if (e.key === 'Escape' && !dialogs.length) window.mobileCodexBack();
    const editing = /^(INPUT|TEXTAREA|SELECT)$/.test(document.activeElement?.tagName || '') || document.activeElement?.isContentEditable;
    if (!dialogs.length && !e.isComposing && e.keyCode !== 229) {
      if (library && (e.ctrlKey || e.metaKey) && !e.altKey && !e.shiftKey && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        if (!e.repeat) library.open();
        return;
      }
      if ((e.ctrlKey || e.metaKey) && !e.altKey && !e.shiftKey && e.key.toLowerCase() === 'b') {
        e.preventDefault();
        if (!e.repeat) {
          if (matchMedia('(max-width:760px)').matches) sidebar(!document.body.classList.contains('sidebar-open'));
          else document.body.classList.toggle('sidebar-collapsed');
        }
        return;
      }
      if ((e.ctrlKey || e.metaKey) && !e.altKey && e.shiftKey && e.key.toLowerCase() === 'o') {
        e.preventDefault();
        if (!e.repeat) newChat('');
        return;
      }
      if (!editing && !e.ctrlKey && !e.metaKey && !e.altKey && e.key === '/') {
        e.preventDefault(); $('prompt').focus(); return;
      }
    }
    if (e.key !== 'Tab' || !document.body.classList.contains('sidebar-open')) return;
    const controls = [...$('sidebar').querySelectorAll('button:not(:disabled)')], first = controls[0], last = controls.at(-1);
    if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
    else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
  });
  const resetCreditPanel = $('reset-credits');
  codeReview = window.MobileCodeReview?.create({$, t, node, icon, button});
  workLog = window.MobileCodexWorkLog?.create({$, t, getState:() => state, node, icon, button, show, call, navigate:navigateToResult});
  textFind = window.MobileCodexTextFind?.create({$, t, node, icon, getDialog:() => dialogs.at(-1)});
  library = window.MobileCodexLibrary?.create({$, t, call, getState:() => state, node, icon, button, show, close, input,
    toast, errorText, navigate:navigateToResult, appendDraft:appendQuote});
  agentUi = window.MobileCodexAgents?.init({call, getState:()=>state, toast, show, close, closeAddMenu:()=>closeComposerAddMenu(false), closeFilePanel:()=>setFilePanelOpen(false), openAccounts:openAccountSettings, usageGauge, usageTime, getCharacters:()=>characterState, characterIcon, agentAvatar, openLinuxSettings:()=>{ensureLinuxUi();selectSettingsTab('tools');show('settings-dialog');refreshLinuxStatus();$('linux-environment-card')?.scrollIntoView({block:'start'});}});
  $('usage-limits').after(resetCreditPanel);
  viewportChanged();
  call('state').then(async initial => { render(initial); loadCharacterPacks(); recoverVoiceInput(); loadUpdates(); try { acceptPickedAttachments(await call('attachments.recover'), ''); } catch {} }).catch(e => toast(e.message));
})();
