"""Repackage unmodified Arduino-ESP32 3.0.7 library sources from the local Arduino installation."""
from pathlib import Path
import hashlib
import io
import zipfile

ROOT = Path(__file__).resolve().parents[2]
LIBS = ROOT / '.toolchain/esp32-m0/arduino-data/packages/esp32/hardware/esp32/3.0.7/libraries'
LICENSES = ROOT / '.toolchain/termux-packages/packages/termux-licenses/LICENSES'
OUT = ROOT / 'packaging/esp32-android/standard-assets/esp32-libraries'
NAMES = ('Wire', 'SPI', 'Preferences', 'Ticker', 'EEPROM', 'FS', 'SD', 'SPIFFS', 'LittleFS',
         'Network', 'WiFi', 'NetworkClientSecure', 'HTTPClient', 'WebServer')


def package(name):
    base = LIBS / name
    files = {'library.properties': (base / 'library.properties').read_bytes()}
    if b'version=3.0.7' not in files['library.properties']:
        raise ValueError(name + ' version mismatch')
    for path in (base / 'src').rglob('*'):
        if not path.is_file():
            continue
        if path.suffix not in ('.cpp', '.h', '.c', '.hpp') or path.is_symlink():
            raise ValueError(path)
        files[path.relative_to(base).as_posix()] = path.read_bytes()
    if len(files) == 1:
        raise ValueError(name + ' missing source')
    files['NOTICE.txt'] = (
        f'Arduino-ESP32 3.0.7 / {name}\n'
        f'https://github.com/espressif/arduino-esp32/tree/3.0.7/libraries/{name}\n'
        'This copy contains the original library.properties and src tree. Examples are not included.\n'
        'See the individual source files for their authors, copyright and license notices.\n'
        'The accompanying license texts are provided for reference. They do not change any file license.\n'
    ).encode()
    files['LICENSE.txt'] = b'\n\n'.join((LICENSES / key).read_bytes() for key in ('LGPL-2.1.txt','Apache-2.0.txt'))
    target = io.BytesIO()
    with zipfile.ZipFile(target, 'w') as z:
        for filename, data in sorted(files.items()):
            data.decode('utf-8')
            entry = zipfile.ZipInfo(name + '/' + filename, (2026,12,27,0,0,0))
            z.writestr(entry, data, compress_type=zipfile.ZIP_DEFLATED)
    result = target.getvalue()
    print(name, len(files)-3, 'sources', len(result), 'bytes', hashlib.sha256(result).hexdigest()[:12])
    return result


if __name__ == '__main__':
    OUT.mkdir(parents=True, exist_ok=True)
    for name in NAMES:
        data = package(name)
        destination = OUT / (name + '.zip')
        if destination.exists() and destination.read_bytes() != data:
            raise ValueError('Existing archive differs: ' + name)
        if not destination.exists():
            destination.write_bytes(data)
