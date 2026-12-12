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

/** FFMS2's audio functions and the offsets of the FFMS_AudioProperties fields, for 64-bit targets. */
public final class FfmsAudio {
    private FfmsAudio() {
    }

    static final int TYPE_AUDIO = 1;
    static final int DELAY_FIRST_VIDEO_TRACK = -1;

    // SampleFormat, SampleRate, BitsPerSample, Channels (int), ChannelLayout, NumSamples (int64)
    static final int SAMPLE_FORMAT = 0;
    static final int SAMPLE_RATE = 4;
    static final int BITS_PER_SAMPLE = 8;
    static final int CHANNELS = 12;
    static final int NUM_SAMPLES = 24;

    @Import(name = "FFMS_TrackTypeIndexSettings")
    @Include("ffms.h")
    static native void trackTypeIndexSettings(Address indexer, int trackType, int index, int dump);

    @Import(name = "FFMS_CreateAudioSource")
    @Include("ffms.h")
    static native Address createAudioSource(Address sourceFile, int track, Address index, int delayMode,
            Address errorInfo);

    @Import(name = "FFMS_GetAudioProperties")
    @Include("ffms.h")
    static native Address getAudioProperties(Address source);

    @Import(name = "FFMS_GetAudio")
    @Include("ffms.h")
    static native int getAudio(Address source, Address buffer, long start, long count, Address errorInfo);

    @Import(name = "FFMS_DestroyAudioSource")
    @Include("ffms.h")
    static native void destroyAudioSource(Address source);
}
