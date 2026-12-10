#!/usr/bin/env bash
# teavmc: direct buffers under TeaVM's collector (U8). "leak" must give native memory back; "keep" must not lose
# a live buffer's memory (minor collections, slices, views). The upstream jobs are the control.
#
# usage: buffers.sh <teavm-cli-all.jar> <teavm-source-dir> <out-dir>
# env:   CC (default clang), RUN_LIMIT (seconds, default 120)
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
jar=$1
repo=$(cd "$2" && pwd)
out=$3
CC=${CC:-clang}
RUN_LIMIT=${RUN_LIMIT:-120}
exe=""
libs="-lm"
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) exe=".exe"; libs="" ;; esac

mkdir -p "$out/classes" "$out/services/META-INF/services"
cp "$jar" "$out/cli.jar"
for module in classlib jso/impl metaprogramming/impl platform; do
    cat "$repo/$module/src/main/resources/META-INF/services/org.teavm.vm.spi.TeaVMPlugin"
    echo
done | grep -v '^\s*$' > "$out/services/META-INF/services/org.teavm.vm.spi.TeaVMPlugin"
(cd "$out/services" && jar uf ../cli.jar META-INF/services/org.teavm.vm.spi.TeaVMPlugin)
cd "$out"
javac --release 21 -nowarn -d classes "$here/src/BufferStress.java"
report=report.md
echo "# BufferStress, $(uname -s), $("$CC" --version | head -1), limit ${RUN_LIMIT}s" > "$report"

java -Xmx768m -cp cli.jar org.teavm.cli.TeaVMRunner nogcexp.BufferStress -t c -d c-buf -O 2 \
    --min-heap 4 --max-heap 256 -p classes cli.jar > teavm.log 2>&1 || { tail -30 teavm.log; exit 1; }

build() { # <name> <C flags...>
    local name=$1
    shift
    "$CC" "$@" -g -fwrapv -w -o "$name$exe" c-buf/all.c $libs > "$name.cc.log" 2>&1
}

run() { # <name> <part> <rounds>
    local start code=0 output peak="n/a"
    start=$(date +%s%N)
    if [ -z "$exe" ] && [ -x /usr/bin/time ]; then
        output=$(timeout "$RUN_LIMIT" /usr/bin/time -f 'peakkb %M' "./$1$exe" "$2" "$3" 2>&1) || code=$?
        peak=$(echo "$output" | sed -n 's/^peakkb //p' | tail -1)
        [ -n "$peak" ] && peak="$(( peak / 1024 )) MB"
        output=$(echo "$output" | grep -v '^peakkb ' | grep -v '^Command exited' || true)
    else
        output=$(timeout "$RUN_LIMIT" "./$1$exe" "$2" "$3" 2>&1) || code=$?
    fi
    echo "- $1 $2 $3: exit $code, wall $(( ($(date +%s%N) - start) / 1000000 )) ms, peak memory $peak," \
        "$(echo "$output" | head -3 | cut -c1-200 | tr '\n' ' ')" >> "$report"
}

build plain -O2 || { head -30 plain.cc.log; exit 1; }
run plain leak 2000
run plain keep 2000

if grep -q teavm_gcVerifyFailed c-buf/memory.c; then
    build verify -O2 -DTEAVM_GC_VERIFY=1 && run verify keep 2000 || echo "- verify: build failed" >> "$report"
fi

# AddressSanitizer reports a use of freed native memory where it happens (Linux only).
if [ -z "$exe" ]; then
    if build asan -O1 -fsanitize=address -fno-omit-frame-pointer; then
        export ASAN_OPTIONS=detect_leaks=0
        run asan keep 2000
        run asan leak 300
        if grep -q 'asan keep 2000: exit [^0]' "$report"; then
            { echo; echo '## first AddressSanitizer report (keep)'; timeout "$RUN_LIMIT" ./asan keep 2000 2>&1 \
                | grep -E 'ERROR: AddressSanitizer|^ +#[0-9]+ ' | head -24 | cut -c1-200 | sed 's/^/    /'; } >> "$report"
        fi
    else
        echo "- asan: build failed: $(grep -m1 -i error asan.cc.log | cut -c1-200)" >> "$report"
    fi
fi
cat "$report"
