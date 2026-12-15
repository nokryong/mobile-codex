/* Bounded text-node rendering for code and diffs. The original source stays authoritative. */
(function(root) {
  'use strict';
  const languages = new Map();
  for (const [group, names] of Object.entries({
    c:'c cpp h hpp cs csharp java kt kotlin js javascript jsx ts typescript tsx mjs cjs swift go rs rust dart php css scss',
    hash:'sh shell bash zsh powershell ps1 python py ruby rb yaml yml toml ini dockerfile',
    sql:'sql sqlite postgres', json:'json jsonc', diff:'patch diff'
  })) for (const name of names.split(' ')) languages.set(name, group);
  const words = new Set(('abstract as async await bool boolean break case catch char class const continue def default delete do double ' +
    'elif else enum except export extends false final finally float fn for from fun func function if implements import in instanceof int ' +
    'interface is lambda let long match mut namespace new none null object of override package pass private protected public raise ' +
    'readonly return self static string struct super switch this throw true try type undefined use val var void when while with yield ' +
    'and or not then fi done echo elif do esac select insert update into delete where values join on group by order limit having create table set').split(' '));
  const maxChars = 48000, maxSpans = 2600, maxLines = 800;

  function tokenize(text, group, block) {
    const tokens = [];
    let pos = 0, plain = 0;
    const token = (kind, end) => {
      if (pos > plain) tokens.push(['', text.slice(plain, pos)]);
      tokens.push([kind, text.slice(pos, end)]);
      pos = plain = end;
    };
    if (group === 'diff') {
      return {tokens:[[text.startsWith('+') ? 'add' : text.startsWith('-') ? 'remove' :
        text.startsWith('@@') ? 'keyword' : '', text]], block:false};
    }
    while (pos < text.length) {
      const c = text[pos], next = text[pos + 1];
      if (block || (group !== 'hash' && c === '/' && next === '*')) {
        const end = text.indexOf('*/', pos + (block ? 0 : 2));
        block = end === -1;
        token('comment', block ? text.length : end + 2);
      } else if ((group === 'hash' && c === '#') || (group === 'sql' && c === '-' && next === '-') ||
                 ((group === 'c' || group === 'json') && c === '/' && next === '/')) {
        token('comment', text.length);
      } else if (c === '"' || c === "'" || c === '\x60') {
        let end = pos + 1;
        while (end < text.length) {
          if (text[end] === '\\') { end = Math.min(text.length, end + 2); continue; }
          if (text[end++] === c) break;
        }
        token('string', end);
      } else if (/[a-zA-Z_$]/.test(c)) {
        let end = pos + 1;
        while (end < text.length && /[a-zA-Z0-9_$]/.test(text[end])) end++;
        if (words.has(text.slice(pos, end).toLowerCase())) token('keyword', end);
        else if (text[end] === '(') token('call', end);
        else pos = end;
      } else if (/[0-9]/.test(c)) {
        let end = pos + 1;
        while (end < text.length && /[0-9a-fA-FxX._]/.test(text[end])) end++;
        token('number', end);
      } else pos++;
    }
    if (plain < text.length) tokens.push(['', text.slice(plain)]);
    return {tokens, block};
  }

  function formatCode(code, source, language, node) {
    code.textContent = source;
    if (source.length > maxChars) return;
    const lines = source.split('\n');
    if (lines.length > maxLines) return;
    const group = languages.get(language.toLowerCase().trim().split(/\s+/)[0]);
    const content = document.createDocumentFragment();
    let block = false, spans = 0;
    for (let i = 0; i < lines.length; i++) {
      const line = node('span', null, 'source-line');
      line.dataset.line = String(i + 1);
      if (group && lines[i].length <= 3000) {
        const result = tokenize(lines[i], group, block);
        block = result.block;
        spans += result.tokens.length;
        if (spans > maxSpans) return;
        for (const [kind, value] of result.tokens) line.append(kind ? node('span', value, 'syntax-' + kind) : value);
      } else line.textContent = lines[i];
      content.append(line);
      if (i < lines.length - 1) content.append('\n');
    }
    code.replaceChildren(content);
  }

  // Pair only adjacent edit runs in a single hunk. A context line or omission is a hard boundary.
  function pairLines(lines) {
    const rows = [];
    for (let i = 0; i < lines.length;) {
      const line = lines[i];
      if (line.kind !== '-' && line.kind !== '+') { rows.push([line, line]); i++; continue; }
      const old = [], current = [];
      while (lines[i]?.kind === '-') old.push(lines[i++]);
      while (lines[i]?.kind === '+') current.push(lines[i++]);
      for (let j = 0; j < Math.max(old.length, current.length); j++) rows.push([old[j], current[j]]);
    }
    return rows;
  }
  function changedRange(text, other) {
    let start = 0, end = text.length, right = other.length;
    while (start < end && start < right && text[start] === other[start]) start++;
    while (end > start && right > start && text[end - 1] === other[right - 1]) { end--; right--; }
    if (start > 0 && /[\uDC00-\uDFFF]/.test(text[start])) start--;
    if (end < text.length && /[\uDC00-\uDFFF]/.test(text[end])) end++;
    return [start, end];
  }

  function create({$, t, node, button, icon}) {
    let split = false, wrap = false, currentDiff, comment;
    try {
      split = localStorage.getItem('review-split') === 'on';
      wrap = localStorage.getItem('code-wrap') === 'on';
    } catch {}
    function wrapCode(pre, code, head, source, language, streaming) {
      if (!streaming) formatCode(code, source, language, node);
      const toggle = button('', () => {
        wrap = !wrap;
        try { localStorage.setItem('code-wrap', wrap ? 'on' : 'off'); } catch {}
        for (const card of document.querySelectorAll('.code-card')) {
          card.querySelector('pre')?.classList.toggle('wrap-code', wrap);
          card.querySelector('.wrap-button')?.setAttribute('aria-pressed', String(wrap));
        }
      }, 'wrap-button icon-button');
      toggle.setAttribute('aria-pressed', String(wrap));
      toggle.title = t('코드 자동 줄바꿈');
      toggle.setAttribute('aria-label', toggle.title);
      toggle.append(icon('wrap'));
      pre.classList.toggle('wrap-code', wrap);
      head.lastChild.before(toggle);
    }
    function lineCell(line, side, other) {
      if (!line) { const empty = node('span', '', 'review-cell review-blank'); empty.setAttribute('aria-hidden','true'); return empty; }
      const kind = line.kind, cls = kind === '-' ? 'diff-removed' : kind === '+' ? 'diff-added' : 'diff-context';
      const cell = node('span', null, 'review-cell ' + cls);
      const old = kind === '+' ? '' : line.oldLine, current = kind === '-' ? '' : line.newLine;
      const number = side === 'left' ? old : side === 'right' ? current : String(old).padStart(4) + ' ' + String(current).padStart(4);
      const gutter = node('span', String(number), 'review-gutter');
      const value = node('span', null, 'review-source');
      if (other && kind !== ' ') {
        const [start, end] = changedRange(line.text, other.text);
        value.append(line.text.slice(0, start), node('strong', line.text.slice(start, end)), line.text.slice(end));
      } else value.textContent = line.text;
      if (line.noNewline) value.append(node('small', t('\\ 마지막 줄에 줄바꿈 없음'), 'review-eof'));
      const sign = node('span', kind, 'review-sign');
      if (comment && (kind === '+' || kind === '-')) {
        const add = comment;
        const note = button(String(number).trim(), () => add(line), 'diff-note-button review-gutter');
        note.title = t('변경 줄에 코멘트') + ' ' + kind + (kind === '+' ? current : old);
        note.setAttribute('aria-label', note.title);
        cell.append(note);
      } else cell.append(gutter);
      cell.append(sign, value);
      return cell;
    }
    function draw() {
      const diff = currentDiff, box = $('change-diff');
      if (!diff) return;
      $('review-split').setAttribute('aria-pressed', String(split));
      $('review-unified').setAttribute('aria-pressed', String(!split));
      box.classList.toggle('split-review', split);
      const fragment = document.createDocumentFragment();
      let removed = 0, added = 0;
      for (const hunk of diff.hunks) {
        const header = '@@ -' + hunk.oldStart + ',' + hunk.oldCount + ' +' + hunk.newStart + ',' + hunk.newCount + ' @@';
        fragment.append(node('span', header, 'review-section diff-context'));
        for (const line of hunk.lines) {
          if (line.kind === '-') removed++;
          if (line.kind === '+') added++;
        }
        const rows = split ? pairLines(hunk.lines) : hunk.lines.map(line => [line]);
        for (const [left, right] of rows) {
          if (left?.kind === 'omitted') { fragment.append(node('span', '… ' + left.count + ' …', 'review-section diff-context')); continue; }
          const row = node('span', null, 'review-row');
          row.append(lineCell(left, split ? 'left' : 'both', right));
          if (split) row.append(lineCell(right, 'right', left));
          fragment.append(row);
        }
      }
      if (diff.approximate) fragment.append(node('span', t('큰 변경 구간은 간략히 비교했습니다. 표시된 문맥 밖의 변경도 확인하세요.'), 'review-section diff-context'));
      if (diff.truncated) fragment.append(node('span', t('… 일부 변경 내용은 생략했습니다. 파일 탐색기에서 전체 내용을 확인하세요.'), 'review-section diff-context'));
      $('review-summary').textContent = t('표시된 줄') + '  +' + added + '  −' + removed;
      box.replaceChildren(fragment);
    }
    function reset() {
      currentDiff = comment = null;
      $('review-toolbar').hidden = true;
      $('change-diff').classList.remove('split-review', 'review-file');
      $('change-diff').replaceChildren();
    }
    function preview(diff, onComment) {
      reset();
      const box = $('change-diff');
      if (diff.identical) { box.textContent = t('내용 차이가 없습니다.'); return; }
      currentDiff = diff; comment = onComment;
      box.classList.add('review-file');
      $('review-toolbar').hidden = false;
      draw(); box.scrollTop = box.scrollLeft = 0;
    }
    const toolbar = node('div', null, 'review-toolbar');
    toolbar.id = 'review-toolbar'; toolbar.hidden = true;
    const summary = node('span'); summary.id = 'review-summary'; toolbar.append(summary);
    for (const [id, label] of [['unified', '한 줄씩'], ['split', '나란히']]) {
      const control = button(t(label), () => {
        split = id === 'split';
        try { localStorage.setItem('review-split', split ? 'on' : 'off'); } catch {}
        const box = $('change-diff'), position = box.scrollTop / Math.max(1, box.scrollHeight);
        draw();
        box.scrollTop = position * box.scrollHeight;
      }, 'review-layout');
      control.id = 'review-' + id;
      toolbar.append(control);
    }
    $('change-diff').before(toolbar);

    function patchText(box, source) {
      if (box.textContent === source) return;
      if (source.length > 100000 || (source.match(/\n/g)?.length || 0) > 2000) { box.textContent = source; return; }
      const fragment = document.createDocumentFragment();
      for (const line of source.match(/[^\n]*\n|[^\n]+$/g) || []) {
        const cls = line.startsWith('@@') ? 'syntax-keyword' : line.startsWith('+') ? 'diff-added' :
          line.startsWith('-') ? 'diff-removed' : 'diff-context';
        fragment.append(node('span', line, cls));
      }
      box.replaceChildren(fragment);
    }
    function localize() {
      $('review-unified').textContent = t('한 줄씩');
      $('review-split').textContent = t('나란히');
      if (currentDiff) draw();
    }
    return {wrapCode, preview, reset, patchText, localize};
  }

  const api = {create, pairLines, tokenize, changedRange};
  if (typeof module !== 'undefined') module.exports = api;
  else root.MobileCodeReview = api;
})(typeof window !== 'undefined' ? window : globalThis);
