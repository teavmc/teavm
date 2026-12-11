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

/**
 * TeaVM issue #1422 (the program given there): a Java int overflow in trailingDecimalZeros is signed overflow in the
 * generated C, and with gcc -O2 converting 0.5, 0.1, 0.02 or 2e8 to a string threw StringIndexOutOfBoundsException.
 */
public final class DoubleToString {
    private DoubleToString() {
    }

    public static void main(String[] args) {
        double[] values = { 0.5, 0.1, 0.02, 2e8, 0.25, 1.5 };
        for (double v : values) {
            try {
                System.out.println(v + " -> \"" + ("" + v) + "\"");
            } catch (RuntimeException e) {
                System.out.println(Double.doubleToLongBits(v) + " -> " + e);
            }
        }
    }
}
