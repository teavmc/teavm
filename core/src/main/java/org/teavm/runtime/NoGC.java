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
package org.teavm.runtime;

import org.teavm.interop.Address;
import org.teavm.interop.Import;
import org.teavm.interop.Unmanaged;

/**
 * teavmc's strict no-GC mode (C backend, {@code --gc none}). Nothing can be allocated, so no exception object can
 * be created: {@code NoGCTransformer} makes the runtime's throw entry points call {@link #abort}, which prints the
 * kind of failed check and stops the program, as Rust does with {@code panic = abort}.
 */
@Unmanaged
public final class NoGC {
    public static final int CLASS_CAST = 0;
    public static final int NULL_POINTER = 1;
    public static final int ARRAY_INDEX = 2;
    public static final int ARITHMETIC = 3;
    public static final int CLASS_OBJECT = 4;

    private NoGC() {
    }

    @Import(name = "teavm_noGcAbort")
    public static native void abort(int kind);

    // System.out and System.err without a heap. NoGCTransformer turns a call such as System.out.println(String)
    // into a call of the method below with the same name and descriptor. They write what PrintStream writes, through
    // the same C function (both streams go to standard output in TeaVM's C backend), without building a string.

    public static void print(String s) {
        writeString(Address.ofObject(s), 0);
    }

    public static void println(String s) {
        writeString(Address.ofObject(s), 1);
    }

    public static void print(char c) {
        writeChar(c, 0);
    }

    public static void println(char c) {
        writeChar(c, 1);
    }

    public static void print(int i) {
        writeLong(i, 0);
    }

    public static void println(int i) {
        writeLong(i, 1);
    }

    public static void print(long l) {
        writeLong(l, 0);
    }

    public static void println(long l) {
        writeLong(l, 1);
    }

    public static void print(boolean b) {
        writeString(Address.ofObject(b ? "true" : "false"), 0);
    }

    public static void println(boolean b) {
        writeString(Address.ofObject(b ? "true" : "false"), 1);
    }

    public static void println() {
        writeChar('\n', 0);
    }

    @Import(name = "teavm_noGcWriteString")
    private static native void writeString(Address string, int newline);

    @Import(name = "teavm_noGcWriteChar")
    private static native void writeChar(char c, int newline);

    @Import(name = "teavm_noGcWriteLong")
    private static native void writeLong(long value, int newline);
}
