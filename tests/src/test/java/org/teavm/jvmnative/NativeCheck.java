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
package org.teavm.jvmnative;

import org.teavm.interop.Address;
import org.teavm.interop.Function;
import org.teavm.interop.Import;
import org.teavm.interop.Structure;
import org.teavm.interop.Unmanaged;
import org.teavm.interop.c.Include;

/**
 * Structures, function pointers both ways and Java arrays handed to C: one source that must print the same lines on a
 * plain JVM (with the {@code interop/jvm} agent) and compiled to C. Uses nothing of the test framework, so that
 * {@code interop/jvm/check.sh} can run it on its own.
 */
public final class NativeCheck {
    private NativeCheck() {
    }

    static class Item extends Structure {
        byte tag;
        int key;
        long weight;
        Compare order;
        Item next;
    }

    static class Labelled extends Item {
        short label;
    }

    abstract static class Compare extends Function {
        public abstract int compare(Address a, Address b);
    }

    // the same C signature under another name, so that the cast below has to make a function from the pointer
    abstract static class RawCompare extends Function {
        public abstract int compare(Address a, Address b);
    }

    @Import(name = "malloc")
    @Include("stdlib.h")
    static native Address malloc(long size);

    @Import(name = "free")
    @Include("stdlib.h")
    static native void free(Address block);

    @Import(name = "qsort")
    @Include("stdlib.h")
    static native void qsort(Address base, long count, long size, Address compare);

    @Import(name = "memcpy")
    @Include("string.h")
    static native Address memcpy(Address target, Address source, long size);

    @Import(name = "strlen")
    @Include("string.h")
    static native long strlen(Address text);

    @Unmanaged
    static int ascending(Address a, Address b) {
        return Integer.compare(a.getInt(), b.getInt());
    }

    // only on the JVM: C has no way to carry an exception through qsort
    static int failing(Address a, Address b) {
        throw new IllegalStateException("thrown in a callback");
    }

    public static void main(String[] args) {
        if (args.length == 0) {
            System.out.print(run());
        } else if (args[0].equals("overrun")) {
            // one byte short of the structure: the last field write does not fit
            Item item = malloc(Structure.sizeOf(Item.class) - 1).toStructure();
            item.key = 1;
            item.next = item;
        } else {
            var block = malloc(8);
            // through memory: inline, TeaVM passes the typed C function uncast, which clang 23 rejects
            block.putAddress((Address) (Object) Function.get(Compare.class, NativeCheck.class, "failing"));
            qsort(block, 2, 4, block.getAddress());
        }
    }

    public static String run() {
        var out = new StringBuilder();
        structures(out);
        callbacks(out);
        arrays(out);
        return out.toString();
    }

    private static void structures(StringBuilder out) {
        var size = Structure.sizeOf(Labelled.class);
        out.append("sizes ").append(Structure.sizeOf(Item.class)).append(' ').append(size).append('\n');
        var block = malloc(3L * size);
        Labelled first = block.toStructure();
        var second = Structure.add(Labelled.class, first, 1);
        var third = block.add(Labelled.class, 2).<Labelled>toStructure();
        first.tag = -3;
        first.key = 100_000;
        first.weight = 1L << 40;
        first.label = 7;
        first.next = second;
        second.next = third;
        second.order = null;
        third.next = null;
        third.key = 5;
        Item walked = first.next.next;
        out.append("fields ").append(first.tag).append(' ').append(first.key).append(' ').append(first.weight)
                .append(' ').append(first.label).append('\n');
        out.append("walk ").append(walked.key).append(' ').append(walked == third).append(' ')
                .append(third.next == null).append(' ').append(second.order == null).append('\n');
        out.append("stride ").append(second.toAddress().toLong() - block.toLong()).append(' ')
                .append(block.add(4).getInt()).append('\n');
        Item parent = first.cast();
        out.append("cast ").append(parent.weight).append('\n');
        free(block);
    }

    private static void callbacks(StringBuilder out) {
        var values = new int[] { 41, -7, 1000, 3, 0 };
        var block = malloc(4L * values.length);
        for (var i = 0; i < values.length; ++i) {
            block.add(4 * i).putInt(values[i]);
        }
        var order = Function.get(Compare.class, NativeCheck.class, "ascending");
        qsort(block, values.length, 4, (Address) (Object) order);
        out.append("sorted");
        for (var i = 0; i < values.length; ++i) {
            out.append(' ').append(block.add(4 * i).getInt());
        }
        out.append('\n');

        var holder = malloc(Structure.sizeOf(Item.class));
        Item item = holder.toStructure();
        item.order = order;
        out.append("through a field ").append(item.order.compare(block, block.add(4))).append('\n');
        var raw = (RawCompare) (Object) (Address) (Object) order;
        out.append("through a C pointer ").append(raw.compare(block.add(4), block)).append(' ')
                .append(Function.isNull(raw)).append('\n');
        free(holder);
        free(block);
    }

    private static void arrays(StringBuilder out) {
        var source = new int[] { 1, 2, 3, 4 };
        var target = new int[4];
        memcpy(Address.ofData(target).add(4), Address.ofData(source), 12);
        out.append("array");
        for (var value : target) {
            out.append(' ').append(value);
        }
        var text = new byte[] { 't', 'e', 'a', 0 };
        Address.ofData(text).add(2).putByte((byte) 'n');
        out.append("\nstrlen ").append(strlen(Address.ofData(text))).append(' ').append((char) text[2]).append('\n');
    }
}
