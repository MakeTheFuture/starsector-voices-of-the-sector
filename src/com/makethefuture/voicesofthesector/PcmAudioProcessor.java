package com.makethefuture.voicesofthesector;

import javax.sound.sampled.AudioFormat;

/**
 * Pure-Java PCM WAV parser, frame-aligned byte-offset seeker, pitch-preserving (WSOLA)
 * playback speed changer (0.85x - 1.50x), and software gain scaler.
 *
 * Uses zero java.io.File or java.lang.reflect APIs so it is 100% ScriptClassLoader-safe.
 */
public final class PcmAudioProcessor {

    public static final class PcmClip {
        private final AudioFormat format;
        private final byte[] pcmData;
        private final int sampleRate;
        private final int channels;
        private final int bitsPerSample;
        private final int frameSize;
        private final double durationSeconds;

        public PcmClip(AudioFormat format, byte[] pcmData, int sampleRate, int channels, int bitsPerSample) {
            this.format = format;
            this.pcmData = pcmData;
            this.sampleRate = sampleRate;
            this.channels = channels;
            this.bitsPerSample = bitsPerSample;
            this.frameSize = Math.max(1, channels * (bitsPerSample / 8));
            int totalFrames = pcmData.length / this.frameSize;
            this.durationSeconds = sampleRate > 0 ? ((double) totalFrames / (double) sampleRate) : 0.0;
        }

        public AudioFormat getFormat() { return format; }
        public byte[] getPcmData() { return pcmData; }
        public int getSampleRate() { return sampleRate; }
        public int getChannels() { return channels; }
        public int getBitsPerSample() { return bitsPerSample; }
        public int getFrameSize() { return frameSize; }
        public double getDurationSeconds() { return durationSeconds; }
    }

    private PcmAudioProcessor() {
    }

    /**
     * Parses a standard uncompressed PCM WAV byte array (RIFF/WAVE/fmt /data).
     */
    public static PcmClip parseWav(byte[] wavBytes) {
        if (wavBytes == null || wavBytes.length < 44) {
            throw new IllegalArgumentException("WAV payload too short");
        }
        if (wavBytes[0] != 'R' || wavBytes[1] != 'I' || wavBytes[2] != 'F' || wavBytes[3] != 'F'
                || wavBytes[8] != 'W' || wavBytes[9] != 'A' || wavBytes[10] != 'V' || wavBytes[11] != 'E') {
            throw new IllegalArgumentException("Invalid RIFF/WAVE header");
        }

        int channels = 1;
        int sampleRate = 24000;
        int bitsPerSample = 16;
        int dataOffset = -1;
        int dataLength = 0;

        int pos = 12;
        while (pos + 8 <= wavBytes.length) {
            String chunkId = new String(wavBytes, pos, 4);
            int chunkSize = readIntLE(wavBytes, pos + 4);
            int chunkStart = pos + 8;
            if (chunkSize < 0 || chunkStart > wavBytes.length) {
                break;
            }
            if ("fmt ".equals(chunkId) && chunkStart + 16 <= wavBytes.length) {
                int audioFormat = readShortLE(wavBytes, chunkStart);
                if (audioFormat != 1) {
                    throw new IllegalArgumentException("Unsupported WAV audio format: " + audioFormat);
                }
                channels = readShortLE(wavBytes, chunkStart + 2);
                sampleRate = readIntLE(wavBytes, chunkStart + 4);
                bitsPerSample = readShortLE(wavBytes, chunkStart + 14);
            } else if ("data".equals(chunkId)) {
                dataOffset = chunkStart;
                dataLength = Math.min(chunkSize, wavBytes.length - chunkStart);
                break;
            }
            pos = chunkStart + chunkSize + (chunkSize & 1);
        }

        if (dataOffset < 0 || dataLength <= 0) {
            throw new IllegalArgumentException("WAV missing PCM data chunk");
        }

        byte[] pcm = new byte[dataLength];
        System.arraycopy(wavBytes, dataOffset, pcm, 0, dataLength);
        AudioFormat fmt = new AudioFormat(
                AudioFormat.Encoding.PCM_SIGNED,
                sampleRate,
                bitsPerSample,
                channels,
                Math.max(1, channels * (bitsPerSample / 8)),
                sampleRate,
                false
        );
        return new PcmClip(fmt, pcm, sampleRate, channels, bitsPerSample);
    }

    /**
     * Converts a timestamp in seconds to a frame-aligned PCM byte offset clamped to [0, pcmLength].
     */
    public static int offsetForSeconds(PcmClip clip, double seconds) {
        if (clip == null || clip.getPcmData().length == 0 || clip.getSampleRate() <= 0) {
            return 0;
        }
        double clamped = Math.max(0.0, Math.min(clip.getDurationSeconds(), seconds));
        int frameIndex = (int) Math.round(clamped * clip.getSampleRate());
        int byteOffset = frameIndex * clip.getFrameSize();
        return alignAndClamp(clip, byteOffset);
    }

    /**
     * Computes a new frame-aligned byte offset after a relative seek (e.g. -5.0s or +5.0s).
     */
    public static int seekRelativeOffset(PcmClip clip, int currentByteOffset, double deltaSeconds) {
        if (clip == null || clip.getPcmData().length == 0) {
            return 0;
        }
        double currentSec = secondsForOffset(clip, currentByteOffset);
        return offsetForSeconds(clip, currentSec + deltaSeconds);
    }

    /**
     * Converts a scrub bar fraction in [0.0, 1.0] to a frame-aligned byte offset.
     */
    public static int offsetForFraction(PcmClip clip, float fraction) {
        if (clip == null || clip.getPcmData().length == 0) {
            return 0;
        }
        float clamped = Math.max(0.0f, Math.min(1.0f, fraction));
        int totalFrames = clip.getPcmData().length / clip.getFrameSize();
        int targetFrame = Math.round(clamped * totalFrames);
        return alignAndClamp(clip, targetFrame * clip.getFrameSize());
    }

    public static double secondsForOffset(PcmClip clip, int byteOffset) {
        if (clip == null || clip.getSampleRate() <= 0) {
            return 0.0;
        }
        int clamped = alignAndClamp(clip, byteOffset);
        int frames = clamped / clip.getFrameSize();
        return (double) frames / (double) clip.getSampleRate();
    }

    private static int alignAndClamp(PcmClip clip, int byteOffset) {
        int maxValid = (clip.getPcmData().length / clip.getFrameSize()) * clip.getFrameSize();
        int clamped = Math.max(0, Math.min(maxValid, byteOffset));
        return (clamped / clip.getFrameSize()) * clip.getFrameSize();
    }

    /**
     * Changes playback speed WITHOUT changing pitch (WSOLA: Waveform Similarity Overlap-Add).
     * One-shot version for a whole buffer: output length is about input length / speed.
     * Speeds within 0.001 of 1.0 return an exact copy (no processing at all).
     */
    public static byte[] timeStretchPcm16(byte[] pcm, int channels, int sampleRate, float speed) {
        if (pcm == null || pcm.length == 0) {
            return new byte[0];
        }
        int frameSize = Math.max(1, channels * 2);
        int usable = (pcm.length / frameSize) * frameSize;
        if (isPassthroughSpeed(speed)) {
            return java.util.Arrays.copyOf(pcm, usable);
        }
        TimeStretcher stretcher = new TimeStretcher(sampleRate, channels);
        byte[] head = stretcher.process(pcm, 0, usable, speed);
        byte[] tail = stretcher.flush(speed);
        byte[] out = java.util.Arrays.copyOf(head, head.length + tail.length);
        System.arraycopy(tail, 0, out, head.length, tail.length);
        return out;
    }

    /** True when a speed is close enough to 1.0x that audio should be passed through untouched. */
    public static boolean isPassthroughSpeed(float speed) {
        return Math.abs(speed - 1.0f) < 0.001f;
    }

    /** Wraps raw 16-bit little-endian PCM in a standard WAV container. */
    public static byte[] wrapPcm16Wav(byte[] pcm, int length, int sampleRate, int channels) {
        int dataLen = Math.max(0, Math.min(length, pcm.length));
        int blockAlign = Math.max(1, channels * 2);
        byte[] wav = new byte[44 + dataLen];
        putAscii(wav, 0, "RIFF");
        putIntLE(wav, 4, 36 + dataLen);
        putAscii(wav, 8, "WAVE");
        putAscii(wav, 12, "fmt ");
        putIntLE(wav, 16, 16);
        putShortLE(wav, 20, 1);
        putShortLE(wav, 22, channels);
        putIntLE(wav, 24, sampleRate);
        putIntLE(wav, 28, sampleRate * blockAlign);
        putShortLE(wav, 32, blockAlign);
        putShortLE(wav, 34, 16);
        putAscii(wav, 36, "data");
        putIntLE(wav, 40, dataLen);
        System.arraycopy(pcm, 0, wav, 44, dataLen);
        return wav;
    }

    private static void putAscii(byte[] b, int off, String s) {
        for (int i = 0; i < s.length(); i++) {
            b[off + i] = (byte) s.charAt(i);
        }
    }

    private static void putShortLE(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >> 8) & 0xFF);
    }

    private static void putIntLE(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >> 8) & 0xFF);
        b[off + 2] = (byte) ((v >> 16) & 0xFF);
        b[off + 3] = (byte) ((v >> 24) & 0xFF);
    }

    /**
     * Streaming pitch-preserving time stretcher (WSOLA) for 16-bit little-endian PCM.
     *
     * Feed it audio in any chunk size with {@link #process}; the speed may change between calls.
     * Call {@link #flush} once at the end of a clip and {@link #reset} after a seek.
     * Pure Java, no reflection or file APIs.
     */
    public static final class TimeStretcher {
        private static final double FRAME_SECONDS = 0.030;
        private static final double SEARCH_SECONDS = 0.012;

        private final int channels;
        private final int frameLen;
        private final int hop;
        private final int tolerance;
        private final float[] window;
        private final float[][] ola;
        private float[][] in;
        private int inLen = 0;
        private long inBase = 0;
        private long frameCount = 0;
        private double analysisPos = 0.0;
        private long prevStart = 0;

        public TimeStretcher(int sampleRate, int channels) {
            this.channels = Math.max(1, channels);
            int n = (int) Math.round(Math.max(8000, sampleRate) * FRAME_SECONDS);
            this.frameLen = n + (n & 1);
            this.hop = frameLen / 2;
            this.tolerance = (int) Math.round(Math.max(8000, sampleRate) * SEARCH_SECONDS);
            this.window = new float[frameLen];
            for (int i = 0; i < frameLen; i++) {
                window[i] = (float) (0.5 - 0.5 * Math.cos(2.0 * Math.PI * i / frameLen));
            }
            this.ola = new float[this.channels][frameLen];
            this.in = new float[this.channels][frameLen * 8];
        }

        /** Forgets all buffered audio and starts a fresh stream (use after a seek). */
        public void reset() {
            inLen = 0;
            inBase = 0;
            frameCount = 0;
            analysisPos = 0.0;
            prevStart = 0;
            for (float[] c : ola) {
                java.util.Arrays.fill(c, 0f);
            }
        }

        /** True when nothing is buffered (a fresh or just-flushed stretcher). */
        public boolean isIdle() {
            return frameCount == 0 && inLen == 0;
        }

        public byte[] process(byte[] pcm, int off, int len, float speed) {
            int frameSize = channels * 2;
            int frames = len / frameSize;
            if (frames > 0) {
                ensureCapacity(inLen + frames);
                for (int i = 0; i < frames; i++) {
                    for (int ch = 0; ch < channels; ch++) {
                        int o = off + i * frameSize + ch * 2;
                        in[ch][inLen + i] = (short) ((pcm[o] & 0xFF) | (pcm[o + 1] << 8));
                    }
                }
                inLen += frames;
            }
            return run(speed, false);
        }

        /** Emits whatever is still buffered at the end of a clip, then resets. */
        public byte[] flush(float speed) {
            byte[] out = run(speed, true);
            reset();
            return out;
        }

        private void ensureCapacity(int needed) {
            if (needed <= in[0].length) {
                return;
            }
            int cap = Math.max(needed, in[0].length * 2);
            for (int ch = 0; ch < channels; ch++) {
                in[ch] = java.util.Arrays.copyOf(in[ch], cap);
            }
        }

        private float sample(int ch, long abs) {
            long idx = abs - inBase;
            if (idx < 0 || idx >= inLen) {
                return 0f;
            }
            return in[ch][(int) idx];
        }

        private byte[] run(float speed, boolean finish) {
            float safeSpeed = Math.max(0.25f, Math.min(4.0f, speed));
            byte[] out = new byte[Math.max(1024, frameLen * 4 * channels)];
            int outLen = 0;
            long inEnd;
            while (true) {
                inEnd = inBase + inLen;
                long nominal = Math.round(analysisPos);
                boolean hasPrev = frameCount > 0;
                long lo = hasPrev ? nominal - tolerance : nominal;
                long hi = hasPrev ? nominal + tolerance : nominal;
                if (lo < 0) {
                    lo = 0;
                }
                if (hi < lo) {
                    hi = lo;
                }
                if (finish) {
                    if (nominal >= inEnd || inLen == 0) {
                        break;
                    }
                } else {
                    long needed = hi + frameLen;
                    if (hasPrev) {
                        needed = Math.max(needed, prevStart + hop + frameLen);
                    }
                    if (needed > inEnd) {
                        break;
                    }
                }

                long best = lo;
                if (hasPrev && hi > lo) {
                    long tmpl = prevStart + hop;
                    double bestScore = -Double.MAX_VALUE;
                    for (long c = lo; c <= hi; c++) {
                        double corr = 0.0;
                        double energy = 1e-9;
                        for (int n = 0; n < frameLen; n++) {
                            float x = sample(0, c + n);
                            corr += x * sample(0, tmpl + n);
                            energy += x * x;
                        }
                        double score = corr / Math.sqrt(energy);
                        if (score > bestScore) {
                            bestScore = score;
                            best = c;
                        }
                    }
                }

                boolean first = frameCount == 0;
                for (int ch = 0; ch < channels; ch++) {
                    float[] o = ola[ch];
                    for (int n = 0; n < frameLen; n++) {
                        float w = (first && n < hop) ? 1f : window[n];
                        o[n] += sample(ch, best + n) * w;
                    }
                }
                if (out.length < outLen + hop * channels * 2) {
                    out = java.util.Arrays.copyOf(out, Math.max(out.length * 2, outLen + hop * channels * 2));
                }
                outLen = emit(out, outLen, hop);
                frameCount++;
                prevStart = best;
                analysisPos += hop * (double) safeSpeed;
            }

            if (finish && frameCount > 0) {
                int tail = frameLen - hop;
                if (out.length < outLen + tail * channels * 2) {
                    out = java.util.Arrays.copyOf(out, outLen + tail * channels * 2);
                }
                outLen = emit(out, outLen, tail);
            } else if (!finish) {
                compact();
            }
            return java.util.Arrays.copyOf(out, outLen);
        }

        /** Writes the first 'count' pending output samples and shifts the overlap buffer by one hop. */
        private int emit(byte[] out, int outLen, int count) {
            int pos = outLen;
            for (int n = 0; n < count; n++) {
                for (int ch = 0; ch < channels; ch++) {
                    int v = Math.round(ola[ch][n]);
                    if (v > 32767) v = 32767;
                    if (v < -32768) v = -32768;
                    out[pos++] = (byte) (v & 0xFF);
                    out[pos++] = (byte) ((v >> 8) & 0xFF);
                }
            }
            for (int ch = 0; ch < channels; ch++) {
                float[] o = ola[ch];
                int keep = frameLen - hop;
                System.arraycopy(o, hop, o, 0, keep);
                java.util.Arrays.fill(o, keep, frameLen, 0f);
            }
            return pos;
        }

        /** Drops input that no later frame can need so long streams stay small. */
        private void compact() {
            long keepFrom = Math.min(prevStart + hop, Math.round(analysisPos) - tolerance);
            keepFrom = Math.max(keepFrom, inBase);
            int drop = (int) Math.min(inLen, keepFrom - inBase);
            if (drop <= 0) {
                return;
            }
            for (int ch = 0; ch < channels; ch++) {
                System.arraycopy(in[ch], drop, in[ch], 0, inLen - drop);
            }
            inLen -= drop;
            inBase += drop;
        }
    }

    /**
     * Applies linear volume gain (0.0 to 1.0) in-place on 16-bit signed LE PCM bytes.
     */
    public static void applyVolumePcm16(byte[] pcmBytes, int length, float gain) {
        if (pcmBytes == null || length <= 1) {
            return;
        }
        float g = Math.max(0.0f, Math.min(1.0f, gain));
        if (Math.abs(g - 1.0f) < 0.001f) {
            return;
        }
        int limit = Math.min(length, pcmBytes.length) & ~1;
        for (int i = 0; i < limit; i += 2) {
            short s = (short) ((pcmBytes[i] & 0xFF) | (pcmBytes[i + 1] << 8));
            int scaled = Math.round(s * g);
            if (scaled > 32767) scaled = 32767;
            if (scaled < -32768) scaled = -32768;
            pcmBytes[i] = (byte) (scaled & 0xFF);
            pcmBytes[i + 1] = (byte) ((scaled >> 8) & 0xFF);
        }
    }

    /** Standard widely-supported fallback output: 44100 Hz, 16-bit, signed, little-endian, stereo. */
    public static final int FALLBACK_SAMPLE_RATE = 44100;
    public static final int FALLBACK_CHANNELS = 2;

    public static AudioFormat fallbackFormat() {
        return new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, FALLBACK_SAMPLE_RATE, 16,
                FALLBACK_CHANNELS, FALLBACK_CHANNELS * 2, FALLBACK_SAMPLE_RATE, false);
    }

    /** Duplicates mono 16-bit PCM into interleaved stereo. Multi-channel input is returned unchanged. */
    public static byte[] monoToStereo(byte[] mono, int channels) {
        if (mono == null || channels != 1) {
            return mono;
        }
        int frames = mono.length / 2;
        byte[] out = new byte[frames * 4];
        for (int i = 0; i < frames; i++) {
            out[i * 4] = mono[i * 2];
            out[i * 4 + 1] = mono[i * 2 + 1];
            out[i * 4 + 2] = mono[i * 2];
            out[i * 4 + 3] = mono[i * 2 + 1];
        }
        return out;
    }

    /**
     * Stateful linear-interpolation converter used when a sound card rejects the clip's native format.
     * Converts 16-bit PCM of any rate / 1-2 channels into 16-bit PCM at dstRate with dstChannels (1 or 2;
     * mono is duplicated into both stereo channels). State carries across chunks so there are no clicks.
     */
    public static final class StreamConverter {
        private final int srcChannels;
        private final int dstChannels;
        private final double step;
        private double pos = 0.0;
        private int[] prev = null;

        public StreamConverter(int srcChannels, int srcRate, int dstRate, int dstChannels) {
            this.srcChannels = Math.max(1, srcChannels);
            this.dstChannels = Math.max(1, dstChannels);
            this.step = (double) srcRate / (double) Math.max(1, dstRate);
        }

        public byte[] process(byte[] in, int off, int len) {
            int srcFrame = srcChannels * 2;
            int n = len / srcFrame;
            if (n <= 0) {
                return new byte[0];
            }
            int[][] frames = new int[n][srcChannels];
            for (int i = 0; i < n; i++) {
                for (int ch = 0; ch < srcChannels; ch++) {
                    int o = off + i * srcFrame + ch * 2;
                    frames[i][ch] = (short) ((in[o] & 0xFF) | (in[o + 1] << 8));
                }
            }
            if (prev == null) {
                prev = frames[0].clone();
            }
            int estimate = (int) Math.ceil(n / step) + 2;
            byte[] tmp = new byte[estimate * dstChannels * 2];
            int outFrames = 0;
            while (true) {
                int idx = (int) Math.floor(pos);
                if (idx + 1 > n - 1) {
                    break;
                }
                int[] a = idx < 0 ? prev : frames[idx];
                int[] b = frames[idx + 1];
                double frac = pos - idx;
                for (int oc = 0; oc < dstChannels; oc++) {
                    int sc = Math.min(oc, srcChannels - 1);
                    int v = (int) Math.round(a[sc] + (b[sc] - a[sc]) * frac);
                    if (v > 32767) v = 32767;
                    if (v < -32768) v = -32768;
                    int o = (outFrames * dstChannels + oc) * 2;
                    if (o + 1 >= tmp.length) {
                        tmp = java.util.Arrays.copyOf(tmp, tmp.length * 2);
                    }
                    tmp[o] = (byte) (v & 0xFF);
                    tmp[o + 1] = (byte) ((v >> 8) & 0xFF);
                }
                outFrames++;
                pos += step;
            }
            pos -= n;
            prev = frames[n - 1].clone();
            return java.util.Arrays.copyOf(tmp, outFrames * dstChannels * 2);
        }
    }

    /** One-shot conversion of a whole 16-bit PCM buffer (see StreamConverter). */
    public static byte[] convert(byte[] pcm, int srcChannels, int srcRate, int dstRate, int dstChannels) {
        StreamConverter c = new StreamConverter(srcChannels, srcRate, dstRate, dstChannels);
        return c.process(pcm, 0, pcm.length);
    }

    private static int readShortLE(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static int readIntLE(byte[] b, int off) {
        return (b[off] & 0xFF)
                | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16)
                | ((b[off + 3] & 0xFF) << 24);
    }
}
