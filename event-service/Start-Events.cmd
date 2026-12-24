@echo off
cd /d "%~dp0"
powershell.exe -NoProfile -Command "$ErrorActionPreference='Stop'; try { if (-not $env:DB_PASSWORD) { $env:DB_PASSWORD = [System.Net.NetworkCredential]::new('',(Read-Host 'PostgreSQL password' -AsSecureString)).Password }; java -jar .\dist\event-service.jar } finally { Remove-Item Env:DB_PASSWORD -ErrorAction SilentlyContinue }"
pause
