/*
 *  Copyright 2026 jarrunner contributors.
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
package org.teavm.backend.c.transform;

import java.util.ArrayList;
import java.util.Set;
import org.teavm.interop.Async;
import org.teavm.interop.DelegateTo;
import org.teavm.interop.Export;
import org.teavm.model.AnnotationHolder;
import org.teavm.model.AnnotationValue;
import org.teavm.model.BasicBlock;
import org.teavm.model.ClassHolder;
import org.teavm.model.ClassHolderTransformer;
import org.teavm.model.ClassHolderTransformerContext;
import org.teavm.model.ElementModifier;
import org.teavm.model.FieldReference;
import org.teavm.model.Instruction;
import org.teavm.model.MethodDescriptor;
import org.teavm.model.MethodHolder;
import org.teavm.model.MethodReference;
import org.teavm.model.Program;
import org.teavm.model.ValueType;
import org.teavm.model.Variable;
import org.teavm.model.instructions.ExitInstruction;
import org.teavm.model.instructions.GetFieldInstruction;
import org.teavm.model.instructions.InvocationType;
import org.teavm.model.instructions.InvokeInstruction;
import org.teavm.model.instructions.PutFieldInstruction;
import org.teavm.runtime.ExceptionHandling;
import org.teavm.runtime.GC;
import org.teavm.runtime.Threads;

/**
 * Applied only when the C target is built with real OS threads. In the classes listed here, a method
 * {@code foo} that has a sibling {@code fooThreaded} with the same descriptor gets a body that just calls
 * the sibling (a constructor's sibling is {@code initThreaded}). The pending exception of
 * {@link ExceptionHandling} moves from a static field to the current thread.
 */
public class ThreadsTransformer implements ClassHolderTransformer {
    private static final String SUFFIX = "Threaded";
    private static final String THREAD = "java.lang.Thread";
    private static final Set<String> CLASSES = Set.of(GC.class.getName(), THREAD, "java.lang.Object",
            "java.util.concurrent.atomic.AtomicInteger", "java.util.concurrent.atomic.AtomicLong",
            "java.util.concurrent.atomic.AtomicBoolean", "java.util.concurrent.atomic.AtomicReference",
            "java.lang.Integer", "java.lang.Short", "java.lang.Class");
    // The classlib versions of these are single-threaded; with real threads every instance method takes the
    // object's monitor, as the JDK's PrintStream and StringBuffer do (coarser than the JDK for the two collections).
    private static final Set<String> SYNCHRONIZED = Set.of("java.io.PrintStream", "java.lang.StringBuffer",
            "java.lang.ThreadLocal", "java.util.concurrent.ConcurrentHashMap",
            "java.util.concurrent.CopyOnWriteArrayList");
    private static final FieldReference THROWN_EXCEPTION = new FieldReference(
            ExceptionHandling.class.getName(), "thrownException");
    private static final MethodReference GET_EXCEPTION = new MethodReference(Threads.class, "getException",
            Throwable.class);
    private static final MethodReference SET_EXCEPTION = new MethodReference(Threads.class, "setException",
            Throwable.class, void.class);
    public static final MethodDescriptor THREAD_ENTRY = new MethodDescriptor("threadEntryThreaded",
            ValueType.object(THREAD), ValueType.VOID);

    @Override
    public void transformClass(ClassHolder cls, ClassHolderTransformerContext context) {
        if (cls.getName().equals(ExceptionHandling.class.getName())) {
            for (var method : cls.getMethods()) {
                moveExceptionToThread(method.getProgram());
            }
            return;
        }
        if (SYNCHRONIZED.contains(cls.getName())) {
            for (var method : cls.getMethods()) {
                if (!method.hasModifier(ElementModifier.STATIC) && !method.hasModifier(ElementModifier.ABSTRACT)
                        && !method.hasModifier(ElementModifier.NATIVE) && !method.getName().equals("<init>")) {
                    method.getModifiers().add(ElementModifier.SYNCHRONIZED);
                }
            }
            return;
        }
        if (!CLASSES.contains(cls.getName())) {
            return;
        }
        for (var method : new ArrayList<>(cls.getMethods())) {
            if (method.getName().endsWith(SUFFIX)) {
                continue;
            }
            var targetName = method.getName().equals("<init>") ? "init" + SUFFIX : method.getName() + SUFFIX;
            var target = cls.getMethod(new MethodDescriptor(targetName, method.getSignature()));
            if (target == null || target.hasModifier(ElementModifier.STATIC) != method.hasModifier(
                    ElementModifier.STATIC)) {
                continue;
            }
            redirect(cls, method, target);
        }
        if (cls.getName().equals(THREAD)) {
            var entry = cls.getMethod(THREAD_ENTRY);
            if (entry != null) {
                var export = new AnnotationHolder(Export.class.getName());
                export.getValues().put("name", new AnnotationValue("teavm_threadEntry"));
                entry.getAnnotations().add(export);
            }
        }
    }

    private void redirect(ClassHolder cls, MethodHolder method, MethodHolder target) {
        method.getModifiers().remove(ElementModifier.NATIVE);
        for (var annotation : new String[] { Async.class.getName(), DelegateTo.class.getName() }) {
            if (method.getAnnotations().get(annotation) != null) {
                method.getAnnotations().remove(annotation);
            }
        }

        var program = new Program();
        BasicBlock block = program.createBasicBlock();
        var self = program.createVariable();
        var arguments = new Variable[method.parameterCount()];
        for (int i = 0; i < arguments.length; ++i) {
            arguments[i] = program.createVariable();
        }

        var call = new InvokeInstruction();
        call.setType(InvocationType.SPECIAL);
        call.setMethod(new MethodReference(cls.getName(), target.getDescriptor()));
        if (!method.hasModifier(ElementModifier.STATIC)) {
            call.setInstance(self);
        }
        call.setArguments(arguments);
        var exit = new ExitInstruction();
        if (method.getResultType() != ValueType.VOID) {
            var result = program.createVariable();
            call.setReceiver(result);
            exit.setValueToReturn(result);
        }
        block.add(call);
        block.add(exit);
        method.setProgram(program);
    }

    private void moveExceptionToThread(Program program) {
        if (program == null) {
            return;
        }
        for (int i = 0; i < program.basicBlockCount(); ++i) {
            for (Instruction instruction : program.basicBlockAt(i)) {
                if (instruction instanceof GetFieldInstruction) {
                    var get = (GetFieldInstruction) instruction;
                    if (get.getField().equals(THROWN_EXCEPTION)) {
                        var call = new InvokeInstruction();
                        call.setType(InvocationType.SPECIAL);
                        call.setMethod(GET_EXCEPTION);
                        call.setReceiver(get.getReceiver());
                        call.setLocation(get.getLocation());
                        get.replace(call);
                    }
                } else if (instruction instanceof PutFieldInstruction) {
                    var put = (PutFieldInstruction) instruction;
                    if (put.getField().equals(THROWN_EXCEPTION)) {
                        var call = new InvokeInstruction();
                        call.setType(InvocationType.SPECIAL);
                        call.setMethod(SET_EXCEPTION);
                        call.setArguments(put.getValue());
                        call.setLocation(put.getLocation());
                        put.replace(call);
                    }
                }
            }
        }
    }
}
