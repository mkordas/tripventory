@echo off
setlocal EnableExtensions
set "ROOT_DIR=%~dp0"
set "PROPERTIES_FILE=%ROOT_DIR%gradle\wrapper\gradle-wrapper.properties"

for /f "tokens=2 delims==" %%A in ('findstr /b "distributionSha256Sum=" "%PROPERTIES_FILE%"') do set "EXPECTED_SHA256=%%A"
for /f "tokens=2 delims==" %%A in ('findstr /b "distributionUrl=" "%PROPERTIES_FILE%"') do set "DISTRIBUTION_URL=%%A"
set "DISTRIBUTION_URL=%DISTRIBUTION_URL:\:=:%"

if not defined EXPECTED_SHA256 (
  echo distributionSha256Sum is missing from %PROPERTIES_FILE% 1>&2
  exit /b 2
)
if not defined DISTRIBUTION_URL (
  echo distributionUrl is missing from %PROPERTIES_FILE% 1>&2
  exit /b 2
)

for /f %%A in ('powershell -NoProfile -Command "$u='%DISTRIBUTION_URL%'; if ($u -match '^https://[^/]+/distributions/gradle-([0-9]+\.[0-9]+(\.[0-9]+)?)-bin\.zip$') { $Matches[1] } else { exit 2 }"') do set "GRADLE_VERSION=%%A"
if not defined GRADLE_VERSION (
  echo Unsupported distributionUrl in %PROPERTIES_FILE% 1>&2
  exit /b 2
)

if "%GRADLE_USER_HOME%"=="" set "GRADLE_USER_HOME=%USERPROFILE%\.gradle"
set "DIST_DIR=%GRADLE_USER_HOME%\tripventory-distributions"
set "INSTALL_DIR=%DIST_DIR%\gradle-%GRADLE_VERSION%"
set "GRADLE_BIN=%INSTALL_DIR%\bin\gradle.bat"
set "ARCHIVE=%DIST_DIR%\gradle-%GRADLE_VERSION%-bin.zip"

if not exist "%GRADLE_BIN%" (
  if not exist "%DIST_DIR%" mkdir "%DIST_DIR%"
  if not exist "%ARCHIVE%" (
    powershell -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; $name='gradle-%GRADLE_VERSION%-bin.zip'; $urls=@(); if($env:GRADLE_DISTRIBUTION_URL){$urls += $env:GRADLE_DISTRIBUTION_URL}; if($env:GRADLE_DISTRIBUTION_MIRROR){$m=$env:GRADLE_DISTRIBUTION_MIRROR.TrimEnd('/'); if($m.EndsWith('.zip')){$urls += $m}else{$urls += ($m+'/'+$name)}}; $urls += @('https://downloads.gradle.org/distributions/'+$name, '%DISTRIBUTION_URL%'); $ok=$false; foreach($u in $urls){ if($u -notmatch '^https://'){continue}; if(-not $u.EndsWith($name)){continue}; try {Write-Host ('Trying '+$u); Invoke-WebRequest -Uri $u -OutFile '%ARCHIVE%'; $ok=$true; break} catch {Write-Warning ('Gradle source unavailable: '+$u)} }; if(-not $ok){exit 1}"
    if errorlevel 1 exit /b 1
  )
  powershell -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; $actual=(Get-FileHash -Algorithm SHA256 -LiteralPath '%ARCHIVE%').Hash.ToLowerInvariant(); if ($actual -ne '%EXPECTED_SHA256%') { Remove-Item -Force -LiteralPath '%ARCHIVE%'; Write-Error 'Gradle distribution SHA-256 verification failed'; exit 1 }; Expand-Archive -Path '%ARCHIVE%' -DestinationPath '%DIST_DIR%' -Force"
  if errorlevel 1 exit /b 1
)

call "%GRADLE_BIN%" %*
set "EXIT_CODE=%ERRORLEVEL%"
endlocal & exit /b %EXIT_CODE%
