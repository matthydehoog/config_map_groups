#!/usr/bin/env bash
# Builds configmapgroups-<version>.zip against an installed Open Integration Engine (4.6.x or 4.7.x).
#
#   ./build.sh /opt/oie
#
# Needs a JDK 17 or newer (javac, jar and jarsigner on the PATH).
#
# Signing (off unless SIGN_KEYSTORE is set): signs and verifies the shared, server and client jars, the
# same way as the other X Connections plugins (Claude-plugin-Eclipse-OIE). Some Administrator
# launchers refuse unsigned extension jars.
#
#   SIGN_KEYSTORE=/path/to/codesign.p12 SIGN_STOREPASS=... ./build.sh /opt/oie
#
#   SIGN_KEYSTORE   PKCS12 keystore with the code-signing key
#   SIGN_STOREPASS  its password (read from the environment, never on the command line)
#   SIGN_ALIAS      key alias, default x-connections
#   SIGN_TSA        timestamp server, default http://timestamp.digicert.com; the timestamp keeps
#                   the signature valid after the certificate expires. Set it empty to skip.
set -euo pipefail

OIE_HOME="${1:?Usage: ./build.sh <path to your OIE install, the folder with server-lib and client-lib>}"
VERSION="1.3.0"
HERE="$(cd "$(dirname "$0")" && pwd)"
BUILD="$HERE/build"

if [ ! -f "$OIE_HOME/server-lib/mirth-server.jar" ] || [ ! -f "$OIE_HOME/client-lib/mirth-client.jar" ]; then
    echo "Can't find server-lib/mirth-server.jar and client-lib/mirth-client.jar under $OIE_HOME" >&2
    exit 1
fi

CP="$(find "$OIE_HOME/server-lib" "$OIE_HOME/client-lib" -name '*.jar' | tr '\n' ':')"

rm -rf "$BUILD"
mkdir -p "$BUILD/classes/shared" "$BUILD/classes/server" "$BUILD/classes/client" "$BUILD/dist/configmapgroups"

# shared = the REST interface, used by both the server and the client.
javac --release 17 -proc:none -d "$BUILD/classes/shared" -cp "$CP" $(find "$HERE/src/shared" -name '*.java')
javac --release 17 -proc:none -d "$BUILD/classes/server" -cp "$BUILD/classes/shared:$CP" $(find "$HERE/src/server" -name '*.java')
javac --release 17 -proc:none -d "$BUILD/classes/client" -cp "$BUILD/classes/shared:$CP" $(find "$HERE/src/client" -name '*.java')

jar --create --file "$BUILD/dist/configmapgroups/configmapgroups-shared.jar" -C "$BUILD/classes/shared" .
jar --create --file "$BUILD/dist/configmapgroups/configmapgroups-server.jar" -C "$BUILD/classes/server" .
jar --create --file "$BUILD/dist/configmapgroups/configmapgroups-client.jar" -C "$BUILD/classes/client" .
cp "$HERE/plugin.xml" "$BUILD/dist/configmapgroups/"

# Web admin half (served by the Web Support plugin). webadmin/web/plugin.js is
# committed; rebuild it with `node tools/build-web.mjs` after editing web-src/.
mkdir -p "$BUILD/dist/configmapgroups/webadmin/web"
cp "$HERE/webadmin/plugin.json" "$BUILD/dist/configmapgroups/webadmin/"
cp "$HERE/webadmin/web/plugin.js" "$BUILD/dist/configmapgroups/webadmin/web/"

if [ -n "${SIGN_KEYSTORE:-}" ]; then
    [ -f "$SIGN_KEYSTORE" ] || { echo "SIGN_KEYSTORE $SIGN_KEYSTORE not found" >&2; exit 1; }
    [ -n "${SIGN_STOREPASS:-}" ] || { echo "SIGN_KEYSTORE is set, but SIGN_STOREPASS is empty" >&2; exit 1; }
    tsa="${SIGN_TSA-http://timestamp.digicert.com}"
    for j in configmapgroups-shared.jar configmapgroups-server.jar configmapgroups-client.jar; do
        jarsigner -keystore "$SIGN_KEYSTORE" -storetype PKCS12 -storepass:env SIGN_STOREPASS \
            ${tsa:+-tsa "$tsa"} "$BUILD/dist/configmapgroups/$j" "${SIGN_ALIAS:-x-connections}"
        # A self-signed certificate gives warnings, so check for "jar verified." rather than the exit code.
        if ! jarsigner -verify "$BUILD/dist/configmapgroups/$j" | grep -q '^jar verified\.'; then
            echo "$j is not signed" >&2
            exit 1
        fi
        echo "Signed $j"
    done
fi

(cd "$BUILD/dist" && rm -f "../configmapgroups-$VERSION.zip" && jar --create --no-manifest --file "../configmapgroups-$VERSION.zip" configmapgroups)
echo "Built $BUILD/configmapgroups-$VERSION.zip"
