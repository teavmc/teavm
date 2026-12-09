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

/** Many short threads, started and joined in batches; every one must have run exactly once. */
final class LifecycleTest {
    private LifecycleTest() {
    }

    static String run(int threadCount, int rounds) throws InterruptedException {
        var total = 1000 * rounds;
        var ran = new int[total];
        for (int start = 0; start < total; start += threadCount) {
            var batch = new Thread[Math.min(threadCount, total - start)];
            for (int i = 0; i < batch.length; ++i) {
                int index = start + i;
                batch[i] = new Thread(() -> {
                    var text = new StringBuilder();
                    for (int j = 0; j < 50; ++j) {
                        text.append(index).append(',');
                    }
                    ran[index] += text.length() > 0 ? 1 : 0;
                });
            }
            ThreadsTest.startAll(batch);
            ThreadsTest.joinAll(batch);
            for (var thread : batch) {
                if (thread.isAlive()) {
                    return "FAIL lifecycle a joined thread is still alive";
                }
            }
        }
        for (int i = 0; i < total; ++i) {
            if (ran[i] != 1) {
                return "FAIL lifecycle thread " + i + " ran " + ran[i] + " times";
            }
        }
        return total + " threads, " + threadCount + " at a time";
    }
}
