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
import java.lang.classfile.ClassFile;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.teavm.interop.Function;

/**
 * {@code Function.get} on the JVM (decision D5): an instance of a hidden class that extends the function type and
 * calls the named static method directly. A function handed to C through an upcall comes later (D7).
 */
public final class JvmFunctions {
    static final Map<String, Function> MADE = new ConcurrentHashMap<>();

    private JvmFunctions() {
    }

    public static <T extends Function> T get(Class<T> type, Class<?> cls, String name) {
        var key = type.getName() + " " + cls.getName() + "." + name;
        return type.cast(MADE.computeIfAbsent(key, k -> make(type, cls, name)));
    }

    public static boolean isNull(Function f) {
        return f == null;
    }

    static Function make(Class<?> type, Class<?> cls, String name) {
        var abstracts = Arrays.stream(type.getMethods()).filter(m -> Modifier.isAbstract(m.getModifiers())).toList();
        if (abstracts.size() != 1) {
            throw new IllegalArgumentException(type.getName() + " must have exactly one abstract method");
        }
        var signature = abstracts.getFirst();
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
            var bytes = bytes(type, cls, name, signature);
            var made = lookup.defineHiddenClass(bytes, true, MethodHandles.Lookup.ClassOption.NESTMATE).lookupClass();
            return (Function) lookup.findConstructor(made, java.lang.invoke.MethodType.methodType(void.class))
                    .invoke();
        } catch (Throwable e) {
            throw new IllegalStateException("cannot make " + type.getName() + " for " + cls.getName() + "." + name, e);
        }
    }

    static byte[] bytes(Class<?> type, Class<?> cls, String name, Method signature) {
        var pkg = cls.getPackageName();
        var self = ClassDesc.of((pkg.isEmpty() ? "" : pkg + ".") + "TeavmcFunction");
        var parent = desc(type);
        var method = MethodTypeDesc.of(desc(signature.getReturnType()),
                Arrays.stream(signature.getParameterTypes()).map(JvmFunctions::desc).toArray(ClassDesc[]::new));
        return ClassFile.of().build(self, c -> {
            c.withSuperclass(parent);
            c.withFlags(ClassFile.ACC_FINAL | ClassFile.ACC_SYNTHETIC);
            c.withMethodBody(INIT_NAME, MTD_void, ClassFile.ACC_PUBLIC, code -> {
                code.aload(0);
                code.invokespecial(parent, INIT_NAME, MTD_void);
                code.return_();
            });
            c.withMethodBody(signature.getName(), method, ClassFile.ACC_PUBLIC, code -> {
                var slot = 1;
                for (var parameter : method.parameterList()) {
                    var kind = TypeKind.from(parameter);
                    code.loadLocal(kind, slot);
                    slot += kind.slotSize();
                }
                code.invokestatic(desc(cls), name, method);
                code.return_(TypeKind.from(method.returnType()));
            });
        });
    }

    static ClassDesc desc(Class<?> c) {
        return c.describeConstable().orElseThrow();
    }
}
