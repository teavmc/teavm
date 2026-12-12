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
package org.teavm.interop.jvm;

import static java.lang.foreign.ValueLayout.*;
import static org.teavm.interop.jvm.JvmAddress.value;
import static org.teavm.interop.jvm.Memory.ALL;
import static org.teavm.interop.jvm.Memory.check;
import java.lang.invoke.VarHandle;
import org.teavm.interop.Address;

/**
 * {@code Atomics} on the JVM: the same orders through a {@code VarHandle} on native memory, which also refuses a
 * misaligned address (a fault on ARM in C).
 */
public final class JvmAtomics {
    static final VarHandle INT = JAVA_INT.varHandle();
    static final VarHandle LONG = JAVA_LONG.varHandle();

    private JvmAtomics() {
    }

    public static int getIntAcquire(Address a) {
        return (int) INT.getAcquire(ALL, at(a, 4));
    }

    public static void setIntRelease(Address a, int v) {
        INT.setRelease(ALL, at(a, 4), v);
    }

    public static boolean compareAndSetInt(Address a, int expected, int v) {
        return INT.compareAndSet(ALL, at(a, 4), expected, v);
    }

    public static int getAndAddInt(Address a, int delta) {
        return (int) INT.getAndAdd(ALL, at(a, 4), delta);
    }

    public static long getLongAcquire(Address a) {
        return (long) LONG.getAcquire(ALL, at(a, 8));
    }

    public static void setLongRelease(Address a, long v) {
        LONG.setRelease(ALL, at(a, 8), v);
    }

    public static boolean compareAndSetLong(Address a, long expected, long v) {
        return LONG.compareAndSet(ALL, at(a, 8), expected, v);
    }

    public static long getAndAddLong(Address a, long delta) {
        return (long) LONG.getAndAdd(ALL, at(a, 8), delta);
    }

    static long at(Address a, int width) {
        if (Memory.isHeap(value(a))) {
            throw new UnsupportedOperationException("atomic access to a Java array");
        }
        var address = check(value(a), width, "atomic access");
        if ((address & (width - 1)) != 0) {
            throw new IllegalArgumentException(String.format("atomic access of %d bytes at 0x%x: not aligned to %d",
                    width, address, width));
        }
        return address;
    }
}
