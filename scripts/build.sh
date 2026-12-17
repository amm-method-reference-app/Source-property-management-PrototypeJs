#!/bin/sh
# Same as build.cmd for Git Bash / Unix shells.
cd "$(dirname "$0")/.." || exit 1
SEP=";"; case "$(uname -s)" in Linux*|Darwin*) SEP=":";; esac
mkdir -p build/classes build/test-classes
find src/main/java -name '*.java' > build/main-sources.txt
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -cp "lib/*" -d build/classes @build/main-sources.txt || exit 1
find src/test/java -name '*.java' > build/test-sources.txt
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -cp "build/classes${SEP}lib/*${SEP}lib-test/*" -d build/test-classes @build/test-sources.txt || exit 1
echo BUILD OK
