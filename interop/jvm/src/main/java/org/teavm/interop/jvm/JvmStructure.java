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

import static java.lang.invoke.MethodType.methodType;
import java.lang.invoke.CallSite;
import java.lang.invoke.ConstantCallSite;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;
import org.teavm.interop.Address;
import org.teavm.interop.Structure;

/**
 * {@code Structure} on the JVM (decision D9): an instance is only a typed address. Layout is C's natural alignment,
 * a parent structure embedded first, and every field access of a structure class is rewritten to a memory access.
 */
public final class JvmStructure {
    static final VarHandle VALUE;

    static {
        try {
            VALUE = MethodHandles.lookup().findVarHandle(Structure.class, "jvmValue", long.class);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Structure was not rewritten: run with -javaagent", e);
        }
    }

    record Layout(long size, long alignment, Map<String, Long> offsets) {
    }

    private static final ClassValue<Layout> LAYOUTS = new ClassValue<>() {
        @Override
        protected Layout computeValue(Class<?> type) {
            return layout(type);
        }
    };

    private JvmStructure() {
    }

    static long value(Structure s) {
        return s == null ? 0 : (long) VALUE.get(s);
    }

    static Structure of(Class<?> type, long address) {
        if (address == 0) {
            return null;
        }
        try {
            var constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            var result = (Structure) constructor.newInstance();
            VALUE.set(result, address);
            return result;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot make a " + type.getName(), e);
        }
    }

    private static Layout layout(Class<?> type) {
        for (var annotation : type.getAnnotations()) {
            if (annotation.annotationType().getName().equals("org.teavm.interop.c.Native")) {
                throw new UnsupportedOperationException(type.getName() + " is @Native: its layout is in a C header, "
                        + "which the JVM cannot read (D9)");
            }
        }
        var offsets = new HashMap<String, Long>();
        long size = 0;
        long alignment = 1;
        if (type.getSuperclass() != Structure.class) {
            var parent = LAYOUTS.get(type.getSuperclass());
            offsets.putAll(parent.offsets);
            size = parent.size;
            alignment = parent.alignment;
        }
        for (var field : type.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                var width = width(field.getType());
                size = roundUp(size, width);
                offsets.put(field.getName(), size);
                size += width;
                alignment = Math.max(alignment, width);
            }
        }
        return new Layout(roundUp(size, alignment), alignment, offsets);
    }

    private static long roundUp(long value, long alignment) {
        return (value + alignment - 1) / alignment * alignment;
    }

    private static long width(Class<?> type) {
        if (type == boolean.class || type == byte.class) {
            return 1;
        }
        if (type == short.class || type == char.class) {
            return 2;
        }
        return type == int.class || type == float.class ? 4 : 8;
    }

    public static int sizeOf(Class<?> type) {
        return (int) LAYOUTS.get(type).size;
    }

    public static Structure add(Class<?> type, Structure base, int offset) {
        return of(type, value(base) + (long) sizeOf(type) * offset);
    }

    public static Structure cast(Structure s) {
        return of(Structure.class, value(s));
    }

    public static Address toAddress(Structure s) {
        return JvmAddress.of(value(s));
    }

    /** Stands in for {@code getfield} and {@code putfield}: {@code (S)T} reads, {@code (S,T)void} writes. */
    public static CallSite field(MethodHandles.Lookup caller, String name, MethodType type)
            throws ReflectiveOperationException {
        var owner = type.parameterType(0);
        var offset = LAYOUTS.get(owner).offsets.get(name);
        if (offset == null) {
            throw new IllegalStateException(owner.getName() + " has no structure field " + name);
        }
        var write = type.returnType() == void.class;
        var declared = write ? type.parameterType(1) : type.returnType();
        var lookup = MethodHandles.lookup();
        MethodHandle handle;
        if (write) {
            handle = lookup.findStatic(JvmStructure.class, "put", methodType(void.class, long.class,
                    Structure.class, declared.isPrimitive() ? declared : Object.class));
            handle = MethodHandles.insertArguments(handle, 0, (long) offset);
        } else if (declared.isPrimitive()) {
            handle = lookup.findStatic(JvmStructure.class, "get_" + declared.getName(),
                    methodType(declared, long.class, Structure.class));
            handle = MethodHandles.insertArguments(handle, 0, (long) offset);
        } else {
            handle = lookup.findStatic(JvmStructure.class, "pointer",
                    methodType(Object.class, long.class, Class.class, Structure.class));
            handle = MethodHandles.insertArguments(handle, 0, (long) offset, declared);
        }
        return new ConstantCallSite(handle.asType(type));
    }

    private static Address at(long offset, Structure s) {
        return JvmAddress.of(value(s) + offset);
    }

    static boolean get_boolean(long o, Structure s) {
        return JvmAddress.getByte(at(o, s)) != 0;
    }

    static byte get_byte(long o, Structure s) {
        return JvmAddress.getByte(at(o, s));
    }

    static short get_short(long o, Structure s) {
        return JvmAddress.getShort(at(o, s));
    }

    static char get_char(long o, Structure s) {
        return JvmAddress.getChar(at(o, s));
    }

    static int get_int(long o, Structure s) {
        return JvmAddress.getInt(at(o, s));
    }

    static long get_long(long o, Structure s) {
        return JvmAddress.getLong(at(o, s));
    }

    static float get_float(long o, Structure s) {
        return JvmAddress.getFloat(at(o, s));
    }

    static double get_double(long o, Structure s) {
        return JvmAddress.getDouble(at(o, s));
    }

    static Object pointer(long o, Class<?> declared, Structure s) {
        return JvmCasts.fromPointer(declared, JvmAddress.value(JvmAddress.getAddress(at(o, s))));
    }

    static void put(long o, Structure s, boolean v) {
        JvmAddress.putByte(at(o, s), (byte) (v ? 1 : 0));
    }

    static void put(long o, Structure s, byte v) {
        JvmAddress.putByte(at(o, s), v);
    }

    static void put(long o, Structure s, short v) {
        JvmAddress.putShort(at(o, s), v);
    }

    static void put(long o, Structure s, char v) {
        JvmAddress.putChar(at(o, s), v);
    }

    static void put(long o, Structure s, int v) {
        JvmAddress.putInt(at(o, s), v);
    }

    static void put(long o, Structure s, long v) {
        JvmAddress.putLong(at(o, s), v);
    }

    static void put(long o, Structure s, float v) {
        JvmAddress.putFloat(at(o, s), v);
    }

    static void put(long o, Structure s, double v) {
        JvmAddress.putDouble(at(o, s), v);
    }

    static void put(long o, Structure s, Object v) {
        JvmAddress.putAddress(at(o, s), JvmAddress.of(JvmCasts.pointer(v)));
    }
}
