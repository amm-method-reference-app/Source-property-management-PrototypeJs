@echo off
rem Starts the server on http://127.0.0.1:8041/ (see config\app.properties). Stop with Ctrl+C or scripts\stop.cmd
cd /d "%~dp0.."
java -cp "build\classes;lib\*" com.pmui.web.AppServer
