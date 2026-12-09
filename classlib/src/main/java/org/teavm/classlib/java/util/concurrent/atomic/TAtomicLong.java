/*
 *  Copyright 2018 Alexey Andreev.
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
import java.util.function.LongBinaryOperator;
import java.util.function.LongUnaryOperator;

@SuppressWarnings("NonAtomicOperationOnVolatileField")
public class TAtomicLong extends Number implements Serializable {
    private long value;
    private volatile int version;

    public TAtomicLong() {
    }

    public TAtomicLong(long value) {
        this.value = value;
    }

    public final long get() {
        return value;
    }

    public final void set(long newValue) {
        value = newValue;
        version++;
    }

    public final void lazySet(long newValue) {
        value = newValue;
        version++;
    }

    public final long getAndSet(long newValue) {
        long result = value;
        value = newValue;
        version++;
        return result;
    }

    public final boolean compareAndSet(long expect, long update) {
        if (value != expect) {
            return false;
        }
        value = update;
        version++;
        return true;
    }

    public final boolean weakCompareAndSet(long expect, long update) {
        if (value != expect) {
            return false;
        }
        value = update;
        version++;
        return true;
    }

    public final long getAndIncrement() {
        version++;
        return value++;
    }

    public final long getAndDecrement() {
        version++;
        return value--;
    }

    public final long getAndAdd(long delta) {
        version++;
        long result = value;
        value += delta;
        return result;
    }

    public final long incrementAndGet() {
        version++;
        return ++value;
    }

    public final long decrementAndGet() {
        version++;
        return --value;
    }

    public final long addAndGet(long delta) {
        version++;
        value += delta;
        return value;
    }

    public final long getAndUpdate(LongUnaryOperator updateFunction) {
        int expectedVersion;
        long result;
        long newValue;
        do {
            expectedVersion = version;
            result = value;
            newValue = updateFunction.applyAsLong(value);
        } while (expectedVersion != version);
        ++version;
        value = newValue;
        return result;
    }

    public final long updateAndGet(LongUnaryOperator updateFunction) {
        int expectedVersion;
        long newValue;
        do {
            expectedVersion = version;
            newValue = updateFunction.applyAsLong(value);
        } while (expectedVersion != version);
        ++version;
        value = newValue;
        return newValue;
    }

    public final long getAndAccumulate(long x, LongBinaryOperator accumulatorFunction) {
        int expectedVersion;
        long newValue;
        long result;
        do {
            expectedVersion = version;
            result = value;
            newValue = accumulatorFunction.applyAsLong(value, x);
        } while (expectedVersion != version);
        ++version;
        value = newValue;
        return result;
    }

    public final long accumulateAndGet(long x, LongBinaryOperator accumulatorFunction) {
        int expectedVersion;
        long newValue;
        do {
            expectedVersion = version;
            newValue = accumulatorFunction.applyAsLong(value, x);
        } while (expectedVersion != version);
        ++version;
        value = newValue;
        return newValue;
    }

    @Override
    public String toString() {
        return String.valueOf(value);
    }

    @Override
    public int intValue() {
        return (int) value;
    }

    @Override
    public long longValue() {
        return value;
    }

    @Override
    public float floatValue() {
        return value;
    }

    @Override
    public double doubleValue() {
        return value;
    }

    // Real OS threads (C target built with threads enabled): ThreadsTransformer redirects the methods above to the
    // ones below, which use the C11 atomics on the field. Without threads nothing reaches them. Fully qualified
    // names keep the lines above where they were, so a build without threads stays byte-identical.

    private org.teavm.interop.Address valueAddress() {
        return org.teavm.runtime.Threads.fieldAddress(this, "java.util.concurrent.atomic.AtomicLong", "value");
    }

    public final long getThreaded() {
        return org.teavm.runtime.Threads.loadLong(valueAddress());
    }

    public final void setThreaded(long newValue) {
        org.teavm.runtime.Threads.storeLong(valueAddress(), newValue);
    }

    public final void lazySetThreaded(long newValue) {
        org.teavm.runtime.Threads.storeLong(valueAddress(), newValue);
    }

    public final boolean compareAndSetThreaded(long expect, long update) {
        return org.teavm.runtime.Threads.casLong(valueAddress(), expect, update);
    }

    public final boolean weakCompareAndSetThreaded(long expect, long update) {
        return compareAndSetThreaded(expect, update);
    }

    public final long getAndSetThreaded(long newValue) {
        long current;
        do {
            current = getThreaded();
        } while (!compareAndSetThreaded(current, newValue));
        return current;
    }

    public final long getAndIncrementThreaded() {
        return org.teavm.runtime.Threads.getAndAddLong(valueAddress(), 1L);
    }

    public final long getAndDecrementThreaded() {
        return org.teavm.runtime.Threads.getAndAddLong(valueAddress(), -1L);
    }

    public final long getAndAddThreaded(long delta) {
        return org.teavm.runtime.Threads.getAndAddLong(valueAddress(), delta);
    }

    public final long incrementAndGetThreaded() {
        return org.teavm.runtime.Threads.getAndAddLong(valueAddress(), 1L) + 1L;
    }

    public final long decrementAndGetThreaded() {
        return org.teavm.runtime.Threads.getAndAddLong(valueAddress(), -1L) - 1L;
    }

    public final long addAndGetThreaded(long delta) {
        return org.teavm.runtime.Threads.getAndAddLong(valueAddress(), delta) + delta;
    }

    public final long getAndUpdateThreaded(LongUnaryOperator updateFunction) {
        long previous;
        long next;
        do {
            previous = getThreaded();
            next = updateFunction.applyAsLong(previous);
        } while (!compareAndSetThreaded(previous, next));
        return previous;
    }

    public final long updateAndGetThreaded(LongUnaryOperator updateFunction) {
        long previous;
        long next;
        do {
            previous = getThreaded();
            next = updateFunction.applyAsLong(previous);
        } while (!compareAndSetThreaded(previous, next));
        return next;
    }

    public final long getAndAccumulateThreaded(long x, LongBinaryOperator accumulatorFunction) {
        long previous;
        long next;
        do {
            previous = getThreaded();
            next = accumulatorFunction.applyAsLong(previous, x);
        } while (!compareAndSetThreaded(previous, next));
        return previous;
    }

    public final long accumulateAndGetThreaded(long x, LongBinaryOperator accumulatorFunction) {
        long previous;
        long next;
        do {
            previous = getThreaded();
            next = accumulatorFunction.applyAsLong(previous, x);
        } while (!compareAndSetThreaded(previous, next));
        return next;
    }

    public String toStringThreaded() {
        return String.valueOf(getThreaded());
    }

    public int intValueThreaded() {
        return (int) getThreaded();
    }

    public long longValueThreaded() {
        return getThreaded();
    }

    public float floatValueThreaded() {
        return getThreaded();
    }

    public double doubleValueThreaded() {
        return getThreaded();
    }
}
