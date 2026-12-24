package com.makethefuture.voicesofthesector;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Vision Impaired Mode helpers: turns the dialog's option buttons into natural spoken sentences and
 * decides when to read them. Pure Java (no game classes) so it is fully unit-testable.
 */
final class AccessibilityReader {

    /** Short pause the mouse must rest on a choice before it is spoken, so sweeping across buttons stays quiet. */
    static final float HOVER_DEBOUNCE_SECONDS = 0.15f;
    /** How long the dialog must be quiet (no new text, same choices) before the choices are read. */
    static final float SETTLE_SECONDS = 0.45f;

    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\s*\\[?(\\d{1,2})[.:)\\]]\\s*");
    private static final Pattern TRAILING_HOTKEY = Pattern.compile("\\s*\\[[^\\]]{1,8}\\]\\s*$");
    private static final Pattern LEADING_HOTKEY = Pattern.compile("^\\s*\\[[^\\]]{1,8}\\]\\s*");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private AccessibilityReader() {
    }

    /** One dialog choice as it is on screen right now. */
    static final class Option {
        final String rawText;
        final boolean enabled;

        Option(String rawText, boolean enabled) {
            this.rawText = rawText == null ? "" : rawText;
            this.enabled = enabled;
        }
    }

    /** The choice text as it should be spoken: no hotkey brackets such as [Esc] or [I], no leading "1." */
    static String cleanOptionText(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        s = TRAILING_HOTKEY.matcher(s).replaceFirst("");
        s = LEADING_NUMBER.matcher(s).replaceFirst("");
        s = LEADING_HOTKEY.matcher(s).replaceFirst("");
        s = s.replace("[", "").replace("]", "");
        s = WHITESPACE.matcher(s).replaceAll(" ").trim();
        while (s.endsWith(".") || s.endsWith(",") || s.endsWith(";") || s.endsWith(":")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        return s;
    }

    /** The number the player presses for this choice: the one shown on the button, otherwise its place in the list. */
    static int optionNumber(String raw, int zeroBasedPosition) {
        if (raw != null) {
            Matcher m = LEADING_NUMBER.matcher(raw);
            if (m.find()) {
                try {
                    return Integer.parseInt(m.group(1));
                } catch (NumberFormatException ignored) {
                    // fall through to the position
                }
            }
        }
        return zeroBasedPosition + 1;
    }

    private static String describe(Option option, int position) {
        String text = cleanOptionText(option.rawText);
        if (text.isEmpty()) {
            return "";
        }
        int number = optionNumber(option.rawText, position);
        return "Option " + number + (option.enabled ? "" : ", unavailable") + ": " + text + ".";
    }

    /** "Your choices. Option 1: Open the comm directory. Option 2: Leave." (empty when there are no choices) */
    static String formatChoices(List<Option> options) {
        if (options == null || options.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < options.size(); i++) {
            String line = describe(options.get(i), i);
            if (!line.isEmpty()) {
                sb.append(sb.length() == 0 ? "" : " ").append(line);
            }
        }
        return sb.length() == 0 ? "" : "Your choices. " + sb;
    }

    /** One choice, spoken when the mouse rests on it: "Option 2: Leave." */
    static String formatHover(List<Option> options, int index) {
        if (options == null || index < 0 || index >= options.size()) {
            return "";
        }
        return describe(options.get(index), index);
    }

    /** Spoken right after a click so the player knows it registered. */
    static String formatConfirm(String rawChoiceText) {
        String text = cleanOptionText(rawChoiceText);
        return text.isEmpty() ? "" : "You chose: " + text + ".";
    }

    /** Spoken right after the quick toggle key is pressed. */
    static String formatModeToggle(boolean on) {
        return on ? "Vision Impaired Mode on" : "Vision Impaired Mode off";
    }

    /** Shown on screen right after the quick toggle key is pressed. */
    static String formatModeToggleMessage(boolean on) {
        return on ? "Vision Impaired Mode: ON" : "Vision Impaired Mode: OFF";
    }

    /** Spoken when a dialog opens. */
    static String formatDialogOpened(String name) {
        String n = name == null ? "" : WHITESPACE.matcher(name).replaceAll(" ").trim();
        return n.isEmpty() ? "Conversation." : "Conversation with " + n + ".";
    }

    /**
     * Spoken when a character comes on the line: "<Faction> <Role> <Name>", for example
     * "Independent Fleet Commander Irene Kobayashi". The role is the post (Fleet Commander, Station Commander,
     * Portmaster, ...) when the character has one, otherwise the rank (Commander, Admiral, ...).
     * The faction is left out when it is unknown or neutral, and nothing is said twice.
     */
    static String formatPersonAnnouncement(String faction, String post, String rank, String name) {
        String f = cleanWords(faction);
        if (f.equalsIgnoreCase("neutral") || f.equalsIgnoreCase("unknown")) {
            f = "";
        }
        f = capitalizeFirst(f);
        String role = cleanWords(post);
        if (role.isEmpty() || role.equalsIgnoreCase("unknown")) {
            role = cleanWords(rank);
        }
        if (role.equalsIgnoreCase("unknown")) {
            role = "";
        }
        String n = cleanWords(name);

        List<String> parts = new ArrayList<>();
        if (!f.isEmpty() && !containsWords(role, f) && !containsWords(n, f)) {
            parts.add(f);
        }
        if (!role.isEmpty() && !containsWords(n, role)) {
            parts.add(role);
        }
        if (!n.isEmpty()) {
            parts.add(n);
        }
        if (parts.isEmpty()) {
            return "";
        }
        return String.join(" ", parts) + ".";
    }

    private static String cleanWords(String s) {
        return s == null ? "" : WHITESPACE.matcher(s).replaceAll(" ").trim();
    }

    private static String capitalizeFirst(String s) {
        if (s.isEmpty() || !Character.isLowerCase(s.charAt(0))) {
            return s;
        }
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** True when {@code phrase} appears inside {@code text} as whole words (ignoring capital letters). */
    private static boolean containsWords(String text, String phrase) {
        if (text.isEmpty() || phrase.isEmpty()) {
            return false;
        }
        String t = " " + text.toLowerCase(java.util.Locale.ROOT) + " ";
        String p = " " + phrase.toLowerCase(java.util.Locale.ROOT) + " ";
        return t.contains(p);
    }

    /**
     * Decides when to say who the player is talking to: once when a dialog opens, and again whenever a different
     * character comes on the line during that dialog (opening a comm link, picking someone in the Comm Directory).
     */
    static final class SpeakerAnnouncer {
        private Object dialog = null;
        private String personKey = null;

        /**
         * @param dialogKey the open dialog (compared by identity)
         * @param personKey the character on the line now, or null when nobody is
         * @return true when the announcement should be spoken now
         */
        boolean update(Object dialogKey, String personKey) {
            if (dialogKey == null) {
                reset();
                return false;
            }
            if (dialogKey != dialog) {
                dialog = dialogKey;
                this.personKey = personKey;
                return true; // a dialog just opened
            }
            if (personKey == null) {
                // Nobody on the line any more: if the same character comes back later, say so again.
                this.personKey = null;
                return false;
            }
            if (personKey.equals(this.personKey)) {
                return false;
            }
            this.personKey = personKey;
            return true; // a new character came on the line
        }

        void reset() {
            dialog = null;
            personKey = null;
        }
    }

    /** Identifies a set of choices (text and availability) so a change can be noticed. */
    static String signature(List<Option> options) {
        StringBuilder sb = new StringBuilder();
        if (options != null) {
            for (Option o : options) {
                String t = DialogLineFilter.normalizeOptionText(o.rawText);
                if (!t.isEmpty()) {
                    sb.append(t).append(o.enabled ? '+' : '-').append('|');
                }
            }
        }
        return sb.toString();
    }

    /**
     * Decides when to read the choices aloud on their own: once the dialog text has finished appearing and
     * the choices have stopped changing. Each set of choices is read once per screen.
     */
    static final class ChoiceAnnouncer {
        private String announced = "";
        private String pending = null;
        private float quiet = 0f;

        /**
         * @param signature    the choices on screen now ("" when there are none)
         * @param textActivity new dialog text appeared on this frame
         * @param seconds      time since the last call
         * @return true when the choices should be read now
         */
        boolean update(String signature, boolean textActivity, float seconds) {
            if (signature == null || signature.isEmpty()) {
                pending = null;
                announced = "";
                quiet = 0f;
                return false;
            }
            if (signature.equals(announced)) {
                pending = null;
                return false;
            }
            if (!signature.equals(pending)) {
                pending = signature;
                quiet = 0f;
                return false;
            }
            quiet = textActivity ? 0f : quiet + Math.max(0f, seconds);
            if (quiet >= SETTLE_SECONDS) {
                announced = signature;
                pending = null;
                quiet = 0f;
                return true;
            }
            return false;
        }

        /** The choices were already spoken another way (hover or the Choices button): do not read them again. */
        void markAnnounced(String signature) {
            announced = signature == null ? "" : signature;
            pending = null;
            quiet = 0f;
        }

        /** A new screen started: even identical choices are read again. */
        void markNewScreen() {
            announced = "";
            pending = null;
            quiet = 0f;
        }

        boolean isWaiting() {
            return pending != null;
        }
    }

    /** Fires once each time a key goes down, never repeatedly while it is held. */
    static final class KeyEdge {
        private boolean wasDown = false;

        /** @return true only on the frame the key was pressed */
        boolean update(boolean isDown) {
            boolean pressed = isDown && !wasDown;
            wasDown = isDown;
            return pressed;
        }
    }

    /**
     * Decides which choice the player is pointing at. The mouse position over a button is the main signal. The
     * game's own "highlighted" flag only follows the keyboard, so it is the second signal: a choice the player
     * moves to with the arrow keys is read too, but the choice that is highlighted when a screen first opens is not.
     */
    static final class HoverDetector {
        private int lastHighlight = -2; // -2: not seen yet on this screen
        private int keyboardChoice = -1;
        private boolean keyboardDriven = false;

        /**
         * @param mouseHit    the choice under the mouse cursor, or -1
         * @param highlighted the choice the game has highlighted (keyboard selection), or -1
         * @return the choice the player is on, or -1
         */
        int update(int mouseHit, int highlighted) {
            if (highlighted < 0) {
                keyboardChoice = -1;
            } else if (lastHighlight != -2 && highlighted != lastHighlight) {
                keyboardChoice = highlighted; // the player moved the highlight
            } else if (keyboardChoice != highlighted) {
                keyboardChoice = -1; // untouched starting highlight
            }
            lastHighlight = highlighted;
            if (mouseHit >= 0) {
                keyboardDriven = false;
                return mouseHit;
            }
            if (keyboardChoice >= 0) {
                keyboardDriven = true;
                return keyboardChoice;
            }
            keyboardDriven = false;
            return -1;
        }

        /** True when the last result came from the keyboard, so the mouse does not have to move for it to be read. */
        boolean isKeyboardDriven() {
            return keyboardDriven;
        }

        /** A new screen: forget what was highlighted. */
        void reset() {
            lastHighlight = -2;
            keyboardChoice = -1;
            keyboardDriven = false;
        }
    }

    /** Debounces mouse-over so a choice is spoken only when the mouse rests on it. */
    static final class HoverTracker {
        private int candidate = -1;
        private int spoken = -1;
        private float held = 0f;
        private boolean armed = false;

        /**
         * @param hoveredIndex choice under the mouse, -1 for none
         * @param mouseMoved   the mouse moved on this frame
         * @param seconds      time since the last call
         * @return the choice to speak now, or -1
         */
        int update(int hoveredIndex, boolean mouseMoved, float seconds) {
            if (mouseMoved && !armed) {
                armed = true;
                held = 0f; // the wait starts when the cursor first moves, not while it sat still
            }
            if (hoveredIndex < 0) {
                candidate = -1;
                spoken = -1;
                held = 0f;
                return -1;
            }
            if (hoveredIndex != candidate) {
                candidate = hoveredIndex;
                held = 0f;
                return -1;
            }
            held += Math.max(0f, seconds);
            if (armed && held >= HOVER_DEBOUNCE_SECONDS && candidate != spoken) {
                spoken = candidate;
                return candidate;
            }
            return -1;
        }

        /**
         * A new set of choices appeared. The mouse must move again before anything is spoken, so a cursor that
         * simply rests where a button now appears does not interrupt the reading.
         */
        void reset() {
            candidate = -1;
            spoken = -1;
            held = 0f;
            armed = false;
        }
    }
}
