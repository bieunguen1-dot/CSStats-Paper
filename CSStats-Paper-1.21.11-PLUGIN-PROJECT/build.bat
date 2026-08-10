@echo off
setlocal
title CSStats Paper 1.21.11 - Build

where java >nul 2>nul
if errorlevel 1 (
  echo [ERROR] Khong tim thay Java.
  echo Can Java 21.
  pause
  exit /b 1
)

java -version
echo.
echo [INFO] Build voi toi da 1GB Gradle heap, 1 worker.
echo.

if not exist "%~dp0gradle\wrapper\gradle-wrapper.jar" (
  echo [INFO] Gradle wrapper chua co.
  echo Cach de build:
  echo   1. Cai Gradle 9.x hoac dung IntelliJ/Gradle.
  echo   2. Chay: gradle wrapper --gradle-version 9.2.0
  echo   3. Sau do chay lai build.bat
  pause
  exit /b 1
)

call "%~dp0gradlew.bat" clean build --no-daemon --max-workers=1 --no-parallel
if errorlevel 1 (
  echo.
  echo BUILD FAILED
  pause
  exit /b 1
)

echo.
echo BUILD SUCCESSFUL!
echo File: %~dp0build\libs\CSStats-Paper-1.21.11-1.0.0.jar
pause
endlocal
