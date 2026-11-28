# Builds Verse without Gradle:
#   tv/     -> Verse.apk        (the browser for Android TV)
#   remote/ -> VerseRemote.apk  (phone app; bundles Verse.apk so it can install/update it on the TV)
# Signing: set SIGNING_KEYSTORE (.jks) and SIGNING_PASS. Without them a throwaway debug key is created.
# Works on Windows PowerShell 5.1 and PowerShell 7 (Linux CI).
param(
    [string]$Sdk = $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }),
    [string]$BuildTools = '34.0.0',
    [string]$Platform = 'android-35',
    [int]$VersionCode = 1,
    [string]$VersionName = '1.0'
)
$ErrorActionPreference = 'Stop'

$onWindows = $env:OS -eq 'Windows_NT'
$exe = if ($onWindows) { '.exe' } else { '' }
$bat = if ($onWindows) { '.bat' } else { '' }
$bt = Join-Path (Join-Path $Sdk 'build-tools') $BuildTools
$androidJar = Join-Path (Join-Path (Join-Path $Sdk 'platforms') $Platform) 'android.jar'
$jdkBin = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin' } else { Split-Path (Get-Command javac).Source }
$root = $PSScriptRoot
$out = Join-Path $root 'build'

function Run([string]$what, [scriptblock]$cmd) {
    & $cmd | Out-Host
    if ($LASTEXITCODE -ne 0) { throw "$what failed (exit $LASTEXITCODE)" }
}

function Add-ToZip([string]$zipPath, [string]$file, [string]$entry) {
    try { Add-Type -AssemblyName System.IO.Compression.FileSystem } catch { }
    $mode = if (Test-Path $zipPath) { 'Update' } else { 'Create' }
    $zip = [System.IO.Compression.ZipFile]::Open($zipPath, $mode)
    try { [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $file, $entry) | Out-Null } finally { $zip.Dispose() }
}

# javac + d8 for every .java under $srcDirs; returns the folder holding classes.dex
function Build-Dex([string]$name, [string[]]$srcDirs) {
    $work = Join-Path $out $name
    $classes = Join-Path $work 'classes'
    New-Item -ItemType Directory -Force $classes | Out-Null
    $sources = Get-ChildItem $srcDirs -Recurse -Filter *.java | ForEach-Object { $_.FullName }
    Run "javac $name" { & (Join-Path $jdkBin "javac$exe") --release 11 -classpath $androidJar -encoding UTF-8 -nowarn -d $classes $sources }
    $classFiles = Get-ChildItem $classes -Recurse -Filter *.class | ForEach-Object { $_.FullName }
    Run "d8 $name" { & (Join-Path $bt "d8$bat") --release --min-api 23 --lib $androidJar --output $work $classFiles }
    return $work
}

$script:signKs = $env:SIGNING_KEYSTORE
$script:signPass = $env:SIGNING_PASS
function Ensure-Key {
    if ($script:signKs -and $script:signPass) { return }
    $script:signKs = Join-Path $out 'debug.jks'
    $script:signPass = 'android'
    if (-not (Test-Path $script:signKs)) {
        Run 'keytool' { & (Join-Path $jdkBin "keytool$exe") -genkeypair -keystore $script:signKs -alias debug -keyalg RSA -keysize 2048 -validity 10000 -storepass android -keypass android -dname 'CN=Debug' 2>&1 | Out-Null }
    }
    Write-Host 'No SIGNING_KEYSTORE set: signing with a throwaway debug key.'
}

function Build-Apk([string]$module, [string]$apkName, [int]$minSdk, [int]$targetSdk, [string]$assets) {
    $dir = Join-Path $root $module
    $work = Join-Path $out $module
    $gen = Join-Path $work 'gen'
    New-Item -ItemType Directory -Force $gen | Out-Null
    $resZip = Join-Path $work 'res.zip'
    $unaligned = Join-Path $work 'unaligned.apk'
    Run "aapt2 compile $module" { & (Join-Path $bt "aapt2$exe") compile --dir (Join-Path $dir 'res') -o $resZip }
    $link = @('link', '-I', $androidJar, '--manifest', (Join-Path $dir 'AndroidManifest.xml'), '--java', $gen,
        '--min-sdk-version', $minSdk, '--target-sdk-version', $targetSdk,
        '--version-code', $VersionCode, '--version-name', $VersionName, '-o', $unaligned)
    if ($assets) { $link += @('-A', $assets) }
    Run "aapt2 link $module" { & (Join-Path $bt "aapt2$exe") $link $resZip }
    $dexDir = Build-Dex "$module-dex" @((Join-Path $dir 'src'), $gen)
    Add-ToZip $unaligned (Join-Path $dexDir 'classes.dex') 'classes.dex'
    $aligned = Join-Path $work 'aligned.apk'
    Run "zipalign $module" { & (Join-Path $bt "zipalign$exe") -f -p 4 $unaligned $aligned }
    Ensure-Key
    $env:SIGN_PASS_TMP = $script:signPass
    $final = Join-Path $out $apkName
    Run "apksigner $module" { & (Join-Path $bt "apksigner$bat") sign --ks $script:signKs --ks-pass env:SIGN_PASS_TMP --out $final $aligned }
    Remove-Item Env:\SIGN_PASS_TMP
    return $final
}

if (Test-Path $out) { Get-ChildItem $out -Exclude 'debug.jks' | Remove-Item -Recurse -Force }
New-Item -ItemType Directory -Force $out | Out-Null

# 1. The TV browser
$verse = Build-Apk 'tv' 'Verse.apk' 23 30 $null
$assets = Join-Path $out 'remote-assets'
New-Item -ItemType Directory -Force $assets | Out-Null
Copy-Item $verse (Join-Path $assets 'Verse.apk')

# 2. The phone remote
if (Test-Path (Join-Path $root 'remote\src')) {
    $remote = Build-Apk 'remote' 'VerseRemote.apk' 26 34 $assets
    Write-Host "Built: $remote"
}
Write-Host "Built: $verse"