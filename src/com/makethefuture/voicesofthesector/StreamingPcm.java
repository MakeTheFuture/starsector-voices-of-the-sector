package com.makethefuture.voicesofthesector;

import javax.sound.sampled.AudioFormat;

/**
 * A line of 16-bit PCM audio that may still be arriving from the Voice Engine.
 *
 * The network thread appends chunks as they come in; the playback thread reads from the same
 * buffer and starts playing right away. The whole line stays in memory so Replay, -5s / +5s,
 * the scrub bar, Pause and speed changes keep working while (and after) it streams.
 * A fully downloaded clip is simply a stream that is already complete.
 */
final class StreamingPcm {

    /** Callbacks used by an {@link VoicePlaybackEngine.AudioFetcher} to deliver audio as it arrives. */
    interface Sink {
        /** Called once before the first chunk with the audio format and whether the line was already stored. */
        void onStart(int sampleRate, int channels, boolean cacheHit);

        /** Called for every chunk of raw 16-bit little-endian PCM. May be called with any length. */
        void onPcm(byte[] data, int offset, int length);

        /** Lets the fetcher abort a slow download (e.g. closes its connection) when the line is no longer wanted. */
        void setAbortAction(Runnable abort);

        /** True once the line is no longer wanted (skipped, stopped or the dialog closed). */
        boolean isCancelled();

        /** The Voice Engine said this line needs a brand-new voice that must be created first. */
        default void onNewVoice(String voiceName) {
        }
    }

    private static final double ESTIMATED_SECONDS_PER_CHAR = 0.07;

    private volatile int sampleRate = 24000;
    private volatile int channels = 1;
    private volatile boolean started = false;
    private volatile boolean cacheHit = false;
    private volatile boolean complete = false;
    private volatile boolean failed = false;
    private volatile boolean cancelled = false;
    private volatile String error = null;
    private volatile boolean timedOut = false;
    private volatile boolean offline = false;
    private volatile Runnable abortAction = null;
    private volatile String newVoiceName = null;
    private final int estimatedChars;

    private byte[] data = new byte[1 << 16];
    private int length = 0;

    StreamingPcm(int estimatedChars) {
        this.estimatedChars = Math.max(0, estimatedChars);
    }

    /** A clip that is already fully available. */
    static StreamingPcm ofClip(PcmAudioProcessor.PcmClip clip, boolean cacheHit) {
        StreamingPcm s = new StreamingPcm(0);
        s.start(clip.getSampleRate(), clip.getChannels(), cacheHit);
        s.append(clip.getPcmData(), 0, clip.getPcmData().length);
        s.complete();
        return s;
    }

    // ------------------------------------------------------------------ writer side

    synchronized void start(int sampleRate, int channels, boolean cacheHit) {
        if (started) {
            return;
        }
        this.sampleRate = sampleRate > 0 ? sampleRate : 24000;
        this.channels = Math.max(1, channels);
        this.cacheHit = cacheHit;
        this.started = true;
        notifyAll();
    }

    synchronized void append(byte[] src, int off, int len) {
        if (len <= 0 || cancelled) {
            return;
        }
        if (length + len > data.length) {
            data = java.util.Arrays.copyOf(data, Math.max(data.length * 2, length + len));
        }
        System.arraycopy(src, off, data, length, len);
        length += len;
        notifyAll();
    }

    synchronized void complete() {
        complete = true;
        notifyAll();
    }

    synchronized void fail(boolean offline, boolean timedOut, String error) {
        this.failed = true;
        this.offline = offline;
        this.timedOut = timedOut;
        this.error = error;
        notifyAll();
    }

    /**
     * Marks the line as no longer wanted and returns at once. Closing the network connection can block
     * (the connection's own lock may be held by the download thread), so it is always done on a separate
     * thread: callers on the game's main thread must never wait for it.
     */
    void cancel() {
        cancelled = true;
        Runnable abort = abortAction;
        if (abort != null) {
            runInBackground(abort);
        }
        synchronized (this) {
            notifyAll();
        }
    }

    /** Runs a possibly slow clean-up action on its own short-lived background thread. */
    static void runInBackground(Runnable action) {
        if (action == null) {
            return;
        }
        Thread t = new Thread(() -> {
            try {
                action.run();
            } catch (RuntimeException ignored) {
                // best effort: a stale download is simply dropped
            }
        }, "VoicesOfTheSector-Abort");
        t.setDaemon(true);
        t.start();
    }

    void setAbortAction(Runnable abort) {
        this.abortAction = abort;
        if (cancelled && abort != null) {
            runInBackground(abort);
        }
    }

    // ------------------------------------------------------------------ reader side

    /** Name of the voice being created for this line the first time, or null. */
    String getNewVoiceName() { return newVoiceName; }
    void setNewVoiceName(String name) { this.newVoiceName = name; }

    boolean isStarted() { return started; }
    boolean isComplete() { return complete; }
    boolean isFailed() { return failed; }
    boolean isCancelled() { return cancelled; }
    boolean isDone() { return complete || failed || cancelled; }
    boolean isCacheHit() { return cacheHit; }
    boolean isOffline() { return offline; }
    boolean isTimedOut() { return timedOut; }
    String getError() { return error; }
    int getSampleRate() { return sampleRate; }
    int getChannels() { return channels; }
    int getFrameSize() { return channels * 2; }

    AudioFormat getFormat() {
        return new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, sampleRate, 16, channels, getFrameSize(), sampleRate, false);
    }

    /** Whole frames received so far, in bytes. */
    synchronized int availableBytes() {
        return (length / getFrameSize()) * getFrameSize();
    }

    /** Waits until more than 'offset' bytes are available, the line is done, or the timeout passes. */
    synchronized void awaitData(int offset, long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (availableBytes() <= offset && !isDone()) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) {
                return;
            }
            try {
                wait(left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Copies up to maxLen whole frames starting at offset; returns the byte count. */
    synchronized int copy(int offset, byte[] dst, int maxLen) {
        int frame = getFrameSize();
        int avail = availableBytes() - offset;
        int n = Math.min(avail, maxLen);
        n = (n / frame) * frame;
        if (n <= 0) {
            return 0;
        }
        System.arraycopy(data, offset, dst, 0, n);
        return n;
    }

    /** The finished audio as a WAV file (only meaningful once complete). */
    synchronized byte[] toWavBytes() {
        return PcmAudioProcessor.wrapPcm16Wav(data, availableBytes(), sampleRate, channels);
    }

    // ------------------------------------------------------------------ time maths

    double getAvailableSeconds() {
        return secondsForBytes(availableBytes());
    }

    /** Length of the line in seconds; while still arriving this is a best guess from the text length. */
    double getDurationSeconds() {
        double have = getAvailableSeconds();
        if (isDone() || estimatedChars <= 0) {
            return have;
        }
        return Math.max(have, estimatedChars * ESTIMATED_SECONDS_PER_CHAR);
    }

    double secondsForBytes(int bytes) {
        int rate = Math.max(1, sampleRate);
        return (double) (bytes / getFrameSize()) / (double) rate;
    }

    int offsetForSeconds(double seconds) {
        double clamped = Math.max(0.0, Math.min(getDurationSeconds(), seconds));
        long frame = Math.round(clamped * sampleRate);
        return clampOffset(frame * getFrameSize());
    }

    int offsetForFraction(float fraction) {
        float f = Math.max(0.0f, Math.min(1.0f, fraction));
        return offsetForSeconds(f * getDurationSeconds());
    }

    int clampOffset(long byteOffset) {
        int frame = getFrameSize();
        long max = availableBytes();
        long c = Math.max(0, Math.min(max, byteOffset));
        return (int) ((c / frame) * frame);
    }
}
