package com.makethefuture.voicesofthesector;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

/**
 * Comprehensive standalone Java 17 unit test suite for Starsector Voiceover.
 */
public final class VoiceoverTestSuite {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        run("DialogTextSplitter: mixed narration & quoted speech", VoiceoverTestSuite::testTextSplitterMixed);
        run("DialogTextSplitter: curly quotes & split disabled", VoiceoverTestSuite::testTextSplitterCurlyAndDisabled);
        run("VoiceProfileResolver: named NPCs, AI cores & determinism", VoiceoverTestSuite::testVoiceProfileResolver);
        run("SpeakRequest: JSON escaping & deterministic cache key", VoiceoverTestSuite::testSpeakRequestJsonAndCacheKey);
        run("PcmAudioProcessor: WAV parse & -5s/+5s/scrub seeking", VoiceoverTestSuite::testPcmSeeking);
        run("PcmAudioProcessor: 1.0x passthrough & volume", VoiceoverTestSuite::testPcmResamplingAndVolume);
        run("VoicePlaybackEngine: queue, cache, speed, mute, seek, replay, skip, stop", VoiceoverTestSuite::testPlaybackEngineLifecycle);
        run("VoicePlaybackEngine: graceful Voice Engine Offline handling", VoiceoverTestSuite::testPlaybackEngineOffline);
        run("VoiceoverMiniPlayer: timecode formatting", VoiceoverTestSuite::testMiniPlayerFormatTime);
        run("DialogTextSplitter: sentence chunking & abbreviations", VoiceoverTestSuite::testSentenceChunking);
        run("IgnoreList: normalized matching, persistence mirror & Voice Engine sync", VoiceoverTestSuite::testIgnoreList);
        run("VoicePlaybackEngine: speed menu steps 0.25x - 2.00x, default 1.00x", VoiceoverTestSuite::testSpeedSteps);
        run("VoicePlaybackEngine: Play when Idle / Offline replays; Timed Out status", VoiceoverTestSuite::testPlayWhenIdleOrOffline);
        run("VoicePlaybackEngine: lookahead prefetch cache hit, no duplicate requests", VoiceoverTestSuite::testLookaheadPrefetch);
        run("VoicePlaybackEngine: Ignore -> Unignore toggle, skip & replay", VoiceoverTestSuite::testEngineIgnoreUnignore);
        run("JavaSoundSink: 44.1 kHz stereo fallback when device rejects 24 kHz mono", VoiceoverTestSuite::testJavaSoundFallback);
        run("PcmAudioProcessor: stream converter (rate + mono->stereo)", VoiceoverTestSuite::testStreamConverter);

        run("WSOLA: duration scales ~1/speed from 0.25x to 2.00x", VoiceoverTestSuite::testWsolaDurationScaling);
        run("WSOLA: pitch preserved within 10% from 0.25x to 2.00x (no chipmunk voices)", VoiceoverTestSuite::testWsolaPreservesPitch);
        run("WSOLA: streaming 40 ms chunks, live speed change, stereo", VoiceoverTestSuite::testWsolaStreamingChunksAndSpeedChanges);
        run("DialogLineFilter: clicked option echoes (hotkeys, previous screens)", VoiceoverTestSuite::testOptionEchoFilter);
        run("DialogLineFilter: fleet/system status lines (credits line kept)", VoiceoverTestSuite::testStatusLineFilter);
        run("DialogLineFilter: plan skips echoes + status, flushes old screen's speech", VoiceoverTestSuite::testDialogLinePlan);
        run("Narrator voice setting maps to the 5 narrator voice ids", VoiceoverTestSuite::testNarratorVoiceSetting);
        run("LunaSettings.csv: ids match config, no jargon, valid columns", () -> {
            try { testSettingsFileMatchesConfig(); } catch (Exception e) { throw new RuntimeException(e); }
        });
        run("Streaming playback: audio starts before the line finishes generating", VoiceoverTestSuite::testStreamingPlaybackStartsBeforeFetchFinishes);
        run("Streaming playback: pause, resume, speed and -5s while generating", VoiceoverTestSuite::testStreamingSeekPauseAndSpeedWhileGenerating);
        run("Streaming playback: stopAndClear cancels download, queue and speech", VoiceoverTestSuite::testStopAndClearCancelsStreamAndQueue);
        run("Timing log line format", VoiceoverTestSuite::testTimingLogLine);
        run("Whole-line fetcher (no streaming) still plays and caches", VoiceoverTestSuite::testWholeLineFetcherStillPlays);

        run("WSOLA: 0.25x and 2.00x never clip, crash or distort pitch (mono, stereo, tiny input, live chunks)", VoiceoverTestSuite::testWsolaExtremeSpeeds);
        run("TextFit: every ignored-line row is exactly one line at 100%/125%/150% scaling", VoiceoverTestSuite::testTextFitSingleLine);
        run("Ignored lines popover: newest ignored line is listed first", VoiceoverTestSuite::testIgnoredListNewestFirst);
        run("Vision Impaired Mode: choice sentences, numbers, brackets, unavailable options", VoiceoverTestSuite::testAccessibilityFormatting);
        run("Vision Impaired Mode: characters announced as faction, role, and name", VoiceoverTestSuite::testPersonAnnouncementFormat);
        run("Vision Impaired Mode: announcement on dialog open and when a new character comes on the line", VoiceoverTestSuite::testSpeakerAnnouncer);
        run("Vision Impaired Mode: choices read once, after the text, again on a new screen", VoiceoverTestSuite::testChoiceAnnouncerQueueBehavior);
        run("Vision Impaired Mode: hover waits 150 ms, sweeping stays quiet, cursor must move", VoiceoverTestSuite::testHoverTrackerDebounce);
        run("Vision Impaired Mode: hover interrupts playing speech and cancels the old line", VoiceoverTestSuite::testSpeakImmediateInterrupts);
        run("Vision Impaired Mode settings are off by default and switch on cleanly", VoiceoverTestSuite::testAccessibilityConfigDefaults);
        run("Vision Impaired Mode: each part has its own setting and the main switch wins", VoiceoverTestSuite::testAccessibilityPerFeatureGating);
        run("Vision Impaired Mode settings rows: plain wording, defaults on, header", () -> {
            try { testAccessibilityFeatureSettingsRows(); } catch (Exception e) { throw new RuntimeException(e); }
        });
        run("Narrator preview: sample plays only when the voice changes, even outside a campaign", VoiceoverTestSuite::testNarratorPreview);
        run("Narrator live preview: clicking a voice is noticed at once, opening the page is not", VoiceoverTestSuite::testNarratorLivePreview);
        run("Hover hit-test: the right choice at 100%, 125% and 150% interface size", VoiceoverTestSuite::testHoverHitTestScales);
        run("Hover detector: mouse wins, keyboard highlight read, starting highlight ignored", VoiceoverTestSuite::testHoverDetector);
        run("Quick switch key: fires once per press, defaults to F7", VoiceoverTestSuite::testKeyEdge);
        run("Comm Directory: place, post before name, no progress-bar text, Dismiss, announcement", VoiceoverTestSuite::testCommDirectoryReading);
        run("Comm Directory: mouse over a person or Dismiss at 100%, 125% and 150%", VoiceoverTestSuite::testCommDirectoryHover);
        run("Confirmation window: warning text, Yes / Never mind, hover", VoiceoverTestSuite::testConfirmationReading);
        run("Foreground window detection never mistakes ordinary panels, frontmost wins", VoiceoverTestSuite::testForegroundPopupDetectionIsCareful);
        run("Foreground window hides the dimmed choices behind it and closes cleanly", VoiceoverTestSuite::testPopupGateSuppressesBackgroundChoices);
        run("Quick switch key: visible on-screen message and 2.5 second status line text", VoiceoverTestSuite::testModeToggleVisibleMessage);
        run("Replay list: newest first, cap of 10, back-to-back duplicates, empty lines", VoiceoverTestSuite::testReplayHistoryList);
        run("Replay list rows: speaker name plus short snippet", VoiceoverTestSuite::testReplayHistoryRows);
        run("Replay list in the engine: older line plays from cache, list stays, hints not listed", VoiceoverTestSuite::testEngineReplayHistory);
        run("Mini player bar fits every button, with and without Choices, at 100%/125%/150%", VoiceoverTestSuite::testMiniPlayerBarFitsAtEveryScale);
        run("Voice Engine status: reads busy, queue and the voice being created", VoiceoverTestSuite::testEngineHealthParsing);
        run("Waiting text: Creating voice for ..., Voice Engine is busy", VoiceoverTestSuite::testDescribeWait);
        run("Retry while a line is waiting for sound plays the same line again", VoiceoverTestSuite::testRetryWhileGenerating);
        run("Mini player shows the live waiting text for new voices and a busy Voice Engine", VoiceoverTestSuite::testWaitingStatusText);
        run("Worker survives an unexpected failure and speaks the next line", VoiceoverTestSuite::testWorkerRecoversFromThrowable);
        run("Time display resets to 0:00 on a new line and on stop", VoiceoverTestSuite::testActiveStreamClearedOnNewLineAndStop);
        run("Waiting sweep stays on the bar; button says Retry while waiting", VoiceoverTestSuite::testWaitingSweepAndButtonLabels);
        run("Game files: menu preview plugin registered, quick switch key setting present", () -> {
            try { testGameFilesRegisterPreviewPlugin(); } catch (Exception e) { throw new RuntimeException(e); }
        });
        run("DialogLineFilter: salvage stat rows skipped, recovery effectiveness and story kept", VoiceoverTestSuite::testSalvageStatRows);

        run("Main-thread safety: stopAndClear/skip/stop/clearQueue/speakImmediate never wait for a stuck connection or sound device", VoiceoverTestSuite::testMainThreadCallsNeverBlock);

        run("v0.4.0 settings: Lower Music, Voice Quality and Ship Radio Effect rows and defaults", () -> {
            try { testV040SettingsAndDefaults(); } catch (Exception e) { throw new RuntimeException(e); }
        });
        run("Ship Radio Effect: never the Narrator or menu hints, off in Vision Impaired Mode, only ship hails / comms", VoiceoverTestSuite::testRadioEffectGate);
        run("Lower Music While Speaking: only while a voice is actually heard", VoiceoverTestSuite::testMusicDucking);
        run("Quiet for This Dialog: stops speech, stays quiet, next conversation speaks again", VoiceoverTestSuite::testQuietForThisDialog);
        run("Hint popups: read aloud once, with the 'won't be shown again' note only when ticked", VoiceoverTestSuite::testHintPopupReader);
        run("Voice Quality: chosen quality is sent to the Voice Engine once, and again when changed", VoiceoverTestSuite::testVoiceQualitySync);
        run("Mini player: 'Quiet for This Dialog' adds no bar button, bar fits at 100%/125%/150%", VoiceoverTestSuite::testMiniPlayerQuietRowKeepsBarFit);

        System.out.println("=== VoicesOfTheSector Java Tests: " + passed + " passed, " + failed + " failed ===");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void run(String name, Runnable test) {
        try {
            test.run();
            passed++;
            System.out.println("[PASS] " + name);
        } catch (Throwable t) {
            failed++;
            System.err.println("[FAIL] " + name + " -> " + t);
            t.printStackTrace(System.err);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    private static void testTextSplitterMixed() {
        String para = "The Hegemony captain leans forward. \"Hold position, spacer!\" She gestures at the scanner. \"Tri-Tachyon has no authority here.\"";
        List<DialogTextSplitter.TextSegment> segs = DialogTextSplitter.split(para, true, true);
        assertEquals(4, segs.size(), "Expected 4 segments");
        assertEquals(DialogTextSplitter.SegmentType.NARRATION, segs.get(0).getType(), "Seg 0 narration");
        assertEquals("The Hegemony captain leans forward.", segs.get(0).getText(), "Seg 0 text");
        assertEquals(DialogTextSplitter.SegmentType.SPEECH, segs.get(1).getType(), "Seg 1 speech");
        assertEquals("Hold position, spacer!", segs.get(1).getText(), "Seg 1 text");
        assertEquals(DialogTextSplitter.SegmentType.NARRATION, segs.get(2).getType(), "Seg 2 narration");
        assertEquals(DialogTextSplitter.SegmentType.SPEECH, segs.get(3).getType(), "Seg 3 speech");
        assertEquals("Tri-Tachyon has no authority here.", segs.get(3).getText(), "Seg 3 text");
    }

    private static void testTextSplitterCurlyAndDisabled() {
        String para = "\u201CWelcome to Galatia Academy, Captain.\u201D";
        List<DialogTextSplitter.TextSegment> segs = DialogTextSplitter.split(para, true, true);
        assertEquals(1, segs.size(), "Curly quote single segment");
        assertEquals(DialogTextSplitter.SegmentType.SPEECH, segs.get(0).getType(), "Speech type");
        assertEquals("Welcome to Galatia Academy, Captain.", segs.get(0).getText(), "Stripped quotes");

        List<DialogTextSplitter.TextSegment> whole = DialogTextSplitter.split("He sighs. \"Fine.\"", false, true);
        assertEquals(1, whole.size(), "Split disabled returns single segment");
        assertEquals(DialogTextSplitter.SegmentType.SPEECH, whole.get(0).getType(), "Speech when speaker present");

        assertTrue(DialogTextSplitter.split("   ... ---   ", true, true).isEmpty(), "Punctuation-only ignored");
    }

    private static void testVoiceProfileResolver() {
        assertEquals("narrator_default", VoiceProfileResolver.resolve(null, true), "Narrator voice");

        SpeakerInfo daud = new SpeakerInfo("daud", "Baikal Daud", "hegemony", "soldier", "male", "High Hegemon", "", false, "", "");
        assertEquals("npc_daud", VoiceProfileResolver.resolve(daud, false), "Pinned Daud");

        SpeakerInfo baird = new SpeakerInfo("baird", "Anahita Baird", "independent", "official", "female", "Provost", "", false, "", "");
        assertEquals("npc_baird", VoiceProfileResolver.resolve(baird, false), "Pinned Baird");

        SpeakerInfo cotton = new SpeakerInfo("cotton", "Brother Cotton", "luddic_path", "pather", "male", "", "", false, "", "");
        assertEquals("npc_cotton", VoiceProfileResolver.resolve(cotton, false), "Pinned Cotton");

        SpeakerInfo alpha = new SpeakerInfo("ai_1", "Alpha Core", "remnant", "", "neutral", "", "", true, "alpha_core", "");
        assertEquals("ai_alpha", VoiceProfileResolver.resolve(alpha, false), "Alpha AI core");

        SpeakerInfo omega = new SpeakerInfo("ai_2", "Omega", "omega", "", "neutral", "", "", true, "omega_core", "");
        assertEquals("ai_omega", VoiceProfileResolver.resolve(omega, false), "Omega AI core");

        SpeakerInfo genericOfficer = new SpeakerInfo("officer_9912", "Cmdr. Vance", "hegemony", "soldier", "male", "", "", false, "", "");
        String v1 = VoiceProfileResolver.resolve(genericOfficer, false);
        String v2 = VoiceProfileResolver.resolve(genericOfficer, false);
        assertEquals(v1, v2, "Deterministic per-person voice lock");
        assertTrue(v1.startsWith("hegemony_soldier_m"), "Hegemony male soldier pool: " + v1);

        SpeakerInfo ttFemale = new SpeakerInfo("exec_77", "Director Lin", "tritachyon", "business", "female", "", "", false, "", "");
        assertEquals("tritachyon_exec_f1", VoiceProfileResolver.resolve(ttFemale, false), "Tri-Tachyon female exec");
    }

    private static void testSpeakRequestJsonAndCacheKey() {
        SpeakerInfo daud = new SpeakerInfo("daud", "Baikal Daud", "hegemony", "soldier", "male", "", "", false, "", "");
        SpeakRequest r1 = new SpeakRequest("Line with \"quotes\"\nand slash \\", "npc_daud", "neutral", false, daud);
        SpeakRequest r2 = new SpeakRequest("Line with \"quotes\"\nand slash \\", "npc_daud", "neutral", false, daud);
        assertEquals(r1.cacheKey(), r2.cacheKey(), "Deterministic cache key");
        assertEquals(64, r1.cacheKey().length(), "SHA-256 hex length");

        String json = r1.toJson();
        assertTrue(json.contains("\"voice_id\":\"npc_daud\""), "JSON contains voice_id");
        assertTrue(json.contains("\"person_id\":\"daud\""), "JSON contains person_id");
        assertTrue(json.contains("\\\"quotes\\\""), "JSON escapes quotes");
        assertTrue(json.contains("\\n"), "JSON escapes newline");
    }

    private static byte[] makeTestWav(double durationSeconds, int sampleRate) {
        int channels = 1;
        int bitsPerSample = 16;
        int totalFrames = (int) Math.round(durationSeconds * sampleRate);
        int dataSize = totalFrames * channels * (bitsPerSample / 8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(44 + dataSize);
        try {
            out.write("RIFF".getBytes());
            writeIntLE(out, 36 + dataSize);
            out.write("WAVE".getBytes());
            out.write("fmt ".getBytes());
            writeIntLE(out, 16);
            writeShortLE(out, 1); // PCM
            writeShortLE(out, channels);
            writeIntLE(out, sampleRate);
            writeIntLE(out, sampleRate * channels * (bitsPerSample / 8));
            writeShortLE(out, channels * (bitsPerSample / 8));
            writeShortLE(out, bitsPerSample);
            out.write("data".getBytes());
            writeIntLE(out, dataSize);
            for (int i = 0; i < totalFrames; i++) {
                short sample = (short) Math.round(12000.0 * Math.sin(2.0 * Math.PI * 440.0 * i / sampleRate));
                writeShortLE(out, sample);
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return out.toByteArray();
    }

    private static void writeShortLE(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
    }

    private static void writeIntLE(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 24) & 0xFF);
    }

    private static void testPcmSeeking() {
        byte[] wav = makeTestWav(12.0, 24000);
        PcmAudioProcessor.PcmClip clip = PcmAudioProcessor.parseWav(wav);
        assertEquals(24000, clip.getSampleRate(), "Sample rate");
        assertEquals(1, clip.getChannels(), "Channels");
        assertEquals(2, clip.getFrameSize(), "Frame size");
        assertTrue(Math.abs(clip.getDurationSeconds() - 12.0) < 0.001, "Duration 12s");

        int off7 = PcmAudioProcessor.offsetForSeconds(clip, 7.0);
        assertEquals(7 * 48000, off7, "7s offset");
        assertEquals(0, off7 % clip.getFrameSize(), "Frame-aligned");

        int back5 = PcmAudioProcessor.seekRelativeOffset(clip, off7, -5.0);
        assertEquals(2 * 48000, back5, "-5s seek from 7s -> 2s");

        int backPastStart = PcmAudioProcessor.seekRelativeOffset(clip, back5, -5.0);
        assertEquals(0, backPastStart, "-5s clamps cleanly at 0");

        int fwd5 = PcmAudioProcessor.seekRelativeOffset(clip, off7, 5.0);
        assertEquals(12 * 48000, fwd5, "+5s from 7s -> 12s");

        int fwdPastEnd = PcmAudioProcessor.seekRelativeOffset(clip, fwd5, 5.0);
        assertEquals(12 * 48000, fwdPastEnd, "+5s clamps cleanly at end");

        int half = PcmAudioProcessor.offsetForFraction(clip, 0.5f);
        assertEquals(6 * 48000, half, "50% scrub -> 6s");
    }

    private static void testPcmResamplingAndVolume() {
        byte[] wav = makeTestWav(1.0, 24000);
        PcmAudioProcessor.PcmClip clip = PcmAudioProcessor.parseWav(wav);
        byte[] pcm = clip.getPcmData();

        byte[] s100 = PcmAudioProcessor.timeStretchPcm16(pcm, 1, 24000, 1.0f);
        assertEquals(pcm.length, s100.length, "1.0x keeps exact length");
        assertTrue(java.util.Arrays.equals(pcm, s100), "1.0x is an untouched copy");

        byte[] copy = s100.clone();
        PcmAudioProcessor.applyVolumePcm16(copy, copy.length, 0.0f);
        boolean allZero = true;
        for (byte x : copy) {
            if (x != 0) { allZero = false; break; }
        }
        assertTrue(allZero, "0.0 gain zeroes PCM bytes");
    }

    // ------------------------------------------------------------------ v0.2.0 tests

    /** A voice-like test tone: 140 Hz fundamental plus two harmonics with a slow loudness wobble. */
    private static byte[] voiceLikePcm(double seconds, int sampleRate, double f0) {
        int n = (int) (seconds * sampleRate);
        byte[] out = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            double t = (double) i / sampleRate;
            double env = 0.75 + 0.25 * Math.sin(2 * Math.PI * 3.0 * t);
            double v = Math.sin(2 * Math.PI * f0 * t) + 0.5 * Math.sin(2 * Math.PI * 2 * f0 * t) + 0.25 * Math.sin(2 * Math.PI * 3 * f0 * t);
            short s = (short) Math.round(env * v * 9000);
            out[i * 2] = (byte) (s & 0xFF);
            out[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
        }
        return out;
    }

    /** Pitch estimate: rising zero crossings per second over the middle of the clip (skips fade edges). */
    private static double crossingsPerSecond(byte[] pcm, int sampleRate) {
        int n = pcm.length / 2;
        int from = n / 5;
        int to = n - n / 5;
        int crossings = 0;
        short prev = (short) ((pcm[from * 2] & 0xFF) | (pcm[from * 2 + 1] << 8));
        for (int i = from + 1; i < to; i++) {
            short s = (short) ((pcm[i * 2] & 0xFF) | (pcm[i * 2 + 1] << 8));
            if (prev < 0 && s >= 0) crossings++;
            prev = s;
        }
        return crossings / ((to - from) / (double) sampleRate);
    }

    private static void testWsolaDurationScaling() {
        int sr = 24000;
        byte[] pcm = voiceLikePcm(3.0, sr, 140.0);
        float[] speeds = {0.25f, 0.5f, 0.75f, 0.85f, 1.0f, 1.15f, 1.25f, 1.5f, 1.75f, 2.0f};
        for (float speed : speeds) {
            byte[] out = PcmAudioProcessor.timeStretchPcm16(pcm, 1, sr, speed);
            double expected = (pcm.length / 2.0) / speed;
            double actual = out.length / 2.0;
            assertTrue(Math.abs(actual - expected) / expected < 0.04,
                    speed + "x output length is input/speed (expected~" + (int) expected + ", got " + (int) actual + ")");
            assertEquals(0, out.length % 2, speed + "x output stays sample aligned");
        }
        assertTrue(java.util.Arrays.equals(pcm, PcmAudioProcessor.timeStretchPcm16(pcm, 1, sr, 1.0f)), "1.00x passthrough is byte-identical");
        assertEquals(0, PcmAudioProcessor.timeStretchPcm16(new byte[0], 1, sr, 1.25f).length, "empty input -> empty output");
    }

    private static void testWsolaPreservesPitch() {
        int sr = 24000;
        byte[] pcm = voiceLikePcm(3.0, sr, 140.0);
        double base = crossingsPerSecond(pcm, sr);
        assertTrue(Math.abs(base - 140.0) < 6.0, "test tone really is ~140 Hz (got " + base + ")");
        for (float speed : new float[]{0.25f, 0.5f, 0.75f, 0.85f, 1.15f, 1.25f, 1.5f, 1.75f, 2.0f}) {
            byte[] out = PcmAudioProcessor.timeStretchPcm16(pcm, 1, sr, speed);
            double rate = crossingsPerSecond(out, sr);
            assertTrue(Math.abs(rate - base) / base < 0.10,
                    speed + "x keeps pitch within 10% (1.0x=" + base + " Hz, " + speed + "x=" + rate + " Hz)");
        }
        // The old tape-style resampling would have raised the pitch by exactly the speed factor; make sure we are far from that.
        byte[] fast = PcmAudioProcessor.timeStretchPcm16(pcm, 1, sr, 1.5f);
        assertTrue(crossingsPerSecond(fast, sr) < base * 1.15, "1.5x is not chipmunk-pitched");
    }

    private static void testWsolaStreamingChunksAndSpeedChanges() {
        int sr = 24000;
        byte[] pcm = voiceLikePcm(2.0, sr, 120.0);
        // feed 40 ms chunks like the player does, changing speed halfway
        PcmAudioProcessor.TimeStretcher st = new PcmAudioProcessor.TimeStretcher(sr, 1);
        int chunk = sr * 40 / 1000 * 2;
        int produced = 0;
        for (int off = 0; off < pcm.length; off += chunk) {
            int len = Math.min(chunk, pcm.length - off);
            float speed = off < pcm.length / 2 ? 1.25f : 1.5f;
            produced += st.process(pcm, off, len, speed).length;
        }
        produced += st.flush(1.5f).length;
        double expected = (pcm.length / 2.0) * 0.5 / 1.25 + (pcm.length / 2.0) * 0.5 / 1.5;
        assertTrue(Math.abs(produced / 2.0 - expected) / expected < 0.06,
                "chunked stream with a speed change has the right length (expected~" + (int) expected + ", got " + produced / 2 + ")");
        assertTrue(st.isIdle(), "flush leaves the stretcher idle");

        // stereo input keeps both channels and the length scaling
        byte[] stereo = new byte[pcm.length * 2];
        for (int i = 0; i < pcm.length / 2; i++) {
            System.arraycopy(pcm, i * 2, stereo, i * 4, 2);
            System.arraycopy(pcm, i * 2, stereo, i * 4 + 2, 2);
        }
        byte[] out = PcmAudioProcessor.timeStretchPcm16(stereo, 2, sr, 1.25f);
        assertEquals(0, out.length % 4, "stereo output is frame aligned");
        assertTrue(Math.abs(out.length / 4.0 - (pcm.length / 2.0) / 1.25) / ((pcm.length / 2.0) / 1.25) < 0.05, "stereo length scales");
    }

    private static void testOptionEchoFilter() {
        DialogLineFilter.OptionMemory mem = new DialogLineFilter.OptionMemory();
        mem.update(java.util.Arrays.asList("Consider your military options", "Take a shuttle down to visit a dockside bar [2]", "Leave [Esc]"));
        assertTrue(mem.isOptionEcho("Leave"), "Leave echo is an option");
        assertTrue(mem.isOptionEcho("  leave. "), "case / punctuation / spaces ignored");
        assertTrue(mem.isOptionEcho("Consider your military options"), "military options echo");
        assertTrue(mem.isOptionEcho("Take a shuttle down to visit a dockside bar"), "hotkey suffix stripped from the option");
        assertTrue(!mem.isOptionEcho("Hegemony Fast Picket: supporting the opposing side."), "status line is not an option");
        assertTrue(!mem.isOptionEcho("A Hegemony star fortress dominates the orbit."), "story text is not an option");
        assertEquals("go back", DialogLineFilter.normalizeOptionText("1. Go back [Esc]"), "numbering and hotkey removed");

        // the click replaces the option buttons, but the earlier labels are still remembered
        boolean replaced = mem.update(java.util.Arrays.asList("Go back", "Thank the flashily-dressed woman for the drink"));
        assertTrue(replaced, "completely new option set is reported");
        assertTrue(mem.isOptionEcho("Leave"), "previous screen's option still recognised after the click");
        assertTrue(mem.isOptionEcho("Thank the flashily-dressed woman for the drink"), "new screen's option recognised");
        assertTrue(!mem.update(java.util.Arrays.asList("Go back", "Thank the flashily-dressed woman for the drink")), "same buttons: no change");
        mem.clear();
        assertTrue(!mem.isOptionEcho("Leave"), "cleared memory forgets options");
    }

    private static void testStatusLineFilter() {
        assertTrue(DialogLineFilter.isSystemStatusLine("Hegemony Fast Picket: supporting the opposing side."), "opposing side");
        assertTrue(DialogLineFilter.isSystemStatusLine("Hegemony Patrol: supporting your side"), "your side, no period");
        assertTrue(DialogLineFilter.isSystemStatusLine("The Hegemony Defense Fleet has joined the battle."), "joined");
        assertTrue(DialogLineFilter.isSystemStatusLine("Captain Ruiz's fleet moves to engage."), "moves to engage");
        assertTrue(DialogLineFilter.isSystemStatusLine("Hegemony Fast Picket: supporting the opposing side.\nHegemony Patrol: supporting the opposing side."),
                "several status lines in one paragraph");
        assertTrue(!DialogLineFilter.isSystemStatusLine("You have 1,048,494\u00a2 available."), "credits line is still spoken");
        assertTrue(!DialogLineFilter.isSystemStatusLine("A Hegemony star fortress dominates the orbit."), "story text is spoken");
        assertTrue(!DialogLineFilter.isSystemStatusLine("\"We are supporting your side, captain,\" she says."), "dialog that mentions supporting is spoken");
        assertTrue(!DialogLineFilter.isSystemStatusLine("Hegemony Patrol: supporting the opposing side.\nBut then the patrol turns."), "mixed paragraph is spoken");
        assertTrue(!DialogLineFilter.isSystemStatusLine(""), "empty");
    }

    private static void testDialogLinePlan() {
        DialogLineFilter.OptionMemory mem = new DialogLineFilter.OptionMemory();
        mem.update(java.util.Arrays.asList("Consider your military options", "Leave"));
        // The player clicks "Consider your military options": echo + three fleet lines + story text
        mem.update(java.util.Arrays.asList("Go back"));
        java.util.List<String> fresh = java.util.Arrays.asList(
                "Consider your military options",
                "Hegemony Fast Picket: supporting the opposing side.",
                "Hegemony Patrol: supporting the opposing side.",
                "Hegemony Patrol: supporting the opposing side.",
                "A Hegemony star fortress dominates the orbit.",
                "You have 1,048,494\u00a2 available.");
        DialogLineFilter.Plan plan = DialogLineFilter.plan(fresh, mem, true, true, false);
        assertEquals(java.util.Arrays.asList("A Hegemony star fortress dominates the orbit.", "You have 1,048,494\u00a2 available."), plan.speak, "only story + credits are read");
        assertTrue(plan.flushOldSpeech, "clicking flushes the previous screen's speech");
        assertEquals(1, plan.skippedChoices.size(), "one echo skipped");
        assertEquals(3, plan.skippedStatus.size(), "three fleet lines skipped");

        // setting off: status lines are read
        DialogLineFilter.Plan keep = DialogLineFilter.plan(fresh, mem, false, false, false);
        assertEquals(5, keep.speak.size(), "status lines kept when the setting is off (echo still skipped)");

        // old-screen lines gathered before the echo in the same check are dropped
        DialogLineFilter.Plan lateEcho = DialogLineFilter.plan(
                java.util.Arrays.asList("Old screen text that was never read.", "Go back", "The bar is loud."), mem, true, false, false);
        assertEquals(java.util.Arrays.asList("The bar is loud."), lateEcho.speak, "text before the echo belongs to the old screen");

        // plain new text on the same screen does not flush
        DialogLineFilter.Plan same = DialogLineFilter.plan(java.util.Arrays.asList("More story."), mem, true, false, false);
        assertTrue(!same.flushOldSpeech && same.speak.size() == 1, "same screen keeps queue");
        // a cleared text area is a new screen
        assertTrue(DialogLineFilter.plan(java.util.Arrays.asList("Next page."), mem, true, false, true).flushOldSpeech, "cleared text flushes");
    }

    private static void testNarratorVoiceSetting() {
        assertEquals("narrator_default", VoiceoverConfig.narratorVoiceIdFor("Sector Narrator"), "Sector Narrator");
        assertEquals("narrator_female_calm", VoiceoverConfig.narratorVoiceIdFor("Calm Female"), "Calm Female");
        assertEquals("narrator_gritty_veteran", VoiceoverConfig.narratorVoiceIdFor("Gritty Veteran"), "Gritty Veteran");
        assertEquals("narrator_ship_ai", VoiceoverConfig.narratorVoiceIdFor("ship ai"), "Ship AI (case-insensitive)");
        assertEquals("narrator_noir_spacer", VoiceoverConfig.narratorVoiceIdFor("Noir Spacer"), "Noir Spacer");
        assertEquals("narrator_default", VoiceoverConfig.narratorVoiceIdFor("???"), "unknown -> default");
        assertEquals("narrator_default", VoiceoverConfig.narratorVoiceIdFor(null), "null -> default");
        VoiceoverConfig cfg = new VoiceoverConfig();
        assertTrue(cfg.isSkipSystemStatusLines(), "skip status lines defaults to on");
        cfg.setNarratorVoice("Noir Spacer");
        assertEquals("narrator_noir_spacer", cfg.getNarratorVoiceId(), "config maps the chosen voice");

        SpeakerInfo daud = new SpeakerInfo("daud", "Baikal Daud", "hegemony", "soldier", "male", "", "", false, "", "");
        assertEquals("narrator_noir_spacer", VoiceProfileResolver.resolve(daud, true, "narrator_noir_spacer"), "narration uses chosen voice");
        assertEquals("narrator_noir_spacer", VoiceProfileResolver.resolve(null, false, "narrator_noir_spacer"), "no speaker -> chosen narrator");
        assertEquals("npc_daud", VoiceProfileResolver.resolve(daud, false, "narrator_noir_spacer"), "characters keep their own voice");
        assertEquals("narrator_default", VoiceProfileResolver.resolve(daud, true), "two-argument form still uses default narrator");
    }

    private static void testSettingsFileMatchesConfig() throws Exception {
        java.util.List<String> lines = java.nio.file.Files.readAllLines(java.nio.file.Paths.get("data/config/LunaSettings.csv"));
        String all = String.join("\n", lines);
        assertTrue(all.contains("voices_of_the_sector,voiceEngineUrl,"), "voiceEngineUrl field id present");
        assertTrue(!all.contains("Voice EngineUrl"), "broken field id is gone");
        assertTrue(!all.contains("starsector_voiceover,"), "old mod id gone");
        for (String id : new String[]{"enabled", "autoPlay", "splitNarrator", "skipSystemStatusLines", "narratorVoice", "showMiniPlayer", "volume", "voiceEngineUrl", "debugLogging",
                "accessibilityMode", "accessibilityReadOptionsAuto", "accessibilityReadHover", "accessibilityConfirmClick", "accessibilityToggleKey",
                "accessibilityAnnounceDialog", "accessibilityChoicesButton", "accessibilityReadHeader",
                "lowerMusicWhileSpeaking", "voiceQuality", "shipRadioEffect"}) {
            assertTrue(all.contains("voices_of_the_sector," + id + ","), "setting present: " + id);
        }
        assertEquals(VoiceoverConfig.MOD_ID, "voices_of_the_sector", "MOD_ID matches csv");
        assertTrue(all.contains("Sector Narrator, Calm Female, Gritty Veteran, Ship AI, Noir Spacer"), "narrator options listed");
        // no programmer jargon in anything the player can read
        String lower = all.toLowerCase();
        for (String bad : new String[]{"sidecar", "dry-run", "dry run", "fallback", "modal", "rtf", "ttfa", "cuda", "uvicorn", "wsola", "endpoint", "localhost", "reflection"}) {
            assertTrue(!lower.contains(bad), "no jargon '" + bad + "' in LunaSettings.csv");
        }
        assertTrue(!java.util.regex.Pattern.compile("\\btts\\b|\\bhttp\\b").matcher(lower.replace("http://127.0.0.1:18421", "")).find(), "no 'TTS' or 'HTTP' wording");
        // four tabs, one clean row, with the right settings on each
        java.util.Map<String, java.util.List<String>> tabs = new java.util.LinkedHashMap<>();
        for (String rec : splitCsvRecords(all)) {
            if (rec.trim().isEmpty() || rec.startsWith("modID")) continue;
            String[] f = rec.split(",");
            String tab = f[f.length - 1].trim();
            tabs.computeIfAbsent(tab, k -> new ArrayList<>()).add(f[1]);
        }
        assertEquals(java.util.Arrays.asList("General", "Voices", "Accessibility", "Advanced"),
                new ArrayList<>(tabs.keySet()), "exactly four tabs in this order");
        assertEquals(java.util.Arrays.asList("enabled", "autoPlay", "splitNarrator", "skipSystemStatusLines", "showMiniPlayer", "volume", "lowerMusicWhileSpeaking"), tabs.get("General"), "General tab");
        assertEquals(java.util.Arrays.asList("narratorVoice", "voiceQuality", "shipRadioEffect"), tabs.get("Voices"), "Voices tab");
        assertEquals(java.util.Arrays.asList("accessibilityMode", "accessibilityToggleKey", "accessibilityReadHeader", "accessibilityAnnounceDialog", "accessibilityReadOptionsAuto", "accessibilityReadHover", "accessibilityConfirmClick", "accessibilityChoicesButton"), tabs.get("Accessibility"), "Accessibility tab");
        assertEquals(java.util.Arrays.asList("voiceEngineUrl", "debugLogging"), tabs.get("Advanced"), "Advanced tab");
        assertTrue(all.contains("voices_of_the_sector,accessibilityMode,Vision Impaired Mode,Boolean,false,"), "Vision Impaired Mode is off by default");
        assertTrue(all.contains("Press Save All to hear a short sample of the selected voice."), "Narrator Voice explains the sample");
        String cfgJson = String.join("\n", java.nio.file.Files.readAllLines(java.nio.file.Paths.get("data/config/LunaSettingsConfig.json")));
        assertTrue(cfgJson.contains("\"voices_of_the_sector\"") && cfgJson.contains("graphics/icons/voices_of_the_sector_icon.png"), "LunaSettingsConfig.json points at the icon");
        byte[] png = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("graphics/icons/voices_of_the_sector_icon.png"));
        assertTrue(png.length > 100 && (png[0] & 0xFF) == 0x89 && png[1] == 'P' && png[2] == 'N' && png[3] == 'G', "icon is a valid PNG");
        // every row parses to the same number of columns as the header
        int cols = countCsvColumns(lines.get(0));
        java.util.List<String> records = splitCsvRecords(all);
        for (String rec : records) {
            if (rec.trim().isEmpty()) continue;
            assertEquals(cols, countCsvColumns(rec), "csv columns in: " + rec.substring(0, Math.min(40, rec.length())));
        }
    }

    private static java.util.List<String> splitCsvRecords(String text) {
        java.util.List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') quoted = !quoted;
            if (c == '\n' && !quoted) {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    private static int countCsvColumns(String record) {
        int cols = 1;
        boolean quoted = false;
        for (int i = 0; i < record.length(); i++) {
            char c = record.charAt(i);
            if (c == '"') quoted = !quoted;
            else if (c == ',' && !quoted) cols++;
        }
        return cols;
    }

    // ---- streaming playback

    private static byte[] pcmOf(double seconds, int sr) {
        return voiceLikePcm(seconds, sr, 150.0);
    }

    /** Fetcher that streams a line in 8 chunks with a pause between them, like the real Voice Engine. */
    private static final class SlowStreamFetcher implements VoicePlaybackEngine.AudioFetcher {
        final byte[] pcm;
        final long chunkDelayMs;
        final AtomicInteger streamCalls = new AtomicInteger();
        final AtomicInteger plainCalls = new AtomicInteger();
        final AtomicLong firstChunkAt = new AtomicLong();
        final AtomicLong finishedAt = new AtomicLong();
        final java.util.concurrent.atomic.AtomicBoolean aborted = new java.util.concurrent.atomic.AtomicBoolean();
        final java.util.concurrent.atomic.AtomicBoolean sawCancel = new java.util.concurrent.atomic.AtomicBoolean();

        SlowStreamFetcher(byte[] pcm, long chunkDelayMs) {
            this.pcm = pcm;
            this.chunkDelayMs = chunkDelayMs;
        }

        @Override
        public VoicePlaybackEngine.FetchResult fetch(SpeakRequest request, String url) {
            plainCalls.incrementAndGet();
            return new VoicePlaybackEngine.FetchResult(PcmAudioProcessor.wrapPcm16Wav(pcm, pcm.length, 24000, 1), false, false);
        }

        @Override
        public VoicePlaybackEngine.FetchResult fetchStreaming(SpeakRequest request, String url, StreamingPcm.Sink sink) {
            streamCalls.incrementAndGet();
            sink.setAbortAction(() -> aborted.set(true));
            sink.onStart(24000, 1, false);
            int step = (pcm.length / 8 / 2) * 2;
            for (int off = 0; off < pcm.length; off += step) {
                try { Thread.sleep(chunkDelayMs); } catch (InterruptedException ignored) {}
                if (sink.isCancelled()) {
                    sawCancel.set(true);
                    return new VoicePlaybackEngine.FetchResult(null, false, false, false, "cancelled");
                }
                firstChunkAt.compareAndSet(0L, System.nanoTime());
                sink.onPcm(pcm, off, Math.min(step, pcm.length - off));
            }
            finishedAt.set(System.nanoTime());
            return new VoicePlaybackEngine.FetchResult(PcmAudioProcessor.wrapPcm16Wav(pcm, pcm.length, 24000, 1), false, false);
        }
    }

    private static void testStreamingPlaybackStartsBeforeFetchFinishes() {
        byte[] pcm = pcmOf(1.6, 24000);
        SlowStreamFetcher fetcher = new SlowStreamFetcher(pcm, 120);
        AtomicInteger written = new AtomicInteger();
        AtomicLong firstWriteAt = new AtomicLong();
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(), fetcher, () -> new VoicePlaybackEngine.AudioSink() {
            @Override public void open(AudioFormat format) {}
            @Override public void write(byte[] data, int offset, int length) {
                firstWriteAt.compareAndSet(0L, System.nanoTime());
                written.addAndGet(length);
                try { Thread.sleep(5); } catch (InterruptedException ignored) {}
            }
            @Override public void flush() {}
            @Override public void close() {}
        });
        try {
            SpeakRequest req = narr("Your fleet approaches Jangala Station.");
            engine.enqueue(req);
            assertTrue(waitFor(() -> written.get() > 0, 3000), "audio reaches the speakers");
            assertTrue(fetcher.finishedAt.get() == 0L, "playback began while the line was still being generated");
            assertEquals(VoicePlaybackEngine.Status.PLAYING, engine.getStatus(), "status is Playing as soon as the first audio is out");
            assertEquals("Playing", engine.getStatusLabel(), "label says Playing, not Generating");
            assertTrue(waitFor(() -> fetcher.finishedAt.get() != 0L, 4000), "stream finishes");
            assertTrue(firstWriteAt.get() < fetcher.finishedAt.get(), "first audio before the download ended");
            assertTrue(waitFor(() -> engine.getStatus() == VoicePlaybackEngine.Status.IDLE, 6000), "line plays to the end");
            assertTrue(written.get() >= pcm.length - 2000, "all audio played (" + written.get() + " of " + pcm.length + ")");
            assertEquals(1, fetcher.streamCalls.get(), "one streaming request");
            assertEquals(0, fetcher.plainCalls.get(), "no whole-line request for the playing line");
            assertTrue(engine.getDurationSeconds() > 1.5 && engine.getDurationSeconds() < 1.7, "full line kept for seeking (" + engine.getDurationSeconds() + "s)");

            // the finished line is kept for Replay: no new request
            engine.replay();
            assertTrue(waitFor(() -> engine.getStatus() == VoicePlaybackEngine.Status.PLAYING, 2000), "replay plays again");
            assertEquals(1, fetcher.streamCalls.get(), "replay used the stored line");
            engine.seekRelativeSeconds(-5.0);
            assertEquals(0.0f, engine.getProgressFraction(), "-5s clamps to the start");
        } finally {
            engine.shutdown();
        }
    }

    private static void testStreamingSeekPauseAndSpeedWhileGenerating() {
        byte[] pcm = pcmOf(2.0, 24000);
        SlowStreamFetcher fetcher = new SlowStreamFetcher(pcm, 150);
        AtomicInteger written = new AtomicInteger();
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(), fetcher, () -> new VoicePlaybackEngine.AudioSink() {
            @Override public void open(AudioFormat format) {}
            @Override public void write(byte[] data, int offset, int length) {
                written.addAndGet(length);
                try { Thread.sleep(8); } catch (InterruptedException ignored) {}
            }
            @Override public void flush() {}
            @Override public void close() {}
        });
        try {
            engine.enqueue(narr("A long streamed line that we can still control."));
            assertTrue(waitFor(() -> written.get() > 0, 3000), "started");
            engine.setSpeedIndex(4); // 1.25x pitch-preserving while still streaming
            engine.pause();
            assertTrue(waitFor(() -> engine.getStatus() == VoicePlaybackEngine.Status.PAUSED, 1000), "pause works while streaming");
            int frozen = written.get();
            try { Thread.sleep(120); } catch (InterruptedException ignored) {}
            assertTrue(written.get() - frozen < 4000, "no audio while paused");
            engine.resume();
            assertTrue(waitFor(() -> engine.getStatus() == VoicePlaybackEngine.Status.PLAYING, 1000), "resume works");
            engine.seekRelativeSeconds(-5.0);
            assertTrue(engine.getElapsedSeconds() < 0.2, "-5s while streaming goes back to the start");
            assertTrue(waitFor(() -> engine.getStatus() == VoicePlaybackEngine.Status.IDLE, 8000), "finishes");
            assertTrue(written.get() > pcm.length / 1.25 * 0.8, "speed-changed audio was written");
        } finally {
            engine.shutdown();
        }
    }

    private static void testStopAndClearCancelsStreamAndQueue() {
        byte[] pcm = pcmOf(4.0, 24000);
        SlowStreamFetcher fetcher = new SlowStreamFetcher(pcm, 200);
        AtomicInteger written = new AtomicInteger();
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(), fetcher, () -> new VoicePlaybackEngine.AudioSink() {
            @Override public void open(AudioFormat format) {}
            @Override public void write(byte[] data, int offset, int length) {
                written.addAndGet(length);
                try { Thread.sleep(10); } catch (InterruptedException ignored) {}
            }
            @Override public void flush() {}
            @Override public void close() {}
        });
        try {
            engine.enqueueAll(java.util.Arrays.asList(narr("First line of the old screen."), narr("Second line of the old screen."), narr("Third line of the old screen.")));
            assertTrue(waitFor(() -> written.get() > 0, 3000), "first line started");
            assertTrue(engine.getQueueRemaining() >= 1, "lines are waiting");
            engine.stopAndClear();
            assertEquals(0, engine.getQueueRemaining(), "queue emptied");
            assertEquals(VoicePlaybackEngine.Status.IDLE, engine.getStatus(), "idle immediately");
            assertTrue(!engine.isActivelyWorking(), "mini player has nothing to show");
            assertTrue(waitFor(fetcher.aborted::get, 2000), "in-flight download was aborted");
            int after = written.get();
            try { Thread.sleep(400); } catch (InterruptedException ignored) {}
            assertTrue(written.get() - after < 3000, "nothing more is spoken after stopAndClear");
            int callsAfterClear = fetcher.streamCalls.get(); // 1 playing line (+ at most 1 lookahead already under way)
            assertTrue(callsAfterClear <= 2, "old lines are not requested any more (" + callsAfterClear + ")");
            try { Thread.sleep(500); } catch (InterruptedException ignored) {}
            assertEquals(callsAfterClear, fetcher.streamCalls.get(), "no more requests after the clear");

            // and the engine still works for the next screen
            engine.enqueue(narr("The new screen speaks."));
            assertTrue(waitFor(() -> fetcher.streamCalls.get() == callsAfterClear + 1, 3000), "new line is fetched after a clear");
        } finally {
            engine.shutdown();
        }
    }

    private static void testTimingLogLine() {
        String line = VoicePlaybackEngine.LineTiming.format("narrator_default", 12, 345, 2100, false, 38);
        assertEquals("VoicesOfTheSector timing [voice=narrator_default] detect->req=12ms, req->firstAudio=345ms, totalFetch=2100ms, cache=MISS, chars=38", line, "timing line format");
        assertTrue(VoicePlaybackEngine.LineTiming.format("npc_daud", 0, 20, 18, true, 5).contains("cache=HIT"), "HIT label");
    }

    private static void testWholeLineFetcherStillPlays() {
        // A fetcher that cannot stream (only fetch()) keeps working: the whole line is parsed, played and cached.
        byte[] wav = makeTestWav(0.4, 24000);
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger written = new AtomicInteger();
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(),
                (req, url) -> { calls.incrementAndGet(); return new VoicePlaybackEngine.FetchResult(wav, false, false); },
                () -> new VoicePlaybackEngine.AudioSink() {
                    @Override public void open(AudioFormat format) {}
                    @Override public void write(byte[] data, int offset, int length) { written.addAndGet(length); }
                    @Override public void flush() {}
                    @Override public void close() {}
                });
        try {
            engine.enqueue(narr("Whole line."));
            assertTrue(waitFor(() -> written.get() >= 19000, 3000), "played all 0.4 s (" + written.get() + ")");
            engine.enqueue(narr("Whole line."));
            assertTrue(waitFor(() -> written.get() >= 38000, 3000), "second play");
            assertEquals(1, calls.get(), "second play came from memory");
        } finally {
            engine.shutdown();
        }
    }

    private static void testPlaybackEngineLifecycle() {
        VoiceoverConfig cfg = new VoiceoverConfig();
        byte[] wav = makeTestWav(0.3, 24000);
        AtomicInteger fetchCalls = new AtomicInteger(0);
        CountDownLatch played = new CountDownLatch(1);
        AtomicInteger writtenBytes = new AtomicInteger(0);

        VoicePlaybackEngine engine = new VoicePlaybackEngine(
                cfg,
                (req, url) -> {
                    fetchCalls.incrementAndGet();
                    return new VoicePlaybackEngine.FetchResult(wav, false, false);
                },
                () -> new VoicePlaybackEngine.AudioSink() {
                    @Override public void open(AudioFormat format) {}
                    @Override public void write(byte[] data, int offset, int length) {
                        writtenBytes.addAndGet(length);
                    }
                    @Override public void flush() {}
                    @Override public void close() { played.countDown(); }
                }
        );

        try {
            assertEquals(1.0f, engine.getSpeed(), "Default speed 1.0x");
            assertEquals(1.25f, engine.cycleSpeed(), "Cycle to 1.25x");
            assertEquals(1.5f, engine.cycleSpeed(), "Cycle to 1.50x");
            assertEquals(1.75f, engine.cycleSpeed(), "Cycle to 1.75x");
            assertEquals(2.0f, engine.cycleSpeed(), "Cycle to 2.00x");
            assertEquals(0.25f, engine.cycleSpeed(), "Cycle wraps to 0.25x");
            assertEquals(0.5f, engine.cycleSpeed(), "Cycle to 0.50x");
            assertEquals(0.75f, engine.cycleSpeed(), "Cycle to 0.75x");
            assertEquals(1.0f, engine.cycleSpeed(), "Cycle back to 1.0x");

            assertTrue(!engine.isMuted(), "Unmuted by default");
            assertTrue(engine.toggleMute(), "Muted after toggle");
            assertTrue(!engine.toggleMute(), "Unmuted after second toggle");

            SpeakerInfo daud = new SpeakerInfo("daud", "Baikal Daud", "hegemony", "soldier", "male", "", "", false, "", "");
            SpeakRequest req = new SpeakRequest("Maintain current vector.", "npc_daud", "neutral", false, daud);
            engine.enqueue(req);

            try {
                assertTrue(played.await(3, TimeUnit.SECONDS), "Clip finished playing");
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }
            assertEquals(1, fetchCalls.get(), "Fetched once");
            assertTrue(writtenBytes.get() > 0, "Wrote PCM audio bytes");

            engine.enqueue(req);
            try { Thread.sleep(150); } catch (InterruptedException ignored) {}
            assertEquals(1, fetchCalls.get(), "Second identical line hit memory cache");

            engine.seekToFraction(0.5f);
            assertTrue(Math.abs(engine.getProgressFraction() - 0.5f) < 0.05f, "Scrubbed to 50%");
            engine.seekRelativeSeconds(-5.0);
            assertEquals(0.0f, engine.getProgressFraction(), "-5s clamped to start");

            engine.stop();
            assertEquals(VoicePlaybackEngine.Status.IDLE, engine.getStatus(), "Stop returns IDLE");
        } finally {
            engine.shutdown();
        }
    }

    private static void testPlaybackEngineOffline() {
        VoiceoverConfig cfg = new VoiceoverConfig();
        VoicePlaybackEngine engine = new VoicePlaybackEngine(
                cfg,
                (req, url) -> new VoicePlaybackEngine.FetchResult(null, false, true),
                () -> new VoicePlaybackEngine.AudioSink() {
                    @Override public void open(AudioFormat format) {}
                    @Override public void write(byte[] data, int offset, int length) {}
                    @Override public void flush() {}
                    @Override public void close() {}
                }
        );
        try {
            engine.enqueue(new SpeakRequest("Test offline.", "narrator_default", "neutral", true, SpeakerInfo.NARRATOR));
            try { Thread.sleep(150); } catch (InterruptedException ignored) {}
            assertEquals(VoicePlaybackEngine.Status.OFFLINE, engine.getStatus(), "Graceful OFFLINE status");
            assertEquals("Voice Engine Offline", engine.getStatusLabel(), "Readable offline label");
        } finally {
            engine.shutdown();
        }
    }

    private static void testMiniPlayerFormatTime() {
        assertEquals("0:00", VoiceoverMiniPlayer.formatTime(0.0), "0s");
        assertEquals("0:09", VoiceoverMiniPlayer.formatTime(9.4), "9s");
        assertEquals("1:05", VoiceoverMiniPlayer.formatTime(65.2), "65s");
    }

    // ------------------------------------------------------------------ v0.1.1 tests

    private static boolean waitFor(BooleanSupplier cond, long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            if (cond.getAsBoolean()) return true;
            try { Thread.sleep(10); } catch (InterruptedException ignored) {}
        }
        return cond.getAsBoolean();
    }

    private static VoicePlaybackEngine.AudioSink pacedSink(AtomicInteger opens, AtomicInteger closes, long writeSleepMs) {
        return new VoicePlaybackEngine.AudioSink() {
            @Override public void open(AudioFormat format) { opens.incrementAndGet(); }
            @Override public void write(byte[] data, int offset, int length) {
                if (writeSleepMs > 0) {
                    try { Thread.sleep(writeSleepMs); } catch (InterruptedException ignored) {}
                }
            }
            @Override public void flush() {}
            @Override public void close() { closes.incrementAndGet(); }
        };
    }

    private static SpeakRequest narr(String text) {
        return new SpeakRequest(text, "narrator_default", "neutral", true, SpeakerInfo.NARRATOR);
    }

    private static void testSentenceChunking() {
        // Short text stays whole
        assertEquals(1, DialogTextSplitter.chunkSentences("Hold position, spacer. Do not move.").size(), "Short text not chunked");

        String longText = "Capt. Vance met Dr. Ito at the St. Marks docks. The U.S. envoy arrived late! "
                + "Why would anyone trust Lt. Gen. Harmon? Nobody did, of course. "
                + "The crowd slowly dispersed, murmuring about Mrs. Kanta and her cargo, Mr. Cotton, etc. and more. "
                + "By nightfall the whole station knew.";
        assertTrue(longText.length() > 160, "fixture long enough");
        List<String> chunks = DialogTextSplitter.chunkSentences(longText);
        assertTrue(chunks.size() >= 3, "Long text split into several chunks: " + chunks);
        assertEquals(longText, String.join(" ", chunks), "No text lost or reordered");
        for (String c : chunks) {
            assertTrue(DialogTextSplitter.splitSentences(c).size() <= 2, "Chunk has at most 2 sentences: " + c);
            assertTrue(!c.endsWith("Capt.") && !c.endsWith("Dr.") && !c.endsWith("St.") && !c.endsWith("Lt.")
                    && !c.endsWith("Gen.") && !c.endsWith("Mrs.") && !c.endsWith("Mr.") && !c.endsWith("U.S."),
                    "Never splits after an abbreviation: " + c);
        }
        assertTrue(chunks.get(0).startsWith("Capt. Vance met Dr. Ito at the St. Marks docks."), "First chunk starts at first sentence: " + chunks.get(0));
        assertTrue(chunks.get(0).length() <= DialogTextSplitter.CHUNK_TARGET_CHARS, "First chunk is short so speech starts fast");

        // Very long sentence with no terminators splits at commas
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 12; i++) sb.append("the freighter drifted past the beacon, ");
        sb.append("and was gone");
        List<String> clauses = DialogTextSplitter.chunkSentences(sb.toString());
        assertTrue(clauses.size() >= 2, "Run-on sentence split at clauses");

        // Integrated into split(): one huge paragraph -> many segments
        StringBuilder wall = new StringBuilder();
        for (int i = 0; i < 20; i++) wall.append("The docking bay hums with idle machinery number ").append(i).append(". ");
        List<DialogTextSplitter.TextSegment> segs = DialogTextSplitter.split(wall.toString().trim(), true, false);
        assertTrue(segs.size() >= 10, "Wall of text becomes many short segments: " + segs.size());
        assertTrue(segs.get(0).getText().length() <= DialogTextSplitter.CHUNK_TARGET_CHARS, "First segment short");
    }

    private static void testIgnoreList() {
        List<String> log = new ArrayList<>();
        List<String> serverLines = new ArrayList<>(List.of("Server side line."));
        boolean[] online = {true};
        IgnoreList.Remote remote = new IgnoreList.Remote() {
            @Override public List<String> fetchAll() throws Exception { if (!online[0]) throw new Exception("offline"); return new ArrayList<>(serverLines); }
            @Override public void add(String t) throws Exception { if (!online[0]) throw new Exception("offline"); log.add("add:" + t); serverLines.add(t); }
            @Override public void remove(String t) throws Exception { if (!online[0]) throw new Exception("offline"); log.add("remove:" + t); serverLines.removeIf(x -> IgnoreList.normalize(x).equals(IgnoreList.normalize(t))); }
            @Override public void clear() throws Exception { if (!online[0]) throw new Exception("offline"); log.add("clear"); serverLines.clear(); }
        };
        IgnoreList list = new IgnoreList(remote, Runnable::run);
        Map<String, Object> campaign = new HashMap<>();
        list.attachPersistentData(campaign);

        assertTrue(!list.isIgnored("Docking clearance granted."), "Empty list ignores nothing");
        assertTrue(list.add("Docking clearance granted.   Proceed to the \u201Cberth\u201D."), "Added");
        assertTrue(!list.add("docking CLEARANCE granted. proceed to the \"berth\"."), "Duplicate (case/whitespace/curly quotes) rejected");
        assertTrue(list.isIgnored("  DOCKING clearance granted. Proceed to the \"berth\".  "), "Normalized match");
        assertTrue(!list.isIgnored("Docking clearance granted."), "Different text does not match");
        assertEquals(1, list.size(), "One entry");
        assertEquals("add:Docking clearance granted. Proceed to the \u201Cberth\u201D.", log.get(0), "Pushed to sidecar with collapsed whitespace");
        assertTrue(campaign.get(IgnoreList.PERSISTENT_KEY) instanceof List<?>, "Mirrored into campaign persistent data");
        assertEquals(1, ((List<?>) campaign.get(IgnoreList.PERSISTENT_KEY)).size(), "Campaign mirror has the line");

        // Sidecar is authoritative after sync
        assertTrue(list.syncFromRemoteBlocking(), "Sync succeeded");
        assertEquals(2, list.size(), "Sidecar list adopted (server line + pushed line)");
        assertTrue(list.isIgnored("server side line."), "Server line now ignored locally");

        // Remove (unignore) + clear
        assertTrue(list.remove("Server side line."), "Removed");
        assertTrue(!list.isIgnored("Server side line."), "No longer ignored");
        assertTrue(log.contains("remove:Server side line."), "Removal pushed to sidecar");
        list.clear();
        assertEquals(0, list.size(), "Cleared");
        assertTrue(serverLines.isEmpty(), "Sidecar cleared");
        assertEquals(0, ((List<?>) campaign.get(IgnoreList.PERSISTENT_KEY)).size(), "Campaign mirror cleared");

        // Offline: adds are kept locally and pushed on the next successful sync
        online[0] = false;
        assertTrue(list.add("Offline line."), "Added while sidecar offline");
        assertTrue(list.isIgnored("offline line."), "Works offline");
        assertTrue(!list.syncFromRemoteBlocking(), "Sync reports unreachable");
        assertTrue(list.isIgnored("offline line."), "Local copy kept when sidecar unreachable");
        online[0] = true;
        assertTrue(list.syncFromRemoteBlocking(), "Sync works once online");
        assertTrue(serverLines.contains("Offline line."), "Pending offline add pushed to sidecar");

        // New campaign load restores from persistent data
        IgnoreList fresh = new IgnoreList(null, Runnable::run);
        fresh.attachPersistentData(campaign);
        assertTrue(fresh.isIgnored("Offline line."), "Campaign persistent data restored");
    }

    private static void testSpeedSteps() {
        assertEquals(8, VoicePlaybackEngine.SPEED_STEPS.length, "Eight speed options");
        float[] expected = {0.25f, 0.50f, 0.75f, 1.00f, 1.25f, 1.50f, 1.75f, 2.00f};
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], VoicePlaybackEngine.SPEED_STEPS[i], "Speed step " + i);
        }
        assertEquals(1.0f, VoicePlaybackEngine.SPEED_STEPS[VoicePlaybackEngine.DEFAULT_SPEED_INDEX], "Default index points at 1.00x");
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(),
                (r, u) -> new VoicePlaybackEngine.FetchResult(null, false, true),
                () -> pacedSink(new AtomicInteger(), new AtomicInteger(), 0));
        try {
            assertEquals(1.0f, engine.getSpeed(), "Engine starts at 1.00x");
            engine.setSpeedIndex(7);
            assertEquals(2.0f, engine.getSpeed(), "Dropdown picks 2.00x immediately");
            engine.setSpeedIndex(0);
            assertEquals(0.25f, engine.getSpeed(), "Dropdown picks 0.25x");
            engine.setSpeedIndex(99);
            assertEquals(2.0f, engine.getSpeed(), "Out-of-range index clamps to 2.00x");
            engine.setSpeed(1.49f);
            assertEquals(5, engine.getSpeedIndex(), "Nearest step");
            engine.setSpeed(0.1f);
            assertEquals(0.25f, engine.getSpeed(), "Far below range snaps to 0.25x");
            byte[] pcm = PcmAudioProcessor.parseWav(makeTestWav(1.0, 24000)).getPcmData();
            byte[] fast = PcmAudioProcessor.timeStretchPcm16(pcm, 1, 24000, 2.0f);
            assertTrue(Math.abs(fast.length - 24000) <= 24000 * 2 * 0.04, "2.00x halves the output");
            byte[] slow = PcmAudioProcessor.timeStretchPcm16(pcm, 1, 24000, 0.25f);
            assertTrue(Math.abs(slow.length - 24000 * 4 * 2) <= 24000 * 4 * 2 * 0.04, "0.25x makes the output four times longer");
        } finally {
            engine.shutdown();
        }
    }

    private static void testPlayWhenIdleOrOffline() {
        byte[] wav = makeTestWav(0.2, 24000);
        boolean[] mode = {false}; // false = offline, true = online
        boolean[] timeout = {false};
        AtomicInteger fetches = new AtomicInteger();
        AtomicInteger opens = new AtomicInteger();
        AtomicInteger closes = new AtomicInteger();
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(),
                (r, u) -> {
                    fetches.incrementAndGet();
                    if (timeout[0]) return new VoicePlaybackEngine.FetchResult(null, false, false, true, "Read timed out");
                    return mode[0] ? new VoicePlaybackEngine.FetchResult(wav, false, false)
                                   : new VoicePlaybackEngine.FetchResult(null, false, true);
                },
                () -> pacedSink(opens, closes, 0));
        try {
            // Nothing ever spoken: Play does nothing and does not crash
            engine.togglePlayPause();
            assertEquals(VoicePlaybackEngine.Status.IDLE, engine.getStatus(), "Play with nothing to replay stays idle");

            engine.enqueue(narr("First line."));
            assertTrue(waitFor(() -> engine.getStatus() == VoicePlaybackEngine.Status.OFFLINE, 2000), "Went OFFLINE");

            // Sidecar comes up; clicking Play while OFFLINE must retry the line
            mode[0] = true;
            engine.togglePlayPause();
            assertTrue(waitFor(() -> closes.get() >= 1, 2000), "Play while OFFLINE replays and actually plays audio");
            assertTrue(waitFor(() -> engine.getStatus() == VoicePlaybackEngine.Status.IDLE, 2000), "Back to IDLE after playing");

            // Play while IDLE replays the last line (served from memory cache)
            int fetchesBefore = fetches.get();
            engine.togglePlayPause();
            assertTrue(waitFor(() -> closes.get() >= 2, 2000), "Play while IDLE replays");
            assertEquals(fetchesBefore, fetches.get(), "Replay served from memory cache");

            // Timed out is distinguishable from offline
            VoicePlaybackEngine eng2 = new VoicePlaybackEngine(new VoiceoverConfig(),
                    (r, u) -> new VoicePlaybackEngine.FetchResult(null, false, false, true, "Read timed out"),
                    () -> pacedSink(new AtomicInteger(), new AtomicInteger(), 0));
            try {
                eng2.enqueue(narr("Slow line."));
                assertTrue(waitFor(() -> eng2.getStatus() == VoicePlaybackEngine.Status.TIMED_OUT, 2000), "TIMED_OUT status");
                assertEquals("Timed Out", eng2.getStatusLabel(), "Readable label");
            } finally {
                eng2.shutdown();
            }
        } finally {
            engine.shutdown();
        }
    }

    private static void testLookaheadPrefetch() {
        byte[] wav = makeTestWav(1.0, 24000); // 25 chunks of 40ms
        Map<String, AtomicInteger> perText = Collections.synchronizedMap(new HashMap<>());
        AtomicLong fetchBStart = new AtomicLong(0);
        AtomicLong firstClipClosed = new AtomicLong(0);
        AtomicInteger closes = new AtomicInteger();
        AtomicInteger opens = new AtomicInteger();

        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(),
                (req, url) -> {
                    perText.computeIfAbsent(req.getText(), k -> new AtomicInteger()).incrementAndGet();
                    if (req.getText().equals("Line B.")) {
                        fetchBStart.set(System.nanoTime());
                        try { Thread.sleep(700); } catch (InterruptedException ignored) {} // slower than clip A playback
                    }
                    return new VoicePlaybackEngine.FetchResult(wav, false, false);
                },
                () -> new VoicePlaybackEngine.AudioSink() {
                    @Override public void open(AudioFormat format) { opens.incrementAndGet(); }
                    @Override public void write(byte[] data, int offset, int length) {
                        try { Thread.sleep(20); } catch (InterruptedException ignored) {}
                    }
                    @Override public void flush() {}
                    @Override public void close() {
                        if (closes.incrementAndGet() == 1) firstClipClosed.set(System.nanoTime());
                    }
                });
        try {
            engine.enqueueAll(List.of(narr("Line A."), narr("Line B."), narr("Line C.")));
            assertTrue(waitFor(() -> closes.get() >= 3, 8000), "All three lines played; closes=" + closes.get());

            assertTrue(fetchBStart.get() != 0, "B was fetched");
            assertTrue(fetchBStart.get() < firstClipClosed.get(), "B was fetched WHILE A was still playing (lookahead)");
            for (String k : List.of("Line A.", "Line B.", "Line C.")) {
                assertEquals(1, perText.get(k).get(), "Exactly one HTTP request for " + k + " (no duplicate between worker and prefetcher)");
            }
            assertTrue(engine.getPrefetchedCount() >= 1, "Prefetcher rendered at least one line ahead: " + engine.getPrefetchedCount());
            assertTrue(engine.isCached(narr("Line C.")), "Prefetched/played line is in memory cache");

            // Cache hit: replaying A, B or C needs no new requests
            engine.enqueue(narr("Line C."));
            assertTrue(waitFor(() -> closes.get() >= 4, 4000), "Cached line played again");
            assertEquals(1, perText.get("Line C.").get(), "Cache hit: no new request");
        } finally {
            engine.shutdown();
        }

        // stop() / clearQueue() discard stale prefetches
        byte[] wav2 = makeTestWav(1.0, 24000);
        AtomicInteger started = new AtomicInteger();
        VoicePlaybackEngine eng2 = new VoicePlaybackEngine(new VoiceoverConfig(),
                (req, url) -> {
                    started.incrementAndGet();
                    if (req.getText().equals("Stale.")) {
                        try { Thread.sleep(400); } catch (InterruptedException ignored) {}
                    }
                    return new VoicePlaybackEngine.FetchResult(wav2, false, false);
                },
                () -> pacedSink(new AtomicInteger(), new AtomicInteger(), 20));
        try {
            eng2.enqueueAll(List.of(narr("Now."), narr("Stale.")));
            assertTrue(waitFor(() -> started.get() >= 2, 3000), "Prefetch of 'Stale.' started during playback");
            eng2.clearQueue();
            assertTrue(waitFor(() -> eng2.getQueueRemaining() == 0, 1000), "Queue cleared");
            try { Thread.sleep(600); } catch (InterruptedException ignored) {}
            assertTrue(!eng2.isCached(narr("Stale.")), "Stale prefetch result discarded");
            eng2.stop();
        } finally {
            eng2.shutdown();
        }
    }

    private static void testEngineIgnoreUnignore() {
        byte[] wav = makeTestWav(1.0, 24000);
        AtomicInteger fetches = new AtomicInteger();
        AtomicInteger opens = new AtomicInteger();
        AtomicInteger closes = new AtomicInteger();
        IgnoreList list = new IgnoreList(null, Runnable::run);
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(),
                (req, url) -> { fetches.incrementAndGet(); return new VoicePlaybackEngine.FetchResult(wav, false, false); },
                () -> pacedSink(opens, closes, 20), list);
        try {
            SpeakRequest dock = narr("Docking clearance granted. Proceed to berth.");
            engine.enqueue(dock);
            assertTrue(waitFor(() -> engine.getStatus() == VoicePlaybackEngine.Status.PLAYING, 3000), "Playing");
            assertEquals("Ignore", VoiceoverMiniPlayer.ignoreButtonLabel(engine), "Button starts as Ignore");

            assertTrue(engine.ignoreCurrentLine(), "Ignore accepted");
            assertEquals("Unignore", VoiceoverMiniPlayer.ignoreButtonLabel(engine), "Same button flips to Unignore");
            assertTrue(list.isIgnored(dock.getText()), "Line on ignore list");
            assertTrue(waitFor(() -> closes.get() >= 1 && engine.getStatus() == VoicePlaybackEngine.Status.IDLE, 2000), "Current line skipped immediately");

            // Ignored text is never queued again
            int f = fetches.get();
            engine.enqueue(narr("docking clearance GRANTED.  proceed to berth."));
            engine.enqueueAll(List.of(dock));
            assertEquals(0, engine.getQueueRemaining(), "Ignored chunks are never queued");
            assertEquals(f, fetches.get(), "No request made for ignored text");
            assertEquals("Unignore", VoiceoverMiniPlayer.ignoreButtonLabel(engine), "Still Unignore until a new line starts");

            // Unignore: removes from list and replays right away
            int opensBefore = opens.get();
            assertTrue(engine.unignoreCurrentLine(), "Unignore accepted");
            assertTrue(!list.isIgnored(dock.getText()), "Removed from ignore list");
            assertEquals("Ignore", VoiceoverMiniPlayer.ignoreButtonLabel(engine), "Button back to Ignore");
            assertTrue(waitFor(() -> opens.get() > opensBefore, 3000), "Line replays after Unignore");
            engine.stop();

            // A new, non-ignored line resets the button to Ignore
            list.add("Other repeated line.");
            engine.enqueue(narr("Fresh line."));
            assertTrue(waitFor(() -> engine.getDisplayedRequest() != null && engine.getDisplayedRequest().getText().equals("Fresh line."), 3000), "Fresh line started");
            assertEquals("Ignore", VoiceoverMiniPlayer.ignoreButtonLabel(engine), "New line shows Ignore");
        } finally {
            engine.shutdown();
        }
    }

    private static SourceDataLine fakeLine(List<byte[]> written) {
        return (SourceDataLine) Proxy.newProxyInstance(VoiceoverTestSuite.class.getClassLoader(),
                new Class<?>[]{SourceDataLine.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "write" -> {
                            byte[] b = (byte[]) args[0];
                            int off = (Integer) args[1], len = (Integer) args[2];
                            byte[] copy = new byte[len];
                            System.arraycopy(b, off, copy, 0, len);
                            written.add(copy);
                            return len;
                        }
                        case "isOpen" -> { return true; }
                        default -> {
                            Class<?> rt = method.getReturnType();
                            if (rt == int.class) return 0;
                            if (rt == boolean.class) return false;
                            if (rt == long.class) return 0L;
                            if (rt == float.class) return 0f;
                            return null;
                        }
                    }
                });
    }

    private static int totalBytes(List<byte[]> chunks) {
        int n = 0;
        for (byte[] c : chunks) n += c.length;
        return n;
    }

    private static void testJavaSoundFallback() {
        PcmAudioProcessor.PcmClip clip = PcmAudioProcessor.parseWav(makeTestWav(0.5, 24000));
        byte[] pcm = clip.getPcmData();

        // Device rejects 24 kHz mono (LineUnavailableException) but accepts 44.1 kHz stereo
        List<byte[]> written = new ArrayList<>();
        List<AudioFormat> attempts = new ArrayList<>();
        VoicePlaybackEngine.JavaSoundSink sink = new VoicePlaybackEngine.JavaSoundSink(fmt -> {
            attempts.add(fmt);
            if (fmt.getSampleRate() != 44100f || fmt.getChannels() != 2) {
                throw new LineUnavailableException("rejected " + fmt);
            }
            return fakeLine(written);
        });
        try {
            sink.open(clip.getFormat());
        } catch (Exception e) {
            throw new AssertionError("fallback open failed: " + e);
        }
        assertEquals(2, attempts.size(), "Tried native first, then fallback");
        assertEquals(24000f, attempts.get(0).getSampleRate(), "Native tried first");
        AudioFormat opened = sink.getOpenedFormat();
        assertEquals(44100f, opened.getSampleRate(), "Fallback 44100 Hz");
        assertEquals(2, opened.getChannels(), "Fallback stereo");
        assertEquals(16, opened.getSampleSizeInBits(), "Fallback 16-bit");
        assertTrue(!opened.isBigEndian(), "Fallback little-endian");
        assertEquals(AudioFormat.Encoding.PCM_SIGNED, opened.getEncoding(), "Fallback signed");
        assertTrue(sink.isConverting(), "Converting");
        // write in 40ms slices like the engine does
        int slice = 960 * 2;
        for (int off = 0; off < pcm.length; off += slice) {
            sink.write(pcm, off, Math.min(slice, pcm.length - off));
        }
        int expected = (int) Math.round(0.5 * 44100) * 4;
        assertTrue(Math.abs(totalBytes(written) - expected) <= 4 * 8, "Converted length ~0.5s of 44.1k stereo: " + totalBytes(written) + " vs " + expected);

        // IllegalArgumentException from the JRE (format not supported) also falls back
        List<byte[]> written2 = new ArrayList<>();
        VoicePlaybackEngine.JavaSoundSink sink2 = new VoicePlaybackEngine.JavaSoundSink(fmt -> {
            if (fmt.getSampleRate() != 44100f) throw new IllegalArgumentException("No line matching " + fmt);
            return fakeLine(written2);
        });
        try { sink2.open(clip.getFormat()); } catch (Exception e) { throw new AssertionError("IAE fallback failed: " + e); }
        assertTrue(sink2.isConverting(), "IllegalArgumentException also falls back");

        // Native format accepted: no conversion, bytes passed through untouched
        List<byte[]> written3 = new ArrayList<>();
        VoicePlaybackEngine.JavaSoundSink sink3 = new VoicePlaybackEngine.JavaSoundSink(fmt -> fakeLine(written3));
        try { sink3.open(clip.getFormat()); } catch (Exception e) { throw new AssertionError(e); }
        assertTrue(!sink3.isConverting(), "Native format used when supported");
        sink3.write(pcm, 0, 1000);
        assertEquals(1000, totalBytes(written3), "Passthrough");

        // Everything rejected: error is surfaced (engine logs it)
        VoicePlaybackEngine.JavaSoundSink sink4 = new VoicePlaybackEngine.JavaSoundSink(fmt -> { throw new LineUnavailableException("none"); });
        boolean threw = false;
        try { sink4.open(clip.getFormat()); } catch (Exception e) { threw = true; }
        assertTrue(threw, "Throws when no format works");
    }

    private static void testStreamConverter() {
        byte[] pcm = PcmAudioProcessor.parseWav(makeTestWav(1.0, 24000)).getPcmData();
        byte[] whole = PcmAudioProcessor.convert(pcm, 1, 24000, 44100, 2);
        assertTrue(Math.abs(whole.length / 4 - 44100) <= 2, "1s of audio -> ~44100 stereo frames: " + whole.length / 4);
        // Left == right (mono duplicated)
        for (int i = 0; i < whole.length; i += 4) {
            assertTrue(whole[i] == whole[i + 2] && whole[i + 1] == whole[i + 3], "L==R at frame " + (i / 4));
        }
        // Chunked output matches one-shot output (state carried across chunks)
        PcmAudioProcessor.StreamConverter conv = new PcmAudioProcessor.StreamConverter(1, 24000, 44100, 2);
        ByteArrayOutputStream joined = new ByteArrayOutputStream();
        for (int off = 0; off < pcm.length; off += 1920) {
            byte[] part = conv.process(pcm, off, Math.min(1920, pcm.length - off));
            joined.write(part, 0, part.length);
        }
        assertTrue(Math.abs(joined.size() - whole.length) <= 8, "Chunked length equals one-shot");
        byte[] jb = joined.toByteArray();
        int mismatches = 0;
        for (int i = 0; i + 1 < Math.min(jb.length, whole.length); i += 2) {
            int a = (short) ((jb[i] & 0xFF) | (jb[i + 1] << 8));
            int b = (short) ((whole[i] & 0xFF) | (whole[i + 1] << 8));
            if (Math.abs(a - b) > 2) mismatches++;
        }
        assertEquals(0, mismatches, "Chunked conversion is sample-identical to one-shot (no clicks)");
        assertEquals(4, PcmAudioProcessor.monoToStereo(new byte[]{1, 2}, 1).length, "monoToStereo doubles size");
    }

    // ------------------------------------------------------------------ v0.3.0 tests (shipped in 0.3.1)

    private static short[] samplesOf(byte[] pcm, int channel, int channels) {
        int frames = pcm.length / (2 * channels);
        short[] out = new short[frames];
        for (int i = 0; i < frames; i++) {
            int o = (i * channels + channel) * 2;
            out[i] = (short) ((pcm[o] & 0xFF) | (pcm[o + 1] << 8));
        }
        return out;
    }

    private static byte[] loudSine(double seconds, int sr, double hz, int amplitude, int channels) {
        int n = (int) (seconds * sr);
        byte[] out = new byte[n * channels * 2];
        for (int i = 0; i < n; i++) {
            short v = (short) Math.round(amplitude * Math.sin(2 * Math.PI * hz * i / sr));
            for (int ch = 0; ch < channels; ch++) {
                int o = (i * channels + ch) * 2;
                out[o] = (byte) (v & 0xFF);
                out[o + 1] = (byte) ((v >> 8) & 0xFF);
            }
        }
        return out;
    }

    private static void testWsolaExtremeSpeeds() {
        int sr = 24000;
        for (float speed : new float[]{0.25f, 2.0f}) {
            byte[] loud = loudSine(2.0, sr, 220.0, 30000, 1);
            byte[] out = PcmAudioProcessor.timeStretchPcm16(loud, 1, sr, speed);
            int peak = 0;
            int atLimit = 0;
            for (short v : samplesOf(out, 0, 1)) {
                peak = Math.max(peak, Math.abs(v));
                if (v == Short.MAX_VALUE || v == Short.MIN_VALUE) atLimit++;
            }
            assertTrue(peak <= 30000 * 1.08, speed + "x peak stays near the input peak (got " + peak + ")");
            assertEquals(0, atLimit, speed + "x never hits the clipping limit");
            double expected = (loud.length / 2.0) / speed;
            assertTrue(Math.abs(out.length / 2.0 - expected) / expected < 0.04, speed + "x length is input/speed");

            double base = crossingsPerSecond(loud, sr);
            double rate = crossingsPerSecond(out, sr);
            assertTrue(Math.abs(rate - base) / base < 0.05, speed + "x keeps pitch (" + base + " Hz -> " + rate + " Hz)");

            byte[] st = loudSine(1.0, 44100, 330.0, 20000, 2);
            byte[] stOut = PcmAudioProcessor.timeStretchPcm16(st, 2, 44100, speed);
            assertEquals(0, stOut.length % 4, speed + "x stereo output stays frame aligned");
            short[] l = samplesOf(stOut, 0, 2);
            short[] r = samplesOf(stOut, 1, 2);
            assertTrue(l.length > 1000 && java.util.Arrays.equals(l, r), speed + "x stereo channels stay in step");

            assertEquals(0, PcmAudioProcessor.timeStretchPcm16(new byte[0], 1, sr, speed).length, speed + "x empty input");
            byte[] tiny = loudSine(0.004, sr, 220.0, 12000, 1);
            PcmAudioProcessor.timeStretchPcm16(tiny, 1, sr, speed);

            PcmAudioProcessor.TimeStretcher live = new PcmAudioProcessor.TimeStretcher(sr, 1);
            byte[] voice = voiceLikePcm(2.0, sr, 140.0);
            int step = (sr * 40 / 1000) * 2;
            int produced = 0;
            for (int off = 0; off < voice.length; off += step) {
                produced += live.process(voice, off, Math.min(step, voice.length - off), speed).length;
            }
            produced += live.flush(speed).length;
            double liveExpected = voice.length / (double) speed;
            assertTrue(Math.abs(produced - liveExpected) / liveExpected < 0.05, speed + "x live chunked stream has the right length (got " + produced + ", expected " + (int) liveExpected + ")");
        }
    }

    /** Pretend font: letters are 7 units wide, capitals and wide letters 11, narrow ones 4, scaled by the UI scale. */
    private static TextFit.Measurer fakeFont(float uiScale) {
        return text -> {
            float w = 0f;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                w += (Character.isUpperCase(c) || c == 'm' || c == 'w') ? 11f : (c == ' ' || c == 'i' || c == 'l' || c == '.') ? 4f : 7f;
            }
            return w * uiScale;
        };
    }

    private static void testTextFitSingleLine() {
        String[] lines = {
                "Docking clearance granted.",
                "The Hegemony captain leans forward and says something very long that certainly cannot fit inside one row of the popover.",
                "WWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWW",
                "Line one\nline two that sneaks in a line break\r\nand a third",
                "   padded   with    spaces   ",
                "Short",
        };
        float labelMaxW = 440f - 16f - 26f - 10f;
        for (float scale : new float[]{1.0f, 1.25f, 1.5f}) {
            TextFit.Measurer font = fakeFont(scale);
            float limit = (labelMaxW - 8f) * scale;
            for (String line : lines) {
                String fitted = TextFit.fit(line, limit, font);
                assertTrue(font.width(fitted) <= limit, "fits at " + scale + ": " + fitted);
                assertTrue(!fitted.contains("\n") && !fitted.contains("\r"), "single line: " + fitted);
                boolean cut = fitted.endsWith("...");
                boolean fitsWhole = font.width(TextFit.singleLine(line)) <= limit;
                assertEquals(!fitsWhole, cut, "... only when something was cut off: " + line);
                if (fitsWhole) {
                    assertEquals(TextFit.singleLine(line), fitted, "short text is untouched");
                }
            }
        }
        TextFit.Measurer font = fakeFont(1.0f);
        String src = "abcdefghijklmnopqrstuvwxyz abcdefghijklmnopqrstuvwxyz";
        String cut = TextFit.fit(src, 100f, font);
        String body = cut.substring(0, cut.length() - 3);
        String longer = src.substring(0, body.length() + 1).trim() + "...";
        assertTrue(font.width(cut) <= 100f && font.width(longer) > 100f, "keeps as much text as fits");
        assertEquals("", TextFit.fit("Anything", 5f, font), "nothing fits in a sliver");
        assertEquals("", TextFit.fit(null, 100f, font), "null is empty");
    }

    private static void testIgnoredListNewestFirst() {
        List<String> oldestFirst = java.util.Arrays.asList("first", "second", "third");
        assertEquals(java.util.Arrays.asList("third", "second", "first"), VoiceoverMiniPlayer.newestFirst(oldestFirst), "newest ignored line on top");
        assertEquals(0, VoiceoverMiniPlayer.newestFirst(null).size(), "null list is empty");
        IgnoreList list = new IgnoreList(null, Runnable::run);
        list.add("Docking clearance granted.");
        list.add("Fleet status: all clear.");
        List<String> shown = VoiceoverMiniPlayer.newestFirst(list.snapshot());
        assertEquals("Fleet status: all clear.", shown.get(0), "the line ignored last is listed first");
    }

    private static void testSalvageStatRows() {
        for (String row : new String[]{
                "+25% Base effectiveness", "  +75% Heavy machinery available", "+0% Salvaging skill", "+0% Fleetwide salvaging capability",
                "\u00D71 Crew available", "x1 Crew available", "-10% Damaged equipment", "Crew & machinery: required (available)",
                "30 (3500)", "10 (100)", "The recovery effectiveness does not affect the chance of finding rare and valuable items."}) {
            assertTrue(DialogLineFilter.isSystemStatusLine(row), "skipped as a status row: " + row);
        }
        for (String keep : new String[]{
                "Resource recovery effectiveness: 100%", "You have 1 million credits available.",
                "The wreck drifts silently. +25% would be a fair price, you think.", "\"Hold position, spacer!\"",
                "Your salvage crews swarm over the hulk and find nothing worth taking."}) {
            assertTrue(!DialogLineFilter.isSystemStatusLine(keep), "kept: " + keep);
        }
        DialogLineFilter.OptionMemory mem = new DialogLineFilter.OptionMemory();
        List<String> batch = java.util.Arrays.asList(
                "Resource recovery effectiveness: 100%", "+25% Base effectiveness", "+75% Heavy machinery available",
                "\u00D71 Crew available", "The recovery effectiveness does not affect the chance of finding rare and valuable items.",
                "Crew & machinery: required (available)", "30 (3500)", "10 (100)", "Your crews begin the work.");
        DialogLineFilter.Plan plan = DialogLineFilter.plan(batch, mem, true, false, false);
        assertEquals(java.util.Arrays.asList("Resource recovery effectiveness: 100%", "Recovery will require 30 crew and 10 heavy machinery.", "Your crews begin the work."),
                plan.speak, "only the effectiveness line, the natural cost sentence and the story are spoken");
        // labelled cost rows and a single unlabelled row
        DialogLineFilter.Plan labelled = DialogLineFilter.plan(java.util.Arrays.asList("Heavy machinery: 10 (100)", "Crew: 30 (3500)"), mem, true, false, false);
        assertEquals(java.util.Arrays.asList("Recovery will require 30 crew and 10 heavy machinery."), labelled.speak, "labels decide which is which");
        DialogLineFilter.Plan lone = DialogLineFilter.plan(java.util.Arrays.asList("30 (3500)"), mem, true, false, false);
        assertEquals(0, lone.speak.size(), "an unclear single number is skipped");
        // with the skip setting off everything is read as before
        DialogLineFilter.Plan off = DialogLineFilter.plan(java.util.Arrays.asList("+25% Base effectiveness", "30 (3500)"), mem, false, false, false);
        assertEquals(2, off.speak.size(), "nothing is skipped when the setting is off");
    }

    private static List<AccessibilityReader.Option> options(Object... pairs) {
        List<AccessibilityReader.Option> out = new ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.add(new AccessibilityReader.Option((String) pairs[i], (Boolean) pairs[i + 1]));
        }
        return out;
    }

    private static void testAccessibilityFormatting() {
        List<AccessibilityReader.Option> numbered = options(
                "1: Open the comm directory", true,
                "2: Take a shuttle down to visit a dockside bar", true,
                "3: Leave [Esc]", true);
        assertEquals("Your choices. Option 1: Open the comm directory. Option 2: Take a shuttle down to visit a dockside bar. Option 3: Leave.",
                AccessibilityReader.formatChoices(numbered), "numbered choices read naturally");
        List<AccessibilityReader.Option> plain = options(
                "Open the comm directory", true,
                "Trade [I]", true,
                "[Esc] Leave", true);
        String spoken = AccessibilityReader.formatChoices(plain);
        assertEquals("Your choices. Option 1: Open the comm directory. Option 2: Trade. Option 3: Leave.", spoken, "position numbers, hotkeys removed");
        assertTrue(!spoken.contains("[") && !spoken.contains("]"), "no raw brackets");
        List<AccessibilityReader.Option> mixed = options(
                "Pay the fee", true,
                "Hand over the cargo", true,
                "Fight them", true,
                "Bribe the officer (not enough credits)", false);
        assertEquals("Your choices. Option 1: Pay the fee. Option 2: Hand over the cargo. Option 3: Fight them. Option 4, unavailable: Bribe the officer (not enough credits).",
                AccessibilityReader.formatChoices(mixed), "disabled option wording");
        assertEquals("", AccessibilityReader.formatChoices(new ArrayList<>()), "no choices -> nothing to say");
        assertEquals("", AccessibilityReader.formatChoices(null), "null -> nothing to say");
        assertEquals("Option 4, unavailable: Bribe the officer (not enough credits).", AccessibilityReader.formatHover(mixed, 3), "hover on a disabled option");
        assertEquals("Option 2: Hand over the cargo.", AccessibilityReader.formatHover(mixed, 1), "hover on an option");
        assertEquals("", AccessibilityReader.formatHover(mixed, 9), "hover out of range");
        assertEquals("", AccessibilityReader.formatHover(mixed, -1), "no hover");
        assertEquals("Leave", AccessibilityReader.cleanOptionText("  3.  Leave   [Esc] "), "number and hotkey stripped");
        assertEquals("Refit", AccessibilityReader.cleanOptionText("Refit [R]"), "hotkey letter stripped");
        assertEquals("Continue", AccessibilityReader.cleanOptionText("[1] Continue."), "leading bracket number stripped");
        assertEquals(7, AccessibilityReader.optionNumber("7: Something", 0), "number on the button wins");
        assertEquals(3, AccessibilityReader.optionNumber("Something", 2), "otherwise the place in the list");
        assertEquals("You chose: Leave.", AccessibilityReader.formatConfirm("Leave [Esc]"), "click confirmation");
        assertEquals("", AccessibilityReader.formatConfirm("  [Esc]"), "nothing to confirm");
        assertEquals("Conversation with Baikal Daud.", AccessibilityReader.formatDialogOpened("Baikal Daud"), "dialog opening");
        assertEquals("Conversation.", AccessibilityReader.formatDialogOpened(null), "dialog opening without a name");
        assertEquals(AccessibilityReader.signature(plain), AccessibilityReader.signature(options("Open the comm directory", true, "Trade [I]", true, "[Esc] Leave", true)), "stable signature");
        assertTrue(!AccessibilityReader.signature(mixed).equals(AccessibilityReader.signature(options(
                "Pay the fee", true, "Hand over the cargo", true, "Fight them", true, "Bribe the officer (not enough credits)", true))), "availability changes the signature");
    }

    private static void testPersonAnnouncementFormat() {
        assertEquals("Independent Fleet Commander Irene Kobayashi.",
                AccessibilityReader.formatPersonAnnouncement("independent", "Fleet Commander", "Commander", "Irene Kobayashi"),
                "faction, post, name");
        assertEquals("Hegemony Station Commander Hesperus Charm.",
                AccessibilityReader.formatPersonAnnouncement("Hegemony", "Station Commander", "Captain", "Hesperus Charm"),
                "post preferred over rank");
        assertEquals("Persean League Base Commander Lane Heka.",
                AccessibilityReader.formatPersonAnnouncement("Persean League", "Base Commander", "", "Lane Heka"),
                "base commander");
        assertEquals("Tri-Tachyon Commander Irene Kobayashi.",
                AccessibilityReader.formatPersonAnnouncement("Tri-Tachyon", "", "Commander", "Irene Kobayashi"),
                "rank used when there is no post");
        assertEquals("Tri-Tachyon Commander Irene Kobayashi.",
                AccessibilityReader.formatPersonAnnouncement("Tri-Tachyon", "Unknown", "Commander", "Irene Kobayashi"),
                "unknown post falls back to rank");
        assertEquals("Commander Irene Kobayashi.",
                AccessibilityReader.formatPersonAnnouncement(null, "", "Commander", "Irene Kobayashi"),
                "no faction");
        assertEquals("Portmaster Jethro.",
                AccessibilityReader.formatPersonAnnouncement("Neutral", "Portmaster", "", "Jethro"),
                "neutral faction left out");
        assertEquals("Pirates Warlord Kanta.",
                AccessibilityReader.formatPersonAnnouncement("pirates", "Warlord", "", "Kanta"),
                "lowercase faction name capitalised");
        assertEquals("Hegemony Commander Daud.",
                AccessibilityReader.formatPersonAnnouncement("Hegemony", "Hegemony Commander", "", "Daud"),
                "faction not repeated when the role already has it");
        assertEquals("Hegemony Administrator.",
                AccessibilityReader.formatPersonAnnouncement("Hegemony", "Administrator", "", "Hegemony Administrator"),
                "role not repeated when the name already has it");
        assertEquals("Jethro.",
                AccessibilityReader.formatPersonAnnouncement("", "", "", "  Jethro "),
                "name only");
        assertEquals("", AccessibilityReader.formatPersonAnnouncement(null, null, null, null), "nothing known");
    }

    private static void testSpeakerAnnouncer() {
        AccessibilityReader.SpeakerAnnouncer a = new AccessibilityReader.SpeakerAnnouncer();
        Object dialog1 = new Object();
        Object dialog2 = new Object();
        assertTrue(a.update(dialog1, null), "dialog opens at a station: announce the place");
        assertTrue(!a.update(dialog1, null), "same dialog, still nobody: quiet");
        assertTrue(a.update(dialog1, "id:hesperus"), "comm link opened mid-dialog: announce the character");
        assertTrue(!a.update(dialog1, "id:hesperus"), "same character: quiet");
        assertTrue(a.update(dialog1, "id:lane"), "another character picked from the Comm Directory: announce");
        assertTrue(!a.update(dialog1, "id:lane"), "same character again: quiet");
        assertTrue(!a.update(dialog1, null), "character leaves the line: quiet");
        assertTrue(a.update(dialog1, "id:lane"), "same character comes back on the line: announce again");
        assertTrue(a.update(dialog2, "id:lane"), "a new dialog always announces, even with the same character");
        assertTrue(!a.update(dialog2, "id:lane"), "same dialog and character: quiet");
        assertTrue(!a.update(null, null), "no dialog: quiet");
        assertTrue(a.update(dialog2, "id:lane"), "after the dialog closed, the next one announces again");
        a.reset();
        assertTrue(a.update(dialog2, "id:lane"), "after the setting is switched back on, announce again");
    }

    private static void testChoiceAnnouncerQueueBehavior() {
        AccessibilityReader.ChoiceAnnouncer a = new AccessibilityReader.ChoiceAnnouncer();
        String sig = "open the comm directory+|leave+|";
        assertTrue(!a.update(sig, true, 0.016f), "first sighting does not speak");
        assertTrue(!a.update(sig, true, 0.2f), "still reading new text");
        assertTrue(!a.update(sig, false, 0.2f), "quiet, but not for long enough");
        assertTrue(a.update(sig, false, 0.3f), "quiet long enough -> read the choices once");
        assertTrue(!a.update(sig, false, 5f), "never read twice on the same screen");
        String sig2 = "yes+|no+|";
        assertTrue(!a.update(sig2, false, 0.01f), "new choices noticed");
        assertTrue(!a.update(sig2, false, 0.4f), "waiting");
        assertTrue(!a.update(sig2, true, 0.1f), "more text arrived: wait again");
        assertTrue(!a.update(sig2, false, 0.3f), "restarted wait");
        assertTrue(a.update(sig2, false, 0.2f), "then read");
        assertTrue(!a.update(sig2, false, 1f), "same screen stays quiet");
        a.markNewScreen();
        assertTrue(!a.update(sig2, false, 0.01f), "new screen noticed");
        assertTrue(a.update(sig2, false, 0.6f), "identical choices on a new screen are read again");
        String sig3 = "a+|b+|";
        a.update(sig3, false, 0.01f);
        a.markAnnounced(sig3);
        assertTrue(!a.update(sig3, false, 2f), "already announced");
        assertTrue(!a.update("", false, 1f), "no choices");
        a.update(sig3, false, 0.01f);
        assertTrue(a.update(sig3, false, 0.6f), "choices that come back are read");
    }

    private static void testHoverTrackerDebounce() {
        assertEquals(0.15f, AccessibilityReader.HOVER_DEBOUNCE_SECONDS, "hover debounce is 150 ms");
        AccessibilityReader.HoverTracker h = new AccessibilityReader.HoverTracker();
        assertEquals(-1, h.update(1, true, 0.016f), "just arrived");
        assertEquals(-1, h.update(1, false, 0.1f), "100 ms: still waiting");
        assertEquals(1, h.update(1, false, 0.06f), "160 ms: speak choice 1");
        assertEquals(-1, h.update(1, false, 1f), "never repeated while resting");
        assertEquals(-1, h.update(2, true, 0.05f), "sweep 1");
        assertEquals(-1, h.update(3, true, 0.05f), "sweep 2");
        assertEquals(-1, h.update(0, true, 0.05f), "sweep 3");
        assertEquals(-1, h.update(-1, true, 0.05f), "off the buttons");
        assertEquals(-1, h.update(1, true, 0.01f), "back on choice 1");
        assertEquals(1, h.update(1, false, 0.2f), "spoken again after leaving and returning");
        h.reset();
        assertEquals(-1, h.update(0, false, 0.01f), "button appears under the cursor");
        assertEquals(-1, h.update(0, false, 1.0f), "cursor has not moved: stay quiet");
        assertEquals(-1, h.update(0, true, 0.01f), "cursor moves");
        assertEquals(0, h.update(0, false, 0.2f), "now it is spoken");
    }

    private static void testSpeakImmediateInterrupts() {
        byte[] pcm = pcmOf(4.0, 24000);
        SlowStreamFetcher fetcher = new SlowStreamFetcher(pcm, 150);
        List<String> started = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger written = new AtomicInteger();
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(), new VoicePlaybackEngine.AudioFetcher() {
            @Override public VoicePlaybackEngine.FetchResult fetch(SpeakRequest request, String url) {
                started.add(request.getText());
                return fetcher.fetch(request, url);
            }
            @Override public VoicePlaybackEngine.FetchResult fetchStreaming(SpeakRequest request, String url, StreamingPcm.Sink sink) {
                started.add(request.getText());
                return fetcher.fetchStreaming(request, url, sink);
            }
        }, () -> new VoicePlaybackEngine.AudioSink() {
            @Override public void open(AudioFormat format) {}
            @Override public void write(byte[] data, int offset, int length) {
                written.addAndGet(length);
                try { Thread.sleep(10); } catch (InterruptedException ignored) {}
            }
            @Override public void flush() {}
            @Override public void close() {}
        });
        try {
            engine.enqueueAll(java.util.Arrays.asList(narr("Long narration that is still playing."), narr("More narration waiting in the queue."), narr("Even more narration.")));
            assertTrue(waitFor(() -> written.get() > 0, 3000), "narration started");
            int startedBefore = started.size(); // lookahead may already have asked for the waiting lines
            engine.speakImmediate(Collections.singletonList(narr("Option 2: Leave.")));
            assertEquals(1, engine.getQueueRemaining(), "stale queue replaced by just the hovered choice");
            assertTrue(waitFor(fetcher.aborted::get, 2000), "the line being prepared was cancelled");
            assertTrue(waitFor(() -> started.contains("Option 2: Leave."), 3000), "hovered choice is spoken straight away");
            List<String> afterwards = new ArrayList<>(started.subList(startedBefore, started.size()));
            assertTrue(!afterwards.contains("More narration waiting in the queue."), "queued narration is never requested again");
            assertTrue(!afterwards.contains("Even more narration."), "queued narration is never requested again (2)");
            engine.speakImmediate(Collections.singletonList(narr("Option 3: Trade.")));
            engine.speakImmediate(Collections.singletonList(narr("Option 4: Refit.")));
            assertEquals(1, engine.getQueueRemaining(), "only the newest hovered choice waits");
            assertTrue(waitFor(() -> started.contains("Option 4: Refit."), 3000), "latest choice is spoken");
            assertTrue(!started.contains("Option 3: Trade."), "a choice that was already replaced is never spoken");
            engine.speakImmediate(null);
            assertEquals(0, engine.getQueueRemaining(), "nothing queued");
        } finally {
            engine.shutdown();
        }
    }

    private static void testAccessibilityConfigDefaults() {
        VoiceoverConfig cfg = new VoiceoverConfig();
        assertTrue(!cfg.isAccessibilityMode(), "Vision Impaired Mode is off unless the player turns it on");
        assertTrue(cfg.isAccessibilityReadOptionsAuto(), "read choices automatically defaults on");
        assertTrue(cfg.isAccessibilityReadHover(), "speak hovered choice defaults on");
        assertTrue(cfg.isAccessibilityConfirmClick(), "confirm clicked choice defaults on");
        cfg.setAccessibilityMode(true);
        cfg.setAccessibilityReadHover(false);
        assertTrue(cfg.isAccessibilityMode() && !cfg.isAccessibilityReadHover(), "settings can be switched");
    }

    private static void testAccessibilityPerFeatureGating() {
        VoiceoverConfig cfg = new VoiceoverConfig();
        assertTrue(cfg.isAccessibilityAnnounceDialog() && cfg.isAccessibilityChoicesButton(), "new settings default on");
        // main switch off: nothing fires, whatever the individual settings say
        assertTrue(!cfg.wantsDialogAnnouncement() && !cfg.wantsChoicesReadAutomatically() && !cfg.wantsChoiceUnderMouseRead()
                && !cfg.wantsChosenOptionConfirmed() && !cfg.wantsChoicesButton(), "main switch off: no part fires");
        // main switch on: everything fires, just like before the settings existed
        cfg.setAccessibilityMode(true);
        assertTrue(cfg.wantsDialogAnnouncement() && cfg.wantsChoicesReadAutomatically() && cfg.wantsChoiceUnderMouseRead()
                && cfg.wantsChosenOptionConfirmed() && cfg.wantsChoicesButton(), "main switch on: every part fires by default");
        // each part can be switched off on its own without touching the others
        cfg.setAccessibilityConfirmClick(false);
        assertTrue(!cfg.wantsChosenOptionConfirmed() && cfg.wantsDialogAnnouncement() && cfg.wantsChoicesReadAutomatically()
                && cfg.wantsChoiceUnderMouseRead() && cfg.wantsChoicesButton(), "only the confirmation is off");
        cfg.setAccessibilityConfirmClick(true);
        cfg.setAccessibilityAnnounceDialog(false);
        assertTrue(!cfg.wantsDialogAnnouncement() && cfg.wantsChosenOptionConfirmed(), "only the announcement is off");
        cfg.setAccessibilityAnnounceDialog(true);
        cfg.setAccessibilityReadOptionsAuto(false);
        assertTrue(!cfg.wantsChoicesReadAutomatically() && cfg.wantsChoiceUnderMouseRead(), "only automatic reading is off");
        cfg.setAccessibilityReadOptionsAuto(true);
        cfg.setAccessibilityReadHover(false);
        assertTrue(!cfg.wantsChoiceUnderMouseRead() && cfg.wantsChoicesReadAutomatically(), "only reading under the mouse is off");
        cfg.setAccessibilityReadHover(true);
        cfg.setAccessibilityChoicesButton(false);
        assertTrue(!cfg.wantsChoicesButton() && cfg.wantsDialogAnnouncement(), "only the Choices button is off");
        // the quick switch key flips the main switch and every part follows it
        cfg.setAccessibilityChoicesButton(true);
        boolean on = cfg.toggleAccessibilityMode();
        assertTrue(!on && !cfg.wantsDialogAnnouncement() && !cfg.wantsChoicesReadAutomatically() && !cfg.wantsChoiceUnderMouseRead()
                && !cfg.wantsChosenOptionConfirmed() && !cfg.wantsChoicesButton(), "quick switch off: no part fires");
        on = cfg.toggleAccessibilityMode();
        assertTrue(on && cfg.wantsDialogAnnouncement() && cfg.wantsChoicesReadAutomatically() && cfg.wantsChoiceUnderMouseRead()
                && cfg.wantsChosenOptionConfirmed() && cfg.wantsChoicesButton(), "quick switch on: every part fires again");
    }

    private static void testAccessibilityFeatureSettingsRows() throws Exception {
        java.util.List<String> lines = java.nio.file.Files.readAllLines(java.nio.file.Paths.get("data/config/LunaSettings.csv"));
        java.util.Map<String, String[]> rows = new java.util.LinkedHashMap<>();
        for (String line : lines) {
            if (line.startsWith("voices_of_the_sector,accessibility")) {
                String[] f = line.split(",", -1);
                rows.put(f[1], f);
            }
        }
        String[] header = rows.get("accessibilityReadHeader");
        assertTrue(header != null && header[3].equals("Header") && header[4].equals("Choose What Gets Read Aloud"), "settings header text");
        String[][] expected = {
                {"accessibilityAnnounceDialog", "Say Who You Are Talking To"},
                {"accessibilityReadOptionsAuto", "Read Choices Automatically"},
                {"accessibilityReadHover", "Read Choice Under Mouse"},
                {"accessibilityConfirmClick", "Confirm Chosen Option"},
                {"accessibilityChoicesButton", "Show Choices Button"}};
        for (String[] e : expected) {
            String[] f = rows.get(e[0]);
            assertTrue(f != null, "row exists: " + e[0]);
            assertEquals(e[1], f[2], "label of " + e[0]);
            assertEquals("Boolean", f[3], "type of " + e[0]);
            assertEquals("true", f[4], "default of " + e[0]);
            assertTrue(f[f.length - 1].trim().equals("Accessibility"), e[0] + " is on the Accessibility tab");
            assertTrue(e[1].length() <= 30, "short label: " + e[1]);
        }
        assertTrue(String.join(",", rows.get("accessibilityConfirmClick")).contains("You chose:"), "confirmation tooltip shows the spoken words");
        StringBuilder text = new StringBuilder(); // only what the player reads: label, tooltip, header title (not internal ids)
        for (String[] f : rows.values()) {
            text.append(f[2]).append(' ').append(f[3].equals("Header") ? f[4] : f[6]).append(' ');
        }
        String shown = text.toString().toLowerCase();
        for (String bad : new String[]{"hover", "hook", "callback", "modal", "flag", "toggle", "boolean value", "event", "trigger"}) {
            assertTrue(!shown.contains(bad), "no jargon in settings text: " + bad);
        }
    }

    // ------------------------------------------------------------------ v0.3.1 tests

    private static void testNarratorPreview() {
        NarratorPreview preview = new NarratorPreview("narrator_default");
        assertEquals(null, preview.sampleFor("narrator_default"), "same voice: no sample");
        assertEquals(null, preview.sampleFor(null), "unknown: no sample");
        SpeakRequest sample = preview.sampleFor(VoiceoverConfig.narratorVoiceIdFor("Gritty Veteran"));
        assertTrue(sample != null, "new voice: sample");
        assertEquals("narrator_gritty_veteran", sample.getVoiceId(), "sample uses the chosen voice");
        assertEquals("Your fleet drops out of hyperspace at the edge of the Persean Sector.", sample.getText(), "sample line");
        assertTrue(sample.isNarrator(), "sample is the Narrator");
        assertTrue(preview.sampleFor("narrator_gritty_veteran") != null, "asking does not count as heard until it really started");
        preview.markStarted("narrator_gritty_veteran");
        assertEquals(null, preview.sampleFor("narrator_gritty_veteran"), "once played it does not repeat");
        assertTrue(preview.sampleFor("narrator_default") != null, "switching back plays the sample again");
        // a sample that failed (Voice Engine not running yet) may be tried again
        preview.noteFailure(sample);
        assertTrue(preview.sampleFor("narrator_gritty_veteran") != null, "a failed sample can be previewed again");
        preview.markStarted("narrator_default");
        preview.noteFailure(narr("Some ordinary story line."));
        assertEquals(null, preview.sampleFor("narrator_default"), "an ordinary failed line does not reopen the preview");
        preview.noteFailure(null);

        List<String> voices = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger written = new AtomicInteger();
        byte[] pcm = pcmOf(0.5, 24000);
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(), (req, url) -> {
            voices.add(req.getVoiceId() + "|" + req.getText());
            return new VoicePlaybackEngine.FetchResult(PcmAudioProcessor.wrapPcm16Wav(pcm, pcm.length, 24000, 1), false, false);
        }, () -> new VoicePlaybackEngine.AudioSink() {
            @Override public void open(AudioFormat format) {}
            @Override public void write(byte[] data, int offset, int length) { written.addAndGet(length); }
            @Override public void flush() {}
            @Override public void close() {}
        });
        try {
            engine.speakImmediate(Collections.singletonList(sample));
            assertTrue(waitFor(() -> written.get() > 0, 3000), "sample is played without any campaign running");
            assertEquals("narrator_gritty_veteran|" + NarratorPreview.LINE, voices.get(0), "the Voice Engine was asked for the sample in the new voice");
        } finally {
            engine.shutdown();
        }
    }

    private static void testNarratorLivePreview() {
        NarratorLivePreview live = new NarratorLivePreview();
        final String[] page = {null};
        NarratorLivePreview.Source source = () -> page[0];
        assertEquals(null, live.poll(source), "settings page closed: nothing");
        assertEquals(null, live.poll(null), "no source: nothing");
        page[0] = "Sector Narrator";
        assertEquals(null, live.poll(source), "the voice already selected when the page opens is not spoken");
        assertEquals(null, live.poll(source), "still the same voice");
        page[0] = "Gritty Veteran";
        assertEquals("Gritty Veteran", live.poll(source), "clicking another voice is noticed at once");
        assertEquals(null, live.poll(source), "reported only once");
        page[0] = "Ship AI";
        assertEquals("Ship AI", live.poll(source), "clicking a third voice");
        page[0] = null;
        assertEquals(null, live.poll(source), "page closed");
        page[0] = "Ship AI";
        assertEquals(null, live.poll(source), "page reopened: the saved voice is not spoken again");
        page[0] = "Noir Spacer";
        assertEquals("Noir Spacer", live.poll(source), "and a click after reopening works");
        assertEquals("narrator_noir_spacer", VoiceoverConfig.narratorVoiceIdFor("Noir Spacer"), "clicked name maps to a voice id");
    }

    private static void testHoverHitTestScales() {
        List<HoverHitTest.Rect> rects = new ArrayList<>();
        rects.add(new HoverHitTest.Rect(100f, 300f, 400f, 30f)); // choice 0
        rects.add(new HoverHitTest.Rect(100f, 260f, 400f, 30f)); // choice 1
        rects.add(new HoverHitTest.Rect(100f, 220f, 400f, 30f)); // choice 2
        float[] scales = {1.0f, 1.25f, 1.5f};
        for (float scale : scales) {
            // the cursor sits in the middle of choice 1 on screen: raw pixels are interface units times the scale
            int rawX = Math.round(300f * scale);
            int rawY = Math.round(275f * scale);
            assertEquals(1, HoverHitTest.firstHit(rects, rawX, rawY, scale), "middle of choice 1 at " + (int) (scale * 100) + "%");
            assertEquals(0, HoverHitTest.firstHit(rects, Math.round(120f * scale), Math.round(315f * scale), scale), "choice 0 at " + (int) (scale * 100) + "%");
            assertEquals(2, HoverHitTest.firstHit(rects, Math.round(480f * scale), Math.round(225f * scale), scale), "choice 2 at " + (int) (scale * 100) + "%");
            assertEquals(-1, HoverHitTest.firstHit(rects, Math.round(50f * scale), Math.round(275f * scale), scale), "left of the buttons at " + (int) (scale * 100) + "%");
            assertEquals(-1, HoverHitTest.firstHit(rects, Math.round(300f * scale), Math.round(340f * scale), scale), "above the buttons at " + (int) (scale * 100) + "%");
            assertEquals(-1, HoverHitTest.firstHit(rects, Math.round(300f * scale), Math.round(255f * scale), scale), "gap between buttons at " + (int) (scale * 100) + "%");
        }
        // forgetting the scale picks the wrong choice at 150%: raw (450, 412) is interface (300, 275) = choice 1
        assertEquals(1, HoverHitTest.firstHit(rects, 450, 412, 1.5f), "150%: scaled correctly");
        assertEquals(-1, HoverHitTest.firstHit(rects, 450, 412, 1.0f), "the unscaled position would miss every button");
        assertEquals(240f, HoverHitTest.toInterfaceUnits(300f, 1.25f), "300 px at 125% is 240 units");
        assertEquals(200f, HoverHitTest.toInterfaceUnits(300f, 1.5f), "300 px at 150% is 200 units");
        assertEquals(300f, HoverHitTest.toInterfaceUnits(300f, Float.NaN), "unknown scale counts as 100%");
        assertEquals(300f, HoverHitTest.toInterfaceUnits(300f, 0f), "zero scale counts as 100%");
        assertTrue(HoverHitTest.contains(rects.get(0), 100f, 300f), "bottom-left corner is inside");
        assertTrue(HoverHitTest.contains(rects.get(0), 500f, 330f), "top-right corner is inside");
        assertTrue(!HoverHitTest.contains(rects.get(0), 500.1f, 330f), "just past the right edge is outside");
        assertTrue(!HoverHitTest.contains(null, 1f, 1f), "no rectangle: outside");
        assertEquals(-1, HoverHitTest.firstHit(null, 10, 10, 1f), "no buttons");
        assertEquals(-1, HoverHitTest.firstHit(new ArrayList<>(), 10, 10, 1f), "empty list of buttons");
    }

    private static void testHoverDetector() {
        AccessibilityReader.HoverDetector d = new AccessibilityReader.HoverDetector();
        assertEquals(-1, d.update(-1, 0), "the choice highlighted when a screen opens is not read");
        assertEquals(-1, d.update(-1, 0), "still the starting highlight");
        assertEquals(2, d.update(2, 0), "mouse over choice 2 wins");
        assertTrue(!d.isKeyboardDriven(), "mouse driven");
        assertEquals(-1, d.update(-1, 0), "mouse leaves: nothing");
        assertEquals(1, d.update(-1, 1), "arrow key moves the highlight to choice 1");
        assertTrue(d.isKeyboardDriven(), "keyboard driven: the mouse does not have to move");
        assertEquals(2, d.update(-1, 2), "arrow key again");
        assertEquals(0, d.update(0, 2), "mouse beats keyboard");
        assertTrue(!d.isKeyboardDriven(), "mouse driven again");
        assertEquals(-1, d.update(-1, -1), "nothing highlighted");
        d.reset();
        assertEquals(-1, d.update(-1, 3), "new screen: starting highlight ignored again");
        assertTrue(!d.isKeyboardDriven(), "reset clears the keyboard flag");
    }

    private static void testKeyEdge() {
        AccessibilityReader.KeyEdge edge = new AccessibilityReader.KeyEdge();
        assertTrue(!edge.update(false), "key up");
        assertTrue(edge.update(true), "pressed: fires once");
        assertTrue(!edge.update(true), "held down: does not fire again");
        assertTrue(!edge.update(true), "still held");
        assertTrue(!edge.update(false), "released: does not fire");
        assertTrue(edge.update(true), "pressed again: fires again");
        VoiceoverConfig cfg = new VoiceoverConfig();
        assertEquals(65, cfg.getAccessibilityToggleKey(), "quick switch key defaults to F7 (65)");
        assertEquals(org.lwjgl.input.Keyboard.KEY_F7, cfg.getAccessibilityToggleKey(), "65 really is F7");
        cfg.setAccessibilityToggleKey(-5);
        assertEquals(0, cfg.getAccessibilityToggleKey(), "a negative key means no key");
        cfg.setAccessibilityToggleKey(66);
        assertEquals(66, cfg.getAccessibilityToggleKey(), "another key can be chosen");
    }

    private static void testEngineHealthParsing() {
        assertEquals(null, EngineHealth.parse(null), "no reply");
        assertEquals(null, EngineHealth.parse("<html>not a status page</html>"), "not a status reply");
        EngineHealth h = EngineHealth.parse("{\"status\":\"ok\",\"busy\":true,\"queue_depth\":3,\"design_in_progress\":true,\"design_voice_name\":\"Baikal \\\"Boss\\\" Daud\"}");
        assertTrue(h != null && h.busy && h.queueDepth == 3 && h.creatingVoice, "status fields read");
        assertEquals("Baikal \"Boss\" Daud", h.creatingVoiceName, "voice name with quotes read");
        EngineHealth quiet = EngineHealth.parse("{\"status\":\"ok\",\"busy\":false,\"queue_depth\":0,\"design_in_progress\":false,\"design_voice_name\":null}");
        assertTrue(quiet != null && !quiet.busy && quiet.queueDepth == 0 && !quiet.creatingVoice && quiet.creatingVoiceName == null, "idle engine read");
    }

    private static void testDescribeWait() {
        EngineHealth creating = new EngineHealth(true, 0, true, "Baikal Daud");
        EngineHealth busy = new EngineHealth(true, 2, false, null);
        EngineHealth idle = new EngineHealth(false, 0, false, null);
        assertEquals(null, EngineHealth.describeWait(500, null, null, "Kanta"), "a short wait keeps the normal text");
        assertEquals(null, EngineHealth.describeWait(5000, idle, null, "Kanta"), "waiting but not yet long: normal text");
        assertEquals("Creating voice for Baikal Daud... (first time only)", EngineHealth.describeWait(100, creating, null, "Kanta"), "the Voice Engine names the voice");
        assertEquals("Creating voice for Kanta... (first time only)", EngineHealth.describeWait(100, new EngineHealth(true, 0, true, null), null, "Kanta"), "falls back to the speaker");
        assertEquals("Creating voice for Sindrian Guard... (first time only)", EngineHealth.describeWait(100, null, "Sindrian Guard", "Kanta"), "told as soon as the line was sent");
        assertEquals("Creating voice for this voice... (first time only)", EngineHealth.describeWait(100, creating == null ? null : new EngineHealth(true, 0, true, null), null, null), "no name known");
        assertEquals("Voice Engine is busy...", EngineHealth.describeWait(9000, busy, null, "Kanta"), "long wait, nothing creating: busy");
        assertEquals("Voice Engine is busy...", EngineHealth.describeWait(9000, null, null, "Kanta"), "long wait, no status: busy");
        assertEquals("Creating voice for Kanta... (first time only)", EngineHealth.describeWait(9000, null, "Kanta", "Kanta"), "creating beats busy");
        assertEquals("Voice Engine is busy...", EngineHealth.describeWait(300, busy, null, "X", 100, 200), "short timings for tests");
        assertEquals(null, EngineHealth.describeWait(150, busy, null, "X", 100, 200), "between the two timings");
    }

    /** A fetcher whose first request never produces sound until it is cancelled; later requests stream normally. */
    private static class StallThenPlayFetcher implements VoicePlaybackEngine.AudioFetcher {
        final byte[] pcm;
        final AtomicInteger calls = new AtomicInteger();
        final java.util.concurrent.atomic.AtomicBoolean firstSawCancel = new java.util.concurrent.atomic.AtomicBoolean();
        volatile String newVoiceName = null;

        StallThenPlayFetcher(byte[] pcm) {
            this.pcm = pcm;
        }

        @Override
        public VoicePlaybackEngine.FetchResult fetch(SpeakRequest request, String url) {
            return new VoicePlaybackEngine.FetchResult(PcmAudioProcessor.wrapPcm16Wav(pcm, pcm.length, 24000, 1), false, false);
        }

        @Override
        public VoicePlaybackEngine.FetchResult fetchStreaming(SpeakRequest request, String url, StreamingPcm.Sink sink) {
            int n = calls.incrementAndGet();
            if (newVoiceName != null) {
                sink.onNewVoice(newVoiceName);
            }
            if (n == 1) {
                long end = System.currentTimeMillis() + 6000;
                while (System.currentTimeMillis() < end) {
                    if (sink.isCancelled()) {
                        firstSawCancel.set(true);
                        return new VoicePlaybackEngine.FetchResult(null, false, false, false, "cancelled");
                    }
                    try { Thread.sleep(10); } catch (InterruptedException ignored) {}
                }
                return new VoicePlaybackEngine.FetchResult(null, false, false, true, "timed out");
            }
            sink.onStart(24000, 1, false);
            sink.onPcm(pcm, 0, pcm.length);
            return new VoicePlaybackEngine.FetchResult(PcmAudioProcessor.wrapPcm16Wav(pcm, pcm.length, 24000, 1), false, false);
        }
    }

    private static VoicePlaybackEngine.AudioSinkFactory countingSink(AtomicInteger written) {
        return () -> new VoicePlaybackEngine.AudioSink() {
            @Override public void open(AudioFormat format) {}
            @Override public void write(byte[] data, int offset, int length) {
                written.addAndGet(length);
                try { Thread.sleep(2); } catch (InterruptedException ignored) {}
            }
            @Override public void flush() {}
            @Override public void close() {}
        };
    }

    private static void testRetryWhileGenerating() {
        byte[] pcm = pcmOf(0.6, 24000);
        StallThenPlayFetcher fetcher = new StallThenPlayFetcher(pcm);
        AtomicInteger written = new AtomicInteger();
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(), fetcher, countingSink(written));
        try {
            engine.enqueue(narr("A line that never gets any sound the first time."));
            assertTrue(waitFor(() -> engine.getStatus() == VoicePlaybackEngine.Status.GENERATING && fetcher.calls.get() == 1, 3000), "waiting for sound");
            assertEquals("Retry", VoiceoverMiniPlayer.playButtonLabel(engine.getStatus()), "the main button says Retry while waiting");
            assertTrue(engine.isWaitingForSound(), "the player knows it is waiting");
            engine.togglePlayPause(); // Retry
            assertTrue(waitFor(() -> written.get() > 0, 3000), "the same line plays after Retry");
            assertEquals(2, fetcher.calls.get(), "the line was asked for again");
            assertTrue(fetcher.firstSawCancel.get(), "the stuck attempt was dropped");
            assertTrue(waitFor(() -> engine.getStatus() == VoicePlaybackEngine.Status.IDLE, 4000), "finishes and goes idle");
            assertEquals("Play", VoiceoverMiniPlayer.playButtonLabel(engine.getStatus()), "back to Play when idle");
        } finally {
            engine.shutdown();
        }
    }

    private static void testWaitingStatusText() {
        byte[] pcm = pcmOf(0.3, 24000);
        StallThenPlayFetcher fetcher = new StallThenPlayFetcher(pcm);
        fetcher.newVoiceName = "Sindrian Guard";
        AtomicInteger written = new AtomicInteger();
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(), fetcher, countingSink(written));
        engine.setWaitTimings(40, 300, 30);
        engine.setHealthProbe(url -> new EngineHealth(true, 1, false, null));
        try {
            engine.enqueue(narr("First time this speaker is heard."));
            assertTrue(waitFor(() -> engine.getStatusLabel().startsWith("Creating voice for Sindrian Guard"), 3000), "new voice announced: " + engine.getStatusLabel());
            assertEquals("Creating voice for Sindrian Guard... (first time only)", engine.getStatusLabel(), "friendly wording");
            engine.stopAndClear();
        } finally {
            engine.shutdown();
        }
        // not a new voice: the player says the Voice Engine is busy after a longer wait
        StallThenPlayFetcher plain = new StallThenPlayFetcher(pcm);
        VoicePlaybackEngine busyEngine = new VoicePlaybackEngine(new VoiceoverConfig(), plain, countingSink(new AtomicInteger()));
        busyEngine.setWaitTimings(40, 300, 30);
        busyEngine.setHealthProbe(url -> new EngineHealth(true, 1, false, null));
        try {
            busyEngine.enqueue(narr("A slow line."));
            assertTrue(waitFor(() -> busyEngine.getStatusLabel().contains("busy"), 3000), "busy text appears: " + busyEngine.getStatusLabel());
            assertEquals("Voice Engine is busy...", busyEngine.getStatusLabel(), "busy wording");
            busyEngine.stopAndClear();
        } finally {
            busyEngine.shutdown();
        }
    }

    private static void testWorkerRecoversFromThrowable() {
        byte[] pcm = pcmOf(0.4, 24000);
        AtomicInteger sinks = new AtomicInteger();
        AtomicInteger written = new AtomicInteger();
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(), (req, url) ->
                new VoicePlaybackEngine.FetchResult(PcmAudioProcessor.wrapPcm16Wav(pcm, pcm.length, 24000, 1), false, false), () -> {
            if (sinks.incrementAndGet() == 1) {
                throw new IllegalStateException("sound device exploded");
            }
            return new VoicePlaybackEngine.AudioSink() {
                @Override public void open(AudioFormat format) {}
                @Override public void write(byte[] data, int offset, int length) { written.addAndGet(length); }
                @Override public void flush() {}
                @Override public void close() {}
            };
        });
        try {
            SpeakRequest first = narr("This line meets a broken sound device.");
            engine.enqueue(first);
            assertTrue(waitFor(() -> sinks.get() >= 1 && engine.getStatus() == VoicePlaybackEngine.Status.IDLE, 3000), "the player settles back to idle after the failure (" + engine.getStatus() + ")");
            assertEquals(first, engine.getLastFailedRequest(), "the failed line is remembered");
            assertEquals(0.0, engine.getDurationSeconds(), "no stale time is left on screen");
            engine.enqueue(narr("This next line must still be spoken."));
            assertTrue(waitFor(() -> written.get() > 0, 3000), "the worker is still alive and plays the next line");
        } finally {
            engine.shutdown();
        }
    }

    private static void testActiveStreamClearedOnNewLineAndStop() {
        byte[] pcm = pcmOf(3.0, 24000);
        StallThenPlayFetcher fetcher = new StallThenPlayFetcher(pcm) {
            @Override
            public VoicePlaybackEngine.FetchResult fetchStreaming(SpeakRequest request, String url, StreamingPcm.Sink sink) {
                if (request.getText().startsWith("BLOCK")) {
                    calls.incrementAndGet();
                    while (!sink.isCancelled()) {
                        try { Thread.sleep(10); } catch (InterruptedException ignored) {}
                    }
                    return new VoicePlaybackEngine.FetchResult(null, false, false, false, "cancelled");
                }
                calls.set(2); // always play normally
                sink.onStart(24000, 1, false);
                sink.onPcm(pcm, 0, pcm.length);
                return new VoicePlaybackEngine.FetchResult(PcmAudioProcessor.wrapPcm16Wav(pcm, pcm.length, 24000, 1), false, false);
            }
        };
        AtomicInteger written = new AtomicInteger();
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(), fetcher, countingSink(written));
        try {
            engine.enqueue(narr("A long first line that is playing."));
            assertTrue(waitFor(() -> written.get() > 0 && engine.getDurationSeconds() > 2.5, 3000), "first line playing with a length");
            // a new line that has no sound yet must not show the time of the old clip
            engine.speakImmediate(Collections.singletonList(narr("BLOCK this line never gets sound.")));
            assertTrue(waitFor(() -> engine.getStatus() == VoicePlaybackEngine.Status.GENERATING, 3000), "new line is waiting for sound");
            assertEquals(0.0, engine.getDurationSeconds(), "total time reset to 0:00 while waiting");
            assertEquals(0.0, engine.getElapsedSeconds(), "elapsed time reset to 0:00 while waiting");
            assertEquals(0.0f, engine.getProgressFraction(), "bar empty while waiting");
            // stopping also clears it
            engine.speakImmediate(Collections.singletonList(narr("Another long line that plays.")));
            assertTrue(waitFor(() -> engine.getDurationSeconds() > 2.5, 3000), "playing again");
            engine.stopAndClear();
            assertEquals(0.0, engine.getDurationSeconds(), "stop clears the total time");
            assertEquals(0.0, engine.getElapsedSeconds(), "stop clears the elapsed time");
            assertEquals(VoicePlaybackEngine.Status.IDLE, engine.getStatus(), "idle after stop");
        } finally {
            engine.shutdown();
        }
    }

    private static void testWaitingSweepAndButtonLabels() {
        assertEquals(0.0f, VoiceoverMiniPlayer.sweepPosition(0.0), "starts at the left end");
        assertEquals(0.5f, VoiceoverMiniPlayer.sweepPosition(VoiceoverMiniPlayer.WAIT_SWEEP_SECONDS / 4.0), "a quarter of the way through it is mid-bar");
        assertEquals(1.0f, VoiceoverMiniPlayer.sweepPosition(VoiceoverMiniPlayer.WAIT_SWEEP_SECONDS / 2.0), "half way through it is at the right end");
        assertEquals(0.5f, VoiceoverMiniPlayer.sweepPosition(VoiceoverMiniPlayer.WAIT_SWEEP_SECONDS * 0.75), "and comes back");
        assertEquals(0.0f, VoiceoverMiniPlayer.sweepPosition(VoiceoverMiniPlayer.WAIT_SWEEP_SECONDS), "full cycle is back at the left");
        for (double t = -5.0; t < 20.0; t += 0.137) {
            float p = VoiceoverMiniPlayer.sweepPosition(t);
            assertTrue(p >= 0f && p <= 1f, "always on the bar (t=" + t + ", p=" + p + ")");
        }
        assertTrue(VoiceoverMiniPlayer.WAIT_BLOCK_FRACTION > 0f && VoiceoverMiniPlayer.WAIT_BLOCK_FRACTION < 0.5f, "the moving block is a part of the bar");
        assertEquals("Pause", VoiceoverMiniPlayer.playButtonLabel(VoicePlaybackEngine.Status.PLAYING), "playing -> Pause");
        assertEquals("Retry", VoiceoverMiniPlayer.playButtonLabel(VoicePlaybackEngine.Status.GENERATING), "generating -> Retry");
        assertEquals("Play", VoiceoverMiniPlayer.playButtonLabel(VoicePlaybackEngine.Status.PAUSED), "paused -> Play");
        assertEquals("Play", VoiceoverMiniPlayer.playButtonLabel(VoicePlaybackEngine.Status.IDLE), "idle -> Play");
        assertEquals("Play", VoiceoverMiniPlayer.playButtonLabel(VoicePlaybackEngine.Status.OFFLINE), "offline -> Play");
    }

    private static void testGameFilesRegisterPreviewPlugin() throws Exception {
        String settings = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("data/config/settings.json")), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(settings.contains("\"plugins\""), "settings.json has a plugins section");
        assertTrue(settings.contains("com.makethefuture.voicesofthesector.MenuPreviewPlugin"), "main menu preview plugin is registered");
        String csv = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("data/config/LunaSettings.csv")), java.nio.charset.StandardCharsets.UTF_8);
        String row = null;
        for (String line : csv.split("\n")) {
            if (line.startsWith("voices_of_the_sector,accessibilityToggleKey,")) row = line;
        }
        assertTrue(row != null, "quick switch key row exists");
        assertTrue(row.contains(",Keycode,65,"), "it is a key setting defaulting to F7 (65)");
        assertTrue(row.trim().endsWith(",Accessibility"), "it is on the Accessibility tab");
        String lowerRow = row.toLowerCase();
        for (String bad : new String[]{"keycode id", "lwjgl", "keyboard.key", "hook", "listener", "polling", "sidecar"}) {
            assertTrue(!lowerRow.contains(bad), "no jargon in the key setting: " + bad);
        }
        String mod = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("mod_info.json")), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(mod.contains("\"version\": \"0.4.1\""), "mod_info.json is version 0.4.1");
    }

    /** Runs a call and returns how many milliseconds it took. */
    private static long millis(Runnable call) {
        long t0 = System.nanoTime();
        call.run();
        return (System.nanoTime() - t0) / 1_000_000L;
    }

    private static void testMainThreadCallsNeverBlock() {
        byte[] pcm = pcmOf(4.0, 24000);
        AtomicInteger abortsStarted = new AtomicInteger();
        // A fetcher whose "close the connection" action hangs for 5 seconds, like HttpURLConnection.disconnect() can.
        VoicePlaybackEngine.AudioFetcher hangingFetcher = new VoicePlaybackEngine.AudioFetcher() {
            @Override public VoicePlaybackEngine.FetchResult fetch(SpeakRequest request, String url) {
                return new VoicePlaybackEngine.FetchResult(PcmAudioProcessor.wrapPcm16Wav(pcm, pcm.length, 24000, 1), false, false);
            }
            @Override public VoicePlaybackEngine.FetchResult fetchStreaming(SpeakRequest request, String url, StreamingPcm.Sink sink) {
                sink.setAbortAction(() -> {
                    abortsStarted.incrementAndGet();
                    try { Thread.sleep(5000); } catch (InterruptedException ignored) {}
                });
                sink.onStart(24000, 1, false);
                int step = (pcm.length / 8 / 2) * 2;
                for (int off = 0; off < pcm.length; off += step) {
                    try { Thread.sleep(150); } catch (InterruptedException ignored) {}
                    if (sink.isCancelled()) {
                        return new VoicePlaybackEngine.FetchResult(null, false, false, false, "cancelled");
                    }
                    sink.onPcm(pcm, off, Math.min(step, pcm.length - off));
                }
                return new VoicePlaybackEngine.FetchResult(PcmAudioProcessor.wrapPcm16Wav(pcm, pcm.length, 24000, 1), false, false);
            }
        };
        // A sound device whose flush hangs for 3 seconds, like a stalled audio driver.
        AtomicInteger written = new AtomicInteger();
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(), hangingFetcher, () -> new VoicePlaybackEngine.AudioSink() {
            @Override public void open(AudioFormat format) {}
            @Override public void write(byte[] data, int offset, int length) {
                written.addAndGet(length);
                try { Thread.sleep(10); } catch (InterruptedException ignored) {}
            }
            @Override public void flush() { try { Thread.sleep(3000); } catch (InterruptedException ignored) {} }
            @Override public void close() {}
        });
        long limit = 400;
        try {
            engine.enqueueAll(java.util.Arrays.asList(narr("First line playing now."), narr("Second line prefetching."), narr("Third line waiting.")));
            assertTrue(waitFor(() -> written.get() > 0 && abortsStarted.get() >= 0, 3000), "first line is playing");
            try { Thread.sleep(300); } catch (InterruptedException ignored) {}

            long t1 = millis(engine::skip);
            assertTrue(t1 < limit, "skip() returns immediately (" + t1 + " ms)");
            engine.enqueueAll(java.util.Arrays.asList(narr("Another line."), narr("And another line.")));
            assertTrue(waitFor(() -> written.get() > 0, 3000), "playing again");
            try { Thread.sleep(300); } catch (InterruptedException ignored) {}

            long t2 = millis(engine::clearQueue);
            assertTrue(t2 < limit, "clearQueue() returns immediately (" + t2 + " ms)");
            long t3 = millis(() -> engine.speakImmediate(Collections.singletonList(narr("Option 1: Leave."))));
            assertTrue(t3 < limit, "speakImmediate() returns immediately (" + t3 + " ms)");
            try { Thread.sleep(300); } catch (InterruptedException ignored) {}
            long t4 = millis(engine::stopAndClear);
            assertTrue(t4 < limit, "stopAndClear() returns immediately (" + t4 + " ms)");
            engine.enqueue(narr("A line after the clear."));
            try { Thread.sleep(300); } catch (InterruptedException ignored) {}
            long t5 = millis(engine::stop);
            assertTrue(t5 < limit, "stop() returns immediately (" + t5 + " ms)");
            long t6 = millis(() -> { engine.getStatus(); engine.getQueueRemaining(); engine.getProgressFraction(); engine.getDisplayedRequest(); });
            assertTrue(t6 < limit, "status queries return immediately (" + t6 + " ms)");
            assertTrue(abortsStarted.get() >= 1, "the hanging abort actions did run, just off the caller's thread");
            // the lock is free again, so the next screen is accepted at once
            long t7 = millis(() -> engine.enqueue(narr("The next screen.")));
            assertTrue(t7 < limit, "enqueue() is not stuck behind the hanging actions (" + t7 + " ms)");
        } finally {
            engine.shutdown();
        }
    }

    // ------------------------------------------------------------------ foreground popups (Comm Directory, confirmations)

    private static HoverHitTest.Rect rc(float x, float y, float w, float h) {
        return new HoverHitTest.Rect(x, y, w, h);
    }

    /** One person's card as the game builds it: name, post, faction and a relationship bar with its own text. */
    private static ForegroundPopup.UiNode personCard(float x, float y, String name, String post, String faction) {
        ForegroundPopup.UiNode bar = ForegroundPopup.UiNode.panel(rc(x + 70, y + 2, 130, 19),
                ForegroundPopup.UiNode.label("FAVORABLE (10/100)", rc(x + 72, y + 2, 120, 12)));
        return ForegroundPopup.UiNode.panel(rc(x, y, 420, 64),
                ForegroundPopup.UiNode.panel(rc(x + 3, y + 3, 58, 58)),
                ForegroundPopup.UiNode.label(name, rc(x + 70, y + 44, 200, 14)),
                ForegroundPopup.UiNode.label(post, rc(x + 70, y + 30, 200, 12)),
                ForegroundPopup.UiNode.label(faction, rc(x + 70, y + 16, 200, 12)),
                bar);
    }

    private static ForegroundPopup.UiNode jangalaDirectory() {
        return ForegroundPopup.UiNode.panel(rc(200, 100, 800, 700),
                ForegroundPopup.UiNode.label("Comm Directory - Jangala", rc(220, 760, 300, 24)),
                ForegroundPopup.UiNode.label("  Organizational & aggregate listings", rc(220, 735, 300, 12)),
                ForegroundPopup.UiNode.label("  Personnel listings", rc(220, 700, 300, 12)),
                ForegroundPopup.UiNode.panel(rc(220, 160, 760, 530),
                        personCard(230, 600, "Lane Heka", "Base Commander", "Hegemony"),
                        personCard(230, 520, "Hesperus Charm", "Station Commander, Contact", "Hegemony"),
                        personCard(230, 440, "Abigail Cytherean", "Portmaster", "Hegemony")),
                ForegroundPopup.UiNode.button("Dismiss", true, rc(850, 110, 120, 30)));
    }

    private static ForegroundPopup.UiNode confirmWindow() {
        return ForegroundPopup.UiNode.panel(rc(500, 400, 600, 200),
                ForegroundPopup.UiNode.label("The Hegemony is not currently hostile, and you have been positively identified. "
                        + "Are you sure you want to engage in open hostilities?", rc(520, 500, 560, 80)),
                ForegroundPopup.UiNode.button("Yes", true, rc(520, 410, 120, 30)),
                ForegroundPopup.UiNode.button("Never mind", true, rc(960, 410, 120, 30)));
    }

    private static void testCommDirectoryReading() {
        List<ForegroundPopup.UiNode> candidates = new ArrayList<>();
        candidates.add(ForegroundPopup.UiNode.panel(rc(0, 0, 1920, 1080))); // the game's click catcher: nothing to read
        candidates.add(jangalaDirectory());
        ForegroundPopup.Popup p = ForegroundPopup.find(candidates, false);
        assertTrue(p != null, "the Comm Directory is found among the extra panels");
        assertEquals(ForegroundPopup.Kind.COMM_DIRECTORY, p.kind, "kind");
        assertEquals("Jangala", p.location, "the place name comes from the header 'Comm Directory - Jangala'");
        assertEquals(4, p.items.size(), "three people and the Dismiss button");
        assertEquals("Base Commander, Lane Heka", p.items.get(0).spoken, "post first, then the name");
        assertEquals("Station Commander, Hesperus Charm", p.items.get(1).spoken, "', Contact' tag is not spoken");
        assertEquals("Portmaster, Abigail Cytherean", p.items.get(2).spoken, "third person");
        assertEquals("Dismiss", p.items.get(3).spoken, "Dismiss button");
        for (ForegroundPopup.Item i : p.items) {
            assertTrue(!i.spoken.contains("FAVORABLE") && !i.spoken.contains("10/100"), "progress-bar text is skipped: " + i.spoken);
            assertTrue(!i.spoken.contains("Hegemony"), "the faction line is not read: " + i.spoken);
            assertTrue(!i.spoken.contains("listings"), "sub-headings are not people: " + i.spoken);
        }
        assertEquals("Comm Directory, Jangala. Base Commander, Lane Heka. Station Commander, Hesperus Charm. "
                + "Portmaster, Abigail Cytherean. Dismiss.", ForegroundPopup.announcement(p, true), "full announcement");
        assertEquals("Comm Directory, Jangala.", ForegroundPopup.announcement(p, false), "title only");
        assertEquals(ForegroundPopup.formatPerson("Station Commander", "Hesperus Charm"), "Station Commander, Hesperus Charm", "formatting");
        assertEquals("Hesperus Charm", ForegroundPopup.formatPerson("", "Hesperus Charm"), "no post: name only");
        assertEquals("Comm Directory.", ForegroundPopup.announcement(describeDir("Comm Directory"), true).split(" No one")[0], "no place name");
        assertEquals("Station Commander", ForegroundPopup.formatPost("Station Commander, Contact"), "contact tag removed");
    }

    private static ForegroundPopup.Popup describeDir(String header) {
        return ForegroundPopup.describe(ForegroundPopup.UiNode.panel(rc(0, 0, 100, 100),
                ForegroundPopup.UiNode.label(header, rc(0, 80, 90, 12)),
                ForegroundPopup.UiNode.button("Dismiss", true, rc(0, 0, 50, 20))), false);
    }

    private static void testCommDirectoryHover() {
        ForegroundPopup.Popup p = ForegroundPopup.find(List.of(jangalaDirectory()), false);
        List<HoverHitTest.Rect> rects = p.rects();
        List<String> lines = p.hoverLines();
        assertEquals(4, rects.size(), "one area per item");
        // Mouse over the second person's card, at 100%, 125% and 150% interface size
        for (float scale : new float[]{1f, 1.25f, 1.5f}) {
            int rawX = Math.round(300 * scale);
            int rawY = Math.round(550 * scale);
            int hit = HoverHitTest.firstHit(rects, rawX, rawY, scale);
            assertEquals(1, hit, "second card under the mouse at " + scale);
            assertEquals("Station Commander, Hesperus Charm", lines.get(hit), "hover line at " + scale);
            int dismiss = HoverHitTest.firstHit(rects, Math.round(900 * scale), Math.round(120 * scale), scale);
            assertEquals(3, dismiss, "Dismiss under the mouse at " + scale);
            assertEquals("Dismiss", lines.get(dismiss), "Dismiss is read as Dismiss");
            assertEquals(-1, HoverHitTest.firstHit(rects, Math.round(1500 * scale), Math.round(900 * scale), scale), "nothing outside");
        }
        // Keyboard highlight of a button
        ForegroundPopup.UiNode dir = jangalaDirectory();
        dir.children.set(4, ForegroundPopup.UiNode.highlightedButton("Dismiss", rc(850, 110, 120, 30)));
        assertEquals(3, ForegroundPopup.find(List.of(dir), false).highlightedIndex(), "highlighted button is reported");
    }

    private static void testConfirmationReading() {
        ForegroundPopup.Popup p = ForegroundPopup.find(List.of(confirmWindow()), true);
        assertTrue(p != null, "confirmation found");
        assertEquals(ForegroundPopup.Kind.CONFIRMATION, p.kind, "kind");
        assertEquals("The Hegemony is not currently hostile, and you have been positively identified. "
                + "Are you sure you want to engage in open hostilities?", p.message, "warning text");
        assertEquals(2, p.items.size(), "two buttons");
        assertEquals("Yes", p.items.get(0).spoken, "left button");
        assertEquals("Never mind", p.items.get(1).spoken, "right button");
        assertEquals(p.message, ForegroundPopup.announcement(p, false), "warning only when choices are off");
        assertEquals(p.message + " Your choices. Yes. Never mind.", ForegroundPopup.announcement(p, true), "warning and choices");
        assertEquals(List.of("Yes", "Never mind"), p.hoverLines(), "hover lines");
        assertEquals(0, HoverHitTest.firstHit(p.rects(), 550, 420, 1f), "Yes under the mouse");
        assertEquals(1, HoverHitTest.firstHit(p.rects(), Math.round(1000 * 1.5f), Math.round(420 * 1.5f), 1.5f), "Never mind under the mouse at 150%");
        // A window the game does not call a confirmation but that has confirm/cancel style buttons is still in front
        ForegroundPopup.Popup other = ForegroundPopup.find(List.of(confirmWindow()), false);
        assertEquals(ForegroundPopup.Kind.OTHER, other.kind, "other pick-and-confirm window");
        assertEquals("", ForegroundPopup.announcement(describeOther(), false).isEmpty() ? "" : "", "no crash on odd windows");
    }

    private static ForegroundPopup.Popup describeOther() {
        return ForegroundPopup.describe(null, false);
    }

    private static void testForegroundPopupDetectionIsCareful() {
        // Panels that are not windows (fleet info, plain text, a lone label) must never hide the real choices
        ForegroundPopup.UiNode fleetInfo = ForegroundPopup.UiNode.panel(rc(0, 0, 400, 400),
                ForegroundPopup.UiNode.label("Your fleet", rc(0, 380, 100, 12)),
                ForegroundPopup.UiNode.label("Their fleet", rc(200, 380, 100, 12)));
        ForegroundPopup.UiNode hint = ForegroundPopup.UiNode.panel(rc(0, 0, 400, 40),
                ForegroundPopup.UiNode.label("Tip", rc(0, 0, 40, 12)),
                ForegroundPopup.UiNode.button("Settings", true, rc(50, 0, 60, 20)));
        assertEquals(null, ForegroundPopup.find(List.of(fleetInfo, hint), false), "no window in front");
        assertEquals(null, ForegroundPopup.find(new ArrayList<>(), false), "empty list");
        assertEquals(null, ForegroundPopup.find(null, false), "null list");
        // The window in front wins when several are open
        ForegroundPopup.Popup p = ForegroundPopup.find(List.of(jangalaDirectory(), confirmWindow()), true);
        assertEquals(ForegroundPopup.Kind.CONFIRMATION, p.kind, "the last (frontmost) window is read");
        // Comm Directory recognised in any letter case and with an en dash
        assertEquals("Port Tse", ForegroundPopup.describe(ForegroundPopup.UiNode.panel(rc(0, 0, 10, 10),
                ForegroundPopup.UiNode.label("COMM DIRECTORY \u2013 Port Tse", rc(0, 0, 10, 10)),
                ForegroundPopup.UiNode.button("Dismiss", true, rc(0, 0, 10, 10))), false).location, "place with en dash");
        // A card with a single line is not a person
        ForegroundPopup.UiNode odd = ForegroundPopup.UiNode.panel(rc(0, 0, 500, 500),
                ForegroundPopup.UiNode.label("Comm Directory - Culann", rc(0, 480, 100, 12)),
                ForegroundPopup.UiNode.panel(rc(0, 300, 400, 64), ForegroundPopup.UiNode.label("Lonely line", rc(0, 300, 100, 12))));
        assertEquals("Comm Directory, Culann. No one is listed.", ForegroundPopup.announcement(ForegroundPopup.describe(odd, false), true), "empty directory");
    }

    private static void testPopupGateSuppressesBackgroundChoices() {
        ForegroundPopup.Gate gate = new ForegroundPopup.Gate();
        ForegroundPopup.Popup dir = ForegroundPopup.find(List.of(jangalaDirectory()), false);
        ForegroundPopup.Popup confirm = ForegroundPopup.find(List.of(confirmWindow()), true);
        String choices = "Open the comm directory+|Leave+|";
        assertEquals(ForegroundPopup.Change.NONE, gate.update(null, choices), "nothing open");
        assertTrue(!gate.isOpen(), "closed at the start");
        assertEquals(ForegroundPopup.Change.OPENED, gate.update(dir, choices), "Comm Directory opens");
        assertTrue(gate.isOpen(), "open: the dimmed choices behind it are not read");
        assertEquals(ForegroundPopup.Change.NONE, gate.update(dir, choices), "same window, same frame after frame");
        assertEquals(ForegroundPopup.Change.CHANGED, gate.update(confirm, choices), "another window replaces it");
        assertEquals(ForegroundPopup.Change.CLOSED, gate.update(null, choices), "closed");
        assertTrue(gate.choicesUnchanged(choices), "same choices behind it: nothing to read again");
        assertTrue(!gate.choicesUnchanged("Next page+|"), "a different screen behind it is read");
        assertTrue(!gate.isOpen(), "gate closed again");
        // Reading the choices behind the window is held back while it is open and resumes cleanly with the same announcer
        AccessibilityReader.ChoiceAnnouncer announcer = new AccessibilityReader.ChoiceAnnouncer();
        assertTrue(!announcer.update(choices, false, 0.1f), "first sight");
        assertTrue(announcer.update(choices, false, 1f), "read once");
        gate.update(dir, choices); // popup open: the watcher does not call announcer.update at all
        gate.update(null, choices);
        assertTrue(!announcer.update(choices, false, 5f), "not read again after the window closes");
        // After reset (dialog closed) a re-opened window is announced again
        gate.update(dir, choices);
        gate.reset();
        assertEquals(ForegroundPopup.Change.OPENED, gate.update(dir, choices), "announced again after a reset");
        // Window text changes are noticed through the signature
        assertTrue(!dir.signature().equals(confirm.signature()), "different windows differ");
    }

    private static void testModeToggleVisibleMessage() {
        assertEquals("Vision Impaired Mode: ON", AccessibilityReader.formatModeToggleMessage(true), "on-screen message when switched on");
        assertEquals("Vision Impaired Mode: OFF", AccessibilityReader.formatModeToggleMessage(false), "on-screen message when switched off");
        assertEquals("Vision Impaired Mode on", AccessibilityReader.formatModeToggle(true), "spoken text unchanged");
        assertEquals("Vision Impaired Mode off", AccessibilityReader.formatModeToggle(false), "spoken text unchanged");
        assertTrue(VoiceoverMiniPlayer.NOTICE_SECONDS >= 2f && VoiceoverMiniPlayer.NOTICE_SECONDS <= 3f, "status line shown for about 2.5 seconds");
        SpeakRequest hint = narr("Option 1: Leave.").asInterfaceLine();
        assertTrue(hint.isInterfaceLine() && !narr("A line of the story.").isInterfaceLine(), "menu hints are marked");
    }

    // ------------------------------------------------------------------ replay history

    private static SpeakRequest line(String speaker, boolean narrator, String text) {
        return new SpeakRequest(text, narrator ? "narrator_default" : "npc_" + speaker, "neutral", narrator,
                narrator ? SpeakerInfo.NARRATOR : new SpeakerInfo("p_" + speaker, speaker, "independent", "official", "male", "", "", false, "", ""));
    }

    private static void testReplayHistoryList() {
        ReplayHistory h = new ReplayHistory();
        assertEquals(0, h.size(), "empty at the start");
        assertEquals(null, h.get(0), "no line yet");
        for (int i = 1; i <= 12; i++) {
            h.add(narr("Line number " + i + "."));
        }
        assertEquals(ReplayHistory.MAX_LINES, h.size(), "capped at 10 lines");
        assertEquals(10, ReplayHistory.MAX_LINES, "ten");
        List<SpeakRequest> snap = h.snapshot();
        assertEquals("Line number 12.", snap.get(0).getText(), "newest first");
        assertEquals("Line number 3.", snap.get(9).getText(), "oldest kept is line 3; lines 1 and 2 dropped");
        // The same line twice in a row (a replay) is listed once
        h.add(narr("Line number 12."));
        assertEquals(10, h.size(), "back-to-back duplicate ignored");
        assertEquals("Line number 12.", h.get(0).getText(), "still newest");
        assertEquals("Line number 11.", h.get(1).getText(), "nothing shifted");
        // The same text from a different voice is a different line
        h.add(new SpeakRequest("Line number 12.", "npc_other", "neutral", false, SpeakerInfo.NARRATOR));
        assertEquals("Line number 12.", h.get(0).getText(), "different voice is listed");
        assertEquals(10, h.size(), "cap holds");
        // An older line comes back later: listed again at the top (not consecutive)
        h.add(narr("Line number 5."));
        assertEquals("Line number 5.", h.get(0).getText(), "old line spoken again goes on top");
        h.add(null);
        h.add(narr("   "));
        assertEquals(10, h.size(), "empty lines are never listed");
        assertEquals(null, h.get(10), "out of range");
        assertEquals(null, h.get(-1), "negative index");
        h.clear();
        assertEquals(0, h.size(), "cleared");
    }

    private static void testReplayHistoryRows() {
        SpeakRequest n = narr("Your fleet approaches Jangala, a Hegemony-controlled station orbiting a gas giant.");
        String row = ReplayHistory.formatRow(n, 40);
        assertTrue(row.startsWith("Narrator: Your fleet approaches Jangala"), "speaker then snippet: " + row);
        assertTrue(row.endsWith("..."), "long lines are shortened: " + row);
        assertTrue(row.length() <= "Narrator: ".length() + 40, "short enough for one line: " + row.length());
        assertEquals("Narrator: Welcome aboard.", ReplayHistory.formatRow(narr("Welcome   aboard."), 40), "short line kept, spaces tidied");
        assertEquals("", ReplayHistory.formatRow(null, 40), "no line, no row");
        SpeakRequest npc = new SpeakRequest("Hold position, spacer.", "npc_x", "neutral", false, new SpeakerInfo("heka", "Lane Heka", "hegemony", "official", "male", "", "", false, "", ""));
        assertTrue(ReplayHistory.formatRow(npc, 40).startsWith("Lane Heka: Hold position"), "named speaker");
    }

    private static void testEngineReplayHistory() {
        byte[] wav = makeTestWav(0.3, 24000);
        AtomicInteger fetches = new AtomicInteger();
        AtomicInteger opens = new AtomicInteger();
        AtomicInteger closes = new AtomicInteger();
        List<String> played = Collections.synchronizedList(new ArrayList<>());
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(),
                (req, url) -> { fetches.incrementAndGet(); played.add(req.getText()); return new VoicePlaybackEngine.FetchResult(wav, false, false); },
                () -> pacedSink(opens, closes, 5), new IgnoreList(null, Runnable::run));
        try {
            for (int i = 1; i <= 12; i++) {
                engine.enqueue(narr("Spoken line " + i + "."));
            }
            assertTrue(waitFor(() -> closes.get() >= 12, 15000), "all twelve lines played");
            List<SpeakRequest> hist = engine.getReplayHistory();
            assertEquals(10, hist.size(), "engine keeps the last 10");
            assertEquals("Spoken line 12.", hist.get(0).getText(), "newest first");
            assertEquals("Spoken line 3.", hist.get(9).getText(), "oldest kept");

            // Menu hints are not story lines
            engine.speakImmediate(List.of(narr("Your choices. Option 1: Leave.").asInterfaceLine()));
            assertTrue(waitFor(() -> closes.get() >= 13, 5000), "hint played");
            assertEquals("Spoken line 12.", engine.getReplayHistory().get(0).getText(), "hints are not listed");

            // Replay an older line: it plays now, from the cache, and the list is unchanged
            int fetchesBefore = fetches.get();
            int closesBefore = closes.get();
            assertTrue(engine.replayHistoryItem(4), "line accepted");
            assertTrue(waitFor(() -> closes.get() > closesBefore, 5000), "chosen line played");
            assertTrue(played.size() >= 12, "all lines fetched once");
            assertEquals("Spoken line 8.", engine.getDisplayedRequest().getText(), "the chosen line is the one shown (index 4 = line 8)");
            assertEquals(fetchesBefore, fetches.get(), "replayed from the cache, no new request");
            List<SpeakRequest> after = engine.getReplayHistory();
            assertEquals("Spoken line 12.", after.get(0).getText(), "list order unchanged after a replay");
            assertEquals(10, after.size(), "still 10");
            assertTrue(!engine.replayHistoryItem(99) && !engine.replayHistoryItem(-1), "no such line");

            // Replaying the current line again (Replay button) never lists it twice
            engine.replay();
            assertTrue(waitFor(() -> closes.get() > closesBefore + 1, 5000), "Replay plays again");
            long eights = engine.getReplayHistory().stream().filter(r -> r.getText().equals("Spoken line 8.")).count();
            assertEquals(1L, eights, "line 8 appears once");

            // A line picked from the list interrupts what is playing
            engine.enqueue(narr("A very long second line that is still playing."));
            engine.replayHistoryItem(0);
            assertTrue(waitFor(() -> engine.getDisplayedRequest() != null && engine.getDisplayedRequest().getText().equals("A very long second line that is still playing.")
                    || engine.getDisplayedRequest().getText().equals("Spoken line 12."), 5000), "interrupted");
        } finally {
            engine.shutdown();
        }
    }

    private static void testMiniPlayerBarFitsAtEveryScale() {
        // Every button (now including the Replay arrow) must fit inside the bar, with and without Choices
        for (boolean withChoices : new boolean[]{false, true}) {
            float bar = withChoices ? VoiceoverMiniPlayer.BAR_WIDTH_WITH_CHOICES : VoiceoverMiniPlayer.BAR_WIDTH;
            float need = VoiceoverMiniPlayer.requiredWidth(withChoices);
            assertTrue(need <= bar, "buttons fit: needs " + need + ", bar is " + bar + " (choices=" + withChoices + ")");
            assertTrue(bar - need <= 40f, "no big empty gap at the right end: " + (bar - need));
        }
        assertTrue(VoiceoverMiniPlayer.BAR_WIDTH_WITH_CHOICES > VoiceoverMiniPlayer.BAR_WIDTH, "Choices bar is wider");
        // The bar sits 8 units from the left at the very least; it must end inside the screen at 100%, 125%, 150%
        int[] screens = {1366, 1600, 1920, 2560};
        for (int px : screens) {
            for (float scale : new float[]{1f, 1.25f, 1.5f}) {
                float units = px / scale;
                assertTrue(8f + VoiceoverMiniPlayer.BAR_WIDTH_WITH_CHOICES <= units,
                        "bar fits a " + px + " px wide screen at " + Math.round(scale * 100) + "%: " + units);
            }
        }
    }

    // ------------------------------------------------------------------ v0.4.0 tests

    private static void testV040SettingsAndDefaults() throws Exception {
        java.util.List<String> lines = java.nio.file.Files.readAllLines(java.nio.file.Paths.get("data/config/LunaSettings.csv"));
        String all = String.join("\n", lines);
        assertTrue(all.contains("voices_of_the_sector,lowerMusicWhileSpeaking,Lower Music While Speaking,Boolean,true,"), "Lower Music While Speaking: on by default");
        assertTrue(all.contains("voices_of_the_sector,shipRadioEffect,Ship Radio Effect,Boolean,true,"), "Ship Radio Effect: on by default");
        assertTrue(all.contains("voices_of_the_sector,voiceQuality,Voice Quality,Radio,Quality (1.7B),\"Quality (1.7B), Fast / Low VRAM (0.6B)\""), "Voice Quality: Quality by default, two choices");
        for (String line : lines) {
            if (line.startsWith("voices_of_the_sector,lowerMusicWhileSpeaking,")) assertTrue(line.trim().endsWith(",General"), "Lower Music on the General tab");
            if (line.startsWith("voices_of_the_sector,voiceQuality,") || line.startsWith("voices_of_the_sector,shipRadioEffect,")) {
                assertTrue(line.trim().endsWith(",Voices"), "Voice Quality / Ship Radio Effect on the Voices tab");
            }
        }
        VoiceoverConfig c = new VoiceoverConfig();
        assertTrue(c.isLowerMusicWhileSpeaking(), "music lowering on by default");
        assertTrue(c.isShipRadioEffect(), "radio effect on by default");
        assertEquals("Quality (1.7B)", c.getVoiceQuality(), "Quality by default");
        assertEquals("1.7b", c.getModelSize(), "Quality = 1.7b");
        c.setVoiceQuality("Fast / Low VRAM (0.6B)");
        assertEquals("0.6b", c.getModelSize(), "Fast = 0.6b");
        c.setVoiceQuality(null);
        assertEquals("1.7b", c.getModelSize(), "empty choice goes back to Quality");
        c.setLowerMusicWhileSpeaking(false);
        c.setShipRadioEffect(false);
        assertTrue(!c.isLowerMusicWhileSpeaking() && !c.isShipRadioEffect(), "both can be switched off");
        String build = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("tools/build.sh")), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(build.contains("VERSION=\"" + "$" + "{1:-0.4.1}\""), "build.sh defaults to 0.4.1");
        assertTrue(build.contains("sidecar/radio_fx.py") && build.contains("sidecar/bundled_voice_refs") && build.contains("THIRD_PARTY_NOTICES.md"),
                "build.sh packs the radio sound, ready-made voices and notices");
    }

    private static void testRadioEffectGate() {
        assertTrue(RadioEffectGate.shouldApply(true, false, false, false, true), "character on a ship hail: radio");
        assertTrue(!RadioEffectGate.shouldApply(true, false, true, false, true), "Narrator: never radio");
        assertTrue(!RadioEffectGate.shouldApply(true, true, false, false, true), "Vision Impaired Mode: never radio");
        assertTrue(!RadioEffectGate.shouldApply(true, false, false, false, false), "face-to-face talk (bar): no radio");
        assertTrue(!RadioEffectGate.shouldApply(false, false, false, false, true), "setting off: no radio");
        assertTrue(!RadioEffectGate.shouldApply(true, false, false, true, true), "menu hint: no radio");

        RadioEffectGate.ConversationLink link = new RadioEffectGate.ConversationLink();
        assertEquals(RadioEffectGate.Link.UNKNOWN, link.getLink(), "starts unknown");
        assertTrue(link.update(true, List.of("Open fire")), "talking to a fleet is a ship hail");
        link.reset();
        assertTrue(!link.update(false, List.of("Open the comm directory", "Cut the comm link")) == false, "comm link choice: comm transmission");
        assertEquals(RadioEffectGate.Link.REMOTE, link.getLink(), "remote");
        assertTrue(link.update(false, List.of("Tell me more")), "later screens keep the comm sound");
        link.reset();
        assertTrue(!link.update(false, List.of("Talk to the bartender", "Return to the bar")), "bar choices: face to face");
        assertTrue(!link.update(false, List.of("Cut the comm link")), "a face-to-face talk stays face to face");
        link.reset();
        assertTrue(!link.update(false, List.of("Leave")), "nothing tells us: no radio");
        assertEquals(RadioEffectGate.Link.IN_PERSON, RadioEffectGate.ConversationLink.classifyOptions(List.of("Go back to the bar")), "back to the bar");
        assertEquals(RadioEffectGate.Link.REMOTE, RadioEffectGate.ConversationLink.classifyOptions(List.of("End the comm link.")), "end the comm link");

        SpeakRequest plain = new SpeakRequest("Hold position.", "npc_x", "neutral", false, SpeakerInfo.NARRATOR);
        String key = plain.cacheKey();
        assertTrue(!plain.toJson().contains("radio_effect"), "no radio field when off");
        plain.withRadioEffect(true);
        assertTrue(plain.isRadioEffect() && plain.toJson().contains("\"radio_effect\":true"), "radio asked for in the request");
        assertTrue(!key.equals(plain.cacheKey()), "radio version is saved separately");
        plain.withRadioEffect(false);
        assertEquals(key, plain.cacheKey(), "back to the plain sound");
    }

    private static void testMusicDucking() {
        assertEquals(0.9f, MusicDucking.DUCKED_MUSIC_LEVEL, "music suppression strength 0.9 (lowers volume to ~32%)");
        assertTrue(MusicDucking.shouldLowerMusic(true, true, true, false, false), "voice heard: lower");
        assertTrue(!MusicDucking.shouldLowerMusic(false, true, true, false, false), "setting off");
        assertTrue(!MusicDucking.shouldLowerMusic(true, false, true, false, false), "voices off");
        assertTrue(!MusicDucking.shouldLowerMusic(true, true, false, false, false), "nothing playing");
        assertTrue(!MusicDucking.shouldLowerMusic(true, true, true, true, false), "paused");
        assertTrue(!MusicDucking.shouldLowerMusic(true, true, true, false, true), "muted");
    }

    private static void testQuietForThisDialog() {
        byte[] wav = makeTestWav(1.5, 24000);
        AtomicInteger closes = new AtomicInteger();
        AtomicInteger opens = new AtomicInteger();
        VoicePlaybackEngine engine = new VoicePlaybackEngine(new VoiceoverConfig(),
                (req, url) -> new VoicePlaybackEngine.FetchResult(wav, false, false),
                () -> pacedSink(opens, closes, 5), new IgnoreList(null, Runnable::run));
        try {
            assertTrue(!engine.isQuietForDialog(), "not quiet at the start");
            assertTrue(!engine.isAudiblyPlaying(), "nothing playing yet");
            engine.enqueue(narr("A long line that is playing when Quiet is chosen."));
            assertTrue(waitFor(engine::isAudiblyPlaying, 5000), "line is being heard");
            engine.quietForThisDialog();
            assertTrue(engine.isQuietForDialog(), "quiet now");
            assertTrue(waitFor(() -> !engine.isAudiblyPlaying(), 3000), "Quiet stops what is playing");
            Thread.sleep(200); // let the stopped line's sound finish closing
            int closesAfterQuiet = closes.get();
            engine.enqueue(narr("This line must not be spoken."));
            engine.enqueueAll(List.of(narr("Nor this one.")));
            engine.speakImmediate(List.of(narr("Nor a hint.").asInterfaceLine()));
            Thread.sleep(600);
            assertEquals(closesAfterQuiet, closes.get(), "nothing new is spoken while quiet");

            engine.endDialogQuiet();
            assertTrue(!engine.isQuietForDialog(), "conversation over: voices allowed again");
            engine.enqueue(narr("The next conversation is spoken normally."));
            assertTrue(waitFor(() -> closes.get() > closesAfterQuiet, 8000), "next conversation is spoken");
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        } finally {
            engine.shutdown();
        }
    }

    private static HintPopupReader.Node hintScreen(boolean checked, Object popupId) {
        HintPopupReader.Node screen = new HintPopupReader.Node(HintPopupReader.Type.PANEL, "", false, new Object(), 0f);
        HintPopupReader.Node other = new HintPopupReader.Node(HintPopupReader.Type.LABEL, "Some campaign text", false, new Object(), 500f);
        screen.children.add(other);
        HintPopupReader.Node popup = new HintPopupReader.Node(HintPopupReader.Type.PANEL, "", false, popupId, 300f);
        HintPopupReader.Node inner = new HintPopupReader.Node(HintPopupReader.Type.PANEL, "", false, popupId, 300f);
        inner.children.add(new HintPopupReader.Node(HintPopupReader.Type.LABEL, "You can hold Shift to move the camera.", false, new Object(), 400f));
        inner.children.add(new HintPopupReader.Node(HintPopupReader.Type.CHECKBOX, "Don't show this again", checked, new Object(), 320f));
        inner.children.add(new HintPopupReader.Node(HintPopupReader.Type.BUTTON, "Dismiss", false, new Object(), 320f));
        popup.children.add(inner);
        screen.children.add(popup);
        return screen;
    }

    private static void testHintPopupReader() {
        assertTrue(HintPopupReader.isDontShowAgain("Don't show this again"), "plain apostrophe");
        assertTrue(HintPopupReader.isDontShowAgain("Don\u2019t show this again"), "curly apostrophe");
        assertTrue(!HintPopupReader.isDontShowAgain("Dismiss"), "other buttons are not the tick box");

        HintPopupReader.Hint off = HintPopupReader.find(hintScreen(false, new Object()));
        assertTrue(off != null, "popup found");
        assertEquals("You can hold Shift to move the camera.", off.spokenText(), "unticked: just the hint text");
        HintPopupReader.Hint on = HintPopupReader.find(hintScreen(true, new Object()));
        assertEquals("You can hold Shift to move the camera. This hint won't be shown again in the future.", on.spokenText(),
                "ticked: adds the note");
        assertTrue(!on.spokenText().toLowerCase().contains("dismiss") && !on.spokenText().contains("campaign text"), "only the popup's text");

        HintPopupReader.Node empty = new HintPopupReader.Node(HintPopupReader.Type.PANEL, "", false, new Object(), 0f);
        empty.children.add(new HintPopupReader.Node(HintPopupReader.Type.LABEL, "No popup here", false, new Object(), 1f));
        assertEquals(null, HintPopupReader.find(empty), "no tick box, no hint popup");
        assertEquals(null, HintPopupReader.find(null), "nothing on screen");

        Object id = new Object();
        HintPopupReader.Once once = new HintPopupReader.Once();
        assertTrue(once.update(HintPopupReader.find(hintScreen(false, id))) != null, "first sight: read");
        assertEquals(null, once.update(HintPopupReader.find(hintScreen(true, id))), "same popup: not read again");
        assertTrue(once.update(HintPopupReader.find(hintScreen(false, new Object()))) != null, "a new popup is read");
        assertEquals(null, once.update(null), "popup closed");
        assertTrue(once.update(HintPopupReader.find(hintScreen(false, id))) != null, "shown again later: read again");
    }

    private static void testVoiceQualitySync() {
        List<String> sent = Collections.synchronizedList(new ArrayList<>());
        VoiceQualitySync sync = new VoiceQualitySync((url, size) -> { sent.add(url + " " + size); return true; });
        assertTrue(sync.sendNow("http://127.0.0.1:18421/", "0.6b"), "sent");
        assertEquals("http://127.0.0.1:18421 0.6b", sent.get(0), "address tidied, Fast sent");
        assertEquals("{\"model_size\":\"1.7b\"}", VoiceQualitySync.payload("Quality (1.7B)"), "unknown names use Quality");
        assertEquals("{\"model_size\":\"0.6b\"}", VoiceQualitySync.payload("0.6b"), "Fast payload");

        VoiceQualitySync bg = new VoiceQualitySync((url, size) -> { sent.add("bg " + size); return true; });
        bg.poll("http://127.0.0.1:18421", "1.7b");
        assertTrue(waitFor(() -> "1.7b".equals(bg.getSentSize()), 3000), "startup: Quality sent");
        bg.poll("http://127.0.0.1:18421", "0.6b");
        assertTrue(waitFor(() -> "0.6b".equals(bg.getSentSize()), 3000), "changed: Fast sent");
        int n = sent.size();
        for (int i = 0; i < 20; i++) bg.poll("http://127.0.0.1:18421", "0.6b");
        try { Thread.sleep(200); } catch (InterruptedException ignored) {}
        assertEquals(n, sent.size(), "unchanged choice is not sent again");
    }

    private static void testMiniPlayerQuietRowKeepsBarFit() {
        assertEquals("Quiet for This Dialog", VoiceoverMiniPlayer.QUIET_DIALOG_LABEL, "plain label");
        for (boolean withChoices : new boolean[]{false, true}) {
            float bar = withChoices ? VoiceoverMiniPlayer.BAR_WIDTH_WITH_CHOICES : VoiceoverMiniPlayer.BAR_WIDTH;
            assertTrue(VoiceoverMiniPlayer.requiredWidth(withChoices) <= bar, "bar width unchanged and fits (choices=" + withChoices + ")");
        }
        assertEquals(824f, VoiceoverMiniPlayer.BAR_WIDTH, "bar width unchanged");
        assertEquals(892f, VoiceoverMiniPlayer.BAR_WIDTH_WITH_CHOICES, "Choices bar width unchanged");
        for (float scale : new float[]{1f, 1.25f, 1.5f}) {
            float units = 1366f / scale;
            assertTrue(8f + VoiceoverMiniPlayer.BAR_WIDTH_WITH_CHOICES <= units, "fits 1366 px at " + Math.round(scale * 100) + "%");
        }
        String src;
        try {
            src = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("src/com/makethefuture/voicesofthesector/VoiceoverMiniPlayer.java")), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        int quiet = src.indexOf("tt.addButton(QUIET_DIALOG_LABEL");
        int header = src.indexOf("hl.getPosition().inTL(8f, POP_PAD + quietTop");
        assertTrue(quiet > 0 && header > 0, "Quiet for This Dialog is in the Ignore list dropdown");
        assertTrue(src.contains("quiet.getPosition().inTL(4f, POP_PAD);"), "it is drawn at the very top of that dropdown");
        assertTrue(src.contains("float quietTop = QUIET_ROW_H + 4f;"), "the ignored lines are moved below it");
        assertTrue(src.contains("engine.quietForThisDialog();"), "choosing it quiets the dialog");
    }
}
