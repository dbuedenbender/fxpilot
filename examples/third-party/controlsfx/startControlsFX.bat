@echo off
rem Starts the ControlsFX sampler with the FxPilot agent.
rem Runs startControlsFX.ps1 with -ExecutionPolicy Bypass, so that it also runs under the policy AllSigned, and passes the
rem arguments on. Started by double-click, the window stays open when the sampler fails.
setlocal
rem Explorer starts a batch file as: cmd.exe /c ""<file>" " - the space before the last quote marks a double-click.
setlocal EnableDelayedExpansion
if "!cmdcmdline:~-2,1!"==" " (endlocal & set "DOUBLECLICK=1") else endlocal
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0startControlsFX.ps1" %*
set "RC=%ERRORLEVEL%"
if defined DOUBLECLICK if not "%RC%"=="0" pause
exit /b %RC%