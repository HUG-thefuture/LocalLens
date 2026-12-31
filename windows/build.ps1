param([switch]$Smoke)
$ErrorActionPreference="Stop"
Set-Location "$PSScriptRoot\.."
function Get-BuildTool($file,$url,$hash,$dir){
  if(!(Test-Path $file)){
    curl.exe -fsSL --retry 3 $url -o $file
  }
  if((Get-FileHash $file).Hash -ne $hash){throw "Invalid digest: $file"}
  if(!(Test-Path $dir)){Expand-Archive $file $dir}
}
New-Item -Force -ItemType Directory .work/web,dist | Out-Null
Get-BuildTool .work/wv.zip 'https://api.nuget.org/v3-flatcontainer/microsoft.web.webview2/1.0.3405.78/microsoft.web.webview2.1.0.3405.78.nupkg' D035807B2AABA871E8C014759626F566E96934E6CE6F0587056EE81D5228C373 .work/webview
& node tools/compact.mjs
if($LASTEXITCODE){throw 'Packing failed'}
New-Item -ItemType Directory -Force .work/web/weights | Out-Null
Copy-Item .work/compact/vision.onnx,.work/compact/text.onnx,node_modules/onnxruntime-web/dist/ort-wasm-simd-threaded.wasm .work/web/weights
Copy-Item web/*,.work/compact/vocab.txt,NOTICE.txt,ThirdPartyNotices.txt,node_modules/onnxruntime-web/dist/ort.wasm.bundle.min.mjs,node_modules/onnxruntime-web/dist/ort-wasm-simd-threaded.mjs .work/web
& "$PSScriptRoot\icon.ps1"
Copy-Item .work/webview/lib/net462/Microsoft.Web.WebView2.Core.dll,.work/webview/lib/net462/Microsoft.Web.WebView2.WinForms.dll,.work/webview/runtimes/win-x64/native/WebView2Loader.dll .work
Copy-Item .work/webview/LICENSE.txt .work/WebView2-LICENSE.txt
Copy-Item .work/webview/NOTICE.txt .work/WebView2-NOTICE.txt
$options=@('/nologo','/codepage:65001','/target:winexe','/platform:x64','/optimize+','/win32icon:.work/icon.ico','/reference:.work/Microsoft.Web.WebView2.Core.dll','/reference:.work/Microsoft.Web.WebView2.WinForms.dll')
if($Smoke){$options+='/define:SMOKE';$options+='/out:.work/Smoke.exe'}
else{$options+='/out:.work/LocalLens.exe'}
& "$env:windir\Microsoft.NET\Framework64\v4.0.30319\csc.exe" @options windows\LocalLens.cs
if($LASTEXITCODE){throw 'csc failed'}
if($Smoke){return}
Get-BuildTool .work/wix.zip 'https://github.com/wixtoolset/wix3/releases/download/wix3141rtm/wix314-binaries.zip' 6AC824E1642D6F7277D0ED7EA09411A508F6116BA6FAE0AA5F2C7DAA2FF43D31 .work/wix
& "$PSScriptRoot\package.ps1"
