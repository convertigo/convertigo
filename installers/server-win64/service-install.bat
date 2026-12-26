@echo off
set "JAVA_HOME=%~dp0jdk"
set "CATALINA_HOME=%~dp0tomcat"
set "JvmArgs=-Dconvertigo.cems.user_workspace_path=%~dp0workspace"

echo Administrative permissions required. Detecting permissions...

net session >nul 2>&1
if %errorLevel% == 0 (
  echo Success: Administrative permissions confirmed.
  call "%CATALINA_HOME%\bin\service.bat" install
  if errorlevel 1 (
    echo Failure: The service is not installed.
  ) else (
    sc config ConvertigoServer obj= LocalSystem
  )
) else (
  echo Failure: Current permissions inadequate.
)
pause >nul