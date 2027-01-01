# Starts the ControlsFX sampler from build\ with the FxPilot agent (actions enabled), replays every plan in plans\,
# prints a summary and stops the sampler again. Exit code 0 when all plans pass, 1 when a plan fails, 2 on setup
# errors.
#   -Java        java.exe that runs the sampler, any Java 11+ (default: JAVA, else java on the PATH)
#   -ReplayJava  java.exe 11+ for the replay (default: FXPILOT_JAVA, else JAVA_HOME\bin\java.exe, else java)
#   -FxPilotJar  fxpilot.jar, agent and replay CLI in one (default: FXPILOT_JAR, else the jar of a source build)
#   -Port        endpoint port (default: FXPILOT_PORT, else 8767)
#   -Password    value for ${password} in the plans (default: TEST_PASSWORD, else secret)
param(
    [string]$Java,
    [string]$ReplayJava,
    [string]$FxPilotJar,
    [int]$Port,
    [string]$Password
)

# "Run with PowerShell" from Explorer opens a console of its own that closes when the script ends. When this is
# the only process on the console, keep it open so that the summary stays readable.
Add-Type -Namespace ControlsFX -Name Console -MemberDefinition @'
[DllImport("kernel32.dll")] public static extern uint GetConsoleProcessList(uint[] list, uint count);
'@
$ownConsole = [ControlsFX.Console]::GetConsoleProcessList((New-Object UInt32[] 4), 4) -eq 1 -and
    -not [Console]::IsInputRedirected
function Exit-Script([int]$code, [string]$message) {
    if ($message) { Write-Host $message -ForegroundColor Red }
    if ($ownConsole) { Read-Host "Press Enter to close" | Out-Null }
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
if (-not $ReplayJava) {
    $javaHome = Get-Setting "JAVA_HOME" ""
    $ReplayJava = Get-Setting "FXPILOT_JAVA" $(if ($javaHome) { Join-Path $javaHome "bin\java.exe" } else { "java" })
}
if (-not $FxPilotJar) {
    $FxPilotJar = Get-Setting "FXPILOT_JAR" (Join-Path $PSScriptRoot "..\..\..\target\fxpilot.jar")
}
if (-not $Port) { $Port = [int](Get-Setting "FXPILOT_PORT" "8767") }
if (-not $Password) { $Password = Get-Setting "TEST_PASSWORD" "secret" }

$argFile = Join-Path $PSScriptRoot "build\controlsfx.args"
$plans = Get-ChildItem (Join-Path $PSScriptRoot "plans") -Filter *.json | Sort-Object Name
$tokenDir = Get-Setting "FXPILOT_TOKEN_DIR" (Join-Path $env:LOCALAPPDATA "FxPilot\ports")
$tokenFile = Join-Path $tokenDir "$Port.token"

function Get-ListenerPid {
    $conn = Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort $Port -State Listen -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if ($conn) { $conn.OwningProcess }
}

foreach ($file in @($argFile, $FxPilotJar)) {
    if (-not (Test-Path $file)) {
        Exit-Script 2 "Missing $file"
    }
}
$FxPilotJar = (Resolve-Path $FxPilotJar).Path
# The replay needs Java 11+; a dry run fails fast with an older java instead of failing every plan later.
try {
    & $ReplayJava -jar $FxPilotJar --replay $plans[0].FullName --dry-run --var "password=$Password" > $null 2> $null
    $dryRun = $LASTEXITCODE
} catch {
    $dryRun = 1
}
if ($dryRun -ne 0) {
    Exit-Script 2 "$ReplayJava cannot run $FxPilotJar. Pass -ReplayJava or set JAVA_HOME to a Java 11+ runtime."
}
$busy = Get-ListenerPid
if ($busy) {
    Exit-Script 2 "Port $Port is already in use by process $busy; stop it first."
}

Write-Host "Starting the ControlsFX sampler on port $Port ..."
# The replays act on the app. The endpoint takes the strictest value of all sources, so a variable set for
# startControlsFX.ps1 would override the property below.
$savedReadOnly = $env:FXPILOT_READONLY
$env:FXPILOT_READONLY = $null
try {
    # The plans match JavaFX's English button labels (Next, Finish). Pin the locale so the replays
    # pass on a non-English system too.
    $app = Start-Process -FilePath $Java -WindowStyle Minimized -PassThru -ArgumentList @(
        "`"-javaagent:$FxPilotJar=port=$Port,token=auto`"", "-Dfxpilot.readonly=false",
        "-Duser.language=en", "-Duser.country=US", "`"@$argFile`"")
} catch {
    Exit-Script 2 "Cannot start ${Java}: $_"
} finally {
    $env:FXPILOT_READONLY = $savedReadOnly
}

$rc = 2
try {
    # Wait up to 90 s until the endpoint reports the main window.
    $up = $false
    for ($waited = 1; $waited -le 90 -and -not $app.HasExited; $waited++) {
        Start-Sleep -Seconds 1
        if (-not (Test-Path $tokenFile)) { continue }
        $token = (Get-Content $tokenFile -TotalCount 1).Trim()
        try {
            $health = Invoke-WebRequest -UseBasicParsing -TimeoutSec 3 -Headers @{ "X-FxPilot-Token" = $token } `
                -Uri "http://127.0.0.1:$Port/health"
            if ($health.Content -match "FXSampler") { $up = $true; break }
        } catch { }
    }
    if (-not $up) {
        throw "The ControlsFX sampler did not come up within 90 s."
    }
    Write-Host "The ControlsFX sampler is up after $waited s."

    $failed = @()
    foreach ($plan in $plans) {
        Write-Host ""
        Write-Host "=== $($plan.BaseName)"
        & $ReplayJava -jar $FxPilotJar --replay $plan.FullName --port $Port --var "password=$Password"
        if ($LASTEXITCODE -ne 0) { $failed += $plan.BaseName }
    }
    Write-Host ""
    Write-Host "Plans passed: $($plans.Count - $failed.Count), failed: $($failed.Count)"
    if ($failed.Count -gt 0) {
        Write-Host "Failed: $($failed -join ' ')" -ForegroundColor Red
        $rc = 1
    } else {
        $rc = 0
    }
} catch {
    Write-Host $_ -ForegroundColor Red
} finally {
    if (-not $app.HasExited) { Stop-Process -Id $app.Id -Force }
}
Exit-Script $rc
