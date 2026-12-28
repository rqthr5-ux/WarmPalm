#requires -Version 5.1
[CmdletBinding()]
param([string] $Adb, [string] $Serial, [switch] $Launch)
$ErrorActionPreference = 'Stop'
if (!$Adb) {
    $cmd = Get-Command adb.exe -ErrorAction SilentlyContinue
    if ($cmd) { $Adb = $cmd.Source }
    elseif ($env:ANDROID_HOME) { $Adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe' }
    else { $Adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe' }
}
if (!(Test-Path -LiteralPath $Adb -PathType Leaf)) { throw 'Set -Adb to the path of adb.exe.' }
$apk = Join-Path $PSScriptRoot 'output\WarmPalm.apk'
if (!(Test-Path -LiteralPath $apk -PathType Leaf)) { throw 'Build output/WarmPalm.apk first.' }
$devices = @(& $Adb devices)
if ($LASTEXITCODE -ne 0) { throw 'ADB unavailable.' }
$phones = @(
    foreach ($line in $devices) {
        if ($line -notmatch '^(\S+)\s+device\s*$') { continue }
        $id = $Matches[1]
        if ($Serial -and $id -cne $Serial) { continue }
        $device = (& $Adb -s $id shell getprop ro.product.device)
        if ($LASTEXITCODE -eq 0 -and $device -ceq 'aurora') { $id }
    }
)
if ($phones.Count -eq 0) { throw 'No authorized Xiaomi 14 Ultra (aurora) is online.' }
if ($phones.Count -ne 1) { throw 'Multiple 14 Ultra connections. Please specify -Serial.' }
$selected = $phones[0]
& $Adb -s $selected install -r $apk
if ($LASTEXITCODE -ne 0) { throw 'Installation failed. Check the phone for an install prompt.' }
$installed = & $Adb -s $selected shell pm path cn.rq.warmpalm
if ($LASTEXITCODE -ne 0 -or !$installed -or $installed -notmatch '^package:') { throw 'Package not found after install.' }
Write-Output 'WarmPalm installed on Xiaomi 14 Ultra.'
if ($Launch) {
    & $Adb -s $selected shell am start -W -n cn.rq.warmpalm/.MainActivity
    if ($LASTEXITCODE -ne 0) { throw 'App launch failed.' }
}
