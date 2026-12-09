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
