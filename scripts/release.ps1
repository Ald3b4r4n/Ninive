<#
.SYNOPSIS
  Publica dist\ como release no GitHub (gh autenticado) e apaga as releases e tags anteriores,
  para ficar só a versão atual. Rode .\scripts\build.ps1 antes.
#>
param(
    [string]$Version,
    [string]$NotesFile
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$repo = 'Ald3b4r4n/Ninive'
if (-not $Version) {
    $Version = (Select-String -Path gradle.properties -Pattern '^ninive\.version=(.+)$').Matches[0].Groups[1].Value.Trim()
}
$files = Get-ChildItem dist -File | ForEach-Object { $_.FullName }
if (-not $files) { throw 'dist\ está vazio: rode .\scripts\build.ps1 primeiro.' }
$tag = "v$Version"

$old = gh release list --repo $repo --limit 100 --json tagName --jq '.[].tagName' | Where-Object { $_ -and $_ -ne $tag }

$notes = if ($NotesFile) { @('--notes-file', $NotesFile) } else { @('--notes', "Nínive $Version para Android e Windows.") }
gh release create $tag @files --repo $repo --title "Nínive $Version" @notes --latest
if ($LASTEXITCODE -ne 0) { throw 'Falha ao criar a release.' }

foreach ($t in $old) {
    Write-Host "Apagando release antiga $t"
    gh release delete $t --repo $repo --yes --cleanup-tag
}
