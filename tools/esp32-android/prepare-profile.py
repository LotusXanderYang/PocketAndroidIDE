"""Prepare the fixed S3/USB-OTG M0 data profile; never package desktop executables."""
import hashlib
import json
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[2]
CACHE = ROOT / '.toolchain/esp32-android-port'
OUT = CACHE / 'profile'
DATA = ROOT / '.toolchain/esp32-m0/arduino-data/packages/esp32'
SDK = DATA / 'tools/esp32-arduino-libs/idf-release_v5.1-632e0c2a/esp32s3'
TARGET = DATA / 'tools/esp-xs3/2302'
CORE = DATA / 'hardware/esp32/3.0.7'
REFERENCE = ROOT / '.toolchain/esp32-m0/reference-build'


def copy_tree(source, dest):
    shutil.copytree(source, dest, dirs_exist_ok=True)


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    for name in ('include', 'lib', 'ld', 'flags', 'qio_qspi'):
        copy_tree(SDK / name, OUT / 'sdk' / name)
    copy_tree(TARGET / 'xtensa-esp32s3-elf/include', OUT / 'target/include')
    copy_tree(TARGET / 'xtensa-esp32s3-elf/lib', OUT / 'target/lib')
    gcc = TARGET / 'lib/gcc/xtensa-esp32s3-elf/12.2.0'
    for name in ('include', 'include-fixed'):
        copy_tree(gcc / name, OUT / 'gcc' / name)
    (OUT / 'gcc').mkdir(exist_ok=True)
    for path in gcc.glob('*.a'):
        shutil.copyfile(path, OUT / 'gcc' / path.name)
    for path in gcc.glob('*.o'):
        shutil.copyfile(path, OUT / 'gcc' / path.name)
    copy_tree(CORE / 'cores/esp32', OUT / 'core')
    copy_tree(CORE / 'variants/esp32s3', OUT / 'variant')
    generated_files(REFERENCE, CACHE / 'reference-verbose.log', OUT)
    package_profile()


def generated_files(REFERENCE, log, OUT):
    shutil.copyfile(REFERENCE / 'core/core.a', OUT / 'core.a')
    shutil.copyfile(REFERENCE / 'UsbHello.ino.bootloader.bin', OUT / 'bootloader.bin')
    shutil.copyfile(REFERENCE / 'UsbHello.ino.partitions.bin', OUT / 'partitions.bin')
    shutil.copyfile(CORE / 'tools/partitions/boot_app0.bin', OUT / 'boot_app0.bin')
    (OUT / 'image-header.bin').write_bytes((REFERENCE / 'UsbHello.ino.bin').read_bytes()[:24])
    for name in ('build_opt.h', 'file_opts'):
        (OUT / name).write_text('', encoding='utf-8')
    source = (ROOT / 'esp32-probe/examples/UsbHello/UsbHello.ino').read_text(encoding='utf-8')
    source = source.replace('Pocket ESP32-S3 USB M0', 'Pocket ESP32-S3 Android M0')
    (OUT / 'sketch.cpp').write_text(source, encoding='utf-8')
    db = json.loads((REFERENCE / 'compile_commands.json').read_text(encoding='utf-8'))
    entry = next(x for x in db if x['file'].endswith('UsbHello.ino.cpp'))
    windows_root = re.sub('/+', '/', entry['directory'].replace('\\', '/'))

    def normalized(value):
        return re.sub('/+', '/', value.replace('\\', '/')).replace(windows_root, ROOT.as_posix())

    mappings = {
        (REFERENCE / 'sketch/UsbHello.ino.cpp.o').as_posix(): '${TASK}/sketch.o',
        (REFERENCE / 'sketch/UsbHello.ino.cpp').as_posix(): '${TASK}/sketch.cpp',
        (REFERENCE / 'core/core.a').as_posix(): '${PROFILE}/core.a',
        (REFERENCE / 'UsbHello.ino.elf').as_posix(): '${TASK}/sketch.elf',
        (REFERENCE / 'UsbHello.ino.map').as_posix(): '${TASK}/sketch.map',
        (REFERENCE / 'build_opt.h').as_posix(): '${PROFILE}/build_opt.h',
        (REFERENCE / 'file_opts').as_posix(): '${PROFILE}/file_opts',
        SDK.as_posix(): '${PROFILE}/sdk',
        (CORE / 'cores/esp32').as_posix(): '${PROFILE}/core',
        (CORE / 'variants/esp32s3').as_posix(): '${PROFILE}/variant',
        (ROOT / 'esp32-probe/examples/UsbHello').as_posix(): '${TASK}',
    }

    def mapped(value):
        value = normalized(value)
        for before, after in sorted(mappings.items(), key=lambda p: -len(p[0])):
            value = value.replace(before, after)
        if ROOT.as_posix() in value:
            raise ValueError('Unmapped desktop path: ' + value)
        return value

    compile_args = [mapped(x) for x in entry['arguments'][1:]]
    compile_args = [x.replace('ARDUINO_HOST_OS="windows"', 'ARDUINO_HOST_OS="android"') for x in compile_args]
    extra = []
    for directory in ('target/include/c++/12.2.0', 'target/include/c++/12.2.0/xtensa-esp32s3-elf',
                      'target/include/c++/12.2.0/backward', 'target/include', 'gcc/include', 'gcc/include-fixed'):
        extra += ['-isystem', '${PROFILE}/' + directory]
    line = next(x for x in log.read_text(encoding='utf-8', errors='replace').splitlines()
                if '--start-group' in x)
    link_args = [mapped(x) for x in shlex.split(line.replace('\\', '/'))[1:]]
    direct = []
    for item in link_args:
        if item == '@${PROFILE}/sdk/flags/ld_flags':
            # The Android host GCC is built without LTO. collect2 normally
            # consumes this flag; direct GNU ld must not receive it.
            direct += [x for x in shlex.split((SDK / 'flags/ld_flags').read_text()) if x != '-fno-lto']
        else:
            direct.append(item)
    link_args = direct
    link_args = ['-B${PROFILE}/gcc/', '-B${PROFILE}/target/lib/', '-L${PROFILE}/gcc', '-L${PROFILE}/target/lib'] + link_args
    recipe = {'schemaVersion': 1, 'chip': 'esp32s3', 'core': '3.0.7', 'usb': 'USB-OTG TinyUSB CDC',
              'flashBytes': 4 * 1024 * 1024, 'psram': False, 'precompiledCore': True,
              'compileArgs': extra + compile_args, 'linkArgs': link_args, 'ltoSupported': False}
    (OUT / 'profile.json').write_text(json.dumps(recipe, indent=2) + '\n', encoding='utf-8')


def package_profile():
    (OUT / 'licenses').mkdir(exist_ok=True)
    for name in ('LICENSE.md', 'LICENSE', 'COPYING', 'NOTICE'):
        if (CORE / name).is_file():
            shutil.copyfile(CORE / name, OUT / 'licenses' / ('arduino-' + name))
    strip = TARGET / 'bin/xtensa-esp32s3-elf-strip.exe'
    archives = [p for p in OUT.rglob('*') if p.suffix in ('.a', '.o')]
    print('Removing target debug data from', len(archives), 'generated profile archives', flush=True)
    for path in archives:
        subprocess.run([str(strip), '--strip-debug', str(path)], check=True, stdout=subprocess.DEVNULL)
    archive = CACHE / 'esp32-compiler-data.zip'
    with zipfile.ZipFile(archive, 'w', compression=zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for path in sorted(OUT.rglob('*')):
            if path.is_file():
                if path.suffix.lower() in ('.exe', '.dll'):
                    raise RuntimeError('Desktop executable in profile: ' + str(path))
                z.write(path, path.relative_to(OUT).as_posix())
    print('Profile archive:', archive, archive.stat().st_size, hashlib.sha256(archive.read_bytes()).hexdigest())
    print('Uncompressed bytes:', sum(p.stat().st_size for p in OUT.rglob('*') if p.is_file()))


if __name__ == '__main__':
    main()
