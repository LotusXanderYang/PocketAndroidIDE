"""Validate native inputs and package data assets for the M0 compiler probe."""
import hashlib
import json
from pathlib import Path
import shutil
import struct
import zipfile

ROOT = Path(__file__).resolve().parents[2]
CACHE = ROOT / '.toolchain/esp32-android-port'
ASSETS = ROOT / 'packs/arduino-esp32/src/main/assets'
NATIVE = ROOT / 'packs/arduino-esp32/src/main/jniLibs/arm64-v8a'


def main():
    programs = {}
    for path in sorted(NATIVE.glob('libesp_*.so')):
        data = path.read_bytes()
        if data[:6] != b'\x7fELF\x02\x01' or struct.unpack_from('<H', data, 18)[0] != 183:
            raise RuntimeError('Not Android ARM64 ELF: ' + str(path))
        ph = struct.unpack_from('<Q', data, 32)[0]
        size, count = struct.unpack_from('<HH', data, 54)
        for index in range(count):
            at = ph + index * size
            kind = struct.unpack_from('<I', data, at)[0]
            if kind == 3:
                raise RuntimeError('Unexpected dynamic interpreter: ' + path.name)
            if kind == 1 and struct.unpack_from('<Q', data, at + 48)[0] < 16384:
                raise RuntimeError('Not 16 KiB aligned: ' + path.name)
        programs[path.name] = {'bytes': len(data), 'sha256': hashlib.sha256(data).hexdigest()}
    if len(programs) < 10:
        raise RuntimeError('Native program set incomplete')
    archive = CACHE / 'esp32-compiler-data.zip'
    with zipfile.ZipFile(archive) as z:
        uncompressed = sum(i.file_size for i in z.infolist())
        files = len(z.infolist())
        if uncompressed > 256 * 1024 * 1024 or files > 20000:
            raise RuntimeError('Compiler archive exceeds Android extraction limits')
        recipe = json.loads(z.read('profile.json'))
        if any('-fno-lto' == a for a in recipe['linkArgs']):
            raise RuntimeError('collect2-only flag in direct ld recipe')
    ASSETS.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(archive, ASSETS / 'esp32-compiler.zip')
    manifest = {'schemaVersion': 1, 'chip': 'esp32s3', 'core': '3.0.7', 'buildTargetApi': 26,
                'ndkRevision': '30.0.16248370', 'hostLinkage': 'static Android Bionic',
                'physicalAndroidCompilationVerified': False,
                'sha256': hashlib.sha256(archive.read_bytes()).hexdigest(),
                'uncompressedBytes': uncompressed, 'files': files, 'programs': programs}
    (ASSETS / 'compiler-manifest.json').write_text(json.dumps(manifest, indent=2) + '\n', encoding='utf-8')
    print('Native programs:', len(programs), 'total bytes:', sum(x['bytes'] for x in programs.values()))
    print('Data zip:', archive.stat().st_size, 'unpacked:', uncompressed, 'files:', files)
    print('Manifest SHA:', manifest['sha256'])


if __name__ == '__main__':
    main()
