@echo off
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0data.ps1" %*
exit /b %errorlevel%
