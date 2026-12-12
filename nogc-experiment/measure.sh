#!/usr/bin/env bash
# teavmc no-GC experiment, step A: how much of a TeaVM C binary belongs to the collector, measured without
# changing TeaVM. Builds three small programs with an unchanged TeaVM CLI, then two variants of each whose
# generated C has the GC-root stores or the write barrier compiled to nothing. Those variants are size bounds,
# not working programs: only the program that never runs the collector (NoAlloc) is run in every variant.
#
# usage: measure.sh <teavm-cli-all.jar> <out-dir>
# env:   CC (default clang), NM (default nm, or llvm-nm), STRIP (default strip, or llvm-strip),
#        TEAVM_JVM_MAX (default 768m: the heap cap for the TeaVM run)
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$here/.." && pwd)
jar=$1
out=$2
CC=${CC:-clang}
NM=${NM:-nm}
STRIP=${STRIP:-strip}
TEAVM_JVM_MAX=${TEAVM_JVM_MAX:-768m}
exe=""
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) exe=".exe" ;; esac

rm -rf "$out"
mkdir -p "$out/classes"
out=$(cd "$out" && pwd)
report="$out/report.md"

# The CLI's shadow jar keeps only the first META-INF/services/org.teavm.vm.spi.TeaVMPlugin it meets; merge the
# four modules' registrations into a copy, or TeaVM starts without its platform plugins.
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

javac --release 21 -nowarn -cp "$fixed" -d "$out/classes" "$here"/src/nogcexp/*.java

cflags="-O2 -ffunction-sections -fdata-sections -Wno-everything"
ldflags="-Wl,--gc-sections"
# no-GC threads (Workers) use pthreads outside Windows
[ -z "$exe" ] && ldflags="$ldflags -pthread"

size_of() { wc -c < "$1" | tr -d ' '; }

# runs a program with a time limit; prints its output on one line, plus [exit N] or [TIMEOUT] when it did not end well
run_limited() {
    local start end code out
    start=$(date +%s%N)
    out=$(timeout "${RUN_LIMIT:-120}" "$@" 2>&1 | tr '\n' ' '; exit "${PIPESTATUS[0]}") && code=0 || code=$?
    end=$(date +%s%N)
    printf '%s' "$out"
    if [ "$code" -eq 124 ]; then printf '[TIMEOUT after %ss]' "${RUN_LIMIT:-120}"
    elif [ "$code" -ne 0 ]; then printf '[exit %s]' "$code"; fi
    printf ' (wall %s ms)' $(( (end - start) / 1000000 ))
}

stripped_size() {
    cp "$1" "$1.stripped"
    if "$STRIP" "$1.stripped" 2> /dev/null; then size_of "$1.stripped"; else echo "?"; fi
}

# sums symbol sizes of an unstripped binary by category; prints "category bytes" lines, then the 40 largest
attribute() {
    "$NM" -S --size-sort "$1" 2> /dev/null | awk '
        function hex(s,   i, v) {
            v = 0; s = tolower(s)
            for (i = 1; i <= length(s); i++) v = v * 16 + index("0123456789abcdef", substr(s, i, 1)) - 1
            return v
        }
        NF >= 4 && $3 ~ /^[bB]$/ { bss += hex($2); next }
        NF >= 4 {
            size = hex($2); name = $4; cat = "other"
            if (name ~ /Allocator|teavm_alloc/) cat = "allocator"
            else if (name ~ /heapDump|heapdump|HeapDump|heaptrace|teavm_gc_trace/) cat = "heap-dump-trace"
            else if (name ~ /(^|_)GC_|teavm_gc_|MarkQueue|FreeChunk|Relocation|GCInfo|cardTable|Mutator/) cat = "collector"
            else if (name ~ /teavm_initHeap|teavm_virtual|teavm_pageSize|teavm_gc_resize/) cat = "heap-memory"
            else if (name ~ /Reference/) cat = "references"
            else if (name ~ /Exception|teavm_throw|callSite|CallSite|stackTrace|StackTrace/) cat = "exceptions"
            sums[cat] += size; total += size
            print size, cat, name > "/dev/stderr"
        }
        END {
            for (c in sums) printf "%s %d\n", c, sums[c]
            printf "symbols-total %d (code and data in the file)\n", total
            printf "zz-bss %d (zero-filled memory: RAM only, not in the file)\n", bss
        }
    ' 2> "$1.symbols" | sort
    sort -rn "$1.symbols" | awk 'NR <= 40' > "$1.top40"
}

{
    echo "# teavmc no-GC experiment, step A (sizes in bytes)"
    echo
    echo "- date: $(date -u +%Y-%m-%dT%H:%MZ)"
    echo "- host: $(uname -s) $(uname -m)"
    echo "- C compiler: $("$CC" --version | head -1)"
    echo "- flags: $cflags $ldflags"
    echo "- TeaVM: $(cd "$repo" && git log --oneline -1 2> /dev/null || echo unknown)"
    echo
} > "$report"

for program in NoAlloc Hello AllocLoop; do
    dir="$out/$program"
    mkdir -p "$dir"
    java -Xmx"$TEAVM_JVM_MAX" -cp "$fixed" org.teavm.cli.TeaVMRunner "nogcexp.$program" -t c -d "$dir/c" -O 2 \
        --min-heap 4 --max-heap 64 -p "$out/classes" "$fixed" > "$dir/teavm.log" 2>&1 \
        || { echo "TeaVM failed for $program:"; tail -30 "$dir/teavm.log"; exit 1; }

    cp -r "$dir/c" "$dir/c-noroots"
    sed -i 's/^#define TEAVM_GC_ROOT(index, ptr) .*/#define TEAVM_GC_ROOT(index, ptr) ((void) 0)/;
            s/^#define TEAVM_GC_ROOT_RELEASE(index) .*/#define TEAVM_GC_ROOT_RELEASE(index) ((void) 0)/' \
        "$dir/c-noroots/stack.h"
    cp -r "$dir/c" "$dir/c-nobarrier"
    sed -i '/teavm_gc_cardTable)\[offset\] = 0;/d; /intptr_t offset = (intptr_t) ((char\*) object - (char\*) teavm_gc_heapAddress)/d' \
        "$dir/c-nobarrier/core.h"
    cp -r "$dir/c-noroots" "$dir/c-neither"
    cp "$dir/c-nobarrier/core.h" "$dir/c-neither/core.h"

    rootsEdited=$(grep -c '((void) 0)' "$dir/c-noroots/stack.h" || true)
    barrierLeft=$(grep -c 'teavm_gc_cardTable)\[offset\]' "$dir/c-nobarrier/core.h" || true)

    {
        echo "## $program"
        echo
        echo "- edits applied: GC-root macros replaced $rootsEdited (expect 2); barrier stores left $barrierLeft (expect 0)"
    } >> "$report"

    # the size-bound variants are optional (MEASURE_VARIANTS empty skips them); their numbers rarely change
    for variant in c ${MEASURE_VARIANTS-c-noroots c-nobarrier c-neither}; do
        bin="$dir/$program-$variant$exe"
        if "$CC" $cflags -o "$bin" "$dir/$variant/all.c" $ldflags -lm > "$dir/$variant.cc.log" 2>&1; then
            echo "- $variant: $(size_of "$bin") unstripped, $(stripped_size "$bin") stripped" >> "$report"
        else
            echo "- $variant: compile FAILED (see $variant.cc.log)" >> "$report"
            head -20 "$dir/$variant.cc.log"
        fi
    done

    base="$dir/$program-c$exe"
    if [ -f "$base" ]; then
        echo >> "$report"
        echo "Symbol sizes of the unchanged build, by category:" >> "$report"
        echo >> "$report"
        attribute "$base" | sed 's/^/    /' >> "$report"
        echo >> "$report"
        if [ "$program" = AllocLoop ]; then
            echo "Run (unchanged build, 20 rounds): $(run_limited "$base" 20)" >> "$report"
            echo >> "$report"
            echo "Run (unchanged build, 200 rounds): $(run_limited "$base" 200)" >> "$report"
        else
            echo "Run (unchanged build): $(run_limited "$base")" >> "$report"
        fi
        if [ "$program" = NoAlloc ]; then
            for variant in c-noroots c-nobarrier c-neither; do
                [ -f "$dir/$program-$variant$exe" ] \
                    && echo "Run ($variant): $(run_limited "$dir/$program-$variant$exe")" >> "$report"
            done
        fi
        echo >> "$report"
    fi
done

# Step C: Epsilon mode (--gc epsilon: allocate, never collect). Built with a large maximum heap so that AllocLoop
# (about 480 MB allocated in 200 rounds) completes, then once with a small one to show the out-of-memory stop.
teavm_build() { # <program> <dir> <extra teavm options...>
    local program=$1 dir=$2
    shift 2
    mkdir -p "$dir"
    java -Xmx"$TEAVM_JVM_MAX" -cp "$fixed" org.teavm.cli.TeaVMRunner "nogcexp.$program" -t c -d "$dir/c" -O 2 \
        "$@" -p "$out/classes" "$fixed" > "$dir/teavm.log" 2>&1 \
        || { echo "TeaVM failed for $program ($*):"; tail -30 "$dir/teavm.log"; return 1; }
    # EXTRA_C: more C to compile and link with the program (a helper of its own)
    "$CC" $cflags -o "$dir/$program$exe" "$dir/c/all.c" ${EXTRA_C:-} $ldflags -lm > "$dir/cc.log" 2>&1 \
        || { echo "compile failed for $program ($*):"; head -30 "$dir/cc.log"; return 1; }
}

{
    echo "## Epsilon mode (--gc epsilon), step C"
    echo
} >> "$report"
for program in NoAlloc Hello AllocLoop; do
    dir="$out/epsilon-$program"
    if teavm_build "$program" "$dir" --gc epsilon --min-heap 4 --max-heap 1024; then
        bin="$dir/$program$exe"
        {
            echo "### $program"
            echo
            echo "- size: $(size_of "$bin") unstripped, $(stripped_size "$bin") stripped"
            echo "- collector symbols left (from nm, names with GC_ or teavm_gc_): $("$NM" "$bin" 2> /dev/null | grep -c -E '(^|_)GC_|teavm_gc_' || true)"
            echo
            echo "Symbol sizes by category:"
            echo
            attribute "$bin" | sed 's/^/    /'
            echo
        } >> "$report"
        if [ "$program" = AllocLoop ]; then
            echo "Run (20 rounds): $(run_limited "$bin" 20)" >> "$report"
            echo >> "$report"
            echo "Run (200 rounds): $(run_limited "$bin" 200)" >> "$report"
        else
            echo "Run: $(run_limited "$bin")" >> "$report"
        fi
        echo >> "$report"
    else
        echo "- $program: build FAILED in epsilon mode (see $dir)" >> "$report"
    fi
done

dir="$out/epsilon-oom"
if teavm_build AllocLoop "$dir" --gc epsilon --min-heap 4 --max-heap 64; then
    set +e
    timeout "${RUN_LIMIT:-120}" "$dir/AllocLoop$exe" 200 > "$dir/oom.out" 2>&1
    oomCode=$?
    set -e
    oomOut=$(tr '\n' ' ' < "$dir/oom.out")
    {
        echo "### Out of memory in epsilon mode (AllocLoop, 200 rounds, --max-heap 64)"
        echo
        echo "- exit code: $oomCode (expect non-zero)"
        echo "- output: $oomOut"
        echo
    } >> "$report"
fi

# Step B: --gc none must build NoAlloc, Hello and PrintAll (System.out print calls compile to direct writes) and
# refuse the programs that allocate.
{
    echo "## No-GC mode (--gc none): the build check"
    echo
} >> "$report"
for program in NoAlloc NullAbort Hello PrintAll AllocLoop; do
    dir="$out/none-$program"
    mkdir -p "$dir"
    if teavm_build "$program" "$dir" --gc none --min-heap 4 --max-heap 64 > "$dir/build.log" 2>&1; then
        bin="$dir/$program$exe"
        {
            echo "- $program: built, $(size_of "$bin") unstripped, $(stripped_size "$bin") stripped; run: $(run_limited "$bin")"
            echo
            echo "    Symbol sizes by category:"
            attribute "$bin" | sed 's/^/        /'
            echo
            echo "    The generated main:"
            sed -n '/^int main(/,/^}/p' "$dir/c/main.c" | cut -c1-160 | sed 's/^/        /'
        } >> "$report"
    else
        if grep -q "^java\.lang\.\|^Exception in" "$dir/teavm.log"; then
            echo "- $program: COMPILER CRASHED" >> "$report"
            grep -m3 -A3 "java\.lang\." "$dir/teavm.log" | sed "s/^/    /" >> "$report"
        elif [ -s "$dir/cc.log" ]; then
            echo "- $program: C COMPILE FAILED" >> "$report"
            grep -m8 -i "error" "$dir/cc.log" | cut -c1-240 | sed "s/^/    /" >> "$report"
        else
            echo "- $program: refused" >> "$report"
        fi
    fi
    grep 'no-GC' "$dir/teavm.log" | head -20 | sed 's/^/    /' >> "$report" || true
    echo >> "$report"
done

# The strict print path must write the same bytes as PrintStream: PrintAll, normal against none.
{
    echo "## PrintAll: normal and none print the same bytes"
    echo
    if teavm_build PrintAll "$out/print-normal" > /dev/null 2>&1 \
            && teavm_build PrintAll "$out/print-none" --gc none > /dev/null 2>&1; then
        "$out/print-normal/PrintAll$exe" > "$out/print-normal/out.bin" 2>&1 || true
        "$out/print-none/PrintAll$exe" > "$out/print-none/out.bin" 2>&1 || true
        if cmp -s "$out/print-normal/out.bin" "$out/print-none/out.bin"; then
            echo "- same, $(size_of "$out/print-none/out.bin") bytes"
        else
            echo "- DIFFERENT:"
            diff <(od -c "$out/print-normal/out.bin") <(od -c "$out/print-none/out.bin") | head -20 | sed "s/^/    /"
        fi
    else
        echo "- build FAILED"
    fi
    echo
} >> "$report"

# Level 2: threads without a heap beside main, which collects meanwhile (Workers, ten runs), and a program that
# breaks each rule of thread code once (WorkersRefused), which must be refused.
{
    echo "## Threads without a heap (Level 2)"
    echo
    if teavm_build Workers "$out/workers" > /dev/null 2>&1; then
        good=0
        for i in 1 2 3 4 5 6 7 8 9 10; do
            if [ "$(timeout 120 "$out/workers/Workers$exe" 2>&1 | tail -1)" = OK ]; then good=$((good + 1)); fi
        done
        echo "- Workers: $good of 10 runs right; one run: $("$out/workers/Workers$exe" 2>&1 | head -1)"
    else
        echo "- Workers: build FAILED"
        tail -20 "$out/workers/teavm.log" "$out/workers/cc.log" 2> /dev/null | sed "s/^/    /"
    fi
    # atomics over native memory, ten runs; then a control, the same C with every atomic replaced by a plain read and
    # write, which must come out wrong (lost updates, or a handed-off value read before it was written)
    if teavm_build AtomicWorkers "$out/atomics" > /dev/null 2>&1; then
        good=0
        for i in 1 2 3 4 5 6 7 8 9 10; do
            if [ "$(timeout 120 "$out/atomics/AtomicWorkers$exe" 2>&1 | tail -1)" = OK ]; then good=$((good + 1)); fi
        done
        echo "- AtomicWorkers: $good of 10 runs right"
        control="$out/atomics-control"
        rm -rf "$control" && cp -r "$out/atomics/c" "$control"
        echo '#include <stdint.h>' > "$control/plain.h"
        for t in Int:int32_t Long:int64_t; do
            n=${t%:*} c=${t#*:}
            echo "static inline $c plain_get${n}Acquire(void* a) { return *(volatile $c*) a; }"
            echo "static inline void plain_set${n}Release(void* a, $c v) { *(volatile $c*) a = v; }"
            echo "static inline int32_t plain_compareAndSet$n(void* a, $c e, $c v) {" \
                "if (*(volatile $c*) a != e) return 0; *(volatile $c*) a = v; return 1; }"
            echo "static inline $c plain_getAndAdd$n(void* a, $c d) { $c o = *(volatile $c*) a; *(volatile $c*) a = o + d;" \
                "return o; }"
        done >> "$control/plain.h"
        grep -rl 'teavm_atomic_' "$control/classes" | xargs sed -i 's/teavm_atomic_/plain_/g'
        if "$CC" $cflags -include "$control/plain.h" -o "$control/control$exe" "$control/all.c" $ldflags -lm \
                > "$control/cc.log" 2>&1; then
            wrong=0
            for i in 1 2 3; do
                if [ "$(timeout 120 "$control/control$exe" 2>&1 | tail -1)" = MISMATCH ]; then wrong=$((wrong + 1)); fi
            done
            echo "- AtomicWorkers control (plain reads and writes): $wrong of 3 runs wrong, as they must be; one run:" \
                "$(timeout 120 "$control/control$exe" 2>&1 | grep expected | tr '\n' ';')"
        else
            echo "- AtomicWorkers control: compile FAILED"
            head -20 "$control/cc.log" | sed "s/^/    /"
        fi
    else
        echo "- AtomicWorkers: build FAILED"
        tail -20 "$out/atomics/teavm.log" "$out/atomics/cc.log" 2> /dev/null | sed "s/^/    /"
    fi
    if teavm_build WorkersRefused "$out/workers-refused" > /dev/null 2>&1; then
        echo "- WorkersRefused: BUILT, but must be refused"
    else
        echo "- WorkersRefused: refused, $(grep -c "no-GC thread" "$out/workers-refused/teavm.log") messages"
    fi
    echo
} >> "$report"

# C's own threads calling teavmc code (NoGcThreads.Callback, an audio callback's shape): CallbackThreads, ten runs
# while main collects, and CallbacksRefused, each rule broken once, all six must be named (two of the no-GC rules,
# the callback type's signature, three calls that may block in a non-blocking callback)
{
    echo "## Callbacks from C's own threads"
    echo
    helper="-I $here/c $here/c/callback_threads.c"
    if EXTRA_C="$helper" teavm_build CallbackThreads "$out/callbacks" > /dev/null 2>&1; then
        good=0
        for i in 1 2 3 4 5 6 7 8 9 10; do
            if [ "$(timeout 120 "$out/callbacks/CallbackThreads$exe" 2>&1 | tail -1)" = OK ]; then good=$((good + 1)); fi
        done
        echo "- CallbackThreads: $good of 10 runs right; one run: $("$out/callbacks/CallbackThreads$exe" 2>&1 | head -1)"
    else
        echo "- CallbackThreads: build FAILED"
        tail -20 "$out/callbacks/teavm.log" "$out/callbacks/cc.log" 2> /dev/null | sed "s/^/    /"
    fi
    if teavm_build CallbacksRefused "$out/callbacks-refused" > /dev/null 2>&1; then
        echo "- CallbacksRefused: BUILT, but must be refused"
    else
        log="$out/callbacks-refused/teavm.log"
        echo "- CallbacksRefused: refused, $(grep -c -E "no-GC thread|non-blocking callback|cannot call the callback" "$log")" \
            "messages of 6: no-GC $(grep -c "no-GC thread" "$log"), signature $(grep -c "cannot call the callback" "$log")," \
            "may block $(grep -c "non-blocking callback" "$log")"
    fi
    echo
} >> "$report"

echo "report: $report"
cat "$report"
