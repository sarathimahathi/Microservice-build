@echo off
setlocal
cd /d "%~dp0"
java -Dloader.main=com.circleup.events.VerifyGrpc -cp dist\event-service.jar org.springframework.boot.loader.launch.PropertiesLauncher
if errorlevel 1 (echo FAIL - check the running application and port 9094.) else (echo Verification completed.)
pause
