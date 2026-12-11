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

import kernelyuv.YuvKernel;
import org.teavm.interop.Address;
import org.teavm.interop.Export;
import org.teavm.interop.Function;
import org.teavm.interop.c.Atomics;
import org.teavm.interop.c.NoGcThreads;

/**
 * A decode thread feeding a ring of frames, as a library without a heap ({@code --gc none}): FFMS2 decodes a video on
 * a teavmc thread, the colour kernel converts each frame to BGRA straight into a ring slot, and the caller (a JVM
 * through FFM, at the video's frame rate) takes frames from the other end. The caller runs {@code teavm_main} once,
 * then {@code pipeline_open}, {@code pipeline_take} / {@code pipeline_release} per frame, and {@code pipeline_close}.
 */
public final class Pipeline {
    private Pipeline() {
    }

    // control block: source (0), ring (8), thread (16), width (24), height (28), frames (32), fps numerator (36),
    // fps denominator (40); stop flag (64) and done flag (68), each set once; decode error info (72), times the
    // decoder found the ring full (80), output formats for FFMS2 (96); the error info itself (128) and its message
    // buffer (160)
    static final int SOURCE = 0;
    static final int RING = 8;
    static final int THREAD = 16;
    static final int WIDTH = 24;
    static final int HEIGHT = 28;
    static final int FRAMES = 32;
    static final int FPS_NUM = 36;
    static final int FPS_DEN = 40;
    static final int STOP = 64;
    static final int DONE = 68;
    static final int ERROR = 72;
    static final int WAITS = 80;
    static final int FORMATS = 96;
    static final int ERROR_INFO = 128;
    static final int MESSAGE = 160;
    static final int MESSAGE_SIZE = 1024;
    static final int SIZE = MESSAGE + MESSAGE_SIZE;

    public static void main(String[] args) {
        // nothing to do: a library; main only lets the runtime initialize
    }

    /**
     * Opens {@code path} (a C string), indexes it and starts the decode thread with a ring of {@code slots} frames.
     * Returns the pipeline, or address 0 with FFMS2's message copied to {@code message} ({@code messageSize} bytes).
     */
    @Export(name = "pipeline_open")
    public static Address open(Address path, int slots, int decoderThreads, Address message, int messageSize) {
        Address p = Ring.malloc(SIZE);
        for (int i = 0; i < MESSAGE; i += 8) {
            p.add(i).putLong(0);
        }
        Address error = p.add(ERROR_INFO);
        error.add(Ffms.ERROR_BUFFER_SIZE).putInt(MESSAGE_SIZE);
        error.add(Ffms.ERROR_BUFFER).putAddress(p.add(MESSAGE));
        p.add(MESSAGE).putByte((byte) 0);
        p.add(ERROR).putAddress(error);

        Ffms.init(0, 0);
        Address indexer = Ffms.createIndexer(path, error);
        Address index = indexer.toLong() == 0 ? indexer : Ffms.doIndexing2(indexer, Ffms.IEH_ABORT, error);
        int track = index.toLong() == 0 ? -1 : Ffms.getFirstTrackOfType(index, Ffms.TYPE_VIDEO, error);
        Address source = track < 0 ? Address.fromLong(0)
                : Ffms.createVideoSource(path, track, index, decoderThreads, Ffms.SEEK_NORMAL, error);
        if (index.toLong() != 0) {
            Ffms.destroyIndex(index);
        }
        if (source.toLong() == 0) {
            return fail(p, message, messageSize);
        }
        p.add(SOURCE).putAddress(source);
        Address properties = Ffms.getVideoProperties(source);
        p.add(FRAMES).putInt(properties.add(Ffms.NUM_FRAMES).getInt());
        p.add(FPS_NUM).putInt(properties.add(Ffms.FPS_NUMERATOR).getInt());
        p.add(FPS_DEN).putInt(properties.add(Ffms.FPS_DENOMINATOR).getInt());
        Address first = Ffms.getFrame(source, 0, error);
        if (first.toLong() == 0) {
            return fail(p, message, messageSize);
        }
        int width = first.add(Ffms.ENCODED_WIDTH).getInt() & ~1;
        int height = first.add(Ffms.ENCODED_HEIGHT).getInt();
        // output: 4:2:0 planar at the coded size, whatever the file holds
        Address formats = p.add(FORMATS);
        formats.putInt(Ffms.PIX_FMT_YUV420P);
        formats.add(4).putInt(-1);
        if (Ffms.setOutputFormatV2(source, formats, width, height, Ffms.RESIZER_POINT, error) != 0) {
            return fail(p, message, messageSize);
        }
        p.add(WIDTH).putInt(width);
        p.add(HEIGHT).putInt(height);
        Address ring = Ring.create(slots, width * height * 4);
        p.add(RING).putAddress(ring);
        p.add(THREAD).putLong(NoGcThreads.start(Function.get(NoGcThreads.Entry.class, Pipeline.class, "decode"), p));
        return p;
    }

    static Address fail(Address p, Address message, int messageSize) {
        copy(p.add(MESSAGE), message, messageSize);
        Address source = p.add(SOURCE).getAddress();
        if (source.toLong() != 0) {
            Ffms.destroyVideoSource(source);
        }
        Ring.free(p);
        return Address.fromLong(0);
    }

    static void copy(Address from, Address to, int size) {
        if (size <= 0) {
            return;
        }
        int i = 0;
        while (i < size - 1 && from.add(i).getByte() != 0) {
            to.add(i).putByte(from.add(i).getByte());
            ++i;
        }
        to.add(i).putByte((byte) 0);
    }

    @Export(name = "pipeline_width")
    public static int width(Address p) {
        return p.add(WIDTH).getInt();
    }

    @Export(name = "pipeline_height")
    public static int height(Address p) {
        return p.add(HEIGHT).getInt();
    }

    @Export(name = "pipeline_frames")
    public static int frames(Address p) {
        return p.add(FRAMES).getInt();
    }

    @Export(name = "pipeline_fps_num")
    public static int fpsNumerator(Address p) {
        return p.add(FPS_NUM).getInt();
    }

    @Export(name = "pipeline_fps_den")
    public static int fpsDenominator(Address p) {
        return p.add(FPS_DEN).getInt();
    }

    /**
     * The oldest decoded frame (BGRA, width x height, 4 bytes a pixel), or address 0 when none is ready yet; when
     * the decoder has stopped, address 0 and {@code pipeline_done} is 1.
     */
    @Export(name = "pipeline_take")
    public static Address take(Address p) {
        return Ring.peek(p.add(RING).getAddress());
    }

    /** How many decoded frames wait in the ring (a player waits for a full ring before it starts). */
    @Export(name = "pipeline_ready")
    public static int ready(Address p) {
        return Ring.filled(p.add(RING).getAddress());
    }

    /** The frame number of the frame {@code pipeline_take} returned. */
    @Export(name = "pipeline_frame_number")
    public static long frameNumber(Address frame) {
        return Ring.sequence(frame);
    }

    @Export(name = "pipeline_release")
    public static void release(Address p) {
        Ring.release(p.add(RING).getAddress());
    }

    /** 1 when the decoder has stopped: every frame is in the ring, or decoding failed (the message says why). */
    @Export(name = "pipeline_done")
    public static int done(Address p) {
        return Atomics.getIntAcquire(p.add(DONE));
    }

    /**
     * Stops the decoder, waits for it, and frees everything; copies a decoding error, if any, to message. Returns how
     * often the decoder found the ring full and slept a millisecond.
     */
    @Export(name = "pipeline_close")
    public static long close(Address p, Address message, int messageSize) {
        Atomics.setIntRelease(p.add(STOP), 1);
        NoGcThreads.join(p.add(THREAD).getLong());
        copy(p.add(MESSAGE), message, messageSize);
        Ffms.destroyVideoSource(p.add(SOURCE).getAddress());
        Ring.destroy(p.add(RING).getAddress());
        long waits = p.add(WAITS).getLong();
        Ring.free(p);
        return waits;
    }

    static void decode(Address p) {
        Address source = p.add(SOURCE).getAddress();
        Address ring = p.add(RING).getAddress();
        Address error = p.add(ERROR).getAddress();
        int width = p.add(WIDTH).getInt();
        int height = p.add(HEIGHT).getInt();
        int frames = p.add(FRAMES).getInt();
        long waits = 0;
        for (int n = 0; n < frames && Atomics.getIntAcquire(p.add(STOP)) == 0; ++n) {
            Address frame = Ffms.getFrame(source, n, error);
            if (frame.toLong() == 0) {
                break;
            }
            Address out = Ring.claim(ring);
            while (out.toLong() == 0 && Atomics.getIntAcquire(p.add(STOP)) == 0) {
                ++waits;
                NoGcThreads.sleep(1);
                out = Ring.claim(ring);
            }
            if (out.toLong() == 0) {
                break;
            }
            Address planes = frame.add(Ffms.DATA);
            Address strides = frame.add(Ffms.LINESIZE);
            YuvKernel.convertPairs(planes.getAddress(), planes.add(8).getAddress(), planes.add(16).getAddress(),
                    strides.getInt(), strides.add(4).getInt(), 0, width, 0, height, out);
            Ring.publish(ring);
        }
        p.add(WAITS).putLong(waits);
        Atomics.setIntRelease(p.add(DONE), 1);
    }
}
