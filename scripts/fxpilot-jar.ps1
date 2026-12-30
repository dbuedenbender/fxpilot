# Shared by the installers: downloads the FxPilot jar from Maven Central into the cache and verifies it.

# SHA-256 of the published default version, so the jar is checked against a value from this repository and not
# only against a file from the same server. Keep in sync with fxpilot-mcp.cmd and fxpilot-mcp.sh.
$FxPilotDefaultVersion = "1.3.0"
$FxPilotDefaultSha256 = "cb74310e53525f340f7c8db1d69b7f671c0be9345ca3b3ecf477d19ad7237590"

# Path of a local jar (-Jar, e.g. a build that is not published yet) or of the downloaded one.
function Resolve-FxPilotJar([string]$Jar, [string]$Version, [string]$Sha256) {
    if ($Jar) {
        return (Resolve-Path $Jar).Path
    }
    return Get-FxPilotJar -Version $Version -Sha256 $Sha256
}

# The MCP server needs Java 11 or newer; machines that run an old application often have Java 8 on PATH.
function Assert-Java11([string]$Java) {
    $out = & cmd /c "`"$Java`" -version 2>&1"
    # JDK_JAVA_OPTIONS and JAVA_TOOL_OPTIONS print a NOTE or "Picked up ..." line before the version.
    $line = ($out | Where-Object { $_ -match 'version "' } | Select-Object -First 1)
    if ($LASTEXITCODE -ne 0 -or $line -notmatch 'version "(\d+)(\.(\d+))?') {
        throw "cannot run '$Java'; pass -Java C:\path\to\jdk-11\bin\java.exe"
    }
    $major = [int]$Matches[1]
    if ($major -eq 1) { $major = [int]$Matches[3] }
    if ($major -lt 11) {
        throw "'$Java' is Java $major; the FxPilot MCP server needs Java 11 or newer. Pass -Java C:\path\to\jdk-11\bin\java.exe"
    }
}

# Returns the path of the cached jar. The cached file is hashed on every call and downloaded again when it does not
# match. Another version is checked against $Sha256 or, without it, against the .sha256 file Maven Central publishes
# next to the jar, which is kept in the cache.
function Get-FxPilotJar {
    param(
        [string]$Version = $FxPilotDefaultVersion,
        [string]$Sha256 = ""
    )
    $cacheDir = Join-Path $env:LOCALAPPDATA "FxPilot"
    $jar = Join-Path $cacheDir "fxpilot-$Version.jar"
    $url = "https://repo1.maven.org/maven2/io/github/dbuedenbender/fxpilot/$Version/fxpilot-$Version.jar"
    $part = "$jar.$PID.part"
    New-Item -ItemType Directory -Force $cacheDir | Out-Null
    try {
        $expected = $Sha256
        if (-not $expected -and $Version -eq $FxPilotDefaultVersion) {
            $expected = $FxPilotDefaultSha256
        }
        if (-not $expected) {
            if (-not (Test-Path "$jar.sha256")) {
                Invoke-WebRequest -Uri "$url.sha256" -OutFile "$part.sha256" -UseBasicParsing
                Move-Item -Force "$part.sha256" "$jar.sha256"
            }
            $expected = (Get-Content -Raw "$jar.sha256").Trim().Substring(0, 64)
        }
        if (Test-Path $jar) {
            if ((Get-FileHash -Algorithm SHA256 $jar).Hash -eq $expected) {
                return $jar
            }
            Write-Host "[fxpilot] $jar does not match its SHA-256"
        }
        Write-Host "[fxpilot] downloading $url"
        Invoke-WebRequest -Uri $url -OutFile $part -UseBasicParsing
        if ((Get-FileHash -Algorithm SHA256 $part).Hash -ne $expected) {
            throw "checksum mismatch for $url"
        }
        Move-Item -Force $part $jar
    } catch {
        Remove-Item -Force -ErrorAction SilentlyContinue "$jar.sha256"
        throw
    } finally {
        Remove-Item -Force -ErrorAction SilentlyContinue $part, "$part.sha256"
    }
    return $jar
}
