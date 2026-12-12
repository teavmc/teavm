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
import org.teavm.interop.Function;
import org.teavm.interop.Import;

/**
 * teavmc, C backend: operating-system threads that never touch the garbage-collected heap. The program keeps one
 * thread with a heap (the main thread); a thread started here works only with native memory, primitives and
 * structures, so the collector never has to know about it.
 *
 * <p>A thread runs a static method taking one {@link Address}, named through {@link Function#get}:</p>
 *
 * <pre>
 * long t = NoGcThreads.start(Function.get(NoGcThreads.Entry.class, Decoder.class, "run"), frame);
 * NoGcThreads.join(t);
 * </pre>
 *
 * <p>The compiler finds every such method by these calls, with no annotation, and checks all the code it can
 * reach: no allocation, no exception thrown or caught, no {@code synchronized}, no reference to a heap object (not
 * even a string or class literal), no static field written, no static field read unless it is a {@code final}
 * primitive, and no class with a static initializer. That code is compiled without the collector's stack
 * bookkeeping, and the same compiled code serves the main thread when it calls it too. Data reaches the thread
 * through the address: native memory that the program allocates and frees itself.</p>
 */
public final class NoGcThreads {
    private NoGcThreads() {
    }

    /** The type of a thread's method: {@code static void name(Address argument)}. */
    public abstract static class Entry extends Function {
        public abstract void run(Address argument);
    }

    /**
     * The base of a function type for a function that C calls, perhaps from a thread of its own that teavmc never
     * started (an audio device's callback, a library's worker). A subclass declares the C signature as its one
     * abstract method, with primitives, {@link Address}, structures and functions only; the function is named with
     * {@link Function#get} and handed to C as a pointer:
     *
     * <pre>
     * abstract static class DataCallback extends NoGcThreads.Callback {
     *     &#64;NonBlocking
     *     abstract void call(Address device, Address output, Address input, int frames);
     * }
     * AudioOut.open(48000, 2, Function.get(DataCallback.class, Audio.class, "fill"), state);
     * </pre>
     *
     * <p>The compiler checks such a function, and all the code it can reach, as a thread's ({@link NoGcThreads}): it
     * may run on any thread at any time. With {@link NonBlocking} on the abstract method it must not block either.</p>
     */
    public abstract static class Callback extends Function {
    }

    /** Starts an operating-system thread running {@code entry(argument)}; returns a handle for {@link #join}. */
    @Import(name = "teavm_noGcThreadStart")
    public static native long start(Entry entry, Address argument);

    /** Waits until the thread has returned from its method, and releases the handle. */
    @Import(name = "teavm_noGcThreadJoin")
    public static native void join(long handle);

    /** Suspends the calling thread for at least {@code millis} milliseconds. */
    @Import(name = "teavm_noGcThreadSleep")
    public static native void sleep(int millis);
}
