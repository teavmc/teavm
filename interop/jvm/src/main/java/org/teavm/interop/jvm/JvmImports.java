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
import java.io.File;
import java.lang.foreign.*;
import java.lang.invoke.*;
import java.nio.file.Path;
import java.util.Optional;
import org.teavm.interop.Address;

/**
 * Binds an {@code @Import} method to its C function through the FFM linker (decision D4): the class loader's
 * libraries, then {@code @Import(module = ...)}, then {@code -Dteavmc.jvm.libraries=<paths>}, then the C library.
 * {@code malloc}, {@code calloc}, {@code realloc} and {@code free} also keep {@link Memory}'s blocks (D3).
 */
public final class JvmImports {
    static final MethodHandle TO_SEGMENT, FROM_SEGMENT;

    static {
        try {
            var lookup = MethodHandles.lookup();
            TO_SEGMENT = lookup.findStatic(JvmImports.class, "segment", methodType(MemorySegment.class, Address.class));
            FROM_SEGMENT = lookup.findStatic(JvmImports.class, "address", methodType(Address.class,
                    MemorySegment.class));
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private JvmImports() {
    }

    public static CallSite bootstrap(MethodHandles.Lookup caller, String name, MethodType type, String symbol,
            String library) throws ReflectiveOperationException {
        var target = find(symbol, library).orElseThrow(() -> new UnsatisfiedLinkError("teavmc-jvm: no C function "
                + symbol + " for " + caller.lookupClass().getName() + "." + name));
        var handle = Linker.nativeLinker().downcallHandle(target, descriptor(type));
        for (var i = 0; i < type.parameterCount(); ++i) {
            if (type.parameterType(i) == Address.class) {
                handle = MethodHandles.filterArguments(handle, i, TO_SEGMENT);
            }
        }
        if (type.returnType() == Address.class) {
            handle = MethodHandles.filterReturnValue(handle, FROM_SEGMENT);
        }
        handle = handle.asType(type);
        var keeper = blockKeeper(symbol, type);
        if (keeper != null) {
            handle = MethodHandles.insertArguments(MethodHandles.lookup().findStatic(JvmImports.class, symbol,
                    type.insertParameterTypes(0, MethodHandle.class)), 0, handle);
        }
        return new ConstantCallSite(handle);
    }

    static Optional<MemorySegment> find(String symbol, String library) {
        var found = SymbolLookup.loaderLookup().find(symbol);
        if (found.isEmpty() && !library.isEmpty()) {
            found = SymbolLookup.libraryLookup(library, Arena.global()).find(symbol);
        }
        for (var path : System.getProperty("teavmc.jvm.libraries", "").split(File.pathSeparator)) {
            if (found.isEmpty() && !path.isEmpty()) {
                found = SymbolLookup.libraryLookup(Path.of(path), Arena.global()).find(symbol);
            }
        }
        return found.isPresent() ? found : Linker.nativeLinker().defaultLookup().find(symbol);
    }

    static FunctionDescriptor descriptor(MethodType type) {
        var arguments = new MemoryLayout[type.parameterCount()];
        for (var i = 0; i < arguments.length; ++i) {
            arguments[i] = layout(type.parameterType(i));
        }
        return type.returnType() == void.class ? FunctionDescriptor.ofVoid(arguments)
                : FunctionDescriptor.of(layout(type.returnType()), arguments);
    }

    static MemoryLayout layout(Class<?> type) {
        if (type == Address.class) {
            return ValueLayout.ADDRESS;
        }
        if (type == long.class) {
            return ValueLayout.JAVA_LONG;
        }
        if (type == int.class) {
            return ValueLayout.JAVA_INT;
        }
        if (type == short.class) {
            return ValueLayout.JAVA_SHORT;
        }
        if (type == char.class) {
            return ValueLayout.JAVA_CHAR;
        }
        if (type == byte.class) {
            return ValueLayout.JAVA_BYTE;
        }
        if (type == boolean.class) {
            return ValueLayout.JAVA_BOOLEAN;
        }
        if (type == float.class) {
            return ValueLayout.JAVA_FLOAT;
        }
        if (type == double.class) {
            return ValueLayout.JAVA_DOUBLE;
        }
        throw new IllegalArgumentException("teavmc-jvm: no C type for " + type.getName() + " in an @Import");
    }

    static String blockKeeper(String symbol, MethodType type) {
        var a = Address.class;
        var known = switch (symbol) {
            case "malloc" -> methodType(a, long.class);
            case "calloc" -> methodType(a, long.class, long.class);
            case "realloc" -> methodType(a, a, long.class);
            case "free" -> methodType(void.class, a);
            default -> null;
        };
        return type.equals(known) ? symbol : null;
    }

    static MemorySegment segment(Address a) {
        return MemorySegment.ofAddress(JvmAddress.value(a));
    }

    static Address address(MemorySegment s) {
        return JvmAddress.of(s.address());
    }

    static Address malloc(MethodHandle c, long size) throws Throwable {
        var block = (Address) c.invokeExact(size);
        Memory.register(JvmAddress.value(block), size);
        return block;
    }

    static Address calloc(MethodHandle c, long count, long size) throws Throwable {
        var block = (Address) c.invokeExact(count, size);
        Memory.register(JvmAddress.value(block), count * size);
        return block;
    }

    static Address realloc(MethodHandle c, Address old, long size) throws Throwable {
        Memory.unregister(JvmAddress.value(old));
        var block = (Address) c.invokeExact(old, size);
        Memory.register(JvmAddress.value(block), size);
        return block;
    }

    static void free(MethodHandle c, Address block) throws Throwable {
        Memory.unregister(JvmAddress.value(block));
        c.invokeExact(block);
    }
}
