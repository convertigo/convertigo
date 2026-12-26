@echo off
set "JAVA_HOME=%~dp0jdk"
set "CATALINA_HOME=%~dp0tomcat"
call "%CATALINA_HOME%\bin\shutdown.bat"