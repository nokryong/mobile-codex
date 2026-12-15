/* Local history, bookmarks and explicit draft reuse. All model text stays in text nodes. */
(() => {
  'use strict';

  function create({$, t, call, getState, node, icon, button, show, close, input, toast, errorText, navigate, appendDraft}) {
    const dialog = $('library-dialog'), field = $('library-query'), scope = $('library-scope');
    const results = $('library-results'), status = $('library-status');
    const modes = [...dialog.querySelectorAll('[data-library-mode]')];
    let mode = 'all', epoch = 0, timer, composing = false, origin, restoreTop = 0, shown = 0;
    const sessions = () => new Map((getState().sessions || []).map(s => [s.id, s]));
    const projectOf = (key, state = getState()) => (state.projects || []).find(p => (p.workspaceKeys || [p.key]).includes(key));
    const name = session => session.title || t('제목 없는 대화');
    const current = id => dialog.open && epoch === id;
    const activeMode = () => {
      for (const tab of modes) tab.setAttribute('aria-pressed', String(tab.dataset.libraryMode === mode));
      scope.querySelector('[value="project"]').disabled = !origin.workspace;
      scope.querySelector('[value="thread"]').disabled = !origin.thread || mode === 'archive';
      if (scope.selectedOptions[0]?.disabled) scope.value = 'all';
    };
    function open({resume = false, thread = '', pending = false} = {}) {
      const state = getState();
      if (!resume || !origin) {
        origin = {thread:thread || state.threadId, workspace:state.workspace?.key || ''};
        field.value = '';
        mode = pending ? 'pending' : 'all';
        scope.value = thread ? 'thread' : 'all';
        restoreTop = 0;
      }
      activeMode();
      show('library-dialog');
      if (resume) results.focus({preventScroll:true});
      else field.focus({preventScroll:true});
      schedule(0, resume);
    }
    function schedule(delay = 0, preserve = false) {
      const id = ++epoch;
      clearTimeout(timer);
      if (!preserve) { restoreTop = 0; shown = 0; }
      results.replaceChildren();
      status.textContent = t('검색 중…');
      results.setAttribute('aria-busy', 'true');
      const args = {mode, query:field.value.trim()};
      if (scope.value === 'thread') args.threadId = origin.thread;
      if (scope.value === 'project') {
        const project = projectOf(origin.workspace);
        args.workspaceKeys = project?.workspaceKeys || [origin.workspace];
      }
      timer = setTimeout(() => fetchPage(id, args, preserve ? shown : 0), delay);
    }
    function highlight(host, text, query) {
      if (!query) { host.textContent = text; return; }
      const at = text.toLowerCase().indexOf(query.toLowerCase());
      if (at < 0) { host.textContent = text; return; }
      host.append(text.slice(0, at), node('mark', text.slice(at, at + query.length)), text.slice(at + query.length));
    }
    async function openHit(hit, id) {
      if (!current(id)) return;
      if (mode === 'archive') {
        await call('chat.archive', {id:hit.threadId, enabled:false});
        if (!current(id)) return;
        toast(t('대화를 보관함에서 꺼냈습니다.'));
        schedule();
        return;
      }
      restoreTop = results.scrollTop;
      await navigate(hit, () => current(id));
    }
    const bookmark = (hit, enabled, note) => call('chat.bookmark', {
      id:hit.threadId, messageId:hit.messageId, enabled, expectedNote:hit.note || '', note
    });
    function resultRow(session, hit, args, id) {
      const card = node('div', null, 'library-card');
      const openButton = button('', () => openHit(hit, id), 'library-hit');
      const label = node('span', null, 'library-title');
      if (session.pinned) label.append(icon('pin'));
      const title = node('strong');
      highlight(title, name(session), args.query);
      label.append(title);
      openButton.append(label);
      const details = [projectOf(session.workspaceKey)?.name || t('일반 대화'), hit.speaker];
      if (hit.createdAt > 0) details.push(new Date(hit.createdAt).toLocaleDateString(document.documentElement.lang));
      if (hit.pending && mode !== 'pending') details.push(t('할 일'));
      openButton.append(node('span', details.filter(Boolean).join(' · '), 'library-detail'));
      if (hit.snippet) {
        const snippet = node('span', null, 'library-excerpt');
        highlight(snippet, hit.snippet, args.query);
        openButton.append(snippet);
      }
      if (hit.note) {
        const note = node('span', null, 'library-note');
        highlight(note, hit.note, args.query);
        openButton.append(note);
      }
      if (mode === 'archive') {
        const restore = node('span', t('보관함에서 꺼내기'), 'library-restore');
        restore.prepend(icon('archive'));
        openButton.append(restore);
      }
      card.append(openButton);
      if (mode === 'saved' || mode === 'pending') {
        const controls = node('div', null, 'library-tools');
        const todo = button(hit.pending ? t('완료 표시') : t('할 일 추가'), async () => {
          if (!current(id)) return;
          await call('chat.followUp', {id:hit.threadId, messageId:hit.messageId, enabled:!hit.pending});
          if (!current(id)) return;
          toast(hit.pending ? t('완료했습니다. 책갈피와 메모는 저장됨에 남아 있어요.') : t('할 일에 추가했습니다.'));
          restoreTop = results.scrollTop;
          schedule(0, true);
        }, 'library-control library-todo');
        controls.append(todo);
        controls.append(button(hit.note ? t('메모 편집') : t('메모 추가'), async () => {
          if (!current(id)) return;
          const note = await input(t('저장한 메시지 메모'), t('이 기기에만 저장하며 에이전트에게 자동으로 보내지 않습니다. 최대 500자까지 입력하세요.'), hit.note || '');
          if (!current(id) || note === null || note === hit.note) return;
          if (note.length > 500) throw new Error(t('메모는 500자까지 입력할 수 있습니다.'));
          await bookmark(hit, true, note);
          if (current(id)) { restoreTop = results.scrollTop; schedule(0, true); }
        }, 'library-control'));
        if (hit.note) controls.append(button(t('메모 인용'), () => {
          if (!current(id)) return;
          if (appendDraft(hit.note, t('저장한 메모'))) close('library-dialog');
        }, 'library-control'));
        controls.append(button(t('저장 해제'), async () => {
          if (!current(id) || ((hit.note || hit.pending) && !confirm(t('저장을 해제하면 메모와 할 일 표시가 사라집니다. 계속할까요?')))) return;
          await bookmark(hit, false);
          if (current(id)) { restoreTop = results.scrollTop; schedule(0, true); }
        }, 'library-control'));
        card.append(controls);
      }
      return card;
    }

    async function fetchPage(id, args, restoreCount = 0) {
      if (!current(id)) return;
      results.querySelector('.library-more')?.remove();
      status.textContent = t('검색 중…');
      results.setAttribute('aria-busy', 'true');
      try {
        let page;
        do {
          page = await call('chat.search', args);
          if (!current(id)) return;
          const byId = sessions();
          for (const hit of page.hits || []) {
            const session = byId.get(hit.threadId);
            if (!session || !!session.archived !== (mode === 'archive')) continue;
            results.append(resultRow(session, hit, args, id));
          }
          args = {...args, cursor:page.cursor};
          // Rebuild only the pages the user had already opened before jumping to a message.
        } while (page.cursor && (!page.hits?.length || results.childElementCount < restoreCount));
        const count = results.querySelectorAll('.library-card').length;
        shown = count;
        status.textContent = page.cursor ? t('{count}개 이상', {count}) : count === 1 ? t('1개') : t('{count}개', {count});
        if (page.cursor) results.append(button(t('결과 더 보기'), () => fetchPage(id, args), 'secondary-button library-more'));
        if (!count && !page.cursor) {
          const empty = args.query ? t('검색 결과가 없습니다.') : mode === 'saved'
            ? t('메시지 아래의 책갈피를 누르면 여기에서 메모를 남기고 다시 찾을 수 있어요.')
            : mode === 'pending' ? t('남은 할 일이 없습니다. 저장됨에서 메시지를 할 일로 추가할 수 있어요.')
            : mode === 'archive' ? t('보관한 대화가 없습니다.') : t('대화를 시작하면 여기에 표시됩니다.');
          results.append(node('p', empty, 'library-empty'));
        }
        if (restoreTop) { results.scrollTop = restoreTop; restoreTop = 0; }
      } catch (error) {
        if (!current(id)) return;
        status.textContent = '';
        results.append(node('p', errorText(error), 'library-empty'),
          button(t('다시 시도'), () => schedule(), 'secondary-button library-more'));
      } finally {
        if (current(id)) results.setAttribute('aria-busy', 'false');
      }
    }

    function iconAction(label, action, symbol, cls) {
      const control = button('', action, 'library-action ' + cls);
      control.title = label;
      control.setAttribute('aria-label', label);
      control.append(icon(symbol));
      return control;
    }
    function messageActions(actions, message, threadId, saved) {
      if (!actions.querySelector('.message-quote')) {
        const speaker = message.role === 'user' ? t('사용자') : message.agentName || message.agent || getState().codexName || 'Codex';
        actions.append(iconAction(t('인용 답장'), () => {
          if (threadId === getState().threadId) appendDraft(message.text, speaker);
        }, 'reply', 'message-quote'));
        const mark = iconAction(t('메시지 저장'), async () => {
          if (threadId !== getState().threadId) return;
          const enable = !getState().savedMessageIds?.includes(message.id);
          if (!enable && !confirm(t('저장을 해제하면 메모와 할 일 표시가 사라집니다. 계속할까요?'))) return;
          await call('chat.bookmark', {id:threadId, messageId:message.id, enabled:enable});
          toast(enable ? t('저장했습니다. 대화 검색의 저장됨에서 메모를 남길 수 있어요.') : t('저장을 해제했습니다.'));
        }, 'bookmark', 'message-bookmark');
        actions.append(mark);
      }
      const mark = actions.querySelector('.message-bookmark');
      mark.title = saved ? t('저장 해제') : t('메시지 저장');
      mark.setAttribute('aria-label', mark.title);
      mark.setAttribute('aria-pressed', String(saved));
    }
    function sessionActions(session, action) {
      const items = [
        action(t('이 대화에서 검색'), () => open({thread:session.id})),
        action(session.pinned ? t('고정 해제') : t('상단에 고정'), () => call('chat.pin', {id:session.id, enabled:!session.pinned})),
        action(t('Markdown으로 내보내기'), async () => {
          if (confirm(t('전체 대화 본문과 첨부 파일 이름을 저장합니다. 민감한 정보가 포함될 수 있으니 저장 위치를 확인해 주세요.')))
            await call('ui.chat.export', {id:session.id});
        }),
        action(t('대화 보관'), async () => {
          await call('chat.archive', {id:session.id, enabled:true});
          toast(t('보관했습니다. 대화 검색의 보관함에서 다시 꺼낼 수 있어요.'));
        })
      ];
      items.at(-1).disabled = !!session.busy || !!session.approvalPending || getState().live?.threadId === session.id;
      return items;
    }
    for (const tab of modes) tab.addEventListener('click', () => {
      mode = tab.dataset.libraryMode;
      activeMode();
      schedule();
    });
    field.addEventListener('compositionstart', () => { composing = true; ++epoch; clearTimeout(timer); });
    field.addEventListener('compositionend', () => { composing = false; schedule(160); });
    field.addEventListener('input', e => { if (!composing && !e.isComposing) schedule(160); });
    field.addEventListener('keydown', e => {
      if (e.isComposing || composing || e.keyCode === 229) return;
      if (e.key === 'Enter') { e.preventDefault(); schedule(); }
      if (e.key === 'ArrowDown') { e.preventDefault(); results.querySelector('.library-hit')?.focus(); }
    });
    scope.addEventListener('change', () => schedule());
    dialog.addEventListener('close', () => { ++epoch; clearTimeout(timer); composing = false; results.replaceChildren(); });
    $('search-chats').addEventListener('click', () => open());
    $('pending-chats').addEventListener('click', () => open({pending:true}));
    $('back-to-results').addEventListener('click', () => open({resume:true}));
    return {open, messageActions, sessionActions};
  }
  window.MobileCodexLibrary = {create};
})();
