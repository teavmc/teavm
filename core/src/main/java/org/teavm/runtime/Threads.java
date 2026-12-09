/*
 *  Copyright 2026 jarrunner contributors.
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

import org.teavm.backend.c.intrinsic.RuntimeInclude;
import org.teavm.interop.Address;
import org.teavm.interop.Import;
import org.teavm.interop.StaticInit;
import org.teavm.interop.Unmanaged;

/**
 * Bindings to the C runtime of real OS threads ({@code threads.c}), reached only when the C target
 * is built with threads enabled. Methods that may block are managed calls, so that their callers spill
 * every live reference to the shadow stack first; the thread is then safe to collect around.
 */
@StaticInit
public final class Threads {
    public static final int ROOT_COUNT = 2;

    private Threads() {
    }

    @Import(name = "teavm_threads_tlabTop")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native Address tlabTop();

    @Import(name = "teavm_threads_tlabLimit")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native Address tlabLimit();

    @Import(name = "teavm_threads_setTlabTop")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native void setTlabTop(Address top);

    @Import(name = "teavm_threads_setTlab")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native void setTlab(Address top, Address limit);

    @Import(name = "teavm_threads_gcRequested")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native boolean gcRequested();

    @Import(name = "teavm_threads_lockHeap")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native void lockHeap();

    @Import(name = "teavm_threads_unlockHeap")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native void unlockHeap();

    @Import(name = "teavm_threads_stopTheWorld")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native void stopTheWorld();

    @Import(name = "teavm_threads_resumeTheWorld")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native void resumeTheWorld();

    @Import(name = "teavm_threads_first")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native Address first();

    @Import(name = "teavm_threads_next")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native Address next(Address thread);

    @Import(name = "teavm_threads_stackTopOf")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native Address stackTopOf(Address thread);

    @Import(name = "teavm_threads_tlabTopOf")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native Address tlabTopOf(Address thread);

    @Import(name = "teavm_threads_tlabLimitOf")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native Address tlabLimitOf(Address thread);

    @Import(name = "teavm_threads_resetTlabOf")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native void resetTlabOf(Address thread);

    @Import(name = "teavm_threads_rootsOf")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native Address rootsOf(Address thread);

    @Import(name = "teavm_threads_getException")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native Throwable getException();

    @Import(name = "teavm_threads_setException")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native void setException(Throwable exception);

    @Import(name = "teavm_threads_current")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native long current();

    @Import(name = "teavm_threads_currentJavaThread")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native Object currentJavaThread();

    @Import(name = "teavm_threads_signal")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native void signal(long thread);

    @Import(name = "teavm_threads_unlockSync")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native void unlockSync();

    @Import(name = "teavm_threads_nextIdentity")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native int nextIdentity();

    @Import(name = "teavm_threads_nextThreadId")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native long nextThreadId();

    @Import(name = "teavm_threads_casByte")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native boolean casByte(Address address, byte expected, byte value);

    @Import(name = "teavm_threads_loadByte")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native byte loadByte(Address address);

    @Import(name = "teavm_threads_storeByte")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native void storeByte(Address address, byte value);

    @Import(name = "teavm_threads_writeBarrier")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native void writeBarrier(Object object);

    @Import(name = "teavm_threads_casInt")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native boolean casInt(Address address, int expected, int value);

    @Import(name = "teavm_threads_casLong")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native boolean casLong(Address address, long expected, long value);

    @Import(name = "teavm_threads_casPointer")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native boolean casReference(Address address, Object expected, Object value);

    @Import(name = "teavm_threads_loadInt")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native int loadInt(Address address);

    @Import(name = "teavm_threads_loadLong")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native long loadLong(Address address);

    @Import(name = "teavm_threads_loadPointer")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native Object loadReference(Address address);

    @Import(name = "teavm_threads_storeInt")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native void storeInt(Address address, int value);

    @Import(name = "teavm_threads_storeLong")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native void storeLong(Address address, long value);

    @Import(name = "teavm_threads_storePointer")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native void storeReference(Address address, Object value);

    @Import(name = "teavm_threads_getAndAddInt")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native int getAndAddInt(Address address, int delta);

    @Import(name = "teavm_threads_getAndAddLong")
    @RuntimeInclude("threads.h")
    @Unmanaged
    public static native long getAndAddLong(Address address, long delta);

    /**
     * The address of an instance field, for the atomic operations above. Replaced by the C target with
     * {@code &obj->field}; both names must be string literals.
     */
    public static native Address fieldAddress(Object object, String className, String fieldName);

    /** The address of a static field, as {@link #fieldAddress}; both names must be string literals. */
    public static native Address staticFieldAddress(String className, String fieldName);

    @Import(name = "teavm_threads_lockSync")
    @RuntimeInclude("threads.h")
    public static native void lockSync();

    @Import(name = "teavm_threads_waitSync")
    @RuntimeInclude("threads.h")
    public static native boolean waitSync(long timeoutMillis);

    @Import(name = "teavm_threads_start")
    @RuntimeInclude("threads.h")
    public static native long start(Object javaThread, boolean daemon);

    @Import(name = "teavm_threads_yield")
    @RuntimeInclude("threads.h")
    public static native void yieldThread();

    @Import(name = "teavm_threads_poll")
    @RuntimeInclude("threads.h")
    public static native void poll();

    @Import(name = "teavm_threads_safepoint")
    @RuntimeInclude("threads.h")
    public static native void block();

    public static void safepoint() {
        if (gcRequested()) {
            block();
        }
    }
}
