#Requires -Version 7.2
# Build the optional 0.1.0 -> 0.2.0 per-user patch. Run after windows/build.ps1.
param([Parameter(Mandatory)][string]$PreviousMsi)
$ErrorActionPreference='Stop'
$old=(Resolve-Path -LiteralPath $PreviousMsi).Path
if((Get-FileHash $old).Hash -ne 'DA16C17804CE390D70E7B73FAB1010EB464707792EC363B00099A2991EA0B829'){
    throw 'The input must be the original v0.1.0 Windows release.'
}
Set-Location "$PSScriptRoot\.."
if(!(Select-String -LiteralPath .work/LocalLens.wxs -SimpleMatch 'Version="0.2.0"' -Quiet)){throw 'Use the v0.2.0 checkout to reproduce this historical patch.'}
function Invoke-WixTool([string]$exe,[string[]]$params){
    & ".work/wix/$exe.exe" @params
    if($LASTEXITCODE){throw "$exe failed"}
}
function Expand-Image([string]$msi,[string]$dir,[string]$patch=''){
    $options=@('/a',('"{0}"' -f $msi),'/qn',('TARGETDIR="{0}"' -f $dir),'/L*v',('"{0}.log"' -f $dir))
    if($patch){$options+=@('/p',('"{0}"' -f $patch))}
    $proc=Start-Process msiexec.exe -WindowStyle Hidden -ArgumentList $options -PassThru -Wait
    if($proc.ExitCode){throw "Installer image operation failed. See $dir.log"}
}
$workspace=Join-Path "$pwd\.work" ("patch-"+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory "$workspace\baseline","$workspace\target","$workspace\check" | Out-Null
$msi='LocalLens-Windows-x64.msi'
Copy-Item -LiteralPath $old -Destination "$workspace\$msi"
Expand-Image "$workspace\$msi" "$workspace\baseline"
# Minor upgrade must retain the deployed ProductCode. Full MSI remains a major upgrade.
(Get-Content .work/LocalLens.wxs -Raw).Replace('<Product Id="*"','<Product Id="C9D07A31-BA79-4EDE-B282-9FD277539594"').Replace('Compressed="yes"','Compressed="no"').Replace('<MediaTemplate EmbedCab="yes" CompressionLevel="high" />','<Media Id="1" />') | Set-Content "$workspace\minor.wxs"
Invoke-WixTool candle @('-nologo','-arch','x64','-out',"$workspace\minor.wixobj","$workspace\minor.wxs")
Invoke-WixTool light @('-nologo','-spdb','-sval','-out',"$workspace\target\$msi","$workspace\minor.wixobj")
Invoke-WixTool torch @('-nologo','-p','-a','-xo',"$workspace\baseline\$msi","$workspace\target\$msi",'-out',"$workspace\update.wixmst")
Invoke-WixTool candle @('-nologo','-arch','x64','-out',"$workspace\update.wixobj",'windows/update.wxs')
Invoke-WixTool light @('-nologo','-spdb','-sval','-out',"$workspace\update.wixmsp","$workspace\update.wixobj")
Invoke-WixTool pyro @('-nologo',"$workspace\update.wixmsp",'-out',"$workspace\update.msp",'-t','Base010',"$workspace\update.wixmst")
# WiX warns about registry key paths. Apply to a disposable image and compare every file.
Expand-Image "$workspace\$msi" "$workspace\check"
$job=Start-Process msiexec.exe -WindowStyle Hidden -ArgumentList @('/a',('"{0}\check\{1}"' -f $workspace,$msi),'/p',('"{0}\update.msp"' -f $workspace),'/qn','/L*v',('"{0}\patch.log"' -f $workspace)) -Wait -PassThru
if($job.ExitCode -or !(Select-String -LiteralPath "$workspace\patch.log" -SimpleMatch 'ProductVersion = 0.2.0' -Quiet)){throw 'Patch failed'}
$files=Get-ChildItem -LiteralPath "$workspace\target\LocalLens" -Recurse -File
if($files.Count -ne 22){throw 'Unexpected application layout'}
foreach($file in $files){
    $path=$file.FullName.Replace("$workspace\target\","$workspace\check\")
    if((Get-FileHash -LiteralPath $path).Hash -ne (Get-FileHash -LiteralPath $file.FullName).Hash){throw "Patch mismatch $path"}
}
Copy-Item -LiteralPath "$workspace\update.msp" -Destination 'dist/LocalLens-Windows-Update-from-0.1.0.msp' -Force
