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
import org.teavm.interop.Function;
import org.teavm.interop.Structure;

/**
 * Binds an {@code @Import} method to its C function through the FFM linker (decision D4): the class loader's
 * libraries, then {@code @Import(module = ...)}, then {@code -Dteavmc.jvm.libraries=<paths>}, then the C library.
 * {@code malloc}, {@code calloc}, {@code realloc} and {@code free} also keep {@link Memory}'s blocks (D3). A call with
 * an argument over a Java array ({@code Address.ofData}, or the array itself) is made as a critical downcall (D10).
 */
public final class JvmImports {
    private static final MethodHandles.Lookup LOOKUP = MethodHandles.lookup();

    private JvmImports() {
    }

    public static CallSite bootstrap(MethodHandles.Lookup caller, String name, MethodType type, String symbol,
            String library) throws ReflectiveOperationException {
        var target = find(symbol, library).orElseThrow(() -> new UnsatisfiedLinkError("teavmc-jvm: no C function "
                + symbol + " for " + caller.lookupClass().getName() + "." + name));
        var handle = downcall(target, type);
        if (blockKeeper(symbol, type) != null) {
            handle = MethodHandles.insertArguments(LOOKUP.findStatic(JvmImports.class, symbol,
                    type.insertParameterTypes(0, MethodHandle.class)), 0, handle);
        }
        return new ConstantCallSite(handle);
    }

    /** A handle of the Java type {@code type} that calls the C function at {@code target}. */
    static MethodHandle downcall(MemorySegment target, MethodType type) throws ReflectiveOperationException {
        var descriptor = descriptor(type);
        var handle = adapt(Linker.nativeLinker().downcallHandle(target, descriptor), type);
        if (type.parameterList().stream().anyMatch(p -> !p.isPrimitive())) {
            var critical = adapt(Linker.nativeLinker().downcallHandle(target, descriptor,
                    Linker.Option.critical(true)), type);
            var test = LOOKUP.findStatic(JvmImports.class, "anyHeap", methodType(boolean.class, Object[].class))
                    .asCollector(Object[].class, type.parameterCount())
                    .asType(type.changeReturnType(boolean.class));
            handle = MethodHandles.guardWithTest(test, critical, handle);
        }
        // whatever a callback threw during the call comes out of it
        var rethrow = LOOKUP.findStatic(JvmImports.class, "rethrow", methodType(void.class));
        if (type.returnType() != void.class) {
            var result = MethodHandles.identity(type.returnType());
            return MethodHandles.filterReturnValue(handle, MethodHandles.foldArguments(result, rethrow));
        }
        return MethodHandles.filterReturnValue(handle, rethrow);
    }

    static void rethrow() throws Throwable {
        var e = JvmFunctions.PENDING.getAndSet(null);
        if (e != null) {
            throw e;
        }
    }

    static boolean anyHeap(Object[] arguments) {
        for (var argument : arguments) {
            if (argument != null && (argument.getClass().isArray()
                    || argument instanceof Address a && Memory.isHeap(JvmAddress.value(a))
                    || argument instanceof Structure s && Memory.isHeap(JvmStructure.value(s)))) {
                return true;
            }
        }
        return false;
    }

    private static MethodHandle adapt(MethodHandle handle, MethodType type) throws ReflectiveOperationException {
        for (var i = 0; i < type.parameterCount(); ++i) {
            if (!type.parameterType(i).isPrimitive()) {
                handle = MethodHandles.filterArguments(handle, i, toSegment(type.parameterType(i)));
            }
        }
        if (!type.returnType().isPrimitive()) {
            handle = MethodHandles.filterReturnValue(handle, toObject(type.returnType()));
        }
        return handle.asType(type);
    }

    /** The other direction, for an upcall: a handle taking what C passes and returning what C expects. */
    static MethodHandle adaptUpcall(MethodHandle handle) throws ReflectiveOperationException {
        var type = handle.type();
        for (var i = 0; i < type.parameterCount(); ++i) {
            if (!type.parameterType(i).isPrimitive()) {
                handle = MethodHandles.filterArguments(handle, i, toObject(type.parameterType(i)));
            }
        }
        if (!type.returnType().isPrimitive()) {
            handle = MethodHandles.filterReturnValue(handle, toSegment(type.returnType()));
        }
        return handle;
    }

    private static MethodHandle toSegment(Class<?> type) throws ReflectiveOperationException {
        return LOOKUP.findStatic(JvmImports.class, "segment", methodType(MemorySegment.class, Object.class))
                .asType(methodType(MemorySegment.class, type));
    }

    private static MethodHandle toObject(Class<?> type) throws ReflectiveOperationException {
        var object = LOOKUP.findStatic(JvmImports.class, "object",
                methodType(Object.class, Class.class, MemorySegment.class));
        return MethodHandles.insertArguments(object, 0, type).asType(methodType(type, MemorySegment.class));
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
        if (type == Address.class || Structure.class.isAssignableFrom(type) || Function.class.isAssignableFrom(type)
                || type.isArray() && type.getComponentType().isPrimitive()) {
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
        throw new IllegalArgumentException("teavmc-jvm: no C type for " + type.getName() + " in a C function");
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

    static MemorySegment segment(Object value) {
        if (value != null && value.getClass().isArray()) {
            return Memory.heapSegment(value);
        }
        var address = JvmCasts.pointer(value);
        return Memory.isHeap(address) ? Memory.segment(address).asSlice(Memory.offset(address))
                : MemorySegment.ofAddress(address);
    }

    static Object object(Class<?> type, MemorySegment s) {
        return JvmCasts.fromPointer(type, s.address());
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
