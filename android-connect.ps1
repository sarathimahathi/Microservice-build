$ErrorActionPreference='Stop'
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
if (!(Test-Path $adb)) { throw 'Android platform-tools missing.' }
$devices = @(& $adb devices | Select-String '\sdevice$')
if ($devices.Count -ne 1) { throw 'Connect one Android device and authorize USB debugging on its screen.' }
foreach ($port in 5173,8180,7880,7881,8081) {
    & $adb reverse "tcp:$port" "tcp:$port"
    if ($LASTEXITCODE -ne 0) { throw "Failed to forward port $port" }
}
Write-Host 'USB forwarding ready. Open http://localhost:5173 in Chrome on your phone, or start the installed CircleUp app.'
