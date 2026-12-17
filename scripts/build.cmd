@echo off
rem Compiles main and test sources with the JDK on PATH. Output: build\classes, build\test-classes
setlocal
cd /d "%~dp0.."
if not exist build\classes mkdir build\classes
if not exist build\test-classes mkdir build\test-classes
dir /s /b src\main\java\*.java > build\main-sources.txt
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -cp "lib\*" -d build\classes @build\main-sources.txt || exit /b 1
dir /s /b src\test\java\*.java > build\test-sources.txt
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -cp "build\classes;lib\*;lib-test\*" -d build\test-classes @build\test-sources.txt || exit /b 1
echo BUILD OK
