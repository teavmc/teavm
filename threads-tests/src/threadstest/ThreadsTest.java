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
 * One native program, one test per argument. Prints "OK name detail" and exits 0, or "FAIL name detail" and
 * exits 1. Built by build.sh with TeaVM's C target and threads enabled; run.sh repeats each test.
 */
public final class ThreadsTest {
    private ThreadsTest() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.out.println("usage: threadstest <test> [threads] [rounds]");
            System.exit(2);
        }
        var threads = args.length > 1 ? Integer.parseInt(args[1]) : 4;
        var rounds = args.length > 2 ? Integer.parseInt(args[2]) : 1;
        var name = args[0];
        var start = System.currentTimeMillis();
        String detail;
        try {
            detail = run(name, threads, rounds);
        } catch (Throwable e) {
            System.out.println("FAIL " + name + " " + e);
            e.printStackTrace();
            System.exit(1);
            return;
        }
        var millis = System.currentTimeMillis() - start;
        if (detail.startsWith("FAIL")) {
            System.out.println(detail);
            System.exit(1);
        }
        System.out.println("OK " + name + " " + detail + " " + millis + "ms");
    }

    static String run(String name, int threads, int rounds) throws Exception {
        switch (name) {
            case "alloc":
                return AllocTest.run(threads, rounds);
            case "gc":
                return GcStressTest.run(threads, rounds);
            case "oldgen":
                return OldGenTest.run(threads, rounds);
            case "lifecycle":
                return LifecycleTest.run(threads, rounds);
            case "uncaught":
                return UncaughtTest.run(threads, rounds);
            case "sync":
                return SyncTest.run(threads, rounds);
            case "queue":
                return QueueTest.run(threads, rounds);
            case "atomic":
                return AtomicTest.run(threads, rounds);
            case "clinit":
                return ClassInitTest.run(threads, rounds);
            case "intern":
                return InternTest.run(threads, rounds);
            case "sleep":
                return SleepTest.run(threads, rounds);
            case "spin":
                return SpinTest.run(threads, rounds);
            case "shared":
                return SharedTest.run(threads, rounds);
            case "single":
                return SingleThreadTest.run(threads, rounds);
            default:
                return "FAIL " + name + " unknown test";
        }
    }

    static void startAll(Thread[] threads) {
        for (var thread : threads) {
            thread.start();
        }
    }

    static void joinAll(Thread[] threads) throws InterruptedException {
        for (var thread : threads) {
            thread.join();
        }
    }
}
