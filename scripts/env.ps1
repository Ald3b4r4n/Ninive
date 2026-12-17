# Mantém tudo o que a build grava dentro da pasta do projeto (disco D): cache do Gradle,
# temporários do Java e do jpackage e arquivos do SDK do Android.
$root = Split-Path -Parent $PSScriptRoot
$work = Join-Path $root '.work'
$env:GRADLE_USER_HOME = Join-Path $work 'gradle'
$env:ANDROID_USER_HOME = Join-Path $work 'android'
$env:KOTLIN_DAEMON_RUN_FILES_PATH = Join-Path $work 'kotlin'
$env:TEMP = $env:TMP = Join-Path $work 'tmp'
$env:GRADLE_OPTS = "-Djava.io.tmpdir=`"$env:TEMP`""
if (Test-Path 'D:\Android_SDK\jdk17\jdk-17.0.19+10') { $env:JAVA_HOME = 'D:\Android_SDK\jdk17\jdk-17.0.19+10' }
foreach ($d in $env:GRADLE_USER_HOME, $env:ANDROID_USER_HOME, $env:KOTLIN_DAEMON_RUN_FILES_PATH, $env:TEMP) { New-Item -ItemType Directory -Force $d | Out-Null }
