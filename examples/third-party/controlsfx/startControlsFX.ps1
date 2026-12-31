# Starts the ControlsFX sampler from build\ with the FxPilot agent, read-only by default. Further arguments go to
# the sampler.
#   -Java       java.exe of any Java 11+ runtime (default: JAVA, else java on the PATH)
#   -FxPilotJar fxpilot.jar, agent and MCP server in one (default: FXPILOT_JAR, else the jar of a source build)
#   -Port       endpoint port (default: FXPILOT_PORT, else 8767, apart from the demo on 8765)
#   -ReadOnly   true or false (default: FXPILOT_READONLY, else true).
#               FXPILOT_READONLY=true wins over false, because the endpoint takes the stricter value.
param(
    [string]$Java,
    [string]$FxPilotJar,
    [int]$Port,
    [string]$ReadOnly,
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$AppArgs
)

# "Run with PowerShell" from Explorer opens a console of its own that closes when the script ends. When this is
# the only process on the console, keep it open after a failure so that the message stays readable.
Add-Type -Namespace ControlsFX -Name Console -MemberDefinition @'
[DllImport("kernel32.dll")] public static extern uint GetConsoleProcessList(uint[] list, uint count);
'@
$ownConsole = [ControlsFX.Console]::GetConsoleProcessList((New-Object UInt32[] 4), 4) -eq 1 -and
    -not [Console]::IsInputRedirected
function Exit-Script([int]$code, [string]$message) {
    if ($message) { Write-Host $message -ForegroundColor Red }
    if ($ownConsole -and $code -ne 0) { Read-Host "Press Enter to close" | Out-Null }
    exit $code
}

# Explorer keeps the environment it started with, so variables set later only show up in the registry.
# Windows PowerShell 5.1 may have no $PSScriptRoot yet in the parameter defaults, so defaults are resolved here.
function Get-Setting([string]$name, [string]$default) {
    foreach ($scope in @("Process", "User", "Machine")) {
        $value = [Environment]::GetEnvironmentVariable($name, $scope)
        if ($value) { return $value }
    }
    $default
}
if (-not $Java) { $Java = Get-Setting "JAVA" "java" }
if (-not $FxPilotJar) {
    $FxPilotJar = Get-Setting "FXPILOT_JAR" (Join-Path $PSScriptRoot "..\..\..\target\fxpilot.jar")
}
if (-not $Port) { $Port = [int](Get-Setting "FXPILOT_PORT" "8767") }
if (-not $ReadOnly) { $ReadOnly = Get-Setting "FXPILOT_READONLY" "true" }

$argFile = Join-Path $PSScriptRoot "build\controlsfx.args"
if (-not (Test-Path $argFile)) {
    Exit-Script 1 "Missing $argFile; run buildControlsFX.ps1 first."
}
if (-not (Test-Path $FxPilotJar)) {
    Exit-Script 1 "Missing $FxPilotJar; pass -FxPilotJar or set FXPILOT_JAR to fxpilot.jar."
}
$FxPilotJar = (Resolve-Path $FxPilotJar).Path

try {
    # The plans match JavaFX's English button labels (Next, Finish). Pin the locale so the sampler
    # behaves the same on a non-English system.
    & $Java "-javaagent:$FxPilotJar=port=$Port,token=auto" "-Dfxpilot.readonly=$ReadOnly" `
        "-Duser.language=en" "-Duser.country=US" "@$argFile" @AppArgs
} catch {
    Exit-Script 1 "Cannot start ${Java}: $_"
}
if ($LASTEXITCODE -ne 0) {
    Exit-Script $LASTEXITCODE "The ControlsFX sampler ended with exit code $LASTEXITCODE."
}
