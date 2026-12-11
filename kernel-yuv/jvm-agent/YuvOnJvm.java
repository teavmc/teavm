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

import kernelyuv.YuvKernel;
import org.teavm.interop.Address;
import org.teavm.interop.Import;
import org.teavm.interop.c.Include;

/**
 * The teavmc kernel's own source (kernelyuv.YuvKernel) run on a plain JVM through the teavmc agent
 * (interop/jvm): frames in native memory from malloc, the same random frames as the harness, and the same checksum,
 * so a match means the JVM run computes what the compiled library computes. "overrun" widens the crop by one
 * pixel, so the last rows write past the output block: the JVM run stops at the first such write.
 */
public final class YuvOnJvm {
    static final int WIDTH = 1920, HEIGHT = 1080, CROP_X = 656, CROP_W = 608, FRAMES = 16;

    private YuvOnJvm() {
    }

    @Import(name = "malloc")
    @Include("stdlib.h")
    static native Address malloc(long size);

    @Import(name = "free")
    @Include("stdlib.h")
    static native void free(Address block);

    public static void main(String[] args) {
        var overrun = args.length > 0 && args[0].equals("overrun");
        var y = malloc(WIDTH * HEIGHT);
        var u = malloc(WIDTH * HEIGHT / 4);
        var v = malloc(WIDTH * HEIGHT / 4);
        var out = malloc(4L * CROP_W * HEIGHT);
        var seed = 12345;
        var checksum = 0xcbf29ce484222325L;
        var start = System.nanoTime();
        for (var f = 0; f < FRAMES; ++f) {
            for (var i = 0; i < WIDTH * HEIGHT; ++i) {
                seed = seed * 1103515245 + 12345;
                y.add(i).putByte((byte) (seed >>> 24));
            }
            for (var i = 0; i < WIDTH * HEIGHT / 4; ++i) {
                seed = seed * 1103515245 + 12345;
                u.add(i).putByte((byte) (seed >>> 24));
                seed = seed * 1103515245 + 12345;
                v.add(i).putByte((byte) (seed >>> 24));
            }
            YuvKernel.convert(y, u, v, WIDTH, WIDTH / 2, CROP_X, overrun ? CROP_W + 1 : CROP_W, 0, HEIGHT, out);
            for (var i = 0; i < CROP_W * HEIGHT; ++i) {
                checksum = (checksum ^ (out.add(4L * i).getInt() & 0xFFFFFFFFL)) * 1099511628211L;
            }
        }
        System.out.printf("teavmc kernel on the JVM: checksum=%016x frames=%d seconds=%.1f%n", checksum, FRAMES,
                (System.nanoTime() - start) / 1e9);
        free(out);
        free(v);
        free(u);
        free(y);
    }
}
