"""Rebuild the eight generated S3 profile entries with the original Windows Arduino CLI."""
import hashlib
import json
import os
from datetime import datetime, timezone
from pathlib import Path
import runpy
import subprocess
import tempfile
import zipfile

root = Path(__file__).resolve().parents[2]
tools = root/'.toolchain/esp32-m0'
profile = runpy.run_path(str(Path(__file__).with_name('prepare-profile.py')))
report = root/'.toolchain/release-inputs'
cli = tools/'cli-1.2.2/arduino-cli.exe'
fqbn = ('esp32:esp32:esp32s3:USBMode=default,CDCOnBoot=cdc,FlashMode=qio,'
        'FlashSize=4M,PartitionScheme=default,PSRAM=disabled')
entries = ('bootloader.bin', 'partitions.bin', 'core.a', 'sketch.cpp',
           'build_opt.h', 'file_opts', 'image-header.bin', 'profile.json')


def replay_build_times(ref):
    # These two translation units use __DATE__ and __TIME__. Recompile from
    # the CLI's fresh commands with the original wall times supplied to GCC.
    commands = json.loads((ref/'compile_commands.json').read_bytes())
    tools_bin = profile['TARGET']/'bin'
    objects = []
    for name, compiler, seconds in [('chip-debug-report.cpp', 'g++', 53),
                                    ('firmware_msc_fat.c', 'gcc', 51)]:
        source = profile['CORE']/'cores/esp32'/name
        row, = [r for r in commands if Path(r['file']).resolve() == source]
        exe = tools_bin/('xtensa-esp32s3-elf-'+compiler)
        target = ref/'core'/(name+'.o')
        command = row['arguments']
        if Path(command[0]).resolve() != exe or Path(command[-1]).resolve() != target:
            raise ValueError('Unexpected CLI paths')
        epoch = int(datetime(2026, 12, 5, 15, 47, seconds, tzinfo=timezone.utc).timestamp())
        subprocess.run([exe.with_suffix('.exe'), *command[1:]], cwd=row['directory'], check=True,
                       env=dict(os.environ, SOURCE_DATE_EPOCH=str(epoch)))
        objects.append(target)
    subprocess.run([tools_bin/'xtensa-esp32s3-elf-ar.exe', 'rcs', ref/'core/core.a', *objects], check=True)


def main():
    report.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=report) as temp:
        folder = Path(temp)
        output = folder/'profile'
        output.mkdir()
        ref = folder/'build'
        log = report/'reference-verbose.log'
        with log.open('wb') as dest:
            subprocess.run([cli, 'compile', '--config-file', tools/'arduino-cli.yaml',
                            '--fqbn', fqbn, '--jobs', '4', '--build-path', ref, '--verbose',
                            root/'esp32-probe/examples/UsbHello'], stdout=dest, stderr=subprocess.STDOUT, check=True)
        replay_build_times(ref)
        profile['generated_files'](ref, log, output)
        subprocess.run([profile['TARGET']/'bin/xtensa-esp32s3-elf-strip.exe',
                        '--strip-debug', output/'core.a'], check=True)
        result = {}
        with zipfile.ZipFile(root/'packs/arduino-esp32/src/main/assets/esp32-compiler.zip') as z:
            for name in entries:
                actual = (output/name).read_bytes()
                expected = z.read(name)
                result[name] = {'sha256': hashlib.sha256(actual).hexdigest(), 'matches': actual == expected}
                if expected != actual:
                    print(name, 'differs', len(expected), len(actual))
                    (report/('rebuilt-'+name)).write_bytes(actual)
                    if name == 'profile.json':
                        import difflib
                        print('\n'.join(difflib.unified_diff(expected.decode().splitlines(),
                                                           actual.decode().splitlines()))[:1000])
        (report/'reference.json').write_text(json.dumps(result, indent=2)+'\n', encoding='ascii')
        if not all(row['matches'] for row in result.values()):
            raise ValueError('Generated profile differs from candidate')
        print('Verified all eight generated S3 profile files')


if __name__ == '__main__':
    main()
