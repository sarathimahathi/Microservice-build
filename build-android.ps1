$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$env:ANDROID_HOME=Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio1\jbr'
if (!(Test-Path "$env:JAVA_HOME\bin\java.exe")) {
    $env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
}
$env:EXPO_NO_TELEMETRY='1'
$env:NODE_ENV='production'
Set-Location mobile
if (!(Test-Path 'node_modules/.bin/expo.cmd')) {
    npm.cmd ci --include=dev
    if($LASTEXITCODE -ne 0){throw 'Mobile dependencies failed'}
}
npm.cmd run check
if($LASTEXITCODE -ne 0){throw 'TypeScript check failed'}
Set-Location android
.\gradlew.bat :app:assembleRelease --no-daemon --max-workers=2 -PreactNativeArchitectures=arm64-v8a
if($LASTEXITCODE -ne 0){throw 'Check the Gradle error above'}
Copy-Item -LiteralPath 'app/build/outputs/apk/release/app-release.apk' -Destination "$PSScriptRoot\CircleUp-local.apk"
Set-Location $PSScriptRoot
Write-Host 'Created CircleUp-local.apk for ARM64 testing only.'
