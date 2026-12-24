@echo off
setlocal
cd /d "%~dp0kafka"
java --class-path ".;lib/*" VerifyReminder.java
if errorlevel 1 (echo FAIL - See the message above.) else (echo PASS - Kafka delivery verified.)
pause
