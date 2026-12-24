package com.makethefuture.voicesofthesector;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Splits Starsector dialog paragraphs into ordered NARRATION and SPEECH segments.
 *
 * Unquoted narration is routed to the Narrator voice while quoted speech ("..." or “...”)
 * is routed to the active speaker's character voice, played sequentially in order.
 */
public final class DialogTextSplitter {

    public enum SegmentType {
        NARRATION,
        SPEECH
    }

    public static final class TextSegment {
        private final SegmentType type;
        private final String text;

        public TextSegment(SegmentType type, String text) {
            this.type = type;
            this.text = text;
        }

        public SegmentType getType() { return type; }
        public String getText() { return text; }

        @Override
        public String toString() {
            return type + ": " + text;
        }
    }

    /** Segments longer than this are split at sentence boundaries into short chunks. */
    public static final int CHUNK_TRIGGER_CHARS = 160;
    /** Soft cap for a grouped 1-2 sentence chunk. */
    public static final int CHUNK_TARGET_CHARS = 200;
    /** A single sentence longer than this is further split at clause punctuation. */
    private static final int LONG_SENTENCE_CHARS = 260;

    private static final Set<String> ABBREVIATIONS = new HashSet<>(Arrays.asList(
            "mr", "mrs", "ms", "dr", "st", "capt", "cmdr", "lt", "gen", "col", "u.s", "etc",
            "sgt", "adm", "maj", "cdr", "prof", "vs", "jr", "sr", "no", "e.g", "i.e"));

    private DialogTextSplitter() {
    }

    /**
     * Splits long text into 1-2 sentence chunks at sentence boundaries (". ", "! ", "? ").
     * Text up to CHUNK_TRIGGER_CHARS is returned untouched as a single chunk. Common abbreviations
     * (Mr., Mrs., Dr., St., Capt., Cmdr., Lt., Gen., Col., U.S., etc.) do not end a sentence.
     */
    public static List<String> chunkSentences(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        String t = text.trim();
        if (t.isEmpty()) {
            return out;
        }
        if (t.length() <= CHUNK_TRIGGER_CHARS) {
            out.add(t);
            return out;
        }

        List<String> sentences = new ArrayList<>();
        for (String sent : splitSentences(t)) {
            if (sent.length() > LONG_SENTENCE_CHARS) {
                sentences.addAll(splitLongSentence(sent));
            } else {
                sentences.add(sent);
            }
        }

        StringBuilder cur = new StringBuilder();
        int count = 0;
        for (String sent : sentences) {
            if (cur.length() > 0 && (count >= 2 || cur.length() + 1 + sent.length() > CHUNK_TARGET_CHARS)) {
                out.add(cur.toString());
                cur.setLength(0);
                count = 0;
            }
            if (cur.length() > 0) {
                cur.append(' ');
            }
            cur.append(sent);
            count++;
        }
        if (cur.length() > 0) {
            out.add(cur.toString());
        }
        return out;
    }

    static List<String> splitSentences(String t) {
        List<String> out = new ArrayList<>();
        int start = 0;
        int n = t.length();
        for (int i = 0; i < n; i++) {
            char c = t.charAt(i);
            if (c != '.' && c != '!' && c != '?') {
                continue;
            }
            // Swallow runs of terminators and closing quotes / brackets ("...?!" / ."\")
            int end = i;
            while (end + 1 < n && ".!?".indexOf(t.charAt(end + 1)) >= 0) {
                end++;
            }
            while (end + 1 < n && "\"')]\u201D\u2019".indexOf(t.charAt(end + 1)) >= 0) {
                end++;
            }
            if (end + 1 >= n) {
                break; // terminator at the very end
            }
            if (!Character.isWhitespace(t.charAt(end + 1))) {
                i = end;
                continue; // e.g. "3.5" or "U.S.A" mid-token
            }
            if (c == '.' && end == i && isAbbreviationEnd(t, i)) {
                continue;
            }
            String sentence = t.substring(start, end + 1).trim();
            if (!sentence.isEmpty()) {
                out.add(sentence);
            }
            start = end + 1;
            i = end;
        }
        String tail = t.substring(start).trim();
        if (!tail.isEmpty()) {
            out.add(tail);
        }
        return out;
    }

    private static boolean isAbbreviationEnd(String t, int dotIdx) {
        int s = dotIdx;
        while (s > 0 && (Character.isLetter(t.charAt(s - 1)) || t.charAt(s - 1) == '.')) {
            s--;
        }
        String word = t.substring(s, dotIdx).toLowerCase(Locale.ROOT);
        if (word.isEmpty()) {
            return false;
        }
        if (ABBREVIATIONS.contains(word)) {
            return true;
        }
        // Single-letter initials such as "J. Smith"
        return word.length() == 1 && Character.isLetter(word.charAt(0)) && Character.isUpperCase(t.charAt(s));
    }

    private static List<String> splitLongSentence(String sent) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        int lastBreak = -1;
        for (int i = 0; i < sent.length(); i++) {
            char c = sent.charAt(i);
            if ((c == ',' || c == ';' || c == ':') && i + 1 < sent.length() && sent.charAt(i + 1) == ' ') {
                lastBreak = i;
            }
            if (i - start >= 150 && lastBreak > start) {
                parts.add(sent.substring(start, lastBreak + 1).trim());
                start = lastBreak + 1;
                lastBreak = -1;
            }
        }
        String tail = sent.substring(start).trim();
        if (!tail.isEmpty()) {
            parts.add(tail);
        }
        return parts;
    }

    /**
     * Splits a paragraph into narration and quoted speech segments.
     * If splitEnabled is false, returns a single SPEECH segment (when hasSpeaker) or NARRATION segment.
     */
    public static List<TextSegment> split(String paragraph, boolean splitEnabled, boolean hasSpeaker) {
        if (paragraph == null) {
            return Collections.emptyList();
        }
        String normalized = normalizeWhitespace(paragraph);
        if (!hasSpeakableContent(normalized)) {
            return Collections.emptyList();
        }
        if (!splitEnabled) {
            List<TextSegment> single = new ArrayList<>();
            addChunked(single, hasSpeaker ? SegmentType.SPEECH : SegmentType.NARRATION, stripOuterQuotes(normalized));
            return single;
        }

        List<TextSegment> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuote = false;

        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            boolean isOpenQuote = (!inQuote) && (c == '"' || c == '\u201C');
            boolean isCloseQuote = inQuote && (c == '"' || c == '\u201D');

            if (isOpenQuote) {
                flushSegment(out, SegmentType.NARRATION, current.toString());
                current.setLength(0);
                inQuote = true;
            } else if (isCloseQuote) {
                flushSegment(out, hasSpeaker ? SegmentType.SPEECH : SegmentType.NARRATION, current.toString());
                current.setLength(0);
                inQuote = false;
            } else {
                current.append(c);
            }
        }

        // Flush trailing text (handles unclosed quotes gracefully)
        if (current.length() > 0) {
            SegmentType trailingType = (inQuote && hasSpeaker) ? SegmentType.SPEECH : SegmentType.NARRATION;
            flushSegment(out, trailingType, current.toString());
        }

        return out;
    }

    private static void flushSegment(List<TextSegment> out, SegmentType type, String raw) {
        String cleaned = normalizeWhitespace(raw);
        // Strip leading/trailing orphaned punctuation like commas or dashes left between quotes
        cleaned = cleaned.replaceAll("^[,;:\\-]+\\s*", "").trim();
        if (hasSpeakableContent(cleaned)) {
            addChunked(out, type, cleaned);
        }
    }

    private static void addChunked(List<TextSegment> out, SegmentType type, String text) {
        for (String chunk : chunkSentences(text)) {
            if (hasSpeakableContent(chunk)) {
                out.add(new TextSegment(type, chunk));
            }
        }
    }

    private static String stripOuterQuotes(String s) {
        String trimmed = s.trim();
        if (trimmed.length() >= 2) {
            char first = trimmed.charAt(0);
            char last = trimmed.charAt(trimmed.length() - 1);
            if ((first == '"' && last == '"') || (first == '\u201C' && last == '\u201D')) {
                return trimmed.substring(1, trimmed.length() - 1).trim();
            }
        }
        return trimmed;
    }

    private static String normalizeWhitespace(String s) {
        return s.replace('\r', ' ').replace('\n', ' ').replaceAll("\\s+", " ").trim();
    }

    private static boolean hasSpeakableContent(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetterOrDigit(s.charAt(i))) {
                return true;
            }
        }
        return false;
    }
}
