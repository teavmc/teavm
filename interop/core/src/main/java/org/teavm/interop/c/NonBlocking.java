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

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.teavm.interop.Import;

/**
 * teavmc, C backend: a function that never blocks (never waits for a lock, a sleep, a thread or input and output),
 * as Clang's {@code nonblocking} function effect.
 *
 * <p>On the abstract method of a {@link NoGcThreads.Callback} function type it is the C library's contract: every
 * function of this type must not block, such as an audio device's callback, which misses its deadline if it waits.
 * The compiler then refuses, in all the code such a function can reach, every call of an {@link Import} function
 * not declared {@code NonBlocking} itself. Java code needs no declaration: the compiler sees its body.</p>
 *
 * <p>On an {@link Import} it is the author's promise that the C function never blocks; the compiler cannot check
 * C. Never on the call that starts or registers a callback (an audio device's start): such a call may block, and may
 * run the callback before it returns. A spin loop that waits on an atomic is not seen either, nor is work that is
 * merely too slow: measure those.</p>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface NonBlocking {
}
