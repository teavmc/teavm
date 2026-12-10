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
package nogcexp;

import org.teavm.interop.Import;
import org.teavm.interop.c.Include;

/** Strict no-GC: a failed null check must stop the program with a message, not crash it. */
public final class NullAbort {
    private NullAbort() {
    }

    static final class Holder {
        int value;
    }

    static Holder holder;

    @Import(name = "putchar")
    @Include("stdio.h")
    static native int putchar(int c);

    public static void main(String[] args) {
        putchar('a');
        putchar('\n');
        putchar('0' + holder.value);
        putchar('\n');
    }
}
