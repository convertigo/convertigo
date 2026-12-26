@echo off
set "JAVA_HOME=%~dp0jdk"
set "CATALINA_HOME=%~dp0tomcat"

echo Administrative permissions required. Detecting permissions...

net session >nul 2>&1
if %errorLevel% == 0 (
  echo Success: Administrative permissions confirmed.
  call "%CATALINA_HOME%\bin\service.bat" uninstall ConvertigoServer --rename
) else (
  echo Failure: Current permissions inadequate.
)
pause >nul