package com.makethefuture.voicesofthesector;

import java.util.ArrayList;
import java.util.List;

/**
 * The last few lines that were spoken, newest first, so the player can pick an older one and hear it again.
 * Kept across the whole conversation (and the next ones) and limited to {@link #MAX_LINES}. Thread-safe.
 */
final class ReplayHistory {

    static final int MAX_LINES = 10;

    private final List<SpeakRequest> lines = new ArrayList<>(); // newest first

    /**
     * Remembers a line that has just started playing. A line that is exactly the same as the newest one
     * (for example when it is replayed) is not listed twice.
     */
    synchronized void add(SpeakRequest request) {
        if (request == null || request.getText().isEmpty()) {
            return;
        }
        if (!lines.isEmpty() && lines.get(0).cacheKey().equals(request.cacheKey())) {
            return;
        }
        lines.add(0, request);
        while (lines.size() > MAX_LINES) {
            lines.remove(lines.size() - 1);
        }
    }

    /** The lines, newest first. */
    synchronized List<SpeakRequest> snapshot() {
        return new ArrayList<>(lines);
    }

    /** The line at this place in the list (0 = newest), or null. */
    synchronized SpeakRequest get(int index) {
        return index >= 0 && index < lines.size() ? lines.get(index) : null;
    }

    synchronized int size() {
        return lines.size();
    }

    synchronized void clear() {
        lines.clear();
    }

    /** One row of the list: "Narrator: Your fleet approaches Jangala..." */
    static String formatRow(SpeakRequest request, int maxSnippetLength) {
        if (request == null) {
            return "";
        }
        String text = request.getText().replaceAll("\\s+", " ").trim();
        int max = Math.max(8, maxSnippetLength);
        String snippet = text.length() <= max ? text : (text.substring(0, max - 3).trim() + "...");
        return request.getDisplaySpeakerName() + ": " + snippet;
    }
}
