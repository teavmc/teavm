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

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import org.teavm.dependency.AbstractDependencyListener;
import org.teavm.dependency.DependencyAgent;
import org.teavm.interop.Export;
import org.teavm.model.ClassReader;
import org.teavm.model.MethodReader;
import org.teavm.model.MethodReference;

/**
 * teavmc, C backend: a static method marked {@link Export} in a reached class is linked, so a program can be built
 * as a library whose C callers use that name (as the Wasm GC target does). The runtime's own exports are linked by
 * the code that needs them, as before, so strict no-GC builds do not get the collector back.
 */
public class ExportedMethodsDependencyListener extends AbstractDependencyListener {
    private static final String RUNTIME_PACKAGE = "org.teavm.runtime.";
    private final Set<MethodReference> exported = new LinkedHashSet<>();

    /** The exported methods linked so far: entry points into the program besides {@code main}. */
    public Set<MethodReference> getExportedMethods() {
        return Collections.unmodifiableSet(exported);
    }

    @Override
    public void classReached(DependencyAgent agent, String className) {
        if (className.startsWith(RUNTIME_PACKAGE)) {
            return;
        }
        ClassReader cls = agent.getClassSource().get(className);
        if (cls == null) {
            return;
        }
        for (MethodReader method : cls.getMethods()) {
            if (method.getAnnotations().get(Export.class.getName()) != null && method.getProgram() != null) {
                exported.add(method.getReference());
                agent.linkMethod(method.getReference()).use();
            }
        }
    }
}
