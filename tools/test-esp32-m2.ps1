param([string]$Serial='emulator-5580',[string]$ReportName='esp32-m23-bench',[switch]$LayoutOnly)
$ErrorActionPreference='Stop'
if($Serial -notmatch '^emulator-[0-9]+$'){throw 'M2 IPC fixture tests are restricted to an emulator.'}
$taskRoot=Split-Path -Parent $PSScriptRoot
$adb=Join-Path $taskRoot '.toolchain/android-sdk/platform-tools/adb.exe'
if($ReportName -notmatch '^[a-z0-9-]+$'){throw 'Invalid report name'}
$report=Join-Path $taskRoot ('.toolchain/'+$ReportName)
New-Item -ItemType Directory -Force $report | Out-Null
function Adb([string[]]$Arguments){
    $result=& $adb -s $Serial @Arguments
    if($LASTEXITCODE -ne 0){throw ('ADB failed: '+($Arguments -join ' '))}
    return $result
}
$bootDeadline=(Get-Date).AddSeconds(120)
do {
    $booted=& $adb -s $Serial shell getprop sys.boot_completed 2>$null
    if($LASTEXITCODE -eq 0 -and $booted -eq '1'){break}
    if((Get-Date) -ge $bootDeadline){throw 'Emulator did not finish booting within 120 seconds'}
    Start-Sleep -Seconds 2
} while($true)
Adb @('install','-r',(Join-Path $taskRoot 'ide/build/outputs/apk/debug/ide-debug.apk'))
Adb @('install','-r','-t',(Join-Path $taskRoot 'embedded-probe/build/outputs/apk/debug/embedded-probe-debug.apk'))
Adb @('install','-r',(Join-Path $taskRoot 'sample-pack/build/outputs/apk/debug/sample-pack-debug.apk'))
Adb @('install','-r',(Join-Path $taskRoot 'ide/build/outputs/apk/androidTest/debug/ide-debug-androidTest.apk'))
Adb @('shell','wm','density','320')
Adb @('shell','wm','size','750x1334')
Adb @('shell','settings','put','system','font_scale','1.0')
foreach($key in @('window_animation_scale','transition_animation_scale','animator_duration_scale')){Adb @('shell','settings','put','global',$key,'0')}
$runner='com.example.pocketandroidide.test/com.example.pocketpythonide.EmbeddedSmoke'
if(!$LayoutOnly){
$result=Adb @('shell','am','instrument','-w','-e','recoveryTest','true',$runner)
$result | Set-Content -Encoding utf8 (Join-Path $report 'm24-recovery.txt')
$result
if(($result -join "`n") -notmatch 'M24 recovery: [0-9]+ checks passed'){throw 'M24 recovery tests failed'}
$result=Adb @('shell','am','instrument','-w','-e','serialTest','true',$runner)
$result | Set-Content -Encoding utf8 (Join-Path $report 'serial-switch.txt')
$result
if(($result -join "`n") -notmatch 'checks passed'){throw 'Serial switch tests failed'}
$result=Adb @('shell','am','instrument','-w',$runner)
$result | Set-Content -Encoding utf8 (Join-Path $report 'ipc-ui-smoke.txt')
$result
if(($result -join "`n") -notmatch 'checks passed'){throw 'M2 IPC/UI tests failed'}
$result=Adb @('shell','am','instrument','-w','-e','libraryTest','true',$runner)
$result | Set-Content -Encoding utf8 (Join-Path $report 'library-only.txt')
$result
if(($result -join "`n") -notmatch 'checks passed'){throw 'M9 library tests failed'}
$result=Adb @('shell','am','instrument','-w','-e','indexUnit','true',$runner)
$result | Set-Content -Encoding utf8 (Join-Path $report 'tiny-index.txt')
$result
if(($result -join "`n") -notmatch 'checks passed'){throw 'M9 mini index tests failed'}
$result=Adb @('shell','am','instrument','-w','-e','symbolTest','true',$runner)
$result | Set-Content -Encoding utf8 (Join-Path $report 'symbols.txt')
$result
if(($result -join "`n") -notmatch 'checks passed'){throw 'M11 editor tests failed'}
$result=Adb @('shell','am','instrument','-w','-e','copyTest','true',$runner)
$result | Set-Content -Encoding utf8 (Join-Path $report 'projects.txt')
$result
if(($result -join "`n") -notmatch 'checks passed'){throw 'M12 project tests failed'}
$result=Adb @('shell','am','instrument','-w','-e','boardTest','true',$runner)
$result | Set-Content -Encoding utf8 (Join-Path $report 'board-libraries.txt')
$result
if(($result -join "`n") -notmatch 'checks passed'){throw 'M18 built-in library tests failed'}
}
$cases=@(
    @{Name='layout-portrait-dark';Size='750x1334';Font='1.0';Theme='dark'},
    @{Name='layout-portrait-large-light';Size='750x1334';Font='2.0';Theme='light'},
    @{Name='layout-landscape-light';Size='1334x750';Font='1.0';Theme='light'},
    @{Name='layout-landscape-large-dark';Size='1334x750';Font='2.0';Theme='dark'},
    @{Name='layout-tablet-light';Size='2000x1280';Font='1.0';Theme='light'},
    @{Name='layout-tablet-large-dark';Size='2160x1440';Font='2.0';Theme='dark'}
)
try{
    foreach($case in $cases){
        Adb @('shell','wm','size',$case.Size)
        Adb @('shell','settings','put','system','font_scale',$case.Font)
        $result=Adb @('shell','am','instrument','-w','-e','layoutOnly','true','-e','theme',$case.Theme,$runner)
        $result | Set-Content -Encoding utf8 (Join-Path $report ($case.Name+'.txt'))
        $result
        if(($result -join "`n") -notmatch 'checks passed'){throw ('M2 layout failed: '+$case.Name)}
        $png=Join-Path $report ($case.Name+'.png')
        python -c "import subprocess,sys; f=open(sys.argv[3],'wb'); subprocess.run([sys.argv[1],'-s',sys.argv[2],'exec-out','run-as','com.example.pocketandroidide','cat','files/m2-smoke.png'],stdout=f,check=True); f.close()" $adb $Serial $png
        if($LASTEXITCODE -ne 0){throw 'Cannot capture layout evidence'}
        python -c "import struct,sys; a=struct.unpack('>II',open(sys.argv[1],'rb').read(24)[16:24]); b=tuple(map(int,sys.argv[2].split('x'))); assert a==b,(a,b); print('Screenshot dimensions verified',a)" $png $case.Size
        if($LASTEXITCODE -ne 0){throw 'Wrong viewport dimensions'}
        $progressPng=Join-Path $report ($case.Name+'-progress.png')
        python -c "import subprocess,sys; f=open(sys.argv[3],'wb'); subprocess.run([sys.argv[1],'-s',sys.argv[2],'exec-out','run-as','com.example.pocketandroidide','cat','files/m2-progress.png'],stdout=f,check=True); f.close()" $adb $Serial $progressPng
        if($LASTEXITCODE -ne 0){throw 'Cannot capture progress evidence'}
        $plotPng=Join-Path $report ($case.Name+'-plot.png')
        python -c "import subprocess,sys; f=open(sys.argv[3],'wb'); subprocess.run([sys.argv[1],'-s',sys.argv[2],'exec-out','run-as','com.example.pocketandroidide','cat','files/m8-plot.png'],stdout=f,check=True); f.close()" $adb $Serial $plotPng
        if($LASTEXITCODE -ne 0){throw 'Cannot capture plot evidence'}
        foreach($screen in @('workspace','firmware')){
            $target=Join-Path $report ($case.Name+'-'+$screen+'.png')
            python -c "import subprocess,sys; f=open(sys.argv[3],'wb'); subprocess.run([sys.argv[1],'-s',sys.argv[2],'exec-out','run-as','com.example.pocketandroidide','cat','files/m25-'+sys.argv[4]+'.png'],stdout=f,check=True); f.close()" $adb $Serial $target $screen
            if($LASTEXITCODE -ne 0){throw "Cannot capture $screen evidence"}
        }
    }
}finally{
    Adb @('shell','settings','put','system','font_scale','1.0')
    Adb @('shell','wm','size','750x1334')
}
