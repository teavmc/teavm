#!/bin/sh
# Builds the threads test program with a TeaVM CLI jar into <out>/threadstest.exe.
# usage: build.sh <teavm-cli-all.jar> <out-dir> [teavm options, e.g. --threads] [-- clang options]
set -e
here=$(cd "$(dirname "$0")" && pwd)
jar=$1
out=$2
shift 2
teavm_args=""
while [ $# -gt 0 ] && [ "$1" != "--" ]; do
    teavm_args="$teavm_args $1"
    shift
done
[ "$1" = "--" ] && shift
cc_args=${*:--O2}
# -fwrapv: Java int arithmetic wraps; without it the C that TeaVM generates is undefined behaviour and clang -O2
# miscompiles it. Remove when the generator emits defined arithmetic.
cc_args="$cc_args -fwrapv"
rm -rf "$out"
mkdir -p "$out/classes"
javac --release 21 -nowarn -d "$out/classes" "$here"/src/threadstest/*.java
java -cp "$jar" org.teavm.cli.TeaVMRunner threadstest.ThreadsTest -t c -d "$out/c" -O 2 --min-heap 4 --max-heap 256 $teavm_args \
    -p "$out/classes" "$jar" > "$out/teavm.log" 2>&1 || { cat "$out/teavm.log"; exit 1; }
cc=${CC:-clang}
$cc $cc_args -Wno-everything -o "$out/threadstest.exe" "$out/c/all.c" > "$out/cc.log" 2>&1 \
    || { head -50 "$out/cc.log"; exit 1; }
echo "built $out/threadstest.exe ($(wc -c < "$out/threadstest.exe") bytes)"
