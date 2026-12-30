# Points the launchers, the Claude Code plugin, the registry entry and every file in scripts/pinned-files.txt at a
# published version and pins its SHA-256 values. Run it after the deployment is published in the Central Portal and
# the GitHub release is published: the hash of the jar comes from Maven Central and the one of the Claude Desktop
# bundle from the release, and pinning before they exist would make every launcher reject the new version.
param(
    [Parameter(Mandatory = $true)][string]$Version,
    [string]$Sha256 = "",
    [string]$McpbSha256 = ""
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot

# Replace expects a literal replacement; the match is passed to a script block so '$' in the PS1 file stays as is.
function Update-File([string]$Name, [string]$Pattern, [string]$Replacement) {
    $path = Join-Path $root $Name
    $text = [System.IO.File]::ReadAllText($path)
    if ([regex]::Matches($text, $Pattern).Count -eq 0) {
        throw "no line matching '$Pattern' in $Name"
    }
    $updated = [regex]::Replace($text, $Pattern, { param($match) $Replacement })
    if ($updated -ne $text) {
        [System.IO.File]::WriteAllText($path, $updated, (New-Object System.Text.UTF8Encoding($false)))
    }
}

function Get-PublishedSha256([string]$Url, [string]$Parameter) {
    try {
        $text = (Invoke-WebRequest -Uri $Url -UseBasicParsing).Content
    } catch {
        throw "could not download $Url. Is $Version published there? Pass -$Parameter to skip the download."
    }
    if ($text -is [byte[]]) {
        $text = [System.Text.Encoding]::UTF8.GetString($text)
    }
    return $text.Trim()
}

function Assert-Sha256([string]$Value) {
    if ($Value -cnotmatch '^[0-9a-f]{64}$') {
        throw "'$Value' is not a SHA-256. Is $Version published?"
    }
}

try {
    if ($Version -notmatch '^[0-9]+\.[0-9]+\.[0-9]+$') {
        throw "'$Version' is not a version like 1.1.1"
    }

    if (-not $Sha256) {
        $Sha256 = Get-PublishedSha256 "https://repo1.maven.org/maven2/io/github/dbuedenbender/fxpilot/$Version/fxpilot-$Version.jar.sha256" "Sha256"
    }
    if (-not $McpbSha256) {
        $McpbSha256 = Get-PublishedSha256 "https://github.com/dbuedenbender/fxpilot/releases/download/v$Version/fxpilot-$Version.mcpb.sha256" "McpbSha256"
    }
    $Sha256 = $Sha256.ToLowerInvariant()
    $McpbSha256 = $McpbSha256.ToLowerInvariant()
    Assert-Sha256 $Sha256
    Assert-Sha256 $McpbSha256

    # The launchers come last: they name the version the other files still carry when a run was interrupted.
    $launcher = [System.IO.File]::ReadAllText((Join-Path $PSScriptRoot "fxpilot-mcp.sh"))
    $old = [regex]::Match($launcher, '(?m)^DEFAULT_VERSION="([^"]*)"').Groups[1].Value
    foreach ($file in [System.IO.File]::ReadAllLines((Join-Path $PSScriptRoot "pinned-files.txt"))) {
        Update-File $file ('(?<![0-9.])' + [regex]::Escape($old) + '(?![0-9])') $Version
    }

    Update-File "server.json" '"fileSha256": "[^"]*"' "`"fileSha256`": `"$McpbSha256`""
    Update-File "plugins/fxpilot/README.md" 'SHA-256 \(`[0-9a-f]*`\)' "SHA-256 (``$Sha256``)"

    Update-File "scripts/fxpilot-mcp.cmd" '(?m)^set "DEFAULT_SHA256=[^"]*"' "set `"DEFAULT_SHA256=$Sha256`""
    Update-File "scripts/fxpilot-mcp.cmd" '(?m)^set "DEFAULT_VERSION=[^"]*"' "set `"DEFAULT_VERSION=$Version`""
    Update-File "scripts/fxpilot-jar.ps1" '(?m)^\$FxPilotDefaultSha256 = "[^"]*"' "`$FxPilotDefaultSha256 = `"$Sha256`""
    Update-File "scripts/fxpilot-jar.ps1" '(?m)^\$FxPilotDefaultVersion = "[^"]*"' "`$FxPilotDefaultVersion = `"$Version`""
    Update-File "plugins/fxpilot/server/index.js" '(?m)^const SHA256 = "[^"]*"' "const SHA256 = `"$Sha256`""
    Update-File "plugins/fxpilot/server/index.js" '(?m)^const VERSION = "[^"]*"' "const VERSION = `"$Version`""
    Update-File "scripts/fxpilot-mcp.sh" '(?m)^DEFAULT_SHA256="[^"]*"' "DEFAULT_SHA256=`"$Sha256`""
    Update-File "scripts/fxpilot-mcp.sh" '(?m)^DEFAULT_VERSION="[^"]*"' "DEFAULT_VERSION=`"$Version`""
} catch {
    [Console]::Error.WriteLine("[fxpilot] " + $_.Exception.Message)
    exit 1
}

Write-Host "[fxpilot] launchers now pin $Version ($Sha256)"
Write-Host "[fxpilot] LauncherScriptsTest checks that all pinned files agree; commit the change."
