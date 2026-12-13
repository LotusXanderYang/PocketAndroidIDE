"""Execute the packaged M0 recipe with Android ARM64 programs under QEMU."""
import argparse
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[2]
BUILD = Path('/build/esp32s3')
PROFILE = BUILD / 'm0-profile'
WORK = BUILD / 'profile-smoke'
TOOLS = BUILD / 'android'
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--packaged-tools', action='store_true')
parser.add_argument('--source', type=Path, help='Already prepared C++ translation unit (PrepareSketch output)')
parser.add_argument('--case', default='default', help='Separate output directory for an editable-source test case')
parser.add_argument('--expect-compile-failure', action='store_true')
options = parser.parse_args()
if not options.case.replace('-', '').replace('_', '').isalnum():
    parser.error('Invalid case name')
WORK = BUILD / ('profile-smoke-' + options.case)
print('Copying profile to native Linux filesystem for representative I/O', flush=True)
with zipfile.ZipFile(ROOT / '.toolchain/esp32-android-port/esp32-compiler-data.zip') as archive:
    archive.extractall(PROFILE)
WORK.mkdir(exist_ok=True)
if options.source:
    prepared = options.source.read_text(encoding='utf-8')
    marker = '#line 1 "sketch.cpp"\n'
    if marker not in prepared:
        raise ValueError('Use PrepareSketch output for --source')
    (WORK / 'sketch.cpp').write_text(prepared.split(marker, 1)[1], encoding='utf-8')
    (WORK / 'sketch.generated.cpp').write_text(prepared, encoding='utf-8')
else:
    shutil.copyfile(PROFILE / 'sketch.cpp', WORK / 'sketch.cpp')
recipe = json.loads((PROFILE / 'profile.json').read_text())


def args(items, compiling=False):
    return [(('${TASK}/sketch.generated.cpp' if options.source and compiling and x == '${TASK}/sketch.cpp' else x)
             .replace('${PROFILE}', str(PROFILE)).replace('${TASK}', str(WORK))) for x in items]


env = os.environ.copy()
def driver(phase):
    if not options.packaged_tools:
        return ['qemu-aarch64', str(TOOLS / 'bin/xtensa-esp32s3-elf-g++'), '-wrapper', '/usr/bin/qemu-aarch64']
    native = BUILD / 'apk-native'
    pid = WORK / (phase + '-' + str(os.getpid()) + '.pid')
    env['GCC_EXEC_PREFIX'] = str(native) + '/'
    env['POCKET_ESP_EMULATOR'] = '/usr/bin/qemu-aarch64'
    return ['qemu-aarch64', str(native / 'libesp_dispatch.so'), '--driver', str(native), str(pid),
            'libesp_gpp.so', '-B' + str(native) + '/', '-wrapper',
            '/usr/bin/qemu-aarch64,' + str(native / 'libesp_dispatch.so') + ',' + str(native)]
print('Compiling actual Arduino sketch with Android ARM64 GCC', flush=True)
compile_run = subprocess.run(driver('compile') + ['-fdiagnostics-color=never', '-fmessage-length=0']
                             + args(recipe['compileArgs'], compiling=True), cwd=WORK, timeout=600, env=env,
                             stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
out = ROOT / '.toolchain/esp32-android-port/m1-tests' / options.case
out.mkdir(parents=True, exist_ok=True)
(out / 'compile.log').write_text(compile_run.stdout, encoding='utf-8')
if options.expect_compile_failure:
    if compile_run.returncode == 0 or 'sketch.cpp:' not in compile_run.stdout or 'error:' not in compile_run.stdout:
        raise RuntimeError('Expected an editor-located compiler error: ' + compile_run.stdout)
    print(compile_run.stdout, flush=True)
    print('Expected editor compile failure passed; no linking attempted', flush=True)
    raise SystemExit(0)
if compile_run.returncode != 0:
    raise RuntimeError('Compiler failed: ' + compile_run.stdout)
obj = (WORK / 'sketch.o').read_bytes()
assert obj[:6] == b'\x7fELF\x01\x01' and struct.unpack_from('<H', obj, 18)[0] == 94
print('Object passed: ELF32 little-endian Xtensa', flush=True)
specs = WORK / 'direct-ld.specs'
ld = BUILD / 'apk-native/libesp_ld.so' if options.packaged_tools else TOOLS / 'bin/xtensa-esp32s3-elf-ld'
specs.write_text('*linker:\n' + str(ld) + '\n')
print('Linking actual Arduino sketch with Android ARM64 ld', flush=True)
subprocess.run(driver('link') + ['-specs=' + str(specs)] + args(recipe['linkArgs']), check=True, cwd=WORK, timeout=600, env=env)
elf = (WORK / 'sketch.elf').read_bytes()
assert elf[:6] == b'\x7fELF\x01\x01' and struct.unpack_from('<H', elf, 18)[0] == 94
print('Arduino ELF passed: ELF32 little-endian Xtensa', flush=True)
if options.case == 'default':
    out = ROOT / '.toolchain/esp32-android-port/emulated-build'
out.mkdir(exist_ok=True)
shutil.copyfile(WORK / 'sketch.elf', out / 'sketch.elf')
shutil.copyfile(WORK / 'sketch.o', out / 'sketch.o')
print('Saved ELF:', out / 'sketch.elf', flush=True)
