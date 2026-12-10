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
 * P2: allocation-heavy. Builds and drops linked lists many times, so the collector runs often.
 * Prints a checksum (to compare builds) and the time taken.
 */
public final class AllocLoop {
    private AllocLoop() {
    }

    static final class Node {
        final int value;
        final Node next;

        Node(int value, Node next) {
            this.value = value;
            this.next = next;
        }
    }

    public static void main(String[] args) {
        int rounds = args.length > 0 ? Integer.parseInt(args[0]) : 200;
        long start = System.nanoTime();
        long checksum = 0;
        for (int r = 0; r < rounds; r++) {
            Node head = null;
            for (int i = 0; i < 100_000; i++) {
                head = new Node(i ^ r, head);
            }
            for (Node n = head; n != null; n = n.next) {
                checksum += n.value;
            }
        }
        long ms = (System.nanoTime() - start) / 1_000_000;
        System.out.println("checksum " + checksum);
        System.out.println("ms " + ms);
    }
}
