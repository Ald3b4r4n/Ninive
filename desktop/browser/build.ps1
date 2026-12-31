$ProgressPreference = 'SilentlyContinue'
$env:PSModulePath = "$PSHOME\Modules;" + $env:PSModulePath
$ErrorActionPreference = 'Stop'
$dir = "$PSScriptRoot/../build/browser"
New-Item -ItemType Directory -Force $dir | Out-Null
$zip = "$dir/sdk.zip"
$hash = 'EF128016DD1E51C59178C827ED5B8AA3322C57AFA8675D930F8109505542AD74'
if (!(Test-Path $zip) -or (Get-FileHash $zip).Hash -ne $hash) {
    Invoke-WebRequest -UseBasicParsing https://api.nuget.org/v3-flatcontainer/microsoft.web.webview2/1.0.2903.40/microsoft.web.webview2.1.0.2903.40.nupkg -OutFile $zip
}
if ((Get-FileHash $zip).Hash -ne $hash) { throw 'WebView2 SDK checksum' }
Expand-Archive $zip "$dir/sdk" -Force
$out = New-Item -ItemType Directory -Force "$dir/out"
Copy-Item "$dir/sdk/lib/net462/Microsoft.Web.WebView2.Core.dll","$dir/sdk/lib/net462/Microsoft.Web.WebView2.WinForms.dll","$dir/sdk/runtimes/win-x64/native/WebView2Loader.dll" $out
Copy-Item "$dir/sdk/LICENSE.txt" "$out\WebView2-LICENSE.txt"
& "$env:windir/Microsoft.NET/Framework64/v4.0.30319/csc.exe" /nologo /target:winexe "/resource:$PSScriptRoot\..\..\android\src\main\assets\nozomanu.js,nozomanu.js" "/resource:$PSScriptRoot\..\..\android\src\main\assets\online-reader.js,online-reader.js" "/resource:$PSScriptRoot\..\..\android\src\main\assets\ad-filter.js,ad-filter.js" /platform:x64 "/out:$out\Online.exe" "/r:$out\Microsoft.Web.WebView2.Core.dll" "/r:$out\Microsoft.Web.WebView2.WinForms.dll" "$PSScriptRoot\Online.cs"
exit $LASTEXITCODE
