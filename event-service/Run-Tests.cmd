@echo off
setlocal
cd /d "%~dp0"
echo This writes sample data to circleup_events_test on localhost:5432.
echo Create that separate database in pgAdmin and start Kafka first.
set "TEST_DB_URL=jdbc:postgresql://127.0.0.1:5432/circleup_events_test"
set "TEST_KAFKA_BOOTSTRAP=127.0.0.1:9092"
powershell.exe -NoProfile -Command "$ErrorActionPreference='Stop'; if (-not $env:DB_PASSWORD) { $env:DB_PASSWORD=[System.Net.NetworkCredential]::new('',(Read-Host 'PostgreSQL password' -AsSecureString)).Password }; .\mvnw.cmd clean test; exit $LASTEXITCODE"
if errorlevel 1 (echo Tests failed. Review the messages above.) else (echo Build completed. Check the tests run and skipped counts above.)
pause
