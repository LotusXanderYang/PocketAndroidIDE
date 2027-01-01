# Host regression by default. Optional emulator uses the existing isolated fixture runner.
param([string]$Bundle, [string]$Firmware, [string]$Emulator)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    & "$PSScriptRoot/test-esp32-m0.ps1" -Bundle $Bundle -Firmware $Firmware
    $classes = Join-Path $root '.toolchain/esp32-m0-tests'
    $jdk = Join-Path $root '.toolchain/zulu17.68.203-ca-jdk17.0.20.1-win_x64/bin'
    if (-not (Test-Path "$jdk/javac.exe")) { $jdk = Split-Path (Get-Command javac).Source }
    $android = Join-Path $root '.toolchain/android-sdk/platforms/android-35/android.jar'
    if (-not (Test-Path $android)) { $android = Join-Path $env:ANDROID_HOME 'platforms/android-35/android.jar' }
    $workbench = 'workbench/src/main/java/com/example/pocketpythonide'
    $ide = 'ide/src/main/java/com/example/pocketpythonide'
    $classpath = $classes + [IO.Path]::PathSeparator + $android
    & "$jdk/javac.exe" -encoding UTF-8 -cp $classpath -d $classes `
        "$workbench/PythonEditorRules.java" "$workbench/PackInputLimits.java" `
        "$workbench/ImagePreview.java" "$ide/DebugLaunchTarget.java" `
        tools/EditorRulesSmokeTest.java tools/PackInputLimitsSmokeTest.java `
        tools/ImagePreviewSmokeTest.java tools/DebugLaunchTargetSmokeTest.java
    if ($LASTEXITCODE) { throw 'Shared editor test compilation failed' }
    foreach ($test in 'EditorRulesSmokeTest','DebugLaunchTargetSmokeTest','ImagePreviewSmokeTest','PackInputLimitsSmokeTest') {
        $main = if ($test -eq 'PackInputLimitsSmokeTest') { $test } else { "com.example.pocketpythonide.$test" }
        & "$jdk/java.exe" -cp $classpath $main
        if ($LASTEXITCODE) { throw "$test failed" }
    }
    foreach ($test in 'python_pack_bridge','pocket_debug_adapter','debug_reentry','python_libraries','python_library_verification') {
        & python -B -X utf8 "tools/test_$test.py"
        if ($LASTEXITCODE) { throw "$test failed" }
    }
    if ($Emulator) {
        & "$PSScriptRoot/test-esp32-m2.ps1" -Serial $Emulator -ReportName esp32-m24
    }
} finally { Pop-Location }
