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

/** P0: the program itself allocates nothing; it computes with primitives and prints through C's putchar. */
public final class NoAlloc {
    private NoAlloc() {
    }

    @Import(name = "putchar")
    @Include("stdio.h")
    static native int putchar(int c);

    public static void main(String[] args) {
        int x = 0;
        for (int i = 1; i <= 1000; i++) {
            x = x * 31 + i;
        }
        printLong(x);
        putchar('\n');
    }

    static void printLong(long v) {
        if (v < 0) {
            putchar('-');
            v = -v;
        }
        if (v >= 10) {
            printLong(v / 10);
        }
        putchar((int) ('0' + v % 10));
    }
}
