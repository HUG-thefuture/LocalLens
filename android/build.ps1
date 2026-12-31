#Requires -Version 7.2
<#
  pwsh -File android/build.ps1 [-PrepareOnly]
  Windows, JDK 21. Android SDK terms: https://developer.android.com/studio/terms
  Only the build machine needs network access, once per empty download cache.
#>
param([switch]$PrepareOnly)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
if (-not $IsWindows) { throw 'Use PowerShell 7 on Windows with JDK 21.' }
$root = Split-Path -Parent $PSScriptRoot
$cache = Join-Path $root '.work/apk'
$deps = Join-Path $cache 'deps'
$release = Join-Path $root 'dist'
$signing = Join-Path $root '.signing'
New-Item -ItemType Directory -Force -Path $deps | Out-Null

function Invoke-Tool([string]$Exe, [string[]]$Arguments) {
    & $Exe @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Exe exited with $LASTEXITCODE" }
}

# Verify each upstream archive before using any executable or Java classes.
# Extract only the required files, always from a verified archive.
function Get-AndroidFiles([string]$Url, [string]$Sha256, [hashtable]$Files) {
    $file = Join-Path $cache ([IO.Path]::GetFileName($Url))
    if (-not (Test-Path -LiteralPath $file)) {
        Write-Host "Downloading $Url"
        Invoke-WebRequest -Uri $Url -OutFile "$file.part" -MaximumRetryCount 2
        if ((Get-FileHash -LiteralPath "$file.part").Hash -ne $Sha256) {
            throw "Download checksum mismatch for $Url"
        }
        [IO.File]::Move("$file.part", $file)
    }
    if ((Get-FileHash -LiteralPath $file).Hash -ne $Sha256) {
        throw "Checksum mismatch, check the cached archive $file"
    }
    $zip = [IO.Compression.ZipFile]::OpenRead($file)
    try {
        foreach ($entry in $Files.Keys) {
            [IO.Compression.ZipFileExtensions]::ExtractToFile(
                $zip.GetEntry($entry), (Join-Path $deps $Files[$entry]), $true)
        }
    } finally { $zip.Dispose() }
}

Get-AndroidFiles 'https://dl.google.com/android/repository/build-tools_r35.0.1_windows.zip' '79748cb4ab64b61fa678af21639985c7e394d874a4e31f082f4026d5c57e01a3' @{
    'android-15/aapt2.exe' = 'aapt2.exe'
    'android-15/zipalign.exe' = 'zipalign.exe'
    'android-15/libwinpthread-1.dll' = 'libwinpthread-1.dll'
    'android-15/lib/d8.jar' = 'd8.jar'
    'android-15/lib/apksigner.jar' = 'apksigner.jar'
    'android-15/core-lambda-stubs.jar' = 'core-lambda-stubs.jar'
}
Get-AndroidFiles 'https://dl.google.com/android/repository/platform-35_r02.zip' '0988cacad01b38a18a47bac14a0695f246bc76c1b06c0eeb8eb0dc825ab0c8e0' @{
    'android-35/android.jar' = 'android.jar'
}
Get-AndroidFiles 'https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.22.0/onnxruntime-android-1.22.0.aar' '04a4617a9c797cf49225595e45b5546081cb34c86ac817581141577d3b7dbfe2' @{
    'classes.jar' = 'ort.jar'
    'jni/arm64-v8a/libonnxruntime.so' = 'libonnxruntime.so'
    'jni/arm64-v8a/libonnxruntime4j_jni.so' = 'libonnxruntime4j_jni.so'
}
Invoke-Tool "$deps/aapt2.exe" @('version')
if ($PrepareOnly) { return }

# A fresh intermediate directory keeps deleted Java classes out of repeat builds.
$work = Join-Path $cache ([guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path "$work/generated","$work/classes" | Out-Null
$jdk = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin' } else { Split-Path -Parent (Get-Command jar.exe).Source }
$java = "$jdk/java.exe"
$aapt = "$deps/aapt2.exe"
$platform = "$deps/android.jar"
$ort = "$deps/ort.jar"
$unsigned = "$work/unsigned.apk"
$aligned = "$work/aligned.apk"
$signed = "$work/signed.apk"
$assets = [ordered]@{
    'assets/vision.onnx' = "$root/models/vision.onnx"
    'assets/text.onnx' = "$root/models/text.onnx"
    'assets/vocab.txt' = "$root/models/vocab.txt"
    'assets/NOTICE.txt' = "$root/NOTICE.txt"
    'assets/ThirdPartyNotices.txt' = "$root/ThirdPartyNotices.txt"
    'lib/arm64-v8a/libonnxruntime.so' = "$deps/libonnxruntime.so"
    'lib/arm64-v8a/libonnxruntime4j_jni.so' = "$deps/libonnxruntime4j_jni.so"
}
foreach ($file in $assets.Values) {
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) { throw "Missing file $file" }
}

Invoke-Tool $aapt @('compile', '--dir', "$PSScriptRoot/res", '-o', "$work/res.zip")
Invoke-Tool $aapt @('link', '-o', $unsigned, '-I', $platform, '--manifest',
    "$PSScriptRoot/AndroidManifest.xml", '--java', "$work/generated", "$work/res.zip")
$sources = Get-ChildItem -Path "$PSScriptRoot/src","$work/generated" -Filter '*.java' -File -Recurse
if ('MainActivity.java' -notin $sources.Name) { throw 'Missing the Android application entry point' }
Invoke-Tool "$jdk/javac.exe" (@('-J-Dstderr.encoding=UTF-8','-encoding','UTF-8','-source','8','-target','8','-Xlint:-options',
    '-bootclasspath',"$platform;$deps/core-lambda-stubs.jar",'-classpath',$ort,'-d',"$work/classes") + $sources.FullName)
Invoke-Tool "$jdk/jar.exe" @('--create', '--file', "$work/classes.jar", '-C', "$work/classes", '.')
Invoke-Tool $java @('-cp', "$deps/d8.jar", 'com.android.tools.r8.D8', '--release',
    '--min-api', '29', '--lib', $platform, '--output', $work, "$work/classes.jar", $ort)

# Standard DEFLATE keeps the signed APK self-contained. The system extracts native libraries.
$assets['classes.dex'] = "$work/classes.dex"
$packed = "$work/packed.apk"
$packArgs = @("$PSScriptRoot/tools/Pack.java", $unsigned, $packed)
foreach ($name in $assets.Keys) { $packArgs += @($name, $assets[$name]) }
Invoke-Tool $java $packArgs
Invoke-Tool "$deps/zipalign.exe" @('-P', '16', '4', $packed, $aligned)

# Keep the signing key out of source control. Windows DPAPI protects the random
# PKCS#12 passphrase for this Windows account. Never pass passwords on the CLI.
$key = "$signing/locallens.p12"
$protected = "$signing/locallens.dpapi"
New-Item -ItemType Directory -Force -Path $signing | Out-Null
$scope = [Security.Cryptography.DataProtectionScope]::CurrentUser
if ((Test-Path -LiteralPath $key) -xor (Test-Path -LiteralPath $protected)) {
    throw 'Incomplete key pair. Restore the original signing files.'
}
if (-not (Test-Path -LiteralPath $protected)) {
    $secret = [Security.Cryptography.RandomNumberGenerator]::GetBytes(32)
    [IO.File]::WriteAllBytes($protected, [Security.Cryptography.ProtectedData]::Protect($secret, $null, $scope))
} else {
    $secret = [Security.Cryptography.ProtectedData]::Unprotect([IO.File]::ReadAllBytes($protected), $null, $scope)
}
try {
    $env:LOCALLENS_APK_TEMP_PASSWORD = [Convert]::ToBase64String($secret)
    if (-not (Test-Path -LiteralPath $key)) {
        Invoke-Tool "$jdk/keytool.exe" @('-J-Dstderr.encoding=UTF-8','-genkeypair','-keystore',$key,'-storetype','PKCS12',
            '-storepass:env','LOCALLENS_APK_TEMP_PASSWORD','-alias','locallens',
            '-keyalg','RSA','-keysize','3072','-validity','10950','-dname','CN=LocalLens')
    }
    Invoke-Tool $java @('-jar', "$deps/apksigner.jar", 'sign', '--ks', $key,
        '--ks-pass', 'env:LOCALLENS_APK_TEMP_PASSWORD', '--v4-signing-enabled', 'false',
        '--out', $signed, $aligned)
} finally {
    $env:LOCALLENS_APK_TEMP_PASSWORD = $null
    [Array]::Clear($secret, 0, $secret.Length)
}

Invoke-Tool $java @('-jar', "$deps/apksigner.jar", 'verify', '--verbose', '--print-certs', $signed)
Invoke-Tool "$deps/zipalign.exe" @('-c', '-P', '16', '4', $signed)
$info = Invoke-Tool $aapt @('dump', 'badging', $signed)
$info | Select-String '^(package:|sdkVersion:|targetSdkVersion:|launchable-activity:|native-code:)'
if ($info -match '^uses-permission') { throw 'The APK must not request any Android permissions.' }
$apk = [IO.Compression.ZipFile]::OpenRead($signed)
try {
    foreach ($name in $assets.Keys) {
        $parts = if ($name.EndsWith('.onnx')) { 4 } else { 1 }
        $digest = [Security.Cryptography.IncrementalHash]::CreateHash([Security.Cryptography.HashAlgorithmName]::SHA256)
        try {
            $chunk = [byte[]]::new(131072)
            for ($part = 0; $part -lt $parts; $part++) {
                $keyName = if ($parts -eq 1) { $name } else { "$name.$part" }
                $entry = $apk.GetEntry($keyName)
                if (!$entry -or $entry.Length -le $entry.CompressedLength) { throw "Missing or uncompressed $keyName" }
                $stream = $entry.Open()
                try {
                    while (($n = $stream.Read($chunk, 0, $chunk.Length)) -gt 0) { $digest.AppendData($chunk, 0, $n) }
                } finally { $stream.Dispose() }
            }
            if ([Convert]::ToHexString($digest.GetHashAndReset()) -ne (Get-FileHash -LiteralPath $assets[$name]).Hash) {
                throw "APK content mismatch for $name"
            }
        } finally { $digest.Dispose() }
    }
} finally { $apk.Dispose() }
Write-Host ("APK size: {0:N2} MiB" -f ((Get-Item $signed).Length / 1MB))
New-Item -ItemType Directory -Force -Path $release | Out-Null
$outputFile = Join-Path $release 'LocalLens-Android.apk'
[IO.File]::Copy($signed, $outputFile, $true)
Get-FileHash -LiteralPath $outputFile | Format-List
# Only dispose the just-created build directory after a successful verification.
$intermediate = Get-Item -LiteralPath $work
if ($intermediate.Parent.FullName -eq (Get-Item -LiteralPath $cache).FullName -and
    $intermediate.Name -match '^[0-9a-f]{32}$' -and -not $intermediate.LinkType) {
    # A scanner may still hold the just-signed package open for a few seconds.
    for ($attempt = 1; $attempt -le 8; $attempt++) {
        try {
            Remove-Item -LiteralPath $intermediate.FullName -Recurse -Force
            break
        } catch [System.IO.IOException] {
            if ($attempt -eq 8) { Write-Warning "Build verified. Locked intermediate in $work"; break }
            Start-Sleep -Milliseconds 800
        }
    }
}
