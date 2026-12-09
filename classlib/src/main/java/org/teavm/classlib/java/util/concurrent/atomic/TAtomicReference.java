/*
 *  Copyright 2020 Alexey Andreev.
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
import java.util.function.BinaryOperator;
import java.util.function.UnaryOperator;

@SuppressWarnings("NonAtomicOperationOnVolatileField")
public class TAtomicReference<V> implements Serializable {
    private V value;
    private volatile int version;

    public TAtomicReference() {
    }

    public TAtomicReference(V value) {
        this.value = value;
    }

    public final V get() {
        return value;
    }

    public final void set(V newValue) {
        value = newValue;
        version++;
    }

    public final void lazySet(V newValue) {
        value = newValue;
        version++;
    }

    public final V getAndSet(V newValue) {
        V result = value;
        value = newValue;
        version++;
        return result;
    }

    public final boolean compareAndSet(V expect, V update) {
        if (value != expect) {
            return false;
        }
        value = update;
        version++;
        return true;
    }

    public final boolean weakCompareAndSet(V expect, V update) {
        if (value != expect) {
            return false;
        }
        value = update;
        version++;
        return true;
    }

    public final V getAndUpdate(UnaryOperator<V> updateFunction) {
        int expectedVersion;
        V result;
        V newValue;
        do {
            expectedVersion = version;
            result = value;
            newValue = updateFunction.apply(value);
        } while (expectedVersion != version);
        ++version;
        value = newValue;
        return result;
    }

    public final V updateAndGet(UnaryOperator<V> updateFunction) {
        int expectedVersion;
        V newValue;
        do {
            expectedVersion = version;
            newValue = updateFunction.apply(value);
        } while (expectedVersion != version);
        ++version;
        value = newValue;
        return newValue;
    }

    public final V getAndAccumulate(V x, BinaryOperator<V> accumulatorFunction) {
        int expectedVersion;
        V newValue;
        V result;
        do {
            expectedVersion = version;
            result = value;
            newValue = accumulatorFunction.apply(value, x);
        } while (expectedVersion != version);
        ++version;
        value = newValue;
        return result;
    }

    public final V accumulateAndGet(V x, BinaryOperator<V> accumulatorFunction) {
        int expectedVersion;
        V newValue;
        do {
            expectedVersion = version;
            newValue = accumulatorFunction.apply(value, x);
        } while (expectedVersion != version);
        ++version;
        value = newValue;
        return newValue;
    }

    @Override
    public String toString() {
        return String.valueOf(value);
    }

    public final V getPlain() {
        return value;
    }

    public final void setPlain(V value) {
        this.value = value;
    }

    public final V getOpaque() {
        return value;
    }

    public final void setOpaque(V value) {
        this.value = value;
    }

    public final V getAcquire() {
        return value;
    }

    public final void setRelease(V value) {
        this.value = value;
    }

    public final V compareAndExchange(V expectedValue, V newValue) {
        if (value == expectedValue) {
            value = newValue;
            return expectedValue;
        } else {
            return value;
        }
    }

    // Real OS threads (C target built with threads enabled): ThreadsTransformer redirects the methods above to the
    // ones below, which use the C11 atomics on the field and mark the card table after every store. Without threads
    // nothing reaches them. Fully qualified names keep the lines above where they were, so a build without threads
    // stays byte-identical.

    private org.teavm.interop.Address valueAddress() {
        return org.teavm.runtime.Threads.fieldAddress(this, "java.util.concurrent.atomic.AtomicReference", "value");
    }

    @SuppressWarnings("unchecked")
    public final V getThreaded() {
        return (V) org.teavm.runtime.Threads.loadReference(valueAddress());
    }

    public final void setThreaded(V newValue) {
        org.teavm.runtime.Threads.storeReference(valueAddress(), newValue);
        org.teavm.runtime.Threads.writeBarrier(this);
    }

    public final void lazySetThreaded(V newValue) {
        setThreaded(newValue);
    }

    public final boolean compareAndSetThreaded(V expect, V update) {
        if (org.teavm.runtime.Threads.casReference(valueAddress(), expect, update)) {
            org.teavm.runtime.Threads.writeBarrier(this);
            return true;
        }
        return false;
    }

    public final boolean weakCompareAndSetThreaded(V expect, V update) {
        return compareAndSetThreaded(expect, update);
    }

    public final V getAndSetThreaded(V newValue) {
        V current;
        do {
            current = getThreaded();
        } while (!compareAndSetThreaded(current, newValue));
        return current;
    }

    public final V getAndUpdateThreaded(UnaryOperator<V> updateFunction) {
        V previous;
        V next;
        do {
            previous = getThreaded();
            next = updateFunction.apply(previous);
        } while (!compareAndSetThreaded(previous, next));
        return previous;
    }

    public final V updateAndGetThreaded(UnaryOperator<V> updateFunction) {
        V previous;
        V next;
        do {
            previous = getThreaded();
            next = updateFunction.apply(previous);
        } while (!compareAndSetThreaded(previous, next));
        return next;
    }

    public final V getAndAccumulateThreaded(V x, BinaryOperator<V> accumulatorFunction) {
        V previous;
        V next;
        do {
            previous = getThreaded();
            next = accumulatorFunction.apply(previous, x);
        } while (!compareAndSetThreaded(previous, next));
        return previous;
    }

    public final V accumulateAndGetThreaded(V x, BinaryOperator<V> accumulatorFunction) {
        V previous;
        V next;
        do {
            previous = getThreaded();
            next = accumulatorFunction.apply(previous, x);
        } while (!compareAndSetThreaded(previous, next));
        return next;
    }

    public String toStringThreaded() {
        return String.valueOf(getThreaded());
    }

    public final V getPlainThreaded() {
        return getThreaded();
    }

    public final void setPlainThreaded(V value) {
        setThreaded(value);
    }

    public final V getOpaqueThreaded() {
        return getThreaded();
    }

    public final void setOpaqueThreaded(V value) {
        setThreaded(value);
    }

    public final V getAcquireThreaded() {
        return getThreaded();
    }

    public final void setReleaseThreaded(V value) {
        setThreaded(value);
    }

    public final V compareAndExchangeThreaded(V expectedValue, V newValue) {
        while (true) {
            V current = getThreaded();
            if (current != expectedValue) {
                return current;
            }
            if (compareAndSetThreaded(expectedValue, newValue)) {
                return expectedValue;
            }
        }
    }
}
