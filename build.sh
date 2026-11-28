#!/usr/bin/env sh
# Builds out/relieflink.jar (needs JDK 17+). Usage: ./build.sh [test]
set -e
cd "$(dirname "$0")"
if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/javac" ]; then JDK_BIN="$JAVA_HOME/bin"
elif [ -x "/c/Program Files/Java/bin/javac.exe" ]; then JDK_BIN="/c/Program Files/Java/bin"
else JDK_BIN="$(dirname "$(command -v javac)")"; fi

rm -rf out && mkdir -p out/classes
find src/main/java -name '*.java' > out/sources.txt
"$JDK_BIN/javac" --release 17 -encoding UTF-8 -Xlint:all,-serial -d out/classes @out/sources.txt
"$JDK_BIN/jar" --create --file out/relieflink.jar --main-class com.relieflink.Launcher -C out/classes .
echo "BUILD OK: out/relieflink.jar"

if [ "$1" = "test" ]; then
  mkdir -p out/test-classes
  find src/test/java -name '*.java' > out/test-sources.txt
  "$JDK_BIN/javac" --release 17 -encoding UTF-8 -cp out/classes -d out/test-classes @out/test-sources.txt
  SEP=":"; case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) SEP=";";; esac
  "$JDK_BIN/java" -cp "out/classes${SEP}out/test-classes" com.relieflink.EndToEndTest
fi
