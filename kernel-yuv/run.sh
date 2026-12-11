#!/usr/bin/env bash
# The audit of the colour-conversion kernel: the same function in C, Rust, teavmc strict no-GC (--gc none), plain
# TeaVM (the same Java source with its collector), and on the JVM (scalar and Vector API). Builds each, records
# size, build time and lines, then measures frames per second on 1 and N threads, in interleaved rounds, on random
# frames and on realistic ones (ffmpeg's testsrc2 with noise, when ffmpeg is on the path). Every run first checks
# every output byte against the harness's reference; the JVM runs print the same checksum instead. The JVM also
# calls the C and teavmc libraries through FFM (jvm/YuvFfm.java), and the cost of one such call is measured.
#
# usage: run.sh <teavm-cli-all.jar> <out-dir>
# env:   CC (default clang), STRIP (default strip, or llvm-strip), CARGO (default cargo), THREADS (default 8),
#        ROUNDS (default 3), SECONDS_EACH (default 2), RUST_TARGET (Windows: x86_64-pc-windows-gnullvm),
#        TEAVM_JVM_MAX (default 768m)
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$here/.." && pwd)
jar=$1
out=$2
CC=${CC:-clang}
STRIP=${STRIP:-strip}
CARGO=${CARGO:-cargo}
THREADS=${THREADS:-8}
ROUNDS=${ROUNDS:-3}
SECONDS_EACH=${SECONDS_EACH:-2}
TEAVM_JVM_MAX=${TEAVM_JVM_MAX:-768m}
windows=0
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) windows=1 ;; esac
if [ $windows = 1 ]; then lib=dll; exe=.exe; else lib=so; exe=""; fi
native() { if [ $windows = 1 ]; then cygpath -w "$1"; else printf '%s' "$1"; fi; }

rm -rf "$out"
mkdir -p "$out"
out=$(cd "$out" && pwd)
report="$out/report.md"
ms() { echo $(( ($(date +%s%N) - $1) / 1000000 )); }

# the CLI's shadow jar keeps one plugin registration; merge the four modules' (as nogc-experiment/measure.sh does)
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

declare -A build_ms size_bytes
flagsets=("O2" "O3n")
cflags_for() { if [ "$1" = O2 ]; then echo "-O2"; else echo "-O3 -march=native"; fi; }
ldl=""; [ $windows = 0 ] && ldl="-ldl -pthread"

"$CC" -O2 -o "$out/yuvbench$exe" "$here/harness/yuvbench.c" $ldl

# C
for f in "${flagsets[@]}"; do
    t=$(date +%s%N)
    "$CC" $(cflags_for $f) -shared -fPIC -o "$out/yuv_c_$f.$lib" "$here/c/yuv_c.c"
    build_ms[c_$f]=$(ms $t)
done

# Rust (cdylib); on Windows through the llvm-mingw linker (RUST_TARGET)
rust_target=${RUST_TARGET:-}
for f in "${flagsets[@]}"; do
    t=$(date +%s%N)
    rustflags=""; [ $f = O3n ] && rustflags="-C target-cpu=native"
    target_args=(); [ -n "$rust_target" ] && target_args=(--target "$rust_target")
    (cd "$here/rust" && RUSTFLAGS="$rustflags" "$CARGO" build --release --quiet "${target_args[@]}" \
        --target-dir "$(native "$out/rust-$f")")
    built=$(find "$out/rust-$f" -maxdepth 3 -path '*release/*' \( -name 'yuv_rust.dll' -o -name 'libyuv_rust.so' \) | head -1)
    cp "$built" "$out/yuv_rust_$f.$lib"
    build_ms[rust_$f]=$(ms $t)
done

# teavmc strict no-GC, and plain TeaVM with its collector: the same Java source; TeaVM's C needs no extra flags (since U6, Java int and long arithmetic is printed through unsigned types)
mkdir -p "$out/java-classes"
javac --release 21 -nowarn -cp "$(native "$fixed")" -d "$(native "$out/java-classes")" \
    "$(native "$here/teavmc/src/kernelyuv/YuvKernel.java")"
for mode in none normal; do
    gc=""; [ $mode = none ] && gc="--gc none"
    t=$(date +%s%N)
    java -Xmx"$TEAVM_JVM_MAX" -cp "$(native "$fixed")" org.teavm.cli.TeaVMRunner kernelyuv.YuvKernel -t c \
        -d "$(native "$out/teavm-$mode")" -O 2 $gc --min-heap 4 --max-heap 64 -e teavm_main \
        -p "$(native "$out/java-classes")" "$(native "$fixed")" > "$out/teavm-$mode.log" 2>&1
    java_ms=$(ms $t)
    for f in "${flagsets[@]}"; do
        t=$(date +%s%N)
        "$CC" $(cflags_for $f) -Wno-everything -shared -fPIC -o "$out/yuv_teavm_${mode}_$f.$lib" \
            "$out/teavm-$mode/all.c" -lm $ldl
        build_ms[teavm_${mode}_$f]=$(( java_ms + $(ms $t) ))
    done
done

# the JVM variants
mkdir -p "$out/jvm-classes"
t=$(date +%s%N)
javac -nowarn --add-modules jdk.incubator.vector -d "$(native "$out/jvm-classes")" \
    "$(native "$here/jvm/YuvJvm.java")" "$(native "$here/jvm/YuvFfm.java")" 2> /dev/null
jvm=(java --add-modules jdk.incubator.vector --enable-native-access=ALL-UNNAMED -cp "$(native "$out/jvm-classes")" YuvJvm)
build_ms[jvm]=$(ms $t)

for f in "$out"/*.$lib; do
    cp "$f" "$f.stripped"
    "$STRIP" "$f.stripped" 2> /dev/null || true
    size_bytes[$(basename "$f" .$lib)]=$(wc -c < "$f.stripped" | tr -d ' ')
done

# realistic input: ffmpeg's moving test pattern with temporal noise, 16 frames
inputs=(random)
if command -v ffmpeg > /dev/null 2>&1; then
    ffmpeg -loglevel error -f lavfi -i "testsrc2=size=1920x1080:rate=30,noise=alls=12:allf=t+u" \
        -frames:v 16 -pix_fmt yuv420p -f rawvideo "$out/testsrc2.yuv" && inputs+=("$(native "$out/testsrc2.yuv")")
fi

runs="$out/runs.txt"
: > "$runs"
for round in $(seq "$ROUNDS"); do
    for input in "${inputs[@]}"; do
        for threads in 1 "$THREADS"; do
            # each library holds the kernel twice: as written (one pixel a step) and over pixel pairs (_pairs)
            for form in "" _pairs; do
                for f in "${flagsets[@]}"; do
                    (cd "$out" && ./yuvbench$exe "$(native "$out/yuv_c_$f.$lib")" yuv_kernel_c$form - $threads \
                        $SECONDS_EACH "$input" | sed "s/^/c_$f /") >> "$runs" || echo "c${form}_$f FAILED" >> "$runs"
                    (cd "$out" && ./yuvbench$exe "$(native "$out/yuv_rust_$f.$lib")" yuv_kernel_rust$form - $threads \
                        $SECONDS_EACH "$input" | sed "s/^/rust_$f /") >> "$runs" || echo "rust${form}_$f FAILED" >> "$runs"
                    for mode in none normal; do
                        (cd "$out" && ./yuvbench$exe "$(native "$out/yuv_teavm_${mode}_$f.$lib")" \
                            yuv_kernel_teavmc$form teavm_main $threads $SECONDS_EACH "$input" \
                            | sed "s/^/teavm_${mode}_$f /") >> "$runs" || echo "teavm_${mode}${form}_$f FAILED" >> "$runs"
                    done
                done
            done
            for k in plain pairs vector; do
                "${jvm[@]}" $k $threads $SECONDS_EACH "$input" 2> /dev/null | sed "s/^/jvm /" >> "$runs" \
                    || echo "jvm-$k FAILED" >> "$runs"
            done
            # the JVM calling the libraries through FFM, as a player calls its engine: frames in native memory
            # (ffm-native), or the Java arrays passed by a critical call (ffm-heap); O2 builds of C and teavmc
            for form in "" _pairs; do
                for call in "ffm-native c yuv_c_O2 yuv_kernel_c -" \
                        "ffm-native teavmc yuv_teavm_none_O2 yuv_kernel_teavmc teavm_main" \
                        "ffm-heap teavmc yuv_teavm_none_O2 yuv_kernel_teavmc teavm_main"; do
                    read -r mode key file symbol init <<< "$call"
                    [ $mode = ffm-heap ] && [ -n "$form" ] && continue
                    "${jvm[@]}" $mode $threads $SECONDS_EACH "$input" "$(native "$out/$file.$lib")" "$symbol$form" \
                        $init "${key}_O2$form" 2> /dev/null | sed "s/^/jvm /" >> "$runs" \
                        || echo "jvm-$mode-${key}_O2$form FAILED" >> "$runs"
                done
            done
        done
    done
done

"${jvm[@]}" callcost "$(native "$out/yuv_c_O2.$lib")" yuv_noop 2> /dev/null >> "$runs" || echo "callcost FAILED" >> "$runs"

lines() { grep -v '^\s*$' "$1" | grep -v '^\s*//' | grep -v '^\s*\*' | grep -v '^\s*/\*' | wc -l | tr -d ' '; }
{
    echo "# Colour-conversion kernel audit"
    echo
    echo "- date: $(date -u +%Y-%m-%dT%H:%MZ)"
    echo "- host: $(uname -s) $(uname -m), $(nproc 2> /dev/null || echo '?') logical processors"
    echo "- C compiler: $("$CC" --version | head -1)"
    echo "- Rust: $("$CARGO" --version 2> /dev/null), target ${rust_target:-host}"
    echo "- JVM: $(java -version 2>&1 | head -1)"
    echo "- TeaVM: $(cd "$repo" && git log -1 --format='%h %s' 2> /dev/null || echo '?')"
    echo "- flag sets: O2 = -O2; O3n = -O3 -march=native (Rust: opt-level 3, plus target-cpu=native for O3n)"
    echo "- runs: $ROUNDS rounds x ${SECONDS_EACH}s, 1 and $THREADS threads; the median fps of the rounds is shown"
    echo
    echo "## Build, size, lines"
    echo
    for key in c_O2 c_O3n rust_O2 rust_O3n teavm_none_O2 teavm_none_O3n teavm_normal_O2 teavm_normal_O3n; do
        name=${key/teavm_/yuv_teavm_}; name=${name/c_/yuv_c_}; name=${name/rust_/yuv_rust_}
        echo "- $key: build ${build_ms[$key]} ms, library ${size_bytes[$name]:-?} bytes stripped"
    done
    echo "- jvm: javac ${build_ms[jvm]} ms; needs a JVM at run time"
    echo "- kernel lines (no blank or comment lines): C $(lines "$here/c/yuv_c.c"), Rust $(lines "$here/rust/src/lib.rs"), teavmc $(lines "$here/teavmc/src/kernelyuv/YuvKernel.java")"
    echo
    echo "## Frames per second (median of the rounds)"
    echo
    for input in "${inputs[@]}"; do
        for threads in 1 "$THREADS"; do
            echo "### input $(basename "$input"), $threads thread(s)"
            echo
            grep -F "threads=$threads " "$runs" | grep -F "input=$input " | awk '
                { name = $1 " " $2; if ($1 == "jvm") name = $2
                  for (i = 3; i <= NF; i++) { split($i, kv, "="); v[kv[1]] = kv[2] }
                  fps[name] = fps[name] " " v["fps"]
                  sum[name] = v["checksum"]
                  ok[name] = ok[name] (v["identical"] != "" ? v["identical"] : v["same_after_timed_run"]) " " }
                END { for (n in fps) {
                    m = split(fps[n], a, " "); for (i = 1; i <= m; i++) for (j = i + 1; j <= m; j++) if (a[j] < a[i]) { t = a[i]; a[i] = a[j]; a[j] = t }
                    printf "- %s: %.1f fps (runs:%s) checksum %s, identical: %s\n", n, a[int((m + 1) / 2)], fps[n], sum[n], ok[n] } }' | sort
            echo
        done
    done
    echo "## The cost of one call from the JVM through FFM (an empty C function)"
    echo
    grep '^callcost' "$runs" | sed 's/^callcost /- /'
    echo
    if grep -q FAILED "$runs"; then echo "## Failures"; echo; grep FAILED "$runs" | sed 's/^/- /'; fi
} > "$report"
echo "report: $report"
cat "$report"
