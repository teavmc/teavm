package probe;

import org.teavm.interop.Address;
import org.teavm.interop.Import;
import org.teavm.interop.c.Include;

public final class Fuse {
    @Import(name = "malloc")
    @Include("stdlib.h")
    static native Address malloc(int size);

    @Import(name = "printf")
    @Include("stdio.h")
    static native int printf(String format, double value);

    public static void main(String[] args) {
        Address p = malloc(8);
        float one = (int) (System.nanoTime() >>> 63) + 1;
        p.putFloat(one + one / 4096f);
        p.add(4).putFloat(-(one + one / 2048f));
        float b = p.getFloat();
        float a = p.add(4).getFloat();
        printf("a + b*b, Java says 0: %g\n", a + b * b);
    }
}
