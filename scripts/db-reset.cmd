@echo off
rem Drops and rebuilds the demo database. Requires the typed phrase as the only argument:
rem   scripts\db-reset.cmd "DELETE DEMO DATA"
cd /d "%~dp0.."
java -cp "build\classes;lib\*" com.pmui.tools.DbTool reset %1
