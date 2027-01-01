"""Offline source inventory for a specific RC1 Arduino APK. Never bundle personal data or SDK binaries."""
import argparse
import collections
import contextlib
import hashlib
import io
import json
from pathlib import Path
import subprocess
import tempfile
import zipfile

root = Path(__file__).resolve().parents[2]
packaging = root/'packaging/esp32-android'
cache = root/'.toolchain/esp32-m0/arduino-downloads/packages'
host = root/'.toolchain/esp32-android-port/sources'
assets = root/'packs/arduino-esp32/src/main/assets'
out = root/'artifacts/esp32-rc1-prep'
default = root/'packs/arduino-esp32/build/outputs/apk/release/arduino-esp32-release-unsigned.apk'


def check(value, label):
    if not value:
        raise ValueError(label)


def digest(p):
    with p.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


def inventory(apk, files):
    lock = json.loads((packaging/'source-lock.json').read_bytes())
    check(lock['sources'] == json.loads((packaging/'source-archives.json').read_bytes()), 'Source lock')
    for row in lock['sources']:
        path = host/row['archive']
        check(digest(path) == row['sha256'], path.name)
        files[path.relative_to(root).as_posix()] = path
    targets = []
    for row in json.loads((packaging/'target-lock.json').read_bytes()):
        path = cache/row['archiveFileName']
        check(path.stat().st_size == int(row['size']) and
              'SHA-256:'+digest(path) == row['checksum'], path.name)
        targets.append(path)
    files['upstream/'+targets[0].name] = targets[0]
    counts = collections.Counter()
    with contextlib.ExitStack() as stack:
        core, sdk, tool = [stack.enter_context(zipfile.ZipFile(p)) for p in targets]
        strip = root/'.toolchain/esp32-m0/arduino-data/packages/esp32/tools/esp-xs3/2302/bin/xtensa-esp32s3-elf-strip.exe'
        check(strip.read_bytes() == tool.read('xtensa-esp32s3-elf/bin/'+strip.name), 'Strip binary')
        work = Path(stack.enter_context(tempfile.TemporaryDirectory(dir=root/'.toolchain')))
        for name in ('versions.txt', 'esp32s3/dependencies.lock'):
            files['inventory/'+name] = sdk.read('esp32-arduino-libs/'+name)
        data = stack.enter_context(zipfile.ZipFile(apk))
        for name in data.namelist():
            if name.startswith('assets/licenses/esp32-host-tools/'):
                check(data.read(name) == (assets/name[7:]).read_bytes(), name)
                files[name] = data.read(name)
                counts['notices'] += 1
            if name.startswith('assets/esp32-libraries/') and name.endswith('.zip'):
                lib = data.read(name)
                check(lib == (packaging/'standard-assets'/name[7:]).read_bytes(), name)
                counts['libraries'] += 1
                with zipfile.ZipFile(io.BytesIO(lib)) as source:
                    for member in source.namelist():
                        if member.split('/', 1)[1] in ('NOTICE.txt', 'LICENSE.txt'):
                            continue
                        check(source.read(member) == core.read('esp32-3.0.7/libraries/'+member), member)
                        counts['libraryOriginals'] += 1
        check(counts['notices'] == 9 and counts['libraries'] == 14, 'Inventory')
        manifest = data.read('assets/compiler-manifest.json')
        check(manifest == (assets/'compiler-manifest.json').read_bytes(), 'Manifest')
        files['inventory/compiler-manifest.json'] = manifest
        raw = data.read('assets/esp32-compiler.zip')
        check(hashlib.sha256(raw).hexdigest() == json.loads(manifest)['sha256'], 'Compiler')
        profile = stack.enter_context(zipfile.ZipFile(io.BytesIO(raw)))
        mapping = {
            'core': (core, 'esp32-3.0.7/cores/esp32/'),
            'variant': (core, 'esp32-3.0.7/variants/esp32s3/'),
            'sdk': (sdk, 'esp32-arduino-libs/esp32s3/'),
            'target': (tool, 'xtensa-esp32s3-elf/xtensa-esp32s3-elf/'),
            'gcc': (tool, 'xtensa-esp32s3-elf/lib/gcc/xtensa-esp32s3-elf/12.2.0/')}
        records = {}
        processed = []
        for name in profile.namelist():
            content = profile.read(name)
            kind, _, rest = name.partition('/')
            status = 'generated-or-reference'
            if kind in mapping:
                archive, prefix = mapping[kind]
                upstream = archive.read(prefix+rest)
                if content == upstream:
                    status = 'identical'
                else:
                    check(name.endswith(('.o', '.a')), name)
                    obj = work/(str(len(processed))+Path(name).suffix)
                    obj.write_bytes(upstream)
                    processed.append((name, obj))
                    status = 'identical-after-strip-debug'
            elif name == 'boot_app0.bin':
                check(content == core.read('esp32-3.0.7/tools/partitions/boot_app0.bin'), name)
                status = 'identical'
            counts[status] += 1
            records[name] = [status, hashlib.sha256(content).hexdigest()]
        check(len(records) == json.loads(manifest)['files'], 'File count')
        for start in range(0, len(processed), 32):
            batch = processed[start:start+32]
            subprocess.run([strip, '--strip-debug', *(p for _, p in batch)], check=True,
                           stdout=subprocess.DEVNULL)
            for member, obj in batch:
                check(digest(obj) == records[member][1], 'Strip result '+member)
        files['inventory/profile.json'] = json.dumps(records, sort_keys=True, indent=2).encode()
    return dict(counts)


def build(apk):
    files = {}
    counts = inventory(apk, files)
    for name in ('build-host-tools.sh', 'export-host-tools.sh', 'dispatch.c', 'source-archives.json',
                 'gcc-libcxx-header-order.patch', 'source-lock.json', 'target-lock.json',
                 'host-smoke.c', 'test-host-libraries.sh', 'run-stage.sh'):
        files['packaging/esp32-android/'+name] = packaging/name
    for name in ('prepare-libraries.py', 'prepare-profile.py', 'fetch-sources.py', 'rc1-sources.py'):
        files['tools/esp32-android/'+name] = root/'tools/esp32-android'/name
    for name in ('LICENSE', 'docs/RC1-SOURCES.md', 'esp32-probe/examples/UsbHello/UsbHello.ino'):
        files[name] = root/name
    for name in ('LGPL-2.1.txt', 'Apache-2.0.txt'):
        files['.toolchain/termux-packages/packages/termux-licenses/LICENSES/'+name] = (
            root/'.toolchain/termux-packages/packages/termux-licenses/LICENSES'/name)
    files['inventory/summary.json'] = json.dumps(counts, sort_keys=True, indent=2).encode()
    out.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=out) as tmp:
        stage = Path(tmp)/'esp32-host-sources-1.0.0-rc.1.zip'
        with zipfile.ZipFile(stage, 'w') as archive:
            hashes = []
            for name, item in sorted(files.items()):
                payload = item.read_bytes() if isinstance(item, Path) else item
                info = zipfile.ZipInfo(name)
                info.external_attr = (0o100755 if name.endswith('.sh') else 0o100644) << 16
                archive.writestr(info, payload)
                hashes.append(hashlib.sha256(payload).hexdigest()+'  '+name)
            archive.writestr(zipfile.ZipInfo('SHA256SUMS.txt'), '\n'.join(hashes)+'\n')
        with zipfile.ZipFile(stage) as archive:
            check(archive.testzip() is None, 'Archive CRC')
        sha = digest(stage)
        final = out/stage.name
        if final.exists() and digest(final) != sha:
            final = out/(stage.stem+'-'+sha[:12]+'.zip')
        if not final.exists():
            stage.rename(final)
        check(digest(final) == sha, 'Output changed')
        final.with_suffix('.sha256').write_text(sha+'  '+final.name+'\n', encoding='ascii')
        print(counts, sha, final.name)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('apk', nargs='?', type=Path, default=default)
    build(parser.parse_args().apk)
