@echo off
setlocal
cd /d "%~dp0"
docker info >nul 2>&1
if errorlevel 1 (
 echo Start Docker Desktop in Linux container mode and retry.
 exit /b 1
)
if not exist ".env" (
 powershell.exe -NoProfile -Command "$ErrorActionPreference='Stop'; Set-Content -Path '.env' -Value ('EVENTS_DB_PASSWORD=' + [guid]::NewGuid().ToString('N')) -Encoding ASCII"
 if errorlevel 1 exit /b 1
)
docker compose config --quiet
if errorlevel 1 exit /b 1
docker compose up --build -d --wait --wait-timeout 240
if errorlevel 1 (
 docker compose logs --tail=50
 exit /b 1
)
docker compose ps
echo Open http://127.0.0.1:8083 and run Test-gRPC.cmd or Test-Reminder.cmd
