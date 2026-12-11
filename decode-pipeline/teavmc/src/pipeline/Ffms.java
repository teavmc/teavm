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
import org.teavm.interop.Import;
import org.teavm.interop.c.Include;

/**
 * The few FFMS2 functions the decoder uses (ffms.h; the same in FFMS2 2.40 and 5.0), and the offsets of the struct
 * fields it reads, for 64-bit targets.
 */
public final class Ffms {
    private Ffms() {
    }

    static final int TYPE_VIDEO = 0;
    static final int IEH_ABORT = 0;
    static final int SEEK_NORMAL = 1;
    static final int RESIZER_POINT = 0x10;
    // AV_PIX_FMT_YUV420P, the first value of FFmpeg's pixel format enum since its start
    static final int PIX_FMT_YUV420P = 0;

    // FFMS_ErrorInfo: ErrorType, SubType, BufferSize (int), Buffer (char *)
    static final int ERROR_INFO_SIZE = 24;
    static final int ERROR_BUFFER_SIZE = 8;
    static final int ERROR_BUFFER = 16;
    // FFMS_VideoProperties
    static final int FPS_DENOMINATOR = 0;
    static final int FPS_NUMERATOR = 4;
    static final int NUM_FRAMES = 16;
    // FFMS_Frame: Data[4] (pointers), Linesize[4] (int), EncodedWidth, EncodedHeight
    static final int DATA = 0;
    static final int LINESIZE = 32;
    static final int ENCODED_WIDTH = 48;
    static final int ENCODED_HEIGHT = 52;

    @Import(name = "FFMS_Init")
    @Include("ffms.h")
    static native void init(int unused1, int unused2);

    @Import(name = "FFMS_CreateIndexer")
    @Include("ffms.h")
    static native Address createIndexer(Address sourceFile, Address errorInfo);

    @Import(name = "FFMS_DoIndexing2")
    @Include("ffms.h")
    static native Address doIndexing2(Address indexer, int errorHandling, Address errorInfo);

    @Import(name = "FFMS_GetFirstTrackOfType")
    @Include("ffms.h")
    static native int getFirstTrackOfType(Address index, int trackType, Address errorInfo);

    @Import(name = "FFMS_CreateVideoSource")
    @Include("ffms.h")
    static native Address createVideoSource(Address sourceFile, int track, Address index, int threads, int seekMode,
            Address errorInfo);

    @Import(name = "FFMS_GetVideoProperties")
    @Include("ffms.h")
    static native Address getVideoProperties(Address source);

    @Import(name = "FFMS_SetOutputFormatV2")
    @Include("ffms.h")
    static native int setOutputFormatV2(Address source, Address targetFormats, int width, int height, int resizer,
            Address errorInfo);

    @Import(name = "FFMS_GetFrame")
    @Include("ffms.h")
    static native Address getFrame(Address source, int n, Address errorInfo);

    @Import(name = "FFMS_DestroyVideoSource")
    @Include("ffms.h")
    static native void destroyVideoSource(Address source);

    @Import(name = "FFMS_DestroyIndex")
    @Include("ffms.h")
    static native void destroyIndex(Address index);
}
