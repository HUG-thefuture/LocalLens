# Explicit allowlists prevent signing material, test media and caches entering a release.
$ErrorActionPreference='Stop'
Set-Location "$PSScriptRoot\.."
$web=@('index.html','app.mjs','engine.mjs','library.mjs','worker.mjs','style.css','landscape.svg','icon.png','vision.onnx','text.onnx','vocab.txt','ort.wasm.bundle.min.mjs','ort-wasm-simd-threaded.mjs','ort-wasm-simd-threaded.wasm','NOTICE.txt','ThirdPartyNotices.txt')
$extension=$web+@('manifest.json','open.js')
$bin=@('LocalLens.exe','Microsoft.Web.WebView2.Core.dll','Microsoft.Web.WebView2.WinForms.dll','WebView2Loader.dll','WebView2-LICENSE.txt','WebView2-NOTICE.txt')
$paths=$extension | ForEach-Object { ".work/web/$_" }
$java = Join-Path (Split-Path -Parent (Get-Command jar.exe).Source) 'java.exe'
$zipInputs = foreach($name in $extension){$name; ".work/web/$name"}
& $java android/tools/Pack.java --extension dist/LocalLens-Extension.zip @zipInputs
if($LASTEXITCODE){throw 'Extension ZIP failed'}
$update = $paths | Where-Object {$_ -notmatch '(/ort[.-]|\.onnx$|/vocab\.txt$)'}
Compress-Archive -LiteralPath $update -DestinationPath dist/LocalLens-Extension-Update-from-0.1.0.zip -Force
function New-Component($name,$folder){
    $id=$name.Replace('-','_')
    $shortcuts=''
    if($name -eq 'LocalLens.exe'){
      $shortcuts='<Shortcut Id="Menu" Directory="ProgramMenuFolder" Name="见图 LocalLens" WorkingDirectory="INSTALL" Advertise="no" Target="[#LocalLens.exe]" /><Shortcut Id="Desktop" Directory="DesktopFolder" Name="见图 LocalLens" WorkingDirectory="INSTALL" Advertise="no" Target="[#LocalLens.exe]" />'
    }
    $guid=[guid]::new([byte[]]([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes("LocalLens.0.$id"))[0..15]))
    return @"
<Component Id="C$id" Guid="$guid" Win64="yes">
<File Id="$id" Source=".work\$folder$name" />
<RegistryValue Root="HKCU" Key="Software\LocalLens\Install" Name="$id" Type="integer" Value="1" KeyPath="yes"/>
$shortcuts
</Component>
"@
}
$desktopFiles=foreach($file in $bin){New-Component $file ''}
$webFiles=foreach($file in $web){New-Component $file 'web\'}
@"
<Wix xmlns="http://schemas.microsoft.com/wix/2006/wi">
<Product Id="*" Name="见图 LocalLens" Language="2052" Codepage="936" Version="0.2.0" Manufacturer="LocalLens" UpgradeCode="CD8727C1-0B24-46F6-8AF9-F7D38D7C9715">
<Package InstallerVersion="500" Compressed="yes" InstallScope="perUser" SummaryCodepage="936" />
<MajorUpgrade DowngradeErrorMessage="已安装较新版本。" />
<MediaTemplate EmbedCab="yes" CompressionLevel="high" />
<Icon Id="Lens.ico" SourceFile=".work\icon.ico"/>
<Property Id="ARPPRODUCTICON" Value="Lens.ico" />
<Directory Id="TARGETDIR" Name="SourceDir">
<Directory Id="ProgramMenuFolder" />
<Directory Id="DesktopFolder" />
<Directory Id="LocalAppDataFolder">
<Directory Id="BASE" Name="LocalLens">
<Directory Id="INSTALL" Name="App">
$desktopFiles
<Directory Id="SITE" Name="web">$webFiles</Directory>
</Directory></Directory></Directory></Directory>
<Feature Id="App" Title="LocalLens" Level="1">
<ComponentGroupRef Id="Files"/>
</Feature>
<ComponentGroup Id="Files">
$((($bin+$web) | ForEach-Object {'<ComponentRef Id="C'+$_.Replace('-','_')+'"/>'}) -join '')
</ComponentGroup>
</Product>
</Wix>
"@ | Set-Content .work/LocalLens.wxs -Encoding utf8
& .work/wix/candle.exe -nologo -arch x64 -out .work/LocalLens.wixobj .work/LocalLens.wxs
if($LASTEXITCODE){throw 'WiX compilation failed'}
& .work/wix/light.exe -nologo -spdb -sval -out dist/LocalLens-Windows-x64.msi .work/LocalLens.wixobj
if($LASTEXITCODE){throw 'WiX linking failed'}
