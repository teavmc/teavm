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

import org.teavm.interop.Address;
import org.teavm.interop.Function;
import org.teavm.interop.c.NoGcThreads;

/**
 * Level 2: a worker that breaks each rule once. The build must fail and name every one of them, with the chain
 * back to the thread's entry; main itself may do all of these.
 */
public final class WorkersRefused {
    private WorkersRefused() {
    }

    static int counter;
    static Object shared = new Object();
    static final int LIMIT = 10;

    static final class Helper {
        static final long BASE = System.nanoTime();

        static long base() {
            return BASE;
        }
    }

    public static void main(String[] args) {
        long t = NoGcThreads.start(Function.get(NoGcThreads.Entry.class, WorkersRefused.class, "work"), null);
        NoGcThreads.join(t);
        counter++;
        System.out.println("main may do all of it: " + shared + " " + counter);
    }

    static void work(Address argument) {
        int[] array = new int[LIMIT];
        counter++;
        Object o = shared;
        String s = "literal";
        long b = Helper.base();
        deeper(array.length + s.length() + (o == null ? 0 : 1) + (int) b);
    }

    static void deeper(int value) {
        synchronized (WorkersRefused.class) {
            if (value < 0) {
                throw new IllegalStateException();
            }
        }
    }
}
