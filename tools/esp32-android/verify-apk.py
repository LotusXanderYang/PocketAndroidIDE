"""Check the delivered compiler APK against its native/data manifest."""
import argparse
import hashlib
import json
import struct
from pathlib import Path
import zipfile

ROOT = Path(__file__).resolve().parents[2]


def check_arm64(data, name):
    if data[:6] != b'\x7fELF\x02\x01' or struct.unpack_from('<H', data, 18)[0] != 183:
        raise ValueError('Expected ARM64 ELF: ' + name)
    offset, = struct.unpack_from('<Q', data, 32)
    stride, count = struct.unpack_from('<HH', data, 54)
    if stride < 56 or offset + stride * count > len(data):
        raise ValueError('Invalid program headers: ' + name)
    loads = 0
    for i in range(count):
        kind, _, start, address, _, size, mem, align = struct.unpack_from('<II6Q', data, offset + i * stride)
        if kind == 3:
            raise ValueError('Unexpected ELF interpreter: ' + name)
        if kind != 1:
            continue
        loads += 1
        if start + size > len(data) or mem < size or align & (align-1):
            raise ValueError('Invalid load segment: ' + name)
        for page in (4096, 16384):
            if align < page or (address-start) % page:
                raise ValueError(f'Incompatible PT_LOAD for {page} byte pages: {name}')
    if not loads:
        raise ValueError('Missing PT_LOAD: ' + name)
    return loads


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    parser.add_argument('--report', type=Path)
    parser.add_argument('--version-name', help='Version independently checked with aapt2')
    args = parser.parse_args()
    with zipfile.ZipFile(args.apk) as archive:
        loads = {}
        manifest = json.loads(archive.read('assets/compiler-manifest.json'))
        assert hashlib.sha256(archive.read('assets/esp32-compiler.zip')).hexdigest() == manifest['sha256']
        for name, expected in manifest['programs'].items():
            data = archive.read('lib/arm64-v8a/' + name)
            loads[name] = check_arm64(data, name)
            assert len(data) == expected['bytes'], name
            assert hashlib.sha256(data).hexdigest() == expected['sha256'], name
        assert len(manifest['programs']) == 11
        assert not any(name.lower().endswith(('.exe', '.dll')) for name in archive.namelist())
    report = {
        'apk': args.apk.name,
        'bytes': args.apk.stat().st_size,
        'sha256': hashlib.sha256(args.apk.read_bytes()).hexdigest(),
        'versionName': args.version_name,
        'nativeProgramsVerified': len(manifest['programs']),
        'staticLoadSegments4k16k': loads,
        'dataManifest': manifest,
        'payloadHashesVerified': True,
        'otherValidation': 'Protocol, compilation and device tests are recorded separately; this script checks APK payloads only.',
        'physicalAndroidCompilationVerified': False,
        'physicalFlashingEvidence': 'This payload check does not establish device results; see docs/ESP32-S3-DEVICE-TEST-2026-12-05.md for the tested APK',
    }
    if args.report:
        args.report.write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print('APK payload verified:', report['bytes'], 'bytes; SHA-256', report['sha256'])
    print('Static ARM64 PT_LOAD 4/16 KiB:', len(loads), 'programs,', sum(loads.values()), 'segments')


if __name__ == '__main__':
    main()
