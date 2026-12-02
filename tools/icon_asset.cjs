const path = require('node:path');
const fs = require('node:fs');
// Native compatibility aliases resolve to the replacement art.
function iconAsset(web, pathname) {
  if (/^\/chat-icons\/[0-9]{2}-[a-z]+(?:-[a-z]+)*\.png$/.test(pathname)) {
    const manifest=JSON.parse(fs.readFileSync(path.join(web,'agent-art/manifest.json'),'utf8'));
    const asset=manifest.legacyIcons[path.basename(pathname)];
    if (asset) pathname='/agent-art/'+asset;
  }
  return path.resolve(web, '.' + pathname);
}
module.exports = {iconAsset};
