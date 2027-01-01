param([string]$Firmware,[string]$Bundle)
$ErrorActionPreference = 'Stop'
$taskRoot = Split-Path -Parent $PSScriptRoot
$taskJdk = Join-Path $taskRoot '.toolchain/zulu17.68.203-ca-jdk17.0.20.1-win_x64/bin'
if (-not (Test-Path (Join-Path $taskJdk 'javac.exe'))) {
    $taskJdk = Split-Path (Get-Command javac -ErrorAction Stop).Source
}
$taskOutput = Join-Path $taskRoot '.toolchain/esp32-m0-tests'
New-Item -ItemType Directory -Force $taskOutput | Out-Null
$sourceRoot = Join-Path $taskRoot 'esp32-core/src/main/java/org/pocketide/esp32'
$workbenchRoot = Join-Path $taskRoot 'workbench/src/main/java/com/example/pocketpythonide'
$ideRoot = Join-Path $taskRoot 'ide/src/main/java/com/example/pocketpythonide'
& (Join-Path $taskJdk 'javac.exe') -encoding UTF-8 -d $taskOutput `
    (Join-Path $workbenchRoot 'PrivateFile.java') (Join-Path $workbenchRoot 'BuildHistory.java') (Join-Path $workbenchRoot 'CrashSummary.java') `
    (Join-Path $taskRoot 'esp32-probe/tests/WorkbenchStorageTest.java') `
    (Join-Path $ideRoot 'SerialDisplayQueue.java') `
    (Join-Path $workbenchRoot 'PythonCompletions.java') (Join-Path $workbenchRoot 'CompletionCatalog.java') `
    (Join-Path $workbenchRoot 'CppCompletions.java') (Join-Path $ideRoot 'ArduinoSymbols.java') `
    (Join-Path $taskRoot 'esp32-probe/tests/ArduinoSymbolsTest.java') `
    (Join-Path $ideRoot 'ArduinoZip.java') (Join-Path $ideRoot 'ArduinoLibrary.java') (Join-Path $ideRoot 'ArduinoIncludes.java') `
    (Join-Path $ideRoot 'ArduinoDependencies.java') (Join-Path $taskRoot 'esp32-probe/tests/ArduinoDependenciesTest.java') `
    (Join-Path $ideRoot 'FirmwareArchive.java') (Join-Path $taskRoot 'esp32-probe/tests/FirmwareArchiveTest.java') `
    (Join-Path $taskRoot 'esp32-probe/tests/PreviewBundleTest.java') `
    (Join-Path $taskRoot 'esp32-probe/tests/LibraryArchiveTest.java') (Join-Path $taskRoot 'esp32-probe/tests/LibraryBuildTest.java') `
    (Join-Path $taskRoot 'esp32-probe/tests/PartitionImageTest.java') `
    (Join-Path $sourceRoot 'S3Partition.java') `
    (Join-Path $sourceRoot 'SerialTransport.java') (Join-Path $sourceRoot 'MergedFirmware.java') `
    (Join-Path $sourceRoot 'SerialMonitor.java') (Join-Path $taskRoot 'esp32-probe/tests/SerialMonitorTest.java') `
    (Join-Path $sourceRoot 'SerialLog.java') `
    (Join-Path $taskRoot 'esp32-probe/tests/SerialEnduranceTest.java') `
    (Join-Path $sourceRoot 'PlotViewport.java') `
    (Join-Path $sourceRoot 'SerialPlot.java') (Join-Path $taskRoot 'esp32-probe/tests/SerialPlotTest.java') `
    (Join-Path $taskRoot 'ide/src/main/java/com/example/pocketpythonide/UsbFlow.java') (Join-Path $taskRoot 'esp32-probe/tests/UsbFlowTest.java') `
    (Join-Path $sourceRoot 'EspRom.java') (Join-Path $taskRoot 'esp32-probe/tests/ProtocolTest.java') `
    (Join-Path $sourceRoot 'Esp32S3Image.java') (Join-Path $taskRoot 'esp32-probe/tests/BuildImage.java') `
    (Join-Path $taskRoot 'esp32-probe/tests/VerifyFirmware.java') (Join-Path $taskRoot 'esp32-probe/tests/FirmwareImportTest.java') `
    (Join-Path $sourceRoot 'SketchSource.java') (Join-Path $sourceRoot 'FirmwareSelection.java') `
    (Join-Path $sourceRoot 'ProjectOptions.java') (Join-Path $sourceRoot 'SketchProject.java') (Join-Path $sourceRoot 'InoSketch.java') (Join-Path $sourceRoot 'ProjectRecipe.java') (Join-Path $sourceRoot 'ObjectCache.java') `
    (Join-Path $taskRoot 'esp32-probe/tests/ProjectTest.java') `
    (Join-Path $taskRoot 'esp32-probe/tests/IncrementalBuildTest.java') `
    (Join-Path $taskRoot 'esp32-probe/tests/SketchSourceTest.java') (Join-Path $taskRoot 'esp32-probe/tests/PrepareSketch.java') `
    (Join-Path $taskRoot 'esp32-probe/tests/VerifyDiagnostic.java')
if ($LASTEXITCODE -ne 0) { throw 'ESP32 M0 javac failed' }
& (Join-Path $taskJdk 'java.exe') -cp $taskOutput com.example.pocketpythonide.WorkbenchStorageTest
if ($LASTEXITCODE -ne 0) { throw 'Workbench storage tests failed' }
& (Join-Path $taskJdk 'java.exe') -cp $taskOutput com.example.pocketpythonide.ArduinoDependenciesTest
if ($LASTEXITCODE -ne 0) { throw 'Arduino dependency test failed' }
& (Join-Path $taskJdk 'java.exe') -cp $taskOutput com.example.pocketpythonide.ArduinoSymbolsTest (Join-Path $taskRoot 'packaging/esp32-android/standard-assets/esp32-libraries')
if ($LASTEXITCODE -ne 0) { throw 'Arduino symbols test failed' }
& (Join-Path $taskJdk 'java.exe') -cp $taskOutput org.pocketide.esp32.ProtocolTest
if ($LASTEXITCODE -ne 0) { throw 'ESP32 M0 protocol test failed' }
& (Join-Path $taskJdk 'java.exe') -cp $taskOutput org.pocketide.esp32.SerialMonitorTest
if ($LASTEXITCODE -ne 0) { throw 'ESP32 serial monitor checks failed' }
& (Join-Path $taskJdk 'java.exe') -cp $taskOutput org.pocketide.esp32.SerialPlotTest
if ($LASTEXITCODE -ne 0) { throw 'ESP32 serial plot checks failed' }
& (Join-Path $taskJdk 'java.exe') -cp $taskOutput com.example.pocketpythonide.UsbFlowTest
if ($LASTEXITCODE -ne 0) { throw 'ESP32 USB workflow checks failed' }
& (Join-Path $taskJdk 'java.exe') -cp $taskOutput org.pocketide.esp32.SketchSourceTest
if ($LASTEXITCODE -ne 0) { throw 'ESP32 editable sketch source test failed' }
if ($Bundle) { $Bundle=(Resolve-Path -LiteralPath $Bundle).Path }
Push-Location $taskRoot
try {
    if ($Bundle) {
        & (Join-Path $taskJdk 'java.exe') -cp $taskOutput com.example.pocketpythonide.PreviewBundleTest $Bundle
        if ($LASTEXITCODE -ne 0) { throw 'ESP32 preview bundle checks failed' }
    }
    & (Join-Path $taskJdk 'java.exe') -cp $taskOutput org.pocketide.esp32.ProjectTest
    if ($LASTEXITCODE -ne 0) { throw 'ESP32 project test failed' }
    $fixture = Join-Path $taskRoot 'embedded-probe/src/main/assets/reference.bin'
    if (Test-Path -LiteralPath $fixture) {
        & (Join-Path $taskJdk 'java.exe') -cp $taskOutput org.pocketide.esp32.FirmwareImportTest $fixture
        if ($LASTEXITCODE -ne 0) { throw 'S3 firmware import checks failed' }
        & (Join-Path $taskJdk 'java.exe') -cp $taskOutput com.example.pocketpythonide.FirmwareArchiveTest $fixture
        if ($LASTEXITCODE -ne 0) { throw 'S3 firmware archive checks failed' }
    } else { Write-Warning 'S3 import checks skipped because the local reference.bin is missing' }
} finally { Pop-Location }
if ($Firmware) {
    & (Join-Path $taskJdk 'java.exe') -cp $taskOutput org.pocketide.esp32.VerifyFirmware $Firmware
    if ($LASTEXITCODE -ne 0) { throw 'ESP32 M0 firmware import validation failed' }
}
