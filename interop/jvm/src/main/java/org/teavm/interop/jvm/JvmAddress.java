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
import static org.teavm.interop.jvm.Memory.ALL;
import static org.teavm.interop.jvm.Memory.check;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import org.teavm.interop.Address;
import org.teavm.interop.Structure;

/**
 * {@code Address} on the JVM: every call on an {@code Address} is rewritten to the static method of the same name
 * here, the receiver first, so a null address behaves as address 0, as in C (decision D2).
 */
public final class JvmAddress {
    static final VarHandle VALUE;

    static {
        try {
            VALUE = MethodHandles.lookup().findVarHandle(Address.class, "jvmValue", long.class);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Address was not rewritten: run with -javaagent", e);
        }
    }

    private JvmAddress() {
    }

    public static long value(Address a) {
        return a == null ? 0 : (long) VALUE.get(a);
    }

    public static Address of(long value) {
        if (value == 0) {
            return null;
        }
        var a = new Address();
        VALUE.set(a, value);
        return a;
    }

    public static boolean same(Object a, Object b) {
        return a == b || a instanceof Address x && b instanceof Address y && value(x) == value(y);
    }

    public static Address add(Address a, int offset) {
        return of(value(a) + offset);
    }

    public static Address add(Address a, long offset) {
        return of(value(a) + offset);
    }

    public static Address add(Address a, Class<?> type, int offset) {
        throw new UnsupportedOperationException("Address.add(Class, int): Structure on the JVM is not built yet (D9)");
    }

    public static boolean isLessThan(Address a, Address b) {
        return Long.compareUnsigned(value(a), value(b)) < 0;
    }

    public static int toInt(Address a) {
        return (int) value(a);
    }

    public static long toLong(Address a) {
        return value(a);
    }

    public static long diff(Address a, Address b) {
        return value(a) - value(b);
    }

    public static Structure toStructure(Address a) {
        throw new UnsupportedOperationException("Address.toStructure: Structure on the JVM is not built yet (D9)");
    }

    public static byte getByte(Address a) {
        return ALL.get(JAVA_BYTE, check(value(a), 1, "read"));
    }

    public static short getShort(Address a) {
        return ALL.get(JAVA_SHORT_UNALIGNED, check(value(a), 2, "read"));
    }

    public static char getChar(Address a) {
        return ALL.get(JAVA_CHAR_UNALIGNED, check(value(a), 2, "read"));
    }

    public static int getInt(Address a) {
        return ALL.get(JAVA_INT_UNALIGNED, check(value(a), 4, "read"));
    }

    public static long getLong(Address a) {
        return ALL.get(JAVA_LONG_UNALIGNED, check(value(a), 8, "read"));
    }

    public static float getFloat(Address a) {
        return ALL.get(JAVA_FLOAT_UNALIGNED, check(value(a), 4, "read"));
    }

    public static double getDouble(Address a) {
        return ALL.get(JAVA_DOUBLE_UNALIGNED, check(value(a), 8, "read"));
    }

    public static Address getAddress(Address a) {
        return of(ALL.get(ADDRESS_UNALIGNED, check(value(a), ADDRESS.byteSize(), "read")).address());
    }

    public static void putByte(Address a, byte v) {
        ALL.set(JAVA_BYTE, check(value(a), 1, "write"), v);
    }

    public static void putShort(Address a, short v) {
        ALL.set(JAVA_SHORT_UNALIGNED, check(value(a), 2, "write"), v);
    }

    public static void putChar(Address a, char v) {
        ALL.set(JAVA_CHAR_UNALIGNED, check(value(a), 2, "write"), v);
    }

    public static void putInt(Address a, int v) {
        ALL.set(JAVA_INT_UNALIGNED, check(value(a), 4, "write"), v);
    }

    public static void putLong(Address a, long v) {
        ALL.set(JAVA_LONG_UNALIGNED, check(value(a), 8, "write"), v);
    }

    public static void putFloat(Address a, float v) {
        ALL.set(JAVA_FLOAT_UNALIGNED, check(value(a), 4, "write"), v);
    }

    public static void putDouble(Address a, double v) {
        ALL.set(JAVA_DOUBLE_UNALIGNED, check(value(a), 8, "write"), v);
    }

    public static void putAddress(Address a, Address v) {
        ALL.set(ADDRESS_UNALIGNED, check(value(a), ADDRESS.byteSize(), "write"),
                MemorySegment.ofAddress(value(v)));
    }

    public static Address fromInt(int value) {
        return of(value);
    }

    public static Address fromLong(long value) {
        return of(value);
    }

    public static Address align(Address a, int alignment) {
        return of((value(a) + alignment - 1) / alignment * alignment);
    }

    public static int sizeOf() {
        return (int) ADDRESS.byteSize();
    }

    public static void fill(Address a, byte value, int count) {
        ALL.asSlice(check(value(a), count, "fill"), count).fill(value);
    }

    public static void fillZero(Address a, int count) {
        fill(a, (byte) 0, count);
    }

    public static void moveMemoryBlock(Address source, Address target, int count) {
        MemorySegment.copy(ALL, check(value(source), count, "read"), ALL,
                check(value(target), count, "write"), count);
    }

    public static void pin(Object object) {
    }

    public static Address ofObject(Object object) {
        throw new UnsupportedOperationException("Address.ofObject has no meaning on the JVM (D11)");
    }
}
