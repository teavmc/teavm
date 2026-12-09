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
import java.util.function.IntBinaryOperator;
import java.util.function.IntUnaryOperator;

@SuppressWarnings("NonAtomicOperationOnVolatileField")
public class TAtomicInteger extends Number implements Serializable {
    private int value;
    private volatile int version;

    public TAtomicInteger() {
    }

    public TAtomicInteger(int value) {
        this.value = value;
    }

    public final int get() {
        return value;
    }

    public final void set(int newValue) {
        value = newValue;
        version++;
    }

    public final void lazySet(int newValue) {
        value = newValue;
        version++;
    }

    public final int getAndSet(int newValue) {
        int result = value;
        value = newValue;
        version++;
        return result;
    }

    public final boolean compareAndSet(int expect, int update) {
        if (value != expect) {
            return false;
        }
        value = update;
        version++;
        return true;
    }

    public final boolean weakCompareAndSet(int expect, int update) {
        if (value != expect) {
            return false;
        }
        value = update;
        version++;
        return true;
    }

    public final int getAndIncrement() {
        version++;
        return value++;
    }

    public final int getAndDecrement() {
        version++;
        return value--;
    }

    public final int getAndAdd(int delta) {
        version++;
        int result = value;
        value += delta;
        return result;
    }

    public final int incrementAndGet() {
        version++;
        return ++value;
    }

    public final int decrementAndGet() {
        version++;
        return --value;
    }

    public final int addAndGet(int delta) {
        version++;
        value += delta;
        return value;
    }

    public final int getAndUpdate(IntUnaryOperator updateFunction) {
        int expectedVersion;
        int result;
        int newValue;
        do {
            expectedVersion = version;
            result = value;
            newValue = updateFunction.applyAsInt(value);
        } while (expectedVersion != version);
        ++version;
        value = newValue;
        return result;
    }

    public final int updateAndGet(IntUnaryOperator updateFunction) {
        int expectedVersion;
        int newValue;
        do {
            expectedVersion = version;
            newValue = updateFunction.applyAsInt(value);
        } while (expectedVersion != version);
        ++version;
        value = newValue;
        return newValue;
    }

    public final int getAndAccumulate(int x, IntBinaryOperator accumulatorFunction) {
        int expectedVersion;
        int newValue;
        int result;
        do {
            expectedVersion = version;
            result = value;
            newValue = accumulatorFunction.applyAsInt(value, x);
        } while (expectedVersion != version);
        ++version;
        value = newValue;
        return result;
    }

    public final int accumulateAndGet(int x, IntBinaryOperator accumulatorFunction) {
        int expectedVersion;
        int newValue;
        do {
            expectedVersion = version;
            newValue = accumulatorFunction.applyAsInt(value, x);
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
        return value;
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
        return org.teavm.runtime.Threads.fieldAddress(this, "java.util.concurrent.atomic.AtomicInteger", "value");
    }

    public final int getThreaded() {
        return org.teavm.runtime.Threads.loadInt(valueAddress());
    }

    public final void setThreaded(int newValue) {
        org.teavm.runtime.Threads.storeInt(valueAddress(), newValue);
    }

    public final void lazySetThreaded(int newValue) {
        org.teavm.runtime.Threads.storeInt(valueAddress(), newValue);
    }

    public final boolean compareAndSetThreaded(int expect, int update) {
        return org.teavm.runtime.Threads.casInt(valueAddress(), expect, update);
    }

    public final boolean weakCompareAndSetThreaded(int expect, int update) {
        return compareAndSetThreaded(expect, update);
    }

    public final int getAndSetThreaded(int newValue) {
        int current;
        do {
            current = getThreaded();
        } while (!compareAndSetThreaded(current, newValue));
        return current;
    }

    public final int getAndIncrementThreaded() {
        return org.teavm.runtime.Threads.getAndAddInt(valueAddress(), 1);
    }

    public final int getAndDecrementThreaded() {
        return org.teavm.runtime.Threads.getAndAddInt(valueAddress(), -1);
    }

    public final int getAndAddThreaded(int delta) {
        return org.teavm.runtime.Threads.getAndAddInt(valueAddress(), delta);
    }

    public final int incrementAndGetThreaded() {
        return org.teavm.runtime.Threads.getAndAddInt(valueAddress(), 1) + 1;
    }

    public final int decrementAndGetThreaded() {
        return org.teavm.runtime.Threads.getAndAddInt(valueAddress(), -1) - 1;
    }

    public final int addAndGetThreaded(int delta) {
        return org.teavm.runtime.Threads.getAndAddInt(valueAddress(), delta) + delta;
    }

    public final int getAndUpdateThreaded(IntUnaryOperator updateFunction) {
        int previous;
        int next;
        do {
            previous = getThreaded();
            next = updateFunction.applyAsInt(previous);
        } while (!compareAndSetThreaded(previous, next));
        return previous;
    }

    public final int updateAndGetThreaded(IntUnaryOperator updateFunction) {
        int previous;
        int next;
        do {
            previous = getThreaded();
            next = updateFunction.applyAsInt(previous);
        } while (!compareAndSetThreaded(previous, next));
        return next;
    }

    public final int getAndAccumulateThreaded(int x, IntBinaryOperator accumulatorFunction) {
        int previous;
        int next;
        do {
            previous = getThreaded();
            next = accumulatorFunction.applyAsInt(previous, x);
        } while (!compareAndSetThreaded(previous, next));
        return previous;
    }

    public final int accumulateAndGetThreaded(int x, IntBinaryOperator accumulatorFunction) {
        int previous;
        int next;
        do {
            previous = getThreaded();
            next = accumulatorFunction.applyAsInt(previous, x);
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
