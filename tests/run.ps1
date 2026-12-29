$ErrorActionPreference='Stop'
Set-Location "$PSScriptRoot\.."
& ./windows/build.ps1 -Smoke
function Get-Sample($url,$filename,$sha){
  $path=".work/$filename"
  if(!(Test-Path $path)){curl.exe -fsSL $url -o $path}
  if((Get-FileHash $path).Hash -ne $sha){throw "Bad sample $filename"}
}
Get-Sample 'https://huggingface.co/OFA-Sys/chinese-clip-vit-base-patch16/resolve/main/festival.jpg' festival.jpg A172A606318F74F9574526425B045B989A31654BC71EE53D1F6F240F5E2EC1E9
Get-Sample 'https://huggingface.co/datasets/mishig/sample_images/resolve/main/football-match.jpg' football-match.jpg D65B6F72943D5E2D4F7E5E4DEDFB93AEA0FBBDA140AE7C3EE772124B579E07C4
New-Item -ItemType Directory -Force .work/test-web | Out-Null
Copy-Item .work/web/*,.work/festival.jpg,.work/football-match.jpg,tests/smoke.mjs .work/test-web
(Get-Content web/index.html -Raw).Replace('app.mjs','smoke.mjs') | Set-Content .work/test-web/test.html
Set-Content .work/smoke.log 'Start'
$p=Start-Process .work/Smoke.exe -PassThru -WindowStyle Hidden
if(!$p.WaitForExit(120000)){$p.Kill();throw 'Test timeout'}
Get-Content .work/smoke.log
if((Get-Content .work/smoke.log -Tail 1) -ne 'PASS'){throw 'WebView test failed'}
