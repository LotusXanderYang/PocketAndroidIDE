param([string]$Firmware)
$ErrorActionPreference = 'Stop'
$taskRoot = Split-Path -Parent $PSScriptRoot
$taskJdk = Join-Path $taskRoot '.toolchain/zulu17.68.203-ca-jdk17.0.20.1-win_x64/bin'
if (-not (Test-Path (Join-Path $taskJdk 'javac.exe'))) {
    $taskJdk = Split-Path (Get-Command javac -ErrorAction Stop).Source
}
$taskOutput = Join-Path $taskRoot '.toolchain/esp32-m0-tests'
New-Item -ItemType Directory -Force $taskOutput | Out-Null
$sourceRoot = Join-Path $taskRoot 'esp32-core/src/main/java/org/pocketide/esp32'
& (Join-Path $taskJdk 'javac.exe') -encoding UTF-8 -d $taskOutput `
    (Join-Path $sourceRoot 'SerialTransport.java') (Join-Path $sourceRoot 'MergedFirmware.java') `
    (Join-Path $sourceRoot 'EspRom.java') (Join-Path $taskRoot 'esp32-probe/tests/ProtocolTest.java') `
    (Join-Path $sourceRoot 'Esp32S3Image.java') (Join-Path $taskRoot 'esp32-probe/tests/BuildImage.java') `
    (Join-Path $taskRoot 'esp32-probe/tests/VerifyFirmware.java') `
    (Join-Path $sourceRoot 'SketchSource.java') (Join-Path $sourceRoot 'FirmwareSelection.java') `
    (Join-Path $taskRoot 'esp32-probe/tests/SketchSourceTest.java') (Join-Path $taskRoot 'esp32-probe/tests/PrepareSketch.java') `
    (Join-Path $taskRoot 'esp32-probe/tests/VerifyDiagnostic.java')
if ($LASTEXITCODE -ne 0) { throw 'ESP32 M0 javac failed' }
& (Join-Path $taskJdk 'java.exe') -cp $taskOutput org.pocketide.esp32.ProtocolTest
if ($LASTEXITCODE -ne 0) { throw 'ESP32 M0 protocol test failed' }
& (Join-Path $taskJdk 'java.exe') -cp $taskOutput org.pocketide.esp32.SketchSourceTest
if ($LASTEXITCODE -ne 0) { throw 'ESP32 editable sketch source test failed' }
if ($Firmware) {
    & (Join-Path $taskJdk 'java.exe') -cp $taskOutput org.pocketide.esp32.VerifyFirmware $Firmware
    if ($LASTEXITCODE -ne 0) { throw 'ESP32 M0 firmware import validation failed' }
}
