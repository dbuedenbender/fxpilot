param(
    [string]$Version = "",
    [string]$Sha256 = "",
    [string]$Url = "http://127.0.0.1:8765",
    [string]$Jar = "",
    [string]$Java = "java",
    [string]$Token = ""
)

$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "fxpilot-jar.ps1")
if (-not $Version) {
    $Version = $FxPilotDefaultVersion
}

if (-not (Get-Command claude -ErrorAction SilentlyContinue)) {
    throw "Claude Code CLI ('claude') is not installed or not on PATH."
}

Assert-Java11 $Java
$jar = Resolve-FxPilotJar -Jar $Jar -Version $Version -Sha256 $Sha256

$remove = @("mcp", "remove", "--scope", "user", "fxpilot")
# Windows PowerShell 5.1 turns native stderr into an error record, which "Stop" would make fatal when no entry
# exists yet.
$previous = $ErrorActionPreference
$ErrorActionPreference = "Continue"
try {
    & claude @remove 2>$null | Out-Null
} finally {
    $ErrorActionPreference = $previous
}

$argsList = @("mcp", "add", "--scope", "user", "fxpilot", "-e", "FXPILOT_URL=$Url")
if ($Token) {
    $argsList += @("-e", "FXPILOT_TOKEN=$Token")
}
$argsList += @("--", $Java, "-jar", $jar)

& claude @argsList
if ($LASTEXITCODE -ne 0) {
    throw "claude mcp add failed with exit code $LASTEXITCODE"
}

Write-Host "[fxpilot] jar: $jar"
Write-Host "[fxpilot] registered for Claude Code; run 'claude mcp list' to verify"
