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

/** One thread only: the cost of the threaded runtime on plain allocation-heavy code (compare builds). */
final class SingleThreadTest {
    private SingleThreadTest() {
    }

    static String run(int threadCount, int rounds) {
        long result = 0;
        for (int i = 0; i < rounds; ++i) {
            result += AllocTest.work(i, 20);
        }
        return "result " + result;
    }
}
