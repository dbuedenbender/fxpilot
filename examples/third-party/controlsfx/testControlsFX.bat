@echo off
rem Replays all plans against a fresh ControlsFX sampler.
rem Runs testControlsFX.ps1 with -ExecutionPolicy Bypass, so that it also runs under the policy AllSigned, and passes the
rem arguments on. Started by double-click, the window stays open until a key is pressed.
setlocal
rem Explorer starts a batch file as: cmd.exe /c ""<file>" " - the space before the last quote marks a double-click.
setlocal EnableDelayedExpansion
if "!cmdcmdline:~-2,1!"==" " (endlocal & set "DOUBLECLICK=1") else endlocal
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0testControlsFX.ps1" %*
set "RC=%ERRORLEVEL%"
if defined DOUBLECLICK pause
exit /b %RC%