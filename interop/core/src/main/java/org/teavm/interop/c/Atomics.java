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
package org.teavm.interop.c;

import org.teavm.interop.Address;
import org.teavm.interop.Import;

/**
 * Atomic access to native memory that threads share ({@link NoGcThreads} and the main thread with them). The address
 * must be aligned to the size of the value. The orders are those of {@code VarHandle}: {@code getAcquire} and
 * {@code setRelease} as named, compare-and-set and get-and-add sequentially consistent. Signed arithmetic wraps.
 * Every one is lock-free on the 64-bit targets teavmc builds for, so a {@link NonBlocking} callback may use them.
 */
public final class Atomics {
    private Atomics() {
    }

    @NonBlocking
    @Import(name = "teavm_atomic_getIntAcquire")
    public static native int getIntAcquire(Address address);

    @NonBlocking
    @Import(name = "teavm_atomic_setIntRelease")
    public static native void setIntRelease(Address address, int value);

    @NonBlocking
    @Import(name = "teavm_atomic_compareAndSetInt")
    public static native boolean compareAndSetInt(Address address, int expected, int value);

    @NonBlocking
    @Import(name = "teavm_atomic_getAndAddInt")
    public static native int getAndAddInt(Address address, int delta);

    @NonBlocking
    @Import(name = "teavm_atomic_getLongAcquire")
    public static native long getLongAcquire(Address address);

    @NonBlocking
    @Import(name = "teavm_atomic_setLongRelease")
    public static native void setLongRelease(Address address, long value);

    @NonBlocking
    @Import(name = "teavm_atomic_compareAndSetLong")
    public static native boolean compareAndSetLong(Address address, long expected, long value);

    @NonBlocking
    @Import(name = "teavm_atomic_getAndAddLong")
    public static native long getAndAddLong(Address address, long delta);
}
