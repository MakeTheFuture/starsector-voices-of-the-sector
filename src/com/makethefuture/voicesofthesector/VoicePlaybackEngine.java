package com.makethefuture.voicesofthesector;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

import org.apache.log4j.Logger;

/**
 * Non-blocking background voice playback engine for Voices of the Sector.
 *
 * Features:
 * - Single ordered segment queue (never overlaps narration & character speech).
 * - Live streaming: audio starts playing as the first chunks arrive from the Voice Engine
 *   (about 0.3 s) while the whole line is kept in memory for Replay, seeking, Pause and speed changes.
 * - Lookahead prefetcher: while a clip is playing out loud, the next 1-2 queued lines are already
 *   being fetched/rendered (never duplicating an in-flight request).
 * - In-memory LRU WAV cache + Voice Engine disk cache (instant replay & repeat lines).
 * - Real PCM byte-offset seeking (-5s / +5s / clickable scrub bar fraction).
 * - Pitch-preserving playback speed (WSOLA time stretching, 0.25x - 2.00x).
 * - Instant software volume & mute control.
 * - Per-line "Ignore" list (never speak this text again) and one-click Unignore.
 * - Graceful "Voice Engine Offline" / "Timed Out" handling with zero main-thread blocking.
 * - Windows-friendly audio output: falls back to 44.1 kHz stereo when a device rejects 24 kHz mono.
 * - One timing line per spoken line in starsector.log.
 */
public final class VoicePlaybackEngine {

    private static final Logger log = Logger.getLogger(VoicePlaybackEngine.class);

    public static final float[] SPEED_STEPS = new float[]{0.25f, 0.50f, 0.75f, 1.00f, 1.25f, 1.50f, 1.75f, 2.00f};
    public static final int DEFAULT_SPEED_INDEX = 3; // 1.00x
    public static final double SEEK_STEP_SECONDS = 5.0;
    public static final int CONNECT_TIMEOUT_MS = 3000;
    /** How long a line may go without any data once its voice is known to work (the Voice Engine answers in about a second). */
    public static final int READ_TIMEOUT_MS = 45000;
    /** The very first line of a voice may need to create that voice first, so it is allowed a longer wait. */
    public static final int NEW_VOICE_READ_TIMEOUT_MS = 180000;
    /** Voices that have already produced sound in this session (they need no extra waiting time). */
    private static final Set<String> READY_VOICES = java.util.concurrent.ConcurrentHashMap.newKeySet();
    public static final int PREFETCH_DEPTH = 2;
    private static final int MEMORY_CACHE_LIMIT = 64;
    private static final int CHUNK_MS = 40;

    public enum Status {
        IDLE("Idle"),
        GENERATING("Generating..."),
        PLAYING("Playing"),
        PAUSED("Paused"),
        OFFLINE("Voice Engine Offline"),
        TIMED_OUT("Timed Out");

        private final String label;
        Status(String label) { this.label = label; }
        public String getLabel() { return label; }
    }

    public static final class FetchResult {
        public final byte[] wavBytes;
        public final boolean cacheHit;
        public final boolean offline;
        public final boolean timedOut;
        public final String error;

        public FetchResult(byte[] wavBytes, boolean cacheHit, boolean offline) {
            this(wavBytes, cacheHit, offline, false, null);
        }

        public FetchResult(byte[] wavBytes, boolean cacheHit, boolean offline, boolean timedOut, String error) {
            this.wavBytes = wavBytes;
            this.cacheHit = cacheHit;
            this.offline = offline;
            this.timedOut = timedOut;
            this.error = error;
        }
    }

    public interface AudioFetcher {
        /** Fetches a whole line as a WAV file. */
        FetchResult fetch(SpeakRequest request, String sidecarUrl);

        /**
         * Fetches a line while delivering audio to the sink as it arrives. The returned result still
         * carries the complete WAV. Fetchers that cannot stream simply return the whole line at once.
         */
        default FetchResult fetchStreaming(SpeakRequest request, String sidecarUrl, StreamingPcm.Sink sink) {
            return fetch(request, sidecarUrl);
        }
    }

    public interface AudioSink {
        void open(AudioFormat format) throws Exception;
        void write(byte[] data, int offset, int length);
        void flush();
        void close();
    }

    private final VoiceoverConfig config;
    private final AudioFetcher fetcher;
    private final AudioSinkFactory sinkFactory;
    private final IgnoreList ignoreList;

    public interface AudioSinkFactory {
        AudioSink create();
    }

    private final Object lock = new Object();
    private final ReplayHistory replayHistory = new ReplayHistory();
    /** A line the player chose from the replay list: it is played again without being listed a second time. */
    private volatile SpeakRequest historyReplayTarget = null;
    private final Deque<SpeakRequest> queue = new ArrayDeque<>();
    private final Set<String> inFlight = new HashSet<>();
    private final Set<String> prefetchFailed = new HashSet<>();
    private final Map<String, byte[]> memoryCache = new LinkedHashMap<>(MEMORY_CACHE_LIMIT + 2, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
            return size() > MEMORY_CACHE_LIMIT;
        }
    };

    private volatile Status status = Status.IDLE;
    private volatile boolean paused = false;
    private volatile boolean muted = false;
    private volatile int speedIndex = DEFAULT_SPEED_INDEX;
    private volatile boolean lastClipCacheHit = false;
    private volatile long epoch = 0L;
    private volatile int prefetchedCount = 0;

    private volatile SpeakRequest currentRequest = null;
    private volatile SpeakRequest lastCompletedRequest = null;
    private volatile StreamingPcm activeStream = null;
    private volatile StreamingPcm currentStream = null;
    private volatile Runnable prefetchAbort = null;
    private volatile int currentByteOffset = 0;
    private volatile int pendingSeekByteOffset = -1;
    private volatile boolean skipRequested = false;
    private volatile boolean stopRequested = false;
    private volatile boolean shutdownRequested = false;

    // Live status while a line is still waiting for its first sound
    private volatile String waitDetail = null;
    private volatile SpeakRequest lastFailedRequest = null;
    private volatile EngineHealth lastHealth = null;
    private volatile long lastProbeNs = 0L;
    private final java.util.concurrent.atomic.AtomicBoolean probing = new java.util.concurrent.atomic.AtomicBoolean(false);
    private volatile EngineHealth.Probe healthProbe = new EngineHealth.HttpProbe();
    private volatile long firstAudioWatchdogMs = EngineHealth.FIRST_AUDIO_WATCHDOG_MS;
    private volatile long busyAfterMs = EngineHealth.BUSY_AFTER_MS;
    private volatile long probeIntervalMs = EngineHealth.PROBE_INTERVAL_MS;

    private final Thread workerThread;
    private final Thread prefetchThread;

    public VoicePlaybackEngine(VoiceoverConfig config) {
        this(config, new HttpFetcher(), JavaSoundSink::new, new IgnoreList(new SidecarIgnoreClient(config)));
    }

    public VoicePlaybackEngine(VoiceoverConfig config, AudioFetcher fetcher, AudioSinkFactory sinkFactory) {
        this(config, fetcher, sinkFactory, new IgnoreList(null));
    }

    public VoicePlaybackEngine(VoiceoverConfig config, AudioFetcher fetcher, AudioSinkFactory sinkFactory, IgnoreList ignoreList) {
        this.config = config;
        this.fetcher = fetcher;
        this.sinkFactory = sinkFactory;
        this.ignoreList = ignoreList != null ? ignoreList : new IgnoreList(null);
        this.workerThread = new Thread(this::workerLoop, "VoicesOfTheSector-Worker");
        this.workerThread.setDaemon(true);
        this.workerThread.start();
        this.prefetchThread = new Thread(this::prefetchLoop, "VoicesOfTheSector-Prefetcher");
        this.prefetchThread.setDaemon(true);
        this.prefetchThread.start();
    }

    public IgnoreList getIgnoreList() {
        return ignoreList;
    }

    public void enqueue(SpeakRequest req) {
        if (quietForDialog) {
            return; // "Quiet for This Dialog": nothing new is spoken until the next conversation
        }
        if (req == null || req.getText().isEmpty() || !config.isEnabled() || ignoreList.isIgnored(req.getText())) {
            return;
        }
        synchronized (lock) {
            stopRequested = false;
            queue.addLast(req);
            lock.notifyAll();
        }
    }

    public void enqueueAll(List<SpeakRequest> requests) {
        if (quietForDialog) {
            return;
        }
        if (requests == null || requests.isEmpty() || !config.isEnabled()) {
            return;
        }
        synchronized (lock) {
            stopRequested = false;
            for (SpeakRequest r : requests) {
                if (r != null && !r.getText().isEmpty() && !ignoreList.isIgnored(r.getText())) {
                    queue.addLast(r);
                }
            }
            lock.notifyAll();
        }
    }

    /**
     * Interrupts whatever is playing right now (and cancels any line still being prepared or waiting) and
     * speaks the given lines next. Used for hover readback in Vision Impaired Mode, where a stale line must
     * never keep playing after the player has moved on.
     */
    public void speakImmediate(List<SpeakRequest> requests) {
        if (quietForDialog) {
            return;
        }
        synchronized (lock) {
            queue.clear();
            invalidatePrefetchesLocked();
            paused = false;
            skipRequested = true;
            cancelStreamsLocked();
            pendingSeekByteOffset = -1;
            if (requests != null && config.isEnabled()) {
                for (SpeakRequest r : requests) {
                    if (r != null && !r.getText().isEmpty()) {
                        queue.addLast(r);
                    }
                }
            }
            lock.notifyAll();
        }
    }

    /**
     * Play/Pause. Playing -> pause, paused -> resume. When nothing is playing or paused
     * (IDLE / OFFLINE / TIMED_OUT) it replays the most recent line so Play always does something.
     */
    public void togglePlayPause() {
        synchronized (lock) {
            if (status == Status.PLAYING) {
                paused = true;
                status = Status.PAUSED;
                lock.notifyAll();
            } else if (status == Status.PAUSED) {
                paused = false;
                status = Status.PLAYING;
                lock.notifyAll();
            } else if (status == Status.GENERATING) {
                retryCurrentLineLocked(); // Play while a line is still being prepared tries that line again
            } else {
                replay();
            }
        }
    }

    /** Must hold lock. Drops the attempt that is still waiting for sound and starts the same line again. */
    private void retryCurrentLineLocked() {
        SpeakRequest cur = currentRequest;
        if (cur == null) {
            return;
        }
        paused = false;
        stopRequested = false;
        cur.markDetected();
        queue.addFirst(cur);
        skipRequested = true;
        cancelStreamsLocked();
        pendingSeekByteOffset = -1;
        waitDetail = null;
        lock.notifyAll();
    }

    public void pause() {
        synchronized (lock) {
            if (status == Status.PLAYING) {
                paused = true;
                status = Status.PAUSED;
                lock.notifyAll();
            }
        }
    }

    public void resume() {
        synchronized (lock) {
            if (status == Status.PAUSED) {
                paused = false;
                status = Status.PLAYING;
                lock.notifyAll();
            }
        }
    }

    public void stop() {
        synchronized (lock) {
            queue.clear();
            invalidatePrefetchesLocked();
            paused = false;
            stopRequested = true;
            skipRequested = true;
            cancelStreamsLocked();
            pendingSeekByteOffset = -1;
            currentByteOffset = 0;
            activeStream = null; // never leave the time of an earlier clip on screen
            waitDetail = null;
            status = Status.IDLE;
            lock.notifyAll();
        }
    }

    /** Drops every queued (not yet started) line and cancels stale prefetches; the current clip keeps playing. */
    public void clearQueue() {
        synchronized (lock) {
            queue.clear();
            invalidatePrefetchesLocked();
            lock.notifyAll();
        }
    }

    private void invalidatePrefetchesLocked() {
        epoch++;
        prefetchFailed.clear();
        Runnable abort = prefetchAbort;
        if (abort != null) {
            StreamingPcm.runInBackground(abort); // never close a connection on the caller's thread or inside the lock
        }
    }

    /** Stops the line being downloaded right now (if any) so a stale fetch never keeps the Voice Engine busy. */
    private void cancelStreamsLocked() {
        StreamingPcm s = currentStream;
        if (s != null && !s.isDone()) {
            s.cancel();
        }
        StreamingPcm a = activeStream;
        if (a != null && a != s && !a.isDone()) {
            a.cancel();
        }
    }

    /**
     * Immediately stops speaking and forgets everything waiting: the current line, the queue, lookahead
     * downloads and any line still being downloaded. Used when a dialog closes or a new screen opens.
     */
    public void stopAndClear() {
        synchronized (lock) {
            queue.clear();
            invalidatePrefetchesLocked();
            paused = false;
            stopRequested = true;
            skipRequested = true;
            cancelStreamsLocked();
            pendingSeekByteOffset = -1;
            currentByteOffset = 0;
            activeStream = null; // never leave the time of an earlier clip on screen
            waitDetail = null;
            status = Status.IDLE;
            lock.notifyAll();
        }
    }

    public void skip() {
        synchronized (lock) {
            paused = false;
            skipRequested = true;
            cancelStreamsLocked();
            pendingSeekByteOffset = -1;
            lock.notifyAll();
        }
    }

    public void replay() {
        synchronized (lock) {
            if (activeStream != null && currentRequest != null && !skipRequested && !stopRequested
                    && (status == Status.PLAYING || status == Status.PAUSED)) {
                pendingSeekByteOffset = 0;
                currentByteOffset = 0;
                paused = false;
                status = Status.PLAYING;
                lock.notifyAll();
                return;
            }
            if (status == Status.GENERATING && !skipRequested && !stopRequested) {
                return; // already working on it
            }
            SpeakRequest target = currentRequest != null ? currentRequest : lastCompletedRequest;
            if (target != null) {
                stopRequested = false;
                paused = false;
                target.markDetected();
                historyReplayTarget = target; // a replay is not a new line: the list stays as it is
                queue.addFirst(target);
                lock.notifyAll();
            }
        }
    }

    // ------------------------------------------------------------------ Quiet for This Dialog

    private volatile boolean quietForDialog = false;

    /**
     * "Quiet for This Dialog": stops whatever is playing and speaks nothing more for the rest of the current
     * conversation. The next conversation is spoken normally again (see {@link #endDialogQuiet()}).
     */
    public void quietForThisDialog() {
        quietForDialog = true;
        stopAndClear();
    }

    /** The conversation ended (or a new one started): voices are allowed again. */
    public void endDialogQuiet() {
        quietForDialog = false;
    }

    public boolean isQuietForDialog() {
        return quietForDialog;
    }

    /** True while a voice is actually being heard right now (playing, not paused, not muted). */
    public boolean isAudiblyPlaying() {
        return status == Status.PLAYING && !paused && !muted;
    }

    // ------------------------------------------------------------------ replay history

    /** The last spoken story lines, newest first (at most {@link ReplayHistory#MAX_LINES}). */
    public List<SpeakRequest> getReplayHistory() {
        return replayHistory.snapshot();
    }

    /**
     * Stops whatever is playing and plays a line from the replay list right away (0 = the newest). The sound comes
     * from the cache when the line was spoken before, so it starts at once.
     *
     * @return false when there is no such line
     */
    public boolean replayHistoryItem(int index) {
        SpeakRequest target = replayHistory.get(index);
        if (target == null || !config.isEnabled()) {
            return false;
        }
        synchronized (lock) {
            queue.clear();
            invalidatePrefetchesLocked();
            paused = false;
            stopRequested = false;
            skipRequested = true;
            cancelStreamsLocked();
            pendingSeekByteOffset = -1;
            target.markDetected();
            historyReplayTarget = target;
            queue.addLast(target);
            lock.notifyAll();
        }
        return true;
    }

    // ------------------------------------------------------------------ ignore support

    /** The line shown in the mini player: the one playing now, otherwise the last one that played. */
    public SpeakRequest getDisplayedRequest() {
        SpeakRequest r = currentRequest;
        return r != null ? r : lastCompletedRequest;
    }

    public boolean isDisplayedLineIgnored() {
        SpeakRequest r = getDisplayedRequest();
        return r != null && ignoreList.isIgnored(r.getText());
    }

    /** Permanently silences the displayed line: adds it to the ignore list, drops queued duplicates, skips it. */
    public boolean ignoreCurrentLine() {
        SpeakRequest r = getDisplayedRequest();
        if (r == null || r.getText().isEmpty()) {
            return false;
        }
        ignoreList.add(r.getText());
        String norm = IgnoreList.normalize(r.getText());
        synchronized (lock) {
            Iterator<SpeakRequest> it = queue.iterator();
            while (it.hasNext()) {
                if (IgnoreList.normalize(it.next().getText()).equals(norm)) {
                    it.remove();
                }
            }
            paused = false;
            skipRequested = true;
            cancelStreamsLocked();
            pendingSeekByteOffset = -1;
            lock.notifyAll();
        }
        return true;
    }

    /** Undoes Ignore for the displayed line and replays it right away. */
    public boolean unignoreCurrentLine() {
        SpeakRequest r = getDisplayedRequest();
        if (r == null) {
            return false;
        }
        ignoreList.remove(r.getText());
        replay();
        return true;
    }

    public boolean removeIgnoredLine(String text) {
        return ignoreList.remove(text);
    }

    public void clearIgnoredLines() {
        ignoreList.clear();
    }

    // ------------------------------------------------------------------ seeking / speed / volume

    /**
     * Seeks relative to the current playback position in seconds (e.g. -5.0 or +5.0).
     */
    public void seekRelativeSeconds(double deltaSeconds) {
        synchronized (lock) {
            StreamingPcm clip = activeStream;
            if (clip == null) {
                return;
            }
            double currentSec = clip.secondsForBytes(currentByteOffset);
            int nextOffset = clip.offsetForSeconds(currentSec + deltaSeconds);
            pendingSeekByteOffset = nextOffset;
            currentByteOffset = nextOffset;
            lock.notifyAll();
        }
    }

    /**
     * Seeks immediately to a normalized [0.0, 1.0] position along the active clip (for clickable scrub bar).
     */
    public void seekToFraction(float fraction) {
        synchronized (lock) {
            StreamingPcm clip = activeStream;
            if (clip == null) {
                return;
            }
            int nextOffset = clip.offsetForFraction(fraction);
            pendingSeekByteOffset = nextOffset;
            currentByteOffset = nextOffset;
            lock.notifyAll();
        }
    }

    public float cycleSpeed() {
        synchronized (lock) {
            speedIndex = (speedIndex + 1) % SPEED_STEPS.length;
            return SPEED_STEPS[speedIndex];
        }
    }

    public float getSpeed() {
        return SPEED_STEPS[speedIndex];
    }

    public int getSpeedIndex() {
        return speedIndex;
    }

    public void setSpeedIndex(int index) {
        synchronized (lock) {
            speedIndex = Math.max(0, Math.min(SPEED_STEPS.length - 1, index));
        }
    }

    public void setSpeed(float speed) {
        synchronized (lock) {
            int best = DEFAULT_SPEED_INDEX;
            float bestDiff = Float.MAX_VALUE;
            for (int i = 0; i < SPEED_STEPS.length; i++) {
                float d = Math.abs(SPEED_STEPS[i] - speed);
                if (d < bestDiff) {
                    bestDiff = d;
                    best = i;
                }
            }
            speedIndex = best;
        }
    }

    public boolean toggleMute() {
        muted = !muted;
        return muted;
    }

    public boolean isMuted() {
        return muted;
    }

    public void setMuted(boolean muted) {
        this.muted = muted;
    }

    public Status getStatus() {
        return status;
    }

    public String getStatusLabel() {
        if (status == Status.PLAYING && lastClipCacheHit) {
            return "Playing (Cached)";
        }
        if (status == Status.GENERATING) {
            String detail = waitDetail;
            if (detail != null) {
                return detail; // e.g. "Creating voice for Enki Ortega... (first time only)"
            }
        }
        return status.getLabel();
    }

    /** True while the current line is still waiting for its first sound (the mini player shows a moving bar). */
    public boolean isWaitingForSound() {
        return status == Status.GENERATING;
    }

    /** The last line that could not be spoken because the Voice Engine did not answer, or null. */
    public SpeakRequest getLastFailedRequest() {
        return lastFailedRequest;
    }

    /** Replaces how the Voice Engine is asked for its status (used by tests). */
    void setHealthProbe(EngineHealth.Probe probe) {
        this.healthProbe = probe != null ? probe : new EngineHealth.HttpProbe();
    }

    /** Shortens the waiting times so tests do not need to wait for seconds. */
    void setWaitTimings(long firstAudioMs, long busyMs, long probeMs) {
        this.firstAudioWatchdogMs = firstAudioMs;
        this.busyAfterMs = busyMs;
        this.probeIntervalMs = probeMs;
    }

    public boolean isLastClipCacheHit() {
        return lastClipCacheHit;
    }

    public String getCurrentSpeakerName() {
        SpeakRequest r = currentRequest != null ? currentRequest : lastCompletedRequest;
        return r != null ? r.getDisplaySpeakerName() : "Voiceover";
    }

    public double getElapsedSeconds() {
        StreamingPcm clip = activeStream;
        if (clip == null) return 0.0;
        return clip.secondsForBytes(currentByteOffset);
    }

    public double getDurationSeconds() {
        StreamingPcm clip = activeStream;
        return clip != null ? clip.getDurationSeconds() : 0.0;
    }

    public float getProgressFraction() {
        StreamingPcm clip = activeStream;
        if (clip == null || clip.availableBytes() == 0) return 0.0f;
        double total = Math.max(clip.getDurationSeconds(), 0.001);
        float frac = (float) (clip.secondsForBytes(currentByteOffset) / total);
        return Math.max(0.0f, Math.min(1.0f, frac));
    }

    public int getQueueRemaining() {
        synchronized (lock) {
            return queue.size();
        }
    }

    /** Number of lines the lookahead prefetcher has rendered into the memory cache so far. */
    public int getPrefetchedCount() {
        return prefetchedCount;
    }

    public boolean isCached(SpeakRequest req) {
        synchronized (memoryCache) {
            return memoryCache.containsKey(req.cacheKey());
        }
    }

    public boolean isActivelyWorking() {
        synchronized (lock) {
            return status == Status.PLAYING
                    || status == Status.PAUSED
                    || status == Status.GENERATING
                    || !queue.isEmpty();
        }
    }

    public void shutdown() {
        synchronized (lock) {
            shutdownRequested = true;
            stopRequested = true;
            skipRequested = true;
            cancelStreamsLocked();
            queue.clear();
            lock.notifyAll();
        }
    }

    // ------------------------------------------------------------------ worker

    private void workerLoop() {
        while (true) {
            SpeakRequest next = null;
            synchronized (lock) {
                while (next == null && !shutdownRequested) {
                    SpeakRequest candidate = queue.pollFirst();
                    if (candidate != null && ignoreList.isIgnored(candidate.getText())) {
                        continue; // silenced after it was queued
                    }
                    if (candidate != null) {
                        next = candidate;
                        break;
                    }
                    if (status != Status.OFFLINE && status != Status.TIMED_OUT) {
                        status = Status.IDLE;
                    }
                    try {
                        lock.wait(250);
                    } catch (InterruptedException ignored) {
                        if (shutdownRequested) return;
                    }
                }
                if (shutdownRequested) {
                    return;
                }
                currentRequest = next;
                if (next == historyReplayTarget) {
                    historyReplayTarget = null; // picked from the list: the list stays as the player saw it
                } else if (!next.isInterfaceLine()) {
                    replayHistory.add(next);
                }
                skipRequested = false;
                stopRequested = false;
                pendingSeekByteOffset = -1;
                currentByteOffset = 0;
                activeStream = null; // the new line starts at 0:00, not at the end of the previous clip
                waitDetail = null;
            }
            try {
                processRequest(next);
            } catch (Throwable t) {
                // The worker must never die silently: log, put the player back in a sane state and carry on.
                log.error("VoicesOfTheSector: a line could not be played; carrying on with the next one", t);
                lastFailedRequest = next;
                synchronized (lock) {
                    inFlight.remove(next.cacheKey());
                    currentStream = null;
                    activeStream = null; // no time of a clip that is no longer playing
                    waitDetail = null;
                    if (status != Status.OFFLINE && status != Status.TIMED_OUT) {
                        status = Status.IDLE;
                    }
                    lock.notifyAll();
                }
            }
        }
    }

    private void processRequest(SpeakRequest req) {
        String key = req.cacheKey();
        LineTiming timing = new LineTiming(req);
        StreamingPcm stream;
        byte[] wavBytes;

        synchronized (memoryCache) {
            wavBytes = memoryCache.get(key);
        }
        final long waitStartNs = System.nanoTime();
        if (wavBytes == null) {
            beginWait();
            status = Status.GENERATING;
            synchronized (lock) {
                // If the prefetcher is already rendering this exact line, wait for it instead of duplicating the request.
                while (inFlight.contains(key) && !skipRequested && !stopRequested && !shutdownRequested) {
                    try {
                        lock.wait(50);
                    } catch (InterruptedException ignored) {
                        return;
                    }
                }
                if (skipRequested || stopRequested || shutdownRequested) {
                    return;
                }
                synchronized (memoryCache) {
                    wavBytes = memoryCache.get(key);
                }
                if (wavBytes == null) {
                    inFlight.add(key);
                }
            }
        }

        if (wavBytes != null) {
            try {
                stream = StreamingPcm.ofClip(PcmAudioProcessor.parseWav(wavBytes), true);
            } catch (Exception e) {
                log.warn("VoicesOfTheSector: failed to parse stored audio", e);
                return;
            }
            timing.requestSent();
            timing.fetchFinished(true);
        } else {
            stream = startStreamingFetch(req, key, timing);
        }
        currentStream = stream;

        try {
            // Wait for the first audio to arrive (streaming: ~0.3 s; stored lines: immediately).
            while (!stream.isDone() && stream.availableBytes() == 0) {
                if (skipRequested || stopRequested || shutdownRequested) {
                    stream.cancel();
                    return;
                }
                updateWaitDetail(req, stream, waitStartNs);
                stream.awaitData(0, 25);
            }
            waitDetail = null;
            if (skipRequested || stopRequested || shutdownRequested) {
                stream.cancel();
                return;
            }
            if (stream.availableBytes() == 0) {
                if (stream.isCancelled()) {
                    return;
                }
                status = stream.isTimedOut() ? Status.TIMED_OUT : Status.OFFLINE;
                lastFailedRequest = req;
                log.warn("VoicesOfTheSector: no audio for voice=" + req.getVoiceId() + " -> " + status.getLabel()
                        + (stream.getError() != null ? " (" + stream.getError() + ")" : ""));
                return;
            }

            lastClipCacheHit = stream.isCacheHit();
            activeStream = stream;
            currentByteOffset = 0;
            status = paused ? Status.PAUSED : Status.PLAYING;
            synchronized (lock) {
                lock.notifyAll(); // wake the prefetcher: a clip is now playing
            }

            playStream(stream, timing);

            synchronized (lock) {
                lastCompletedRequest = req;
                if (!stopRequested && !shutdownRequested && queue.isEmpty()) {
                    status = Status.IDLE;
                }
            }
        } finally {
            waitDetail = null;
            if (currentStream == stream) {
                currentStream = null;
            }
            if (!stream.isDone()) {
                stream.cancel(); // never leave a download running for a line nobody is listening to
            }
        }
    }

    private volatile long waitGeneration = 0L;

    /** A line starts waiting for its first sound: forget what was known about the previous wait. */
    private void beginWait() {
        waitGeneration++;
        waitDetail = null;
        lastHealth = null;
        lastProbeNs = 0L;
    }

    /** While a line has no sound yet: tell the player when a new voice is being created or the Voice Engine is busy. */
    private void updateWaitDetail(SpeakRequest req, StreamingPcm stream, long startNs) {
        long waitedMs = (System.nanoTime() - startNs) / 1_000_000L;
        if (waitedMs >= firstAudioWatchdogMs) {
            probeEngineStatus();
        }
        waitDetail = EngineHealth.describeWait(waitedMs, lastHealth, stream.getNewVoiceName(),
                req.getDisplaySpeakerName(), firstAudioWatchdogMs, busyAfterMs);
    }

    /** Asks the Voice Engine what it is doing, on a short-lived background thread (never blocks playback or the game). */
    private void probeEngineStatus() {
        long now = System.nanoTime();
        if ((now - lastProbeNs) / 1_000_000L < probeIntervalMs || !probing.compareAndSet(false, true)) {
            return;
        }
        lastProbeNs = now;
        final long generation = waitGeneration;
        final String url = config.getSidecarUrl();
        final EngineHealth.Probe probe = healthProbe;
        Thread t = new Thread(() -> {
            try {
                EngineHealth h = probe.probe(url);
                if (generation == waitGeneration) {
                    lastHealth = h;
                }
            } catch (Throwable ignored) {
                // status is only a nice-to-have
            } finally {
                probing.set(false);
            }
        }, "VoicesOfTheSector-Health");
        t.setDaemon(true);
        t.start();
    }

    /** Starts downloading a line on its own thread so playback can begin while it is still arriving. */
    private StreamingPcm startStreamingFetch(SpeakRequest req, String key, LineTiming timing) {
        StreamingPcm stream = new StreamingPcm(req.getText().length());
        String url = config.getSidecarUrl();
        Thread t = new Thread(() -> runFetch(req, key, url, stream, timing), "VoicesOfTheSector-Fetch");
        t.setDaemon(true);
        t.start();
        return stream;
    }

    private void runFetch(SpeakRequest req, String key, String url, StreamingPcm stream, LineTiming timing) {
        StreamingPcm.Sink sink = new StreamingPcm.Sink() {
            @Override public void onStart(int sampleRate, int channels, boolean cacheHit) {
                stream.start(sampleRate, channels, cacheHit);
            }
            @Override public void onPcm(byte[] data, int offset, int length) {
                stream.append(data, offset, length);
            }
            @Override public void setAbortAction(Runnable abort) {
                stream.setAbortAction(abort);
            }
            @Override public boolean isCancelled() {
                return stream.isCancelled();
            }
            @Override public void onNewVoice(String voiceName) {
                stream.setNewVoiceName(voiceName == null ? "" : voiceName);
            }
        };

        timing.requestSent();
        FetchResult res = null;
        try {
            res = fetcher.fetchStreaming(req, url, sink);
        } catch (RuntimeException e) {
            log.warn("VoicesOfTheSector: voice request failed: " + e);
        } finally {
            synchronized (lock) {
                inFlight.remove(key);
                lock.notifyAll();
            }
        }
        timing.fetchFinished(res != null && res.cacheHit);

        boolean ok = res != null && res.wavBytes != null && res.wavBytes.length >= 44;
        if (!ok) {
            boolean timedOut = res != null && res.timedOut;
            boolean offline = res == null || res.offline || !timedOut;
            stream.fail(offline, timedOut, res != null ? res.error : "no response");
            return;
        }
        if (!stream.isStarted()) {
            // This fetcher delivered the whole line at once (no live streaming).
            try {
                PcmAudioProcessor.PcmClip clip = PcmAudioProcessor.parseWav(res.wavBytes);
                stream.start(clip.getSampleRate(), clip.getChannels(), res.cacheHit);
                stream.append(clip.getPcmData(), 0, clip.getPcmData().length);
            } catch (Exception e) {
                log.warn("VoicesOfTheSector: failed to parse WAV from the Voice Engine", e);
                stream.fail(false, false, "unreadable audio");
                return;
            }
        }
        if (!stream.isCancelled()) {
            synchronized (memoryCache) {
                memoryCache.put(key, res.wavBytes);
            }
        }
        stream.complete();
    }

    // ------------------------------------------------------------------ prefetcher

    private void prefetchLoop() {
        while (true) {
            SpeakRequest target = null;
            long myEpoch;
            String key = null;
            synchronized (lock) {
                while (!shutdownRequested) {
                    target = pickPrefetchTargetLocked();
                    if (target != null) {
                        break;
                    }
                    try {
                        lock.wait(100);
                    } catch (InterruptedException ignored) {
                        if (shutdownRequested) return;
                    }
                }
                if (shutdownRequested) {
                    return;
                }
                key = target.cacheKey();
                inFlight.add(key);
                myEpoch = epoch;
            }

            FetchResult res = null;
            final long fetchEpoch = myEpoch;
            StreamingPcm.Sink prefetchSink = new StreamingPcm.Sink() {
                @Override public void onStart(int sampleRate, int channels, boolean cacheHit) {}
                @Override public void onPcm(byte[] data, int offset, int length) {}
                @Override public void setAbortAction(Runnable abort) {
                    prefetchAbort = abort;
                }
                @Override public boolean isCancelled() {
                    return epoch != fetchEpoch || shutdownRequested;
                }
            };
            try {
                res = fetcher.fetchStreaming(target, config.getSidecarUrl(), prefetchSink);
            } catch (RuntimeException e) {
                log.warn("VoicesOfTheSector: prefetch failed: " + e);
            }
            prefetchAbort = null;
            synchronized (lock) {
                inFlight.remove(key);
                boolean ok = res != null && res.wavBytes != null && res.wavBytes.length >= 44;
                if (ok && epoch == myEpoch && !ignoreList.isIgnored(target.getText())) {
                    synchronized (memoryCache) {
                        memoryCache.put(key, res.wavBytes);
                    }
                    prefetchedCount++;
                } else if (!ok && epoch == myEpoch) {
                    prefetchFailed.add(key);
                }
                lock.notifyAll();
            }
        }
    }

    /** Must hold lock. Returns the next of the first PREFETCH_DEPTH queued lines that still needs rendering. */
    private SpeakRequest pickPrefetchTargetLocked() {
        if ((status != Status.PLAYING && status != Status.PAUSED) || skipRequested || stopRequested) {
            return null;
        }
        int seen = 0;
        for (SpeakRequest r : queue) {
            if (seen++ >= PREFETCH_DEPTH) {
                break;
            }
            String key = r.cacheKey();
            if (inFlight.contains(key) || prefetchFailed.contains(key) || ignoreList.isIgnored(r.getText())) {
                continue;
            }
            synchronized (memoryCache) {
                if (memoryCache.containsKey(key)) {
                    continue;
                }
            }
            return r;
        }
        return null;
    }

    // ------------------------------------------------------------------ playback

    private void playStream(StreamingPcm src, LineTiming timing) {
        AudioSink sink = sinkFactory.create();
        int frameSize = src.getFrameSize();
        int chunkFrames = Math.max(256, (src.getSampleRate() * CHUNK_MS) / 1000);
        int chunkBytes = chunkFrames * frameSize;
        byte[] slice = new byte[chunkBytes];
        PcmAudioProcessor.TimeStretcher stretcher = new PcmAudioProcessor.TimeStretcher(src.getSampleRate(), src.getChannels());

        try {
            sink.open(src.getFormat());
            int offset = 0;
            boolean interrupted = false;

            while (true) {
                // Decide what to do while holding the lock, but never touch the sound device inside it:
                // an audio driver that stalls must not be able to freeze the game's main thread.
                boolean flushNeeded = false;
                boolean stopNow = false;
                boolean finishedBySeek = false;
                synchronized (lock) {
                    if (stopRequested || skipRequested || shutdownRequested) {
                        stopNow = true;
                    } else {
                        if (pendingSeekByteOffset >= 0) {
                            offset = src.clampOffset(pendingSeekByteOffset);
                            pendingSeekByteOffset = -1;
                            flushNeeded = true;
                            stretcher.reset();
                            if (src.isComplete() && offset >= src.availableBytes()) {
                                currentByteOffset = src.availableBytes();
                                finishedBySeek = true;
                            }
                        }
                        if (!finishedBySeek) {
                            while (paused && !stopRequested && !skipRequested && !shutdownRequested) {
                                status = Status.PAUSED;
                                try {
                                    lock.wait(50);
                                } catch (InterruptedException ignored) {
                                    return;
                                }
                                if (pendingSeekByteOffset >= 0) {
                                    offset = src.clampOffset(pendingSeekByteOffset);
                                    pendingSeekByteOffset = -1;
                                    flushNeeded = true;
                                    stretcher.reset();
                                }
                            }
                            if (stopRequested || skipRequested || shutdownRequested) {
                                stopNow = true;
                            } else {
                                status = Status.PLAYING;
                            }
                        }
                    }
                }
                if (flushNeeded || stopNow) {
                    sink.flush();
                }
                if (finishedBySeek) {
                    return;
                }
                if (stopNow) {
                    interrupted = true;
                    break;
                }

                int n = src.copy(offset, slice, chunkBytes);
                if (n <= 0) {
                    if (src.isDone()) {
                        break;
                    }
                    src.awaitData(offset, 20); // the rest of the line is still being generated
                    continue;
                }

                float activeSpeed = getSpeed();
                byte[] processed;
                if (PcmAudioProcessor.isPassthroughSpeed(activeSpeed)) {
                    if (!stretcher.isIdle()) {
                        stretcher.reset();
                    }
                    processed = java.util.Arrays.copyOf(slice, n);
                } else {
                    processed = stretcher.process(slice, 0, n, activeSpeed);
                }
                writeAudio(sink, processed, timing);
                offset += n;
                currentByteOffset = Math.min(src.availableBytes(), offset);
            }

            if (!interrupted && !stretcher.isIdle()) {
                writeAudio(sink, stretcher.flush(getSpeed()), timing); // the last few milliseconds of the line
            }
        } catch (Exception e) {
            log.warn("VoicesOfTheSector: audio playback error", e);
        } finally {
            try {
                sink.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void writeAudio(AudioSink sink, byte[] pcm, LineTiming timing) {
        if (pcm.length == 0) {
            return;
        }
        float gain = muted ? 0.0f : config.getVolume();
        PcmAudioProcessor.applyVolumePcm16(pcm, pcm.length, gain);
        sink.write(pcm, 0, pcm.length);
        timing.firstAudio();
    }

    // ------------------------------------------------------------------ timing log

    /** Collects the stage timings of one spoken line and writes a single summary line to starsector.log. */
    static final class LineTiming {
        private final SpeakRequest request;
        private final long detectNs;
        private long requestNs = 0L;
        private long firstAudioNs = 0L;
        private long fetchDoneNs = 0L;
        private boolean serverHit = false;
        private boolean logged = false;

        LineTiming(SpeakRequest request) {
            this.request = request;
            this.detectNs = request.getDetectedAtNanos();
        }

        synchronized void requestSent() {
            if (requestNs == 0L) {
                requestNs = System.nanoTime();
            }
        }

        synchronized void fetchFinished(boolean cacheHit) {
            fetchDoneNs = System.nanoTime();
            serverHit = cacheHit;
            maybeLog();
        }

        synchronized void firstAudio() {
            if (firstAudioNs == 0L) {
                firstAudioNs = System.nanoTime();
                maybeLog();
            }
        }

        private void maybeLog() {
            if (logged || firstAudioNs == 0L || fetchDoneNs == 0L || requestNs == 0L) {
                return;
            }
            logged = true;
            log.info(format(request.getVoiceId(),
                    toMs(requestNs - detectNs),
                    toMs(firstAudioNs - requestNs),
                    toMs(Math.max(fetchDoneNs, requestNs) - requestNs),
                    serverHit,
                    request.getText().length()));
        }

        private static long toMs(long nanos) {
            return Math.max(0L, nanos) / 1_000_000L;
        }

        static String format(String voice, long detectToReqMs, long reqToFirstAudioMs, long totalFetchMs,
                             boolean cacheHit, int chars) {
            return "VoicesOfTheSector timing [voice=" + voice + "] detect->req=" + detectToReqMs
                    + "ms, req->firstAudio=" + reqToFirstAudioMs
                    + "ms, totalFetch=" + totalFetchMs
                    + "ms, cache=" + (cacheHit ? "HIT" : "MISS")
                    + ", chars=" + chars;
        }
    }

    /** Talks to the local Voice Engine over HTTP: live streaming first, whole-line download as a fallback. */
    static final class HttpFetcher implements AudioFetcher {
        @Override
        public FetchResult fetch(SpeakRequest request, String sidecarUrl) {
            return httpFetchAudio(request, sidecarUrl);
        }

        @Override
        public FetchResult fetchStreaming(SpeakRequest request, String sidecarUrl, StreamingPcm.Sink sink) {
            return httpFetchAudioStreaming(request, sidecarUrl, sink);
        }
    }

    /** The first line of a voice may need the voice created first, so it may wait longer than later lines. */
    static int readTimeoutFor(SpeakRequest req) {
        return READY_VOICES.contains(req.getVoiceId()) ? READ_TIMEOUT_MS : NEW_VOICE_READ_TIMEOUT_MS;
    }

    private static HttpURLConnection openPost(String sidecarUrl, String path, String accept, SpeakRequest req) throws Exception {
        URL url = new URL(VoiceoverConfig.normalizeUrl(sidecarUrl) + path);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(readTimeoutFor(req));
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("Accept", accept);
        byte[] payload = req.toJson().getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(payload);
        }
        return conn;
    }

    private static FetchResult httpFetchAudioStreaming(SpeakRequest req, String sidecarUrl, StreamingPcm.Sink sink) {
        HttpURLConnection conn = null;
        try {
            conn = openPost(sidecarUrl, "/v1/speak/stream", "application/octet-stream", req);
            final HttpURLConnection opened = conn;
            sink.setAbortAction(opened::disconnect);
            if (sink.isCancelled()) {
                return new FetchResult(null, false, false, false, "cancelled");
            }

            int code = conn.getResponseCode();
            if (code == 404 || code == 405) {
                // An older Voice Engine without live streaming: download the whole line instead.
                conn.disconnect();
                conn = null;
                return httpFetchAudio(req, sidecarUrl);
            }
            if (code != 200) {
                String msg = "HTTP " + code + " from /v1/speak/stream";
                log.warn("VoicesOfTheSector: " + msg);
                return new FetchResult(null, false, code >= 500, false, msg);
            }

            boolean hit = "HIT".equalsIgnoreCase(conn.getHeaderField("X-Voiceover-Cache"));
            if ("1".equals(conn.getHeaderField("X-Voiceover-New-Voice"))) {
                sink.onNewVoice(conn.getHeaderField("X-Voiceover-Voice-Name"));
            }
            int sampleRate = 24000;
            String rateHeader = conn.getHeaderField("X-Sample-Rate");
            if (rateHeader != null) {
                try {
                    sampleRate = Integer.parseInt(rateHeader.trim());
                } catch (NumberFormatException ignored) {
                    sampleRate = 24000;
                }
            }
            sink.onStart(sampleRate, 1, hit);

            byte[] out = new byte[65536];
            int total = 0;
            try (InputStream is = conn.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) {
                    if (sink.isCancelled()) {
                        return new FetchResult(null, false, false, false, "cancelled");
                    }
                    if (total == 0 && n > 0) {
                        READY_VOICES.add(req.getVoiceId()); // this voice works: later lines need no extra waiting time
                    }
                    if (total + n > out.length) {
                        out = java.util.Arrays.copyOf(out, Math.max(out.length * 2, total + n));
                    }
                    System.arraycopy(buf, 0, out, total, n);
                    total += n;
                    sink.onPcm(buf, 0, n);
                }
            }
            if (sink.isCancelled()) {
                return new FetchResult(null, false, false, false, "cancelled");
            }
            int usable = total & ~1;
            if (usable <= 0) {
                return new FetchResult(null, hit, false, false, "empty audio");
            }
            return new FetchResult(PcmAudioProcessor.wrapPcm16Wav(out, usable, sampleRate, 1), hit, false);
        } catch (SocketTimeoutException e) {
            if (sink.isCancelled()) {
                return new FetchResult(null, false, false, false, "cancelled");
            }
            boolean connectPhase = e.getMessage() != null && e.getMessage().toLowerCase().contains("connect");
            log.warn("VoicesOfTheSector: Voice Engine request " + (connectPhase ? "connect" : "read") + " timed out: " + e);
            return new FetchResult(null, false, connectPhase, !connectPhase, e.toString());
        } catch (ConnectException e) {
            log.warn("VoicesOfTheSector: Voice Engine connection refused: " + e);
            return new FetchResult(null, false, true, false, e.toString());
        } catch (Exception e) {
            if (sink.isCancelled()) {
                return new FetchResult(null, false, false, false, "cancelled");
            }
            log.warn("VoicesOfTheSector: Voice Engine request failed: " + e);
            return new FetchResult(null, false, true, false, e.toString());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static FetchResult httpFetchAudio(SpeakRequest req, String sidecarUrl) {
        HttpURLConnection conn = null;
        try {
            conn = openPost(sidecarUrl, "/v1/speak", "audio/wav", req);

            int code = conn.getResponseCode();
            if (code != 200) {
                String msg = "HTTP " + code + " from /v1/speak";
                log.warn("VoicesOfTheSector: " + msg);
                return new FetchResult(null, false, code >= 500 || code == 404, false, msg);
            }
            boolean hit = "HIT".equalsIgnoreCase(conn.getHeaderField("X-Voiceover-Cache"));
            byte[] out = new byte[32768];
            int total = 0;
            try (InputStream is = conn.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) {
                    if (total + n > out.length) {
                        out = java.util.Arrays.copyOf(out, Math.max(out.length * 2, total + n));
                    }
                    System.arraycopy(buf, 0, out, total, n);
                    total += n;
                }
            }
            if (total > 0) {
                READY_VOICES.add(req.getVoiceId());
            }
            return new FetchResult(java.util.Arrays.copyOf(out, total), hit, false);
        } catch (SocketTimeoutException e) {
            boolean connectPhase = e.getMessage() != null && e.getMessage().toLowerCase().contains("connect");
            log.warn("VoicesOfTheSector: Voice Engine request " + (connectPhase ? "connect" : "read") + " timed out: " + e);
            return new FetchResult(null, false, connectPhase, !connectPhase, e.toString());
        } catch (ConnectException e) {
            log.warn("VoicesOfTheSector: Voice Engine connection refused: " + e);
            return new FetchResult(null, false, true, false, e.toString());
        } catch (Exception e) {
            log.warn("VoicesOfTheSector: Voice Engine request failed: " + e);
            return new FetchResult(null, false, true, false, e.toString());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /** Opens a SourceDataLine for a format, or throws if the device cannot. Pluggable so tests can fake it. */
    interface LineProvider {
        SourceDataLine open(AudioFormat format) throws Exception;
    }

    /**
     * JavaSound output. Tries the clip's native format first (24 kHz mono); if the Windows audio device / JRE
     * rejects it, opens a standard 44.1 kHz 16-bit signed little-endian stereo line and converts on the fly.
     */
    static final class JavaSoundSink implements AudioSink {
        private final LineProvider provider;
        private SourceDataLine line;
        private PcmAudioProcessor.StreamConverter converter;
        private AudioFormat openedFormat;

        JavaSoundSink() {
            this(JavaSoundSink::openSystemLine);
        }

        JavaSoundSink(LineProvider provider) {
            this.provider = provider;
        }

        private static SourceDataLine openSystemLine(AudioFormat format) throws Exception {
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);
            if (!AudioSystem.isLineSupported(info)) {
                throw new LineUnavailableException("No SourceDataLine supports " + format);
            }
            SourceDataLine l = (SourceDataLine) AudioSystem.getLine(info);
            l.open(format);
            l.start();
            return l;
        }

        AudioFormat getOpenedFormat() {
            return openedFormat;
        }

        boolean isConverting() {
            return converter != null;
        }

        @Override
        public void open(AudioFormat format) throws Exception {
            Exception nativeFailure;
            try {
                line = provider.open(format);
                openedFormat = format;
                converter = null;
                log.info("VoicesOfTheSector: audio line opened in native format " + format);
                return;
            } catch (Exception e) { // includes LineUnavailableException / IllegalArgumentException
                nativeFailure = e;
                log.warn("VoicesOfTheSector: native audio format rejected (" + format + "): " + e);
            }

            AudioFormat fallback = PcmAudioProcessor.fallbackFormat();
            if (format.getSampleSizeInBits() != 16 || format.getChannels() > 2 || format.matches(fallback)) {
                throw nativeFailure;
            }
            line = provider.open(fallback);
            openedFormat = fallback;
            converter = new PcmAudioProcessor.StreamConverter(format.getChannels(), Math.round(format.getSampleRate()),
                    PcmAudioProcessor.FALLBACK_SAMPLE_RATE, PcmAudioProcessor.FALLBACK_CHANNELS);
            log.info("VoicesOfTheSector: audio line opened in fallback format " + fallback + " (converting from " + format + ")");
        }

        @Override
        public void write(byte[] data, int offset, int length) {
            if (line == null || length <= 0) {
                return;
            }
            if (converter != null) {
                byte[] conv = converter.process(data, offset, length);
                if (conv.length > 0) {
                    line.write(conv, 0, conv.length);
                }
            } else {
                line.write(data, offset, length);
            }
        }

        @Override
        public void flush() {
            if (line != null) {
                line.flush();
            }
        }

        @Override
        public void close() {
            if (line != null) {
                line.drain();
                line.stop();
                line.close();
                line = null;
            }
        }
    }
}
