"""Match the actual RC1 Python and C/C++ payloads to locked package bytes, without installing a .deb."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import tarfile
import zipfile

root = Path(__file__).resolve().parents[1]
cache = root/'.toolchain'
report = cache/'release-inputs'
sha = lambda data: hashlib.sha256(data).hexdigest()
python = 'com.example.pocketpythonide'
cpp = 'com.termux'


def payload(deb):
    if not deb.startswith(b'!<arch>\n'):
        raise ValueError('Not a Debian archive')
    offset = 8
    while offset < len(deb):
        name = deb[offset:offset+16].rstrip(b' /')
        size = int(deb[offset+48:offset+58])
        if size < 0 or deb[offset+58:offset+60] != b'`\n':
            raise ValueError('Malformed .deb')
        offset += 60
        if name == b'data.tar.xz':
            return io.BytesIO(deb[offset:offset+size])
        offset += size + size%2
    raise ValueError('Missing data.tar.xz')


def packages(language):
    if language == 'cpp':
        compile_lock = json.loads((root/'packs/cpp/toolchain-lock.json').read_bytes())['packages']
        full = json.loads((root/'packs/cpp/lldb-toolchain-lock.json').read_bytes())['packages']
        for name, row in compile_lock.items():
            if row['sha256'] != full[name]['sha256']:
                raise ValueError(name)
        for name, row in full.items():
            directory = 'stage5-probe/official-debs' if name in compile_lock else 'stage8-probe/debs'
            yield name, row, cache/directory/Path(row['filename']).name
    else:
        full = json.loads((root/'app/src/main/assets/runtime.json').read_bytes())['packages']
        required = {d['name'] for d in json.loads(
            (root/'packs/python/src/main/res/raw/pack_manifest.json').read_bytes())['dependencies']}
        for row in full:
            if row['name'] in required:
                name = row['name']
                required.remove(name)
                path, = (cache/'runtime-debs').glob(name+'_*.deb')
                yield name, row, path
        if required:
            raise ValueError(required)


def check(folder, lang):
    src, dst, bundle = ((python, 'com.example.pocketpythonstd', 'runtime') if lang == 'python'
                        else (cpp, 'org.idecpp', 'toolchain'))
    with zipfile.ZipFile(folder/(lang+'-1.0.0-rc.1.apk')) as apk:
        raw = apk.read('assets/'+bundle+'.zip')
        if sha(raw) != json.loads(apk.read('assets/'+bundle+'.json'))['asset_sha256']:
            raise ValueError('Asset mismatch')
        with zipfile.ZipFile(io.BytesIO(raw)) as z:
            files = {n: sha(z.read(n)) for n in z.namelist()}
            if len(files) != len(z.namelist()):
                raise ValueError('Duplicate archive member')
        if lang == 'python':
            bridge = 'usr/lib/python3.14/site-packages/python_pack_bridge.py'
            if files.pop(bridge) != sha((root/'packs/python/python_pack_bridge.py').read_bytes()):
                raise ValueError(bridge)
        else:
            for name in ['libclang_exec', 'liblld_exec', 'liblldb_dap', 'liblldb_server', 'libc++_shared']:
                path = 'lib/arm64-v8a/'+name+'.so'
                files['apk/'+path] = sha(apk.read(path))
    found = {}
    inputs = {}
    wanted = set(files.values())
    prefix = 'data/data/'+src+'/files/usr/'
    for name, row, path in packages(lang):
        deb = path.read_bytes()
        if sha(deb) != row['sha256']:
            raise ValueError('Package mismatch '+name)
        inputs[name] = {'version':row['version'], 'sha256':row['sha256']}
        with tarfile.open(fileobj=payload(deb), mode='r|xz') as archive:
            for member in archive:
                p = member.name.removeprefix('./')
                if not member.isfile() or not p.startswith(prefix):
                    continue
                contents = archive.extractfile(member).read()
                digest = sha(contents.replace(src.encode(), dst.encode()))
                if digest in wanted:
                    found.setdefault(digest, []).append([name,p[len(prefix):]])
    missing = [n for n,d in files.items() if d not in found]
    if missing:
        raise ValueError(f'{lang}: {len(missing)} unmatched, first {missing[:8]}')
    print(lang, len(inputs), 'verified packages,',len(files),'payloads matched after prefix relocation')
    return {'packages': inputs, 'members': {n:found[d] for n,d in sorted(files.items())}}


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('folder',type=Path)
    args = parser.parse_args()
    result = {lang:check(args.folder,lang) for lang in ('python','cpp')}
    report.mkdir(exist_ok=True,parents=True)
    (report/'origins.json').write_text(json.dumps(result, indent=2, sort_keys=True)+'\n',encoding='utf-8')
