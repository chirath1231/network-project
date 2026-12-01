@echo off
rem Usage: list-sources.bat <source dir> <output file>
rem Writes every .java file as a quoted, forward-slash path so javac @argfile works
rem even when the project folder contains spaces (e.g. "network project").
setlocal enabledelayedexpansion
(for /r "%~1" %%F in (*.java) do (
  set "p=%%F"
  echo "!p:\=/!"
)) > "%~2"
