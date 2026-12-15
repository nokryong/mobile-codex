/* Search the existing terminal buffer or editor draft without reading command input or persisting queries. */
(() => {
  'use strict';
  const MAX_MATCHES = 5000;
  function find(text, query) {
    if (!query) return [];
    const pattern = new RegExp(query.replace(/[.*+?^$()|[\]\\]/g,'\\$&'), 'giu');
    const hits = [];
    let match;
    while (hits.length < MAX_MATCHES && (match = pattern.exec(text))) hits.push(match.index);
    return hits;
  }

  function create({$, t, node, icon, getDialog}) {
    function mount(name) {
      const terminal = name === 'terminal', dialog = $(name+'-dialog');
      const surface = $(terminal ? 'terminal-output' : 'editor'), head = dialog.querySelector('.dialog-head');
      const bar = node('div', null, 'text-find'), field = node('input'), status = node('span');
      field.id = name+'-find'; field.type = 'search'; field.maxLength = 160; field.autocomplete = 'off';
      field.spellcheck = false; field.enterKeyHint = 'search';
      status.id = name+'-find-count'; status.setAttribute('role','status');
      bar.id = name+'-find-bar'; bar.hidden = true;
      const action = (id, symbol, callback) => {
        const control = node('button', null, 'icon-button');
        control.type = 'button'; control.id = name+'-find-'+id;
        control.append(icon(symbol)); control.addEventListener('click', callback);
        return control;
      };
      const toggle = action('open','search', () => bar.hidden ? open() : close());
      toggle.setAttribute('aria-controls', bar.id);
      toggle.setAttribute('aria-expanded','false');
      head.lastElementChild.before(toggle);
      const previous = action('prev','up', () => advance(-1));
      const next = action('next','down', () => advance(1));
      const dismiss = action('close','close', () => close());
      bar.append(field,status,previous,next,dismiss);
      surface.before(bar);
      let output = '', matches = [], index = -1, liveTimer, composing = false, dirty = false;
      const label = (control, text) => { control.title = text; control.setAttribute('aria-label', text); };
      function localize() {
        const text = t(terminal ? '터미널 출력 검색' : '편집 중인 파일에서 찾기');
        field.placeholder = t('찾기'); field.setAttribute('aria-label',text);
        label(toggle,text); label(previous,t('이전 일치 항목')); label(next,t('다음 일치 항목')); label(dismiss,t('검색 닫기'));
      }
      localize();
      function open() {
        bar.hidden = false; toggle.setAttribute('aria-expanded','true');
        if (terminal) surface.setAttribute('aria-live','off');
        field.focus(); field.select(); refresh(false);
      }
      function close(focus = true) {
        if (bar.hidden) return false;
        clearTimeout(liveTimer); liveTimer = null;
        field.value = ''; bar.hidden = true; toggle.setAttribute('aria-expanded','false');
        index = -1; matches = []; composing = dirty = false; status.textContent = '';
        if (terminal) {
          surface.textContent = output; surface.scrollTop = surface.scrollHeight;
          surface.setAttribute('aria-live','polite');
        }
        if (focus) toggle.focus();
        return true;
      }
      function draw(focus) {
        const at = matches[index], count = matches.length;
        const countText = String(count) + (count === MAX_MATCHES ? '+' : '');
        status.textContent = field.value ? (index+1)+' / '+countText : '';
        previous.disabled = next.disabled = !count;
        if (terminal) {
          if (at == null) { surface.textContent = output; return; }
          const end = at + field.value.length;
          const active = node('mark', output.slice(at, end));
          surface.replaceChildren(output.slice(0, at), active, output.slice(end));
          const box = surface.getBoundingClientRect(), rect = active.getBoundingClientRect();
          surface.scrollTop += rect.top - box.top - (box.height - rect.height) / 2;
        } else if (at != null) {
          if (focus) surface.focus();
          surface.setSelectionRange(at, at + field.value.length);
          const lines = surface.value.slice(0,at).split('\n').length;
          const height = parseFloat(getComputedStyle(surface).lineHeight) || 20;
          surface.scrollTop = Math.max(0,(lines - 1) * height - surface.clientHeight / 2);
        }
      }
      function refresh(keep) {
        clearTimeout(liveTimer); liveTimer = null;
        if (bar.hidden || composing) return;
        const at = keep ? matches[index] : undefined;
        matches = find(terminal ? output : surface.value, field.value);
        index = matches.length ? Math.max(0, matches.indexOf(at)) : -1;
        dirty = false;
        // Do not change the cursor while a user edits a draft with the search bar still open.
        if (!terminal && keep && document.activeElement === surface) {
          index = -1; status.textContent = field.value ? String(matches.length) : '';
          previous.disabled = next.disabled = !matches.length;
        } else draw(false);
      }
      function advance(step) {
        if (dirty) refresh(true);
        if (!matches.length) return;
        index = index < 0 ? (step > 0 ? 0 : matches.length - 1) : (index+step+matches.length) % matches.length;
        draw(!terminal);
      }
      function schedule() {
        dirty = true;
        if (!liveTimer) liveTimer = setTimeout(() => refresh(true), 110);
      }
      function update(text, reset) {
        if (reset) close(false);
        if (text === output && surface.textContent === text) return;
        output = text;
        if (bar.hidden) {
          surface.textContent = output;
          surface.scrollTop = surface.scrollHeight;
        } else schedule();
      }
      dialog.addEventListener('close', () => close(false));
      if (!terminal) surface.addEventListener('input', () => { if (!bar.hidden) refresh(true); });
      field.addEventListener('compositionstart', () => { composing = true; });
      field.addEventListener('compositionend', () => { composing = false; refresh(false); });
      field.addEventListener('input', e => { if (!e.isComposing) refresh(false); });
      field.addEventListener('keydown', e => {
        if (composing || e.isComposing || e.keyCode === 229 || e.key !== 'Enter') return;
        e.preventDefault();
        if (!terminal && !e.shiftKey && index >= 0) draw(true);
        else advance(e.shiftKey ? -1 : 1);
      });
      function keydown(e) {
        if (e.isComposing || e.keyCode === 229 || e.altKey) return false;
        if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'f') open();
        else if (!bar.hidden && e.key === 'Escape') close();
        else if (!bar.hidden && (e.key === 'F3' || ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'g'))) advance(e.shiftKey ? -1 : 1);
        else return false;
        e.preventDefault(); return true;
      }
      return {keydown, close, localize, update};
    }
    const editor = mount('editor'), terminal = mount('terminal');
    const current = () => ({'editor-dialog':editor,'terminal-dialog':terminal})[getDialog()];
    return {
      localize() { editor.localize(); terminal.localize(); },
      keydown:e => current()?.keydown(e), close:() => current()?.close(),
      output:terminal.update, resetEditor:() => editor.close(false)
    };
  }
  window.MobileCodexTextFind = {create};
})();
