param([string]$Domain, [string]$Keystore, [int]$VersionCode=1)
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$env:ANDROID_HOME=Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio1\jbr'
if (!(Test-Path "$env:JAVA_HOME\bin\java.exe")) {
    $env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
}
$env:EXPO_NO_TELEMETRY='1'
$env:NODE_ENV='production'
if (!(Test-Path 'frontend/node_modules/.bin/vite.cmd')) {
    Push-Location frontend
    try {
        npm.cmd ci --include=dev
        if($LASTEXITCODE -ne 0){throw 'Outbox bundle dependencies failed'}
    } finally { Pop-Location }
}
Set-Location mobile
if (!(Test-Path 'node_modules/.bin/expo.cmd')) {
    npm.cmd ci --include=dev
    if($LASTEXITCODE -ne 0){throw 'Mobile dependencies failed'}
}
npm.cmd run check
if($LASTEXITCODE -ne 0){throw 'TypeScript check failed'}
Set-Location android
$options = @(':app:assembleRelease','--no-daemon','--max-workers=2','-PreactNativeArchitectures=arm64-v8a')
$output = 'CircleUp-local.apk'
try {
    $env:EXPO_PUBLIC_APP_ORIGIN='http://localhost:5173'
    if ($Domain -or $Keystore) {
        if ($Domain -notmatch '^[a-z0-9.-]+\.[a-z]{2,}$' -or !$Keystore -or $VersionCode -lt 1) {
            throw 'Supply -Domain app.example.com -Keystore C:\path\circleup.p12 -VersionCode 1'
        }
        $env:EXPO_PUBLIC_APP_ORIGIN="https://$($Domain.ToLowerInvariant())"
        $env:CIRCLE_KEYSTORE=(Resolve-Path -LiteralPath $Keystore).Path
        $env:CIRCLE_KEY_PASSWORD=[Net.NetworkCredential]::new('',(Read-Host 'Signing password' -AsSecureString)).Password
        $options += @('-PcircleProduction',"-PcircleVersionCode=$VersionCode")
        $output = 'CircleUp-release.apk'
    }
    # The Expo URL is an environment variable, outside Gradle's normal file inputs.
    & .\gradlew.bat @options --rerun-tasks
    if($LASTEXITCODE -ne 0){throw 'Check the Gradle error above'}
    Copy-Item -LiteralPath 'app/build/outputs/apk/release/app-release.apk' -Destination "$PSScriptRoot\$output"
    Write-Host "Created $output for ARM64."
} finally {
    $env:CIRCLE_KEY_PASSWORD=$null
    $env:CIRCLE_KEYSTORE=$null
    $env:EXPO_PUBLIC_APP_ORIGIN=$null
    Set-Location $PSScriptRoot
}
