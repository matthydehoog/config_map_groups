#!/usr/bin/env bash
# Builds configmapgroups-<version>.zip against an installed Open Integration Engine (4.6.x or 4.7.x).
#
#   ./build.sh /opt/oie
#
# Needs a JDK 17 or newer (javac and jar on the PATH).
set -euo pipefail

OIE_HOME="${1:?Usage: ./build.sh <path to your OIE install, the folder with server-lib and client-lib>}"
VERSION="0.2.10"
HERE="$(cd "$(dirname "$0")" && pwd)"
BUILD="$HERE/build"

if [ ! -f "$OIE_HOME/server-lib/mirth-server.jar" ] || [ ! -f "$OIE_HOME/client-lib/mirth-client.jar" ]; then
    echo "Can't find server-lib/mirth-server.jar and client-lib/mirth-client.jar under $OIE_HOME" >&2
    exit 1
fi

CP="$(find "$OIE_HOME/server-lib" "$OIE_HOME/client-lib" -name '*.jar' | tr '\n' ':')"

rm -rf "$BUILD"
mkdir -p "$BUILD/classes/server" "$BUILD/classes/client" "$BUILD/dist/configmapgroups"

javac --release 17 -proc:none -d "$BUILD/classes/server" -cp "$CP" $(find "$HERE/src/server" -name '*.java')
javac --release 17 -proc:none -d "$BUILD/classes/client" -cp "$CP" $(find "$HERE/src/client" -name '*.java')

jar --create --file "$BUILD/dist/configmapgroups/configmapgroups-server.jar" -C "$BUILD/classes/server" .
jar --create --file "$BUILD/dist/configmapgroups/configmapgroups-client.jar" -C "$BUILD/classes/client" .
cp "$HERE/plugin.xml" "$BUILD/dist/configmapgroups/"

# Web admin half (served by the Web Support plugin). webadmin/web/plugin.js is
# committed; rebuild it with `node tools/build-web.mjs` after editing web-src/.
mkdir -p "$BUILD/dist/configmapgroups/webadmin/web"
cp "$HERE/webadmin/plugin.json" "$BUILD/dist/configmapgroups/webadmin/"
cp "$HERE/webadmin/web/plugin.js" "$BUILD/dist/configmapgroups/webadmin/web/"

# Optional: sign the client jar if your Administrator launcher requires signed jars.
#   jarsigner -keystore my.jks "$BUILD/dist/configmapgroups/configmapgroups-client.jar" myalias

(cd "$BUILD/dist" && rm -f "../configmapgroups-$VERSION.zip" && jar --create --no-manifest --file "../configmapgroups-$VERSION.zip" configmapgroups)
echo "Built $BUILD/configmapgroups-$VERSION.zip"
