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

/** Makes the heap grow and shrink with mixed object sizes, and checks that what survives is intact. */
public final class HeapStress {
    private HeapStress() {
    }

    static final class Node {
        final int value;
        final int[] data;
        Node next;

        Node(int value, int[] data, Node next) {
            this.value = value;
            this.data = data;
            this.next = next;
        }
    }

    private static int seed = 12345;

    private static int random(int bound) {
        seed = seed * 1103515245 + 12345;
        return (seed >>> 16) % bound;
    }

    public static void main(String[] args) {
        int rounds = args.length > 0 ? Integer.parseInt(args[0]) : 300;
        Node[] kept = new Node[256];
        for (int r = 0; r < rounds; r++) {
            Node head = null;
            int count = (random(12) + 1) * 4000;
            for (int i = 0; i < count; i++) {
                int[] data = new int[random(random(50) == 0 ? 2000 : 12)];
                if (data.length > 0) {
                    data[data.length - 1] = i;
                }
                head = new Node(i, data, head);
                if (random(997) == 0) {
                    kept[random(kept.length)] = new Node(i, data, null);
                }
            }
            check(head, r);
            for (Node node : kept) {
                if (node != null) {
                    check(node, r);
                }
            }
            if (random(5) == 0) {
                head = null;
                if (random(3) == 0) {
                    kept = new Node[256];
                }
                System.gc();
            }
        }
        System.out.println("ok " + rounds);
    }

    private static void check(Node node, int round) {
        for (; node != null; node = node.next) {
            if (node.data.length > 0 && node.data[node.data.length - 1] != node.value) {
                throw new AssertionError("corrupted in round " + round);
            }
        }
    }
}
