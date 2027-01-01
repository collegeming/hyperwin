@echo off
setlocal
rem FirstLogonCommands runs as the interactive administrator. Never run all of firstboot again.
"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -NonInteractive -ExecutionPolicy RemoteSigned -File "%~dp0debloat.ps1" -Mode Apply
set "result=%errorlevel%"
echo HyperWin tuning exit=%result% (see C:\HyperWin\Tuning\status.log)
exit /b %result%
