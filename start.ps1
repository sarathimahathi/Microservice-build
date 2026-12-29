param([switch]$Rebuild)

$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
docker desktop start
if ($LASTEXITCODE -ne 0) { throw 'Start Docker Desktop and retry.' }
if ($Rebuild) {
    docker compose up --build -d
} else {
    docker compose up -d
}
if ($LASTEXITCODE -ne 0) { throw 'Docker startup failed. Check the service error above and run docker compose ps -a.' }

Write-Host 'Waiting for Keycloak, Groups, Chat and Location...'
for ($attempt = 1; $attempt -le 90; $attempt++) {
    $identity = curl.exe -s --max-time 3 -o NUL -w "%{http_code}" http://localhost:8180/realms/circle
    $ready = $identity -eq '200'
    foreach ($port in 8082,8084) {
        $health = curl.exe -s --max-time 3 -o NUL -w "%{http_code}" "http://127.0.0.1:$port/actuator/health"
        if ($health -ne '200') { $ready = $false }
    }
    if ($ready) {
        $group = '00000000-0000-0000-0000-000000000000'
        foreach ($path in "groups","chat/direct","location/$group") {
            $status = curl.exe -s --max-time 3 -o NUL -w "%{http_code}" "http://127.0.0.1:9080/api/$path"
            if ($status -ne '401') { $ready = $false }
        }
    }
    if ($ready) { break }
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
