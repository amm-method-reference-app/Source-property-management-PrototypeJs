#!/bin/sh
# Runs all JUnit tests (needs scripts/build.sh first). Exit code 0 = all passed.
cd "$(dirname "$0")/.." || exit 1
SEP=";"; case "$(uname -s)" in Linux*|Darwin*) SEP=":";; esac
java -cp "build/classes${SEP}build/test-classes${SEP}lib/*${SEP}lib-test/*" org.junit.runner.JUnitCore com.pmui.RatingEngineTest com.pmui.UtilTest com.pmui.IntegrationTest
