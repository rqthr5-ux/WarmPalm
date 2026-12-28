#requires -Version 5.1
[CmdletBinding()]
param(
    [string] $JdkBin,
    [string] $SdkRoot,
    [string] $Platform = 'android-37.0',
    [string] $BuildToolsVersion = '37.0.0'
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

function Invoke-AndroidTool([string] $Exe, [string[]] $ToolArgs) {
    & $Exe @ToolArgs
    if ($LASTEXITCODE -ne 0) { throw "$Exe failed with code $LASTEXITCODE." }
}

function Assert-PlainPath([string] $Path) {
    $item = Get-Item -Force -LiteralPath $Path
    if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) {
        throw "Refusing to use a link or junction: $Path"
    }
}

if (!$JdkBin -and $env:JAVA_HOME) { $JdkBin = Join-Path $env:JAVA_HOME 'bin' }
if (!$SdkRoot) { $SdkRoot = $env:ANDROID_HOME }
if (!$SdkRoot) { $SdkRoot = $env:ANDROID_SDK_ROOT }
if (!$JdkBin -or !$SdkRoot) { throw 'Set JAVA_HOME and ANDROID_HOME or pass -JdkBin and -SdkRoot.' }
$jdk = (Resolve-Path -LiteralPath $JdkBin).Path
$sdk = (Resolve-Path -LiteralPath $SdkRoot).Path
$bt = Join-Path $sdk "build-tools\$BuildToolsVersion"
$android = Join-Path $sdk "platforms\$Platform\android.jar"
$signer = Join-Path $bt 'lib\apksigner.jar'
foreach ($file in @("$jdk\java.exe", "$jdk\javac.exe", "$jdk\jar.exe", "$jdk\keytool.exe",
                   "$bt\aapt2.exe", "$bt\zipalign.exe", "$bt\lib\d8.jar", $signer, $android)) {
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) { throw "Missing tool or library: $file" }
}

$root = $PSScriptRoot
$inputs = @('src', 'res', 'assets', 'AndroidManifest.xml')
foreach ($part in $inputs) { Assert-PlainPath (Join-Path $root $part) }
$keyDir = Join-Path $root '.local-signing'
$outDir = Join-Path $root 'output'
foreach ($dir in @($keyDir, $outDir)) {
    [void][IO.Directory]::CreateDirectory($dir)
    Assert-PlainPath $dir
}
$store = Join-Path $keyDir 'warmpalm.p12'
$secret = Join-Path $keyDir 'password.dpapi'
$apk = Join-Path $outDir 'WarmPalm.apk'
foreach ($file in @($store, $secret, $apk)) {
    if (Test-Path -LiteralPath $file) { Assert-PlainPath $file }
}
if ((Test-Path -LiteralPath $store) -and !(Test-Path -LiteralPath $secret)) {
    throw 'Signing password missing. Restore the original .local-signing directory.'
}

# Stage files under short, relative names for native SDK tools on Windows.
$tempRoot = (Resolve-Path -LiteralPath ([IO.Path]::GetTempPath())).Path.TrimEnd('\')
$name = 'warmpalm-' + [guid]::NewGuid().ToString('N')
$work = Join-Path $tempRoot $name
$null = New-Item -ItemType Directory -Path $work
Push-Location -LiteralPath $work
try {
    foreach ($part in $inputs) {
        Copy-Item -LiteralPath (Join-Path $root $part) -Destination . -Recurse
    }
    Copy-Item -LiteralPath $android -Destination .\android.jar
    $null = New-Item -ItemType Directory -Path classes, dex
    $sources = @(Get-ChildItem -LiteralPath .\src -Filter '*.java' -File -Recurse | Sort-Object FullName)
    if (!$sources.Count) { throw 'No Java sources found.' }
    Invoke-AndroidTool "$jdk\javac.exe" (@('-encoding', 'UTF-8', '--release', '8', '-classpath', 'android.jar',
                                      '-d', 'classes') + $sources.FullName)
    Invoke-AndroidTool "$jdk\jar.exe" @('cf', 'app.jar', '-C', 'classes', '.')
    Invoke-AndroidTool "$jdk\java.exe" @('-cp', "$bt\lib\d8.jar", 'com.android.tools.r8.D8',
                                        '--min-api', '28', '--lib', 'android.jar', '--output', 'dex', 'app.jar')
    Invoke-AndroidTool "$bt\aapt2.exe" @('compile', '--dir', 'res', '-o', 'res.zip')
    Invoke-AndroidTool "$bt\aapt2.exe" @('link', '-I', 'android.jar', '--manifest', 'AndroidManifest.xml',
        '--min-sdk-version', '28', '--target-sdk-version', '35', '-A', 'assets', '-o', 'unsigned.apk', 'res.zip')
    Invoke-AndroidTool "$jdk\jar.exe" @('uf', 'unsigned.apk', '-C', 'dex', '.')
    Invoke-AndroidTool "$bt\zipalign.exe" @('4', 'unsigned.apk', 'aligned.apk')

    # Windows DPAPI binds the password to this user on this machine.
    if (!(Test-Path -LiteralPath $secret)) {
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        $bytes = New-Object byte[] 32
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        $password = ConvertTo-SecureString ([Convert]::ToBase64String($bytes)) -AsPlainText -Force
        ConvertFrom-SecureString $password | Set-Content -LiteralPath $secret -Encoding ASCII
    }
    $password = Get-Content -LiteralPath $secret | ConvertTo-SecureString
    $previous = $env:WARMPALM_LOCAL_KEYPASS
    try {
        $env:WARMPALM_LOCAL_KEYPASS = [PSCredential]::new('warmpalm', $password).GetNetworkCredential().Password
        if (!(Test-Path -LiteralPath $store)) {
            Invoke-AndroidTool "$jdk\keytool.exe" @('-genkeypair', '-keystore', $store, '-storetype', 'PKCS12',
                '-storepass:env', 'WARMPALM_LOCAL_KEYPASS', '-keypass:env', 'WARMPALM_LOCAL_KEYPASS',
                '-alias', 'warmpalm', '-keyalg', 'RSA', '-keysize', '3072', '-validity', '10000',
                '-dname', 'CN=WarmPalm Demo', '-noprompt')
        }
        Invoke-AndroidTool "$jdk\java.exe" @('-jar', $signer, 'sign', '--ks', $store, '--ks-key-alias', 'warmpalm',
            '--ks-pass', 'env:WARMPALM_LOCAL_KEYPASS', '--key-pass', 'env:WARMPALM_LOCAL_KEYPASS',
            '--out', 'WarmPalm.apk', 'aligned.apk')
    } finally {
        $env:WARMPALM_LOCAL_KEYPASS = $previous
        $password.Dispose()
    }
    Invoke-AndroidTool "$jdk\java.exe" @('-jar', $signer, 'verify', '--verbose', 'WarmPalm.apk')
    Invoke-AndroidTool "$bt\zipalign.exe" @('-c', '4', 'WarmPalm.apk')
    Copy-Item -LiteralPath .\WarmPalm.apk -Destination $apk -Force
    Get-FileHash -LiteralPath $apk -Algorithm SHA256 | Format-List Path, Hash
} finally {
    Pop-Location
    $resolved = (Resolve-Path -LiteralPath $work).Path
    Assert-PlainPath $resolved
    if ($resolved -ne [IO.Path]::GetFullPath($work) -or
        (Split-Path $resolved -Parent) -ne $tempRoot -or
        (Split-Path $resolved -Leaf) -notmatch '^warmpalm-[0-9a-f]{32}$') {
        throw 'Unexpected staging path. Skipping cleanup.'
    }
    Remove-Item -LiteralPath $resolved -Recurse -Force
}
