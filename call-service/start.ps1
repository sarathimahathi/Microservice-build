# Launch the included build from any directory. Secrets stay in the child process environment.
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
if (-not $env:DB_URL) { $env:DB_URL = 'jdbc:postgresql://localhost:5432/circleup_calls' }
if (-not $env:DB_USER) { $env:DB_USER = 'postgres' }
Write-Host "Using $env:DB_URL as $env:DB_USER"
if (-not $env:DB_PASSWORD) {
    $password = Read-Host 'PostgreSQL password' -AsSecureString
    $env:DB_PASSWORD = [Net.NetworkCredential]::new('', $password).Password
}
if (-not $env:LIVEKIT_URL) {
    $env:LIVEKIT_URL = 'ws://127.0.0.1:7880'
    $env:LIVEKIT_API_KEY = 'devkey'
    $env:LIVEKIT_API_SECRET = 'secret'
}
if (-not $env:CIRCLEUP_TEAM_CODE) { Write-Host 'Open http://127.0.0.1:8081 after Spring Boot starts. Press Ctrl+C to stop.' }
try {
    if (Test-Path './target/call-service-0.1.0.jar') {
        java -jar ./target/call-service-0.1.0.jar
    } elseif (Test-Path './run/call-service.jar') {
        java -jar ./run/call-service.jar
    } else {
        mvn spring-boot:run
    }
} finally {
    Remove-Item Env:DB_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:LIVEKIT_API_SECRET -ErrorAction SilentlyContinue
}
