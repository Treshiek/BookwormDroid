@echo off
cd /d "%~dp0"
if not exist out\ bw\harness\Boot.class (
    call build.sh
)
if exist bookwormdroid.jar (
    java -Xmx1g -jar bookwormdroid.jar %*
) else (
    java -Xmx1g -cp out bw.harness.Boot %*
)
pause
