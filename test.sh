#!/usr/bin/env bash
# Runs the plain-Java checks against an installed Open Integration Engine.
#
#   ./test.sh /opt/oie
set -euo pipefail

OIE_HOME="${1:?Usage: ./test.sh <path to your OIE install, the folder with server-lib and client-lib>}"
HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="$HERE/build/test-classes"
CP="$(find "$OIE_HOME/server-lib" "$OIE_HOME/client-lib" -name '*.jar' | tr '\n' ':')"

rm -rf "$OUT"
mkdir -p "$OUT"
javac --release 17 -proc:none -d "$OUT" -cp "$CP" $(find "$HERE/src/shared" "$HERE/src/server" "$HERE/src/client" "$HERE/test" -name '*.java')
java -cp "$OUT:$CP" io.github.matthydehoog.configmapgroups.GroupLayoutTest
java -cp "$OUT:$CP" io.github.matthydehoog.configmapgroups.UsageFinderTest
java -cp "$OUT:$CP" io.github.matthydehoog.configmapgroups.ConfigMapHistoryTest
