#!/usr/bin/env bash
# Tests the counter with plain Java (JDK 11 or newer): no Android SDK, no network.
#   ./test.sh          the rules, with a fake clock and a fake API
#   ./test.sh --live   one real test report to broadcastatlas.com (stored, never counted)
set -euo pipefail
cd "$(dirname "$0")"
bin="${JAVA_HOME:+$JAVA_HOME/bin/}"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
find src test -name '*.java' > "$out/files"
# Java 8 language level, as Android 6 apps are built.
"${bin}javac" -Xlint:all,-options -Werror --release 8 -d "$out/classes" @"$out/files"
main=BroadcastAtlasTest
if [ "${1:-}" = "--live" ]; then main=LiveCheck; fi
"${bin}java" -Djava.io.tmpdir="$out" -cp "$out/classes" "com.broadcastatlas.ratings.$main"
