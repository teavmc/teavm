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
package org.teavm.jvmnative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import org.teavm.junit.OnlyPlatform;
import org.teavm.junit.TeaVMTest;
import org.teavm.junit.TestPlatform;

@TeaVMTest
@OnlyPlatform(TestPlatform.C)
public class NativeCheckTest {
    @Test
    public void structuresCallbacksAndArrays() {
        assertEquals("""
                sizes 32 40
                fields -3 100000 1099511627776 7
                walk 5 true true true
                stride 40 100000
                cast 1099511627776
                sorted -7 0 3 41 1000
                through a field -1
                through a C pointer 1 false
                array 0 1 2 3
                strlen 3 n
                """, NativeCheck.run());
    }
}
