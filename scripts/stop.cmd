@echo off
rem Stops the server started by start.cmd (matches the AppServer main class only).
powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Where-Object { $_.CommandLine -like '*com.pmui.web.AppServer*' } | ForEach-Object { Stop-Process -Id $_.ProcessId; 'stopped ' + $_.ProcessId }"
