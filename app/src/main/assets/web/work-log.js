/* Combine the room's saved invocation history with bounded, in-memory tool metadata. */
(() => {
  'use strict';
  const operations = {
    commandExecution:'명령 실행', fileChange:'파일 변경', mcpToolCall:'MCP 도구', webSearch:'웹 검색',
    imageView:'이미지 보기', collabAgentToolCall:'에이전트 협업', contextCompaction:'대화 압축',
    mobile_read:'파일 읽기', mobile_write:'파일 쓰기', mobile_search:'파일 검색', mobile_list:'폴더 목록',
    mobile_create:'파일 만들기', mobile_mkdir:'폴더 만들기', mobile_delete:'삭제', mobile_rename:'이름 변경', mobile_move:'이동'
  };
  const statuses = {running:'실행 중', completed:'완료', failed:'실패', interrupted:'중단', unknown:'종료 상태 확인 불가', requested:'요청됨'};
  const problems = new Set(['failed', 'interrupted', 'unknown']);
  function create({$, t, getState, node, icon, button, show, navigate, call}) {
    const dialog = $('activity-dialog'), query = $('activity-query'), list = $('event-log');
    const filters = [...$('activity-filters').querySelectorAll('button')];
    const steps = [];
    let thread = '', mode = 'all', lastRender = '', epoch = 0, returnTop = 0;
    function draw() {
      if (!dialog.open) return;
      const state = getState();
      const names = new Map([['codex',state.codexName || 'Codex'], ['gemini','Gemini'], ['claude','Claude'], ['local','Local']]);
      for (const person of state.agents || []) if (person.name) names.set(person.id, person.name);
      const calls = (state.invocations || []).map(row => ({
        title:names.get(row.agent) || row.agent, category:'calls', when:row.startedAt, status:row.status,
        duration:row.workMs, messageId:row.messageId,
        detail:(row.callers || []).map(id => id === 'user' ? t('사용자') : names.get(id)).filter(Boolean).join(', ')
      }));
      const items = steps.map(row => ({...row, category:'tools',
        title:Object.hasOwn(operations, row.kind) ? t(operations[row.kind]) : row.kind}));
      const search = query.value.trim().toLowerCase();
      const rows = [...calls, ...items].filter(row => {
        if (mode === 'issues' ? !problems.has(row.status) : mode !== 'all' && row.category !== mode) return false;
        const status = t(statuses[row.status] || statuses.unknown);
        return [row.title, row.detail, status].some(value => String(value || '').toLowerCase().includes(search));
      }).sort((a,b) => b.when - a.when);
      const language = document.documentElement.lang || 'ko';
      const signature = JSON.stringify([language,thread,mode,search,rows]);
      if (lastRender === signature) return;
      lastRender = signature;
      filters.forEach(b => b.setAttribute('aria-pressed', String(mode === b.dataset.activityMode)));
      const fragment = document.createDocumentFragment();
      const date = new Intl.DateTimeFormat(language, {month:'short',day:'numeric',hour:'2-digit',minute:'2-digit'});
      for (const row of rows) {
        const target = row.messageId && row.category === 'calls', owner = thread;
        const el = target ? button('', () => {
          if (owner !== getState().threadId || !dialog.open) return;
          returnTop = list.scrollTop;
          const id = ++epoch;
          return navigate({threadId:owner,messageId:row.messageId,origin:'activity'}, () => dialog.open && id === epoch && owner === getState().threadId);
        }, 'work-row') : node('div', null, 'work-row');
        const primary = node('div', null, 'work-primary');
        primary.append(node('strong', row.title), node('span',t(statuses[row.status] || statuses.unknown),'work-status'));
        if (target) { primary.append(icon('chevron-right')); el.title = t('응답으로 이동'); }
        const meta = [Number.isFinite(row.when) ? date.format(row.when) : ''];
        if (Number.isFinite(row.duration)) meta.push(Math.floor(row.duration/60000)+':'+String(Math.floor(row.duration/1000)%60).padStart(2,'0'));
        if (row.detail) meta.push(row.category === 'calls' ? t('호출: {name}', {name:row.detail}) : row.detail);
        el.classList.toggle('work-issue', problems.has(row.status));
        el.append(primary, node('small', meta.filter(Boolean).join(' · ')));
        fragment.append(el);
      }
      if (!rows.length) fragment.append(node('p', t(search || mode !== 'all' ? '일치하는 기록이 없습니다.' : '아직 작업 기록이 없습니다.'), 'empty-note'));
      list.replaceChildren(fragment);
    }
    function refresh() {
      const next = getState().threadId || '';
      if (next !== thread) {
        epoch++; thread = next; steps.length = 0; query.value = ''; mode = 'all'; returnTop = 0;
        list.replaceChildren(); lastRender = '';
      }
      draw();
    }
    function record(data) {
      if (!thread || data.threadId !== thread) return;
      const kind = data.kind || data.name;
      if (!kind || !(Object.hasOwn(operations, kind) || /^mobile_[a-z_]{1,40}$/.test(kind))) return;
      const now = Date.now(), id = data.id;
      const existing = id && steps.find(row => row.id === id && row.kind === kind);
      const status = Object.hasOwn(statuses,data.status) ? data.status : 'requested';
      if (existing) { existing.status = status; existing.duration = Math.max(0, now - existing.when); }
      else {
        steps.unshift({id,kind,status,when:now,detail:typeof data.path === 'string' ? data.path.slice(0, 240) : ''});
        if (steps.length > 150) steps.pop();
      }
      draw();
    }
    function open(resume = false) {
      if (!resume) { query.value = ''; mode = 'all'; returnTop = 0; }
      show('activity-dialog'); refresh(); list.scrollTop = returnTop;
    }
    dialog.addEventListener('close', () => { epoch++; });
    query.addEventListener('input', () => { list.scrollTop = 0; draw(); });
    filters.forEach(b => b.addEventListener('click', () => { mode = b.dataset.activityMode; list.scrollTop = 0; draw(); }));
    $('back-to-activity').addEventListener('click', () => open(true));
    const statsDialog = $('activity-summary-dialog'), summary = $('activity-summary');
    const periods = [...$('activity-period').querySelectorAll('button')];
    let generation = 0, period = 'month';
    function workTime(total) {
      if (!total.timed) return '—';
      const seconds = Math.floor(total.workMs/1000), hours = Math.floor(seconds/3600);
      return [hours,Math.floor(seconds/60)%60,seconds%60].map(n => String(n).padStart(2,'0')).join(':');
    }
    function overview(data) {
      const {current,previous} = data;
      const language = document.documentElement.lang || 'ko';
      const date = new Intl.DateTimeFormat(language, {month:'short',day:'numeric'});
      const number = value => value.toLocaleString(language);
      const range = item => date.format(item.from)+' – '+date.format(item.to);
      const count = value => value===1 ? t('1회 호출') : t('{count}회 호출',{count:number(value)});
      const cards = node('div',null,'activity-periods');
      for (const item of [current,previous]) {
        const card = node('div',null,'activity-period');
        const totals = item.total;
        const title = item === current ? (period==='week'?'최근 7일':'이번 달') : (period==='week'?'직전 7일':'지난달 같은 기간');
        card.append(node('span',t(title)),node('small',range(item)),node('strong',count(totals.calls)),
          node('span',t('완료 {done} · 실패 {failed} · 중단 {stopped}',{
            done:number(totals.completed), failed:number(totals.failed), stopped:number(totals.interrupted)})),
          node('small',t('기록된 시간 {time}',{time:workTime(totals)})));
        cards.append(card);
      }
      summary.replaceChildren(cards);
      const names = {codex:'Codex',claude:'Claude',gemini:'Gemini',local:'Local',other:t('기타')};
      const providers = Object.keys(names).filter(name => current.agents[name] || previous.agents[name]);
      const calls = (item, name) => item.agents[name]?.calls || 0;
      const largest = Math.max(1,...providers.flatMap(name => [calls(current,name),calls(previous,name)]));
      providers.sort((a,b) => calls(current,b) - calls(current,a));
      if (!providers.length) summary.append(node('p',t('이 기간에 기록된 호출이 없습니다.'),'empty-note'));
      else summary.append(node('h3', t('에이전트별 호출')));
      for (const name of providers) {
        const group = node('div',null,'activity-provider'), delta = calls(current,name) - calls(previous,name);
        const change = delta === 0 ? t('변동 없음') : t(delta > 0 ? '{count}회 증가' : '{count}회 감소',{count:number(Math.abs(delta))});
        const head = node('div',null,'work-primary');
        head.append(node('strong',names[name]), node('small',change,'work-status')); group.append(head);
        for (const item of [current,previous]) {
          const value = calls(item,name);
          const row = node('div',null,'activity-bar'), meter = node('progress');
          const title = t(item === current ? '현재 기간' : '이전 기간');
          meter.max = largest; meter.value = value;
          meter.setAttribute('aria-label', names[name]+' · '+title);
          meter.setAttribute('aria-valuetext', count(value));
          row.append(node('span',title), meter, node('span',number(value))); group.append(row);
        }
        summary.append(group);
      }
    }
    async function loadSummary(next) {
      const request = ++generation;
      period = next; show('activity-summary-dialog');
      periods.forEach(b => b.setAttribute('aria-pressed',String(b.dataset.period === period)));
      summary.textContent = t('불러오는 중…');
      try {
        const data = await call('chat.activity',{period});
        if (statsDialog.open && request === generation) overview(data);
      } catch (error) {
        if (statsDialog.open && request === generation) summary.textContent = error.message;
      }
    }
    for (const id of ['usage-activity','activity-stats']) $(id).addEventListener('click', () => loadSummary(period));
    periods.forEach(control => control.addEventListener('click', () => loadSummary(control.dataset.period)));
    statsDialog.addEventListener('close', () => { generation++; summary.replaceChildren(); });
    return {open, record, refresh};
  }
  window.MobileCodexWorkLog = {create};
})();
