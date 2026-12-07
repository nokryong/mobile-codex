const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const test = require('node:test');

const assets = 'app/src/main/assets';
const english = JSON.parse(fs.readFileSync(path.join(assets, 'translations-en.json'), 'utf8'));
const hangul = /[가-힣]/;

function javaFiles(dir) {
  return fs.readdirSync(dir, {withFileTypes: true}).flatMap(entry => {
    const full = path.join(dir, entry.name);
    return entry.isDirectory() ? javaFiles(full) : full.endsWith('.java') ? [full] : [];
  });
}

test('literal Korean native UI messages have English entries matching the web catalog', () => {
  const scope = {window: {}};
  vm.runInNewContext(fs.readFileSync(path.join(assets, 'web/translations.js'), 'utf8'), scope);
  assert.deepEqual(JSON.parse(JSON.stringify(scope.window.MobileCodexEnglish)), english);
  const gaps = [];
  for (const file of javaFiles('app/src/main/java')) {
    const source = fs.readFileSync(file, 'utf8');
    for (const [, literal] of source.matchAll(/\bt\(\s*("(?:[^"\\]|\\.)*")\s*(?=[,)])/g)) {
      // Java-only escape forms are not English-catalog keys.
      let key;
      try { key = JSON.parse(literal); } catch { continue; }
      if (hangul.test(key) && (!Object.hasOwn(english, key) || !english[key].trim() || hangul.test(english[key]))) {
        gaps.push(file + ': ' + key);
      }
    }
  }
  assert.deepEqual(gaps, []);
});
