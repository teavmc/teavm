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
package org.teavm.backend.c.transform;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.teavm.model.BasicBlock;
import org.teavm.model.ClassHolder;
import org.teavm.model.ClassHolderTransformer;
import org.teavm.model.ClassHolderTransformerContext;
import org.teavm.model.FieldReference;
import org.teavm.model.Incoming;
import org.teavm.model.Instruction;
import org.teavm.model.MethodHolder;
import org.teavm.model.MethodReference;
import org.teavm.model.Phi;
import org.teavm.model.Program;
import org.teavm.model.ValueType;
import org.teavm.model.Variable;
import org.teavm.model.emit.ProgramEmitter;
import org.teavm.model.instructions.GetFieldInstruction;
import org.teavm.model.instructions.InvocationType;
import org.teavm.model.instructions.InvokeInstruction;
import org.teavm.model.util.UsageExtractor;
import org.teavm.runtime.ExceptionHandling;
import org.teavm.runtime.NoGC;

/**
 * teavmc's strict no-GC mode ({@code --gc none}): the runtime's throw entry points, which the null, bounds,
 * division and cast checks call, abort with the kind of check instead of creating an exception object. Exception
 * classes, stack traces and the unwinding code are then unreachable and not linked.
 */
public class NoGCTransformer implements ClassHolderTransformer {
    @Override
    public void transformClass(ClassHolder cls, ClassHolderTransformerContext context) {
        if (cls.getName().equals(Class.class.getName())) {
            // A class object (getClass, reflection) is created on the heap; the reflection support links this
            // method for every program, and its body would need the allocator, which is not linked.
            for (MethodHolder method : cls.getMethods()) {
                if (method.getName().equals("createClass") && method.getProgram() != null) {
                    ProgramEmitter pe = ProgramEmitter.create(method, context.getHierarchy());
                    pe.invoke(NoGC.class, "abort", pe.constant(NoGC.CLASS_OBJECT));
                    pe.constantNull(method.getResultType()).returnValue();
                }
            }
            return;
        }
        if (!cls.getName().equals(ExceptionHandling.class.getName())) {
            for (MethodHolder method : cls.getMethods()) {
                if (method.getProgram() != null) {
                    rewritePrints(method.getProgram());
                }
            }
            return;
        }
        for (MethodHolder method : cls.getMethods()) {
            if (method.parameterCount() != 0 || method.getProgram() == null) {
                continue;
            }
            int kind = kindOf(method.getName());
            if (kind < 0) {
                continue;
            }
            ProgramEmitter pe = ProgramEmitter.create(method, context.getHierarchy());
            pe.invoke(NoGC.class, "abort", pe.constant(kind));
            pe.exit();
        }
    }

    /**
     * {@code System.out.println("...")} and the other print calls of {@link NoGC} write without a heap: each call on
     * {@code System.out} or {@code System.err} becomes a static call of the {@code NoGC} method with the same name
     * and descriptor. The read of the stream is then removed when nothing else uses it, so neither
     * {@code System}'s initializer nor {@code PrintStream} is reached. Any other use of the stream (printf, a double,
     * passing the stream on) keeps it, and the no-GC check refuses it as before.
     */
    private static void rewritePrints(Program program) {
        Set<Variable> streams = new HashSet<>();
        List<Instruction> streamReads = new ArrayList<>();
        for (BasicBlock block : program.getBasicBlocks()) {
            for (Instruction insn : block) {
                Variable stream = readStandardStream(insn);
                if (stream != null) {
                    streams.add(stream);
                    streamReads.add(insn);
                }
            }
        }
        if (streams.isEmpty()) {
            return;
        }

        Set<Variable> stillUsed = new HashSet<>();
        UsageExtractor usage = new UsageExtractor();
        for (BasicBlock block : program.getBasicBlocks()) {
            for (Phi phi : block.getPhis()) {
                for (Incoming incoming : phi.getIncomings()) {
                    if (streams.contains(incoming.getValue())) {
                        stillUsed.add(incoming.getValue());
                    }
                }
            }
            for (Instruction insn : block) {
                if (insn instanceof InvokeInstruction) {
                    InvokeInstruction invoke = (InvokeInstruction) insn;
                    if (invoke.getType() == InvocationType.VIRTUAL && streams.contains(invoke.getInstance())
                            && isNoGcPrint(invoke.getMethod())) {
                        InvokeInstruction direct = new InvokeInstruction();
                        direct.setType(InvocationType.SPECIAL);
                        direct.setMethod(new MethodReference(NoGC.class.getName(),
                                invoke.getMethod().getDescriptor()));
                        direct.setArguments(invoke.getArguments().toArray(new Variable[0]));
                        direct.setLocation(invoke.getLocation());
                        invoke.replace(direct);
                        continue;
                    }
                }
                insn.acceptVisitor(usage);
                for (Variable used : usage.getUsedVariables()) {
                    if (streams.contains(used)) {
                        stillUsed.add(used);
                    }
                }
            }
        }

        for (Instruction read : streamReads) {
            Variable stream = read instanceof GetFieldInstruction
                    ? ((GetFieldInstruction) read).getReceiver()
                    : ((InvokeInstruction) read).getReceiver();
            if (!stillUsed.contains(stream)) {
                read.delete();
            }
        }
    }

    // System.out or System.err: a static field read, or the call that the classlib's SystemClassTransformer puts
    // in its place (whichever runs first)
    private static Variable readStandardStream(Instruction insn) {
        if (insn instanceof GetFieldInstruction) {
            GetFieldInstruction read = (GetFieldInstruction) insn;
            FieldReference field = read.getField();
            if (read.getInstance() == null && field.getClassName().equals("java.lang.System")
                    && (field.getFieldName().equals("out") || field.getFieldName().equals("err"))) {
                return read.getReceiver();
            }
        } else if (insn instanceof InvokeInstruction) {
            InvokeInstruction call = (InvokeInstruction) insn;
            MethodReference method = call.getMethod();
            if (call.getInstance() == null && method.getClassName().equals("java.lang.System")
                    && method.parameterCount() == 0
                    && (method.getName().equals("out") || method.getName().equals("err"))) {
                return call.getReceiver();
            }
        }
        return null;
    }

    private static boolean isNoGcPrint(MethodReference method) {
        if (!method.getClassName().equals("java.io.PrintStream") || method.getReturnType() != ValueType.VOID) {
            return false;
        }
        boolean println = method.getName().equals("println");
        if (!println && !method.getName().equals("print")) {
            return false;
        }
        if (method.parameterCount() == 0) {
            return println;
        }
        if (method.parameterCount() != 1) {
            return false;
        }
        ValueType type = method.parameterType(0);
        return type == ValueType.CHARACTER || type == ValueType.INTEGER || type == ValueType.LONG
                || type == ValueType.BOOLEAN || type.isObject(String.class);
    }

    private static int kindOf(String methodName) {
        switch (methodName) {
            case "throwClassCastException":
                return NoGC.CLASS_CAST;
            case "throwNullPointerException":
                return NoGC.NULL_POINTER;
            case "throwArrayIndexOutOfBoundsException":
                return NoGC.ARRAY_INDEX;
            case "throwArithmeticException":
                return NoGC.ARITHMETIC;
            default:
                return -1;
        }
    }
}
