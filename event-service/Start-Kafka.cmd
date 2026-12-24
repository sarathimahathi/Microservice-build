@echo off
setlocal
cd /d "%~dp0kafka"
where java >nul 2>&1 || goto missing
if exist "data\meta.properties" goto start
echo Preparing the local Kafka data directory...
java -cp ".;lib/*" kafka.tools.StorageTool format -t CO4iqgyURZiE2lSpKMhy0g -c server.properties
if errorlevel 1 goto failed
:start
echo Starting Kafka on 127.0.0.1:9092. Leave this window open.
java -Xmx384m -cp ".;lib/*" kafka.Kafka server.properties
if errorlevel 1 goto failed
exit /b 0
:missing
echo Java is missing from PATH. Install a JDK 21 or newer.
:failed
echo Startup failed. Check ports 9092 and 9093 and the error above.
pause
exit /b 1
