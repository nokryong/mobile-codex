const test = require('node:test');
const assert = require('node:assert/strict');
const {voicesFrom, voiceName, voiceGroups} = require('../app/src/main/assets/web/live.js');

test('Live offers the v3 voices and does not merge a different protocol catalog', () => {
  assert.deepEqual(voicesFrom({voices:{v1:['cove','sol'],v3:['cove','hanul','haetsal'],defaultV1:'cove'}}), {
    ids:['cove','hanul','haetsal'],defaultVoice:'cove'
  });
});

test('older runtimes without v3 retain their supported voice choices', () => {
  assert.deepEqual(voicesFrom({voices:{v1:['cove','sol'],defaultV1:'cove'}}), {
    ids:['cove','sol'],defaultVoice:'cove'
  });
});

test('an omitted optional v3 list may be serialized as an empty array', () => {
  assert.deepEqual(voicesFrom({voices:{v1:['cove','sol'],v3:[],defaultV1:'cove'}}), {
    ids:['cove','sol'],defaultVoice:'cove'
  });
});

test('new voices retain filtering, deduplication and a valid default', () => {
  assert.deepEqual(voicesFrom({voices:{v3:['hanul','haetsal','hanul','<script>',null],defaultV1:'cove'}}), {
    ids:['hanul','haetsal'],defaultVoice:'hanul'
  });
});

test('voice groups only contain available voices and preserve unclassified additions', () => {
  assert.deepEqual(voiceGroups(['cove', 'haetsal', 'hanul', 'miko', 'arbor', 'future_voice']), [
    {label:'한국어', ids:['hanul', 'haetsal']},
    {label:'미국 영어', ids:['cove']},
    {label:'독일어', ids:['miko']},
    {label:'기타', ids:['arbor', 'future_voice']},
  ]);
  assert.deepEqual(voiceGroups(['cove']), [{label:'미국 영어', ids:['cove']}]);
  assert.deepEqual(voiceGroups([]), []);
  assert.equal(voiceName('hanul'), '한울');
  assert.equal(voiceName('haetsal'), '햇살');
  assert.equal(voiceName('cove'), 'Cove');
});

test('Live shows one atlas cell at a time and animates each motion row', () => {
  const {createMotion, advanceMotion, framePosition} = require('../app/src/main/assets/web/live.js');
  assert.deepEqual(framePosition(0), {x:'0%', y:'0%', offset:'-4.688%'});
  assert.deepEqual(framePosition(23), {x:'100%', y:'100%', offset:'4.688%'});
  const idle = createMotion(), idleFrames = new Set();
  for (let i = 0; i < 500; i++) idleFrames.add(advanceMotion(idle, 10, false));
  assert.deepEqual([...idleFrames].sort((a, b) => a - b), [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11]);
  const speaking = createMotion(), spoken = new Set();
  for (let i = 0; i < 20; i++) spoken.add(advanceMotion(speaking, 100, true));
  assert.ok([...spoken].every(frame => frame >= 12 && frame <= 17) && spoken.size > 3);
  assert.equal(advanceMotion(createMotion(), 100, true, true), 14);
  assert.equal(advanceMotion(createMotion(), 100, false, true), 0);
});

test('Android speech is opt-in and shows the effective task model', async t => {
  const fs = require('node:fs');
  const {JSDOM} = require('jsdom');
  const files = 'app/src/main/assets/web/';
  for (const {linux, saved, expected} of [
    {linux: true, saved: null, expected: false},
    {linux: false, saved: 'true', expected: false},
    {linux: true, saved: 'true', expected: true},
  ]) {
    const dom = new JSDOM(fs.readFileSync(files + 'index.html', 'utf8'), {
      url: 'https://appassets.androidplatform.net/index.html',
      runScripts: 'outside-only',
      pretendToBeVisual: true,
    });
    t.after(() => dom.window.close());
    const w = dom.window;
    let nextFrame;
    w.requestAnimationFrame = callback => { nextFrame = callback; return 1; };
    if (saved) w.localStorage.setItem('live-device-speech', saved);
    w.eval(fs.readFileSync(files + 'live.js', 'utf8'));
    const state = {threadId: 'thread', linux: {voiceEnabled: linux}, account: {type: 'chatgpt'}};
    const calls = [];
    const live = w.MobileCodexLive.create({
      async call(action, args) {
        calls.push({action, args});
        if (action === 'live.voices') return {voices: {v3: ['cove']}};
        if (action === 'live.start') {
          state.live = {key: args.key, model: 'verified-model'};
          return {key: args.key, connected: true, threadId: 'thread', deviceSpeech: expected};
        }
        return {};
      },
      getState: () => state,
      getOptions: () => ({model: 'selected-model'}),
      show() {}, close() {}, changed() {}, t: value => value,
      errorText: error => error.message,
    });
    const $ = id => w.document.getElementById(id);
    live.update();
    assert.equal($('live-device-row').hidden, !linux);
    $('live-start').click();
    await new Promise(setImmediate);
    const start = calls.find(call => call.action === 'live.start');
    assert.equal(start.args.deviceSpeech, expected);
    assert.equal(start.args.model, 'selected-model');
    assert.equal(calls.some(call => call.action === 'live.voices'), !expected);
    assert.match($('live-model').textContent, /verified-model/);
    if (expected) {
      const base = {key: start.args.key, connected: true, threadId: 'thread', deviceSpeech: true};
      $('live-text').value = 'Check storage';
      await live.event('live.audio', {...base, speechPhase: 'working', muted: true});
      assert.equal($('live-status').textContent, 'Codex 작업 중');
      assert.equal($('live-listen').hidden, true);
      assert.equal($('live-text-send').disabled, true);
      await live.event('live.audio', {...base, speechPhase: 'speaking', muted: false, output: 0});
      assert.equal($('live-status').textContent, '답변을 읽는 중…');
      nextFrame();
      assert.equal($('live-orb').dataset.speaker, 'assistant');
      assert.ok(Number($('live-character').dataset.frame) >= 12);
      assert.equal($('live-text-send').disabled, true);
      await live.event('live.audio', {...base, speechPhase: 'unavailable', error: 'No offline voice'});
      assert.equal($('live-status').textContent, 'No offline voice');
      assert.equal($('live-listen').hidden, true);
      assert.equal($('live-text-send').disabled, true);
      await live.event('live.audio', {...base, speechPhase: 'listening'});
      assert.equal($('live-text-send').disabled, false);
      nextFrame();
      assert.equal($('live-orb').dataset.speaker, 'idle');
    } else {
      const base = {key: start.args.key, connected: true, threadId: 'thread', deviceSpeech: false};
      await live.event('live.audio', {...base, output: 0.2});
      nextFrame();
      assert.equal($('live-orb').dataset.speaker, 'assistant');
      await live.event('live.audio', {...base, output: 0});
      nextFrame();
      assert.equal($('live-orb').dataset.speaker, 'idle');
    }
  }
});
