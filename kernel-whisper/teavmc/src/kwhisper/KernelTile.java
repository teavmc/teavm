package kwhisper;

import org.teavm.interop.Address;
import org.teavm.interop.Import;
import org.teavm.interop.c.Include;

/**
 * The kernels of c/kernels.c in plain Java over native memory, in two loop forms. {@code tile}: accumulators in a
 * 32-float scratch block (Java has no arrays outside the heap). {@code tileLocals}: eight lanes at a time in locals,
 * the lane loop unrolled by hand, four passes over the panel.
 */
public final class KernelTile {
    private KernelTile() {
    }

    static final int KLEN = 256;
    static final int COLS = 64;
    static final int WIDTH = 29;
    static final int HALVES = 16384;
    static final int BLOCKS = 256;
    static final int QROWS = 8;
    static final int REPS = 9;
    static final int TROWS = 32;
    static final int TCOLS = 512;

    @Import(name = "malloc")
    @Include("stdlib.h")
    static native Address malloc(long size);

    @Import(name = "free")
    @Include("stdlib.h")
    static native void free(Address memory);

    // fp16 to fp32 written into the output in place: Float.intBitsToFloat does not compile under --gc none
    // (Float's static initializer holds a class literal), so the bits go through the destination itself
    static void h2f(int h, Address out) {
        out.putInt((h & 0x7fff) << 13);
        out.putFloat(out.getFloat() * 0x1p112f);
        out.putInt(out.getInt() | (h & 0x8000) << 16);
    }

    static void tile(Address panel, Address b, Address c, Address acc) {
        for (int col = 0; col < COLS; col++) {
            for (int j = 0; j < 32; j++) {
                acc.add(j * 4).putFloat(0f);
            }
            for (int k = 0; k < KLEN; k++) {
                float s = b.add((col * KLEN + k) * 4).getFloat();
                Address row = panel.add(k * 32 * 4);
                for (int j = 0; j < 32; j++) {
                    Address a = acc.add(j * 4);
                    a.putFloat(a.getFloat() + row.add(j * 4).getFloat() * s);
                }
            }
            for (int j = 0; j < WIDTH; j++) {
                c.add((col * WIDTH + j) * 4).putFloat(acc.add(j * 4).getFloat());
            }
        }
    }

    static void tileLocals(Address panel, Address b, Address c) {
        for (int col = 0; col < COLS; col++) {
            for (int first = 0; first < 32; first += 8) {
                float a0 = 0;
                float a1 = 0;
                float a2 = 0;
                float a3 = 0;
                float a4 = 0;
                float a5 = 0;
                float a6 = 0;
                float a7 = 0;
                for (int k = 0; k < KLEN; k++) {
                    float s = b.add((col * KLEN + k) * 4).getFloat();
                    Address row = panel.add((k * 32 + first) * 4);
                    a0 += row.getFloat() * s;
                    a1 += row.add(4).getFloat() * s;
                    a2 += row.add(8).getFloat() * s;
                    a3 += row.add(12).getFloat() * s;
                    a4 += row.add(16).getFloat() * s;
                    a5 += row.add(20).getFloat() * s;
                    a6 += row.add(24).getFloat() * s;
                    a7 += row.add(28).getFloat() * s;
                }
                Address out = c.add((col * WIDTH + first) * 4);
                int n = WIDTH - first;
                out.putFloat(a0);
                out.add(4).putFloat(a1);
                out.add(8).putFloat(a2);
                out.add(12).putFloat(a3);
                out.add(16).putFloat(a4);
                if (n >= 8) {
                    out.add(20).putFloat(a5);
                    out.add(24).putFloat(a6);
                    out.add(28).putFloat(a7);
                }
            }
        }
    }

    // all 32 lanes in locals (four vector registers, as the intrinsics): no scratch block, so nothing to alias
    static void tile32(Address panel, Address b, Address c) {
        for (int col = 0; col < COLS; col++) {
            float a0 = 0;
            float a1 = 0;
            float a2 = 0;
            float a3 = 0;
            float a4 = 0;
            float a5 = 0;
            float a6 = 0;
            float a7 = 0;
            float a8 = 0;
            float a9 = 0;
            float a10 = 0;
            float a11 = 0;
            float a12 = 0;
            float a13 = 0;
            float a14 = 0;
            float a15 = 0;
            float a16 = 0;
            float a17 = 0;
            float a18 = 0;
            float a19 = 0;
            float a20 = 0;
            float a21 = 0;
            float a22 = 0;
            float a23 = 0;
            float a24 = 0;
            float a25 = 0;
            float a26 = 0;
            float a27 = 0;
            float a28 = 0;
            float a29 = 0;
            float a30 = 0;
            float a31 = 0;
            for (int k = 0; k < KLEN; k++) {
                float s = b.add((col * KLEN + k) * 4).getFloat();
                Address row = panel.add(k * 32 * 4);
                a0 += row.add(0).getFloat() * s;
                a1 += row.add(4).getFloat() * s;
                a2 += row.add(8).getFloat() * s;
                a3 += row.add(12).getFloat() * s;
                a4 += row.add(16).getFloat() * s;
                a5 += row.add(20).getFloat() * s;
                a6 += row.add(24).getFloat() * s;
                a7 += row.add(28).getFloat() * s;
                a8 += row.add(32).getFloat() * s;
                a9 += row.add(36).getFloat() * s;
                a10 += row.add(40).getFloat() * s;
                a11 += row.add(44).getFloat() * s;
                a12 += row.add(48).getFloat() * s;
                a13 += row.add(52).getFloat() * s;
                a14 += row.add(56).getFloat() * s;
                a15 += row.add(60).getFloat() * s;
                a16 += row.add(64).getFloat() * s;
                a17 += row.add(68).getFloat() * s;
                a18 += row.add(72).getFloat() * s;
                a19 += row.add(76).getFloat() * s;
                a20 += row.add(80).getFloat() * s;
                a21 += row.add(84).getFloat() * s;
                a22 += row.add(88).getFloat() * s;
                a23 += row.add(92).getFloat() * s;
                a24 += row.add(96).getFloat() * s;
                a25 += row.add(100).getFloat() * s;
                a26 += row.add(104).getFloat() * s;
                a27 += row.add(108).getFloat() * s;
                a28 += row.add(112).getFloat() * s;
                a29 += row.add(116).getFloat() * s;
                a30 += row.add(120).getFloat() * s;
                a31 += row.add(124).getFloat() * s;
            }
            Address out = c.add(col * WIDTH * 4);
            out.add(0).putFloat(a0);
            out.add(4).putFloat(a1);
            out.add(8).putFloat(a2);
            out.add(12).putFloat(a3);
            out.add(16).putFloat(a4);
            out.add(20).putFloat(a5);
            out.add(24).putFloat(a6);
            out.add(28).putFloat(a7);
            out.add(32).putFloat(a8);
            out.add(36).putFloat(a9);
            out.add(40).putFloat(a10);
            out.add(44).putFloat(a11);
            out.add(48).putFloat(a12);
            out.add(52).putFloat(a13);
            out.add(56).putFloat(a14);
            out.add(60).putFloat(a15);
            out.add(64).putFloat(a16);
            out.add(68).putFloat(a17);
            out.add(72).putFloat(a18);
            out.add(76).putFloat(a19);
            out.add(80).putFloat(a20);
            out.add(84).putFloat(a21);
            out.add(88).putFloat(a22);
            out.add(92).putFloat(a23);
            out.add(96).putFloat(a24);
            out.add(100).putFloat(a25);
            out.add(104).putFloat(a26);
            out.add(108).putFloat(a27);
            out.add(112).putFloat(a28);
        }
    }

    static void upcast(Address in, Address out) {
        for (int i = 0; i < HALVES; i++) {
            h2f(in.add(i * 2).getShort() & 0xffff, out.add(i * 4));
        }
    }

    static void q8dot(Address q, Address scale, Address x, Address out, Address tmp) {
        for (int r = 0; r < QROWS; r++) {
            float acc = 0;
            for (int blk = 0; blk < BLOCKS; blk++) {
                float s = 0;
                Address w = q.add((r * BLOCKS + blk) * 32);
                Address xb = x.add(blk * 32 * 4);
                for (int e = 0; e < 32; e++) {
                    s += (float) w.add(e).getByte() * xb.add(e * 4).getFloat();
                }
                h2f(scale.add((r * BLOCKS + blk) * 2).getShort() & 0xffff, tmp);
                acc += tmp.getFloat() * s;
            }
            out.add(r * 4).putFloat(acc);
        }
    }

    // the same upcast as two plain loops (integer bits, then a multiply that keeps the sign): each one vectorizes.
    // It mixes int and float access to one address, which needs -fno-strict-aliasing (see run.sh)
    static void upcastTwoPass(Address in, Address out) {
        for (int i = 0; i < HALVES; i++) {
            int h = in.add(i * 2).getShort() & 0xffff;
            out.add(i * 4).putInt((h & 0x7fff) << 13 | (h & 0x8000) << 16);
        }
        for (int i = 0; i < HALVES; i++) {
            out.add(i * 4).putFloat(out.add(i * 4).getFloat() * 0x1p112f);
        }
    }

    // the int8 dot with eight partial sums in locals: the order of the additions is the program's own choice, the one
    // the AVX2 intrinsics make, so no fast-math flag is needed
    static void q8dotLanes(Address q, Address scale, Address x, Address out, Address tmp) {
        for (int r = 0; r < QROWS; r++) {
            float acc = 0;
            for (int blk = 0; blk < BLOCKS; blk++) {
                float s0 = 0;
                float s1 = 0;
                float s2 = 0;
                float s3 = 0;
                float s4 = 0;
                float s5 = 0;
                float s6 = 0;
                float s7 = 0;
                Address w = q.add((r * BLOCKS + blk) * 32);
                Address xb = x.add(blk * 32 * 4);
                for (int e = 0; e < 32; e += 8) {
                    s0 += (float) w.add(e).getByte() * xb.add(e * 4).getFloat();
                    s1 += (float) w.add(e + 1).getByte() * xb.add(e * 4 + 4).getFloat();
                    s2 += (float) w.add(e + 2).getByte() * xb.add(e * 4 + 8).getFloat();
                    s3 += (float) w.add(e + 3).getByte() * xb.add(e * 4 + 12).getFloat();
                    s4 += (float) w.add(e + 4).getByte() * xb.add(e * 4 + 16).getFloat();
                    s5 += (float) w.add(e + 5).getByte() * xb.add(e * 4 + 20).getFloat();
                    s6 += (float) w.add(e + 6).getByte() * xb.add(e * 4 + 24).getFloat();
                    s7 += (float) w.add(e + 7).getByte() * xb.add(e * 4 + 28).getFloat();
                }
                h2f(scale.add((r * BLOCKS + blk) * 2).getShort() & 0xffff, tmp);
                acc += tmp.getFloat() * (s0 + s4 + (s2 + s6) + (s1 + s5 + (s3 + s7)));
            }
            out.add(r * 4).putFloat(acc);
        }
    }

// the 32 x 512 transpose of 16-bit values (const-whisper's panel transpose) as two plain loops
static void transpose(Address in, Address out) {
    for (int c = 0; c < TCOLS; c++) {
        for (int r = 0; r < TROWS; r++) {
            out.add((c * TROWS + r) * 2).putShort(in.add((r * TCOLS + c) * 2).getShort());
        }
    }
}

static void transposeBench() {
    Address in = malloc(TROWS * TCOLS * 2);
    Address out = malloc(TROWS * TCOLS * 2);
    for (int i = 0; i < TROWS * TCOLS; i++) {
        in.add(i * 2).putShort((short) (i * 7));
    }
    long best = Long.MAX_VALUE;
    for (int rep = 0; rep < REPS; rep++) {
        long t0 = System.nanoTime();
        for (int n = 0; n < 1000; n++) {
            transpose(in, out);
            Address p = in.add(n * 2);
            p.putShort((short) (p.getShort() + (out.add(n * 2).getShort() & 1)));
        }
        best = Math.min(best, System.nanoTime() - t0);
    }
    long check = 0;
    for (int i = 0; i < TROWS * TCOLS; i++) {
        check += (long) (out.add(i * 2).getShort() & 0xffff) * (i % 13);
    }
    System.out.print("transpose us ");
    System.out.print((int) (best / 1000 / 1000));
    System.out.print(" check ");
    System.out.println(check);
    free(in);
    free(out);
}

// System.out and not printf (the JVM layer has no C strings); strict no-GC cannot print a double either
    // (Double.<clinit>), so the checksum goes out as a long
    static void report(String name, int microseconds, double sum) {
        System.out.print(name);
        System.out.print(" us ");
        System.out.print(microseconds);
        System.out.print(" sum*1000 ");
        System.out.println((long) (sum * 1000));
    }

    static double sum(Address v, int n) {
        double sum = 0;
        for (int i = 0; i < n; i++) {
            sum += v.add(i * 4).getFloat();
        }
        return sum;
    }

    public static void main(String[] args) {
        Address panel = malloc(KLEN * 32 * 4);
        Address b = malloc(COLS * KLEN * 4);
        Address c = malloc(COLS * WIDTH * 4);
        Address acc = malloc(32 * 4);
        Address halves = malloc(HALVES * 2);
        Address up = malloc(HALVES * 4);
        Address q = malloc(QROWS * BLOCKS * 32);
        Address scale = malloc(QROWS * BLOCKS * 2);
        Address x = malloc(BLOCKS * 32 * 4);
        Address out = malloc(QROWS * 4);
        for (int i = 0; i < KLEN * 32; i++) {
            panel.add(i * 4).putFloat((i % 7) * 0.25f);
        }
        for (int i = 0; i < COLS * KLEN; i++) {
            b.add(i * 4).putFloat((i % 5) * 0.5f);
        }
        for (int i = 0; i < HALVES; i++) {
            halves.add(i * 2).putShort((short) (0x3000 + i % 4096));
        }
        for (int i = 0; i < QROWS * BLOCKS * 32; i++) {
            q.add(i).putByte((byte) (i % 251 - 125));
        }
        for (int i = 0; i < QROWS * BLOCKS; i++) {
            scale.add(i * 2).putShort((short) (0x2000 + i % 512));
        }
        for (int i = 0; i < BLOCKS * 32; i++) {
            x.add(i * 4).putFloat((i % 11) * 0.125f - 0.5f);
        }
        long bt = Long.MAX_VALUE;
        long bl = Long.MAX_VALUE;
        long bu = Long.MAX_VALUE;
        long bq = Long.MAX_VALUE;
        long u2 = Long.MAX_VALUE;
        long q2 = Long.MAX_VALUE;
        double tileSum = 0;
        double wideSum = 0;
        long w = Long.MAX_VALUE;
        double localsSum = 0;
        for (int rep = 0; rep < REPS; rep++) {
            long t0 = System.nanoTime();
            for (int n = 0; n < 50; n++) {
                tile(panel, b, c, acc);
            }
            long t1 = System.nanoTime();
            tileSum = sum(c, COLS * WIDTH);
            long t2 = System.nanoTime();
            for (int n = 0; n < 50; n++) {
                tileLocals(panel, b, c);
            }
            long t3 = System.nanoTime();
            localsSum = sum(c, COLS * WIDTH);
            long w0 = System.nanoTime();
            for (int n = 0; n < 50; n++) {
                tile32(panel, b, c);
            }
            w = Math.min(w, System.nanoTime() - w0);
            wideSum = sum(c, COLS * WIDTH);
            long t4 = System.nanoTime();
            for (int n = 0; n < 1000; n++) {
                upcast(halves, up);
            }
            long t5 = System.nanoTime();
            for (int n = 0; n < 50; n++) {
                q8dot(q, scale, x, out, acc);
            }
            long t6 = System.nanoTime();
long t7 = System.nanoTime();
for (int n = 0; n < 1000; n++) {
    upcastTwoPass(halves, up);
}
long t8 = System.nanoTime();
for (int n = 0; n < 50; n++) {
    q8dotLanes(q, scale, x, out, acc);
}
long t9 = System.nanoTime();
u2 = Math.min(u2, t8 - t7);
q2 = Math.min(q2, t9 - t8);
bt = Math.min(bt, t1 - t0);
            bl = Math.min(bl, t3 - t2);
            bu = Math.min(bu, t5 - t4);
            bq = Math.min(bq, t6 - t5);
        }
        transposeBench();
        report("tile", (int) (bt / 50 / 1000), tileSum);
        report("tile-locals", (int) (bl / 50 / 1000), localsSum);
        report("tile-32-locals", (int) (w / 50 / 1000), wideSum);
        report("upcast", (int) (bu / 1000 / 1000), sum(up, HALVES));
        report("q8dot", (int) (bq / 50 / 1000), sum(out, QROWS));
        report("upcast-two-pass", (int) (u2 / 1000 / 1000), sum(up, HALVES));
        report("q8dot-lanes", (int) (q2 / 50 / 1000), sum(out, QROWS));
        free(panel);
        free(b);
        free(c);
        free(acc);
        free(halves);
        free(up);
        free(q);
        free(scale);
        free(x);
        free(out);
    }
}
