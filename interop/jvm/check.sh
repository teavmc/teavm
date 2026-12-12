#!/usr/bin/env bash
# The first slice of running teavmc code on a plain JVM (PRP 0007), in one command: builds the agent, runs
# nogc-experiment's Workers and AtomicWorkers (Level 2: no-GC threads over native memory, atomics, a misaligned
# atomic stopped with a stack trace) and the colour kernel's own source on the JVM, shows a one-pixel overrun stopped
# with a Java stack trace, then builds the same kernel driver to C and checks that both give the same checksum; and
# NativeCheck (structures, function pointers, Java arrays) must print the same on the JVM and in C.
# usage: check.sh <teavm-cli-all.jar> <out-dir>      env: CC (default clang)
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$here/../.." && pwd)
jar=$1
out=$2
CC=${CC:-clang}
native() { case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) cygpath -w "$1" ;; *) printf '%s' "$1" ;; esac; }
sep=":"; case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) sep=";" ;; esac
rm -rf "$out"
mkdir -p "$out"
out=$(cd "$out" && pwd)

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

bash "$here/build.sh" "$fixed" "$out/agent" > /dev/null
mkdir -p "$out/classes"
javac --release 21 -nowarn -cp "$(native "$fixed")" -d "$(native "$out/classes")" \
    "$(native "$repo/nogc-experiment/src/nogcexp/Workers.java")" \
    "$(native "$repo/nogc-experiment/src/nogcexp/AtomicWorkers.java")" \
    "$(native "$repo/kernel-yuv/teavmc/src/kernelyuv/YuvKernel.java")" \
    "$(native "$repo/kernel-yuv/jvm-agent/YuvOnJvm.java")" \
    "$(native "$repo/tests/src/test/java/org/teavm/jvmnative/NativeCheck.java")"
jvm=(java "-javaagent:$(native "$out/agent/teavmc-interop-jvm.jar")" --enable-native-access=ALL-UNNAMED
    -cp "$(native "$out/classes")$sep$(native "$fixed")")

echo "== Workers on the JVM"
"${jvm[@]}" nogcexp.Workers | tee "$out/workers-jvm.txt"
echo "== AtomicWorkers on the JVM, then with a misaligned atomic (expected to stop with a stack trace)"
"${jvm[@]}" nogcexp.AtomicWorkers | tee "$out/atomics-jvm.txt"
"${jvm[@]}" nogcexp.AtomicWorkers misaligned > "$out/misaligned-jvm.txt" 2>&1 || true
head -3 "$out/misaligned-jvm.txt"
echo "== the kernel's source on the JVM"
"${jvm[@]}" YuvOnJvm | tee "$out/kernel-jvm.txt"
echo "== the same with a one-pixel overrun (expected to stop with a stack trace)"
"${jvm[@]}" YuvOnJvm overrun > "$out/overrun-jvm.txt" 2>&1 || true
head -4 "$out/overrun-jvm.txt"

echo "== the same driver compiled to C"
java -Xmx768m -cp "$(native "$fixed")" org.teavm.cli.TeaVMRunner YuvOnJvm -t c -d "$(native "$out/c")" -O 2 \
    -p "$(native "$out/classes")" "$(native "$fixed")" > "$out/teavm.log" 2>&1
"$CC" -O2 -w -o "$out/kernel-c" "$out/c/all.c" -lm
"$out/kernel-c" | tee "$out/kernel-c.txt"
echo "== the C build with the same overrun"
code=0
"$out/kernel-c" overrun > "$out/overrun-c.txt" 2>&1 || code=$?
echo "exit $code: $(head -c 300 "$out/overrun-c.txt")"

echo "== structures, callbacks and Java arrays, on the JVM and in C"
"${jvm[@]}" org.teavm.jvmnative.NativeCheck | tr -d '\r' | tee "$out/native-jvm.txt"
"${jvm[@]}" org.teavm.jvmnative.NativeCheck overrun > "$out/native-overrun.txt" 2>&1 || true
head -2 "$out/native-overrun.txt"
"${jvm[@]}" org.teavm.jvmnative.NativeCheck throw > "$out/native-throw.txt" 2>&1 || true
head -3 "$out/native-throw.txt"
java -Xmx768m -cp "$(native "$fixed")" org.teavm.cli.TeaVMRunner org.teavm.jvmnative.NativeCheck -t c \
    -d "$(native "$out/native-c")" -O 2 -p "$(native "$out/classes")" "$(native "$fixed")" > "$out/teavm-native.log" 2>&1
# gcc 14 and later refuse mismatched pointer types; -w would hide them
"$CC" -O2 -w -Werror=incompatible-pointer-types -Werror=incompatible-function-pointer-types -o "$out/native-c-run" "$out/native-c/all.c" -lm
"$out/native-c-run" | tr -d '\r' > "$out/native-c.txt"
diff "$out/native-jvm.txt" "$out/native-c.txt"

jvmsum=$(grep -o 'checksum=[0-9a-f]*' "$out/kernel-jvm.txt")
csum=$(grep -o 'checksum=[0-9a-f]*' "$out/kernel-c.txt")
grep -q '^OK$' "$out/workers-jvm.txt" && grep -q '^OK$' "$out/atomics-jvm.txt" \
    && grep -q 'AtomicWorkers.java' "$out/misaligned-jvm.txt" \
    && grep -q 'YuvKernel.java' "$out/overrun-jvm.txt" && [ "$jvmsum" = "$csum" ] \
    && grep -q 'NativeCheck.java' "$out/native-overrun.txt" && grep -q 'thrown in a callback' "$out/native-throw.txt" \
    && echo "PASS: Workers and AtomicWorkers OK on the JVM, misaligned atomic caught, kernel $jvmsum on the JVM" \
        "and in C, overrun caught on the JVM, structures and callbacks the same on both" \
    || { echo "FAIL"; exit 1; }
