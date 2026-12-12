package probe;

import org.teavm.interop.Address;
import org.teavm.interop.Import;
import org.teavm.interop.c.Include;

public final class Alias {
    @Import(name = "malloc")
    @Include("stdlib.h")
    static native Address malloc(int size);

    @Import(name = "printf")
    @Include("stdio.h")
    static native int printf(String format, int value);

    static int f(Address a, Address b) {
        a.putInt(1);
        b.putFloat(2f);
        return a.getInt();
    }

    public static void main(String[] args) {
        Address p = malloc(4);
        printf("same address, Java says 1073741824: %d\n", f(p, p.add((int) (System.nanoTime() >>> 63) * 4)));
    }
}
