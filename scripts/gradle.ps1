<#
.SYNOPSIS
  Roda o Gradle com todos os caches no disco D. Uso: .\scripts\gradle.ps1 :core:test
#>
. (Join-Path $PSScriptRoot 'env.ps1')
Push-Location $root
try { & .\gradlew.bat --console=plain @args } finally { Pop-Location }
exit $LASTEXITCODE
