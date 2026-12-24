package com.makethefuture.voicesofthesector;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.apache.log4j.Logger;

/**
 * Persistent list of dialog lines the player never wants spoken (e.g. repeating dock/transponder text).
 *
 * Stored in three places:
 *  - memory (fast matching for DialogWatcherScript / VoicePlaybackEngine),
 *  - Starsector campaign persistent data (mirror / offline fallback), and
 *  - the sidecar (/v1/ignore -> sidecar/config/ignored_lines.json), which is authoritative when reachable
 *    so the list is shared across ALL saves and campaigns and is easy for players to inspect or edit.
 */
public final class IgnoreList {

    private static final Logger log = Logger.getLogger(IgnoreList.class);

    public static final String PERSISTENT_KEY = "starsector_voiceover_ignored_lines";

    /** Network-side storage. All methods may block; IgnoreList only calls them off the main thread. */
    public interface Remote {
        List<String> fetchAll() throws Exception;
        void add(String text) throws Exception;
        void remove(String text) throws Exception;
        void clear() throws Exception;
    }

    private final Remote remote;
    private final Executor executor;
    // normalized key -> original (display) text, insertion ordered
    private final Map<String, String> entries = new LinkedHashMap<>();
    private final List<String> pendingRemoteAdds = new ArrayList<>();
    private Map<String, Object> persistentData = null;
    private volatile int version = 0;

    public IgnoreList(Remote remote) {
        this(remote, defaultExecutor());
    }

    public IgnoreList(Remote remote, Executor executor) {
        this.remote = remote;
        this.executor = executor;
    }

    private static ExecutorService defaultExecutor() {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "VoicesOfTheSector-IgnoreSync");
            t.setDaemon(true);
            return t;
        });
    }

    /** Normalizes a line for matching: curly quotes to ASCII, collapsed whitespace, lower case. */
    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String t = text.replace('\u201C', '"').replace('\u201D', '"')
                .replace('\u2018', '\'').replace('\u2019', '\'')
                .replace('\u2013', '-').replace('\u2014', '-');
        return t.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
    }

    private static String display(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").trim();
    }

    public synchronized boolean isIgnored(String text) {
        if (entries.isEmpty()) {
            return false;
        }
        return entries.containsKey(normalize(text));
    }

    public int getVersion() {
        return version;
    }

    public synchronized int size() {
        return entries.size();
    }

    /** Snapshot in insertion order (oldest first). */
    public synchronized List<String> snapshot() {
        return new ArrayList<>(entries.values());
    }

    public boolean add(String text) {
        String key = normalize(text);
        if (key.isEmpty()) {
            return false;
        }
        final String shown = display(text);
        synchronized (this) {
            if (entries.containsKey(key)) {
                return false;
            }
            entries.put(key, shown);
            version++;
            savePersistent();
        }
        runRemote(() -> {
            try {
                remote.add(shown);
            } catch (Exception e) {
                synchronized (IgnoreList.this) {
                    pendingRemoteAdds.add(shown);
                }
                log.warn("VoicesOfTheSector: could not save ignored line to sidecar (kept locally): " + e);
            }
        });
        return true;
    }

    public boolean remove(String text) {
        String key = normalize(text);
        final String shown = display(text);
        synchronized (this) {
            if (entries.remove(key) == null) {
                return false;
            }
            pendingRemoteAdds.removeIf(p -> normalize(p).equals(key));
            version++;
            savePersistent();
        }
        runRemote(() -> {
            try {
                remote.remove(shown);
            } catch (Exception e) {
                log.warn("VoicesOfTheSector: could not remove ignored line from the Voice Engine: " + e);
            }
        });
        return true;
    }

    public void clear() {
        synchronized (this) {
            entries.clear();
            pendingRemoteAdds.clear();
            version++;
            savePersistent();
        }
        runRemote(() -> {
            try {
                remote.clear();
            } catch (Exception e) {
                log.warn("VoicesOfTheSector: could not clear ignored lines on the Voice Engine: " + e);
            }
        });
    }

    /** Attaches the current campaign's persistent data map: loads its saved list and mirrors future changes into it. */
    @SuppressWarnings("unchecked")
    public void attachPersistentData(Map<String, Object> data) {
        synchronized (this) {
            this.persistentData = data;
            if (data == null) {
                return;
            }
            Object saved = data.get(PERSISTENT_KEY);
            entries.clear();
            if (saved instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof String s && !normalize(s).isEmpty()) {
                        entries.put(normalize(s), display(s));
                    }
                }
            }
            version++;
        }
    }

    private void savePersistent() {
        if (persistentData != null) {
            persistentData.put(PERSISTENT_KEY, new ArrayList<>(entries.values()));
        }
    }

    /** Pulls the sidecar's list (authoritative) after pushing any lines that could not be saved while offline. */
    public void syncFromRemoteAsync() {
        runRemote(this::syncFromRemoteBlocking);
    }

    /** Blocking sync; returns true if the sidecar was reachable. */
    public boolean syncFromRemoteBlocking() {
        if (remote == null) {
            return false;
        }
        try {
            List<String> pending;
            synchronized (this) {
                pending = new ArrayList<>(pendingRemoteAdds);
            }
            for (String p : pending) {
                remote.add(p); // throws if unreachable -> pending list is kept for the next sync
                synchronized (this) {
                    pendingRemoteAdds.remove(p);
                }
            }
            List<String> fromSidecar = remote.fetchAll();
            synchronized (this) {
                entries.clear();
                for (String s : fromSidecar) {
                    if (!normalize(s).isEmpty()) {
                        entries.put(normalize(s), display(s));
                    }
                }
                version++;
                savePersistent();
            }
            return true;
        } catch (Exception e) {
            log.info("VoicesOfTheSector: Voice Engine ignore list not reachable yet (" + e + "); using local copy");
            return false;
        }
    }

    private void runRemote(Runnable r) {
        if (remote == null) {
            return;
        }
        try {
            executor.execute(r);
        } catch (RuntimeException e) {
            log.warn("VoicesOfTheSector: ignore-sync task rejected", e);
        }
    }
}
