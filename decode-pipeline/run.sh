#!/usr/bin/env bash
# The audit of the decode pipeline (vision step 3): FFMS2 decodes a generated test video on a thread of its own into a
# lock-free ring of BGRA frames, and a JVM player takes them through FFM at the video's frame rate. Built twice with
# the same exports: teavmc strict no-GC (--gc none, decode-pipeline/teavmc) and plain C (decode-pipeline/c). Both are
# played by the same player (jvm/PipelinePlayer.java); a frame not ready at its time is late, and a checksum over
# every pixel of every frame must be the same for both. RingCheck (the ring alone, under contention) runs first.
#
# usage: run.sh <teavm-cli-all.jar> <out-dir>
# env:   CC (default clang), STRIP (default strip), FFMS2_DIR (a folder with ffms.h and the library, ffms2.lib and
#        ffms2.dll on Windows; empty: the system's libffms2), VIDEO_SECONDS (video length, default 600), SLOTS (default 8),
#        DECODER_THREADS (FFMS2's decoder threads, default 1), TEAVM_JVM_MAX (default 768m)
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$here/.." && pwd)
jar=$1
out=$2
CC=${CC:-clang}
STRIP=${STRIP:-strip}
FFMS2_DIR=${FFMS2_DIR:-}
VIDEO_SECONDS=${VIDEO_SECONDS:-600}
SLOTS=${SLOTS:-8}
DECODER_THREADS=${DECODER_THREADS:-1}
TEAVM_JVM_MAX=${TEAVM_JVM_MAX:-768m}
exe="" lib=so ldl="-pthread"
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) exe=".exe" lib=dll ldl="" ;; esac
native() { case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) cygpath -w "$1" ;; *) printf '%s' "$1" ;; esac; }
ffms=(-lffms2)
if [ -n "$FFMS2_DIR" ]; then
    ffms=(-I "$FFMS2_DIR")
    if [ -n "$exe" ]; then ffms+=("$FFMS2_DIR/ffms2.lib"); export PATH="$FFMS2_DIR:$PATH"; else ffms+=(-L "$FFMS2_DIR" -lffms2); fi
fi
rm -rf "$out"
mkdir -p "$out/classes"
out=$(cd "$out" && pwd)
report="$out/report.md"

# the CLI's shadow jar keeps one plugin registration; merge the four modules' (as kernel-yuv/run.sh does)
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
    $(find "$here/teavmc/src" -name '*.java' | while read -r f; do native "$f"; echo; done) \
    "$(native "$repo/kernel-yuv/teavmc/src/kernelyuv/YuvKernel.java")"
teavm() { # <main class> <dir> <options...>
    local main=$1 dir=$2
    shift 2
    java -Xmx"$TEAVM_JVM_MAX" -cp "$(native "$fixed")" org.teavm.cli.TeaVMRunner "$main" -t c -d "$(native "$dir")" \
        -O 2 "$@" -p "$(native "$out/classes")" "$(native "$fixed")" > "$dir.log" 2>&1 \
        || { echo "TeaVM failed for $main:"; tail -20 "$dir.log"; exit 1; }
}

echo "== the ring alone: RingCheck, three runs"
teavm pipeline.RingCheck "$out/ringcheck"
"$CC" -O2 -w -o "$out/ringcheck-bin$exe" "$out/ringcheck/all.c" $ldl -lm
ring=""
for i in 1 2 3; do ring="$ring$(timeout 120 "$out/ringcheck-bin$exe" | tail -1) "; done
echo "$ring"

echo "== test video: testsrc2, 1280x720, 30 fps, $VIDEO_SECONDS s"
ffmpeg -v error -y -f lavfi -i "testsrc2=size=1280x720:rate=30" -t "$VIDEO_SECONDS" -c:v libx264 -preset veryfast \
    -pix_fmt yuv420p -g 60 "$out/test.mp4"

echo "== libraries"
lean="-fvisibility=hidden -ffunction-sections -fdata-sections -Wl,--gc-sections"
teavm pipeline.Pipeline "$out/teavmc" --gc none --min-heap 4 --max-heap 64 -e teavm_main
"$CC" -O2 -fPIC -shared -w $lean -o "$out/pipeline_teavmc.$lib" "$out/teavmc/all.c" "${ffms[@]}" $ldl -lm
"$CC" -O2 -std=c11 -fPIC -shared -Wall $lean -o "$out/pipeline_c.$lib" "$here/c/pipeline_c.c" "${ffms[@]}" $ldl
size() { cp "$1" "$1.stripped" && "$STRIP" "$1.stripped" 2> /dev/null && wc -c < "$1.stripped" | tr -d ' ' || echo "?"; }

runs="$out/runs.txt"
: > "$runs"
for build in "teavmc teavm_main" "c -"; do
    set -- $build
    echo "== $1: playing $VIDEO_SECONDS s"
    java --enable-native-access=ALL-UNNAMED "$(native "$here/jvm/PipelinePlayer.java")" \
        "$(native "$out/pipeline_$1.$lib")" "$2" "$(native "$out/test.mp4")" 0 "$SLOTS" "$DECODER_THREADS" \
        | tee "$out/play-$1.txt"
    echo "$1 $(grep '^shown=' "$out/play-$1.txt") $(tail -1 "$out/play-$1.txt")" >> "$runs"
done

lines() { grep -v -E '^\s*($|//|\*|/\*)' "$@" | wc -l | tr -d ' '; }
checksum() { grep -o 'checksum=[0-9a-f]*' "$out/play-$1.txt"; }
{
    echo "# Decode pipeline audit ($(uname -s) $(uname -m))"
    echo
    echo "- TeaVM: $(cd "$repo" && git log -1 --format='%h %s' 2> /dev/null || echo '?')"
    echo "- compiler: $("$CC" --version | head -1)"
    echo "- video: testsrc2 1280x720 30 fps H.264, $VIDEO_SECONDS s; ring of $SLOTS frames; FFMS2 decoder threads $DECODER_THREADS"
    echo "- $(head -1 "$out/play-teavmc.txt")"
    echo "- RingCheck (2,000,000 items through 4 slots): $ring"
    echo
    echo "## Playback (late: not ready at its time; cpu: the whole process, JVM player included)"
    echo
    sed 's/^/- /' "$runs"
    if [ "$(checksum teavmc)" = "$(checksum c)" ]; then
        echo "- frames: identical in both ($(checksum c))"
    else
        echo "- frames: DIFFERENT, teavmc $(checksum teavmc), C $(checksum c)"
    fi
    echo
    echo "## Size and source"
    echo
    echo "- library, stripped: teavmc $(size "$out/pipeline_teavmc.$lib") bytes, C $(size "$out/pipeline_c.$lib") bytes"
    echo "- lines (no blank or comment lines): teavmc $(lines "$here"/teavmc/src/pipeline/{Pipeline,Ring,Ffms}.java)" \
        "(Pipeline, Ring, Ffms) + kernel $(lines "$repo/kernel-yuv/teavmc/src/kernelyuv/YuvKernel.java"); C $(lines "$here/c/pipeline_c.c")" \
        "+ kernel $(lines "$repo/kernel-yuv/c/yuv_c.c")"
} > "$report"
echo
cat "$report"
grep -q 'identical in both' "$report" && [ "$(grep -c ' OK$' "$runs")" = 2 ] && [ "$(echo "$ring" | grep -o OK | wc -l)" = 3 ]
