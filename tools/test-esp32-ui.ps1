param([string]$Serial = 'emulator-5580')
$ErrorActionPreference = 'Stop'
if ($Serial -notmatch '^emulator-[0-9]+$') { throw 'This fixture is for an emulator only, never a physical device.' }
$taskRoot = Split-Path -Parent $PSScriptRoot
$sdk = Join-Path $taskRoot '.toolchain/android-sdk'
$adb = Join-Path $sdk 'platform-tools/adb.exe'
$env:JAVA_HOME = Join-Path $taskRoot '.toolchain/zulu17.68.203-ca-jdk17.0.20.1-win_x64'
$cache = Join-Path $taskRoot '.toolchain/esp32-android-port'
$report = Join-Path $cache 'm1-tests'
New-Item -ItemType Directory -Force $report | Out-Null
function Adb([string[]]$Arguments) {
    $output = & $adb -s $Serial @Arguments
    if ($LASTEXITCODE -ne 0) { throw ('ADB failed: ' + ($Arguments -join ' ')) }
    return $output
}
python (Join-Path $taskRoot 'tools/esp32-android/prepare-ui-fixture.py') `
    (Join-Path $taskRoot 'esp32-probe/build/outputs/apk/debug/esp32-probe-debug.apk') `
    (Join-Path $cache 'ui-fixture-unsigned.apk')
if ($LASTEXITCODE -ne 0) { throw 'UI fixture preparation failed' }
& (Join-Path $sdk 'build-tools/35.0.0/apksigner.bat') sign --ks (Join-Path $taskRoot '.toolchain/android-user/debug.keystore') `
    --ks-pass pass:android --out (Join-Path $cache 'ui-fixture.apk') (Join-Path $cache 'ui-fixture-unsigned.apk')
if ($LASTEXITCODE -ne 0) { throw 'UI fixture signing failed' }
Adb @('install', '-r', (Join-Path $cache 'ui-fixture.apk'))
Adb @('install', '-r', (Join-Path $taskRoot 'esp32-probe/build/outputs/apk/androidTest/debug/esp32-probe-debug-androidTest.apk'))
Adb @('shell', 'wm', 'size', '750x1334')
Adb @('shell', 'wm', 'density', '320')
Adb @('shell', 'settings', 'put', 'system', 'accelerometer_rotation', '0')
foreach ($name in @('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale')) {
    Adb @('shell', 'settings', 'put', 'global', $name, '0')
}
$cases = @(
    @{ Name='ui-portrait'; Size='750x1334'; Font='1.0'; Night='no'; Layout='false'; Keyboard='false' },
    @{ Name='ui-portrait-large'; Size='750x1334'; Font='2.0'; Night='no'; Layout='true'; Keyboard='false' },
    @{ Name='ui-landscape-large'; Size='1334x750'; Font='2.0'; Night='no'; Layout='true'; Keyboard='false' },
    @{ Name='ui-keyboard-large'; Size='750x1334'; Font='2.0'; Night='no'; Layout='true'; Keyboard='true' },
    @{ Name='ui-system-dark'; Size='750x1334'; Font='1.0'; Night='yes'; Layout='true'; Keyboard='false' }
)
try {
    foreach ($case in $cases) {
        Adb @('shell', 'settings', 'put', 'system', 'user_rotation', '0')
        Adb @('shell', 'wm', 'size', $case.Size)
        Adb @('shell', 'settings', 'put', 'system', 'font_scale', $case.Font)
        Adb @('shell', 'cmd', 'uimode', 'night', $case.Night)
        $result = Adb @('shell', 'am', 'instrument', '-w', '-e', 'layoutOnly', $case.Layout, '-e', 'keyboard', $case.Keyboard,
            'org.pocketide.esp32probe.test/org.pocketide.esp32probe.UiSmoke')
        $result | Set-Content -Encoding utf8 (Join-Path $report ($case.Name + '.txt'))
        $result
        if (($result -join "`n") -notmatch 'checks passed') { throw ('UI smoke did not pass: ' + $case.Name) }
        $screenshot = Join-Path $report ($case.Name + '.png')
        python -c "import subprocess,sys; output=open(sys.argv[3],'wb'); subprocess.run([sys.argv[1],'-s',sys.argv[2],'exec-out','run-as','org.pocketide.esp32probe','cat','files/ui-smoke.png'],stdout=output,check=True); output.close()" $adb $Serial $screenshot
        if ($LASTEXITCODE -ne 0) { throw 'Unable to read test screenshot' }
        python -c "import struct,sys; data=open(sys.argv[1],'rb').read(24); actual=struct.unpack('>II',data[16:24]); expected=tuple(map(int,sys.argv[2].split('x'))); assert actual==expected,(actual,expected); print('Verified screenshot size',actual)" $screenshot $case.Size
        if ($LASTEXITCODE -ne 0) { throw 'Viewport dimensions did not match test case' }
    }
} finally {
    Adb @('shell', 'settings', 'put', 'system', 'font_scale', '1.0')
    Adb @('shell', 'settings', 'put', 'system', 'user_rotation', '0')
    Adb @('shell', 'cmd', 'uimode', 'night', 'no')
}
