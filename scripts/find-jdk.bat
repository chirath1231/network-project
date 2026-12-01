@echo off
rem Sets JDK_BIN to a JDK 17+ bin folder. Note: plain "java" on PATH may be an old Java 8 JRE.
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\javac.exe" (
  set "JDK_BIN=%JAVA_HOME%\bin"
  exit /b 0
)
if exist "C:\Program Files\Java\bin\javac.exe" (
  set "JDK_BIN=C:\Program Files\Java\bin"
  exit /b 0
)
for /d %%D in ("C:\Program Files\Java\jdk-*" "C:\Program Files\Eclipse Adoptium\jdk-*" "C:\Program Files\Microsoft\jdk-*") do (
  if exist "%%~D\bin\javac.exe" set "JDK_BIN=%%~D\bin"
)
if defined JDK_BIN exit /b 0
echo ERROR: No JDK 17+ found. Install one and set JAVA_HOME.
exit /b 1
