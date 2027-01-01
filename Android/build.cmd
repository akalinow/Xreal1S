@echo off
rem Builds the app. Use "build.cmd install" to also install it on a connected phone.
setlocal
if exist "D:\AndroidDev\jdk17" set "JAVA_HOME=D:\AndroidDev\jdk17"
if exist "D:\AndroidDev\gradle-home" set "GRADLE_USER_HOME=D:\AndroidDev\gradle-home"
cd /d "%~dp0"
if /i "%~1"=="install" (call "%~dp0gradlew.bat" installDebug) else (call "%~dp0gradlew.bat" assembleDebug)
exit /b %errorlevel%
