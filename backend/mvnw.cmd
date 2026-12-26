@echo off
setlocal enabledelayedexpansion

REM Tomato Live Maven Wrapper (Windows)
REM Downloads the Maven version specified in .mvn\wrapper\maven-wrapper.properties if not cached.

set "SCRIPT_DIR=%~dp0"
set "PROPS_FILE=%SCRIPT_DIR%.mvn\wrapper\maven-wrapper.properties"

if not exist "%PROPS_FILE%" (
    echo ERROR: Missing %PROPS_FILE% 1>&2
    exit /b 1
)

set "DIST_URL="
for /f "usebackq tokens=1,* delims==" %%A in ("%PROPS_FILE%") do (
    if /i "%%A"=="distributionUrl" set "DIST_URL=%%B"
)

if not defined DIST_URL (
    echo ERROR: distributionUrl not found in %PROPS_FILE% 1>&2
    exit /b 1
)

for %%F in ("%DIST_URL%") do set "ARCHIVE_NAME=%%~nxF"
set "MAVEN_DIR_NAME=%ARCHIVE_NAME:-bin.zip=%"

if defined MAVEN_USER_HOME (
    set "BASE_M2=%MAVEN_USER_HOME%"
) else (
    set "BASE_M2=%USERPROFILE%\.m2"
)

set "DIST_DIR=%BASE_M2%\wrapper\dists\%MAVEN_DIR_NAME%"
set "MVN_CMD=%DIST_DIR%\%MAVEN_DIR_NAME%\bin\mvn.cmd"

if not exist "%MVN_CMD%" (
    if not exist "%DIST_DIR%" mkdir "%DIST_DIR%"
    set "TMP_ZIP=%DIST_DIR%\%ARCHIVE_NAME%"
    echo Downloading %DIST_URL% ... 1>&2
    powershell -NoProfile -ExecutionPolicy Bypass -Command ^
        "$ProgressPreference='SilentlyContinue'; [Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12; Invoke-WebRequest -Uri '%DIST_URL%' -OutFile '!TMP_ZIP!'; Expand-Archive -Path '!TMP_ZIP!' -DestinationPath '%DIST_DIR%' -Force; Remove-Item '!TMP_ZIP!' -Force"
    if errorlevel 1 (
        echo ERROR: Failed to download or extract Maven from %DIST_URL% 1>&2
        exit /b 1
    )
)

call "%MVN_CMD%" %*
exit /b %errorlevel%
