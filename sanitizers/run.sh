#!/usr/bin/env bash
# teavmc's own programs under the sanitizers, for what plain C shows only at run time: AddressSanitizer with
# LeakSanitizer and UBSan's full set (overruns, use after free, leaks, misaligned access, the rest of undefined
# behaviour), and ThreadSanitizer (data races, and wrong orders in the atomics and the ring). Programs: Workers and
# AtomicWorkers (threads without a heap beside a collecting main), RingCheck (the lock-free ring under contention),
# the decode pipeline (teavmc and plain C, each driven by c/drive.c, which reads every pixel; the YUV kernel runs on
# every frame). Each sanitizer has controls that must be caught (sanitizers/src), so a clean run proves something.
# Linux only.
#
# usage: run.sh <teavm-cli-all.jar> <out-dir>
# env:   CC (default clang), MODES (default "asan tsan"), VIDEO_SECONDS (default 10), RUN_LIMIT (seconds per run,
#        default 900), TEAVM_JVM_MAX (default 768m)
set -uo pipefail

here=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$here/.." && pwd)
jar=$1
out=$2
CC=${CC:-clang}
MODES=${MODES:-asan tsan}
VIDEO_SECONDS=${VIDEO_SECONDS:-10}
RUN_LIMIT=${RUN_LIMIT:-900}
TEAVM_JVM_MAX=${TEAVM_JVM_MAX:-768m}
[ "$(uname -s)" = Linux ] || { echo "run.sh: Linux only"; exit 2; }
rm -rf "$out"
mkdir -p "$out/classes"
out=$(cd "$out" && pwd)
report="$out/report.md"
failures=0

# the CLI's shadow jar keeps one plugin registration; merge the four modules' (as decode-pipeline/run.sh does)
fixed="$out/cli-fixed.jar"
work=$(mktemp -d)
mkdir -p "$work/META-INF/services"
for module in classlib jso/impl metaprogramming/impl platform; do
    cat "$repo/$module/src/main/resources/META-INF/services/org.teavm.vm.spi.TeaVMPlugin"
    echo
done | grep -v '^\s*$' > "$work/META-INF/services/org.teavm.vm.spi.TeaVMPlugin"
cp "$jar" "$fixed"
(cd "$work" && jar uf "$fixed" META-INF/services/org.teavm.vm.spi.TeaVMPlugin)
rm -rf "$work"
javac --release 21 -nowarn -cp "$fixed" -d "$out/classes" "$repo"/nogc-experiment/src/nogcexp/*.java \
    "$repo"/decode-pipeline/teavmc/src/pipeline/*.java "$repo/kernel-yuv/teavmc/src/kernelyuv/YuvKernel.java" \
    "$repo/kernel-whisper/teavmc/src/kwhisper/KernelTile.java" \
    "$here"/src/sanitizers/*.java || exit 1

teavm() { # <main class> <name> <options...>
    local main=$1 dir=$out/c/$2
    shift 2
    mkdir -p "$dir"
    java -Xmx"$TEAVM_JVM_MAX" -cp "$fixed" org.teavm.cli.TeaVMRunner "$main" -t c -d "$dir" -O 2 "$@" \
        -p "$out/classes" "$fixed" > "$dir.log" 2>&1 || { echo "TeaVM failed for $main:"; tail -20 "$dir.log"; exit 1; }
}
echo "== generating C"
teavm nogcexp.Workers workers
teavm nogcexp.AtomicWorkers atomics
teavm pipeline.RingCheck ringcheck
teavm pipeline.Pipeline pipeline --gc none --min-heap 4 --max-heap 64 -e teavm_main
teavm sanitizers.MemoryErrors memory-errors
teavm sanitizers.Race race
teavm kwhisper.KernelTile kernel-whisper --gc none --min-heap 4 --max-heap 64

echo "== test video: testsrc2, 1280x720, 30 fps, $VIDEO_SECONDS s"
ffmpeg -v error -y -f lavfi -i "testsrc2=size=1280x720:rate=30" -t "$VIDEO_SECONDS" -c:v libx264 -preset veryfast \
    -pix_fmt yuv420p -g 60 "$out/test.mp4" || exit 1

found='ERROR: AddressSanitizer|ERROR: LeakSanitizer|runtime error:|WARNING: ThreadSanitizer|FATAL: ThreadSanitizer'
line() { echo "- $*" | tee -a "$report"; }
fail() { line "$*"; failures=$((failures + 1)); }
build() { # <binary> <sources and flags...>
    local bin=$1
    shift
    "$CC" $cflags -w -o "$bin" "$@" -pthread -lm > "$bin.cc.log" 2>&1
}
run() { # <log> <binary> <args...>: the exit code of the run
    local log=$1
    shift
    timeout "$RUN_LIMIT" "$@" > "$log" 2>&1
}
clean() { # <name> <expected last line (regex)> <binary> <args...>: must run with no report and print the line
    local name=$1 expect=$2 bin=$3 log=$dir/$1.log code
    shift 2
    build "$bin" "${sources[@]}" || { fail "$mode $name: compile FAILED ($(head -3 "$bin.cc.log" | tr '\n' ' '))"; return; }
    run "$log" "$@"
    code=$?
    if grep -Eq "$found" "$log"; then
        fail "$mode $name: REPORTED $(grep -Eo "$found.{0,90}" "$log" | head -1)"
    elif [ $code -ne 0 ] || ! tail -1 "$log" | grep -Eq "$expect"; then
        fail "$mode $name: FAILED, exit $code, last line: $(tail -1 "$log")"
    else
        line "$mode $name: clean ($(grep -v '^$' "$log" | tail -2 | head -1 | cut -c1-120))"
    fi
}
caught() { # <name> <pattern the sanitizer must print> <binary> <args...>
    local name=$1 pattern=$2 log=$dir/$1.log
    shift 2
    run "$log" "$@"
    if grep -Eq "$pattern" "$log"; then
        line "$mode $name: caught, as it must be ($(grep -Eo "$pattern.{0,70}" "$log" | head -1))"
    else
        fail "$mode $name: NOT CAUGHT, the sanitizer missed it (last line: $(tail -1 "$log"))"
    fi
}

{
    echo "# teavmc programs under the sanitizers ($(uname -m))"
    echo
    echo "- TeaVM: $(cd "$repo" && git log -1 --format='%h %s' 2> /dev/null || echo '?')"
    echo "- compiler: $("$CC" --version | head -1)"
    echo "- video for the pipeline: testsrc2 1280x720 30 fps, $VIDEO_SECONDS s"
} > "$report"
for mode in $MODES; do
    dir=$out/$mode
    mkdir -p "$dir"
    case $mode in
        asan) cflags="-O1 -g -fno-omit-frame-pointer -fsanitize=address,undefined -fno-sanitize-recover=all"
              export ASAN_OPTIONS=detect_leaks=1:halt_on_error=1 UBSAN_OPTIONS=print_stacktrace=1:halt_on_error=1 ;;
        tsan) cflags="-O1 -g -fsanitize=thread"
              export TSAN_OPTIONS=halt_on_error=1:second_deadlock_stack=1 ;;
        *) echo "unknown mode $mode"; exit 2 ;;
    esac
    printf '\n## %s: %s\n\n' "$mode" "$cflags" >> "$report"
    echo "== $mode"
    sources=("$out/c/workers/all.c"); clean workers '^OK$' "$dir/workers"
    sources=("$out/c/atomics/all.c"); clean atomics '^OK$' "$dir/atomics"
    sources=("$out/c/ringcheck/all.c"); clean ringcheck 'OK' "$dir/ringcheck"
    sources=(-DDRIVE_TEAVM "$out/c/pipeline/all.c" "$repo/decode-pipeline/c/drive.c" -lffms2)
    clean pipeline-teavmc '^OK$' "$dir/drive-teavmc" "$out/test.mp4"
    sources=("$repo/decode-pipeline/c/pipeline_c.c" "$repo/decode-pipeline/c/drive.c" -lffms2)
    clean pipeline-c '^OK$' "$dir/drive-c" "$out/test.mp4"
    sums=$(grep -ho 'checksum=[0-9a-f]*' "$dir"/pipeline-teavmc.log "$dir"/pipeline-c.log | sort -u | wc -l)
    [ "$sums" = 1 ] && line "$mode pipeline frames: identical in both builds" \
        || fail "$mode pipeline frames: DIFFERENT between the builds, or missing"
    case $mode in
        asan)
            sources=("$out/c/memory-errors/all.c")
            clean memory-clean '^clean sum=120$' "$dir/memory" clean
            caught control-overrun 'heap-buffer-overflow' "$dir/memory" overrun
            caught control-after-free 'heap-use-after-free' "$dir/memory" after-free
            caught control-leak 'detected memory leaks' "$dir/memory" leak
            caught control-misaligned 'misaligned address' "$dir/memory" misaligned
            # speech-model kernels (F2); -fno-strict-aliasing: one of them reads an int it wrote as a float
            sources=(-mavx2 -mfma -mf16c -fno-strict-aliasing "$out/c/kernel-whisper/all.c")
            clean kernel-whisper '^q8dot-lanes us' "$dir/kernel-whisper"
            sources=(-mavx2 -mfma -mf16c "$repo/kernel-whisper/c/kernels.c")
            clean kernel-whisper-c '^q8dot-lanes us' "$dir/kernel-whisper-c"
            sources=(-mavx2 -mfma -mf16c -DINTRIN "$repo/kernel-whisper/c/kernels.c")
            clean kernel-whisper-intrin '^q8dot us' "$dir/kernel-whisper-intrin" ;;
        tsan)
            sources=("$out/c/race/all.c")
            clean race-atomic '^atomic total=200000 of 200000$' "$dir/race" atomic
            caught control-race 'WARNING: ThreadSanitizer: data race' "$dir/race" plain ;;
    esac
done
echo
cat "$report"
[ $failures = 0 ] || { echo "$failures check(s) failed"; exit 1; }
