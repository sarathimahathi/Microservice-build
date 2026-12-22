$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
docker desktop start
if ($LASTEXITCODE -ne 0) { throw 'Start Docker Desktop and retry.' }
docker compose up -d
if ($LASTEXITCODE -ne 0) { throw 'Docker build failed. Check the output above.' }

Write-Host 'Waiting for Keycloak...'
for ($attempt = 1; $attempt -le 90; $attempt++) {
    $identity = curl.exe -s --max-time 3 -o NUL -w "%{http_code}" http://localhost:8180/realms/circle
    if ($identity -eq '200') { break }
    Start-Sleep -Seconds 2
}
if ($attempt -gt 90) { throw 'Check docker compose logs --tail 30' }
if (Get-NetTCPConnection -LocalPort 5173 -State Listen -ErrorAction SilentlyContinue) {
    Write-Host 'Port 5173 is already in use. Check http://localhost:5173 before restarting the frontend.'
    return
}
Set-Location frontend
if (!(Test-Path node_modules/.bin/vite.cmd)) {
    npm.cmd ci
    if ($LASTEXITCODE -ne 0) { throw 'Frontend installation failed.' }
}
npm.cmd run live
