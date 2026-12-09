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

import java.util.Set;
import org.teavm.dependency.AbstractDependencyListener;
import org.teavm.dependency.DependencyAgent;
import org.teavm.dependency.DependencyNode;
import org.teavm.dependency.MethodDependency;
import org.teavm.model.FieldReference;
import org.teavm.model.MethodReference;
import org.teavm.runtime.Threads;

/**
 * Objects that pass through the thread runtime's C code are invisible to the type analysis: the Thread handed to
 * {@code Threads.start} comes back as the thread entry's argument and as {@code currentJavaThread()}, and the
 * pending exception set by {@code setException} comes back from {@code getException}. Connect them, so that
 * virtual calls on them keep their targets.
 */
public class ThreadsDependencyListener extends AbstractDependencyListener {
    private static final Set<String> ATOMICS = Set.of("java.util.concurrent.atomic.AtomicInteger",
            "java.util.concurrent.atomic.AtomicLong", "java.util.concurrent.atomic.AtomicBoolean",
            "java.util.concurrent.atomic.AtomicReference");
    private DependencyNode threads;
    private DependencyNode exceptions;

    @Override
    public void started(DependencyAgent agent) {
        threads = agent.createNode();
        exceptions = agent.createNode();
    }

    // The threads-mode methods of the atomics reach their field only through Threads.fieldAddress, which the
    // analysis cannot see; without this a class whose constructor does not write the field would lose it.
    @Override
    public void classReached(DependencyAgent agent, String className) {
        if (ATOMICS.contains(className)) {
            agent.linkField(new FieldReference(className, "value"));
        }
    }

    @Override
    public void methodReached(DependencyAgent agent, MethodDependency method) {
        if (!method.getMethod().getOwnerName().equals(Threads.class.getName())) {
            return;
        }
        switch (method.getMethod().getName()) {
            case "start": {
                method.getVariable(1).connect(threads);
                var entry = agent.linkMethod(new MethodReference("java.lang.Thread", ThreadsTransformer.THREAD_ENTRY));
                threads.connect(entry.getVariable(1));
                entry.use();
                break;
            }
            case "currentJavaThread":
                threads.connect(method.getResult());
                break;
            case "setException":
                method.getVariable(1).connect(exceptions);
                break;
            case "getException":
                exceptions.connect(method.getResult());
                break;
        }
    }
}
