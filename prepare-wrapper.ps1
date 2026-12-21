$ErrorActionPreference = 'Stop'

# The Gradle Wrapper JAR is fetched from the official Gradle GitHub repository.
# Gradle itself will be downloaded from services.gradle.org on the first build.
$projectRoot = $PSScriptRoot
$wrapperDir = Join-Path $projectRoot 'gradle\wrapper'
$wrapperJar = Join-Path $wrapperDir 'gradle-wrapper.jar'
$wrapperUrl = 'https://raw.githubusercontent.com/gradle/gradle/v8.13.0/gradle/wrapper/gradle-wrapper.jar'

New-Item -ItemType Directory -Force -Path $wrapperDir | Out-Null
Write-Host 'Downloading the official Gradle 8.13 wrapper...' -ForegroundColor Cyan
Invoke-WebRequest -Uri $wrapperUrl -OutFile $wrapperJar

$bytes = [System.IO.File]::ReadAllBytes($wrapperJar)
if ($bytes.Length -lt 10000 -or $bytes[0] -ne 0x50 -or $bytes[1] -ne 0x4B) {
    Remove-Item $wrapperJar -Force -ErrorAction SilentlyContinue
    throw 'The downloaded wrapper file does not look like a valid JAR/ZIP archive.'
}

$batch = @'
@echo off
setlocal
set "APP_HOME=%~dp0"
if defined JAVA_HOME (
  "%JAVA_HOME%\bin\java.exe" -classpath "%APP_HOME%gradle\wrapper\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain %*
) else (
  java -classpath "%APP_HOME%gradle\wrapper\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain %*
)
endlocal
'@
Set-Content -Path (Join-Path $projectRoot 'gradlew.bat') -Value $batch -Encoding ASCII

Write-Host 'Done. gradlew.bat has been created.' -ForegroundColor Green
Write-Host 'Next: open this folder in Android Studio and run Gradle sync.' -ForegroundColor Green
