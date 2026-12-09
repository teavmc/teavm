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

import java.util.BitSet;
import org.teavm.common.GraphUtils;
import org.teavm.model.MethodReference;
import org.teavm.model.Program;
import org.teavm.model.instructions.BranchingCondition;
import org.teavm.model.instructions.BranchingInstruction;
import org.teavm.model.instructions.InvocationType;
import org.teavm.model.instructions.InvokeInstruction;
import org.teavm.model.instructions.JumpInstruction;
import org.teavm.model.util.BasicBlockSplitter;
import org.teavm.model.util.ProgramUtils;
import org.teavm.runtime.Threads;

/**
 * With real OS threads, every loop header of managed code gets {@code if (Threads.gcRequested()) Threads.block();},
 * so that a loop which neither allocates nor calls still lets a collection run. The test is an unmanaged call
 * (a load of a flag); only {@code block()}, in its own block, is a managed call, so the live references are spilled
 * to the shadow stack on the slow path alone. (A single managed poll spilled them on every iteration: +40% on an
 * allocation-heavy loop.)
 */
public class SafepointInsertion {
    public static final MethodReference REQUESTED = new MethodReference(Threads.class, "gcRequested", boolean.class);
    public static final MethodReference BLOCK = new MethodReference(Threads.class, "block", void.class);

    public void apply(Program program) {
        if (program.basicBlockCount() == 0) {
            return;
        }
        var edges = GraphUtils.findBackEdges(ProgramUtils.buildControlFlowGraph(program));
        var headers = new BitSet();
        for (int i = 1; i < edges.length; i += 2) {
            headers.set(edges[i]);
        }
        if (headers.isEmpty()) {
            return;
        }
        var splitter = new BasicBlockSplitter(program);
        for (int index = headers.nextSetBit(0); index >= 0; index = headers.nextSetBit(index + 1)) {
            var header = program.basicBlockAt(index);
            var requested = new InvokeInstruction();
            requested.setType(InvocationType.SPECIAL);
            requested.setMethod(REQUESTED);
            requested.setReceiver(program.createVariable());
            header.addFirst(requested);
            var rest = splitter.split(header, requested);

            var slow = program.createBasicBlock();
            var block = new InvokeInstruction();
            block.setType(InvocationType.SPECIAL);
            block.setMethod(BLOCK);
            slow.add(block);
            var resume = new JumpInstruction();
            resume.setTarget(rest);
            slow.add(resume);

            var branch = new BranchingInstruction(BranchingCondition.NOT_EQUAL);
            branch.setOperand(requested.getReceiver());
            branch.setConsequent(slow);
            branch.setAlternative(rest);
            header.add(branch);
        }
        splitter.fixProgram();
    }
}
