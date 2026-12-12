import jdk.incubator.vector.*;
import java.nio.ByteOrder;
import java.lang.foreign.*;

/** The kernels of c/kernels.c on the JVM with the Vector API (heap arrays). */
public final class KernelTileVec {
    static final VectorSpecies<Float> F = FloatVector.SPECIES_256;
    static final int KLEN = 256, COLS = 64, WIDTH = 29, HALVES = 16384, BLOCKS = 256, QROWS = 8;

    static float h2f(short h) { return Float.float16ToFloat(h); }

    static void tile(float[] panel, float[] b, float[] c) {
        VectorMask<Float> tail = F.indexInRange(24, WIDTH);
        for (int col = 0; col < COLS; col++) {
            FloatVector a0 = FloatVector.zero(F), a1 = a0, a2 = a0, a3 = a0;
            for (int k = 0; k < KLEN; k++) {
                FloatVector s = FloatVector.broadcast(F, b[col * KLEN + k]);
                a0 = FloatVector.fromArray(F, panel, k * 32).fma(s, a0);
                a1 = FloatVector.fromArray(F, panel, k * 32 + 8).fma(s, a1);
                a2 = FloatVector.fromArray(F, panel, k * 32 + 16).fma(s, a2);
                a3 = FloatVector.fromArray(F, panel, k * 32 + 24).fma(s, a3);
            }
            a0.intoArray(c, col * WIDTH);
            a1.intoArray(c, col * WIDTH + 8);
            a2.intoArray(c, col * WIDTH + 16);
            a3.intoArray(c, col * WIDTH + 24, tail);
        }
    }

    static void upcast(short[] in, float[] out) {
        for (int i = 0; i < HALVES; i++) out[i] = h2f(in[i]);
    }

    static void q8dot(byte[] q, short[] scale, float[] x, float[] out) {
        for (int r = 0; r < QROWS; r++) {
            float acc = 0;
            for (int blk = 0; blk < BLOCKS; blk++) {
                int base = (r * BLOCKS + blk) * 32;
                FloatVector s = FloatVector.zero(F);
                for (int e = 0; e < 32; e += 8) {
                    FloatVector w = (FloatVector) ByteVector.fromArray(ByteVector.SPECIES_64, q, base + e)
                            .convertShape(VectorOperators.B2F, F, 0);
                    s = w.fma(FloatVector.fromArray(F, x, blk * 32 + e), s);
                }
                acc += h2f(scale[r * BLOCKS + blk]) * s.reduceLanes(VectorOperators.ADD);
            }
            out[r] = acc;
        }
    }

    static String report(String name, long best, int reps, float[] v) {
        double sum = 0;
        for (float f : v) sum += f;
        return name + " us " + best / reps / 1000 + " sum " + String.format("%.6g", sum);
    }

    public static void main(String[] args) {
        float[] panel = new float[KLEN * 32], b = new float[COLS * KLEN], c = new float[COLS * WIDTH];
        short[] halves = new short[HALVES], scale = new short[QROWS * BLOCKS];
        float[] up = new float[HALVES], x = new float[BLOCKS * 32], out = new float[QROWS];
        byte[] q = new byte[QROWS * BLOCKS * 32];
        for (int i = 0; i < panel.length; i++) panel[i] = (i % 7) * 0.25f;
        for (int i = 0; i < b.length; i++) b[i] = (i % 5) * 0.5f;
        for (int i = 0; i < HALVES; i++) halves[i] = (short) (0x3000 + i % 4096);
        for (int i = 0; i < q.length; i++) q[i] = (byte) (i % 251 - 125);
        for (int i = 0; i < scale.length; i++) scale[i] = (short) (0x2000 + i % 512);
        for (int i = 0; i < x.length; i++) x[i] = (i % 11) * 0.125f - 0.5f;
        long bt = Long.MAX_VALUE, bu = bt, bq = bt;
        for (int rep = 0; rep < 30; rep++) {
            long t0 = System.nanoTime();
            for (int n = 0; n < 50; n++) tile(panel, b, c);
            long t1 = System.nanoTime();
            for (int n = 0; n < 1000; n++) upcast(halves, up);
            long t2 = System.nanoTime();
            for (int n = 0; n < 50; n++) q8dot(q, scale, x, out);
            long t3 = System.nanoTime();
            bt = Math.min(bt, t1 - t0);
            bu = Math.min(bu, t2 - t1);
            bq = Math.min(bq, t3 - t2);
        }
        System.out.println(report("tile", bt, 50, c));
        System.out.println(report("upcast", bu, 1000, up));
        System.out.println(report("q8dot", bq, 50, out));
    }
}
