$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$previous = $env:DB_PASSWORD
try {
    if (-not $env:DB_PASSWORD) {
        $secret = Read-Host "PostgreSQL password" -AsSecureString
        $env:DB_PASSWORD = [System.Net.NetworkCredential]::new('', $secret).Password
    }
    if (Test-Path '.\dist\event-service.jar') {
        java -jar .\dist\event-service.jar
    } else {
        .\mvnw.cmd spring-boot:run
    }
    if ($LASTEXITCODE -ne 0) { throw 'Startup failed. Check the error above.' }
} finally {
    $env:DB_PASSWORD = $previous
}
