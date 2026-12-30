# Builds the MCPB bundle for Claude Desktop: mcpb/manifest.json, the Node launcher and target\fxpilot.jar.
#   scripts\build-mcpb.ps1 [-Version <version>] [-Jar <jar>] [-Out <file>]
# Prints the SHA-256 of the bundle; the release workflow and server.json use it.
param(
    [string]$Version = "",
    [string]$Jar = "target\fxpilot.jar",
    [string]$Out = ""
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    if (-not $Version) {
        [xml]$pom = Get-Content pom.xml
        $Version = $pom.project.version
    }
    if (-not $Out) {
        $Out = "target\fxpilot-$Version.mcpb"
    }
    if (-not (Test-Path $Jar)) {
        throw "Missing $Jar; run mvnw.cmd -DskipTests package first."
    }
    if (-not (Test-Path "mcpb\manifest.json")) {
        throw "Missing mcpb\manifest.json."
    }

    $work = Join-Path ([IO.Path]::GetTempPath()) ("fxpilot-mcpb-" + [Guid]::NewGuid())
    New-Item -ItemType Directory -Force (Join-Path $work "server") | Out-Null
    try {
        Copy-Item mcpb\manifest.json (Join-Path $work "manifest.json")
        Copy-Item mcpb\server\index.js (Join-Path $work "server\index.js")
        Copy-Item $Jar (Join-Path $work "fxpilot.jar")
        Copy-Item docs\media\fxpilot-icon.png (Join-Path $work "icon.png")

        $manifest = Get-Content (Join-Path $work "manifest.json") -Raw
        $manifest = $manifest -replace '"version": "[0-9][^"]*"', ('"version": "' + $Version + '"')
        [IO.File]::WriteAllText((Join-Path $work "manifest.json"), $manifest, (New-Object System.Text.UTF8Encoding($false)))

        New-Item -ItemType Directory -Force (Split-Path -Parent $Out) | Out-Null
        # the packer and its dependencies come from mcpb\package-lock.json, without install scripts
        & npm ci --prefix mcpb --ignore-scripts --no-audit --no-fund | Out-Host
        if ($LASTEXITCODE -ne 0) {
            throw "npm ci failed with exit code $LASTEXITCODE"
        }
        & node mcpb\node_modules\@anthropic-ai\mcpb\dist\cli\cli.js pack $work $Out
        if ($LASTEXITCODE -ne 0) {
            throw "mcpb pack failed with exit code $LASTEXITCODE"
        }
        (Get-FileHash $Out -Algorithm SHA256).Hash.ToLowerInvariant()
    } finally {
        Remove-Item -Recurse -Force $work -ErrorAction SilentlyContinue
    }
} finally {
    Pop-Location
}
