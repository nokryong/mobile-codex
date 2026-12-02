#!/usr/bin/env python3
"""Verify imported CodePet artwork without altering or duplicating the source images."""
import hashlib
import json
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[1] / 'app/src/main/assets/web/agent-art'

def verify():
    manifest = json.loads((ROOT / 'manifest.json').read_text(encoding='utf-8'))
    entries = []
    for character, data in manifest['characters'].items():
        assert len(data['emotes']) == 25, character
        entries.extend(data['emotes'].values())
    entries.extend(manifest['extras'].values())
    found = set()
    for entry in entries:
        file = ROOT / entry['file']
        raw = file.read_bytes()
        actual = hashlib.sha1(b'blob ' + str(len(raw)).encode() + bytes([0]) + raw).hexdigest()
        if actual != entry['gitBlobSha']:
            raise ValueError('Artwork hash mismatch: ' + str(file))
        with Image.open(file) as image:
            image.verify()
        found.add(entry['file'])
    assert len(found) == 77
    for asset in manifest['legacyIcons'].values():
        assert asset in found, asset
    print(json.dumps({'images': len(found), 'verifiedGitBlobHashes': len(entries), 'legacyAliases':len(manifest['legacyIcons'])}))

if __name__ == '__main__':
    verify()
