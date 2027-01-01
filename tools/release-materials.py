"""Assemble local source and notice bundles from pinned project inputs. Never searches arbitrary paths."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import tarfile
import tempfile
import zipfile

root = Path(__file__).resolve().parents[1]
cache = root/'.toolchain/release-inputs'
dest = root/'artifacts/release-1.0-prep'
locks = root/'packaging/release/inputs.json'
records = json.loads(locks.read_bytes())
target_notice = root/'packs/arduino-esp32/src/main/assets/licenses/esp32-target.txt'
sha = lambda data: hashlib.sha256(data).hexdigest()


def digest(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


def checked(path, expected):
    if not path.is_file() or digest(path) != expected:
        raise ValueError('Input mismatch '+str(path))
    return path


def licenses(path):
    def selected(name):
        return bool(re.fullmatch(r'(license|licence|notice|copying)([._-][^/]*)?',name,re.I)
                    or name in ('docs/license.txt', 'tlsf.h'))
    if path.suffix == '.zip':
        with zipfile.ZipFile(path) as z:
            for name in sorted(z.namelist()):
                if selected(name):
                    yield name,z.read(name)
    else:
        with tarfile.open(path) as t:
            for member in sorted(t.getmembers(), key=lambda m:m.name):
                name = member.name.partition('/')[2]
                if member.isfile() and selected(name):
                    yield name,t.extractfile(member).read()


def esp_inputs():
    files = {}
    chunks = [b'ESP32-S3 / upstream notices\n'
              b'Includes build dependencies. Individual file notices and original licenses remain applicable.\n']
    for group in ('upstream','esp'):
        for name, info in sorted(records[group].items()):
            if group == 'upstream' and name.removesuffix('.tar.gz') not in (
                    'newlib','esp-idf','tinyusb','arduino-sdk','crosstool','lib-builder'):
                continue
            folder = 'upstream' if group=='upstream' else 'esp-components'
            filename = info.get('file', name)
            path = checked(cache/folder/filename,info['sha256'])
            files[folder+'/'+filename] = path
            if 'checksumsSha256' in info:
                checksum = path.with_suffix('.checksums.json')
                files[folder+'/'+checksum.name] = checked(checksum,info['checksumsSha256'])
            notices = list(licenses(path))
            if not notices and filename != 'lib-builder.tar.gz':
                raise ValueError('Review missing notice: '+filename)
            for member, text in notices:
                chunks += [('\n\n==== '+name+' / '+member+' ====\n'+info['url']+'\n\n').encode(),text]
    files['packaging/release/inputs.json'] = locks
    return files,b''.join(chunks)


def language_inputs():
    files = {'packaging/release/inputs.json':locks}
    recipes = {}
    for key in ('termux-python','termux-cpp'):
        name = key+'.tar.gz'
        item = records['upstream'][name]
        archive = checked(cache/'upstream'/name,item['sha256'])
        files['upstream/'+name] = archive
        with tarfile.open(archive) as t:
            recipes[key] = {m.name.partition('/')[2]:t.extractfile(m).read() for m in t
                            if m.isfile() and m.name.endswith('/build.sh')}
    for name, members in records['termux'].items():
        recipe = recipes['termux-python']['packages/'+name+'/build.sh']
        if name=='ncurses':
            for sub in ('kitty','alacritty','foot'):
                recipe += recipes['termux-python']['x11-packages/'+sub+'/build.sh']
        with tarfile.open(cache/'termux'/(name+'.tar')) as t:
            for member, expected in members.items():
                data = t.extractfile(member).read()
                if sha(data) != expected or expected.encode() not in recipe:
                    raise ValueError('Termux recipe mismatch '+member)
                if name!='python' and expected.encode() not in recipes['termux-cpp']['packages/'+name+'/build.sh'] and name!='ncurses':
                    raise ValueError('C++ recipe mismatch '+member)
                files['sources/'+name+'/'+Path(member).name] = data
    for package, name in [('libllvm','llvm-project-21.1.8.src.tar.xz'), ('libedit','libedit-20260512-3.1.tar.gz'),
                          ('libxml2','libxml2-2.15.4.tar.xz'), ('python','Python-3.14.8.tar.xz')]:
        expected = records['upstream'][name]['sha256']
        if expected.encode() not in recipes['termux-cpp']['packages/'+package+'/build.sh']:
            raise ValueError('Upstream hash not in recipe '+name)
        files['sources/'+package+'/'+name] = checked(cache/'upstream'/name,expected)
    for name, expected in records['ndk'].items():
        files['ndk/'+name] = checked(cache/'ndk'/name,expected)
    files['prefix.patch'] = checked(cache/'termux/prefix.patch',records['prefix'])
    for name in ('app/src/main/assets/runtime.json','packs/python/prepare_runtime.py',
                 'packs/python/python_pack_bridge.py','packs/python/pocket_debug_adapter.py',
                 'tools/native-runtime/build-bridge.sh','tools/native-runtime/native_python_bridge.c',
                 'tools/assemble-modern-runtime.py','packs/cpp/toolchain-lock.json',
                 'packs/cpp/lldb-toolchain-lock.json','packs/cpp/prepare_runtime.py',
                 'packs/cpp/build-native.ps1','packs/cpp/native/lld_wrapper.c',
                 'packs/cpp/probe/src/project_runner.c','packs/cpp/probe/extract_lldb_runtime.py',
                 'packs/cpp/probe/extract_locked_toolchain.py','tools/verify-pack-origins.py'):
        files[name] = root/name
    for name in ('cpp','python'):
        assets = root/'packs'/name/'src/main/assets'
        files['notices/'+name+'/THIRD_PARTY_NOTICES.md'] = assets/'THIRD_PARTY_NOTICES.md'
        for folder in ('licenses','upstream-notices'):
            for file in (assets/folder).rglob('*'):
                if file.is_file() and not file.is_symlink():
                    files['notices/'+name+'/'+file.relative_to(assets).as_posix()] = file
    origins = json.loads((cache/'origins.json').read_bytes())
    for key, counts in [('python',(16,683)),('cpp',(30,4410))]:
        row = origins[key]
        if (len(row['packages']),len(row['members'])) != counts or not all(row['members'].values()):
            raise ValueError('Incomplete package origins '+key)
        for variants in row['members'].values():
            if not all(package in row['packages'] for package, _ in variants):
                raise ValueError('Missing package archive record')
    python = root/'packs/python/src/main'
    manifest = json.loads((python/'res/raw/pack_manifest.json').read_bytes())
    versions = {r['name']:r['version'] for r in manifest['dependencies']}
    if versions != {k:v['version'] for k,v in origins['python']['packages'].items()}:
        raise ValueError('Python manifest versions do not match selected packages')
    with zipfile.ZipFile(python/'assets/runtime.zip') as z:
        if sha(z.read('usr/etc/tls/cert.pem')).encode() not in recipes['termux-python']['packages/ca-certificates/build.sh']:
            raise ValueError('Certificate bundle mismatch')
    files['inventory/origins.json'] = cache/'origins.json'
    return files


def save(files, name):
    dest.mkdir(exist_ok=True,parents=True)
    for common in ('LICENSE','THIRD_PARTY_NOTICES.md','docs/RELEASE-1.0-SOURCES.md','tools/release-materials.py'):
        files[common] = root/common
    with tempfile.TemporaryDirectory(dir=dest) as tmp:
        stage = Path(tmp)/(name+'.zip')
        rows = []
        with zipfile.ZipFile(stage,'w') as z:
            for member,item in sorted(files.items()):
                if ('..' in Path(member).parts or member.startswith('/') or '\\' in member
                        or member.lower().endswith(('.apk','.p12','.keystore','.jks','.log','.pyc'))):
                    raise ValueError(member)
                info = zipfile.ZipInfo(member)
                if isinstance(item,bytes):
                    z.writestr(info,item)
                    value = sha(item)
                else:
                    with item.open('rb') as src, z.open(info,'w') as dst:
                        shutil.copyfileobj(src,dst)
                    value = digest(item)
                rows.append(value+'  '+member)
            z.writestr(zipfile.ZipInfo('SHA256SUMS.txt'),'\n'.join(rows)+'\n')
        with zipfile.ZipFile(stage) as z:
            for row in rows:
                with z.open(row[66:]) as f:
                    if hashlib.file_digest(f,'sha256').hexdigest() != row[:64]:
                        raise ValueError(row)
        value = digest(stage)
        target = dest/(name+'-'+value[:12]+'.zip')
        if not target.exists():
            stage.rename(target)
        checked(target,value)
        target.with_suffix('.sha256').write_text(value+'  '+target.name+'\n',encoding='ascii')
        print(target.name,len(rows),'entries',target.stat().st_size,'bytes',value)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--write-notices',action='store_true')
    parser.add_argument('--bundle',action='store_true')
    args = parser.parse_args()
    esp, notice = esp_inputs()
    if args.write_notices:
        target_notice.write_bytes(notice)
    checked(target_notice,sha(notice))
    esp['notices/esp32-target.txt'] = target_notice
    for name in ('tools/esp32-android/collect-target-inputs.py','tools/esp32-android/verify-reference.py',
                 'tools/esp32-android/prepare-profile.py','packaging/esp32-android/target-lock.json'):
        esp[name] = root/name
    reference = json.loads((cache/'reference.json').read_bytes())
    if len(reference)!=8 or not all(v['matches'] for v in reference.values()):
        raise ValueError('Reference rebuild incomplete')
    with zipfile.ZipFile(root/'packs/arduino-esp32/src/main/assets/esp32-compiler.zip') as z:
        for name, item in reference.items():
            if sha(z.read(name)) != item['sha256']:
                raise ValueError(name)
    esp['inventory/reference.json'] = cache/'reference.json'
    lang = language_inputs()
    print('Verified',len(esp),'ESP32 and',len(lang),'language pack inputs')
    if args.bundle:
        save(esp,'esp32-target-inputs')
        save(lang,'python-cpp-inputs')


if __name__ == '__main__':
    main()
