"""Exercise the packaged Android dispatcher cancellation under QEMU, without USB."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parents[2]
NATIVE = Path('/build/esp32s3/apk-native')
QEMU = '/usr/bin/qemu-aarch64'
DISPATCH = str(NATIVE / 'libesp_dispatch.so')
env = os.environ.copy()
env['POCKET_ESP_EMULATOR'] = QEMU
env['GCC_EXEC_PREFIX'] = str(NATIVE) + '/'
checks = 0


def require(value, message):
    global checks
    if not value:
        raise RuntimeError(message)
    checks += 1


with tempfile.TemporaryDirectory(prefix='dispatch-test-', dir='/build/esp32s3') as temp:
    task = Path(temp)
    marker = task / 'cancelled'
    env['POCKET_ESP_CANCEL_FILE'] = str(marker)
    base = [QEMU, DISPATCH, '--driver', str(NATIVE)]
    flags = ['libesp_gpp.so', '-B' + str(NATIVE) + '/', '-wrapper', QEMU + ',' + DISPATCH + ',' + str(NATIVE),
             '-x', 'c++', '-E', '-', '-o', '/dev/null']
    marker.write_text('1')
    cancelled = subprocess.run(base + [str(task / 'pre.pid')] + flags, env=env, timeout=10, capture_output=True)
    require(cancelled.returncode == 130, 'cancel marker must prevent compiler launch')
    marker.unlink()
    child = subprocess.Popen(base + [str(task / 'running.pid')] + flags, env=env,
                             stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    try:
        deadline = time.monotonic() + 8
        pidfile = task / 'running.pid'
        while not pidfile.is_file() and time.monotonic() < deadline:
            time.sleep(.05)
        require(pidfile.is_file(), 'dispatcher publishes group PID')
        group = int(pidfile.read_text())
        require(os.getpgid(group) == group, 'compiler has independent process group')

        def live_members():
            output = subprocess.check_output(['ps', '-eo', 'pid,pgid,stat,comm'], text=True)
            return [line for line in output.splitlines()[1:]
                    if int(line.split()[1]) == group and not line.split()[2].startswith('Z')]

        members = live_members()
        while len(members) < 2 and time.monotonic() < deadline:
            time.sleep(.05)
            members = live_members()
        require(len(members) >= 2, 'real GCC frontend runs in the same group')
        marker.write_text('1')
        killed = subprocess.run([QEMU, DISPATCH, '--kill', str(group)], timeout=10, capture_output=True)
        require(killed.returncode == 0, 'group kill succeeds')
        child.wait(timeout=5)
        deadline = time.monotonic() + 3
        while live_members() and time.monotonic() < deadline:
            time.sleep(.05)
        require(not live_members(), 'no live compiler descendants remain')
    finally:
        if child.poll() is None:
            if (task / 'running.pid').is_file():
                subprocess.run([QEMU, DISPATCH, '--kill', (task / 'running.pid').read_text().strip()], timeout=5)
            child.kill()
            child.wait(timeout=5)
        child.stdin.close()
        child.stdout.close()
    invalid = subprocess.run([QEMU, DISPATCH, '--kill', '1'], timeout=5, capture_output=True)
    require(invalid.returncode == 2, 'reserved PID is rejected')

report = ROOT / '.toolchain/esp32-android-port/m1-tests/dispatch-validation.json'
report.write_text(json.dumps({'checks': checks, 'qemuOnly': True, 'hardwareInvolved': False}, indent=2) + '\n')
print('Packaged dispatcher:', checks, 'checks passed; no live compiler descendants remain')
