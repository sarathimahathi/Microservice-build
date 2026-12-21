$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
function Read-CircleSecret([string]$Prompt) {
    $secure = Read-Host $Prompt -AsSecureString
    return [Net.NetworkCredential]::new('', $secure).Password
}
try {
    $env:LIVEKIT_URL = (Read-Host 'LiveKit Cloud project URL (wss://...)').Trim().TrimEnd('/')
    if ($env:LIVEKIT_URL -notmatch '^wss://[a-zA-Z0-9.-]+$') { throw 'Paste the wss:// URL from your LiveKit project.' }
    $env:LIVEKIT_API_KEY = (Read-Host 'LiveKit API key').Trim()
    $env:LIVEKIT_API_SECRET = (Read-CircleSecret 'LiveKit API secret').Trim()
    $env:CIRCLEUP_MEMBERS = 'true'
    $env:CIRCLEUP_FIRST = [guid]::NewGuid().ToString('N')
    Write-Host 'First run only: after Spring Boot starts, open this private setup link on this computer. Never share it.'
    Write-Host "http://localhost:8081/#first=$env:CIRCLEUP_FIRST" -ForegroundColor Cyan
    Write-Host 'Keep this window running. Use the HTTPS address from share.ps1 in the browser.'
    & "$PSScriptRoot\start.ps1"
} finally {
    foreach ($item in 'LIVEKIT_URL','LIVEKIT_API_KEY','LIVEKIT_API_SECRET','CIRCLEUP_FIRST','CIRCLEUP_MEMBERS') {
        Remove-Item "Env:$item" -ErrorAction SilentlyContinue
    }
}
