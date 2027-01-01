@echo off
rem Builds dist\VirtualScreen.exe. Use "build.cmd test" to run the automatic tests instead.
setlocal
if exist "D:\WindowsDev\dotnet\dotnet.exe" (
  set "DOTNET_ROOT=D:\WindowsDev\dotnet"
  set "PATH=D:\WindowsDev\dotnet;%PATH%"
  set "NUGET_PACKAGES=D:\WindowsDev\nuget"
)
set DOTNET_CLI_TELEMETRY_OPTOUT=1
cd /d "%~dp0"
if /i "%~1"=="test" (
  dotnet test VirtualScreen.Tests
) else (
  dotnet publish VirtualScreen -c Release -o dist -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -p:EnableCompressionInSingleFile=true -p:DebugType=none
)
exit /b %errorlevel%
