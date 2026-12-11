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
