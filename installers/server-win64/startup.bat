@echo off
set "JAVA_HOME=%~dp0jdk"
set "CATALINA_HOME=%~dp0tomcat"
set JAVA_OPTS="-Dconvertigo.cems.user_workspace_path=%~dp0workspace"
call "%CATALINA_HOME%\bin\startup.bat"