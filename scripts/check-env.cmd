@echo off
cd /d "%~dp0.."
echo Java:& java -version 2>&1
if exist lib\hsqldb-2.2.8.jar (echo hsqldb jar OK) else (echo hsqldb jar MISSING)
if exist webapp\js\prototype-1.7.1.js (echo prototype.js OK) else (echo prototype.js MISSING)
if exist config\app.properties (echo config OK) else (echo config MISSING - copy config\app.properties.template)
