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
 * A thread spins in a loop that neither allocates nor calls, while another needs a collection. Without a safepoint
 * poll on loop back edges the collector waits for the spinner forever.
 */
final class SpinTest {
    static volatile boolean stop;
    static volatile long spins;

    private SpinTest() {
    }

    static String run(int threadCount, int rounds) throws InterruptedException {
        stop = false;
        var spinner = new Thread(() -> {
            long count = 0;
            while (!stop) {
                count++;
            }
            spins = count;
        });
        spinner.start();
        Thread.sleep(50);
        AllocTest.work(1, rounds * 5);
        System.gc();
        stop = true;
        spinner.join();
        return "spinner looped " + spins + " times and let collections through";
    }
}
