#!/usr/bin/env node
/* Render the packaged UI with a local, deterministic example workspace. No account or network. */
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {chromium} = require('playwright');
const web = path.resolve(__dirname, '../app/src/main/assets/web');
const output = path.resolve(__dirname, '../artifacts/library-browser');
const origin = 'https://appassets.androidplatform.net';

function example(language) {
  const pick = (ko, en) => language === 'ko' ? ko : en;
  const stamp = Date.UTC(2026, 11, 15, 5, 18);
  const before = ['function retry(task) {','  const limit = 2;','  const wait = 500;','  return run(task, limit, wait);','}'].join('\n') + '\n';
  const after = before.replace('limit = 2', 'limit = 3').replace('wait = 500','wait = 800');
  const sessions = [
    pick('동기화 실패 시 재시도','Retry failed syncs'),
    pick('오프라인 저장 방식','Offline storage'),
    pick('설정 화면 접근성','Settings accessibility'),
    pick('이전 배포 기록','Previous rollout')
  ].map((title,i) => ({id:'t'+i,title,workspaceKey:'project',pinned:i===0,archived:i===3}));
  const hits = [
    [pick('동기화 요청이 실패하는 경우만 다시 시도해 주세요.','Retry the sync only when the request fails.'),pick('배포 전 확인할 조건','Check before shipping')],
    [pick('동기화 전에는 기기에 초안을 보관해 두세요.','Keep a local draft until the next successful sync.'),pick('오프라인 처리 원칙','Offline behavior')],
    [pick('동기화 상태는 색과 문구를 함께 사용해 표시합니다.','Show sync status with a label as well as color.'),pick('화면 읽기 기능으로 확인','Check with the screen reader')]
  ].map(([snippet,note],i) => ({threadId:'t'+i,messageId:'m'+i,createdAt:stamp-i*86400000,
    speaker:['Codex','Claude','Gemini'][i],snippet,note,saved:true,pending:i===0}));
  sessions[0].pendingFollowUps = 1;
  const messages = [
    {id:'ask',role:'user',text:pick('재시도 간격을 조금 늘려 주세요.','Give retries a little more time.'),createdAt:stamp-60000},
    {id:'reply',agent:'codex',agentName:'Codex',role:'assistant',text:pick('최대 3회, 800ms 간격으로 조정했어요.','Retries now run up to 3 times, 800 ms apart.')+
      '\n\n'+'\x60'.repeat(3)+'js\n'+after+'\x60'.repeat(3),callers:['user'],workMs:48300,createdAt:stamp},
    {id:'review',agent:'claude',agentName:'Claude',role:'assistant',text:pick('오프라인일 때는 연결이 돌아올 때까지 기다리는 편이 좋아요.','When offline, wait for the connection to return before retrying.'),callers:['user'],workMs:24980,createdAt:stamp+26000}
  ];
  return {hits, before, after, state:{
    ready:true, busy:false, permissions:'workspace-write', status:'Connected', threadId:'t0', cwd:'/workspace',
    projects:[{key:'project',name:'Pocket Notes',available:true}],workspace:{selected:true,available:true,key:'project',name:'Pocket Notes'},
    models:[{id:'demo',displayName:'Codex',isDefault:true}],account:{type:'chatgpt',email:'demo@example.invalid'},
    sessions, messages, savedMessageIds:['reply'], agents:[{id:'claude',provider:'claude',name:'Claude',enabled:true}],
    invocations:[{agent:'claude',status:'completed',workMs:24980,callers:['user'],startedAt:stamp+1000,messageId:'review'},
      {agent:'codex',status:'completed',workMs:48300,callers:['user'],startedAt:stamp,messageId:'reply'},
      {agent:'codex',status:'interrupted',callers:['user'],startedAt:stamp-240000}],
    queuedMessages:[{id:'q1',status:'queued',text:pick('오프라인 테스트도 추가해 주세요.','Add an offline test.')},
      {id:'q2',status:'queued',text:pick('변경 내용을 정리해 주세요.','Summarize the changes.')}]
  }};
}
function bridge({language,theme,percent,fixture}) {
  const {state,hits,before,after} = fixture;
  localStorage.setItem('theme',theme);
  window.actions = [];
  window.Native = {
    locale:() => JSON.stringify({choice:language,systemLanguage:language}),
    textSize:() => JSON.stringify({percent}),
    postMessage(raw) {
      const {id,action,args} = JSON.parse(raw);
      window.actions.push(action);
      let result = {};
      if (action === 'state') result = state;
      if (action === 'chat.activity') {
        const period = (month,codex,claude,gemini) => {
          const calls = codex+claude+gemini;
          return {from:Date.UTC(2026,month,args.period==='month'?1:9),to:Date.UTC(2026,month,15),
            total:{calls,completed:calls-3,failed:1,interrupted:2,workMs:calls*89500,timed:calls},
            agents:{codex:{calls:codex},claude:{calls:claude},gemini:{calls:gemini}}};
        };
        result = {current:period(11,48,22,15),previous:period(10,32,26,8)};
      }
      if (action === 'terminal.state') result = {revision:1,id:'job',output:'retry: 500\nretry: 800\nOK\n',running:false,exitCode:0};
      if (action === 'rpc') result = {data:[],marketplaces:[]};
      if (action === 'chat.search') result = {hits:args.mode==='archive' ? [{threadId:'t3'}] : args.mode==='pending'?hits.filter(row=>row.pending):hits};
      if (action === 'chat.locate') result = {threadId:'t0',messages:[{id:'m0',role:'assistant',text:hits[0].snippet},...state.messages],messageHistory:{total:80,hasMore:true,beforeId:'m0',afterId:'review'}};
      if (action === 'files.list') result = {entries:[]};
      if (action === 'files.searchText') result = {scanned:26,skipped:3,entries:['src/sync.js','src/storage.js','tests/sync.test.js','tests/offline.test.js'].map((path,i) => {
        const snippet = ['function retry(task) {','  return retry(writeDraft);','  await retry(sync);','  mock.retry = true;'][i];
        return {path,snippet,sha256:'v1',line:[1,8,20,35][i],offset:snippet.indexOf('retry'),column:snippet.indexOf('retry'),length:5};
      })};
      if (action === 'files.read') result = {path:args.path,content:after,sha256:'v1'};
      if (action === 'changes.list') result = {entries:[{path:'src/sync.js',status:'M'}]};
      if (action === 'changes.preview') result = {path:'src/sync.js',before,after,canRestore:false};
      if (action === 'changes.worktree.list') result = {base:'8ca12eaf1207',reviewId:'demo',entries:[{path:'src/sync.js',overlap:true}]};
      if (action === 'changes.worktree.preview') result = {path:'src/sync.js',before,after,canRestore:false};
      queueMicrotask(() => window.mobileCodexEvent('response',{id,result}));
    }
  };
}
async function run(browser, width, height, language, theme, percent) {
  const size = width+'-'+height+'-'+language+'-'+theme+'-'+percent;
  const context = await browser.newContext({viewport:{width,height},locale:language,timezoneId:'Asia/Seoul',colorScheme:theme,reducedMotion:'reduce',deviceScaleFactor:width===393?2:1});
  const page = await context.newPage(), errors=[];
  page.setDefaultTimeout(6000);
  page.on('pageerror', e => errors.push(e.message));
  await page.route('**/*', route => {
    const url = new URL(route.request().url()), file = path.resolve(web, '.'+url.pathname);
    if (url.origin !== origin || !file.startsWith(web+path.sep)) return route.abort();
    return fs.existsSync(file) && fs.statSync(file).isFile() ? route.fulfill({path:file}) : route.fulfill({status:404,body:''});
  });
  await page.addInitScript(bridge,{language,theme,percent,fixture:example(language)});
  const click = selector => page.locator(selector).first().click();
  const close = id => page.locator('#'+id+' [data-close="'+id+'"]').last().click();
  async function sidebarAction(id) {
    if (!await page.locator('#'+id).isVisible() || (width<=760 && !await page.locator('body').evaluate(b=>b.classList.contains('sidebar-open'))))
      await click('.topbar .sidebar-toggle');
    await click('#'+id);
  }
  async function check(name, selector) {
    const target = page.locator(selector);
    await target.waitFor({state:'visible'});
    const bounds = await target.evaluate(el => {
      const r=el.getBoundingClientRect();
      return {left:r.left,right:r.right,width:el.clientWidth,content:el.scrollWidth};
    });
    assert.ok(bounds.left>=-1 && bounds.right<=width+1 && bounds.content<=bounds.width+2, size+' '+name+' '+JSON.stringify(bounds));
    if (width===393 || process.env.MOBILE_CODEX_REVIEW_IMAGES==='1')
      await page.screenshot({path:path.join(output,size+'-'+name+'.png'),animations:'disabled'});
  }
  try {
    await page.goto(origin+'/index.html');
    await page.waitForSelector('.code-card .source-line');
    assert.equal(await page.locator('.code-card .syntax-number').first().textContent(),'3');
    await click('.wrap-button');
    await page.waitForSelector('.code-card pre.wrap-code');
    await check('chat','#chat-scroll');
    await click('#chat-queue-details');
    await check('queue','#queue-dialog');
    await click('.queue-controls .secondary-button');
    await page.waitForSelector('#queue-edit-dialog[open]');
    await close('queue-edit-dialog');
    await close('queue-dialog');
    await sidebarAction('search-chats');
    await click('[data-library-mode=saved]');
    await page.fill('#library-query',language==='ko'?'동기화':'sync');
    await page.press('#library-query','Enter');
    await page.waitForSelector('.library-hit mark');
    await check('saved','#library-dialog');
    await click('[data-library-mode=pending]');
    await page.waitForSelector('.library-todo');
    assert.equal(await page.locator('.library-card').count(),1);
    assert.equal(await page.textContent('#library-status'),language==='en'?'1 result':'1개');
    await check('pending','#library-dialog');
    await click('.library-hit');
    await check('reading','#reading-location');
    await click('#back-to-results');
    await click('[data-library-mode=archive]');
    await page.waitForSelector('.library-restore');
    await check('archive','#library-dialog');
    await close('library-dialog');
    await click('#exit-reading');
    await page.evaluate(()=>{
      window.mobileCodexEvent('tool',{threadId:'t0',name:'mobile_read',path:'src/sync.js'});
      window.mobileCodexEvent('activity.step',{threadId:'t0',kind:'fileChange',status:'completed',id:'f1'});
    });
    await sidebarAction('show-tools'); await click('#show-activity');
    await page.waitForSelector('.work-row');
    await check('activity','#activity-dialog');
    await click('#activity-stats');
    await page.waitForSelector('.activity-provider');
    await check('summary','#activity-summary-dialog');
    assert.equal(await page.locator('.activity-provider').count(),3);
    await click('[data-period=week]'); await page.waitForSelector('.activity-period');
    await close('activity-summary-dialog');
    await click('[data-activity-mode=issues]');
    assert.equal(await page.locator('.work-row').count(),1);
    await close('activity-dialog');
    await click('#files-toggle'); await click('#file-text-mode');
    await page.fill('#file-query','retry'); await page.press('#file-query','Enter');
    await page.waitForSelector('.file-hit');
    await check('contents','#file-panel'); await click('.file-hit');
    await page.waitForSelector('#editor-dialog[open]');
    assert.equal(await page.locator('#editor').evaluate(e=>e.value.slice(e.selectionStart,e.selectionEnd)),'retry');
    await click('#editor-find-open'); await page.fill('#editor-find','limit'); await click('#editor-find-next');
    await check('editor','#editor-dialog');
    assert.equal(await page.locator('#editor').evaluate(e=>e.value.slice(e.selectionStart,e.selectionEnd)),'limit');
    await close('editor-dialog'); await click('#file-close');
    await sidebarAction('show-tools'); await click('#show-terminal'); await page.keyboard.press('Control+f');
    await page.fill('#terminal-find','retry'); await page.press('#terminal-find','Enter');
    assert.equal(await page.textContent('#terminal-find-count'),'2 / 2');
    await check('terminal','#terminal-dialog');
    await page.press('#terminal-find','Escape'); await close('terminal-dialog');
    await sidebarAction('show-tools'); await click('#show-changes');
    await click('#changes-list button'); await click('#review-split');
    await page.waitForSelector('.split-review .review-source strong');
    await check('review','#changes-dialog');
    await click('.diff-added .diff-note-button');
    await page.fill('#input-value','review this line');
    await click('#input-confirm');
    await page.waitForFunction(()=>document.getElementById('prompt').value.includes('review this line'));
    assert.match(await page.inputValue('#prompt'),/> src\/sync\.js/);
    const next = example(language).state;
    next.projects.push({key:'other',name:language==='ko'?'동기화 개선안':'Sync proposal',available:true});
    await page.evaluate(value=>window.mobileCodexEvent('state',value),next);
    await sidebarAction('show-tools'); await click('#show-changes');
    await page.selectOption('#changes-target','other');
    await page.waitForSelector('.review-overlap');
    await click('#changes-list button');
    await page.waitForSelector('#worktree-legend');
    assert.ok(await page.locator('#change-hunks').isHidden());
    assert.ok(await page.locator('#change-restore').isHidden());
    await check('worktree','#changes-dialog');
    await click('.diff-added .diff-note-button');
    await page.fill('#input-value','also compare this proposal');
    await click('#input-confirm');
    await page.waitForFunction(()=>document.getElementById('prompt').value.includes('also compare this proposal'));
    assert.match(await page.inputValue('#prompt'),/review this line[\s\S]*> Worktree · /);
    assert.ok(!await page.evaluate(()=>window.actions.some(action=>['chat.send','chat.queue.add','files.mutate','changes.restore'].includes(action))));
    assert.deepEqual(errors,[]);
  } catch (error) {
    await page.screenshot({path:path.join(output,size+'-failure.png')}).catch(()=>{});
    throw new Error(size+' '+error.message+' '+errors.join(' '),{cause:error});
  } finally { await context.close(); }
}
(async () => {
  fs.mkdirSync(output,{recursive:true});
  const browser = await chromium.launch({headless:true,executablePath:process.env.MOBILE_CODEX_BROWSER_EXECUTABLE || undefined});
  try {
    const cases = [[393,852,'ko','light',100],[393,852,'en','light',100],[320,640,'en','dark',120],
      [360,760,'ko','dark',130],[844,390,'en','dark',110],[1280,840,'ko','light',100]];
    for (const row of cases) await run(browser,...row);
    console.log('Chat library, queue, work log, file search and diff review passed in '+cases.length+' viewport and locale combinations.');
  } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode=1; });
