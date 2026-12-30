# Shared by the Claude Desktop installers: reads claude_desktop_config.json, adds one MCP server and writes it back.

# ConvertTo-Json cuts deeper levels off (Windows PowerShell 5.1 without a warning); 100 is its maximum.
$ClaudeConfigDepth = 100

function Read-ClaudeConfig([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) {
        return [pscustomobject]@{}
    }
    # Claude Desktop writes UTF-8 without a BOM, which Get-Content in Windows PowerShell 5.1 reads as ANSI. The
    # decoder throws on other encodings instead of replacing characters.
    $text = [IO.File]::ReadAllText($Path, (New-Object System.Text.UTF8Encoding($false, $true)))
    if (-not $text.Trim()) {
        return [pscustomobject]@{}
    }
    $options = @{}
    if ((Get-Command ConvertFrom-Json).Parameters.ContainsKey("DateKind")) {
        $options["DateKind"] = "String"   # PowerShell 7 would rewrite strings that look like dates
    }
    $config = ConvertFrom-Json -InputObject $text @options
    if ($config -isnot [System.Management.Automation.PSCustomObject]) {
        throw "$Path does not contain a JSON object; it was left unchanged"
    }
    return $config
}

# Copies the config to a new file next to it and returns its path; an older backup is never overwritten.
function Backup-ClaudeConfig([string]$Path) {
    $stamp = Get-Date -Format "yyyyMMdd-HHmmss"
    $backup = "$Path.$stamp.bak"
    for ($i = 2; Test-Path -LiteralPath $backup; $i++) {
        $backup = "$Path.$stamp-$i.bak"
    }
    [IO.File]::Copy($Path, $backup, $false)
    return $backup
}

function Set-ClaudeMcpServer([string]$Path, [string]$Name, $Entry) {
    # .NET resolves relative paths against the process directory, not the PowerShell location
    $Path = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Path)
    $configDir = Split-Path -Parent $Path
    if ($configDir) {
        New-Item -ItemType Directory -Force $configDir | Out-Null
    }

    $config = Read-ClaudeConfig $Path
    if (-not $config.PSObject.Properties["mcpServers"] -or $null -eq $config.mcpServers) {
        $config | Add-Member -Force -NotePropertyName "mcpServers" -NotePropertyValue ([pscustomobject]@{})
    }
    $config.mcpServers | Add-Member -Force -NotePropertyName $Name -NotePropertyValue $Entry
    $json = ConvertTo-Json -InputObject $config -Depth $ClaudeConfigDepth

    if (Test-Path -LiteralPath $Path) {
        Write-Host "[fxpilot] backup: $(Backup-ClaudeConfig $Path)"
    }
    [IO.File]::WriteAllText($Path, $json, (New-Object System.Text.UTF8Encoding($false)))
}
