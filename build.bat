@echo off
rem Builds out\relieflink.jar with the JDK (needs JDK 17+).
rem Uses %JAVA_HOME% if set, otherwise C:\Program Files\Java (JDK 19 on this machine).
setlocal
cd /d "%~dp0"
call "%~dp0scripts\find-jdk.bat" || exit /b 1

if exist out rmdir /s /q out
mkdir out\classes

call "%~dp0scripts\list-sources.bat" src\main\java out\sources.txt
"%JDK_BIN%\javac" --release 17 -encoding UTF-8 -Xlint:all,-serial -d out\classes @out\sources.txt
if errorlevel 1 (
  echo BUILD FAILED
  exit /b 1
)
"%JDK_BIN%\jar" --create --file out\relieflink.jar --main-class com.relieflink.Launcher -C out\classes .
if errorlevel 1 exit /b 1
echo.
echo BUILD OK: out\relieflink.jar
echo Next: run.bat server   (then run.bat resident / rescue / coordinator / center / board)
