#!/usr/bin/env python3
"""Recover verified upstream sources and ship this checkout's current notice.

Never executes or extracts downloaded code. Used only after normal collection fails.
"""
from __future__ import annotations
import copy
import hashlib
import json
from pathlib import Path
import re
import shutil
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[1]
URL = 'https://github.com/nokryong/mobile-codex/releases/download/v0.3.9/devtools-corresponding-source.zip'
SHA256 = '8308a21dda8dfdb8ca176137ebe29a4beefc94cbc3625b0cd081d264af772f95'
SIZE = 1163126230
NOTICE = 'THIRD_PARTY_NOTICES.md'
PINNED_NOTICE_SHA256 = '99fff35e70974bc95678a1e9d5645dfb2e6c3e78a0874ebd42adf806a0980bba'


def records_for(lock):
    records = [('termux-build-recipes', lock['recipeArchive'])]
    for package in lock['packages']:
        if package.get('recipeArchive'):
            records.append((package['name'] + '-build-recipes', package['recipeArchive']))
        sources = package.get('sources')
        if sources is None:
            sources = ([{'url': package['sourceArchive'], 'sha256': package['sourceSha256']}]
                       if package.get('sourceArchive') else [])
        records.extend((f"{package['name']}-{i}", source) for i, source in enumerate(sources))
    result = []
    for name, record in records:
        if not re.fullmatch(r'[0-9a-f]{64}', record['sha256']) or not record['url'].startswith('https://'):
            raise ValueError('Invalid pinned source record')
        result.append({'name': name, **record, 'archive': 'archives/' + record['sha256']})
    return result


def verify_download(bundle: Path, checksum: str, size: int):
    if bundle.stat().st_size != size:
        raise ValueError('Source bundle size mismatch')
    with bundle.open('rb') as stream:
        if hashlib.file_digest(stream, 'sha256').hexdigest() != checksum:
            raise ValueError('Source bundle SHA-256 mismatch')


def verify_members(bundle: Path, root: Path):
    fixed = {name: root / name for name in ['LICENSE', NOTICE]}
    fixed['devtools-lock.json'] = root / 'tools/devtools-lock.json'
    for name in ['prepare_devtools.py', 'prepare_devtools_sources.py', 'build_native.py', 'requirements-devtools.txt']:
        fixed['tools/' + name] = root / 'tools' / name
    for path in sorted((root / 'tools/native').glob('*')):
        if path.is_file():
            fixed['tools/native/' + path.name] = path
    expected = records_for(json.loads(fixed['devtools-lock.json'].read_bytes()))
    archives = {record['archive']: record['sha256'] for record in expected}
    with zipfile.ZipFile(bundle) as archive:
        names = archive.namelist()
        wanted = set(fixed) | set(archives) | {'SOURCES.json', 'README.txt'}
        if len(names) != len(set(names)) or set(names) != wanted:
            raise ValueError('Missing, duplicate or unexpected source bundle member')
        for name, path in fixed.items():
            if archive.getinfo(name).file_size != path.stat().st_size:
                raise ValueError('Source input size mismatch: ' + name)
            if archive.read(name) != path.read_bytes():
                raise ValueError('Source input differs from current repository: ' + name)
        if archive.getinfo('SOURCES.json').file_size > 1024 * 1024:
            raise ValueError('Source manifest is too large')
        if json.loads(archive.read('SOURCES.json')) != expected:
            raise ValueError('Source manifest differs from current lock')
        for name, digest in archives.items():
            with archive.open(name) as stream:
                if hashlib.file_digest(stream, 'sha256').hexdigest() != digest:
                    raise ValueError('Internal source SHA-256 mismatch: ' + name)


def verify(bundle: Path, root: Path, checksum: str, size: int):
    verify_download(bundle, checksum, size)
    verify_members(bundle, root)


def prepare_verified_bundle(download: Path, rebuilt: Path, root: Path) -> Path:
    # Check the complete immutable download before opening it. Never trust a
    # repository input from the old ZIP in place of a changed build input.
    verify_download(download, SHA256, SIZE)
    candidate = download
    with zipfile.ZipFile(download) as original:
        if original.namelist().count(NOTICE) != 1:
            raise ValueError('Missing or duplicate third-party notice')
        previous = original.read(NOTICE)
        current = (root / NOTICE).read_bytes()
        if previous != current:
            if not current.strip() or hashlib.sha256(previous).hexdigest() != PINNED_NOTICE_SHA256:
                raise ValueError('Unrecognized third-party notice revision')
            # Only the project-authored attribution file may be refreshed.
            # Preserve member order and timestamps. Stream large source archives.
            with zipfile.ZipFile(rebuilt, 'w') as output:
                for entry in original.infolist():
                    if entry.filename == NOTICE:
                        output.writestr(copy.copy(entry), current)
                    else:
                        with original.open(entry) as source, output.open(copy.copy(entry), 'w') as dest:
                            shutil.copyfileobj(source, dest, length=1024 * 1024)
            candidate = rebuilt
    # Reopen the exact file to be published. Require every current license,
    # recipe, tool, source hash and manifest member to match as on the normal path.
    verify_members(candidate, root)
    return candidate


def restore(root=ROOT):
    output = root / 'artifacts/devtools-corresponding-source.zip'
    output.parent.mkdir(parents=True, exist_ok=True)
    pending = output.with_suffix('.recovery-partial')
    rebuilt = output.with_suffix('.recovery-rebuilt')
    try:
        request = urllib.request.Request(URL, headers={'User-Agent': 'mobile-codex-source-recovery/1'})
        with urllib.request.urlopen(request, timeout=180) as source, pending.open('wb') as target:
            if not source.geturl().startswith('https://'):
                raise ValueError('Source recovery requires HTTPS')
            total = 0
            while block := source.read(1024 * 1024):
                total += len(block)
                if total > SIZE:
                    raise ValueError('Source bundle exceeds pinned size')
                target.write(block)
        candidate = prepare_verified_bundle(pending, rebuilt, root)
        candidate.replace(output)
        print('Recovered verified corresponding sources with current project notices')
        return output
    finally:
        pending.unlink(missing_ok=True)
        rebuilt.unlink(missing_ok=True)


if __name__ == '__main__':
    restore()
