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
package pipeline;

import org.teavm.interop.Address;
import org.teavm.interop.Function;
import org.teavm.interop.c.NoGcThreads;

/**
 * The ring under contention: a producer thread pushes items through a ring of four slots, so it is full and empty
 * many times over, and a consumer thread checks every item's sequence number and contents. Results in a native
 * block: ring (0), items checked (8), items wrong (16), items out of order (24), times the producer found it full
 * (32), times the consumer found it empty (40).
 */
public final class RingCheck {
    private RingCheck() {
    }

    static final int ITEMS = 2_000_000;
    static final int WORDS = 6;

    public static void main(String[] args) {
        Address block = Ring.malloc(64);
        for (int i = 0; i < 64; i += 8) {
            block.add(i).putLong(0);
        }
        block.putAddress(Ring.create(4, WORDS * 8));
        long producer = NoGcThreads.start(Function.get(NoGcThreads.Entry.class, RingCheck.class, "produce"), block);
        long consumer = NoGcThreads.start(Function.get(NoGcThreads.Entry.class, RingCheck.class, "consume"), block);
        NoGcThreads.join(producer);
        NoGcThreads.join(consumer);
        long checked = block.add(8).getLong();
        long wrong = block.add(16).getLong();
        long outOfOrder = block.add(24).getLong();
        System.out.println("items " + checked + ", wrong " + wrong + ", out of order " + outOfOrder
                + "; producer found the ring full " + block.add(32).getLong() + " times, consumer found it empty "
                + block.add(40).getLong() + " times");
        System.out.println(checked == ITEMS && wrong == 0 && outOfOrder == 0 ? "OK" : "MISMATCH");
        Ring.destroy(block.getAddress());
        Ring.free(block);
    }

    static void produce(Address block) {
        Address ring = block.getAddress();
        long full = 0;
        for (long seq = 0; seq < ITEMS; ++seq) {
            Address data = Ring.claim(ring);
            while (data.toLong() == 0) {
                ++full;
                data = Ring.claim(ring);
            }
            for (int w = 0; w < WORDS; ++w) {
                data.add(w * 8).putLong(word(seq, w));
            }
            Ring.publish(ring);
        }
        block.add(32).putLong(full);
    }

    static void consume(Address block) {
        Address ring = block.getAddress();
        long checked = 0;
        long wrong = 0;
        long outOfOrder = 0;
        long empty = 0;
        for (long seq = 0; seq < ITEMS; ++seq) {
            Address data = Ring.peek(ring);
            while (data.toLong() == 0) {
                ++empty;
                data = Ring.peek(ring);
            }
            if (Ring.sequence(data) != seq) {
                ++outOfOrder;
            }
            for (int w = 0; w < WORDS; ++w) {
                if (data.add(w * 8).getLong() != word(seq, w)) {
                    ++wrong;
                    break;
                }
            }
            ++checked;
            Ring.release(ring);
        }
        block.add(8).putLong(checked);
        block.add(16).putLong(wrong);
        block.add(24).putLong(outOfOrder);
        block.add(40).putLong(empty);
    }

    static long word(long seq, int w) {
        return (seq + 1) * 0x9E3779B97F4A7C15L + w * 0x632BE59BD9B4E019L;
    }
}
