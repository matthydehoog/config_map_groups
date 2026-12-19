#!/usr/bin/env bash
# Unpacks the server-lib and client-lib folders of the Open Integration Engine release into a
# folder and prints the engine folder, for use as the OIE_HOME argument of build.sh and test.sh.
# The tarball comes from download-oie.sh. Copied from Claude-plugin-Eclipse-OIE.
#
# Usage: oie-home.sh <engine version, e.g. 4.6.0> <folder> [download folder]
set -euo pipefail

version="${1:?engine version, e.g. 4.6.0}"
dir="${2:?folder to unpack into}"
downloads="${3:-${HOME}/.cache/oie}"
tarball="$(bash "$(dirname "$0")/download-oie.sh" "${version}" "${downloads}")"

mkdir -p "${dir}"
tar -xzf "${tarball}" -C "${dir}" oie/server-lib oie/client-lib
echo "${dir}/oie"
