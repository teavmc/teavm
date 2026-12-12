/*
 *  Copyright 2026 teavmc contributors.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package org.teavm.junit;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import run.endive.compiler.MachineFactoryCompiler;
import run.endive.runtime.ByteArrayMemory;
import run.endive.runtime.HostFunction;
import run.endive.runtime.Instance;
import run.endive.runtime.Machine;
import run.endive.runtime.Store;
import run.endive.runtime.WasmException;
import run.endive.wasi.WasiExitException;
import run.endive.wasi.WasiOptions;
import run.endive.wasi.WasiPreview1;
import run.endive.wasm.Parser;
import run.endive.wasm.WasmModule;

/**
 * teavmc: runs the C test binary, compiled by the configured script to wasm32-wasi as {@code run_test.wasm}, inside
 * this JVM with Endive. A crash of the generated code is a Wasm trap, reported as the test's failure with Endive's
 * stack, and the run is the same on every host. Each run gets a fresh host temp folder as its file system root
 * (relative paths resolve there, as natively in the working directory), with {@code /tmp} inside it, where the test's
 * exception file is written. The last few modules stay parsed and compiled, since TeaVM runs each test in two
 * configurations, one after the other.
 */
class WasmRunStrategy extends CRunStrategy {
    private static final String EXCEPTION_FILE = "teavm-test-exception.txt";
    private static final int CACHED_MODULES = 4;
    private final boolean compiled;
    private final Map<String, Loaded> loaded = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Loaded> eldest) {
            return size() > CACHED_MODULES;
        }
    };

    private record Loaded(WasmModule module, Function<Instance, Machine> machines) {
    }

    WasmRunStrategy(String compilerCommand, String envScript, boolean compiled) {
        super(compilerCommand, null, envScript);
        this.compiled = compiled;
    }

    @Override
    public void runTest(TestRun run) throws IOException {
        var sourcesDir = new File(run.getGroup().getBaseDirectory(), run.getGroup().getFileName());
        try {
            if (!compile(sourcesDir)) {
                throw new RuntimeException("C compiler error");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        synchronized (this) {
            var module = load(new File(sourcesDir, "run_test.wasm"));
            if (!runIn(run, module.module(), module.machines())) {
                // Endive 1.3.0: a Wasm exception (here a longjmp) thrown by compiled code is not caught by a handler
                // in a function too large to compile, which runs interpreted; the interpreter alone gets it right
                System.err.println("teavmc: Endive's compiled code let a longjmp escape an interpreted function; "
                        + "running " + run.getArgument() + " again in Endive's interpreter");
                runIn(run, module.module(), null);
            }
        }
    }

    private boolean runIn(TestRun run, WasmModule module, Function<Instance, Machine> machines) throws IOException {
        var root = Files.createTempDirectory("teavm-wasm-test");
        try {
            Files.createDirectory(root.resolve("tmp"));
            return execute(run, module, machines, root);
        } finally {
            deleteTree(root);
        }
    }

    private Loaded load(File wasm) {
        return loaded.computeIfAbsent(wasm.getPath(), path -> {
            var module = Parser.parse(wasm.toPath());
            return new Loaded(module, compiled ? MachineFactoryCompiler.compile(module) : null);
        });
    }

    /** Returns false, printing nothing, when compiled code let a Wasm exception escape: then run it interpreted. */
    private boolean execute(TestRun run, WasmModule module, Function<Instance, Machine> machines, Path root) {
        var stdout = new ByteArrayOutputStream();
        var stderr = new ByteArrayOutputStream();
        var args = new ArrayList<String>();
        args.add("run_test");
        if (run.getArgument() != null) {
            args.add(run.getArgument());
        }
        var options = WasiOptions.builder()
                .withStdin(new ByteArrayInputStream(new byte[0]))
                .withStdout(stdout)
                .withStderr(stderr)
                .withArguments(args)
                .withEnvironment("TEAVM_TEST_EXCEPTION_FILE", "/tmp/" + EXCEPTION_FILE)
                .withDirectory("/", root)
                .withDirectory("/tmp", root.resolve("tmp"))
                .build();
        var exitCode = 0;
        var retry = false;
        try (var wasi = WasiPreview1.builder().withOptions(options).build()) {
            var store = new Store().addFunction(wasi.toHostFunctions());
            var guard = WasmHeapGuard.isUsedBy(module) ? new WasmHeapGuard() : null;
            if (guard != null) {
                store.addFunction(guard.functions().toArray(new HostFunction[0]));
            }
            var builder = Instance.builder(module).withImportValues(store.toImportValues());
            if (guard != null) {
                builder.withMemoryFactory(limits -> new GuardedMemory(new ByteArrayMemory(limits), guard));
            }
            if (machines != null) {
                builder.withMachineFactory(machines);
            }
            builder.build();
        } catch (WasiExitException e) {
            exitCode = e.exitCode();
        } catch (WasmException e) {
            if (machines != null) {
                retry = true;
                return false;
            }
            // setjmp/longjmp is Wasm exception handling: an uncaught one is a longjmp that no live setjmp took
            throw new RuntimeException("WebAssembly run failed (uncaught Wasm exception, tag " + e.tagIdx()
                    + ", arguments " + Arrays.toString(e.args()) + ": a longjmp that no live setjmp caught)", e);
        } catch (RuntimeException | StackOverflowError e) {
            throw new RuntimeException("WebAssembly run failed (" + e + ")", e);
        } finally {
            if (!retry) {
                print(System.out, stdout);
                print(System.err, stderr);
            }
        }
        if (exitCode != 0) {
            var parsed = parseExceptionFile(root.resolve("tmp").resolve(EXCEPTION_FILE).toFile());
            if (parsed != null) {
                sneakyThrow(parsed);
            }
            throw new RuntimeException("Test failed with exit code " + exitCode);
        }
        return true;
    }

    private static void print(PrintStream target, ByteArrayOutputStream bytes) {
        if (bytes.size() > 0) {
            target.print(bytes.toString(StandardCharsets.UTF_8));
            target.flush();
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        try (var paths = Files.walk(dir)) {
            for (var path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
