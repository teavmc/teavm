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

import org.teavm.model.ClassHolder;
import org.teavm.model.ClassHolderTransformer;
import org.teavm.model.ClassHolderTransformerContext;
import org.teavm.model.MethodHolder;
import org.teavm.model.emit.ProgramEmitter;
import org.teavm.runtime.EpsilonGC;
import org.teavm.runtime.GC;

/**
 * teavmc's Epsilon mode: rewrites {@link GC} so that it never collects. {@code getNextChunk}, the only path from
 * allocation into a collection, calls {@link EpsilonGC} instead; the collection entry points the C target links
 * and exports ({@code collectGarbage}, {@code collectGarbageFull}, {@code fixHeap}, {@code tryShrink}) do nothing.
 * Mark, sweep and defragmentation are then unreachable, so they are not linked.
 */
public class EpsilonGCTransformer implements ClassHolderTransformer {
    @Override
    public void transformClass(ClassHolder cls, ClassHolderTransformerContext context) {
        if (!cls.getName().equals(GC.class.getName())) {
            return;
        }
        for (MethodHolder method : cls.getMethods()) {
            switch (method.getName()) {
                case "getNextChunk": {
                    ProgramEmitter pe = ProgramEmitter.create(method, context.getHierarchy());
                    pe.invoke(EpsilonGC.class, "getNextChunk", pe.var(1, int.class));
                    pe.exit();
                    break;
                }
                case "collectGarbage":
                case "collectGarbageFull":
                case "fixHeap":
                case "tryShrink":
                    if (method.parameterCount() == 0) {
                        ProgramEmitter.create(method, context.getHierarchy()).exit();
                    }
                    break;
                default:
                    break;
            }
        }
    }
}
