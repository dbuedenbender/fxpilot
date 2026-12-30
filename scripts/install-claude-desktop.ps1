param(
    [string]$Version = "",
    [string]$Sha256 = "",
    [string]$Url = "http://127.0.0.1:8765",
    [string]$Jar = "",
    [string]$Java = "java",
    [string]$Token = "",
    [string]$ConfigPath = "$env:APPDATA\Claude\claude_desktop_config.json"
)

$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "fxpilot-jar.ps1")
. (Join-Path $PSScriptRoot "claude-desktop-config.ps1")
if (-not $Version) {
    $Version = $FxPilotDefaultVersion
}
Assert-Java11 $Java
$jar = Resolve-FxPilotJar -Jar $Jar -Version $Version -Sha256 $Sha256

$envMap = [ordered]@{ FXPILOT_URL = $Url }
if ($Token) {
    $envMap["FXPILOT_TOKEN"] = $Token
}

$entry = [pscustomobject]@{
    command = $Java
    args = @("-jar", $jar)
    env = [pscustomobject]$envMap
}

Set-ClaudeMcpServer -Path $ConfigPath -Name "fxpilot" -Entry $entry

Write-Host "[fxpilot] jar: $jar"
Write-Host "[fxpilot] config: $ConfigPath"
Write-Host "[fxpilot] restart Claude Desktop completely, then call fx_health"
