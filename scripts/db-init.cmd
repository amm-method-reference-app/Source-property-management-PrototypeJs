@echo off
rem Creates the schema and reference data in the demo database (refuses if it already exists).
cd /d "%~dp0.."
java -cp "build\classes;lib\*" com.pmui.tools.DbTool init
