#!/usr/bin/env bash
# Checks that the version is the same in plugin.xml, webadmin/plugin.json, oie.json, build.sh and the README
# zip name, and, when a tag is given, that the tag is v<that version>.
#
# Usage: check-versions.sh [tag, e.g. v1.0.0]
set -euo pipefail
cd "$(dirname "$0")/../.."

plugin="$(sed -n 's|.*<pluginVersion>\(.*\)</pluginVersion>.*|\1|p' plugin.xml)"
web="$(sed -n 's|.*"version": *"\([^"]*\)".*|\1|p' webadmin/plugin.json)"
build="$(sed -n 's|^VERSION="\(.*\)"$|\1|p' build.sh)"
store="$(sed -n 's|.*"version": *"\([^"]*\)".*|\1|p' oie.json | head -1)"
echo "plugin.xml ${plugin}, webadmin/plugin.json ${web}, oie.json ${store}, build.sh ${build}"

fail=0
[ -n "${plugin}" ] || { echo "::error::No pluginVersion in plugin.xml"; fail=1; }
[ "${web}" = "${plugin}" ] || { echo "::error::webadmin/plugin.json has ${web}, plugin.xml has ${plugin}"; fail=1; }
[ "${store}" = "${plugin}" ] || { echo "::error::oie.json has ${store}, plugin.xml has ${plugin}"; fail=1; }
id="$(sed -n 's|.*"id": *"\([^"]*\)".*|\1|p' oie.json | head -1)"
path="$(sed -n 's|.*<pluginMetaData path="\([^"]*\)".*|\1|p' plugin.xml)"
[ "${id}" = "${path}" ] || { echo "::error::oie.json id ${id} is not the plugin.xml path ${path}"; fail=1; }
[ "${build}" = "${plugin}" ] || { echo "::error::build.sh has ${build}, plugin.xml has ${plugin}"; fail=1; }
others="$(grep -o 'configmapgroups-[0-9][0-9.]*[0-9]\.zip' README.md | sort -u | grep -vx "configmapgroups-${plugin}.zip" || true)"
[ -z "${others}" ] || { echo "::error::README.md names ${others//$'\n'/, } instead of configmapgroups-${plugin}.zip"; fail=1; }
tag="${1:-}"
if [ -n "${tag}" ] && [ "${tag}" != "v${plugin}" ]; then
  echo "::error::Tag ${tag} does not match version ${plugin}"
  fail=1
fi
exit "${fail}"
