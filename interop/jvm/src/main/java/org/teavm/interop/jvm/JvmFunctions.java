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

import static java.lang.constant.ConstantDescs.*;
import static java.lang.invoke.MethodType.methodType;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.DynamicConstantDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.foreign.Arena;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.teavm.interop.Function;

/**
 * Function pointers on the JVM. {@code Function.get} (decision D5) makes a hidden subclass calling the static method.
 * Handed to C, it becomes an upcall stub (D7); a pointer made by C becomes a hidden subclass making a downcall (D8).
 * A function type needs exactly one abstract method.
 */
public final class JvmFunctions {
    static final Map<String, Function> MADE = new ConcurrentHashMap<>();
    static final Map<String, Function> FROM_C = new ConcurrentHashMap<>();
    // Function has no equals of its own, so these are by identity
    private static final Map<Function, Long> POINTERS = new WeakHashMap<>();
    private static final Map<Function, MethodHandle> TARGETS = new WeakHashMap<>();
    private static final Map<Long, Function> BY_POINTER = new ConcurrentHashMap<>();
    // what a callback threw: C cannot carry it, so it is rethrown when the C call returns
    static final AtomicReference<Throwable> PENDING = new AtomicReference<>();

    private JvmFunctions() {
    }

    public static <T extends Function> T get(Class<T> type, Class<?> cls, String name) {
        var key = type.getName() + " " + cls.getName() + "." + name;
        return type.cast(MADE.computeIfAbsent(key, k -> make(type, cls, name)));
    }

    public static boolean isNull(Function f) {
        return f == null;
    }

    static synchronized long pointer(Function f) {
        var known = POINTERS.get(f);
        if (known != null) {
            return known;
        }
        var target = TARGETS.get(f);
        if (target == null) {
            throw new IllegalStateException("teavmc-jvm: no function pointer for " + f.getClass().getName()
                    + ": only a Function.get result or a pointer from C can be handed to C");
        }
        try {
            var type = target.type();
            var report = MethodHandles.lookup().findStatic(JvmFunctions.class, "failed",
                    methodType(void.class, Throwable.class));
            var onError = type.returnType() == void.class ? report
                    : MethodHandles.foldArguments(MethodHandles.dropArguments(
                            MethodHandles.zero(type.returnType()), 0, Throwable.class), report);
            var guarded = MethodHandles.catchException(target, Throwable.class, onError);
            var stub = Linker.nativeLinker().upcallStub(JvmImports.adaptUpcall(guarded),
                    JvmImports.descriptor(type), Arena.global());
            POINTERS.put(f, stub.address());
            BY_POINTER.put(stub.address(), f);
            return stub.address();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static void failed(Throwable e) {
        System.err.println("teavmc-jvm: exception in a callback from C");
        e.printStackTrace();
        PENDING.compareAndSet(null, e);
    }

    static Function fromPointer(Class<?> type, long address) {
        if (address == 0) {
            return null;
        }
        var ours = BY_POINTER.get(address);
        if (ours != null && type.isInstance(ours)) {
            return ours;
        }
        return FROM_C.computeIfAbsent(type.getName() + " " + address, k -> makeFromC(type, address));
    }

    private static Method signature(Class<?> type) {
        var abstracts = Arrays.stream(type.getMethods()).filter(m -> Modifier.isAbstract(m.getModifiers())).toList();
        if (abstracts.size() != 1) {
            throw new IllegalArgumentException(type.getName() + " must have exactly one abstract method");
        }
        return abstracts.getFirst();
    }

    private static Function make(Class<?> type, Class<?> cls, String name) {
        var signature = signature(type);
        Method target;
        try {
            target = cls.getDeclaredMethod(name, signature.getParameterTypes());
        } catch (NoSuchMethodException e) {
            throw new IllegalArgumentException("no method " + cls.getName() + "." + name + " matching "
                    + signature, e);
        }
        if (!Modifier.isStatic(target.getModifiers()) || target.getReturnType() != signature.getReturnType()) {
            throw new IllegalArgumentException(cls.getName() + "." + name + " must be static and return "
                    + signature.getReturnType().getName());
        }
        try {
            var lookup = MethodHandles.privateLookupIn(cls, MethodHandles.lookup());
            var method = desc(signature);
            var bytes = subclass(cls.getPackageName(), type, signature, method, null,
                    code -> code.invokestatic(desc(cls), name, method));
            var made = lookup.defineHiddenClass(bytes, true, MethodHandles.Lookup.ClassOption.NESTMATE).lookupClass();
            var result = (Function) lookup.findConstructor(made, methodType(void.class)).invoke();
            var handle = lookup.unreflect(target);
            synchronized (JvmFunctions.class) {
                TARGETS.put(result, handle);
            }
            return result;
        } catch (Throwable e) {
            throw new IllegalStateException("cannot make " + type.getName() + " for " + cls.getName() + "." + name, e);
        }
    }

    private static Function makeFromC(Class<?> type, long address) {
        var signature = signature(type);
        var methodType = methodType(signature.getReturnType(), signature.getParameterTypes());
        try {
            var lookup = MethodHandles.privateLookupIn(type, MethodHandles.lookup());
            var handle = JvmImports.downcall(MemorySegment.ofAddress(address), methodType);
            var method = desc(signature);
            var bytes = subclass(type.getPackageName(), type, signature, method,
                    DynamicConstantDesc.ofNamed(BSM_CLASS_DATA, DEFAULT_NAME, CD_MethodHandle),
                    code -> code.invokevirtual(CD_MethodHandle, "invokeExact", method));
            var made = lookup.defineHiddenClassWithClassData(bytes, handle, true,
                    MethodHandles.Lookup.ClassOption.NESTMATE);
            var result = (Function) made.findConstructor(made.lookupClass(), methodType(void.class)).invoke();
            synchronized (JvmFunctions.class) {
                POINTERS.put(result, address);
            }
            return result;
        } catch (Throwable e) {
            throw new IllegalStateException("cannot make " + type.getName() + " for a C function pointer", e);
        }
    }

    // a hidden subclass of the function type: push target (if any), the arguments, then the call
    private static byte[] subclass(String pkg, Class<?> type, Method signature, MethodTypeDesc method,
            DynamicConstantDesc<?> target, Consumer<CodeBuilder> call) {
        var self = ClassDesc.of((pkg.isEmpty() ? "" : pkg + ".") + "TeavmcFunction");
        var parent = desc(type);
        return ClassFile.of().build(self, c -> {
            c.withSuperclass(parent);
            c.withFlags(ClassFile.ACC_FINAL | ClassFile.ACC_SYNTHETIC);
            c.withMethodBody(INIT_NAME, MTD_void, ClassFile.ACC_PUBLIC, code -> {
                code.aload(0);
                code.invokespecial(parent, INIT_NAME, MTD_void);
                code.return_();
            });
            c.withMethodBody(signature.getName(), method, ClassFile.ACC_PUBLIC, code -> {
                if (target != null) {
                    code.ldc(target);
                }
                var slot = 1;
                for (var parameter : method.parameterList()) {
                    var kind = TypeKind.from(parameter);
                    code.loadLocal(kind, slot);
                    slot += kind.slotSize();
                }
                call.accept(code);
                code.return_(TypeKind.from(method.returnType()));
            });
        });
    }

    private static MethodTypeDesc desc(Method signature) {
        return MethodTypeDesc.of(desc(signature.getReturnType()),
                Arrays.stream(signature.getParameterTypes()).map(JvmFunctions::desc).toArray(ClassDesc[]::new));
    }

    private static ClassDesc desc(Class<?> c) {
        return c.describeConstable().orElseThrow();
    }
}
