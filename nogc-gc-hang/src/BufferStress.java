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

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/**
 * Direct buffers under the collector. "leak" drops many large direct buffers: their native memory must come back
 * (watch the peak memory from outside). "keep" holds a filled buffer, a slice and an int view through promotion,
 * minor and full collections and fresh direct allocations, and checks the bytes through each: a collector that
 * frees the native memory of a live buffer lets the fresh allocations overwrite it.
 */
public final class BufferStress {
    private static final int KEEP_SIZE = 64 * 1024;
    private static final int SLICE_FROM = 1024;

    private BufferStress() {
    }

    private static Object sink;

    public static void main(String[] args) {
        String part = args.length > 0 ? args[0] : "keep";
        int rounds = args.length > 1 ? Integer.parseInt(args[1]) : 2000;
        if (part.equals("leak")) {
            leak(rounds);
        } else {
            keep(rounds);
        }
    }

    private static void leak(int rounds) {
        long sum = 0;
        for (int r = 0; r < rounds; r++) {
            ByteBuffer buffer = ByteBuffer.allocateDirect(1 << 20);
            // one write per page: a C compiler may turn malloc plus zero-fill into calloc, which leaves
            // untouched pages out of the process's memory and would hide a leak
            for (int i = r % 4096; i < (1 << 20); i += 4096) {
                buffer.put(i, (byte) r);
            }
            sum += buffer.get(r % 4096);
            garbage(64 * 1024);
        }
        System.out.println("ok leak " + rounds + " " + sum);
    }

    private static void keep(int rounds) {
        ByteBuffer keep = ByteBuffer.allocateDirect(KEEP_SIZE);
        for (int i = 0; i < KEEP_SIZE; i++) {
            keep.put(i, pattern(i));
        }
        keep.position(SLICE_FROM);
        ByteBuffer slice = keep.slice();
        keep.position(0);
        IntBuffer view = keep.asIntBuffer();
        System.gc();

        for (int r = 0; r < rounds; r++) {
            ByteBuffer other = ByteBuffer.allocateDirect(KEEP_SIZE);
            for (int i = 0; i < KEEP_SIZE; i += 64) {
                other.put(i, (byte) 0xAA);
            }
            garbage(16 * 1024);
            if (r % 100 == 99) {
                check(keep, slice, view, r);
            }
            if (r % 500 == 499) {
                System.gc();
            }
        }
        check(keep, slice, view, rounds);

        // Only the slice is left: it must keep the original's memory alive.
        keep = null;
        view = null;
        for (int r = 0; r < rounds; r++) {
            ByteBuffer other = ByteBuffer.allocateDirect(KEEP_SIZE);
            other.put(0, (byte) 0xAA);
            garbage(16 * 1024);
            if (r % 500 == 499) {
                System.gc();
            }
        }
        checkSlice(slice, rounds * 2);
        System.out.println("ok keep " + rounds);
    }

    private static byte pattern(int i) {
        return (byte) (i * 31 + 7);
    }

    private static void garbage(int bytes) {
        for (int i = 0; i < bytes / 256; i++) {
            sink = new int[60];
        }
    }

    private static void check(ByteBuffer keep, ByteBuffer slice, IntBuffer view, int round) {
        for (int i = 0; i < KEEP_SIZE; i++) {
            if (keep.get(i) != pattern(i)) {
                throw new AssertionError("buffer overwritten at " + i + " in round " + round);
            }
        }
        checkSlice(slice, round);
        ByteBuffer copy = ByteBuffer.allocate(4);
        for (int i = 0; i < KEEP_SIZE / 4; i += 97) {
            copy.putInt(0, view.get(i));
            for (int b = 0; b < 4; b++) {
                if (copy.get(b) != pattern(i * 4 + b)) {
                    throw new AssertionError("int view overwritten at " + (i * 4 + b) + " in round " + round);
                }
            }
        }
    }

    private static void checkSlice(ByteBuffer slice, int round) {
        for (int i = 0; i < KEEP_SIZE - SLICE_FROM; i++) {
            if (slice.get(i) != pattern(i + SLICE_FROM)) {
                throw new AssertionError("slice overwritten at " + i + " in round " + round);
            }
        }
    }
}
