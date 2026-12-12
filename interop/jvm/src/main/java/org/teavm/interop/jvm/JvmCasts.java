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

import org.teavm.interop.Address;
import org.teavm.interop.Function;
import org.teavm.interop.Structure;

/**
 * {@code checkcast} on the JVM. In C an {@code Address}, a {@code Structure} and a {@code Function} are all one
 * pointer, so a cast between them (through {@code Object}) makes the other kind of object for the same address.
 */
public final class JvmCasts {
    private JvmCasts() {
    }

    public static Object cast(Object value, Class<?> type) {
        if (value == null || type.isInstance(value)
                || !(value instanceof Address || value instanceof Structure || value instanceof Function)) {
            return value;
        }
        return fromPointer(type, pointer(value));
    }

    static long pointer(Object value) {
        return switch (value) {
            case null -> 0;
            case Address a -> JvmAddress.value(a);
            case Structure s -> JvmStructure.value(s);
            case Function f -> JvmFunctions.pointer(f);
            default -> throw new IllegalArgumentException("teavmc-jvm: not a pointer: " + value.getClass().getName());
        };
    }

    static Object fromPointer(Class<?> type, long address) {
        if (type == Address.class) {
            return JvmAddress.of(address);
        }
        if (Structure.class.isAssignableFrom(type)) {
            return JvmStructure.of(type, address);
        }
        if (Function.class.isAssignableFrom(type)) {
            return JvmFunctions.fromPointer(type, address);
        }
        throw new IllegalArgumentException("teavmc-jvm: a pointer cannot become a " + type.getName());
    }
}
