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
package org.teavm.backend.c.analyze;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.function.Supplier;
import org.teavm.callgraph.CallGraph;
import org.teavm.callgraph.CallGraphNode;
import org.teavm.callgraph.CallSite;
import org.teavm.dependency.AbstractDependencyListener;
import org.teavm.dependency.DependencyAgent;
import org.teavm.interop.Unmanaged;
import org.teavm.interop.c.NoGcThreads;
import org.teavm.model.CallLocation;
import org.teavm.model.ClassReader;
import org.teavm.model.ElementModifier;
import org.teavm.model.FieldReader;
import org.teavm.model.FieldReference;
import org.teavm.model.MethodDescriptor;
import org.teavm.model.MethodReader;
import org.teavm.model.MethodReference;
import org.teavm.model.ProgramReader;
import org.teavm.model.TextLocation;
import org.teavm.model.ValueType;
import org.teavm.model.VariableReader;
import org.teavm.model.instructions.AbstractInstructionReader;
import org.teavm.model.lowlevel.ExportedMethodKey;

/**
 * teavmc, C backend: the code that a {@link NoGcThreads} thread runs. Every static method named through
 * {@code Function.get(NoGcThreads.Entry.class, ...)} is a thread entry; this check walks the call graph from each
 * one and fails the build when that code could touch the garbage-collected heap or the main thread's runtime state:
 * allocation, a thrown or caught exception, {@code synchronized}, any reference to a heap object (a string or class
 * literal, a static field of reference type), a write to a static field, a read of a static field that is not a
 * {@code final} primitive, a class with a static initializer, or a runtime method that uses the collector's stack.
 *
 * <p>Every method it walks is then compiled as unmanaged ({@link #getThreadMethods()}): no shadow-stack frame, no
 * call-site ids, no exception checks. Such a method holds no heap reference and cannot throw, so the same compiled
 * code is also correct when the main thread calls it.</p>
 */
public class NoGcThreadCheck extends AbstractDependencyListener {
    private static final int MAX_REPORTS = 30;
    private static final int MAX_CHAIN = 12;
    private static final String RUNTIME_PACKAGE = "org.teavm.runtime.";
    private static final MethodDescriptor CLINIT = new MethodDescriptor("<clinit>", ValueType.VOID);
    private static final MethodReference STRING_FROM_CHARS = new MethodReference(String.class, "<init>",
            char[].class, void.class);

    private final Supplier<Map<? extends ExportedMethodKey, ? extends MethodReference>> functions;
    private final Supplier<String> entryClass;
    private final Map<MethodReference, MethodReference> parents = new LinkedHashMap<>();
    private final Queue<MethodReference> queue = new ArrayDeque<>();
    private int reports;

    public NoGcThreadCheck(Supplier<Map<? extends ExportedMethodKey, ? extends MethodReference>> functions,
            Supplier<String> entryClass) {
        this.functions = functions;
        this.entryClass = entryClass;
    }

    /** The methods that a no-GC thread can run: the entries and everything they reach, outside the runtime. */
    public Set<MethodReference> getThreadMethods() {
        return Collections.unmodifiableSet(parents.keySet());
    }

    @Override
    public void completing(DependencyAgent agent) {
        String entryType = NoGcThreads.Entry.class.getName();
        for (Map.Entry<? extends ExportedMethodKey, ? extends MethodReference> function
                : functions.get().entrySet()) {
            if (function.getKey().functionClassName.equals(entryType)) {
                MethodReference entry = function.getValue();
                if (!parents.containsKey(entry)) {
                    parents.put(entry, null);
                    queue.add(entry);
                }
            }
        }
        CallGraph callGraph = agent.getCallGraph();
        while (!queue.isEmpty() && reports < MAX_REPORTS) {
            MethodReference method = queue.remove();
            scan(agent, method);
            CallGraphNode node = callGraph.getNode(method);
            if (node == null) {
                continue;
            }
            for (CallSite callSite : node.getCallSites()) {
                for (CallGraphNode callee : callSite.getCalledMethods()) {
                    enqueue(agent, callee.getMethod(), method);
                }
            }
        }
    }

    private void enqueue(DependencyAgent agent, MethodReference method, MethodReference parent) {
        // An initializer is reported as the class that has it; a string literal is recorded by the dependency
        // analyzer as a call of String(char[]), and reported as the literal.
        if (parents.containsKey(method) || method.getName().equals("<clinit>") || method.equals(STRING_FROM_CHARS)) {
            return;
        }
        MethodReader reader = agent.getClassSource().resolve(method);
        if (method.getClassName().startsWith(RUNTIME_PACKAGE)) {
            // the runtime's own methods are not entered: an intrinsic or a native one is fine, a managed one with
            // a body keeps a frame on the main thread's shadow stack
            if (reader != null && reader.getProgram() != null && isManaged(agent, reader)) {
                report(agent, parent, null, "a call of the runtime method " + method.getClassName() + "."
                        + method.getName() + ", which uses the collector's stack,");
            }
            return;
        }
        parents.put(method, parent);
        queue.add(method);
        if (reader != null && (reader.hasModifier(ElementModifier.STATIC) || method.getName().equals("<init>"))) {
            checkInitializer(agent, method, null, method.getClassName());
        }
    }

    private boolean isManaged(DependencyAgent agent, MethodReader method) {
        ClassReader cls = agent.getClassSource().get(method.getOwnerName());
        return (cls == null || cls.getAnnotations().get(Unmanaged.class.getName()) == null)
                && method.getAnnotations().get(Unmanaged.class.getName()) == null;
    }

    // A class with a static initializer may have it run by whichever thread uses the class first: refused, except
    // the entry class, whose initializer runs before main.
    private void checkInitializer(DependencyAgent agent, MethodReference method, TextLocation location,
            String className) {
        if (className.equals(entryClass.get())) {
            return;
        }
        ClassReader cls = agent.getClassSource().get(className);
        MethodReader clinit = cls != null ? cls.getMethod(CLINIT) : null;
        if (clinit != null && clinit.getProgram() != null) {
            report(agent, method, location, "class " + className + ", which has a static initializer,");
        }
    }

    private void scan(DependencyAgent agent, MethodReference reference) {
        ClassReader cls = agent.getClassSource().get(reference.getClassName());
        MethodReader method = cls != null ? cls.getMethod(reference.getDescriptor()) : null;
        ProgramReader program = method != null ? method.getProgram() : null;
        if (program == null) {
            return;
        }
        Scanner reader = new Scanner(agent, reference);
        boolean tryCatch = false;
        for (int i = 0; i < program.basicBlockCount(); ++i) {
            tryCatch |= !program.basicBlockAt(i).readTryCatchBlocks().isEmpty();
            program.basicBlockAt(i).readAllInstructions(reader);
        }
        if (tryCatch) {
            report(agent, reference, null, "try/catch (or the one synchronized compiles to)");
        }
    }

    private void report(DependencyAgent agent, MethodReference method, TextLocation location, String what) {
        if (reports >= MAX_REPORTS) {
            return;
        }
        ++reports;
        StringBuilder chain = new StringBuilder();
        MethodReference caller = parents.get(method);
        for (int i = 0; caller != null && i < MAX_CHAIN; ++i) {
            chain.append(" <- ").append(caller.getClassName()).append('.').append(caller.getName());
            caller = parents.get(caller);
        }
        agent.getDiagnostics().error(new CallLocation(method, location),
                what + " is not allowed in a no-GC thread, in {{m0}}" + chain, method);
    }

    private class Scanner extends AbstractInstructionReader {
        private final DependencyAgent agent;
        private final MethodReference method;
        private TextLocation location;

        Scanner(DependencyAgent agent, MethodReference method) {
            this.agent = agent;
            this.method = method;
        }

        @Override
        public void location(TextLocation location) {
            this.location = location;
        }

        @Override
        public void create(VariableReader receiver, String type) {
            report(agent, method, location, "new " + type);
        }

        @Override
        public void createArray(VariableReader receiver, ValueType itemType, VariableReader size) {
            report(agent, method, location, "new array");
        }

        @Override
        public void createArray(VariableReader receiver, ValueType itemType,
                List<? extends VariableReader> dimensions) {
            report(agent, method, location, "new array");
        }

        @Override
        public void cloneArray(VariableReader receiver, VariableReader array) {
            report(agent, method, location, "array clone");
        }

        @Override
        public void stringConstant(VariableReader receiver, String cst) {
            report(agent, method, location, "a string literal (a heap object)");
        }

        @Override
        public void classConstant(VariableReader receiver, ValueType cst) {
            report(agent, method, location, "class literal");
        }

        @Override
        public void raise(VariableReader exception) {
            report(agent, method, location, "throw");
        }

        @Override
        public void monitorEnter(VariableReader objectRef) {
            report(agent, method, location, "synchronized");
        }

        @Override
        public void initClass(String className) {
            checkInitializer(agent, method, location, className);
        }

        @Override
        public void getField(VariableReader receiver, VariableReader instance, FieldReference field,
                ValueType fieldType) {
            if (instance != null) {
                return;
            }
            FieldReader reader = agent.getClassSource().resolve(field);
            if (!(fieldType instanceof ValueType.Primitive)) {
                report(agent, method, location, "reading the static field " + field + " (a heap reference)");
            } else if (reader == null || !reader.hasModifier(ElementModifier.FINAL)) {
                report(agent, method, location, "reading the mutable static field " + field
                        + " (shared with other threads; use native memory)");
            }
        }

        @Override
        public void putField(VariableReader instance, FieldReference field, VariableReader value,
                ValueType fieldType) {
            if (instance == null) {
                report(agent, method, location, "writing the static field " + field
                        + " (shared with other threads; use native memory)");
            }
        }
    }
}
