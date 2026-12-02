@echo off
setlocal EnableExtensions
cd /d "%~dp0"

set "DETECTED_JAVA_HOME="
set "JAVA_HOME_FILE=%TEMP%\astralwand_java_home_%RANDOM%.txt"
powershell -NoProfile -ExecutionPolicy Bypass -Command "$candidates = @(); if ($env:JAVA_HOME) { $candidates += $env:JAVA_HOME }; $javac = Get-Command javac -ErrorAction SilentlyContinue; if ($javac) { $candidates += (Split-Path (Split-Path $javac.Source -Parent) -Parent) }; foreach ($root in @('C:\Program Files\Java','C:\Program Files\Eclipse Adoptium','C:\Program Files\Microsoft','C:\Program Files\Zulu', (Join-Path $env:USERPROFILE 'Downloads\Java25'))) { if (Test-Path $root) { $candidates += $root; $candidates += (Get-ChildItem -LiteralPath $root -Directory -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName }) } }; foreach ($candidate in ($candidates | Select-Object -Unique)) { if (-not [string]::IsNullOrWhiteSpace($candidate)) { $compiler = Join-Path $candidate 'bin\javac.exe'; if (Test-Path $compiler) { $ver = (& $compiler -version 2>&1 | Out-String); if ($ver -match '25(\.|\s|$)') { [Console]::Write($candidate); exit 0 } } } }; exit 1" > "%JAVA_HOME_FILE%"
if errorlevel 1 goto java_missing
set /p "DETECTED_JAVA_HOME=" < "%JAVA_HOME_FILE%"
del "%JAVA_HOME_FILE%" >nul 2>nul
if not defined DETECTED_JAVA_HOME goto java_missing
set "JAVA_HOME=%DETECTED_JAVA_HOME%"
set "PATH=%JAVA_HOME%\bin;%PATH%"
echo Using Java:
"%JAVA_HOME%\bin\java.exe" -version

set "GRADLE_VERSION=9.8.2"
if not defined LOCALAPPDATA set "LOCALAPPDATA=%TEMP%"
set "TOOLS_DIR=%LOCALAPPDATA%\AstralWandBuildTools"
set "GRADLE_HOME=%TOOLS_DIR%\gradle-%GRADLE_VERSION%"
set "GRADLE_EXE=%GRADLE_HOME%\bin\gradle.bat"
if not exist "%GRADLE_EXE%" (
  echo Downloading Gradle %GRADLE_VERSION%...
  if not exist "%TOOLS_DIR%" mkdir "%TOOLS_DIR%"
  powershell -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; $v='%GRADLE_VERSION%'; $t='%TOOLS_DIR%'; $z=Join-Path $env:TEMP ('gradle-'+$v+'-bin.zip'); Invoke-WebRequest -UseBasicParsing ('https://services.gradle.org/distributions/gradle-'+$v+'-bin.zip') -OutFile $z; Expand-Archive -LiteralPath $z -DestinationPath $t -Force; Remove-Item -LiteralPath $z -Force"
  if errorlevel 1 goto gradle_failed
)
if not exist output mkdir output

echo.
echo ============================================================
echo Building Astral Wand for Fabric 26.3...
echo ============================================================
call "%GRADLE_EXE%" -p "%~dp0fabric" --no-daemon --console=plain clean build
if errorlevel 1 goto build_failed

set "JAR=fabric\build\libs\astralwand-fabric-1.7.2.jar"
if not exist "%JAR%" goto build_failed
copy /y "%JAR%" "output\astralwand-fabric-1.7.2.jar" >nul
if errorlevel 1 goto build_failed
echo.
echo BUILD COMPLETE: output\astralwand-fabric-1.7.2.jar
pause
exit /b 0

:java_missing
echo ERROR: Java 25 JDK was not found. Set JAVA_HOME to your JDK 25 folder.
pause
exit /b 1
:gradle_failed
echo ERROR: Gradle could not be downloaded or extracted.
pause
exit /b 1
:build_failed
echo BUILD FAILED. Please send the complete Gradle output.
pause
exit /b 1
