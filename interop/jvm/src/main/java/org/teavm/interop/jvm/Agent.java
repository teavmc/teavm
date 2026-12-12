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
package org.teavm.interop.jvm;

import java.lang.instrument.Instrumentation;

/**
 * Runs teavmc code (written against {@code org.teavm.interop}) on a plain JVM: {@code -javaagent:<this jar>
 * --enable-native-access=ALL-UNNAMED}. Native memory goes through FFM, every access checked against the blocks
 * {@code malloc} handed out; {@code @Import} functions bind through the FFM linker. TeaVM itself reads the original
 * class files, so the C build is unchanged. With {@code =include=<package or class prefix>} only those classes are
 * rewritten, besides {@code Address} and {@code Structure} themselves.
 */
public final class Agent {
    private Agent() {
    }

    public static void premain(String args, Instrumentation instrumentation) {
        var include = "";
        if (args != null) {
            if (!args.startsWith("include=")) {
                throw new IllegalArgumentException("teavmc-jvm: unknown agent option " + args);
            }
            include = args.substring("include=".length()).replace('.', '/');
        }
        instrumentation.addTransformer(new Rewriter(include));
    }
}
