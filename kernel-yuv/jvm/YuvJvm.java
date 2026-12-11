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

import java.io.DataInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import jdk.incubator.vector.ByteVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorShuffle;
import jdk.incubator.vector.VectorSpecies;

/**
 * The colour-conversion kernel on a plain JVM, for the audit: the same frames, crop, bands and timing as the C
 * harness (yuvbench.c), and the same checksum of the output, so equal checksums mean identical frames.
 *
 * <p>usage: java --add-modules jdk.incubator.vector YuvJvm plain|pairs|vector threads seconds [random | file.yuv]<br>
 * through FFM (YuvFfm): YuvJvm ffm-native|ffm-heap threads seconds random|file.yuv library symbol init|- label<br>
 * the cost of one call: YuvJvm callcost library symbol-of-an-empty-function</p>
 */
public final class YuvJvm {
    static final int WIDTH = 1920;
    static final int HEIGHT = 1080;
    static final int CROP_X = 656;
    static final int CROP_W = 608;
    static final int FRAMES = 16;

    static final byte[][] Y = new byte[FRAMES][];
    static final byte[][] U = new byte[FRAMES][];
    static final byte[][] V = new byte[FRAMES][];
    static final int[][] OUT = new int[FRAMES][];

    // converts rows row0 to row1 - 1 of frame f into OUT[f], or into the kernel's own buffer until collect()
    interface Kernel {
        void convert(int f, int row0, int row1);

        default void collect() {
        }
    }

    static void plain(byte[] y, byte[] u, byte[] v, int yStride, int uvStride, int cropX, int cropW, int row0,
            int row1, int[] out) {
        for (int row = row0; row < row1; ++row) {
            int yRow = row * yStride + cropX;
            int uvRow = (row >> 1) * uvStride + (cropX >> 1);
            int outRow = row * cropW;
            for (int x = 0; x < cropW; ++x) {
                int c = ((y[yRow + x] & 0xFF) - 16) * 298;
                int d = (u[uvRow + (x >> 1)] & 0xFF) - 128;
                int e = (v[uvRow + (x >> 1)] & 0xFF) - 128;
                int r = (c + 459 * e + 128) >> 8;
                int g = (c - 55 * d - 136 * e + 128) >> 8;
                int b = (c + 541 * d + 128) >> 8;
                r = r < 0 ? 0 : r > 255 ? 255 : r;
                g = g < 0 ? 0 : g > 255 ? 255 : g;
                b = b < 0 ? 0 : b > 255 ? 255 : b;
                out[outRow + x] = 0xFF000000 | r << 16 | g << 8 | b;
            }
        }
    }

    // the same over pixel pairs (one U and one V sample serve two pixels; cropW even): every index linear in the loop
    static void pairs(byte[] y, byte[] u, byte[] v, int yStride, int uvStride, int cropX, int cropW, int row0,
            int row1, int[] out) {
        for (int row = row0; row < row1; ++row) {
            int yRow = row * yStride + cropX;
            int uvRow = (row >> 1) * uvStride + (cropX >> 1);
            int outRow = row * cropW;
            for (int p = 0; p < cropW / 2; ++p) {
                int d = (u[uvRow + p] & 0xFF) - 128;
                int e = (v[uvRow + p] & 0xFF) - 128;
                for (int k = 0; k < 2; ++k) {
                    int c = ((y[yRow + 2 * p + k] & 0xFF) - 16) * 298;
                    int r = (c + 459 * e + 128) >> 8;
                    int g = (c - 55 * d - 136 * e + 128) >> 8;
                    int b = (c + 541 * d + 128) >> 8;
                    r = r < 0 ? 0 : r > 255 ? 255 : r;
                    g = g < 0 ? 0 : g > 255 ? 255 : g;
                    b = b < 0 ? 0 : b > 255 ? 255 : b;
                    out[outRow + 2 * p + k] = 0xFF000000 | r << 16 | g << 8 | b;
                }
            }
        }
    }

    // eight pixels a step on 256-bit vectors: Y widened from bytes, U and V from four bytes each, doubled
    static final VectorSpecies<Integer> INTS = IntVector.SPECIES_256;
    static final VectorSpecies<Byte> BYTES = ByteVector.SPECIES_64;
    static final VectorShuffle<Byte> DOUBLE = VectorShuffle.fromValues(BYTES, 0, 0, 1, 1, 2, 2, 3, 3);

    static void vector(byte[] y, byte[] u, byte[] v, int yStride, int uvStride, int cropX, int cropW, int row0,
            int row1, int[] out) {
        int step = INTS.length();
        for (int row = row0; row < row1; ++row) {
            int yRow = row * yStride + cropX;
            int uvRow = (row >> 1) * uvStride + (cropX >> 1);
            int outRow = row * cropW;
            int x = 0;
            for (; x + step <= cropW && uvRow + (x >> 1) + BYTES.length() <= u.length; x += step) {
                IntVector yy = (IntVector) ByteVector.fromArray(BYTES, y, yRow + x)
                        .convertShape(VectorOperators.B2I, INTS, 0).lanewise(VectorOperators.AND, 0xFF);
                IntVector d = (IntVector) ByteVector.fromArray(BYTES, u, uvRow + (x >> 1)).rearrange(DOUBLE)
                        .convertShape(VectorOperators.B2I, INTS, 0);
                d = d.lanewise(VectorOperators.AND, 0xFF).sub(128);
                IntVector e = (IntVector) ByteVector.fromArray(BYTES, v, uvRow + (x >> 1)).rearrange(DOUBLE)
                        .convertShape(VectorOperators.B2I, INTS, 0);
                e = e.lanewise(VectorOperators.AND, 0xFF).sub(128);
                IntVector c = yy.sub(16).mul(298).add(128);
                IntVector r = c.add(e.mul(459)).lanewise(VectorOperators.ASHR, 8).max(0).min(255);
                IntVector g = c.sub(d.mul(55)).sub(e.mul(136)).lanewise(VectorOperators.ASHR, 8).max(0).min(255);
                IntVector b = c.add(d.mul(541)).lanewise(VectorOperators.ASHR, 8).max(0).min(255);
                r.lanewise(VectorOperators.LSHL, 16).or(g.lanewise(VectorOperators.LSHL, 8)).or(b).or(0xFF000000)
                        .intoArray(out, outRow + x);
            }
            for (; x < cropW; ++x) {
                int c = ((y[yRow + x] & 0xFF) - 16) * 298;
                int d = (u[uvRow + (x >> 1)] & 0xFF) - 128;
                int e = (v[uvRow + (x >> 1)] & 0xFF) - 128;
                int r = Math.max(0, Math.min(255, (c + 459 * e + 128) >> 8));
                int g = Math.max(0, Math.min(255, (c - 55 * d - 136 * e + 128) >> 8));
                int b = Math.max(0, Math.min(255, (c + 541 * d + 128) >> 8));
                out[outRow + x] = 0xFF000000 | r << 16 | g << 8 | b;
            }
        }
    }

    static long checksum() {
        long checksum = 0xcbf29ce484222325L;
        for (int f = 0; f < FRAMES; ++f) {
            for (int pixel : OUT[f]) {
                checksum = (checksum ^ (pixel & 0xFFFFFFFFL)) * 1099511628211L;
            }
        }
        return checksum;
    }

    // every thread converts its band of every frame until told to stop; returns the rows converted
    static long run(Kernel kernel, int threads, double seconds) throws InterruptedException {
        AtomicBoolean stop = new AtomicBoolean();
        long[] rows = new long[threads];
        Thread[] workers = new Thread[threads];
        for (int t = 0; t < threads; ++t) {
            int index = t;
            int row0 = HEIGHT * t / threads;
            int row1 = HEIGHT * (t + 1) / threads;
            workers[t] = new Thread(() -> {
                long done = 0;
                while (!stop.get()) {
                    for (int f = 0; f < FRAMES; ++f) {
                        kernel.convert(f, row0, row1);
                        done += row1 - row0;
                    }
                }
                rows[index] = done;
            });
        }
        for (Thread worker : workers) {
            worker.start();
        }
        Thread.sleep((long) (seconds * 1000));
        stop.set(true);
        long total = 0;
        for (int t = 0; t < threads; ++t) {
            workers[t].join();
            total += rows[t];
        }
        return total;
    }

    public static void main(String[] args) throws Exception {
        String name = args[0];
        if (name.equals("callcost")) {
            YuvFfm.callCost(args[1], args[2]);
            return;
        }
        int threads = Integer.parseInt(args[1]);
        double seconds = Double.parseDouble(args[2]);
        String input = args.length > 3 ? args[3] : "random";

        int seed = 12345;
        int framesRead = 0;
        DataInputStream file = input.equals("random") ? null : new DataInputStream(new FileInputStream(input));
        for (int f = 0; f < FRAMES; ++f) {
            Y[f] = new byte[WIDTH * HEIGHT];
            U[f] = new byte[WIDTH * HEIGHT / 4];
            V[f] = new byte[WIDTH * HEIGHT / 4];
            OUT[f] = new int[CROP_W * HEIGHT];
            if (file != null) {
                try {
                    file.readFully(Y[f]);
                    file.readFully(U[f]);
                    file.readFully(V[f]);
                    ++framesRead;
                } catch (IOException end) {
                    int from = f % framesRead;
                    Y[f] = Y[from].clone();
                    U[f] = U[from].clone();
                    V[f] = V[from].clone();
                }
            } else {
                for (int i = 0; i < WIDTH * HEIGHT; ++i) {
                    seed = seed * 1103515245 + 12345;
                    Y[f][i] = (byte) (seed >>> 24);
                }
                for (int i = 0; i < WIDTH * HEIGHT / 4; ++i) {
                    seed = seed * 1103515245 + 12345;
                    U[f][i] = (byte) (seed >>> 24);
                    seed = seed * 1103515245 + 12345;
                    V[f][i] = (byte) (seed >>> 24);
                }
            }
        }
        if (file != null) {
            file.close();
        }

        Kernel kernel = switch (name) {
            case "plain" -> (f, r0, r1) -> plain(Y[f], U[f], V[f], WIDTH, WIDTH / 2, CROP_X, CROP_W, r0, r1, OUT[f]);
            case "pairs" -> (f, r0, r1) -> pairs(Y[f], U[f], V[f], WIDTH, WIDTH / 2, CROP_X, CROP_W, r0, r1, OUT[f]);
            case "vector" -> (f, r0, r1) -> vector(Y[f], U[f], V[f], WIDTH, WIDTH / 2, CROP_X, CROP_W, r0, r1, OUT[f]);
            case "ffm-native", "ffm-heap" -> new YuvFfm(name, args[4], args[5], args[6]);
            default -> throw new IllegalArgumentException("unknown kernel " + name);
        };
        if (name.startsWith("ffm-")) {
            name = name + "-" + args[7];
        }
        for (int f = 0; f < FRAMES; ++f) {
            kernel.convert(f, 0, HEIGHT);
        }
        kernel.collect();
        long whole = checksum();
        run(kernel, threads, 2); // warm-up: the JIT compiles the kernel at full optimisation
        long start = System.nanoTime();
        long rows = run(kernel, threads, seconds);
        double elapsed = (System.nanoTime() - start) / 1e9;
        kernel.collect();
        long timed = checksum();
        double frames = (double) rows / HEIGHT;
        System.out.printf("jvm-%s threads=%d fps=%.1f thread_ns_per_pixel=%.3f frames=%.0f seconds=%.2f input=%s "
                + "checksum=%016x same_after_timed_run=%s%n", name, threads, frames / elapsed,
                elapsed * 1e9 / (frames * CROP_W * HEIGHT) * threads, frames, elapsed, input, whole,
                whole == timed ? "yes" : "NO");
    }
}
