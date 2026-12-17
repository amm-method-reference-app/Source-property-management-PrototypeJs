@echo off
rem Runs one batch job headless: scripts\run-job.cmd RENEWAL|EXPIRATION|FRAUD|PAYMENT|RESERVE|REINSURANCE
rem Stop the server first (embedded database allows one process).
cd /d "%~dp0.."
java -cp "build\classes;lib\*" com.pmui.tools.JobRunner %1
