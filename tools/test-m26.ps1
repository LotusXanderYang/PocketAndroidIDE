param([string]$Bundle,[string]$Firmware,[string]$Pack,[switch]$RealTime)
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
& "$PSScriptRoot/test-m24.ps1" -Bundle $Bundle -Firmware $Firmware
$jdk=Get-ChildItem "$root/.toolchain" -Directory -Filter 'zulu17*' | Select-Object -First 1
$java=if($jdk){Join-Path $jdk.FullName 'bin/java.exe'}else{(Get-Command java).Source}
$mode=if($RealTime){@('--realtime')}else{@()}
& $java -Xmx32m -cp "$root/.toolchain/esp32-m0-tests" org.pocketide.esp32.SerialEnduranceTest @mode
if($LASTEXITCODE){throw 'Serial endurance test failed'}
if($Pack){
    & python -B "$PSScriptRoot/esp32-android/verify-apk.py" $Pack
    if($LASTEXITCODE){throw 'APK payload verification failed'}
}
