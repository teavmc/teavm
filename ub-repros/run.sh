#!/bin/bash
# teavmc: the reproducers of TeaVM issues #1411 and #1422 (signed overflow in the generated C), built with gcc and
# clang at -O2 WITHOUT -fwrapv, each output compared with the same program on the JVM.
# usage: run.sh <teavm-cli-all.jar> <repository the jar was built from> <out-dir>
# Writes <out-dir>/report.md; exits 1 when any native output differs from the JVM's.
set -u
jar=$1
repo=$(cd "$2" && pwd)
out=$3
here=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$out"
out=$(cd "$out" && pwd)
report="$out/report.md"

# The CLI's shadow jar keeps only the first META-INF/services/org.teavm.vm.spi.TeaVMPlugin it meets; merge the
# four modules' registrations into a copy, or TeaVM starts without its platform plugins (as nogc-experiment does).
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

javac --release 21 -nowarn -d "$out/classes" "$here"/src/ubrepro/*.java || exit 1

{
    echo "# TeaVM issues #1411 and #1422 at -O2 without -fwrapv"
    echo
    echo "- TeaVM: $(git -C "$repo" log -1 --format='%h %s')"
    echo "- gcc: $(gcc --version | head -1)"
    echo "- clang: $(clang --version | head -1)"
    echo
} > "$report"

status=0
for program in BitCount DoubleToString; do
    dir="$out/$program"
    mkdir -p "$dir"
    java -cp "$out/classes" "ubrepro.$program" > "$dir/jvm.out" 2>&1
    echo "## $program" >> "$report"
    echo >> "$report"
    if ! java -Xmx1g -cp "$fixed" org.teavm.cli.TeaVMRunner "ubrepro.$program" -t c -d "$dir/c" -O 2 \
            -p "$out/classes" "$fixed" > "$dir/teavm.log" 2>&1 || grep -q '^ERROR' "$dir/teavm.log"; then
        echo "- TeaVM failed:" >> "$report"
        echo '```' >> "$report"
        grep -A3 '^ERROR' "$dir/teavm.log" | head -20 >> "$report"
        echo '```' >> "$report"
        echo >> "$report"
        status=1
        continue
    fi
    for cc in gcc clang; do
        for opt in -O0 -O2; do
            bin="$dir/$program-$cc$opt"
            # all.c includes every generated file; flags as in TeaVM's own C tests (no -fwrapv), plus -pthread for
            # teavmc's no-GC threads
            if ! (cd "$dir/c" && $cc -std=c11 $opt -w all.c -o "$bin" -pthread -lm -lrt) > "$bin.cc.log" 2>&1; then
                echo "- $cc $opt: compile failed" >> "$report"
                status=1
                continue
            fi
            timeout 60 "$bin" > "$bin.out" 2>&1
            code=$?
            if cmp -s "$dir/jvm.out" "$bin.out"; then
                echo "- $cc $opt: same as the JVM" >> "$report"
            else
                echo "- $cc $opt: DIFFERS from the JVM (exit $code)" >> "$report"
                echo '```' >> "$report"
                diff "$dir/jvm.out" "$bin.out" | head -20 >> "$report"
                echo '```' >> "$report"
                [ "$opt" = -O2 ] && status=1
            fi
        done
    done
    echo >> "$report"
done
cat "$report"
exit $status
