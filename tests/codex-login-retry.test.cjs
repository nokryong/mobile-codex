const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {JSDOM} = require('jsdom');

const web = path.join(__dirname, '../app/src/main/assets/web');
const help = 'Return to this screen after signing in.';
const tick = () => new Promise(resolve => setImmediate(resolve));

async function setup(t, signedIn = false) {
  const dom = new JSDOM(fs.readFileSync(path.join(web, 'index.html'), 'utf8'), {
    url:'https://appassets.androidplatform.net/index.html', runScripts:'outside-only'
  });
  t.after(() => dom.window.close());
  const w = dom.window, calls = [];
  const $ = id => w.document.getElementById(id);
  const snapshot = {
    ready:true, status:'Ready', authState:signedIn ? 'signed_in' : 'signed_out',
    account:signedIn ? {type:'chatgpt', email:'fixture@example.test'} : {},
    messages:[], sessions:[], projects:[], models:[], workspace:{}
  };
  w.matchMedia = () => ({matches:false, addEventListener(){}});
  w.requestAnimationFrame = fn => w.setTimeout(fn, 0);
  w.HTMLDialogElement.prototype.showModal = function(){this.setAttribute('open', '');};
  w.HTMLDialogElement.prototype.close = function(){
    if (!this.open) return;
    this.removeAttribute('open');
    this.dispatchEvent(new w.Event('close'));
  };
  const respond = (message, result) => w.mobileCodexEvent('response', {id:message.id, result});
  w.Native = {
    locale:() => JSON.stringify({choice:'en',systemLanguage:'en'}),
    postMessage(raw) {
      const message = JSON.parse(raw); calls.push(message);
      if (!['auth.login', 'auth.add'].includes(message.action)) {
        queueMicrotask(() => respond(message, message.action === 'state' ? snapshot : {}));
      }
    }
  };
  for (const file of ['translations.js', 'locale.js', 'ui-core.js', 'app.js']) {
    w.eval(fs.readFileSync(path.join(web, file), 'utf8'));
  }
  await tick();
  return {
    $, calls, dialog:$('login-dialog'), complete:data => w.mobileCodexEvent('login.completed', data),
    async start() {
      $(signedIn ? 'account-add' : 'connect').click();
      await tick();
      const message = calls.findLast(call => call.action === (signedIn ? 'auth.add' : 'auth.login'));
      assert.ok(message);
      return async (loginId, userCode) => {
        respond(message, {loginId, userCode, verificationUrl:'https://auth.openai.com/fixture'});
        await tick();
      };
    }
  };
}

test('retry replaces the previous login error before the new code arrives', async t => {
  const {start, complete, dialog, $, calls} = await setup(t);
  await (await start())('first', 'FIXTURE-1');
  complete({success:false, loginId:'first', error:'First attempt failed.'});
  assert.equal($('login-help').textContent, 'First attempt failed.');
  dialog.close();
  const retry = await start();
  assert.equal($('login-help').textContent, help);
  assert.equal($('open-login').disabled, true);
  await retry('second', 'FIXTURE-2');
  assert.equal($('login-help').textContent, help);
  assert.equal($('device-code').textContent, 'FIXTURE-2');
  assert.equal($('open-login').disabled, false);
  $('device-code').click();
  $('open-login').click();
  await tick();
  assert.equal(calls.findLast(call => call.action === 'ui.copyCode').args.code, 'FIXTURE-2');
  assert.equal(calls.findLast(call => call.action === 'ui.loginBrowser').args.url, 'https://auth.openai.com/fixture');
});

test('older completions with a different ID cannot overwrite or close the active retry', async t => {
  const {start, complete, dialog, $, calls} = await setup(t);
  await (await start())('first', 'FIXTURE-1');
  dialog.close();
  await (await start())('second', 'FIXTURE-2');
  complete({success:false, loginId:'first', error:'Outdated error.'});
  assert.notEqual($('login-help').textContent, 'Outdated error.');
  complete({success:true, loginId:'first'});
  assert.equal(dialog.open, true);
  assert.equal($('device-code').textContent, 'FIXTURE-2');
  complete({success:false, loginId:'second', error:'Current error.'});
  assert.equal($('login-help').textContent, 'Current error.');
  complete({success:true, loginId:'second'});
  assert.equal(dialog.open, false);
  assert.deepEqual(calls.filter(call => call.action === 'auth.cancel').map(call => call.args.loginId), ['first']);
});

test('account-add still accepts legacy completions without a login ID', async t => {
  const {start, complete, dialog, $, calls} = await setup(t, true);
  await (await start())('account-add', 'FIXTURE-3');
  assert.equal($('open-login').disabled, false);
  complete({success:false, error:'Legacy error.'});
  assert.equal($('login-help').textContent, 'Legacy error.');
  complete({success:true});
  assert.equal(dialog.open, false);
  assert.equal(calls.some(call => call.action === 'auth.cancel'), false);
});
