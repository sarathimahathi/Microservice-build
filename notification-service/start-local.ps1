$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
$oldPassword = $env:DB_PASSWORD
$oldAuth = $env:AUTH_MODE
try {
    $env:AUTH_MODE = 'local'
    if (!$env:DB_PASSWORD) {
        $secret = Read-Host 'Enter PostgreSQL password' -AsSecureString
        $env:DB_PASSWORD = [System.Net.NetworkCredential]::new('', $secret).Password
    }
    & .\mvnw.cmd clean verify
    if ($LASTEXITCODE -ne 0) { throw 'Build failed. See errors above.' }
    & java -jar .\target\notification-service-1.0.0.jar
} finally {
    $env:DB_PASSWORD = $oldPassword
    $env:AUTH_MODE = $oldAuth
    Pop-Location
}
