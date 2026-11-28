@echo off
rem Usage:
rem   run.bat                          launcher window (start server + any client)
rem   run.bat all         [host]       server + every app as tabs in ONE window
rem   run.bat server
rem   run.bat resident    [host] [residentId]
rem   run.bat rescue      [host] [teamId]
rem   run.bat coordinator [host]
rem   run.bat center      [host]
rem   run.bat board       [host] [boardName]
rem   run.bat concurrency [host ^| local]
rem Extra JVM options via RELIEFLINK_OPTS, e.g.  set RELIEFLINK_OPTS=-Drelieflink.udp.dropRate=0.5
setlocal
cd /d "%~dp0"
call "%~dp0scripts\find-jdk.bat" || exit /b 1
if not exist out\relieflink.jar call "%~dp0build.bat" || exit /b 1
"%JDK_BIN%\java" %RELIEFLINK_OPTS% -jar out\relieflink.jar %*
