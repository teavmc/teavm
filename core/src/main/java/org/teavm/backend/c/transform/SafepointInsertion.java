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
import org.teavm.model.instructions.InvocationType;
import org.teavm.model.instructions.InvokeInstruction;
import org.teavm.model.util.ProgramUtils;
import org.teavm.runtime.Threads;

/**
 * With real OS threads, puts a safepoint poll at the head of every loop of managed code, so that a loop which
 * neither allocates nor calls still lets a collection run. The poll is a managed call, so the live references
 * are on the shadow stack when it stops the thread; in C it is a load of a flag and a branch.
 */
public class SafepointInsertion {
    public static final MethodReference POLL = new MethodReference(Threads.class, "poll", void.class);

    public void apply(Program program) {
        if (program.basicBlockCount() == 0) {
            return;
        }
        var edges = GraphUtils.findBackEdges(ProgramUtils.buildControlFlowGraph(program));
        var headers = new BitSet();
        for (int i = 1; i < edges.length; i += 2) {
            headers.set(edges[i]);
        }
        for (int header = headers.nextSetBit(0); header >= 0; header = headers.nextSetBit(header + 1)) {
            var poll = new InvokeInstruction();
            poll.setType(InvocationType.SPECIAL);
            poll.setMethod(POLL);
            program.basicBlockAt(header).addFirst(poll);
        }
    }
}
