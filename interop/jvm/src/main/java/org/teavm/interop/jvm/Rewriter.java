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
import static org.teavm.interop.jvm.Kinds.INTEROP;
import java.lang.classfile.*;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.constant.*;
import java.lang.instrument.ClassFileTransformer;
import java.nio.charset.StandardCharsets;
import java.security.ProtectionDomain;
import java.util.Map;
import org.teavm.interop.jvm.Kinds.Kind;

/**
 * Rewrites classes as the JVM loads them (decisions D2 and D4 to D10 of PRP 0007's groundwork): calls on
 * {@code Address}, {@code Structure}, {@code Function}, {@code NoGcThreads} and {@code Atomics} go to this package,
 * fields of structures become memory accesses, casts between pointer types convert, reference comparisons compare
 * addresses by number, and {@code native} methods marked {@code @Import} get a body that calls C through FFM.
 */
final class Rewriter implements ClassFileTransformer {
    static final ClassDesc ADDRESS = ClassDesc.of("org.teavm.interop.Address");
    static final ClassDesc STRUCTURE = ClassDesc.of("org.teavm.interop.Structure");
    static final ClassDesc JVM_ADDRESS = ClassDesc.of("org.teavm.interop.jvm.JvmAddress");
    static final ClassDesc JVM_STRUCTURE = ClassDesc.of("org.teavm.interop.jvm.JvmStructure");
    static final ClassDesc JVM_CASTS = ClassDesc.of("org.teavm.interop.jvm.JvmCasts");
    static final ClassDesc JVM_IMPORTS = ClassDesc.of("org.teavm.interop.jvm.JvmImports");
    // static calls on these interop classes go to the method of the same name in the class here
    static final Map<String, ClassDesc> STATICS = Map.of(
            INTEROP + "Address", JVM_ADDRESS,
            INTEROP + "Function", ClassDesc.of("org.teavm.interop.jvm.JvmFunctions"),
            INTEROP + "c/NoGcThreads", ClassDesc.of("org.teavm.interop.jvm.JvmThreads"),
            INTEROP + "c/Atomics", ClassDesc.of("org.teavm.interop.jvm.JvmAtomics"));
    static final MethodTypeDesc SAME = MethodTypeDesc.of(CD_boolean, CD_Object, CD_Object);
    static final MethodTypeDesc CAST = MethodTypeDesc.of(CD_Object, CD_Object, CD_Class);
    static final DirectMethodHandleDesc IMPORT = MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.STATIC,
            JVM_IMPORTS, "bootstrap", MethodTypeDesc.of(CD_CallSite, CD_MethodHandles_Lookup, CD_String,
                    CD_MethodType, CD_String, CD_String));
    static final DirectMethodHandleDesc FIELD = MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.STATIC,
            JVM_STRUCTURE, "field", MethodTypeDesc.of(CD_CallSite, CD_MethodHandles_Lookup, CD_String,
                    CD_MethodType));
    static final byte[] MARK = INTEROP.getBytes(StandardCharsets.US_ASCII);

    private final String include;

    Rewriter(String include) {
        this.include = include;
    }

    @Override
    public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain,
            byte[] bytes) {
        if (name == null || name.startsWith("java/") || name.startsWith("jdk/") || name.startsWith("sun/")
                || name.startsWith("com/sun/") || name.startsWith("javax/")
                || name.startsWith(INTEROP + "jvm/")) {
            return null;
        }
        try {
            if (name.equals(INTEROP + "Address") || name.equals(INTEROP + "Structure")) {
                return withValueField(bytes);
            }
            if (name.equals(INTEROP + "Function") || name.equals(INTEROP + "c/NoGcThreads")
                    || name.equals(INTEROP + "c/Atomics") || !name.startsWith(include) || !concerns(bytes, loader)) {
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

    // the class names interop, or uses a member of a structure class that another file declares
    static boolean concerns(byte[] bytes, ClassLoader loader) {
        outer:
        for (var i = 0; i + MARK.length <= bytes.length; ++i) {
            for (var j = 0; j < MARK.length; ++j) {
                if (bytes[i + j] != MARK[j]) {
                    continue outer;
                }
            }
            return true;
        }
        for (var entry : ClassFile.of().parse(bytes).constantPool()) {
            if (entry instanceof MemberRefEntry member
                    && Kinds.of(member.owner().asInternalName(), loader) == Kind.STRUCTURE) {
                return true;
            }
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
        return files.transformClass(files.parse(bytes), imports.andThen(
                ClassTransform.transformingMethodBodies((b, e) -> rewriteCode(b, e, loader))));
    }

    static void rewriteCode(CodeBuilder b, CodeElement e, ClassLoader loader) {
        switch (e) {
            case InvokeInstruction i -> rewriteCall(b, i, loader);
            case FieldInstruction f when (f.opcode() == Opcode.GETFIELD || f.opcode() == Opcode.PUTFIELD)
                    && kind(f.owner().asInternalName(), loader) == Kind.STRUCTURE -> {
                var owner = f.owner().asSymbol();
                var type = f.opcode() == Opcode.GETFIELD ? MethodTypeDesc.of(f.typeSymbol(), owner)
                        : MethodTypeDesc.of(CD_void, owner, f.typeSymbol());
                b.invokedynamic(DynamicCallSiteDesc.of(FIELD, f.name().stringValue(), type));
            }
            case TypeCheckInstruction t when t.opcode() == Opcode.CHECKCAST
                    && kind(t.type().asInternalName(), loader) != Kind.OTHER -> {
                b.ldc(t.type().asSymbol());
                b.invokestatic(JVM_CASTS, "cast", CAST);
                b.with(e);
            }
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

    private static void rewriteCall(CodeBuilder b, InvokeInstruction i, ClassLoader loader) {
        var owner = i.owner().asInternalName();
        var name = i.name().stringValue();
        var type = i.typeSymbol();
        if (i.opcode() == Opcode.INVOKEVIRTUAL && owner.equals(INTEROP + "Address")) {
            b.invokestatic(JVM_ADDRESS, name, type.insertParameterTypes(0, ADDRESS));
        } else if (i.opcode() == Opcode.INVOKEVIRTUAL && (name.equals("toAddress") || name.equals("cast"))
                && type.parameterCount() == 0 && kind(owner, loader) == Kind.STRUCTURE) {
            b.invokestatic(JVM_STRUCTURE, name, type.insertParameterTypes(0, STRUCTURE));
        } else if (i.opcode() == Opcode.INVOKESTATIC && STATICS.get(owner) instanceof ClassDesc target) {
            b.invokestatic(target, name, type);
        } else if (i.opcode() == Opcode.INVOKESTATIC && (name.equals("sizeOf") || name.equals("add"))
                && type.parameterCount() > 0 && type.parameterType(0).equals(CD_Class)
                && kind(owner, loader) == Kind.STRUCTURE) {
            b.invokestatic(JVM_STRUCTURE, name, type);
        } else {
            b.with(i);
        }
    }

    private static Kind kind(String name, ClassLoader loader) {
        return Kinds.of(name, loader);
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
            code.invokedynamic(DynamicCallSiteDesc.of(IMPORT, m.methodName().stringValue(), type, symbol, library));
            code.return_(TypeKind.from(type.returnType()));
        })));
    }
}
