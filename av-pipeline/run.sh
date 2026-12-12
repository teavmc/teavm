#!/usr/bin/env bash
# The audit of P6: the decode pipeline plus audio. FFMS2 decodes the audio track on a second teavmc thread into a
# lock-free ring, miniaudio's own thread calls teavmc code to fill the device, and the JVM player shows each video
# frame by that audio clock. Built twice with the same exports and the same device glue: teavmc strict no-GC and
# plain C. Frames and samples must be the same in both, with no dropout, no late frame and drift within one frame.
#
# usage: run.sh <teavm-cli-all.jar> <out-dir>
# env:   CC (default clang), STRIP (default strip), FFMS2_DIR (as decode-pipeline/run.sh), VIDEO_SECONDS (default
#        600), DEVICE (null, the default: no sound card needed; or default, at volume VOLUME, default 0),
#        BUILDS (default "teavmc c"), TEAVM_JVM_MAX (default 768m)
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$here/.." && pwd)
jar=$1
out=$2
CC=${CC:-clang}
STRIP=${STRIP:-strip}
FFMS2_DIR=${FFMS2_DIR:-}
VIDEO_SECONDS=${VIDEO_SECONDS:-600}
DEVICE=${DEVICE:-null}
VOLUME=${VOLUME:-0}
BUILDS=${BUILDS:-teavmc c}
TEAVM_JVM_MAX=${TEAVM_JVM_MAX:-768m}
MA_VERSION=0.11.26
MA_SHA256=6b376c7fbb1352ba1e0e432ab66069b335ea9405e45cb6c30b97ef0f3c9c3e0e
exe="" lib=so libs="-pthread -ldl -lm" threads="-pthread"
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) exe=".exe" lib=dll libs="" threads="" ;; esac
native() { case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) cygpath -w "$1" ;; *) printf '%s' "$1" ;; esac; }
inc=() link=(-lffms2)
if [ -n "$FFMS2_DIR" ]; then
    inc=(-I "$FFMS2_DIR")
    if [ -n "$exe" ]; then link=("$FFMS2_DIR/ffms2.lib"); export PATH="$(cygpath -u "$FFMS2_DIR"):$PATH"; else link=(-L "$FFMS2_DIR" -lffms2); fi
fi
rm -rf "$out"
mkdir -p "$out/classes" "$out/miniaudio"
out=$(cd "$out" && pwd)
report="$out/report.md"

echo "== miniaudio $MA_VERSION"
curl -sSfL -o "$out/miniaudio/miniaudio.h" "https://raw.githubusercontent.com/mackron/miniaudio/$MA_VERSION/miniaudio.h"
echo "$MA_SHA256 *$out/miniaudio/miniaudio.h" | sha256sum -c --quiet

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
    $(find "$here/teavmc/src" "$repo/decode-pipeline/teavmc/src" -name '*.java' | while read -r f; do native "$f"; echo; done) \
    "$(native "$repo/kernel-yuv/teavmc/src/kernelyuv/YuvKernel.java")"

echo "== test video: testsrc2 1280x720 30 fps with a stereo 48 kHz tone that changes every second, $VIDEO_SECONDS s"
ffmpeg -v error -y -f lavfi -i "testsrc2=size=1280x720:rate=30" \
    -f lavfi -i "aevalsrc=0.5*sin(2*PI*t*(220+20*mod(floor(t)\,30)))|0.5*sin(2*PI*t*(330+20*mod(floor(t)\,30))):s=48000" \
    -t "$VIDEO_SECONDS" -c:v libx264 -preset veryfast -pix_fmt yuv420p -g 60 -c:a aac -b:a 128k "$out/test.mp4"

echo "== libraries"
cflags="-O2 -fPIC -ffunction-sections -fdata-sections -fvisibility=hidden $threads"
"$CC" $cflags -w -I "$out/miniaudio" -I "$here/audio" -c "$here/audio/audio_out.c" -o "$out/audio_out.o"
java -Xmx"$TEAVM_JVM_MAX" -cp "$(native "$fixed")" org.teavm.cli.TeaVMRunner pipeline.Audio -t c \
    -d "$(native "$out/teavmc")" -O 2 --gc none --min-heap 4 --max-heap 64 -e teavm_main \
    -p "$(native "$out/classes")" "$(native "$fixed")" > "$out/teavmc.log" 2>&1 \
    || { echo "TeaVM failed:"; tail -30 "$out/teavmc.log"; exit 1; }
# -fstack-usage writes <object>.su, so compile and link apart
"$CC" $cflags -w -fstack-usage -I "$here/audio" "${inc[@]}" -c "$out/teavmc/all.c" -o "$out/teavmc.o"
"$CC" $cflags -std=c11 -Wall -fstack-usage -I "$here/audio" "${inc[@]}" -c "$here/c/audio_c.c" -o "$out/c.o"
for build in teavmc c; do
    "$CC" -shared -Wl,--gc-sections -o "$out/av_$build.$lib" "$out/$build.o" "$out/audio_out.o" "${link[@]}" $libs
done
size() { cp "$1" "$1.stripped" && "$STRIP" "$1.stripped" 2> /dev/null && wc -c < "$1.stripped" | tr -d ' ' || echo "?"; }
stack() { grep -h -E "$2" "$out/$1.su" 2> /dev/null | awk -F'\t' '{print $2}' | head -1; }

runs="$out/runs.txt"
: > "$runs"
for build in $BUILDS; do
    init=-
    [ "$build" = teavmc ] && init=teavm_main
    echo "== $build: playing $VIDEO_SECONDS s on the $DEVICE device"
    java --enable-native-access=ALL-UNNAMED "$(native "$here/jvm/ClockPlayer.java")" "$(native "$out/av_$build.$lib")" \
        "$init" "$(native "$out/test.mp4")" 0 8 32 "$DEVICE" "$VOLUME" | tee "$out/play-$build.txt"
    echo "$build $(grep '^shown=' "$out/play-$build.txt") $(tail -1 "$out/play-$build.txt")" >> "$runs"
done

lines() { grep -h -v -E '^\s*($|//|\*|/\*)' "$@" | wc -l | tr -d ' '; }
value() { grep -o -E "(^| )$2=[0-9a-f]+" "$out/play-$1.txt" | tr -d ' '; }
same() { [ "$(value teavmc "$1")" = "$(value c "$1")" ] && echo "identical ($(value c "$1"))" \
    || echo "DIFFERENT: teavmc $(value teavmc "$1"), C $(value c "$1")"; }
{
    echo "# A/V pipeline audit ($(uname -s) $(uname -m))"
    echo
    echo "- TeaVM: $(cd "$repo" && git log -1 --format='%h %s' 2> /dev/null || echo '?')"
    echo "- compiler: $("$CC" --version | head -1)"
    echo "- video: testsrc2 1280x720 30 fps H.264 and AAC 48 kHz stereo, $VIDEO_SECONDS s; device $DEVICE, miniaudio $MA_VERSION"
    echo "- $(head -1 "$out/play-${BUILDS%% *}.txt")"
    echo
    echo "## Playback (drift: the audio clock when a frame is shown minus its time; cpu: the whole process)"
    echo
    sed 's/^/- /' "$runs"
    if [ "$BUILDS" = "teavmc c" ]; then
        echo "- frames: $(same checksum)"
        echo "- samples handed to the device: $(same audio_checksum)"
    fi
    echo
    echo "## Size, stack and source"
    echo
    echo "- library, stripped: teavmc $(size "$out/av_teavmc.$lib") bytes, C $(size "$out/av_c.$lib") bytes"
    echo "- the callback's stack frame (bytes): teavmc $(stack teavmc 'Audio_fill'), C $(stack c ':fill[[:space:]]')"
    echo "- lines (no blank or comment lines): teavmc $(lines "$here"/teavmc/src/pipeline/*.java) (audio) +" \
        "$(lines "$repo"/decode-pipeline/teavmc/src/pipeline/{Pipeline,Ring,Ffms}.java) (video) + kernel" \
        "$(lines "$repo/kernel-yuv/teavmc/src/kernelyuv/YuvKernel.java"); C $(lines "$here/c/audio_c.c") (audio) +" \
        "$(lines "$repo/decode-pipeline/c/pipeline_c.c") (video) + kernel $(lines "$repo/kernel-yuv/c/yuv_c.c");" \
        "both: glue $(lines "$here/audio/audio_out.c" "$here/audio/audio_out.h")"
} > "$report"
echo
cat "$report"
! grep -q DIFFERENT "$report" && [ "$(grep -c ' OK$' "$runs")" = "$(wc -w <<< "$BUILDS")" ]
