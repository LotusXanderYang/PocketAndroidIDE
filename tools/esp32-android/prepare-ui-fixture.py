"""Make an unsigned x86-emulator UI fixture by omitting ARM64 executables.

This fixture cannot compile firmware and must never be delivered as the real APK.
Sign with the same debug certificate before installing the instrumentation APK.
"""
import argparse
from pathlib import Path
import zipfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('apk', type=Path)
parser.add_argument('fixture', type=Path)
args = parser.parse_args()
if args.apk.resolve() == args.fixture.resolve():
    parser.error('Keep the production APK intact')
with zipfile.ZipFile(args.apk) as source, zipfile.ZipFile(args.fixture, 'w') as target:
    for entry in source.infolist():
        if not entry.filename.startswith(('lib/', 'META-INF/')):
            target.writestr(entry, source.read(entry.filename))
print('UI-only unsigned fixture created; ARM64 compiler executables intentionally absent')
