"""Offline Windows validation of the mixed C17/C++ recipes. Run test-esp32-m0.ps1 first."""
from pathlib import Path
import subprocess, sys, zipfile, json, argparse, shutil
ROOT = Path(__file__).resolve().parents[1]
TC = ROOT / '.toolchain'
PROFILE = TC / 'esp32-android-port/profile'
GPP = TC / 'esp32-m0/arduino-data/packages/esp32/tools/esp-xs3/2302/bin/xtensa-esp32s3-elf-g++.exe'
JAVA = TC / 'zulu17.68.203-ca-jdk17.0.20.1-win_x64/bin/java.exe'
TEMPLATE = ROOT / 'ide/src/main/assets/arduino/mixed'


def setup(output):
    output.mkdir(parents=True, exist_ok=True)
    recipe = json.loads((PROFILE / 'profile.json').read_text(encoding='utf8'))
    for group in ('compile', 'link'):
        (output / (group + '.args')).write_text('\n'.join(recipe[group + 'Args']) + '\n', encoding='utf8')


def archive(output, name, inputs):
    path = output / (name + '.zip')
    with zipfile.ZipFile(path, 'w', compression=zipfile.ZIP_DEFLATED) as z:
        for key, value in sorted(inputs.items()):
            z.writestr(name + '/' + key, value)
    return path


def build(output, project, libraries=(), failure=None):
    cmd = [JAVA, '-cp', TC / 'esp32-m0-tests', 'com.example.pocketpythonide.LibraryBuildTest',
           output, PROFILE, GPP, 'default', project, *libraries]
    started = set(output.glob('xtensa-*'))
    result = subprocess.run(cmd, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=240)
    (output / (project.stem + '.log')).write_bytes(result.stdout)
    if failure:
        if result.returncode == 0 or failure.encode('ascii') not in result.stdout.replace(b'\\', b'/'):
            raise RuntimeError('Expected C diagnostic '+failure+' missing. See '+project.stem+'.log')
        print('Expected diagnostic:', failure)
        return
    if result.returncode:
        print(result.stdout[-2000:].decode('utf8', 'replace'))
        raise RuntimeError('Cross-compile failed: ' + project.stem)
    work, = set(output.glob('xtensa-*')) - started
    image = work / 'sketch.merged.bin'
    if image.stat().st_size != 4194304:
        raise RuntimeError('Wrong image size')
    shutil.copyfile(image, output / (project.stem+'.bin'))
    print(project.stem,'compiled and validated',image.stat().st_size,'bytes')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--output', type=Path, default=TC / 'esp32-m17-c')
    output = parser.parse_args().output.resolve()
    setup(output)
    inputs = {name:(TEMPLATE/name).read_text(encoding='utf8') for name in ['main.cpp','include/waves.h','src/waves.c']}
    build(output,archive(output,'MixedWave',inputs))
    lib = archive(output,'PocketWave',{'src/waves.h':inputs['include/waves.h'],'src/waves.c':inputs['src/waves.c'],
            'library.properties':'name=PocketWave\nversion=1.0.0\narchitectures=esp32\nincludes=waves.h\n'})
    ino = archive(output,'InoWave',{'InoWave.ino':inputs['main.cpp']})
    build(output,ino,[lib])
    bad = dict(inputs)
    bad['src/waves.c'] = '#include "waves.h"\n#error M17_C_TEST\n'
    build(output,archive(output,'BrokenWave',bad),failure='project/src/waves.c:2:2: error:')


if __name__ == '__main__':
    main()
