$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$setup = Invoke-RestMethod -Uri 'http://127.0.0.1:8081/api/v1/setup' -TimeoutSec 5
if (($setup.team -ne $true) -or ($setup.capacity -ne 15)) {
    throw 'Stopped. Close any old local app, run team.ps1 and wait for Spring Boot to start.'
}
$tool = Get-Command cloudflared.exe -ErrorAction SilentlyContinue
if (-not $tool) { throw 'Install cloudflared and reopen PowerShell. See START-HERE.txt.' }
Write-Host 'Open the https://...trycloudflare.com link below in your browser. Stop sharing with Ctrl+C.'
& $tool.Source tunnel --protocol http2 --edge-ip-version 4 --url http://127.0.0.1:8081
