#!/bin/sh
# Run BookwormDroid. Builds first if out/ is missing.
# Usage: ./run.sh [path to main.pak or game directory]
set -e
cd "$(dirname "$0")"

JAVA=${JAVA:-java}
if ! command -v "$JAVA" >/dev/null 2>&1; then
    if [ -x /tmp/jdk/bin/java ]; then JAVA=/tmp/jdk/bin/java; fi
fi

if [ ! -d out ] || [ -z "$(ls out 2>/dev/null)" ]; then
    JAVAC=${JAVAC:-javac}
    if ! command -v "$JAVAC" >/dev/null 2>&1 && [ -x /tmp/jdk/bin/javac ]; then JAVAC=/tmp/jdk/bin/javac; fi
    JAVAC="$JAVAC" JAVA="$JAVA" ./build.sh
fi

if [ -f bookwormdroid.jar ]; then
    exec "$JAVA" -Xmx1g -jar bookwormdroid.jar "$@"
else
    exec "$JAVA" -Xmx1g -cp out bw.harness.Boot "$@"
fi
