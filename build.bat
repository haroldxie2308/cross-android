@echo off
setlocal
cd /d "%~dp0"
if exist gradlew.bat (
  call gradlew.bat assembleDebug
) else (
  gradle assembleDebug
)
if errorlevel 1 exit /b %errorlevel%
