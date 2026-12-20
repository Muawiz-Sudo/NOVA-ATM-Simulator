@echo off
cd /d "%~dp0"
if not exist build\classes mkdir build\classes
javac -encoding UTF-8 --release 11 -d build\classes src\Main.java
if errorlevel 1 goto end
java -cp build\classes Main
:end
pause
