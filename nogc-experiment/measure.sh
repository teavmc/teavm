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

cflags="-O2 -fwrapv -ffunction-sections -fdata-sections -Wno-everything"
ldflags="-Wl,--gc-sections"

size_of() { wc -c < "$1" | tr -d ' '; }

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
        END { for (c in sums) printf "%s %d\n", c, sums[c]; printf "symbols-total %d\n", total }
    ' 2> "$1.symbols" | sort
    sort -rn "$1.symbols" | head -40 > "$1.top40"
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

    for variant in c c-noroots c-nobarrier c-neither; do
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
            echo "Run (unchanged build): $("$base" 200 2>&1 | tr '\n' ' ')" >> "$report"
        else
            echo "Run (unchanged build): $("$base" 2>&1 | tr '\n' ' ')" >> "$report"
        fi
        if [ "$program" = NoAlloc ]; then
            for variant in c-noroots c-nobarrier c-neither; do
                [ -f "$dir/$program-$variant$exe" ] \
                    && echo "Run ($variant): $("$dir/$program-$variant$exe" 2>&1 | tr '\n' ' ')" >> "$report"
            done
        fi
        echo >> "$report"
    fi
done

echo "report: $report"
cat "$report"
