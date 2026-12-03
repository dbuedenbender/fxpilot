param(
    [Parameter(Mandatory = $true)][string]$SshHost,
    [string]$RemoteWrapper = "/opt/fxpilot/scripts/fxpilot-mcp-ssh.sh",
    [string]$Ssh = "ssh",
    [string[]]$SshOptions = @("-T", "-o", "BatchMode=yes"),
    [string]$Name = "fxpilot",
    [string]$ConfigPath = "$env:APPDATA\Claude\claude_desktop_config.json"
)

$ErrorActionPreference = "Stop"

if (-not (Get-Command $Ssh -ErrorAction SilentlyContinue)) {
    throw "SSH client '$Ssh' was not found. Pass -Ssh with the full path to ssh.exe if needed."
}

$configDir = Split-Path -Parent $ConfigPath
if ($configDir) {
    New-Item -ItemType Directory -Force $configDir | Out-Null
}

if (Test-Path $ConfigPath) {
    $config = Get-Content -Raw $ConfigPath | ConvertFrom-Json
    Copy-Item $ConfigPath "$ConfigPath.bak" -Force
} else {
    $config = [pscustomobject]@{}
}

if (-not $config.PSObject.Properties["mcpServers"]) {
    $config | Add-Member -NotePropertyName "mcpServers" -NotePropertyValue ([pscustomobject]@{})
}

$sshArgs = @()
if ($SshOptions) {
    $sshArgs += @($SshOptions)
}
$sshArgs += @($SshHost)
if ($RemoteWrapper) {
    $sshArgs += $RemoteWrapper
}

$entry = [pscustomobject]@{
    command = $Ssh
    args = $sshArgs
}

if ($config.mcpServers.PSObject.Properties[$Name]) {
    $config.mcpServers.$Name = $entry
} else {
    $config.mcpServers | Add-Member -NotePropertyName $Name -NotePropertyValue $entry
}

$json = $config | ConvertTo-Json -Depth 10
[IO.File]::WriteAllText($ConfigPath, $json, (New-Object System.Text.UTF8Encoding($false)))

Write-Host "[fxpilot] registered '$Name' over SSH to $SshHost"
Write-Host "[fxpilot] remote command: $RemoteWrapper"
Write-Host "[fxpilot] config: $ConfigPath"
Write-Host "[fxpilot] restart Claude Desktop completely, then call fx_health"
Write-Host "[fxpilot] see docs/remote-access.md for token, SSH key and working-directory details"
