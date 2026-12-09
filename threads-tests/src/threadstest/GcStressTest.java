/*
 *  Copyright 2026 jarrunner contributors.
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
package threadstest;

/**
 * Each thread keeps a long-lived linked list whose nodes carry a checksum of their data, and churns garbage around
 * it; one more thread calls System.gc() in a loop. A missed root or a bad relocation shows up as a checksum mismatch.
 */
final class GcStressTest {
    static volatile boolean stop;
    static volatile int collections;

    private GcStressTest() {
    }

    static final class Node {
        Node next;
        int[] data;
        long sum;
    }

    static String run(int threadCount, int rounds) throws InterruptedException {
        var errors = new int[threadCount];
        var threads = new Thread[threadCount];
        for (int i = 0; i < threadCount; ++i) {
            int index = i;
            threads[i] = new Thread(() -> errors[index] = work(index, rounds));
        }
        var collector = new Thread(() -> {
            while (!stop) {
                System.gc();
                collections++;
                Thread.yield();
            }
        });
        stop = false;
        collector.start();
        ThreadsTest.startAll(threads);
        ThreadsTest.joinAll(threads);
        stop = true;
        collector.join();
        for (int i = 0; i < threadCount; ++i) {
            if (errors[i] != 0) {
                return "FAIL gc thread " + i + " found " + errors[i] + " corrupted nodes";
            }
        }
        return threadCount + " threads x " + rounds + " rounds, " + collections + " explicit GCs";
    }

    static int work(int seed, int rounds) {
        var random = seed * 7919 + 1;
        Node head = null;
        int errors = 0;
        for (int iteration = 0; iteration < rounds * 40; ++iteration) {
            for (int i = 0; i < 50; ++i) {
                var node = new Node();
                node.data = new int[1 + (random & 63)];
                for (int j = 0; j < node.data.length; ++j) {
                    random = random * 1103515245 + 12345;
                    node.data[j] = random;
                    node.sum += random;
                }
                node.next = head;
                head = node;
            }
            for (int i = 0; i < 300; ++i) {
                var garbage = new byte[64 + (i & 255)];
                garbage[0] = (byte) i;
                var text = "g" + i + "-" + iteration;
                if (text.length() == 0 || garbage[0] != (byte) i) {
                    errors++;
                }
            }
            errors += verify(head);
            head = trim(head, 400);
        }
        return errors;
    }

    static int verify(Node head) {
        int errors = 0;
        for (var node = head; node != null; node = node.next) {
            long sum = 0;
            for (var value : node.data) {
                sum += value;
            }
            if (sum != node.sum) {
                errors++;
            }
        }
        return errors;
    }

    static Node trim(Node head, int keep) {
        var node = head;
        for (int i = 1; i < keep && node != null; ++i) {
            node = node.next;
        }
        if (node != null) {
            node.next = null;
        }
        return head;
    }
}
