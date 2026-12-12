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
package nogcexp;

import org.teavm.interop.Address;
import org.teavm.interop.Function;
import org.teavm.interop.Import;
import org.teavm.interop.c.Include;
import org.teavm.interop.c.NoGcThreads;
import org.teavm.interop.c.NonBlocking;

/**
 * Callbacks that C calls from its own threads, breaking each rule once; the build must fail and name all six:
 * an allocation and a string literal (no heap on that thread), a callback type that takes a Java object, and three
 * calls that may block inside a non-blocking callback (a sleep two calls deep, a C function not declared
 * {@code @NonBlocking}, and a call through a function pointer whose type is not). {@code plain} may block: its type
 * is not non-blocking, so its own sleep is not reported.
 */
public final class CallbacksRefused {
    private CallbacksRefused() {
    }

    abstract static class Tick extends NoGcThreads.Callback {
        @NonBlocking
        abstract void call(Address data, Plain next);
    }

    abstract static class Plain extends NoGcThreads.Callback {
        abstract void call(Address data);
    }

    abstract static class Named extends NoGcThreads.Callback {
        abstract void call(String name);
    }

    @Import(name = "getchar")
    @Include("stdio.h")
    static native int getchar();

    public static void main(String[] args) {
        var tick = Function.get(Tick.class, CallbacksRefused.class, "tick");
        var plain = Function.get(Plain.class, CallbacksRefused.class, "plain");
        var named = Function.get(Named.class, CallbacksRefused.class, "named");
        System.out.println(Function.isNull(tick) || Function.isNull(plain) || Function.isNull(named));
    }

    static void tick(Address data, Plain next) {
        var buffer = new int[16];
        var name = "tick";
        rest();
        data.putInt(getchar() + buffer.length + name.length());
        next.call(data);
    }

    static void plain(Address data) {
        rest();
    }

    static void named(String name) {
    }

    static void rest() {
        NoGcThreads.sleep(1);
    }
}
