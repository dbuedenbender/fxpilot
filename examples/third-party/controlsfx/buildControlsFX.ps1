# Downloads the ControlsFX sampler and JavaFX 17 from Maven Central at pinned versions, checks their SHA-256 and
# assembles build\ with the application modules (lib\), the JavaFX modules for one platform (javafx\) and the
# java argument file build\controlsfx.args that startControlsFX.ps1 and testControlsFX.ps1 use.
#   .\buildControlsFX.ps1 [win|linux|linux-aarch64|mac|mac-aarch64]   (default: win)
param(
    [string]$Platform = "win"
)

$ErrorActionPreference = "Stop"
$javafxVersion = "17.0.21"
$repo = "https://repo1.maven.org/maven2"
# The progress bar of Invoke-WebRequest slows the download down a lot in Windows PowerShell 5.1.
$ProgressPreference = "SilentlyContinue"

# Application modules: the sampler, the ControlsFX controls and the FXSampler shell.
$modules = [ordered]@{
    "org/controlsfx/controlsfx-samples/11.2.2/controlsfx-samples-11.2.2.jar" = "207665ba770ff96d4f16bff6b0a0eac25e5795ff0bc030c108ecdcbac51ad33b"
    "org/controlsfx/controlsfx/11.2.2/controlsfx-11.2.2.jar"                 = "043c0662d52696347daf84fc690274c6122e0f80a3157a354add3cea83c0dea9"
    "org/controlsfx/fxsampler/1.0.11/fxsampler-1.0.11.jar"                   = "d532ed6d78d370135b1d31bb90aeb2fbec9101843670b7032e696f21eb7c0371"
}
# JavaFX 17 runs on Java 11 and later; the jars carry the native libraries of one platform each.
$javafx = @{
    "javafx-base-win"               = "4faa6d4f2a3bbc7649596eedc7d2db179cec3fa876de30f12005442fcba12adf"
    "javafx-graphics-win"           = "126f5f80ff6f64eb81fcb97e1594351e81ca836eaa0e4942ca10e44579adef22"
    "javafx-controls-win"           = "ab429fb4a1ecf53e73ff7793b135c5c22f59fb1c47b57f32a0ed0d5bbe035ed6"
    "javafx-media-win"              = "9ae722f0b7908e06ca6335b84b586111af542306ec394d2b976cedad812068f1"
    "javafx-web-win"                = "e1d1793da17162d4e5651d6bfd1d23f0b48526bbe7bdc4d614c53e53deaae594"
    "javafx-base-linux"             = "ee2ce8ec814a55fe6987d8804adb235c7adbc6ce4dd4a16340f8c1d810a6980a"
    "javafx-graphics-linux"         = "0ef557253bb7388dff57161b04645e0630e88d30d2e392acc785394fd79804fa"
    "javafx-controls-linux"         = "5f7b64b2094883be308886862b04fa012a1f27b23499ff977387ebcc292866c4"
    "javafx-media-linux"            = "e49166031a2f670d3281efe56478fef09046fc8a3becd601c4011b6ebcc58466"
    "javafx-web-linux"              = "004965400a3a0e0cad312dfc5083f80b5f0759bfbd1ccc31f4c681689c204ede"
    "javafx-base-linux-aarch64"     = "ac9e8513a61399a1ad8e79ec671b605906edb22ab341571836e6fd72cf90b30b"
    "javafx-graphics-linux-aarch64" = "7c2458993d4bd8a8a28f9b77bcf2c7553ed4e99ad7ee86cbc4d9afd6cc1a7511"
    "javafx-controls-linux-aarch64" = "41be465d39628bf09036bb1c7ebde858f9aa44ae81958969e6348dba3fa60616"
    "javafx-media-linux-aarch64"    = "29ef947ac2a38e5443e079b2739c6ea9f3ffcf6b21797e5900936cd96d7ad3ac"
    "javafx-web-linux-aarch64"      = "4c2ce4b5d9b10daabdc89b123f417b5a7f8893eca2aa85c1cb1bb732eb6f0d68"
    "javafx-base-mac"               = "a6682fe7be48b399ad5bcda3fa9ca6d64cd33c2fb68641ab170b4c1a588fe674"
    "javafx-graphics-mac"           = "a760bf34ac5069275a986104f7c6602ce0b4b6aa6b8b3d276d68936cc199dbe6"
    "javafx-controls-mac"           = "07ae5e21892ba11e3fa9845cf496a602f8d948a4d101fe1fbe9eb72c8c52e198"
    "javafx-media-mac"              = "2cb75825cd1c7be0ec560a6716f35810c5aeb950bebacdadfafa2e06d9820aa4"
    "javafx-web-mac"                = "bb16cba8a75a5374d0015a11d37994ab9f7e43a5f232ebf16db21e2c9aa6b3e9"
    "javafx-base-mac-aarch64"       = "8bacf3d7c9202db659aaf738204091e7196f064680d210ddf72de48774864d01"
    "javafx-graphics-mac-aarch64"   = "2874d14291ae56b03f282805b726ec22a75ec9e05cab99e0ca445ea68bdaec98"
    "javafx-controls-mac-aarch64"   = "5f1f50f6583e68a3552b4ad4729ae5516e7945232d075ec9eeaa3870f2ea7df4"
    "javafx-media-mac-aarch64"      = "2e59191a71450f43db120a9c2590a1615f9cb5abf3ddf71a3f56411cc9380957"
    "javafx-web-mac-aarch64"        = "220e99a8156e5f7e9fb681149fef4574da8232d94796221b9779d77077e5238e"
}

# Everything the script prints also goes to build\buildControlsFX.log, which the cleanup below keeps.
$out = Join-Path $PSScriptRoot "build"
$log = Join-Path $out "buildControlsFX.log"
New-Item -ItemType Directory -Force $out | Out-Null
Start-Transcript -Path $log -Force | Out-Null
Write-Host "PowerShell $($PSVersionTable.PSVersion), started as: $([Environment]::CommandLine)"

# "Run with PowerShell" from Explorer opens a console of its own that closes when the script ends. When this is
# the only process on the console, keep it open so that the result stays readable.
Add-Type -Namespace ControlsFX -Name Console -MemberDefinition @'
[DllImport("kernel32.dll")] public static extern uint GetConsoleProcessList(uint[] list, uint count);
'@
$ownConsole = [ControlsFX.Console]::GetConsoleProcessList((New-Object UInt32[] 4), 4) -eq 1 -and
    -not [Console]::IsInputRedirected
function Wait-IfExplorer {
    if ($ownConsole) { Read-Host "Press Enter to close" | Out-Null }
}
trap {
    Write-Host ($_ | Out-String) -ForegroundColor Red
    Write-Host "Log: $log"
    Stop-Transcript | Out-Null
    Wait-IfExplorer
    exit 1
}

if (-not $javafx.Contains("javafx-base-$Platform")) {
    throw "Unknown platform '$Platform'; use win, linux, linux-aarch64, mac or mac-aarch64."
}
Write-Host "Platform: $Platform, JavaFX $javafxVersion"
Get-ChildItem $out | Where-Object { $_.FullName -ne $log } | Remove-Item -Recurse -Force
foreach ($dir in @("lib", "javafx")) {
    New-Item -ItemType Directory -Force (Join-Path $out $dir) | Out-Null
}

[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
function Get-Verified([string]$path, [string]$sha256, [string]$target) {
    $url = "$repo/$path"
    $file = Join-Path $target (Split-Path -Leaf $path)
    Write-Host "Downloading $url ..."
    Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $file
    # .NET instead of Get-FileHash: started from PowerShell 7, Windows PowerShell 5.1 inherits a module path in
    # which Get-FileHash is missing.
    $stream = [IO.File]::OpenRead($file)
    try {
        $bytes = [Security.Cryptography.SHA256]::Create().ComputeHash($stream)
    } finally {
        $stream.Dispose()
    }
    $actual = -join ($bytes | ForEach-Object { $_.ToString("x2") })
    if ($actual -ne $sha256) {
        Remove-Item $file
        throw "SHA-256 mismatch for ${url}: expected $sha256, got $actual"
    }
}
foreach ($entry in $modules.GetEnumerator()) {
    Get-Verified $entry.Key $entry.Value (Join-Path $out "lib")
}
foreach ($module in @("base", "graphics", "controls", "media", "web")) {
    $name = "javafx-$module-$Platform"
    Get-Verified "org/openjfx/javafx-$module/$javafxVersion/javafx-$module-$javafxVersion-$Platform.jar" `
        $javafx[$name] (Join-Path $out "javafx")
}

# Everything runs on the module path. ControlsFX reaches into three internal JavaFX packages, which the module
# system only allows with these exports; jdk.httpserver and java.net.http are for the FxPilot agent, which sits on
# the class path and is not resolved with the main module. Forward slashes, because a backslash in a java argument
# file starts an escape sequence.
$lib = (Join-Path $out "lib") -replace '\\', '/'
$fx = (Join-Path $out "javafx") -replace '\\', '/'
$argFile = Join-Path $out "controlsfx.args"
Set-Content -Encoding ascii $argFile @(
    "--module-path `"$lib;$fx`"",
    "--add-modules jdk.httpserver,java.net.http",
    "--add-exports javafx.base/com.sun.javafx.event=org.controlsfx.controls",
    "--add-exports javafx.controls/com.sun.javafx.scene.control=org.controlsfx.controls",
    "--add-exports javafx.controls/com.sun.javafx.scene.control.behavior=org.controlsfx.controls",
    "--module org.controlsfx.samples/org.controlsfx.ControlsFXSampler"
)
Write-Host "Built $out (start with: java -javaagent:fxpilot.jar=port=8767,token=auto @$argFile)"
Stop-Transcript | Out-Null
Wait-IfExplorer
