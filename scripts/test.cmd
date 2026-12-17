@echo off
cd /d "%~dp0.."
java -cp "build\classes;build\test-classes;lib\*;lib-test\*" org.junit.runner.JUnitCore com.pmui.RatingEngineTest com.pmui.UtilTest com.pmui.IntegrationTest
