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
package pipeline;

import org.teavm.interop.Address;
import org.teavm.interop.Export;
import org.teavm.interop.Function;
import org.teavm.interop.Import;
import org.teavm.interop.c.Atomics;
import org.teavm.interop.c.Include;
import org.teavm.interop.c.NoGcThreads;
import org.teavm.interop.c.NonBlocking;

/**
 * The audio half beside {@link Pipeline}, as a library without a heap: a teavmc thread decodes the audio track with
 * FFMS2 into a lock-free ring, and miniaudio's own thread calls {@link #fill}, which copies the samples to the device
 * and counts the sample frames handed to it. That count is the clock the video follows.
 */
public final class Audio {
    private Audio() {
    }

    // control block. Set before the device starts: source (0), ring (8), thread (16), device (24), channels (32),
    // rate (36), frame bytes (40), total sample frames (48). Stop (64), done (68). The clock (128), written by the
    // callback only (release). The callback's own, read after the device is closed: offset in the slot (192),
    // callbacks (200), dropouts (208), silent frames (216), first (224), worst (232) and summed (240) callback
    // nanoseconds, checksum (248). Decoder waits (256), error info (264) and its message buffer (296).
    static final int SOURCE = 0;
    static final int RING = 8;
    static final int THREAD = 16;
    static final int DEVICE = 24;
    static final int CHANNELS = 32;
    static final int RATE = 36;
    static final int FRAME_BYTES = 40;
    static final int TOTAL = 48;
    static final int STOP = 64;
    static final int DONE = 68;
    static final int PLAYED = 128;
    static final int OFFSET = 192;
    static final int CALLBACKS = 200;
    static final int DROPOUTS = 208;
    static final int SILENT = 216;
    static final int FIRST_NS = 224;
    static final int WORST_NS = 232;
    static final int SUM_NS = 240;
    static final int HASH = 248;
    static final int WAITS = 256;
    static final int ERROR_INFO = 264;
    static final int MESSAGE = 296;
    static final int MESSAGE_SIZE = 1024;
    static final int SIZE = MESSAGE + MESSAGE_SIZE;

    // a ring slot: the sample frames in it (int), then the samples from SAMPLES
    static final int SAMPLES = 16;
    static final int CHUNK = 1024;
    static final int PERIOD = 480;

    abstract static class DataCallback extends NoGcThreads.Callback {
        @NonBlocking
        abstract void call(Address device, Address output, Address input, int frames);
    }

    @Import(name = "aout_open")
    @Include(value = "audio_out.h", isSystem = false)
    static native Address deviceOpen(int nullBackend, int format, int channels, int rate, int periodFrames,
            float volume, DataCallback callback, Address user);

    @Import(name = "aout_start")
    @Include(value = "audio_out.h", isSystem = false)
    static native int deviceStart(Address device);

    @Import(name = "aout_close")
    @Include(value = "audio_out.h", isSystem = false)
    static native void deviceClose(Address device);

    @Import(name = "aout_period")
    @Include(value = "audio_out.h", isSystem = false)
    static native int devicePeriod(Address device);

    @Import(name = "aout_backend")
    @Include(value = "audio_out.h", isSystem = false)
    static native Address deviceBackend(Address device);

    @NonBlocking
    @Import(name = "aout_user_data")
    @Include(value = "audio_out.h", isSystem = false)
    static native Address userData(Address device);

    @NonBlocking
    @Import(name = "aout_now_ns")
    @Include(value = "audio_out.h", isSystem = false)
    static native long now();

    @NonBlocking
    @Import(name = "memcpy")
    @Include("string.h")
    static native void copy(Address to, Address from, long bytes);

    @NonBlocking
    @Import(name = "memset")
    @Include("string.h")
    static native void set(Address to, int value, long bytes);

    public static void main(String[] args) {
        // nothing to do: a library; this main reaches the video half's exports too
        Pipeline.main(args);
    }

    /**
     * Opens the audio track of {@code path}, starts its decode thread with a ring of {@code slots} chunks and opens
     * the device, stopped. Returns the player, or address 0 with a message copied to {@code message}.
     */
    @Export(name = "audio_open")
    public static Address open(Address path, int slots, int nullBackend, float volume, Address message,
            int messageSize) {
        Address a = Ring.malloc(SIZE);
        set(a, 0, SIZE);
        Address error = a.add(ERROR_INFO);
        error.add(Ffms.ERROR_BUFFER_SIZE).putInt(MESSAGE_SIZE);
        error.add(Ffms.ERROR_BUFFER).putAddress(a.add(MESSAGE));

        Ffms.init(0, 0);
        Address indexer = Ffms.createIndexer(path, error);
        Address index = indexer;
        if (indexer.toLong() != 0) {
            FfmsAudio.trackTypeIndexSettings(indexer, FfmsAudio.TYPE_AUDIO, 1, 0);
            index = Ffms.doIndexing2(indexer, Ffms.IEH_ABORT, error);
        }
        int track = index.toLong() == 0 ? -1 : Ffms.getFirstTrackOfType(index, FfmsAudio.TYPE_AUDIO, error);
        Address source = track < 0 ? Address.fromLong(0)
                : FfmsAudio.createAudioSource(path, track, index, FfmsAudio.DELAY_FIRST_VIDEO_TRACK, error);
        if (index.toLong() != 0) {
            Ffms.destroyIndex(index);
        }
        if (source.toLong() == 0) {
            return fail(a, message, messageSize);
        }
        a.add(SOURCE).putAddress(source);
        Address properties = FfmsAudio.getAudioProperties(source);
        int channels = properties.add(FfmsAudio.CHANNELS).getInt();
        int rate = properties.add(FfmsAudio.SAMPLE_RATE).getInt();
        int frameBytes = channels * (properties.add(FfmsAudio.BITS_PER_SAMPLE).getInt() / 8);
        a.add(CHANNELS).putInt(channels);
        a.add(RATE).putInt(rate);
        a.add(FRAME_BYTES).putInt(frameBytes);
        a.add(TOTAL).putLong(properties.add(FfmsAudio.NUM_SAMPLES).getLong());
        a.add(RING).putAddress(Ring.create(slots, SAMPLES + CHUNK * frameBytes));
        Address device = deviceOpen(nullBackend, properties.add(FfmsAudio.SAMPLE_FORMAT).getInt(), channels, rate,
                PERIOD, volume, Function.get(DataCallback.class, Audio.class, "fill"), a);
        if (device.toLong() == 0) {
            Ring.destroy(a.add(RING).getAddress());
            return fail(a, message, messageSize);
        }
        a.add(DEVICE).putAddress(device);
        a.add(THREAD).putLong(NoGcThreads.start(Function.get(NoGcThreads.Entry.class, Audio.class, "decode"), a));
        return a;
    }

    static Address fail(Address a, Address message, int messageSize) {
        Pipeline.copy(a.add(MESSAGE), message, messageSize);
        Address source = a.add(SOURCE).getAddress();
        if (source.toLong() != 0) {
            FfmsAudio.destroyAudioSource(source);
        }
        Ring.free(a);
        return Address.fromLong(0);
    }

    /** 1 when the ring is full, or the whole track is in it: the device may start. */
    @Export(name = "audio_ready")
    public static int ready(Address a) {
        Address ring = a.add(RING).getAddress();
        return Atomics.getIntAcquire(a.add(DONE)) != 0 || Ring.filled(ring) >= ring.add(Ring.COUNT).getInt() ? 1 : 0;
    }

    @Export(name = "audio_start")
    public static int start(Address a) {
        return deviceStart(a.add(DEVICE).getAddress());
    }

    /** The clock: sample frames of the track handed to the device (silence after its end counted too). */
    @Export(name = "audio_played")
    public static long played(Address a) {
        return Atomics.getLongAcquire(a.add(PLAYED));
    }

    @Export(name = "audio_rate")
    public static int rate(Address a) {
        return a.add(RATE).getInt();
    }

    /** The track's length in sample frames. */
    @Export(name = "audio_total")
    public static long total(Address a) {
        return a.add(TOTAL).getLong();
    }

    @Export(name = "audio_period")
    public static int period(Address a) {
        return devicePeriod(a.add(DEVICE).getAddress());
    }

    @Import(name = "aout_latency")
    @Include(value = "audio_out.h", isSystem = false)
    static native int deviceLatency(Address device);

    /** Sample frames handed to the device and not yet heard. */
    @Export(name = "audio_latency")
    public static int latency(Address a) {
        return deviceLatency(a.add(DEVICE).getAddress());
    }

    @Export(name = "audio_backend")
    public static Address backend(Address a) {
        return deviceBackend(a.add(DEVICE).getAddress());
    }

    /**
     * Closes the device and the decoder and frees everything. {@code stats} (8 longs): callbacks, dropouts, silent
     * frames, first, worst and summed callback nanoseconds, checksum of the samples, decoder waits.
     */
    @Export(name = "audio_close")
    public static void close(Address a, Address stats, Address message, int messageSize) {
        deviceClose(a.add(DEVICE).getAddress());
        Atomics.setIntRelease(a.add(STOP), 1);
        NoGcThreads.join(a.add(THREAD).getLong());
        copy(stats, a.add(CALLBACKS), 7 * 8L);
        stats.add(7 * 8).putLong(a.add(WAITS).getLong());
        Pipeline.copy(a.add(MESSAGE), message, messageSize);
        FfmsAudio.destroyAudioSource(a.add(SOURCE).getAddress());
        Ring.destroy(a.add(RING).getAddress());
        Ring.free(a);
    }

    static void decode(Address a) {
        Address source = a.add(SOURCE).getAddress();
        Address ring = a.add(RING).getAddress();
        Address error = a.add(ERROR_INFO);
        long total = a.add(TOTAL).getLong();
        long waits = 0;
        long next = 0;
        while (next < total && Atomics.getIntAcquire(a.add(STOP)) == 0) {
            Address out = Ring.claim(ring);
            if (out.toLong() == 0) {
                ++waits;
                NoGcThreads.sleep(1);
                continue;
            }
            int count = total - next < CHUNK ? (int) (total - next) : CHUNK;
            if (FfmsAudio.getAudio(source, out.add(SAMPLES), next, count, error) != 0) {
                break;
            }
            out.putInt(count);
            Ring.publish(ring);
            next += count;
        }
        a.add(WAITS).putLong(waits);
        Atomics.setIntRelease(a.add(DONE), 1);
    }

    /** The device's callback, on miniaudio's thread. */
    static void fill(Address device, Address output, Address input, int frames) {
        long started = now();
        Address a = userData(device);
        Address ring = a.add(RING).getAddress();
        int frameBytes = a.add(FRAME_BYTES).getInt();
        int offset = a.add(OFFSET).getInt();
        long hash = a.add(HASH).getLong();
        long played = a.add(PLAYED).getLong();
        int filled = 0;
        while (filled < frames) {
            // done is read before the ring: done and then empty means nothing more will come
            boolean done = Atomics.getIntAcquire(a.add(DONE)) != 0;
            Address slot = Ring.peek(ring);
            if (slot.toLong() == 0) {
                int rest = frames - filled;
                set(output.add(filled * frameBytes), 0, (long) rest * frameBytes);
                if (done) {
                    played += rest;
                } else {
                    a.add(DROPOUTS).putLong(a.add(DROPOUTS).getLong() + 1);
                    a.add(SILENT).putLong(a.add(SILENT).getLong() + rest);
                }
                break;
            }
            int count = slot.getInt();
            int n = count - offset < frames - filled ? count - offset : frames - filled;
            Address from = slot.add(SAMPLES + offset * frameBytes);
            copy(output.add(filled * frameBytes), from, (long) n * frameBytes);
            // one step per 32 bits, so the sum does not depend on where the periods fall
            for (int i = 0; i < n * frameBytes; i += 4) {
                hash = (hash ^ from.add(i).getInt()) * 0x100000001B3L;
            }
            filled += n;
            offset += n;
            played += n;
            if (offset == count) {
                offset = 0;
                Ring.release(ring);
            }
        }
        a.add(OFFSET).putInt(offset);
        a.add(HASH).putLong(hash);
        Atomics.setLongRelease(a.add(PLAYED), played);
        long took = now() - started;
        long callbacks = a.add(CALLBACKS).getLong();
        if (callbacks == 0) {
            a.add(FIRST_NS).putLong(took);
        } else if (took > a.add(WORST_NS).getLong()) {
            a.add(WORST_NS).putLong(took);
        }
        a.add(SUM_NS).putLong(a.add(SUM_NS).getLong() + took);
        a.add(CALLBACKS).putLong(callbacks + 1);
    }
}
