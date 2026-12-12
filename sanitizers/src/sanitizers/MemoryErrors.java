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
package sanitizers;

import org.teavm.interop.Address;
import org.teavm.interop.Import;
import org.teavm.interop.c.Include;

/**
 * Controls for the AddressSanitizer job: each mode makes one error in native memory that plain C would let pass or
 * crash on later (overrun, after-free, leak, misaligned), and the sanitizer must report it; with no mode the program
 * is clean and must pass.
 */
public final class MemoryErrors {
    private MemoryErrors() {
    }

    @Import(name = "malloc")
    @Include("stdlib.h")
    static native Address malloc(long size);

    @Import(name = "free")
    @Include("stdlib.h")
    static native void free(Address memory);

    public static void main(String[] args) {
        var mode = args.length > 0 ? args[0] : "clean";
        var sum = switch (mode) {
            case "overrun" -> fill(17);
            case "after-free" -> afterFree();
            case "leak" -> leak();
            case "misaligned" -> misaligned();
            default -> fill(16);
        };
        System.out.println(mode + " sum=" + sum);
    }

    static long fill(int bytes) {
        var block = malloc(16);
        for (var i = 0; i < bytes; ++i) {
            block.add(i).putByte((byte) i);
        }
        var sum = 0L;
        for (var i = 0; i < 16; ++i) {
            sum += block.add(i).getByte();
        }
        free(block);
        return sum;
    }

    static long afterFree() {
        var block = malloc(16);
        block.add(8).putByte((byte) 7);
        free(block);
        return block.add(8).getByte();
    }

    static long leak() {
        var block = malloc(64);
        block.putLong(1);
        return block.getLong() + fill(16);
    }

    static long misaligned() {
        var block = malloc(16);
        block.putLong(0);
        block.add(8).putLong(0);
        var value = block.add(1).getLong();
        free(block);
        return value;
    }
}
