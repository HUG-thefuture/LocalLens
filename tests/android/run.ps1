#Requires -Version 7.2
# Run from Windows with JDK 21. Reuses the Android build cache, without signing an APK.
$ErrorActionPreference = 'Stop'
if (-not $IsWindows) { throw 'These checks use the Windows Android SDK build tools.' }
$root = (Resolve-Path "$PSScriptRoot/../..").Path
$work = "$root/.work/android-test"
$sdk = "$root/.work/apk/deps"
$jdk = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin' } else { Split-Path -Parent (Get-Command jar.exe).Source }
& "$root/android/build.ps1" -PrepareOnly
New-Item -ItemType Directory -Force "$work/deps","$work/gen","$work/classes/com/android/tools","$work/temp" | Out-Null

# No Maven project or Gradle installation needed. Download only pinned test libraries
# from the two upstream repositories. Verify cached files as well as new downloads.
$records = Get-Content "$PSScriptRoot/deps.lock"
$jars = $records | ForEach-Object -ThrottleLimit 5 -Parallel {
    $ErrorActionPreference = 'Stop'
    $hash,$coordinate = $_ -split ' '
    $group,$artifact,$version,$type = $coordinate.Split(':')
    if (-not $type) { $type = 'jar' }
    $repo = if ($group.StartsWith('androidx.')) {
        'https://dl.google.com/dl/android/maven2'
    } else {
        'https://repo.maven.apache.org/maven2'
    }
    $file = "$artifact-$version.$type"
    $path = "$using:work/deps/$file"
    if (-not (Test-Path -LiteralPath $path)) {
        $url = "$repo/$($group.Replace('.','/'))/$artifact/$version/$file"
        curl.exe -fsS --retry 2 --max-time 300 $url -o "$path.part"
        if ($LASTEXITCODE -or (Get-FileHash "$path.part").Hash -ne $hash) { throw "Download failed for $file" }
        Rename-Item -LiteralPath "$path.part" -NewName $file
    }
    if ((Get-FileHash $path).Hash -ne $hash) { throw "SHA-256 mismatch for $file" }
    if ($type -eq 'aar') {
        $archive = [IO.Compression.ZipFile]::OpenRead($path)
        try {
            $path = "$using:work/deps/$artifact-$version.jar"
            [IO.Compression.ZipFileExtensions]::ExtractToFile($archive.GetEntry('classes.jar'), $path, $true)
        } finally { $archive.Dispose() }
    }
    $path
}
if ($jars.Count -ne $records.Count) { throw 'Test dependency preparation failed.' }

function Invoke-TestTool([string]$Exe, [string[]]$Arguments) {
    & $Exe @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Exe failed with exit code $LASTEXITCODE" }
}

Push-Location -LiteralPath $work
try {
    $sources = "$root/android/src"
    $manifest = "$root/android/AndroidManifest.xml"
    $resources = "$root/android/res"
    Invoke-TestTool "$sdk/aapt2.exe" @('compile','--dir',$resources,'-o','res.zip')
    Invoke-TestTool "$sdk/aapt2.exe" @('link','-I',"$sdk/android.jar",'--manifest',$manifest,
        '--java','gen','-o','unsigned.apk','res.zip')
    $java = (Get-ChildItem -Recurse -Path $sources,"$work/gen" -Filter '*.java').FullName
    Invoke-TestTool "$jdk/javac.exe" (@('--release','8','-Xlint:-options','-encoding','UTF-8','-cp',
        "$sdk/android.jar;$sdk/ort.jar",'-d','classes') + $java)
    $cp = "classes;$($jars -join ';');$sdk/ort.jar"
    Invoke-TestTool "$jdk/javac.exe" @('-proc:none','-encoding','UTF-8','-cp',"$sdk/android.jar;$cp",
        '-d','classes',"$PSScriptRoot/DeviceTest.java")
    @(
        "android_merged_manifest=$(([uri]$manifest).AbsoluteUri)"
        "android_resource_apk=$(([uri]"$work/unsigned.apk").AbsoluteUri)"
        "android_merged_resources=$(([uri]$resources).AbsoluteUri)"
        'android_custom_package=app.locallens.search'
    ) | Set-Content -Encoding ascii -LiteralPath 'classes/com/android/tools/test_config.properties'
    Invoke-TestTool "$jdk/java.exe" @("-Djava.io.tmpdir=$work/temp",'--add-opens=java.base/java.io=ALL-UNNAMED',
        '--add-exports=java.base/jdk.internal.access=ALL-UNNAMED','-Drobolectric.offline=true',
        "-Drobolectric.dependency.dir=$work/deps",'-cp',$cp,'org.junit.runner.JUnitCore',
        'app.locallens.search.DeviceTest')
} finally { Pop-Location }
