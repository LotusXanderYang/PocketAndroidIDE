"""Check the delivered compiler APK against its native/data manifest."""
import argparse
import hashlib
import json
from pathlib import Path
import zipfile

ROOT = Path(__file__).resolve().parents[2]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    parser.add_argument('--report', type=Path)
    parser.add_argument('--version-name', help='Version independently checked with aapt2')
    args = parser.parse_args()
    with zipfile.ZipFile(args.apk) as archive:
        manifest = json.loads(archive.read('assets/compiler-manifest.json'))
        assert hashlib.sha256(archive.read('assets/esp32-compiler.zip')).hexdigest() == manifest['sha256']
        for name, expected in manifest['programs'].items():
            data = archive.read('lib/arm64-v8a/' + name)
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
        'dataManifest': manifest,
        'payloadHashesVerified': True,
        'otherValidation': 'Protocol, compilation and device tests are recorded separately; this script checks APK payloads only.',
        'physicalAndroidCompilationVerified': False,
        'physicalFlashingEvidence': 'This payload check does not establish device results; see docs/ESP32-S3-DEVICE-TEST-2026-12-05.md for the tested APK',
    }
    if args.report:
        args.report.write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print('APK payload verified:', report['bytes'], 'bytes; SHA-256', report['sha256'])


if __name__ == '__main__':
    main()
