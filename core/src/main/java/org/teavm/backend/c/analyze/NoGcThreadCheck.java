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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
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
import org.teavm.interop.Address;
import org.teavm.interop.Function;
import org.teavm.interop.Import;
import org.teavm.interop.Structure;
import org.teavm.interop.Unmanaged;
import org.teavm.interop.c.NoGcThreads;
import org.teavm.interop.c.NonBlocking;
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
import org.teavm.model.instructions.InvocationType;
import org.teavm.model.lowlevel.ExportedMethodKey;

/**
 * teavmc, C backend: the code that a {@link NoGcThreads} thread runs, or that C calls from a thread of its own.
 * Every static method named through {@code Function.get(NoGcThreads.Entry.class, ...)} is a thread entry, and every
 * one named with a subclass of {@link NoGcThreads.Callback} is a callback entry; this check walks the call graph
 * from each one and fails the build when that code could touch the garbage-collected heap or the main thread's
 * runtime state: allocation, a thrown or caught exception, {@code synchronized}, any reference to a heap object (a
 * string or class literal, a static field of reference type), a write to a static field, a read of a static field
 * that is not a {@code final} primitive, a class with a static initializer, or a runtime method that uses the
 * collector's stack. A callback type's method may take and return only what C can pass: primitives, addresses,
 * structures and functions.
 *
 * <p>When a callback type's method is {@link NonBlocking}, a second walk from each of its entries refuses every
 * call that may block: an {@link Import} function, or a call through a function pointer, not declared
 * {@code NonBlocking} itself.</p>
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
    // calls that may block, per walked method, found when it is scanned; reported only for code a non-blocking
    // callback reaches, through its own walk (nonBlockingParents)
    private final Map<MethodReference, List<BlockingCall>> blockingCalls = new HashMap<>();
    private final Map<MethodReference, MethodReference> nonBlockingParents = new LinkedHashMap<>();
    private final Queue<MethodReference> nonBlockingQueue = new ArrayDeque<>();
    private final Set<String> checkedCallbackTypes = new HashSet<>();
    private int reports;

    private record BlockingCall(String what, TextLocation location) {
    }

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
        var entryType = NoGcThreads.Entry.class.getName();
        var nonBlockingEntries = new ArrayList<MethodReference>();
        for (Map.Entry<? extends ExportedMethodKey, ? extends MethodReference> function
                : functions.get().entrySet()) {
            var functionType = function.getKey().functionClassName;
            var isCallback = isCallbackType(agent, functionType);
            if (!functionType.equals(entryType) && !isCallback) {
                continue;
            }
            var entry = function.getValue();
            if (!parents.containsKey(entry)) {
                parents.put(entry, null);
                queue.add(entry);
            }
            if (isCallback) {
                var sam = singleAbstractMethod(agent, functionType);
                if (checkedCallbackTypes.add(functionType) && sam != null) {
                    checkCallbackSignature(agent, sam);
                }
                if (sam != null && sam.getAnnotations().get(NonBlocking.class.getName()) != null) {
                    nonBlockingEntries.add(entry);
                }
            }
        }
        CallGraph callGraph = agent.getCallGraph();
        while (!queue.isEmpty() && reports < MAX_REPORTS) {
            MethodReference method = queue.remove();
            scan(agent, method);
            for (var callee : callees(callGraph, method)) {
                enqueue(agent, callee, method);
            }
        }
        walkNonBlocking(agent, nonBlockingEntries);
    }

    private static List<MethodReference> callees(CallGraph callGraph, MethodReference method) {
        var result = new ArrayList<MethodReference>();
        CallGraphNode node = callGraph.getNode(method);
        if (node != null) {
            for (CallSite callSite : node.getCallSites()) {
                for (CallGraphNode callee : callSite.getCalledMethods()) {
                    result.add(callee.getMethod());
                }
            }
        }
        return result;
    }

    // From each entry of a non-blocking callback, over the code the no-GC walk scanned: every call that may block,
    // recorded when its method was scanned, is reported with the chain back to that entry.
    private void walkNonBlocking(DependencyAgent agent, List<MethodReference> entries) {
        for (var entry : entries) {
            if (!nonBlockingParents.containsKey(entry)) {
                nonBlockingParents.put(entry, null);
                nonBlockingQueue.add(entry);
            }
        }
        CallGraph callGraph = agent.getCallGraph();
        while (!nonBlockingQueue.isEmpty() && reports < MAX_REPORTS) {
            var method = nonBlockingQueue.remove();
            for (var call : blockingCalls.getOrDefault(method, List.of())) {
                report(agent, method, call.location(), call.what(), nonBlockingParents,
                        "is not allowed in a non-blocking callback (it may block)");
            }
            for (var callee : callees(callGraph, method)) {
                if (parents.containsKey(callee) && !nonBlockingParents.containsKey(callee)) {
                    nonBlockingParents.put(callee, method);
                    nonBlockingQueue.add(callee);
                }
            }
        }
    }

    private boolean isCallbackType(DependencyAgent agent, String className) {
        var callbackType = NoGcThreads.Callback.class.getName();
        return !className.equals(callbackType) && agent.getClassHierarchy().isSuperType(callbackType, className, false);
    }

    private static MethodReader singleAbstractMethod(DependencyAgent agent, String functionType) {
        var cls = agent.getClassSource().get(functionType);
        if (cls == null) {
            return null;
        }
        for (var method : cls.getMethods()) {
            if (method.hasModifier(ElementModifier.ABSTRACT) && !method.hasModifier(ElementModifier.STATIC)) {
                return method;
            }
        }
        return null;
    }

    // C calls a callback with C values: primitives, pointers to native memory or structures, function pointers
    private void checkCallbackSignature(DependencyAgent agent, MethodReader sam) {
        for (int i = 0; i < sam.parameterCount(); ++i) {
            if (!passableByC(agent, sam.parameterType(i))) {
                callbackSignatureError(agent, sam, "parameter " + (i + 1) + " is a "
                        + javaName(sam.parameterType(i)));
            }
        }
        var result = sam.getResultType();
        if (result != ValueType.VOID && !passableByC(agent, result)) {
            callbackSignatureError(agent, sam, "it returns a " + javaName(result));
        }
    }

    private void callbackSignatureError(DependencyAgent agent, MethodReader sam, String what) {
        agent.getDiagnostics().error(new CallLocation(sam.getReference()), "C cannot call the callback type "
                + "{{c0}}: " + what + ", a Java object; use primitives, Address, structures and functions",
                sam.getOwnerName());
    }

    private static boolean passableByC(DependencyAgent agent, ValueType type) {
        if (type instanceof ValueType.Primitive) {
            return true;
        }
        if (!(type instanceof ValueType.Object)) {
            return false;
        }
        var className = ((ValueType.Object) type).getClassName();
        var hierarchy = agent.getClassHierarchy();
        return className.equals(Address.class.getName())
                || hierarchy.isSuperType(Structure.class.getName(), className, false)
                || hierarchy.isSuperType(Function.class.getName(), className, false);
    }

    private static String javaName(ValueType type) {
        if (type instanceof ValueType.Object) {
            return ((ValueType.Object) type).getClassName();
        }
        if (type instanceof ValueType.Array) {
            return javaName(((ValueType.Array) type).getItemType()) + "[]";
        }
        return type.toString();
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
        report(agent, method, location, what, parents, "is not allowed in a no-GC thread or callback");
    }

    private void report(DependencyAgent agent, MethodReference method, TextLocation location, String what,
            Map<MethodReference, MethodReference> chainParents, String rule) {
        if (reports >= MAX_REPORTS) {
            return;
        }
        ++reports;
        StringBuilder chain = new StringBuilder();
        MethodReference caller = chainParents.get(method);
        for (int i = 0; caller != null && i < MAX_CHAIN; ++i) {
            chain.append(" <- ").append(caller.getClassName()).append('.').append(caller.getName());
            caller = chainParents.get(caller);
        }
        agent.getDiagnostics().error(new CallLocation(method, location),
                what + " " + rule + ", in {{m0}}" + chain, method);
    }

    // a call that may block: of a C function, or through a function pointer, not declared NonBlocking
    private static String blockingCall(DependencyAgent agent, MethodReference callee, InvocationType type) {
        var reader = agent.getClassSource().resolve(callee);
        if (reader == null || reader.getAnnotations().get(NonBlocking.class.getName()) != null) {
            return null;
        }
        var importAnnotation = reader.getAnnotations().get(Import.class.getName());
        if (importAnnotation != null) {
            var name = importAnnotation.getValue("name");
            return "a call of the C function " + (name != null ? name.getString() : callee.getName()) + " ("
                    + callee.getClassName() + "." + callee.getName() + "), not declared @NonBlocking,";
        }
        if (type == InvocationType.VIRTUAL && reader.hasModifier(ElementModifier.ABSTRACT)
                && agent.getClassHierarchy().isSuperType(Function.class.getName(), callee.getClassName(), false)) {
            return "a call through a function pointer of type " + callee.getClassName()
                    + ", not declared @NonBlocking,";
        }
        return null;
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
        public void invoke(VariableReader receiver, VariableReader instance, MethodReference callee,
                List<? extends VariableReader> arguments, InvocationType type) {
            var blocking = blockingCall(agent, callee, type);
            if (blocking != null) {
                blockingCalls.computeIfAbsent(method, k -> new ArrayList<>()).add(new BlockingCall(blocking, location));
            }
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
