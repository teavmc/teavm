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

/** A bounded queue built on wait/notifyAll, with producers and consumers; every item arrives exactly once. */
final class QueueTest {
    private QueueTest() {
    }

    static final class BoundedQueue {
        final int[] items = new int[16];
        int head;
        int size;

        synchronized void put(int item) throws InterruptedException {
            while (size == items.length) {
                wait();
            }
            items[(head + size) % items.length] = item;
            size++;
            notifyAll();
        }

        synchronized int take() throws InterruptedException {
            while (size == 0) {
                wait();
            }
            var item = items[head];
            head = (head + 1) % items.length;
            size--;
            notifyAll();
            return item;
        }
    }

    static String run(int threadCount, int rounds) throws InterruptedException {
        var producers = Math.max(1, threadCount / 2);
        var consumers = Math.max(1, threadCount - producers);
        var perProducer = 5000 * rounds;
        var total = producers * perProducer;
        var queue = new BoundedQueue();
        var seen = new int[total];
        var threads = new Thread[producers + consumers];
        for (int p = 0; p < producers; ++p) {
            int index = p;
            threads[p] = new Thread(() -> {
                try {
                    for (int i = 0; i < perProducer; ++i) {
                        queue.put(index * perProducer + i);
                    }
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            });
        }
        var share = total / consumers;
        for (int c = 0; c < consumers; ++c) {
            var count = c == consumers - 1 ? total - share * (consumers - 1) : share;
            threads[producers + c] = new Thread(() -> {
                try {
                    for (int i = 0; i < count; ++i) {
                        var item = queue.take();
                        synchronized (seen) {
                            seen[item]++;
                        }
                    }
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            });
        }
        ThreadsTest.startAll(threads);
        ThreadsTest.joinAll(threads);
        for (int i = 0; i < total; ++i) {
            if (seen[i] != 1) {
                return "FAIL queue item " + i + " seen " + seen[i] + " times";
            }
        }
        return producers + " producers, " + consumers + " consumers, " + total + " items";
    }
}
