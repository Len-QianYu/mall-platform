@echo off
rem Compatibility entry for product benchmarks.
call "%~dp0product\run.cmd" %*
exit /b %errorlevel%
