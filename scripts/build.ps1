<#
.SYNOPSIS
  Compila o Nínive (APK do Android + instalador, MSI e versão portátil do Windows), copia os pacotes
  para dist\ e apaga os resíduos de build. Tudo acontece no disco D; ao final só a build atual fica em dist\.

.EXAMPLE
  .\scripts\build.ps1                  # versão do gradle.properties
  .\scripts\build.ps1 -Version 1.1.0
  .\scripts\build.ps1 -KeepCache       # mantém o cache do Gradle (.work) para a próxima build ser rápida
  .\scripts\build.ps1 -SkipTests       # pula :core:test (quando os testes já rodaram à parte)
#>
param(
    [string]$Version,
    [switch]$KeepCache,
    [switch]$SkipTests
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

if (-not $Version) {
    $Version = (Select-String -Path gradle.properties -Pattern '^ninive\.version=(.+)$').Matches[0].Groups[1].Value.Trim()
}
if (-not (Test-Path keystore.properties) -and -not $env:NINIVE_KEYSTORE_PATH) {
    throw 'keystore.properties não encontrado: o APK precisa ser assinado sempre com a mesma chave.'
}
foreach ($dll in 'mupdf_java64.dll', 'ninive_djvu.dll', 'ninive_gs.dll') {
    if (-not (Test-Path "native\windows\$dll")) { throw "native\windows\$dll não existe: rode native/build-all.sh (MSYS2) antes." }
}
Write-Host "==> Nínive $Version" -ForegroundColor Cyan

if (Test-Path dist) { Remove-Item dist -Recurse -Force }
New-Item -ItemType Directory dist | Out-Null

$gradleArgs = @("-Pninive.version=$Version", '--no-configuration-cache')
if (-not $SkipTests) { $gradleArgs += ':core:test' }
$gradleArgs += ':android:assembleRelease', ':desktop:packageExe', ':desktop:packageMsi', ':desktop:createDistributable'
& (Join-Path $PSScriptRoot 'gradle.ps1') @gradleArgs
if ($LASTEXITCODE -ne 0) { throw 'Falha na build do Gradle.' }

$apk = Get-ChildItem android\build\outputs\apk\release -Filter *.apk | Select-Object -First 1
Copy-Item $apk.FullName "dist\Ninive-$Version-android.apk"
$bin = 'desktop\build\compose\binaries\main'
Copy-Item (Get-ChildItem "$bin\exe" -Filter *.exe | Select-Object -First 1).FullName "dist\Ninive-$Version-windows-setup.exe"
Copy-Item (Get-ChildItem "$bin\msi" -Filter *.msi | Select-Object -First 1).FullName "dist\Ninive-$Version-windows.msi"
# Portátil: portatil.txt guarda os dados na própria pasta e desliga a atualização automática.
New-Item -ItemType File "$bin\app\Ninive\portatil.txt" -Force | Out-Null
Compress-Archive -Path "$bin\app\Ninive" -DestinationPath "dist\Ninive-$Version-windows-portable.zip" -CompressionLevel Optimal

Get-ChildItem dist | ForEach-Object {
    $hash = (Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLower()
    "$hash  $($_.Name)"
} | Set-Content dist\SHA256SUMS.txt -Encoding ascii

# Limpeza: para o Gradle e apaga os resíduos (a chave do APK e dist\ ficam).
& (Join-Path $PSScriptRoot 'gradle.ps1') --stop | Out-Null
$residue = @('.gradle', '.kotlin', 'build', 'fitz\build', 'core\build', 'desktop\build', 'android\build', 'android\.cxx')
if (-not $KeepCache) { $residue += '.work' }
foreach ($r in $residue) { if (Test-Path $r) { Remove-Item $r -Recurse -Force -ErrorAction SilentlyContinue } }
Get-ChildItem -Recurse -Include 'hs_err_pid*.log', 'replay_pid*.log' -File | Remove-Item -Force

Write-Host "`n==> Pacotes em dist\:" -ForegroundColor Green
Get-ChildItem dist | Format-Table Name, @{ n = 'MB'; e = { [math]::Round($_.Length / 1MB, 1) } } -AutoSize
