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
import java.util.HashMap;
import java.util.HashSet;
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
import org.teavm.model.CallLocation;
import org.teavm.model.ClassReader;
import org.teavm.model.MethodReader;
import org.teavm.model.MethodReference;
import org.teavm.model.ProgramReader;
import org.teavm.model.TextLocation;
import org.teavm.model.ValueType;
import org.teavm.model.VariableReader;
import org.teavm.model.instructions.AbstractInstructionReader;
import org.teavm.model.instructions.InstructionReader;
import org.teavm.model.instructions.InvocationType;

/**
 * teavmc's no-GC mode ({@code --gc none}): fails the build when code reachable from {@code main} allocates, throws,
 * catches or synchronizes, and names the call chain.
 *
 * <p>It walks the call graph from {@code main} and the static initializers it triggers, rather than every reached
 * method, because the C target always links runtime methods that allocate. The runtime package itself is not
 * entered. The programs are read before optimization, so an allocation the optimizer would remove is reported.
 * C code behind native methods is not inspected.</p>
 */
public class NoAllocationDependencyListener extends AbstractDependencyListener {
    private static final int MAX_REPORTS = 20;
    private static final int MAX_CHAIN = 12;
    private static final String RUNTIME_PACKAGE = "org.teavm.runtime.";
    private static final MethodReference STRING_FROM_CHARS = new MethodReference(String.class, "<init>",
            char[].class, void.class);
    private static final String FUNCTION = "org.teavm.interop.Function";

    private final Supplier<String> entryPoint;
    private final Supplier<? extends Set<MethodReference>> exported;
    private final Map<MethodReference, MethodReference> parents = new HashMap<>();
    private final Queue<MethodReference> queue = new ArrayDeque<>();
    private int reports;

    public NoAllocationDependencyListener(Supplier<String> entryPoint,
            Supplier<? extends Set<MethodReference>> exported) {
        this.entryPoint = entryPoint;
        this.exported = exported;
    }

    @Override
    public void completing(DependencyAgent agent) {
        String mainClass = entryPoint.get();
        enqueue(new MethodReference(mainClass, "<clinit>", ValueType.VOID), null);
        enqueue(new MethodReference(mainClass, "main", ValueType.parse(String[].class), ValueType.VOID), null);
        // a library's exported functions are entry points too
        for (MethodReference method : exported.get()) {
            enqueue(method, null);
        }
        CallGraph callGraph = agent.getCallGraph();
        while (!queue.isEmpty() && reports < MAX_REPORTS) {
            MethodReference method = queue.remove();
            scan(agent, method);
            CallGraphNode node = callGraph.getNode(method);
            if (node != null) {
                for (CallSite callSite : node.getCallSites()) {
                    for (CallGraphNode callee : callSite.getCalledMethods()) {
                        // The dependency analyzer records every string literal as a call of String(char[]), for
                        // the backends that build literals at run time. The C backend builds them as static data,
                        // and a real new String(chars) is reported by its own "new".
                        if (!callee.getMethod().equals(STRING_FROM_CHARS)) {
                            enqueue(callee.getMethod(), method);
                        }
                    }
                }
            }
        }
    }

    /**
     * Whether the static initializer of the class was walked by this check, so it is reachable from {@code main}
     * and free of allocation (when the build did not fail).
     */
    public boolean isCheckedInitializer(String className) {
        return parents.containsKey(new MethodReference(className, "<clinit>", ValueType.VOID));
    }

    private void enqueue(MethodReference method, MethodReference parent) {
        if (!method.getClassName().startsWith(RUNTIME_PACKAGE) && !parents.containsKey(method)) {
            parents.put(method, parent);
            queue.add(method);
        }
    }

    private void scan(DependencyAgent agent, MethodReference reference) {
        ClassReader cls = agent.getClassSource().get(reference.getClassName());
        MethodReader method = cls != null ? cls.getMethod(reference.getDescriptor()) : null;
        ProgramReader program = method != null ? method.getProgram() : null;
        if (program == null) {
            return;
        }
        // Function.get(type, class, name) is resolved at compile time (FunctionIntrinsic): the class literals passed
        // to it create no Class object, so they are not reported
        Set<Integer> functionArguments = new HashSet<>();
        InstructionReader arguments = new AbstractInstructionReader() {
            @Override
            public void invoke(VariableReader receiver, VariableReader instance, MethodReference callee,
                    List<? extends VariableReader> args, InvocationType type) {
                if (callee.getClassName().equals(FUNCTION) && callee.getName().equals("get")) {
                    for (VariableReader arg : args) {
                        functionArguments.add(arg.getIndex());
                    }
                }
            }
        };
        for (int i = 0; i < program.basicBlockCount(); ++i) {
            program.basicBlockAt(i).readAllInstructions(arguments);
        }
        InstructionReader reader = new Scanner(agent, reference, functionArguments);
        for (int i = 0; i < program.basicBlockCount(); ++i) {
            if (!program.basicBlockAt(i).readTryCatchBlocks().isEmpty()) {
                report(agent, reference, null, "try/catch");
            }
            program.basicBlockAt(i).readAllInstructions(reader);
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
                what + " is not allowed in no-GC code, in {{m0}}" + chain, method);
    }

    private class Scanner extends AbstractInstructionReader {
        private final DependencyAgent agent;
        private final MethodReference method;
        private final Set<Integer> functionArguments;
        private TextLocation currentLocation;

        Scanner(DependencyAgent agent, MethodReference method, Set<Integer> functionArguments) {
            this.agent = agent;
            this.method = method;
            this.functionArguments = functionArguments;
        }

        @Override
        public void location(TextLocation location) {
            currentLocation = location;
        }

        @Override
        public void create(VariableReader receiver, String type) {
            report(agent, method, currentLocation, "new " + type);
        }

        @Override
        public void createArray(VariableReader receiver, ValueType itemType, VariableReader size) {
            report(agent, method, currentLocation, "new array");
        }

        @Override
        public void createArray(VariableReader receiver, ValueType itemType,
                List<? extends VariableReader> dimensions) {
            report(agent, method, currentLocation, "new array");
        }

        @Override
        public void cloneArray(VariableReader receiver, VariableReader array) {
            report(agent, method, currentLocation, "array clone");
        }

        @Override
        public void classConstant(VariableReader receiver, ValueType cst) {
            if (!functionArguments.contains(receiver.getIndex())) {
                report(agent, method, currentLocation, "class literal");
            }
        }

        @Override
        public void raise(VariableReader exception) {
            report(agent, method, currentLocation, "throw");
        }

        @Override
        public void monitorEnter(VariableReader objectRef) {
            report(agent, method, currentLocation, "synchronized");
        }

        @Override
        public void initClass(String className) {
            enqueue(new MethodReference(className, "<clinit>", ValueType.VOID), method);
        }
    }
}
