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
package ubrepro;

import java.util.BitSet;
import java.util.regex.Pattern;

/**
 * TeaVM issue #1411: Java int overflow inside Integer.bitCount is signed overflow in the generated C, and clang -O2
 * returned 2 too few when bits 31 and 30 are both set. The values are parsed at run time so no compiler can fold them.
 */
public final class BitCount {
    private BitCount() {
    }

    public static void main(String[] args) {
        for (var hex : new String[] { "ffffffff", "ffff0000", "c0000000", "7fffffff" }) {
            var value = Integer.parseUnsignedInt(hex, 16);
            System.out.println("Integer.bitCount(0x" + hex + ") = " + Integer.bitCount(value));
        }
        var set = new BitSet();
        set.set(Integer.parseInt("62"));
        set.set(Integer.parseInt("63"));
        System.out.println("BitSet {62, 63}: cardinality() = " + set.cardinality());
        try {
            Pattern.compile("[^>]+");
            System.out.println("Pattern.compile(\"[^>]+\"): ok");
        } catch (RuntimeException e) {
            System.out.println("Pattern.compile(\"[^>]+\"): " + e);
        }
    }
}
