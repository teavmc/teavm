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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** What a class is to the rewriter, found from class files alone so that nothing gets loaded while rewriting. */
final class Kinds {
    enum Kind {
        ADDRESS, FUNCTION, STRUCTURE, OTHER
    }

    static final String INTEROP = "org/teavm/interop/";
    private static final Map<String, Kind> KNOWN = new ConcurrentHashMap<>(Map.of(
            INTEROP + "Address", Kind.ADDRESS, INTEROP + "Function", Kind.FUNCTION,
            INTEROP + "Structure", Kind.STRUCTURE, "java/lang/Object", Kind.OTHER));

    private Kinds() {
    }

    static Kind of(String name, ClassLoader loader) {
        var kind = KNOWN.get(name);
        if (kind != null) {
            return kind;
        }
        kind = Kind.OTHER;
        if (!name.startsWith("[") && !name.startsWith("java/") && !name.startsWith("jdk/")) {
            var source = loader != null ? loader : ClassLoader.getSystemClassLoader();
            try (var in = source.getResourceAsStream(name + ".class")) {
                if (in != null) {
                    var parent = ClassFile.of().parse(in.readAllBytes()).superclass();
                    if (parent.isPresent()) {
                        kind = of(parent.get().asInternalName(), loader);
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        KNOWN.put(name, kind);
        return kind;
    }
}
