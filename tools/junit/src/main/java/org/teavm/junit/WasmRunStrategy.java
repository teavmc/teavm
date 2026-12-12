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
import java.util.Comparator;
import java.util.function.Function;
import run.endive.compiler.MachineFactoryCompiler;
import run.endive.runtime.Instance;
import run.endive.runtime.Machine;
import run.endive.runtime.Store;
import run.endive.wasi.WasiExitException;
import run.endive.wasi.WasiOptions;
import run.endive.wasi.WasiPreview1;
import run.endive.wasm.Parser;
import run.endive.wasm.WasmModule;

/**
 * teavmc: runs the C test binary, compiled by the configured script to wasm32-wasi as {@code run_test.wasm}, inside
 * this JVM with Endive. A crash of the generated code is a Wasm trap, reported as the test's failure with Endive's
 * stack, and the run is the same on every host. The guest sees one host temp folder as {@code /tmp}; the test's
 * exception file is written there.
 */
class WasmRunStrategy extends CRunStrategy {
    private static final String GUEST_TMP = "/tmp";
    private static final String EXCEPTION_FILE = "teavm-test-exception.txt";
    private final boolean compiled;
    private String loadedPath;
    private WasmModule loadedModule;
    private Function<Instance, Machine> loadedMachines;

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
            load(new File(sourcesDir, "run_test.wasm"));
            var shared = Files.createTempDirectory("teavm-wasm-test");
            try {
                execute(run, shared);
            } finally {
                deleteTree(shared);
            }
        }
    }

    private void load(File wasm) {
        if (wasm.getPath().equals(loadedPath)) {
            return;
        }
        loadedPath = null;
        loadedModule = Parser.parse(wasm.toPath());
        loadedMachines = compiled ? MachineFactoryCompiler.compile(loadedModule) : null;
        loadedPath = wasm.getPath();
    }

    private void execute(TestRun run, Path shared) {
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
                .withEnvironment("TEAVM_TEST_EXCEPTION_FILE", GUEST_TMP + "/" + EXCEPTION_FILE)
                .withDirectory(GUEST_TMP, shared)
                .build();
        var exitCode = 0;
        try (var wasi = WasiPreview1.builder().withOptions(options).build()) {
            var store = new Store().addFunction(wasi.toHostFunctions());
            var builder = Instance.builder(loadedModule).withImportValues(store.toImportValues());
            if (loadedMachines != null) {
                builder.withMachineFactory(loadedMachines);
            }
            builder.build();
        } catch (WasiExitException e) {
            exitCode = e.exitCode();
        } catch (RuntimeException | StackOverflowError e) {
            throw new RuntimeException("WebAssembly run failed (" + e + ")", e);
        } finally {
            print(System.out, stdout);
            print(System.err, stderr);
        }
        if (exitCode != 0) {
            var parsed = parseExceptionFile(shared.resolve(EXCEPTION_FILE).toFile());
            if (parsed != null) {
                sneakyThrow(parsed);
            }
            throw new RuntimeException("Test failed with exit code " + exitCode);
        }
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
