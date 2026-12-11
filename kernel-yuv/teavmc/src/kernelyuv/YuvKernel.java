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
package kernelyuv;

import org.teavm.interop.Address;
import org.teavm.interop.Export;

/**
 * A video player's colour conversion as a library: BT.709 limited-range YUV 4:2:0 to BGRA, fixed point, for a crop
 * window of columns over a band of rows. Built with {@code --gc none} it has no heap and no collector; the caller
 * runs the program's main once ({@code -e teavm_main}) and then calls {@code yuv_kernel_teavmc} from any thread.
 */
public final class YuvKernel {
    private YuvKernel() {
    }

    public static void main(String[] args) {
        // nothing to do: a library; main only lets the runtime initialize
    }

    /**
     * Converts rows {@code row0} to {@code row1 - 1}, columns {@code cropX} to {@code cropX + cropW - 1}, writing
     * {@code cropW} pixels a row to {@code out} (one 32-bit word a pixel: alpha, red, green, blue from the high byte).
     */
    @Export(name = "yuv_kernel_teavmc")
    public static void convert(Address y, Address u, Address v, int yStride, int uvStride, int cropX, int cropW,
            int row0, int row1, Address out) {
        for (int row = row0; row < row1; ++row) {
            Address yRow = y.add(row * yStride + cropX);
            Address uRow = u.add((row >> 1) * uvStride + (cropX >> 1));
            Address vRow = v.add((row >> 1) * uvStride + (cropX >> 1));
            Address outRow = out.add(row * cropW * 4);
            for (int x = 0; x < cropW; ++x) {
                int c = ((yRow.add(x).getByte() & 0xFF) - 16) * 298;
                int d = (uRow.add(x >> 1).getByte() & 0xFF) - 128;
                int e = (vRow.add(x >> 1).getByte() & 0xFF) - 128;
                int r = (c + 459 * e + 128) >> 8;
                int g = (c - 55 * d - 136 * e + 128) >> 8;
                int b = (c + 541 * d + 128) >> 8;
                r = r < 0 ? 0 : r > 255 ? 255 : r;
                g = g < 0 ? 0 : g > 255 ? 255 : g;
                b = b < 0 ? 0 : b > 255 ? 255 : b;
                outRow.add(x * 4).putInt(0xFF000000 | r << 16 | g << 8 | b);
            }
        }
    }

    /**
     * The same conversion over pixel pairs (one U and one V sample serve two pixels; {@code cropW} even), so that
     * every index is linear in the loop counter and the C compiler vectorizes the loop, as it does for the same C.
     */
    @Export(name = "yuv_kernel_teavmc_pairs")
    public static void convertPairs(Address y, Address u, Address v, int yStride, int uvStride, int cropX, int cropW,
            int row0, int row1, Address out) {
        for (int row = row0; row < row1; ++row) {
            Address yRow = y.add(row * yStride + cropX);
            Address uRow = u.add((row >> 1) * uvStride + (cropX >> 1));
            Address vRow = v.add((row >> 1) * uvStride + (cropX >> 1));
            Address outRow = out.add(row * cropW * 4);
            for (int p = 0; p < cropW / 2; ++p) {
                int d = (uRow.add(p).getByte() & 0xFF) - 128;
                int e = (vRow.add(p).getByte() & 0xFF) - 128;
                for (int k = 0; k < 2; ++k) {
                    int c = ((yRow.add(2 * p + k).getByte() & 0xFF) - 16) * 298;
                    int r = (c + 459 * e + 128) >> 8;
                    int g = (c - 55 * d - 136 * e + 128) >> 8;
                    int b = (c + 541 * d + 128) >> 8;
                    r = r < 0 ? 0 : r > 255 ? 255 : r;
                    g = g < 0 ? 0 : g > 255 ? 255 : g;
                    b = b < 0 ? 0 : b > 255 ? 255 : b;
                    outRow.add((2 * p + k) * 4).putInt(0xFF000000 | r << 16 | g << 8 | b);
                }
            }
        }
    }
}
