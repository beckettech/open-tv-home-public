#!/usr/bin/env bash
# Plain-JVM self-check of the launcher's pure logic. Needs a prior ./build.sh (build/classes) and the same env.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${JAVA_HOME:?set JAVA_HOME}" "${ANDROID_HOME:?set ANDROID_HOME}"
JAR="$ANDROID_HOME/platforms/android-25/android.jar"
mkdir -p build/test
"$JAVA_HOME/bin/javac" -nowarn -d build/test -cp "build/classes:$JAR" test/SelfCheck.java
"$JAVA_HOME/bin/java" -cp "build/test:build/classes:$JAR" SelfCheck
