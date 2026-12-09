/*
 *  Copyright 2017 Alexey Andreev.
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
package org.teavm.classlib.java.util.concurrent.atomic;

import java.io.Serializable;

public class TAtomicBoolean implements Serializable {
    private boolean value;

    public TAtomicBoolean(boolean initialValue) {
        value = initialValue;
    }

    public TAtomicBoolean() {
        this(false);
    }

    public final boolean get() {
        return value;
    }

    public final boolean compareAndSet(boolean expect, boolean update) {
        if (value == expect) {
            value = update;
            return true;
        } else {
            return false;
        }
    }

    public boolean weakCompareAndSet(boolean expect, boolean update) {
        return compareAndSet(expect, update);
    }

    public final void set(boolean newValue) {
        value = newValue;
    }

    public final void lazySet(boolean newValue) {
        value = newValue;
    }

    public final boolean getAndSet(boolean newValue) {
        boolean result = value;
        value = newValue;
        return result;
    }

    @Override
    public String toString() {
        return Boolean.toString(value);
    }

    // Real OS threads (C target built with threads enabled): ThreadsTransformer redirects the methods above to the
    // ones below, which use the C11 atomics on the field. Without threads nothing reaches them. Fully qualified
    // names keep the lines above where they were, so a build without threads stays byte-identical.

    private org.teavm.interop.Address valueAddress() {
        return org.teavm.runtime.Threads.fieldAddress(this, "java.util.concurrent.atomic.AtomicBoolean", "value");
    }

    public final boolean getThreaded() {
        return org.teavm.runtime.Threads.loadByte(valueAddress()) != 0;
    }

    public final boolean compareAndSetThreaded(boolean expect, boolean update) {
        return org.teavm.runtime.Threads.casByte(valueAddress(), (byte) (expect ? 1 : 0), (byte) (update ? 1 : 0));
    }

    public boolean weakCompareAndSetThreaded(boolean expect, boolean update) {
        return compareAndSetThreaded(expect, update);
    }

    public final void setThreaded(boolean newValue) {
        org.teavm.runtime.Threads.storeByte(valueAddress(), (byte) (newValue ? 1 : 0));
    }

    public final void lazySetThreaded(boolean newValue) {
        setThreaded(newValue);
    }

    public final boolean getAndSetThreaded(boolean newValue) {
        boolean current;
        do {
            current = getThreaded();
        } while (!compareAndSetThreaded(current, newValue));
        return current;
    }

    public String toStringThreaded() {
        return Boolean.toString(getThreaded());
    }
}
