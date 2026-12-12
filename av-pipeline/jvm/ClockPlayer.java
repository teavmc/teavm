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
 * Plays an av-pipeline library (teavmc or C, the same exports) through FFM, the video following the audio clock: frame
 * n is shown when the sample frames heard (handed to the device less its buffer) reach n / fps. A frame not in the
 * ring then is late; the
 * drift is the clock at the moment a frame is shown minus the frame's time.
 * usage: java --enable-native-access=ALL-UNNAMED ClockPlayer.java library init-symbol-or-minus video
 *        [seconds (0: all)] [video slots (8)] [audio slots (32)] [device: null or default] [volume (0)]
 */
public final class ClockPlayer {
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
        var audioSlots = args.length > 5 ? Integer.parseInt(args[5]) : 32;
        var nullDevice = args.length > 6 && args[6].equals("default") ? 0 : 1;
        var volume = args.length > 7 ? Float.parseFloat(args[7]) : 0f;
        var arena = Arena.global();
        lib = SymbolLookup.libraryLookup(Path.of(args[0]), arena);
        if (!args[1].equals("-")) {
            var argv = arena.allocate(ADDRESS, 2);
            argv.setAtIndex(ADDRESS, 0, arena.allocateFrom(args[0]));
            var ignored = (int) fn(args[1], JAVA_INT, JAVA_INT, ADDRESS).invokeExact(1, argv);
        }
        var open = fn("pipeline_open", ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT);
        var take = fn("pipeline_take", ADDRESS, ADDRESS);
        var number = fn("pipeline_frame_number", JAVA_LONG, ADDRESS);
        var release = fn("pipeline_release", null, ADDRESS);
        var done = fn("pipeline_done", JAVA_INT, ADDRESS);
        var ready = fn("pipeline_ready", JAVA_INT, ADDRESS);
        var close = fn("pipeline_close", JAVA_LONG, ADDRESS, ADDRESS, JAVA_INT);
        var audioOpen = fn("audio_open", ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_FLOAT, ADDRESS, JAVA_INT);
        var audioReady = fn("audio_ready", JAVA_INT, ADDRESS);
        var audioStart = fn("audio_start", JAVA_INT, ADDRESS);
        var played = fn("audio_played", JAVA_LONG, ADDRESS);
        var audioClose = fn("audio_close", null, ADDRESS, ADDRESS, ADDRESS, JAVA_INT);

        var message = arena.allocate(1024);
        var cpu0 = cpuNanos();
        var opened = System.nanoTime();
        var path = arena.allocateFrom(args[2]);
        var p = (MemorySegment) open.invokeExact(path, slots, 1, message, 1024);
        if (p.address() == 0) {
            fail("video: " + message.getString(0));
        }
        var a = (MemorySegment) audioOpen.invokeExact(path, audioSlots, nullDevice, volume, message, 1024);
        if (a.address() == 0) {
            fail("audio: " + message.getString(0));
        }
        var width = (int) fn("pipeline_width", JAVA_INT, ADDRESS).invokeExact(p);
        var height = (int) fn("pipeline_height", JAVA_INT, ADDRESS).invokeExact(p);
        var frames = (int) fn("pipeline_frames", JAVA_INT, ADDRESS).invokeExact(p);
        var fpsNum = (int) fn("pipeline_fps_num", JAVA_INT, ADDRESS).invokeExact(p);
        var fpsDen = (int) fn("pipeline_fps_den", JAVA_INT, ADDRESS).invokeExact(p);
        var rate = (int) fn("audio_rate", JAVA_INT, ADDRESS).invokeExact(a);
        var total = (long) fn("audio_total", JAVA_LONG, ADDRESS).invokeExact(a);
        var period = (int) fn("audio_period", JAVA_INT, ADDRESS).invokeExact(a);
        var latency = (int) fn("audio_latency", JAVA_INT, ADDRESS).invokeExact(a);
        var backend = ((MemorySegment) fn("audio_backend", ADDRESS, ADDRESS).invokeExact(a)).reinterpret(64)
                .getString(0);
        var limit = seconds > 0 ? Math.min(frames, (int) Math.round(seconds * fpsNum / fpsDen)) : frames;
        var frameBytes = (long) width * height * 4;
        var openMs = (System.nanoTime() - opened) / 1_000_000;

        // preroll: both rings full before the device starts
        while ((int) ready.invokeExact(p) < slots && (int) done.invokeExact(p) == 0
                || (int) audioReady.invokeExact(a) == 0) {
            Thread.sleep(1);
        }
        if ((int) audioStart.invokeExact(a) != 0) {
            fail("the audio device did not start");
        }
        var start = System.nanoTime();
        long shown = 0, late = 0, outOfOrder = 0, hash = 0;
        double worstLate = 0, worstDrift = 0, lastDrift = 0;
        for (var i = 0; i < limit; ++i) {
            // the frame's time in sample frames
            var due = (long) i * fpsDen * rate / fpsNum;
            var clock = (long) played.invokeExact(a) - latency;
            var since = System.nanoTime();
            while (clock < due) {
                // short naps: the clock only moves in periods, and a long sleep can overshoot by a timer tick
                LockSupport.parkNanos(Math.min(Math.max((due - clock) * 1_000_000_000L / rate - 2_000_000, 200_000),
                        2_000_000));
                clock = (long) played.invokeExact(a) - latency;
                if (System.nanoTime() - since > 5_000_000_000L) {
                    fail("the audio clock stands still at " + clock);
                }
            }
            var frame = (MemorySegment) take.invokeExact(p);
            if (frame.address() == 0) {
                ++late;
                var missed = System.nanoTime();
                while (frame.address() == 0 && (int) done.invokeExact(p) == 0) {
                    LockSupport.parkNanos(50_000);
                    frame = (MemorySegment) take.invokeExact(p);
                }
                if (frame.address() == 0) {
                    break;
                }
                worstLate = Math.max(worstLate, (System.nanoTime() - missed) / 1e6);
            }
            lastDrift = ((long) played.invokeExact(a) - latency - due) * 1000.0 / rate;
            worstDrift = Math.max(worstDrift, Math.abs(lastDrift));
            if ((long) number.invokeExact(frame) != i) {
                ++outOfOrder;
            }
            hash = hash * 31 + pixels(frame.reinterpret(frameBytes));
            ++shown;
            release.invokeExact(p);
        }
        var heard = (long) played.invokeExact(a) - latency;
        var clockAhead = (heard / (double) rate - (System.nanoTime() - start) / 1e9) * 1000;
        // the rest of the track, so that every sample is handed to the device
        var ended = System.nanoTime();
        while (seconds <= 0 && (long) played.invokeExact(a) < total) {
            Thread.sleep(5);
            if (System.nanoTime() - ended > 10_000_000_000L) {
                fail("the audio track did not finish");
            }
        }
        var wall = (System.nanoTime() - start) / 1e9;
        var stats = arena.allocate(JAVA_LONG, 8);
        audioClose.invokeExact(a, stats, message, 1024);
        var videoWaits = (long) close.invokeExact(p, message, 1024);
        var callbacks = stats.getAtIndex(JAVA_LONG, 0);
        var dropouts = stats.getAtIndex(JAVA_LONG, 1);
        System.out.printf("video %dx%d at %d/%d fps, %d frames; audio %d Hz, %d sample frames; %s, period %d, "
                + "latency %d; "
                + "opened and indexed in %d ms%n", width, height, fpsNum, fpsDen, frames, rate, total, backend,
                period, latency, openMs);
        System.out.printf("shown=%d late=%d worst_late_ms=%.1f out_of_order=%d checksum=%016x audio_checksum=%016x "
                + "dropouts=%d silent_frames=%d worst_drift_ms=%.1f last_drift_ms=%.1f clock_minus_wall_ms=%.1f "
                + "callbacks=%d first_callback_us=%.1f worst_callback_us=%.1f mean_callback_us=%.2f wall_s=%.1f "
                + "cpu_s=%.1f video_waits=%d audio_waits=%d%n", shown, late, worstLate, outOfOrder, hash,
                stats.getAtIndex(JAVA_LONG, 6), dropouts, stats.getAtIndex(JAVA_LONG, 2), worstDrift, lastDrift,
                clockAhead, callbacks, stats.getAtIndex(JAVA_LONG, 3) / 1e3, stats.getAtIndex(JAVA_LONG, 4) / 1e3,
                stats.getAtIndex(JAVA_LONG, 5) / 1e3 / Math.max(callbacks, 1), wall, (cpuNanos() - cpu0) / 1e9,
                videoWaits, stats.getAtIndex(JAVA_LONG, 7));
        var error = message.getString(0);
        if (!error.isEmpty()) {
            System.out.println("decoder: " + error);
        }
        var frame = 1000.0 * fpsDen / fpsNum;
        System.out.println(shown == limit && late == 0 && outOfOrder == 0 && dropouts == 0 && worstDrift <= frame
                ? "OK" : "NOT OK");
    }

    static void fail(String why) {
        System.out.println("failed: " + why);
        System.exit(1);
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
