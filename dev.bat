@echo off
rem ---------------------------------------------------------------------------
rem Convenience launcher for this Minecraft 1.12.2 / RetroFuturaGradle project.
rem
rem The gradlew script aborts when JAVA_HOME points at a missing JDK, and on this
rem machine the system JAVA_HOME points at a removed Java 8 JRE. This file picks
rem a working JDK for the Gradle launcher automatically (the mod itself is still
rem compiled with the Java 8 toolchain declared in build.gradle, and the dev
rem client runs on the Java 8 JRE taken from that toolchain).
rem
rem Usage:
rem   dev.bat              start the dev client          (same as runClient)
rem   dev.bat runClient    start the dev client
rem   dev.bat runServer    start the dev server
rem   dev.bat build        build the reobfuscated jar    (build/libs/*.jar)
rem   dev.bat clean        clean the build directory
rem   dev.bat <any gradle task> [extra arguments...]
rem ---------------------------------------------------------------------------
setlocal enabledelayedexpansion

set "TASK=%~1"
if "%TASK%"=="" set "TASK=runClient"

set "GRADLE_JAVA="

rem 1) keep the system JAVA_HOME when it actually exists
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "GRADLE_JAVA=%JAVA_HOME%"

rem 2) otherwise use a JDK provisioned by Gradle, preferring 21 then 17
if not defined GRADLE_JAVA call :pickJdk "*21*"
if not defined GRADLE_JAVA call :pickJdk "*17*"
if not defined GRADLE_JAVA call :pickJdk "*"

if not defined GRADLE_JAVA (
    echo [dev.bat] No usable JDK found for the Gradle launcher.
    echo [dev.bat] Install JDK 17+ or point JAVA_HOME at such a JDK.
    exit /b 1
)

echo [dev.bat] Gradle launcher JVM: %GRADLE_JAVA%
echo [dev.bat] Gradle task: %TASK%
set "JAVA_HOME=%GRADLE_JAVA%"

call "%~dp0gradlew.bat" %* --console=plain
exit /b %ERRORLEVEL%

rem --- helpers --------------------------------------------------------------

:pickJdk
rem %~1 is a wildcard used to filter entries of %USERPROFILE%\.gradle\jdks
for /d %%D in ("%USERPROFILE%\.gradle\jdks\%~1") do (
    call :useJdk "%%~fD"
    if not defined GRADLE_JAVA for /d %%S in ("%%~fD\*") do call :useJdk "%%~fS"
)
exit /b 0

:useJdk
if defined GRADLE_JAVA exit /b 0
if exist "%~f1\bin\java.exe" set "GRADLE_JAVA=%~f1"
exit /b 0

