# teavmc: compiles one C test (all.c in the current folder) to wasm32-wasi as run_test.wasm, which WasmRunStrategy
# runs in Endive inside the test JVM. zig is $ZIG or the one on PATH. setjmp works through Wasm exception handling;
# zig's own wasi-libc leaves out its setjmp runtime (rt.c), so it is compiled here from zig's copy of the source.
# Extra flags: $TEAVM_WASM_CFLAGS for the compile, $TEAVM_WASM_LDFLAGS for the link; for example
# TEAVM_WASM_CFLAGS="-fsanitize=undefined -fsanitize-trap=undefined" turns undefined behaviour into a Wasm trap.
set -e
ZIG=${ZIG:-zig}
ZIG_LIB=$("$ZIG" env | sed -n 's/^ *\.lib_dir = "\(.*\)",$/\1/p')
SJLJ="-mexception-handling -mllvm -wasm-enable-sjlj -mllvm -wasm-use-legacy-eh=false"
"$ZIG" cc -target wasm32-wasi -O2 $SJLJ -c -o rt.o "$ZIG_LIB/libc/wasi/libc-top-half/musl/src/setjmp/wasm32/rt.c"
"$ZIG" cc -target wasm32-wasi -O2 $SJLJ -w -I custom-include $TEAVM_WASM_CFLAGS -c -o all.o all.c
"$ZIG" cc -target wasm32-wasi -O2 -o run_test.wasm all.o rt.o -lm -Wl,-z,stack-size=8388608 $TEAVM_WASM_LDFLAGS
