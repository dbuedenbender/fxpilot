@echo off
setlocal
rem SHA-256 of the published default version, so the jar is checked against a value from this repository and not
rem only against a file from the same server. Another FXPILOT_VERSION is checked against FXPILOT_SHA256 or, without
rem it, against the .sha256 file Maven Central publishes next to the jar.
set "DEFAULT_VERSION=1.3.0"
set "DEFAULT_SHA256=cb74310e53525f340f7c8db1d69b7f671c0be9345ca3b3ecf477d19ad7237590"

if "%FXPILOT_VERSION%"=="" set "FXPILOT_VERSION=%DEFAULT_VERSION%"
set "CACHE_DIR=%LOCALAPPDATA%\FxPilot"
set "JAR=%CACHE_DIR%\fxpilot-%FXPILOT_VERSION%.jar"
set "FXP_URL=https://repo1.maven.org/maven2/io/github/dbuedenbender/fxpilot/%FXPILOT_VERSION%/fxpilot-%FXPILOT_VERSION%.jar"
set "FXP_PART=%JAR%.%RANDOM%.part"
set "FXP_EXPECTED=%FXPILOT_SHA256%"
if "%FXP_EXPECTED%"=="" if "%FXPILOT_VERSION%"=="%DEFAULT_VERSION%" set "FXP_EXPECTED=%DEFAULT_SHA256%"

if not exist "%CACHE_DIR%" mkdir "%CACHE_DIR%"
rem Verifies the cached jar on every start and downloads it when it is missing or does not match. The checksum file
rem of a version that is not pinned stays in the cache, so later starts need no network.
rem PowerShell instead of curl.exe: curl's schannel fails where the certificate revocation server is unreachable.
rem Everything goes to stderr, because stdout belongs to the MCP protocol. A PSModulePath inherited from PowerShell 7
rem would keep Windows PowerShell from loading its own modules.
set "PSModulePath="
powershell.exe -NoProfile -NonInteractive -Command "$ErrorActionPreference = 'Stop'; $ProgressPreference = 'SilentlyContinue'; function Get-Sha($file) { [BitConverter]::ToString([Security.Cryptography.SHA256]::Create().ComputeHash([IO.File]::ReadAllBytes($file))).Replace('-', '') }; $sum = $env:JAR + '.sha256'; try { $want = $env:FXP_EXPECTED; if (-not $want) { if (-not (Test-Path -LiteralPath $sum)) { Invoke-WebRequest -UseBasicParsing -Uri ($env:FXP_URL + '.sha256') -OutFile ($env:FXP_PART + '.sha256'); Move-Item -Force ($env:FXP_PART + '.sha256') $sum }; $want = [IO.File]::ReadAllText($sum).Trim().Substring(0, 64) }; if (Test-Path -LiteralPath $env:JAR) { if ((Get-Sha $env:JAR) -eq $want) { exit 0 }; [Console]::Error.WriteLine('[fxpilot] ' + $env:JAR + ' does not match its SHA-256') }; [Console]::Error.WriteLine('[fxpilot] downloading ' + $env:FXP_URL); Invoke-WebRequest -UseBasicParsing -Uri $env:FXP_URL -OutFile $env:FXP_PART; if ((Get-Sha $env:FXP_PART) -ne $want) { throw ('checksum mismatch for ' + $env:FXP_URL) }; Move-Item -Force $env:FXP_PART $env:JAR } catch { [Console]::Error.WriteLine('[fxpilot] cannot provide a verified jar: ' + $_.Exception.Message); Remove-Item -Force -ErrorAction SilentlyContinue $env:FXP_PART, ($env:FXP_PART + '.sha256'), $sum; exit 1 }" 1>&2
if errorlevel 1 exit /b 1

rem FXPILOT_JAVA picks the Java that runs the MCP server (11 or newer) when the one on PATH is older.
if "%FXPILOT_JAVA%"=="" set "FXPILOT_JAVA=java"
"%FXPILOT_JAVA%" -jar "%JAR%"
