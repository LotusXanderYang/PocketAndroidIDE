"""Compile and link UsbHello with Android host tools under QEMU, not desktop GCC."""
import json
from pathlib import Path
import re
import shlex
import subprocess

ROOT = Path(__file__).resolve().parents[2]
BUILD = Path('/build/esp32s3')
TOOLS = BUILD / 'android'
WORK = BUILD / 'reference-smoke'
WORK.mkdir(exist_ok=True)
database = json.loads((ROOT / '.toolchain/esp32-m0/reference-build/compile_commands.json').read_text(encoding='utf-8'))
entry = next(x for x in database if x['file'].endswith('UsbHello.ino.cpp'))
windows_root = re.sub('/+', '/', entry['directory'].replace('\\', '/'))


def mapped(value):
    return re.sub('/+', '/', value.replace('\\', '/')).replace(windows_root, str(ROOT))


driver = ['qemu-aarch64', str(TOOLS / 'bin/xtensa-esp32s3-elf-g++'), '-wrapper', '/usr/bin/qemu-aarch64']
runtime = ROOT / '.toolchain/esp32-m0/arduino-data/packages/esp32/tools/esp-xs3/2302'
include = runtime / 'xtensa-esp32s3-elf/include'
extra = []
for directory in [include / 'c++/12.2.0', include / 'c++/12.2.0/xtensa-esp32s3-elf',
                  include / 'c++/12.2.0/backward', include]:
    extra += ['-isystem', str(directory)]
compile_args = [mapped(x) for x in entry['arguments'][1:]]
compile_args[compile_args.index('-o') + 1] = str(WORK / 'UsbHello.o')
print('Compiling Arduino sketch with Android ARM64 GCC under QEMU', flush=True)
subprocess.run(driver + extra + compile_args, check=True, cwd=WORK)
blob = (WORK / 'UsbHello.o').read_bytes()
assert blob[:6] == b'\x7fELF\x01\x01' and int.from_bytes(blob[18:20], 'little') == 94
print('Object verified: ELF32 little-endian Xtensa', flush=True)
line = next(x for x in (ROOT / '.toolchain/esp32-android-port/reference-verbose.log').read_text(
    encoding='utf-8', errors='replace').splitlines() if '--start-group' in x)
link_args = [mapped(x) for x in shlex.split(line.replace('\\', '/'))[1:]]
old_object = mapped(entry['arguments'][entry['arguments'].index('-o') + 1])
link_args = [x.replace(old_object, str(WORK / 'UsbHello.o')) for x in link_args]
link_args[link_args.index('-o') + 1] = str(WORK / 'UsbHello.elf')
specs = WORK / 'direct-ld.specs'
specs.write_text('*linker:\n' + str(TOOLS / 'bin/xtensa-esp32s3-elf-ld') + '\n')
link_extra = ['-specs=' + str(specs), '-L' + str(runtime / 'lib/gcc/xtensa-esp32s3-elf/12.2.0'),
              '-L' + str(runtime / 'xtensa-esp32s3-elf/lib')]
print('Linking with Android ARM64 ld under QEMU', flush=True)
subprocess.run(driver + link_extra + link_args, check=True, cwd=WORK)
elf = (WORK / 'UsbHello.elf').read_bytes()
assert elf[:6] == b'\x7fELF\x01\x01' and int.from_bytes(elf[18:20], 'little') == 94
print('Linked Arduino ELF verified: ELF32 little-endian Xtensa', flush=True)
