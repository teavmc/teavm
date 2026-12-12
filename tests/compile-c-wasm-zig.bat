@echo off
rem teavmc: compiles one C test (all.c in the current folder) to wasm32-wasi as run_test.wasm, for WasmRunStrategy.
rem The same steps as compile-c-wasm-zig.sh; ZIG is the full path of zig.exe, or zig is found on PATH.
setlocal
if "%ZIG%"=="" for /f "delims=" %%i in ('where zig') do if "%ZIG%"=="" set "ZIG=%%i"
for %%i in ("%ZIG%") do set "ZIG_LIB=%%~dpilib"
set SJLJ=-mexception-handling -mllvm -wasm-enable-sjlj -mllvm -wasm-use-legacy-eh=false
"%ZIG%" cc -target wasm32-wasi -O2 %SJLJ% -c -o rt.o "%ZIG_LIB%\libc\wasi\libc-top-half\musl\src\setjmp\wasm32\rt.c" || exit /b 1
"%ZIG%" cc -target wasm32-wasi -O2 %SJLJ% -w -I custom-include %TEAVM_WASM_CFLAGS% -c -o all.o all.c || exit /b 1
"%ZIG%" cc -target wasm32-wasi -O2 -o run_test.wasm all.o rt.o -lm -Wl,-z,stack-size=8388608 %TEAVM_WASM_LDFLAGS% || exit /b 1
