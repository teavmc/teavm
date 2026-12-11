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

/**
 * Strict no-GC: every System.out and System.err print call that compiles without a heap. The output must be the
 * same bytes in all three modes (normal, epsilon, none).
 */
public final class PrintAll {
    private PrintAll() {
    }

    static String nothing;

    // one literal (javac folds the constants): 511 letters, then an emoji whose high surrogate is the last char of
    // the 512-char chunk that PrintStream's encoder works in, then one more letter
    static final String X63 = "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx";
    static final String X64 = X63 + "x";
    static final String ACROSS_CHUNKS = X64 + X64 + X64 + X64 + X64 + X64 + X64 + X63 + "😀y";

    public static void main(String[] args) {
        System.out.println("Hello, world");
        System.out.print("a");
        System.out.print('b');
        System.out.print(42);
        System.out.print(Long.MIN_VALUE);
        System.out.print(true);
        System.out.println();
        System.out.println(Integer.MIN_VALUE);
        System.out.println(Long.MAX_VALUE);
        System.out.println(false);
        System.out.println('x');
        System.out.println(nothing);
        System.err.println("to err");
        System.out.println("café € 😀 lone:\ud800.");
        System.out.print('\ud83d');
        System.out.println('\ude00');
        System.out.println(ACROSS_CHUNKS);
        System.out.println("end");
    }
}
