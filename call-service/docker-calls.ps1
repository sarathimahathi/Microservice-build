param([ValidateSet('Up','Down','Logs','Status','Setup')][string]$Action='Up')
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
function Invoke-Compose { & docker compose @args; if ($LASTEXITCODE -ne 0) { throw 'Docker Compose command failed.' } }
function Read-Secret([string]$Prompt) { [Net.NetworkCredential]::new('',(Read-Host $Prompt -AsSecureString)).Password }
if ($Action -eq 'Up' -and -not (Test-Path .env)) {
    $url=(Read-Host 'LiveKit Cloud WSS URL').Trim().TrimEnd('/')
    $key=(Read-Host 'LiveKit API key').Trim()
    $secret=(Read-Secret 'LiveKit API secret').Trim()
    if ($url -notmatch '^wss://[a-zA-Z0-9.-]+(:[0-9]+)?$' -or $key -notmatch '^[A-Za-z0-9_-]+$' -or $secret -notmatch '^[A-Za-z0-9_+/=.-]+$' -or $key -eq 'devkey' -or $secret -eq 'secret') { throw 'Invalid LiveKit credentials format.' }
    $db=[guid]::NewGuid().ToString('N')+[guid]::NewGuid().ToString('N')
    $first=[guid]::NewGuid().ToString('N')+[guid]::NewGuid().ToString('N')
    @("DB_PASSWORD=$db","LIVEKIT_URL=$url","LIVEKIT_API_KEY=$key","LIVEKIT_API_SECRET=$secret","CIRCLEUP_FIRST=$first") | Set-Content -Encoding ascii .env
    Write-Host 'Private .env created. Do not commit or share it.'
}
switch ($Action) {
    'Up' { Invoke-Compose up -d --build --wait; Write-Host 'Open http://localhost:8081. First account: run .\docker-calls.ps1 Setup' }
    'Down' { Invoke-Compose down }
    'Logs' { Invoke-Compose logs -f call-service }
    'Status' { Invoke-Compose ps }
    'Setup' { $line=Get-Content .env | Where-Object { $_ -match '^CIRCLEUP_FIRST=' } | Select-Object -First 1; if (-not $line -or $line.Length -lt 47) { throw 'Bootstrap token missing or removed.' }; Write-Host ('Private setup URL: http://localhost:8081/#first='+$line.Substring(15)); Write-Host 'Do not share this link.' }
}
