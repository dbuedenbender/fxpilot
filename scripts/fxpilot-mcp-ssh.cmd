@echo off
rem Remote wrapper for the FxPilot MCP server: start it on the application host and carry its stdio protocol
rem over SSH. The endpoint itself stays on 127.0.0.1; this script only sets safe defaults and a working directory.
rem
rem   ssh -T appuser@apphost C:\FxPilot\scripts\fxpilot-mcp-ssh.cmd
rem
rem See docs/remote-access.md. Keep stdout clean: every diagnostic goes to stderr.
setlocal

if "%FXPILOT_URL%"=="" set "FXPILOT_URL=http://127.0.0.1:8765"
if "%FXPILOT_TOOLS%"=="" set "FXPILOT_TOOLS=standard"
if "%FXPILOT_EXEC%"=="" set "FXPILOT_EXEC=false"
if "%FXPILOT_DANGEROUS%"=="" set "FXPILOT_DANGEROUS=false"

if "%FXPILOT_WORKDIR%"=="" set "FXPILOT_WORKDIR=%USERPROFILE%\.fxpilot"
if not exist "%FXPILOT_WORKDIR%" (
    mkdir "%FXPILOT_WORKDIR%" >nul 2>nul
    if errorlevel 1 (
        echo [fxpilot] cannot create working directory "%FXPILOT_WORKDIR%" 1>&2
        exit /b 1
    )
)

rem Resolve the jar before changing the working directory.
if not "%FXPILOT_JAR%"=="" for %%I in ("%FXPILOT_JAR%") do set "FXPILOT_JAR=%%~fI"
if "%FXPILOT_JAR%"=="" if exist "%~dp0..\fxpilot.jar" set "FXPILOT_JAR=%~dp0..\fxpilot.jar"
if "%FXPILOT_JAR%"=="" if exist "%~dp0fxpilot.jar" set "FXPILOT_JAR=%~dp0fxpilot.jar"

cd /d "%FXPILOT_WORKDIR%"
if errorlevel 1 (
    echo [fxpilot] cannot enter working directory "%FXPILOT_WORKDIR%" 1>&2
    exit /b 1
)

if not "%FXPILOT_JAR%"=="" (
    if not exist "%FXPILOT_JAR%" (
        echo [fxpilot] jar not found: "%FXPILOT_JAR%" 1>&2
        exit /b 1
    )
    call :run_jar
    exit /b %errorlevel%
)

rem The launcher downloads the pinned release into the per-user cache and verifies its checksum.
call "%~dp0fxpilot-mcp.cmd"
exit /b %errorlevel%

:run_jar
if "%FXPILOT_JAVA%"=="" set "FXPILOT_JAVA=java"
"%FXPILOT_JAVA%" -jar "%FXPILOT_JAR%"
exit /b %errorlevel%
