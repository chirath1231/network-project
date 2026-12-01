@echo off
rem Builds, then runs the headless end-to-end test on ports 6000-6443.
setlocal
cd /d "%~dp0"
call "%~dp0build.bat" || exit /b 1
call "%~dp0scripts\find-jdk.bat" || exit /b 1
if exist out\test-classes rmdir /s /q out\test-classes
mkdir out\test-classes
call "%~dp0scripts\list-sources.bat" src\test\java out\test-sources.txt
"%JDK_BIN%\javac" --release 17 -encoding UTF-8 -cp out\classes -d out\test-classes @out\test-sources.txt || exit /b 1
"%JDK_BIN%\java" -cp "out\classes;out\test-classes" com.relieflink.EndToEndTest
