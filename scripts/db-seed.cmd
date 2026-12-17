@echo off
rem Loads synthetic demo data (refuses unless the demo marker exists and the database is empty).
rem Optional: set PMUI_DEMO_PASSWORD first; otherwise a random password is written to data\demo-credentials.txt
cd /d "%~dp0.."
java -cp "build\classes;lib\*" com.pmui.tools.DbTool seed
