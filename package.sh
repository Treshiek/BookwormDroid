#!/bin/sh
# Build a runnable bookwormdroid.jar from the compiled classes.
set -e
cd "$(dirname "$0")"
JAVAC=${JAVAC:-javac}
JAVA=${JAVA:-java}
JAR=${JAR:-jar}
if ! command -v "$JAR" >/dev/null 2>&1; then
    if [ -x /tmp/jdk/bin/jar ]; then JAR=/tmp/jdk/bin/jar; fi
fi
./build.sh
cd out
"$JAR" cfe ../bookwormdroid.jar bw.harness.Boot .
cd ..
echo "built bookwormdroid.jar"
