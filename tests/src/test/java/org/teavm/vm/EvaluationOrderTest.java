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
package org.teavm.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.teavm.junit.EachTestCompiledSeparately;
import org.teavm.junit.TeaVMTest;

/**
 * Java evaluates the arguments of a call and the operands of an operator left to right. In C the order is the
 * compiler's: gcc evaluates call arguments right to left, MSVC also the operands of an operator.
 */
@TeaVMTest
@EachTestCompiledSeparately
public class EvaluationOrderTest {
    private static StringBuilder log = new StringBuilder();
    private static int field;

    interface Op {
        int apply(int a, int b, int c);
    }

    static class Sum implements Op {
        @Override
        public int apply(int a, int b, int c) {
            return a + b + c;
        }
    }

    static class Digits implements Op {
        @Override
        public int apply(int a, int b, int c) {
            return a * 100 + b * 10 + c;
        }
    }

    private static int t(int tag) {
        log.append(tag);
        return tag;
    }

    private static long l(int tag) {
        log.append(tag);
        return tag;
    }

    private static String take() {
        var result = log.toString();
        log.setLength(0);
        return result;
    }

    // recursive, so that it stays a call
    private static int digits(int depth, int a, int b) {
        return depth <= 0 ? a * 10 + b : digits(depth - 1, a, b);
    }

    private static long longs(int depth, long a, long b, long c) {
        return depth <= 0 ? a * 100 + b * 10 + c : longs(depth - 1, a, b, c);
    }

    private static int bump() {
        field += 5;
        return 1;
    }

    @Test
    public void callArguments() {
        take();
        Op op = log.length() == 0 ? new Digits() : new Sum();
        assertEquals(123, op.apply(t(1), t(2), t(3)));
        assertEquals("123", take());
        assertEquals(12, digits(3, t(1), t(2)));
        assertEquals("12", take());
        assertEquals(123L, longs(2, l(1), l(2), l(3)));
        assertEquals("123", take());
    }

    @Test
    public void operatorOperands() {
        take();
        assertEquals(-1, t(1) - t(2));
        assertEquals("12", take());
        assertEquals(0, t(1) & t(2) & t(3));
        assertEquals("123", take());
        assertEquals(7, t(1) + t(2) * t(3));
        assertEquals("123", take());
        assertTrue(t(1) < t(2));
        assertEquals("12", take());
    }

    @Test
    public void fieldReadBeforeCall() {
        field = 10;
        assertEquals(11, field + bump());
        assertEquals(15, field);
    }
}
