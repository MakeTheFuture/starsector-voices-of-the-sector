package com.makethefuture.voicesofthesector;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import org.apache.log4j.Logger;

/**
 * Tells the Voice Engine which Voice Quality the player chose ("1.7b" or "0.6b") by sending it to the Voice
 * Engine's settings page. The first successful send happens once the Voice Engine answers (it may still be
 * starting up), and again whenever the player picks a different Voice Quality. Sending happens on its own
 * thread so the game never waits for it.
 */
public final class VoiceQualitySync {

    private static final Logger log = Logger.getLogger(VoiceQualitySync.class);
    private static final long RETRY_NANOS = 5_000_000_000L;

    /** Sends one Voice Quality choice. Returns true when the Voice Engine accepted it. */
    public interface Sender {
        boolean send(String baseUrl, String modelSize);
    }

    private final Sender sender;
    private volatile String sentSize = null;
    private volatile String sentUrl = null;
    private volatile boolean sending = false;
    private volatile long lastAttemptNanos = 0L;
    private volatile String lastAttemptSize = null;
    private volatile String lastAttemptUrl = null;

    public VoiceQualitySync() {
        this(new HttpSender());
    }

    public VoiceQualitySync(Sender sender) {
        this.sender = sender;
    }

    public static String payload(String modelSize) {
        return "{\"model_size\":\"" + ("0.6b".equals(modelSize) ? "0.6b" : "1.7b") + "\"}";
    }

    /** Called regularly. Starts a background send when the Voice Engine has not been told the current choice yet. */
    public void poll(String baseUrl, String modelSize) {
        final String url = VoiceoverConfig.normalizeUrl(baseUrl);
        final String size = "0.6b".equals(modelSize) ? "0.6b" : "1.7b";
        if (sending) {
            return;
        }
        if (size.equals(sentSize) && url.equals(sentUrl)) {
            return;
        }
        long now = System.nanoTime();
        // Wait a little before trying the same choice again, but a newly chosen Voice Quality is sent straight away.
        if (lastAttemptNanos != 0L && now - lastAttemptNanos < RETRY_NANOS
                && size.equals(lastAttemptSize) && url.equals(lastAttemptUrl)) {
            return;
        }
        lastAttemptNanos = now;
        lastAttemptSize = size;
        lastAttemptUrl = url;
        sending = true;
        Thread t = new Thread(() -> {
            try {
                if (sender.send(url, size)) {
                    sentSize = size;
                    sentUrl = url;
                }
            } catch (Throwable ignored) {
                // try again later
            } finally {
                sending = false;
            }
        }, "VoicesOfTheSector-VoiceQuality");
        t.setDaemon(true);
        t.start();
    }

    /** Sends right away on the calling thread (used by tests). */
    boolean sendNow(String baseUrl, String modelSize) {
        String url = VoiceoverConfig.normalizeUrl(baseUrl);
        String size = "0.6b".equals(modelSize) ? "0.6b" : "1.7b";
        boolean ok = sender.send(url, size);
        if (ok) {
            sentSize = size;
            sentUrl = url;
        }
        return ok;
    }

    String getSentSize() { return sentSize; }
    boolean isSending() { return sending; }

    static final class HttpSender implements Sender {
        @Override
        public boolean send(String baseUrl, String modelSize) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(baseUrl + "/settings").openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(1500);
                conn.setReadTimeout(4000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setRequestProperty("Accept", "application/json");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload(modelSize).getBytes(StandardCharsets.UTF_8));
                }
                int code = conn.getResponseCode();
                if (code >= 200 && code < 300) {
                    log.info("VoicesOfTheSector: Voice Quality sent to the Voice Engine (" + modelSize + ")");
                    return true;
                }
                return false;
            } catch (Exception e) {
                return false; // Voice Engine not running yet: retried later
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
    }
}
