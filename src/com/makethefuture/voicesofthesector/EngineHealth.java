package com.makethefuture.voicesofthesector;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the Voice Engine says it is doing right now (from its /health page), and the wording the mini player shows
 * while a line is still being prepared. Pure Java apart from the small web request, so it is fully unit-testable.
 */
final class EngineHealth {

    /** How long a line may wait for its first sound before the player is told what is going on. */
    static final long FIRST_AUDIO_WATCHDOG_MS = 2500L;
    /** After this long without sound the player is told the Voice Engine is busy. */
    static final long BUSY_AFTER_MS = 8000L;
    /** How often the Voice Engine is asked for its status while a line is waiting. */
    static final long PROBE_INTERVAL_MS = 1500L;

    private static final Pattern BUSY = Pattern.compile("\"busy\"\\s*:\\s*(true|false)");
    private static final Pattern QUEUE = Pattern.compile("\"queue_depth\"\\s*:\\s*(\\d+)");
    private static final Pattern DESIGN = Pattern.compile("\"design_in_progress\"\\s*:\\s*(true|false)");
    private static final Pattern DESIGN_NAME = Pattern.compile("\"design_voice_name\"\\s*:\\s*(?:null|\"((?:[^\"\\\\]|\\\\.)*)\")");

    final boolean busy;
    final int queueDepth;
    final boolean creatingVoice;
    final String creatingVoiceName;

    EngineHealth(boolean busy, int queueDepth, boolean creatingVoice, String creatingVoiceName) {
        this.busy = busy;
        this.queueDepth = queueDepth;
        this.creatingVoice = creatingVoice;
        this.creatingVoiceName = creatingVoiceName == null || creatingVoiceName.trim().isEmpty() ? null : creatingVoiceName.trim();
    }

    /** Reads the few status fields we need out of the /health reply. Returns null when it is not a status reply. */
    static EngineHealth parse(String json) {
        if (json == null || !json.contains("\"status\"")) {
            return null;
        }
        boolean busy = flag(BUSY, json);
        int depth = 0;
        Matcher q = QUEUE.matcher(json);
        if (q.find()) {
            try {
                depth = Integer.parseInt(q.group(1));
            } catch (NumberFormatException ignored) {
                depth = 0;
            }
        }
        boolean design = flag(DESIGN, json);
        String name = null;
        Matcher n = DESIGN_NAME.matcher(json);
        if (n.find() && n.group(1) != null) {
            name = n.group(1).replace("\\\"", "\"").replace("\\\\", "\\");
        }
        return new EngineHealth(busy, depth, design, name);
    }

    private static boolean flag(Pattern p, String json) {
        Matcher m = p.matcher(json);
        return m.find() && "true".equals(m.group(1));
    }

    /**
     * The text for the mini player while a line has not produced sound yet, or null to keep the normal
     * "Generating..." text.
     *
     * @param waitedMs     how long this line has been waiting for its first sound
     * @param health       the latest Voice Engine status (null when unknown)
     * @param newVoiceName the Voice Engine said right away that this line needs a brand-new voice (null when not)
     * @param speakerName  who is speaking, used when the Voice Engine did not say whose voice it is creating
     */
    static String describeWait(long waitedMs, EngineHealth health, String newVoiceName, String speakerName) {
        return describeWait(waitedMs, health, newVoiceName, speakerName, FIRST_AUDIO_WATCHDOG_MS, BUSY_AFTER_MS);
    }

    /** Same as above with the waiting times given (tests use short ones). */
    static String describeWait(long waitedMs, EngineHealth health, String newVoiceName, String speakerName,
                               long watchdogMs, long busyAfterMs) {
        boolean creating = false;
        String who = null;
        if (health != null && health.creatingVoice) {
            creating = true; // the Voice Engine itself says it is creating a voice right now
            who = firstNonEmpty(health.creatingVoiceName, newVoiceName, speakerName);
        } else if (newVoiceName != null) {
            creating = true; // the Voice Engine said, as soon as the line was sent, that this voice is brand new
            who = firstNonEmpty(newVoiceName, speakerName);
        }
        if (creating) {
            return "Creating voice for " + (who == null ? "this voice" : who) + "... (first time only)";
        }
        if (waitedMs >= busyAfterMs) {
            return "Voice Engine is busy...";
        }
        return null;
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) {
                return v.trim();
            }
        }
        return null;
    }

    /** Asks the Voice Engine how it is doing. Pluggable so tests need no network. */
    interface Probe {
        /** Returns the latest status, or null when the Voice Engine does not answer. Must not block for long. */
        EngineHealth probe(String baseUrl);
    }

    /** Asks the real Voice Engine over the web, giving up quickly. */
    static final class HttpProbe implements Probe {
        @Override
        public EngineHealth probe(String baseUrl) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(VoiceoverConfig.normalizeUrl(baseUrl) + "/health");
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(800);
                conn.setReadTimeout(1200);
                conn.setRequestMethod("GET");
                if (conn.getResponseCode() != 200) {
                    return null;
                }
                try (InputStream is = conn.getInputStream()) {
                    byte[] buf = new byte[16384];
                    int total = 0;
                    int n;
                    while (total < buf.length && (n = is.read(buf, total, buf.length - total)) != -1) {
                        total += n;
                    }
                    return parse(new String(buf, 0, total, StandardCharsets.UTF_8));
                }
            } catch (Exception e) {
                return null;
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
    }
}
