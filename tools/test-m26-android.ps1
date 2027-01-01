# Dedicated read-only AVDs only. No physical device is targeted.
param([ValidateSet(26,30,33,35,36)][int[]]$Api=@(26,30,33,35,36))
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
$sdk=Join-Path $root '.toolchain/android-sdk'
$env:ANDROID_HOME=$sdk
$env:ANDROID_SDK_ROOT=$sdk
$env:ANDROID_AVD_HOME=(New-Item -ItemType Directory -Force (Join-Path $root '.toolchain/m26-avd')).FullName
$env:ANDROID_USER_HOME=(Resolve-Path (Join-Path $root '.toolchain/android-user')).Path
if(!$env:JAVA_HOME){$env:JAVA_HOME=(Get-ChildItem (Join-Path $root '.toolchain') -Directory -Filter 'zulu17*').FullName}
$reports=(New-Item -ItemType Directory -Force (Join-Path $root '.toolchain/esp32-m26')).FullName
$adb=Join-Path $sdk 'platform-tools/adb.exe'
$emulator=Join-Path $sdk 'emulator/emulator.exe'
$manager=Join-Path $sdk 'cmdline-tools/latest/bin/avdmanager.bat'
$runner='com.example.pocketandroidide.test/com.example.pocketpythonide.EmbeddedSmoke'
$fixture=Join-Path $root 'embedded-probe/build/outputs/apk/debug/embedded-probe-debug.apk'
function Invoke-MatrixAdb([string[]]$Arguments) {
    $out=& $adb -s $serial @Arguments
    if($LASTEXITCODE -ne 0){throw "ADB failed on $serial ($Arguments)"}
    return $out
}
function Invoke-MatrixTest([string]$test,[string]$marker) {
    $result=Invoke-MatrixAdb @('shell','am','instrument','-w','-e',$test,'true',$runner)
    $result | Set-Content -Encoding UTF8 "$reports/api-$level-$test.txt"
    $result
    if(($result -join ' ') -notmatch "$marker.*checks passed"){throw "$test failed on API $level"}
}
& $adb start-server
$failed=@()
foreach($level in $Api){
    $name="pocket_m26_api_$level"
    $port=5560+2*($level-26)
    $serial="emulator-$port"
    $tag=if($level -eq 30){'google_apis'}else{'default'}
    if((& $adb devices) -match "^$serial\s"){throw "$serial in use, leaving it untouched"}
    if(!(Test-Path "$env:ANDROID_AVD_HOME/$name.ini")){
        'no' | & $manager create avd -n $name -k "system-images;android-$level;$tag;x86_64" -d pixel_3a *> "$reports/create-$level.log"
        if($LASTEXITCODE){throw "AVD creation failed, see create-$level.log"}
    }
    $boot=Start-Process -FilePath $emulator -ArgumentList @('-avd',$name,'-port',"$port",'-no-window','-no-audio','-no-boot-anim','-read-only','-no-snapshot','-no-metrics','-gpu','swiftshader_indirect','-cores','2','-memory','2048') -PassThru -WindowStyle Hidden -RedirectStandardOutput "$reports/boot-$level.log" -RedirectStandardError "$reports/boot-$level.err"
    try{
        $deadline=(Get-Date).AddSeconds(220)
        do{
            Start-Sleep -Seconds 3
            if($boot.HasExited -or (Get-Date) -gt $deadline){throw "boot failed API $level"}
            $ready=& $adb -s $serial shell getprop sys.boot_completed 2>$null
        }while($ready -ne '1')
        if((Invoke-MatrixAdb @('emu','avd','name')) -notcontains $name){throw "Wrong AVD"}
        if((Invoke-MatrixAdb @('shell','getprop','ro.build.version.sdk')) -ne "$level"){throw "Wrong API level"}
        Get-FileHash (Join-Path $root 'ide/build/outputs/apk/debug/ide-debug.apk') -Algorithm SHA256 |
            Select-Object -ExpandProperty Hash | Set-Content -Encoding ASCII "$reports/api-$level-apk.sha256"
        foreach($apk in @((Join-Path $root 'ide/build/outputs/apk/debug/ide-debug.apk'),$fixture,(Join-Path $root 'sample-pack/build/outputs/apk/debug/sample-pack-debug.apk'),(Join-Path $root 'ide/build/outputs/apk/androidTest/debug/ide-debug-androidTest.apk'))){
            Invoke-MatrixAdb @('install','-r','-t',$apk)
        }
        Invoke-MatrixTest 'compatTest' 'M26 compatibility'
        Invoke-MatrixAdb @('install','-r','-t',$fixture)
        Invoke-MatrixTest 'reinstallTest' 'M26 reinstall'
    }catch{
        $failed+=$level
        Write-Warning $_.Exception.Message
    }finally{
        if((& $adb -s $serial emu avd name 2>$null) -contains $name){& $adb -s $serial emu kill}
    }
}
if($failed.Count){throw "Failures on API $failed"}
