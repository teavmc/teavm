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
import module java.base;
import static java.lang.foreign.ValueLayout.*;

/**
 * Plays a decode pipeline library (teavmc or C, the same exports) through FFM at the video's frame rate, as a
 * JavaFX player's frame timer would: each frame is due at its time, is taken from the ring, has every pixel read
 * (a hash, standing in for the texture upload) and is released. A frame not ready when due is late.
 * usage: java --enable-native-access=ALL-UNNAMED PipelinePlayer.java library init-symbol-or-minus video
 *        [seconds (0: all)] [slots (8)] [decoder threads (1)]
 */
public final class PipelinePlayer {
    static final Linker LINKER = Linker.nativeLinker();
    static SymbolLookup lib;

    static MethodHandle fn(String name, MemoryLayout result, MemoryLayout... arguments) {
        var descriptor = result == null ? FunctionDescriptor.ofVoid(arguments)
                : FunctionDescriptor.of(result, arguments);
        return LINKER.downcallHandle(lib.findOrThrow(name), descriptor);
    }

    public static void main(String[] args) throws Throwable {
        var seconds = args.length > 3 ? Double.parseDouble(args[3]) : 0;
        var slots = args.length > 4 ? Integer.parseInt(args[4]) : 8;
        var decoderThreads = args.length > 5 ? Integer.parseInt(args[5]) : 1;
        var arena = Arena.global();
        lib = SymbolLookup.libraryLookup(Path.of(args[0]), arena);
        if (!args[1].equals("-")) {
            var argv = arena.allocate(ADDRESS, 2);
            argv.setAtIndex(ADDRESS, 0, arena.allocateFrom(args[0]));
            var ignored = (int) fn(args[1], JAVA_INT, JAVA_INT, ADDRESS).invokeExact(1, argv);
        }
        var open = fn("pipeline_open", ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT);
        var info = fn("pipeline_width", JAVA_INT, ADDRESS);
        var take = fn("pipeline_take", ADDRESS, ADDRESS);
        var number = fn("pipeline_frame_number", JAVA_LONG, ADDRESS);
        var release = fn("pipeline_release", null, ADDRESS);
        var done = fn("pipeline_done", JAVA_INT, ADDRESS);
        var ready = fn("pipeline_ready", JAVA_INT, ADDRESS);
        var close = fn("pipeline_close", JAVA_LONG, ADDRESS, ADDRESS, JAVA_INT);

        var message = arena.allocate(1024);
        var cpu0 = cpuNanos();
        var opened = System.nanoTime();
        var p = (MemorySegment) open.invokeExact(arena.allocateFrom(args[2]), slots, decoderThreads, message, 1024);
        if (p.address() == 0) {
            System.out.println("open failed: " + message.getString(0));
            System.exit(1);
        }
        var width = (int) info.invokeExact(p);
        var height = (int) fn("pipeline_height", JAVA_INT, ADDRESS).invokeExact(p);
        var frames = (int) fn("pipeline_frames", JAVA_INT, ADDRESS).invokeExact(p);
        var fpsNum = (int) fn("pipeline_fps_num", JAVA_INT, ADDRESS).invokeExact(p);
        var fpsDen = (int) fn("pipeline_fps_den", JAVA_INT, ADDRESS).invokeExact(p);
        var limit = seconds > 0 ? Math.min(frames, (int) Math.round(seconds * fpsNum / fpsDen)) : frames;
        var frameBytes = (long) width * height * 4;
        var openMs = (System.nanoTime() - opened) / 1_000_000;

        // preroll: start when the ring is full (or the decoder has stopped), as a player does
        while ((int) ready.invokeExact(p) < slots && (int) done.invokeExact(p) == 0) {
            LockSupport.parkNanos(1_000_000);
        }
        var period = 1e9 * fpsDen / fpsNum;
        var start = System.nanoTime();
        long shown = 0, late = 0, worst = 0, outOfOrder = 0, hash = 0;
        for (var i = 0; i < limit; ++i) {
            var due = start + (long) (i * period);
            for (var wait = due - System.nanoTime(); wait > 0; wait = due - System.nanoTime()) {
                LockSupport.parkNanos(wait);
            }
            var frame = (MemorySegment) take.invokeExact(p);
            if (frame.address() == 0) {
                ++late;
                while (frame.address() == 0 && (int) done.invokeExact(p) == 0) {
                    LockSupport.parkNanos(50_000);
                    frame = (MemorySegment) take.invokeExact(p);
                }
                if (frame.address() == 0) {
                    break;
                }
                worst = Math.max(worst, System.nanoTime() - due);
            }
            if ((long) number.invokeExact(frame) != i) {
                ++outOfOrder;
            }
            hash = hash * 31 + pixels(frame.reinterpret(frameBytes));
            ++shown;
            release.invokeExact(p);
        }
        var wall = (System.nanoTime() - start) / 1e9;
        var decoderWaits = (long) close.invokeExact(p, message, 1024);
        System.out.printf("video %dx%d at %d/%d fps, %d frames in the file; opened and indexed in %d ms%n", width,
                height, fpsNum, fpsDen, frames, openMs);
        System.out.printf("shown=%d late=%d worst_late_ms=%.1f out_of_order=%d checksum=%016x wall_s=%.1f "
                + "cpu_s=%.1f decoder_waits=%d%n", shown, late, worst / 1e6, outOfOrder, hash, wall,
                (cpuNanos() - cpu0) / 1e9, decoderWaits);
        var error = message.getString(0);
        if (!error.isEmpty()) {
            System.out.println("decoder: " + error);
        }
        System.out.println(shown == limit && late == 0 && outOfOrder == 0 ? "OK" : "NOT OK");
    }

    static long pixels(MemorySegment frame) {
        var h = 0L;
        for (var offset = 0L; offset < frame.byteSize(); offset += 8) {
            h = (h ^ frame.get(JAVA_LONG_UNALIGNED, offset)) * 0x100000001B3L;
        }
        return h;
    }

    static long cpuNanos() {
        return ProcessHandle.current().info().totalCpuDuration().map(Duration::toNanos).orElse(0L);
    }
}
