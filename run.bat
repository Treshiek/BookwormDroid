@echo off
cd /d "%~dp0"
if not exist out\ bw\harness\Boot.class (
    call build.sh
)
set CP=out
if exist lib set CP=%CP%;lib\*
if exist bookwormdroid.jar (
    java -Xmx1g -cp "bookwormdroid.jar;%CP%" bw.harness.Boot %*
) else (
    java -Xmx1g -cp "%CP%" bw.harness.Boot %*
)
pause
