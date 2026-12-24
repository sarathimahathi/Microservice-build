@echo off
setlocal
cd /d "%~dp0"
docker compose --profile test run --build --rm tests
set "result=%ERRORLEVEL%"
docker compose --profile test stop events-test-db
exit /b %result%
