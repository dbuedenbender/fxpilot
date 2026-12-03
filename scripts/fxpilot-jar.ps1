# Shared by the installers: downloads the FxPilot jar from Maven Central into the cache and verifies it.

# SHA-256 of the published default version, so the jar is checked against a value from this repository and not
# only against a file from the same server. Keep in sync with fxpilot-mcp.cmd and fxpilot-mcp.sh.
$FxPilotDefaultVersion = "1.1.1"
$FxPilotDefaultSha256 = "a74747a020d1e0be968e453943da7a3353a7d261f444f79bcdcdbe628598193d"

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
    $line = ($out | Select-Object -First 1)
    if ($LASTEXITCODE -ne 0 -or $line -notmatch 'version "(\d+)(\.(\d+))?') {
        throw "cannot run '$Java'; pass -Java C:\path\to\jdk-11\bin\java.exe"
    }
    $major = [int]$Matches[1]
    if ($major -eq 1) { $major = [int]$Matches[3] }
    if ($major -lt 11) {
        throw "'$Java' is Java $major; the FxPilot MCP server needs Java 11 or newer. Pass -Java C:\path\to\jdk-11\bin\java.exe"
    }
}

# Returns the path of the cached jar. Another version is checked against $Sha256 or, without it, against the
# .sha256 file Maven Central publishes next to the jar.
function Get-FxPilotJar {
    param(
        [string]$Version = $FxPilotDefaultVersion,
        [string]$Sha256 = ""
    )
    $cacheDir = Join-Path $env:LOCALAPPDATA "FxPilot"
    $jar = Join-Path $cacheDir "fxpilot-$Version.jar"
    if (Test-Path $jar) {
        return $jar
    }
    $url = "https://repo1.maven.org/maven2/io/github/dbuedenbender/fxpilot/$Version/fxpilot-$Version.jar"
    $part = "$jar.part"
    New-Item -ItemType Directory -Force $cacheDir | Out-Null
    Write-Host "[fxpilot] downloading $url"
    try {
        Invoke-WebRequest -Uri $url -OutFile $part -UseBasicParsing
        $expected = $Sha256
        if (-not $expected -and $Version -eq $FxPilotDefaultVersion) {
            $expected = $FxPilotDefaultSha256
        }
        if (-not $expected) {
            Invoke-WebRequest -Uri "$url.sha256" -OutFile "$part.sha256" -UseBasicParsing
            $expected = (Get-Content -Raw "$part.sha256").Trim().Substring(0, 64)
        }
        if ((Get-FileHash -Algorithm SHA256 $part).Hash -ne $expected) {
            throw "checksum mismatch for $url"
        }
        Move-Item -Force $part $jar
    } finally {
        Remove-Item -Force -ErrorAction SilentlyContinue $part, "$part.sha256"
    }
    return $jar
}
