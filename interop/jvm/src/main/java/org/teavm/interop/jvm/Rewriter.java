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
import java.lang.classfile.*;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.*;
import java.lang.instrument.ClassFileTransformer;
import java.nio.charset.StandardCharsets;
import java.security.ProtectionDomain;

/**
 * Rewrites classes as the JVM loads them (decisions D2, D4, D5, D6 of PRP 0007's groundwork): calls on
 * {@code Address}, {@code Function} and {@code NoGcThreads} go to this package, reference comparisons compare
 * addresses by number, and {@code native} methods marked {@code @Import} get a body that calls C through FFM.
 */
final class Rewriter implements ClassFileTransformer {
    static final String INTEROP = "org/teavm/interop/";
    static final ClassDesc ADDRESS = ClassDesc.of("org.teavm.interop.Address"),
            JVM_ADDRESS = ClassDesc.of("org.teavm.interop.jvm.JvmAddress"),
            JVM_FUNCTIONS = ClassDesc.of("org.teavm.interop.jvm.JvmFunctions"),
            JVM_THREADS = ClassDesc.of("org.teavm.interop.jvm.JvmThreads"),
            JVM_IMPORTS = ClassDesc.of("org.teavm.interop.jvm.JvmImports");
    static final MethodTypeDesc SAME = MethodTypeDesc.of(CD_boolean, CD_Object, CD_Object);
    static final DirectMethodHandleDesc BOOTSTRAP = MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.STATIC,
            JVM_IMPORTS, "bootstrap", MethodTypeDesc.of(CD_CallSite, CD_MethodHandles_Lookup, CD_String,
                    CD_MethodType, CD_String, CD_String));
    static final byte[] MARK = INTEROP.getBytes(StandardCharsets.US_ASCII);

    @Override
    public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain,
            byte[] bytes) {
        if (name == null || name.startsWith("java/") || name.startsWith("jdk/") || name.startsWith("sun/")
                || name.startsWith("com/sun/") || name.startsWith("javax/")) {
            return null;
        }
        try {
            if (name.equals(INTEROP + "Address")) {
                return withValueField(bytes);
            }
            if (name.startsWith(INTEROP) || !mentionsInterop(bytes)) {
                return null;
            }
            return rewrite(bytes, loader);
        } catch (Throwable e) {
            System.err.println("teavmc-jvm: cannot rewrite " + name + ": " + e);
            return null;
        }
    }

    static byte[] withValueField(byte[] bytes) {
        var files = ClassFile.of();
        return files.transformClass(files.parse(bytes),
                ClassTransform.endHandler(b -> b.withField("jvmValue", CD_long, ClassFile.ACC_PUBLIC)));
    }

    static boolean mentionsInterop(byte[] bytes) {
        outer:
        for (var i = 0; i + MARK.length <= bytes.length; ++i) {
            for (var j = 0; j < MARK.length; ++j) {
                if (bytes[i + j] != MARK[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        var resolver = ClassHierarchyResolver.defaultResolver()
                .orElse(ClassHierarchyResolver.ofResourceParsing(loader != null ? loader
                        : ClassLoader.getSystemClassLoader()));
        var files = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(resolver));
        ClassTransform imports = (b, e) -> {
            if (e instanceof MethodModel m && (m.flags().flagsMask() & ClassFile.ACC_NATIVE) != 0
                    && (m.flags().flagsMask() & ClassFile.ACC_STATIC) != 0 && importOf(m) instanceof String[] imp) {
                b.transformMethod(m, importBody(m, imp[0], imp[1]));
            } else {
                b.with(e);
            }
        };
        return files.transformClass(files.parse(bytes),
                imports.andThen(ClassTransform.transformingMethodBodies(Rewriter::rewriteCode)));
    }

    static void rewriteCode(CodeBuilder b, CodeElement e) {
        switch (e) {
            case InvokeInstruction i when owner(i).equals(INTEROP + "Address") && i.opcode() == Opcode.INVOKEVIRTUAL ->
                b.invokestatic(JVM_ADDRESS, i.name().stringValue(), i.typeSymbol().insertParameterTypes(0, ADDRESS));
            case InvokeInstruction i when owner(i).equals(INTEROP + "Address") && i.opcode() == Opcode.INVOKESTATIC ->
                b.invokestatic(JVM_ADDRESS, i.name().stringValue(), i.typeSymbol());
            case InvokeInstruction i when owner(i).equals(INTEROP + "Function") && i.opcode() == Opcode.INVOKESTATIC ->
                b.invokestatic(JVM_FUNCTIONS, i.name().stringValue(), i.typeSymbol());
            case InvokeInstruction i when owner(i).equals(INTEROP + "c/NoGcThreads")
                    && i.opcode() == Opcode.INVOKESTATIC ->
                b.invokestatic(JVM_THREADS, i.name().stringValue(), i.typeSymbol());
            case BranchInstruction j when j.opcode() == Opcode.IF_ACMPEQ -> {
                b.invokestatic(JVM_ADDRESS, "same", SAME);
                b.ifne(j.target());
            }
            case BranchInstruction j when j.opcode() == Opcode.IF_ACMPNE -> {
                b.invokestatic(JVM_ADDRESS, "same", SAME);
                b.ifeq(j.target());
            }
            default -> b.with(e);
        }
    }

    static String owner(InvokeInstruction i) {
        return i.owner().asInternalName();
    }

    // { C name, library } of an @Import, or null
    static String[] importOf(MethodModel m) {
        var attribute = m.findAttribute(Attributes.runtimeVisibleAnnotations());
        for (var a : attribute.map(RuntimeVisibleAnnotationsAttribute::annotations).orElse(java.util.List.of())) {
            if (a.className().stringValue().equals("L" + INTEROP + "Import;")) {
                var result = new String[] { null, "" };
                for (var element : a.elements()) {
                    if (element.value() instanceof AnnotationValue.OfString s) {
                        result[element.name().stringValue().equals("name") ? 0 : 1] = s.stringValue();
                    }
                }
                return result[0] != null ? result : null;
            }
        }
        return null;
    }

    static MethodTransform importBody(MethodModel m, String symbol, String library) {
        MethodTransform flags = (b, e) -> {
            if (e instanceof AccessFlags f) {
                b.withFlags(f.flagsMask() & ~ClassFile.ACC_NATIVE);
            } else {
                b.with(e);
            }
        };
        var type = m.methodTypeSymbol();
        return flags.andThen(MethodTransform.endHandler(b -> b.withCode(code -> {
            var slot = 0;
            for (var parameter : type.parameterList()) {
                var kind = TypeKind.from(parameter);
                code.loadLocal(kind, slot);
                slot += kind.slotSize();
            }
            code.invokedynamic(DynamicCallSiteDesc.of(BOOTSTRAP, m.methodName().stringValue(), type, symbol, library));
            code.return_(TypeKind.from(type.returnType()));
        })));
    }
}
