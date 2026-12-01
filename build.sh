#!/bin/sh
# Builds the port core (pure Java, no Android or desktop dependencies) and, when given a pak path,
# boots the real scripts against it.
#
#   ./build.sh                              compile only
#   ./build.sh "/path/to/main.pak"          compile and boot
#   BW_TRACE=1 ./build.sh ...               also list every script module as it loads
set -e

JAVAC=${JAVAC:-javac}
JAVA=${JAVA:-java}

rm -rf out
"$JAVAC" -d out $(find core/src/main/java -name '*.java')

if [ -n "$1" ]; then
    "$JAVA" -Xmx1g -cp out bw.harness.Boot "$1"
fi
