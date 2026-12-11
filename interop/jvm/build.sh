#!/usr/bin/env bash
# Builds the teavmc JVM agent (PRP 0007, first slice) without Gradle: javac against a jar that holds
# org.teavm.interop (the TeaVM CLI's jar does), then a jar with a Premain-Class.
# usage: build.sh <jar with org.teavm.interop> <out-dir>    ->    <out-dir>/teavmc-interop-jvm.jar
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
interop=$1
out=$2
native() { case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) cygpath -w "$1" ;; *) printf '%s' "$1" ;; esac; }
rm -rf "$out/classes"
mkdir -p "$out/classes"
javac --release 25 -nowarn -cp "$(native "$interop")" -d "$(native "$out/classes")" \
    $(find "$here/src/main/java" -name '*.java' | while read -r f; do native "$f"; echo; done)
printf 'Premain-Class: org.teavm.interop.jvm.Agent\n' > "$out/manifest.txt"
jar --create --file "$(native "$out/teavmc-interop-jvm.jar")" --manifest "$(native "$out/manifest.txt")" \
    -C "$(native "$out/classes")" .
echo "$out/teavmc-interop-jvm.jar"
