@echo off
setlocal
cd /d "%~dp0"
if exist gradlew.bat (
  call gradlew.bat testDebugUnitTest
) else (
  gradle testDebugUnitTest
)
if errorlevel 1 exit /b %errorlevel%
