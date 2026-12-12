#!/usr/bin/env bash
# F2: do speech-model kernels (broadcast and multiply-add tile, masked tail, fp16 upcast, int8 dot) vectorize from
# teavmc's C as from hand-written C? Builds C plain, C AVX2 intrinsics, teavmc (--gc none) and runs the Vector API.
# usage: run.sh <teavm-cli-all.jar> <out-dir>     env: CC (default clang), STRIP (default strip)
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$here/.." && pwd)
jar=$1
out=$2
CC=${CC:-clang}
STRIP=${STRIP:-strip}
exe=""; case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) exe=.exe ;; esac
native() { if [ -n "$exe" ]; then cygpath -w "$1"; else printf '%s' "$1"; fi; }
rm -rf "$out"
mkdir -p "$out/classes" "$out/jvm"
out=$(cd "$out" && pwd)

fixed="$out/cli-fixed.jar"
work=$(mktemp -d)
mkdir -p "$work/META-INF/services"
for module in classlib jso/impl metaprogramming/impl platform; do
    cat "$repo/$module/src/main/resources/META-INF/services/org.teavm.vm.spi.TeaVMPlugin"
    echo
done | grep -v '^\s*$' > "$work/META-INF/services/org.teavm.vm.spi.TeaVMPlugin"
cp "$jar" "$fixed"
(cd "$work" && jar uf "$(native "$fixed")" META-INF/services/org.teavm.vm.spi.TeaVMPlugin)
rm -rf "$work"

javac --release 21 -nowarn -cp "$(native "$fixed")" -d "$(native "$out/classes")" \
    "$(native "$here/teavmc/src/kwhisper/KernelTile.java")"
java -Xmx"${TEAVM_JVM_MAX:-768m}" -cp "$(native "$fixed")" org.teavm.cli.TeaVMRunner kwhisper.KernelTile -t c \
    -d "$(native "$out/teavm")" -O 2 --gc none --min-heap 4 --max-heap 64 -p "$(native "$out/classes")" \
    "$(native "$fixed")" > "$out/teavm.log" 2>&1 || { tail -20 "$out/teavm.log"; exit 1; }

flags="-O3 -mavx2 -mfma -mf16c"
ld=""; [ -z "$exe" ] && ld="-lm -pthread"
"$CC" $flags -o "$out/c$exe" "$here/c/kernels.c" $ld
"$CC" $flags -DINTRIN -o "$out/intrin$exe" "$here/c/kernels.c" $ld
"$CC" $flags -fno-strict-aliasing -Wno-everything -o "$out/teavmc$exe" "$out/teavm/all.c" $ld
for f in c teavmc; do
    src=$here/c/kernels.c; [ $f = teavmc ] && src=$out/teavm/all.c
    "$CC" $flags -fno-strict-aliasing -Wno-everything -Rpass=loop-vectorize -Rpass=slp-vectorizer -c -o "$out/$f.o" "$src" > "$out/$f.vec" 2>&1 || true
done
javac --add-modules jdk.incubator.vector -d "$(native "$out/jvm")" "$(native "$here/jvm/KernelTileVec.java")"

report="$out/report.md"
{
    echo "compiler: $("$CC" --version | head -1); flags $flags; microseconds per call, best of several (lower is better)"
    for f in c intrin teavmc; do
        cp "$out/$f$exe" "$out/$f.stripped"; "$STRIP" "$out/$f.stripped" || true
        echo "== $f ($(wc -c < "$out/$f.stripped") bytes)"
        "$out/$f$exe"
    done
    echo "== jvm vector api"
    java --add-modules jdk.incubator.vector -cp "$(native "$out/jvm")" KernelTileVec 2>/dev/null
} | tee "$report"
