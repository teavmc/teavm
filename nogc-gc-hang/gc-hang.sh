#!/usr/bin/env bash
# teavmc: where does TeaVM's collector stall on AllocLoop? Same program, one thing changed per case.
# The teavmc jobs build with the lastChunk fix in GC.java; the upstream jobs are the control.
#
# usage: gc-hang.sh <teavm-cli-all.jar> <teavm-source-dir> <out-dir>
# env:   CC (default clang), RUN_LIMIT (seconds, default 60), EXTRA_CFLAGS (default -fwrapv; set empty for none)
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
jar=$1
repo=$(cd "$2" && pwd)
out=$3
CC=${CC:-clang}
RUN_LIMIT=${RUN_LIMIT:-60}
EXTRA_CFLAGS=${EXTRA_CFLAGS--fwrapv}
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
javac --release 21 -nowarn -d classes "$here/../nogc-experiment/src/nogcexp/AllocLoop.java"
report=report.md
echo "# AllocLoop, $(uname -s), $("$CC" --version | head -1), extra flags: ${EXTRA_CFLAGS:-none}, limit ${RUN_LIMIT}s" > "$report"

build() { # <name> <min-heap> <max-heap> <C optimisation>
    java -Xmx768m -cp cli.jar org.teavm.cli.TeaVMRunner nogcexp.AllocLoop -t c -d "c-$1" -O 2 \
        --min-heap "$2" --max-heap "$3" -p classes cli.jar > "$1.teavm.log" 2>&1 \
        || { tail -30 "$1.teavm.log"; exit 1; }
    "$CC" "$4" -g $EXTRA_CFLAGS -w -o "$1$exe" "c-$1/all.c" $libs > "$1.cc.log" 2>&1 || { head -30 "$1.cc.log"; exit 1; }
}

run() { # <name> <rounds>
    local start code=0 output
    start=$(date +%s%N)
    output=$(timeout "$RUN_LIMIT" "./$1$exe" "$2" 2>&1) || code=$?
    echo "- $1, $2 rounds: exit $code, wall $(( ($(date +%s%N) - start) / 1000000 )) ms, $(echo $output)" >> "$report"
}

build base 4 64 -O2
build cO0 4 64 -O0
build max256 4 256 -O2
build fixed64 64 64 -O2
for rounds in 1 5 10 20 40 80 200; do run base "$rounds"; done
for name in cO0 max256 fixed64; do run "$name" 20; run "$name" 200; done

# where is the stalled program? three stack samples, ten seconds apart
if command -v gdb > /dev/null && [ -z "$exe" ] && grep -q '^- base, 200 rounds: exit 124' "$report"; then
    ./base 200 > /dev/null 2>&1 &
    pid=$!
    for sample in 1 2 3; do
        sleep 10
        echo "=== sample $sample" >> stacks.txt
        sudo gdb -p "$pid" -batch -ex bt >> stacks.txt 2>&1 || true
    done
    kill "$pid" || true
    # one endless sweep, or many short ones? count entries into sweep over 20 seconds
    ( sleep 20; sudo pkill -INT -x base ) &
    sudo timeout -k 5 90 gdb -batch -ex 'break meth_otr_GC_sweep' -ex 'ignore 1 1000000000' -ex 'dprintf meth_otr_GC_resizeHeapConsistent,"resize to %ld from %ld\n",teavm_local_1,teavm_gc_availableBytes' -ex run -ex 'info breakpoints' -ex 'x/4wx teavm_local_1' -ex 'p teavm_gc_heapAddress' -ex 'p teavm_gc_availableBytes' \
        --args ./base 200 > count.txt 2>&1 || true
    wait
    { echo; echo '## sweep entries in 20 s of the stalled run (under gdb)'; grep -E 'already hit|SIGINT|^#0|^resize|^0x7|^\$' count.txt | cut -c1-200 | sed 's/^/    /'; } >> "$report"
    { echo; echo '## stack samples'; grep -E '^(=== |#)' stacks.txt | cut -c1-200 | sed 's/^/    /'; } >> "$report"
fi
cat "$report"

# The heap checker (teavmc branch only): verify after every collection, on both programs.
if grep -q teavm_gcVerifyFailed c-base/memory.c; then
    javac --release 21 -nowarn -d classes "$here/src/HeapStress.java"
    { echo; echo '## heap verification (-DTEAVM_GC_VERIFY=1)'; } >> "$report"
    for program in AllocLoop HeapStress; do
        java -Xmx768m -cp cli.jar org.teavm.cli.TeaVMRunner "nogcexp.$program" -t c -d "c-v$program" -O 2 \
            --min-heap 4 --max-heap 256 -p classes cli.jar > "v$program.teavm.log" 2>&1 \
            || { tail -30 "v$program.teavm.log"; exit 1; }
        "$CC" -O2 -g $EXTRA_CFLAGS -w -DTEAVM_GC_VERIFY=1 -o "v$program$exe" "c-v$program/all.c" $libs \
            > "v$program.cc.log" 2>&1 || { head -30 "v$program.cc.log"; exit 1; }
        run "v$program" 300
    done
    tail -3 "$report"
fi
