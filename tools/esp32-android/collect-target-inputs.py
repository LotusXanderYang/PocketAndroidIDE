"""Collect pinned ESP32-S3 SDK component materials. No extraction or execution of upstream code."""
import argparse
import configparser
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
from pathlib import Path
import re
import subprocess
import tarfile
import tempfile
import zipfile

import yaml

root = Path(__file__).resolve().parents[2]
cache = root/'.toolchain/release-inputs'
upstream = cache/'upstream'
store = cache/'esp-components'
registry = 'https://components-file.espressif.com/'
revision = '632e0c2a9fc7c754db4135dabb67f7fc6aa9fb87'


def fetch(url, dest):
    if not dest.is_file():
        if not args.fetch:
            raise FileNotFoundError(dest.name)
        dest.parent.mkdir(exist_ok=True, parents=True)
        with tempfile.TemporaryDirectory(dir=dest.parent) as temp:
            file = Path(temp)/'download'
            subprocess.run(['curl.exe', '-fsSL', '--proto', '=https', '--max-time', '150',
                            '--retry', '1', '--connect-timeout', '12', '-o', file, url], check=True)
            file.rename(dest)
    return dest


def get_sources():
    tree = json.loads(fetch('https://api.github.com/repos/espressif/esp-idf/git/trees/'+revision+
                            '?recursive=1', cache/'idf-tree.json').read_bytes())
    if tree['sha'] != revision or tree['truncated']:
        raise ValueError('Wrong IDF tree')
    with tarfile.open(upstream/'esp-idf.tar.gz') as t:
        modules = configparser.ConfigParser(interpolation=None)
        modules.read_string(t.extractfile('esp-idf-'+revision+'/.gitmodules').read().decode())
    repos = {m['path']:m['url'].removeprefix('../../').removesuffix('.git') for m in
             (modules[k] for k in modules.sections())}
    for entry in tree['tree']:
        if entry['type'] == 'commit':
            repo = repos[entry['path']]
            yield 'idf/'+repo, {'version': entry['sha'], 'repo': repo, 'path': entry['path']}
    lock = json.loads((root/'packaging/esp32-android/target-lock.json').read_bytes())[1]
    sdk = root/'.toolchain/esp32-m0/arduino-downloads/packages'/lock['archiveFileName']
    with sdk.open('rb') as f:
        if 'SHA-256:'+hashlib.file_digest(f,'sha256').hexdigest() != lock['checksum']:
            raise ValueError('SDK mismatch')
    with zipfile.ZipFile(sdk) as z:
        data = yaml.safe_load(z.read('esp32-arduino-libs/esp32s3/dependencies.lock'))
    for name, info in data['dependencies'].items():
        source = info['source']
        if source['type'] == 'idf':
            continue
        record = {'version': info['version'], 'component_hash': info.get('component_hash')}
        if source['type'] == 'git':
            record['repo'] = source['git'].removeprefix('https://github.com/').removesuffix('.git')
        elif source['type'] != 'service':
            raise ValueError(source)
        yield name, record


def check_registry(archive, checksum):
    manifest = json.loads(checksum.read_bytes())
    if manifest['algorithm'] != 'sha256':
        raise ValueError('Checksum format')
    files = {item['path']: item for item in manifest['files']}
    with zipfile.ZipFile(archive) as z:
        paths = [item.filename for item in z.infolist() if not item.is_dir()]
        if sorted(paths) != sorted(files):
            raise ValueError('Registry file list mismatch '+str(set(paths)^set(files))[:150])
        for name, item in files.items():
            if z.getinfo(name).file_size != item['size']:
                raise ValueError(name)
            with z.open(name) as stream:
                if hashlib.file_digest(stream, 'sha256').hexdigest() != item['hash']:
                    raise ValueError(name)
    return len(files)


def collect(row):
    name, data = row
    version = data['version']
    stem = name.replace('/', '__')
    try:
        if not re.fullmatch(r'[\w.-]+', stem):
            raise ValueError(name)
        if 'repo' in data:
            if not re.fullmatch(r'[\w.-]+/[\w.-]+', data['repo']) or not re.fullmatch('[0-9a-f]{40}', version):
                raise ValueError(name)
            url = 'https://codeload.github.com/'+data['repo']+'/tar.gz/'+version
            archive = fetch(url, store/(stem+'.tar.gz'))
            with tarfile.open(archive) as t:
                if not t.next().name.endswith('-'+version):
                    raise ValueError('Wrong git archive')
        else:
            metadata = fetch(registry+'components/'+name+'.json',store/(stem+'.json'))
            release = next(r for r in json.loads(metadata.read_bytes())['versions'] if r['version']==version)
            if not data['component_hash'] or data['component_hash'] != release['component_hash']:
                raise ValueError('SDK and registry disagree')
            url = registry+release['url']
            archive = fetch(url, store/(stem+'.zip'))
            checksum = fetch(registry+release['checksums'], store/(stem+'.checksums.json'))
            data['checkedFiles'] = check_registry(archive, checksum)
            data['checksumsUrl'] = registry+release['checksums']
            data['checksumsSha256'] = hashlib.sha256(checksum.read_bytes()).hexdigest()
        data.update(file=archive.name, url=url, sha256=hashlib.sha256(archive.read_bytes()).hexdigest())
    except Exception as exc:
        print(name, str(exc)[:200], flush=True)
        data['unverified'] = True
    return name, data


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--fetch', action='store_true', help='Download only missing public materials')
    args = parser.parse_args()
    rows = list(get_sources())
    with ThreadPoolExecutor(max_workers=4) as pool:
        results = dict(pool.map(collect, rows))
    if len(results) != len(rows):
        raise ValueError('Duplicate component')
    (cache/'esp-components.json').write_text(json.dumps(results, indent=2, sort_keys=True)+'\n', encoding='utf-8')
    failures = sum('unverified' in v for v in results.values())
    print(len(rows), 'components,', failures, 'unverified')
    raise SystemExit(1 if failures else 0)
