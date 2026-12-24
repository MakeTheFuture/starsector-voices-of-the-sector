package com.makethefuture.voicesofthesector;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Decides which dialog lines should never be read aloud:
 * - the player's own clicked choice that Starsector echoes into the text ("Leave", "Go back", ...), and
 * - repetitive fleet / system status lines ("Hegemony Patrol: supporting the opposing side.").
 *
 * Pure Java: no game classes, so it is fully unit-testable.
 */
final class DialogLineFilter {

    private static final Pattern TRAILING_HOTKEY = Pattern.compile("\\s*\\[[^\\]]{1,8}\\]\\s*$");
    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\s*\\[?\\d{1,2}[.:)\\]]\\s+");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private static final Pattern[] STATUS_PATTERNS = {
            Pattern.compile(".*:\\s*supporting the opposing side\\.?", Pattern.CASE_INSENSITIVE),
            Pattern.compile(".*:\\s*supporting your side\\.?", Pattern.CASE_INSENSITIVE),
            Pattern.compile(".*\\bhas joined the battle\\.?", Pattern.CASE_INSENSITIVE),
            Pattern.compile(".*\\bmoves? to engage\\.?", Pattern.CASE_INSENSITIVE),
            Pattern.compile(".*:\\s*(will )?(not )?(be )?(joining|participating)( the battle)?\\.?", Pattern.CASE_INSENSITIVE),
            // Salvage screen stat rows: "+25% Base effectiveness", "-10% Damaged gear", "x1 Crew available" (the x may be a multiplication sign)
            Pattern.compile("^[+\\-\\u2212\\u2013]\\s*\\d+(\\.\\d+)?\\s*%\\s+[^.!?\"]{1,60}$"),
            Pattern.compile("^[\\u00D7xX]\\s*\\d+(\\.\\d+)?\\s+[^.!?\"]{1,60}$"),
            // Salvage screen crew row: the header "Crew & machinery: required (available)" and its numbers "30 (3500)"
            Pattern.compile("^crew\\s*(&|and)\\s*machinery\\s*:?\\s*(required\\s*\\(\\s*available\\s*\\)|[\\d,]+\\s*\\(\\s*[\\d,]+\\s*\\))\\.?$", Pattern.CASE_INSENSITIVE),
            Pattern.compile("^[\\d,]+\\s*\\(\\s*[\\d,]+\\s*\\)$"),
            // Salvage screen boilerplate that repeats every time
            Pattern.compile("^the recovery effectiveness does not affect the chance of finding rare and valuable items\\.?$", Pattern.CASE_INSENSITIVE),
    };

    /** Salvage cost row: "30 (3500)" or "Heavy machinery: 10 (100)" = required (available). */
    private static final Pattern COST_LINE = Pattern.compile(
            "^(?:(crew|heavy machinery|machinery)\\s*:?\\s*)?([\\d,]+)\\s*\\(\\s*[\\d,]+\\s*\\)$", Pattern.CASE_INSENSITIVE);

    private DialogLineFilter() {
    }

    /** Lower-case, trimmed option text without hotkey hints such as "[Esc]" or "[1]" and without a leading "1." */
    static String normalizeOptionText(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        s = TRAILING_HOTKEY.matcher(s).replaceFirst("");
        s = LEADING_NUMBER.matcher(s).replaceFirst("");
        s = WHITESPACE.matcher(s).replaceAll(" ").trim();
        while (s.endsWith(".") || s.endsWith("!") || s.endsWith("?")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        return s.toLowerCase(Locale.ROOT);
    }

    /** True for lines like "Hegemony Fast Picket: supporting the opposing side." (one or several per paragraph). */
    static boolean isSystemStatusLine(String text) {
        if (text == null) {
            return false;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        boolean any = false;
        for (String line : trimmed.split("\\R")) {
            String l = line.replace('\u00A0', ' ').trim();
            if (l.isEmpty()) {
                continue;
            }
            boolean match = false;
            for (Pattern p : STATUS_PATTERNS) {
                if (p.matcher(l).matches()) {
                    match = true;
                    break;
                }
            }
            if (!match) {
                return false;
            }
            any = true;
        }
        return any;
    }

    /** Required amounts from salvage cost rows in one paragraph ("30 (3500)" lines), as {label or null, amount}; null when it is not a cost paragraph. */
    private static java.util.List<String[]> parseCostLines(String text) {
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        java.util.List<String[]> out = new java.util.ArrayList<>();
        for (String line : text.split("\\R")) {
            String l = line.replace('\u00A0', ' ').trim();
            if (l.isEmpty()) {
                continue;
            }
            java.util.regex.Matcher m = COST_LINE.matcher(l);
            if (!m.matches()) {
                return null;
            }
            out.add(new String[]{m.group(1) == null ? null : m.group(1).toLowerCase(Locale.ROOT), m.group(2).replace(",", "")});
        }
        return out.isEmpty() ? null : out;
    }

    /** "Recovery will require 30 crew and 10 heavy machinery." from the cost rows, or null when it cannot be told apart. */
    static String describeRecoveryCost(java.util.List<String[]> costs) {
        String crew = null;
        String machinery = null;
        java.util.List<String> unlabeled = new java.util.ArrayList<>();
        for (String[] c : costs) {
            if ("crew".equals(c[0])) {
                crew = c[1];
            } else if (c[0] != null) {
                machinery = c[1];
            } else {
                unlabeled.add(c[1]);
            }
        }
        if (crew == null && !unlabeled.isEmpty()) {
            crew = unlabeled.remove(0);
        }
        if (machinery == null && !unlabeled.isEmpty()) {
            machinery = unlabeled.remove(0);
        }
        if (crew == null || machinery == null) {
            return null;
        }
        return "Recovery will require " + crew + " crew and " + machinery + " heavy machinery.";
    }

    /** What to do with the paragraphs that just appeared in the dialog. */
    static final class Plan {
        /** Paragraphs to read aloud, in order. */
        final java.util.List<String> speak = new java.util.ArrayList<>();
        /** Paragraphs skipped because the player clicked them (option echoes). */
        final java.util.List<String> skippedChoices = new java.util.ArrayList<>();
        /** Paragraphs skipped as fleet / system status lines. */
        final java.util.List<String> skippedStatus = new java.util.ArrayList<>();
        /** True when the old screen's speech should stop and its waiting lines be dropped. */
        boolean flushOldSpeech = false;
    }

    /**
     * Filters newly appeared paragraphs.
     *
     * @param newParagraphs   paragraphs that appeared since the last check, in order
     * @param memory          option buttons seen recently
     * @param skipStatusLines whether fleet / system status lines are skipped
     * @param screenReplaced  the option buttons were completely replaced since the last check
     * @param textCleared     the text area was cleared (a new screen)
     */
    static Plan plan(java.util.List<String> newParagraphs, OptionMemory memory, boolean skipStatusLines,
                     boolean screenReplaced, boolean textCleared) {
        Plan plan = new Plan();
        boolean sawChoiceEcho = false;
        java.util.List<String[]> costs = new java.util.ArrayList<>();
        int costInsertAt = -1;
        for (String para : newParagraphs) {
            if (memory.isOptionEcho(para)) {
                // The player just clicked this option: anything gathered before it belongs to the old screen.
                sawChoiceEcho = true;
                plan.speak.clear();
                plan.skippedChoices.add(para);
                continue;
            }
            java.util.List<String[]> cost = skipStatusLines ? parseCostLines(para) : null;
            if (cost != null) {
                if (costInsertAt < 0) {
                    costInsertAt = plan.speak.size();
                }
                costs.addAll(cost);
                plan.skippedStatus.add(para);
                continue;
            }
            if (skipStatusLines && isSystemStatusLine(para)) {
                plan.skippedStatus.add(para);
                continue;
            }
            plan.speak.add(para);
        }
        if (costInsertAt >= 0) {
            String sentence = describeRecoveryCost(costs);
            if (sentence != null) {
                plan.speak.add(Math.min(costInsertAt, plan.speak.size()), sentence);
            }
        }
        plan.flushOldSpeech = sawChoiceEcho || textCleared || (screenReplaced && !plan.speak.isEmpty());
        return plan;
    }

    /** Remembers the option buttons the player could click recently, so a clicked option echoed into the text is recognised. */
    static final class OptionMemory {
        private static final int REMEMBERED_SCREENS = 4;

        private final Deque<Set<String>> screens = new ArrayDeque<>();
        private Set<String> current = new HashSet<>();

        /**
         * Records the option buttons visible right now.
         *
         * @return true when the buttons were completely replaced (a new screen opened after a click)
         */
        boolean update(Collection<String> visibleLabels) {
            Set<String> now = new HashSet<>();
            if (visibleLabels != null) {
                for (String label : visibleLabels) {
                    String n = normalizeOptionText(label);
                    if (!n.isEmpty()) {
                        now.add(n);
                    }
                }
            }
            if (now.equals(current)) {
                return false;
            }
            boolean replaced = !current.isEmpty() && !now.isEmpty() && java.util.Collections.disjoint(current, now);
            if (!current.isEmpty()) {
                screens.addFirst(current);
                while (screens.size() > REMEMBERED_SCREENS) {
                    screens.removeLast();
                }
            }
            current = now;
            return replaced;
        }

        /** True when the paragraph is just the text of an option button seen recently (the player's own click). */
        boolean isOptionEcho(String paragraph) {
            String n = normalizeOptionText(paragraph);
            if (n.isEmpty()) {
                return false;
            }
            if (current.contains(n)) {
                return true;
            }
            for (Set<String> s : screens) {
                if (s.contains(n)) {
                    return true;
                }
            }
            return false;
        }

        void clear() {
            screens.clear();
            current = new HashSet<>();
        }
    }
}
