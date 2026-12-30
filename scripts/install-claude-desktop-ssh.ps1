param(
    [Parameter(Mandatory = $true)][string]$SshHost,
    [string]$RemoteWrapper = "/opt/fxpilot/scripts/fxpilot-mcp-ssh.sh",
    [string]$Ssh = "ssh",
    [string[]]$SshOptions = @("-T", "-o", "BatchMode=yes"),
    [string]$Name = "fxpilot",
    [string]$ConfigPath = "$env:APPDATA\Claude\claude_desktop_config.json"
)

$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "claude-desktop-config.ps1")

if (-not (Get-Command $Ssh -ErrorAction SilentlyContinue)) {
    throw "SSH client '$Ssh' was not found. Pass -Ssh with the full path to ssh.exe if needed."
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

Set-ClaudeMcpServer -Path $ConfigPath -Name $Name -Entry $entry

Write-Host "[fxpilot] registered '$Name' over SSH to $SshHost"
Write-Host "[fxpilot] remote command: $RemoteWrapper"
Write-Host "[fxpilot] config: $ConfigPath"
Write-Host "[fxpilot] restart Claude Desktop completely, then call fx_health"
Write-Host "[fxpilot] see docs/remote-access.md for token, SSH key and working-directory details"
