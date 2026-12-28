"""Exercise the Java project recipe with the actual ARM64 tools under QEMU."""
from pathlib import Path
import json
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile

root = Path(__file__).resolve().parents[2]
cache = root / '.toolchain/esp32-m5'
cache.mkdir(exist_ok=True)
diagnostics = ('src/lights.cpp','include/lights.h','libraries/PocketColors/src/PocketColors.cpp',
               'libraries/PocketColors/src/PocketColors.h','CacheRgb.ino','Effects.ino')

if os.name == 'nt':
    # Compile ProjectTest first via tools/test-esp32-m0.ps1.
    java = root / '.toolchain/zulu17.68.203-ca-jdk17.0.20.1-win_x64/bin/java.exe'
    def run_java(name, *args):
        subprocess.run([java, '-cp', root / '.toolchain/esp32-m0-tests',
                        'org.pocketide.esp32.' + name, *args], cwd=root, check=True)
    work = Path(tempfile.mkdtemp(dir=cache, prefix='replay-'))
    profile = root / '.toolchain/esp32-android-port/profile'
    recipe = json.loads((profile / 'profile.json').read_text())
    for phase in ('compile','link'):
        (work / (phase+'.args')).write_text('\n'.join(recipe[phase+'Args'])+'\n',encoding='utf-8')
    run_java('ProjectTest',work)
    subprocess.run(['wsl','-d','Ubuntu-24.04','-u','root','--','docker','exec','--user','1001:1001',
                    'pocketide-esp32-android-build','python3','/workspace/tools/esp32-android/replay-project.py',
                    work.name], check=True)
    run_java('ProjectTest',work,'cache')
    run_java('BuildImage',work/'sketch.elf',profile,work)
    run_java('VerifyFirmware',work/'sketch.merged.bin')
    run_java('ProjectTest',work/'syntax.log','Effects.ino')
    for name in diagnostics:
        run_java('ProjectTest',work/(Path(name).name+'.log'),name)
    print('Project replay passed:',work)
    sys.exit(0)

case = cache / sys.argv[1]
assert case.parent == cache and case.name.startswith('replay-')
assets = root / 'packs/arduino-esp32/src/main'
with tempfile.TemporaryDirectory(dir='/build/esp32s3') as temp:
    work = Path(temp)
    native = work / 'native'
    native.mkdir()
    for tool in (assets / 'jniLibs/arm64-v8a').glob('libesp_*.so'):
        shutil.copyfile(tool,native/tool.name)
        (native/tool.name).chmod(0o755)
    profile = work / 'profile'
    with zipfile.ZipFile(assets/'assets/esp32-compiler.zip') as archive:
        archive.extractall(profile)
    shutil.copytree(case/'project', work/'project')
    shutil.copyfile(case/'pocket-ino.cpp',work/'pocket-ino.cpp')
    env = dict(os.environ, GCC_EXEC_PREFIX=str(native)+'/', POCKET_ESP_EMULATOR='/usr/bin/qemu-aarch64')
    dispatch = str(native/'libesp_dispatch.so')
    specs = work/'direct-ld.specs'
    specs.write_text('*linker:\n'+str(native/'libesp_ld.so')+'\n')
    def run(phase, pid, bad=None, new_id=False):
        args = (case/(phase+'.args')).read_text().splitlines()
        args = [s.replace('$'+'{TASK}',str(work)).replace('$'+'{PROFILE}',str(profile)) for s in args]
        if new_id:
            args = [s.replace('123456789','987654321') if s.startswith('-DPOCKET_BUILD_ID=') else s for s in args]
        cmd = ['qemu-aarch64', dispatch, '--driver', str(native), str(work/pid),
               'libesp_gpp.so','-B'+str(native)+'/', '-wrapper','/usr/bin/qemu-aarch64,'+dispatch+','+str(native),
               '-fdiagnostics-color=never','-fmessage-length=0']
        if phase == 'all':
            cmd.append('-specs='+str(specs))
        result = subprocess.run(cmd+args,cwd=work,env=env,timeout=180,capture_output=True)
        log = result.stdout + result.stderr
        (case/(pid+'.log')).write_bytes(log)
        if bad:
            assert result.returncode and b'error:' in log, log[:512]
        elif result.returncode:
            raise RuntimeError(log[:1600])
        print('Verified',pid,flush=True)
    import hashlib
    def expand(index, label, new_id=False):
        run('expand'+str(index),label+str(index),new_id=new_id)
        expanded = work/f'unit-{index}.ii'
        shutil.copyfile(expanded,case/f'{label}{index}.ii')
        return hashlib.sha256(expanded.read_bytes()).digest()
    cold = []
    for index in range(4):
        cold.append(expand(index,'cold'))
        run('unit'+str(index),'cpp'+str(index))
        shutil.copyfile(work/f'unit-{index}.o',case/f'unit-{index}.o')
    run('all','link')
    # A fresh build ID must invalidate only the tab group that prints it.
    changed = [i for i in range(4) if expand(i,'warm',True)!=cold[i]]
    assert changed == [0], changed
    run('unit0','new-id')
    run('all','relink')
    header = work/'project/include/lights.h'
    original_header = header.read_bytes()
    header.write_bytes(original_header+b'\nconstexpr int testFlag=5;\n')
    changed = [i for i in range(4) if expand(i,'header')!=cold[i]]
    assert changed == [3], changed
    header.write_bytes(original_header)
    print('Verified ID and header dependency invalidation',flush=True)
    shutil.copyfile(work/'sketch.elf',case/'sketch.elf')
    for name in diagnostics:
        tab = name.endswith('.ino')
        path = work/'pocket-ino.cpp' if tab else work/'project'/name
        original = path.read_bytes()
        fault = b'\n#error M5 diagnostic\n'
        if tab:
            marker = f'#line 1 "project/{name}"\n'.encode()
            assert marker in original
            path.write_bytes(original.replace(marker, marker+fault, 1))
        else:
            path.write_bytes(fault+original)
        idx = '0' if tab else ('1' if name.startswith('libraries/') else '3')
        run('expand'+idx,Path(name).name,True)
        path.write_bytes(original)
    # Compiler diagnostics, distinct from preprocessor #error diagnostics.
    path = work/'pocket-ino.cpp'
    path.write_bytes(path.read_bytes().replace(b'void showStep(unsigned step) {',b'void showStep(unsigned step) BAD {'))
    run('expand0','syntax-prep')
    run('unit0','syntax',True)
