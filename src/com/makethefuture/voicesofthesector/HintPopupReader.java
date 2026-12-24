package com.makethefuture.voicesofthesector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Vision Impaired Mode: reads the game's tutorial / hint popups aloud (the ones with a "Don't show this again"
 * tick box). Works on a plain copy of what is on screen, so it can be tested without the game.
 */
public final class HintPopupReader {

    public static final String DONT_SHOW_AGAIN = "don't show this again";
    public static final String WONT_BE_SHOWN_AGAIN = "This hint won't be shown again in the future.";

    private HintPopupReader() { }

    public enum Type { PANEL, LABEL, BUTTON, CHECKBOX }

    /** One control on screen and what it holds. */
    public static final class Node {
        public final Type type;
        public final String text;
        public final boolean checked;
        public final Object source; // the game control, used only to tell one popup from the next
        public final float y;
        public final List<Node> children = new ArrayList<>();

        public Node(Type type, String text, boolean checked, Object source, float y) {
            this.type = type;
            this.text = text == null ? "" : text.trim();
            this.checked = checked;
            this.source = source;
            this.y = y;
        }
    }

    /** A hint popup found on screen. */
    public static final class Hint {
        public final Object popup;
        public final List<String> lines;
        public final boolean dontShowAgain;

        Hint(Object popup, List<String> lines, boolean dontShowAgain) {
            this.popup = popup;
            this.lines = lines;
            this.dontShowAgain = dontShowAgain;
        }

        /** The sentence to read aloud. */
        public String spokenText() {
            return format(lines, dontShowAgain);
        }
    }

    public static boolean isDontShowAgain(String text) {
        if (text == null) {
            return false;
        }
        String t = text.trim().toLowerCase(Locale.ROOT).replace('\u2019', '\'');
        return t.startsWith(DONT_SHOW_AGAIN);
    }

    /** Finds the first hint popup (a panel holding a "Don't show this again" tick box) under the given screen. */
    public static Hint find(Node screen) {
        if (screen == null) {
            return null;
        }
        Node box = findCheckbox(screen, 0);
        if (box == null) {
            return null;
        }
        // The popup is the smallest panel around the tick box that also holds the hint text.
        Node popup = smallestPanelWithText(screen, box, 0);
        if (popup == null) {
            popup = screen;
        }
        List<Node> labels = new ArrayList<>();
        collectLabels(popup, labels, 0);
        labels.sort((a, b) -> Float.compare(b.y, a.y)); // top of the screen first
        List<String> lines = new ArrayList<>();
        for (Node l : labels) {
            if (!l.text.isEmpty() && !isDontShowAgain(l.text) && !lines.contains(l.text)) {
                lines.add(l.text);
            }
        }
        return new Hint(popup.source != null ? popup.source : box.source, lines, box.checked);
    }

    private static Node findCheckbox(Node n, int depth) {
        if (depth > 16) {
            return null;
        }
        if (n.type == Type.CHECKBOX && isDontShowAgain(n.text)) {
            return n;
        }
        for (Node c : n.children) {
            Node found = findCheckbox(c, depth + 1);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static boolean contains(Node n, Node target, int depth) {
        if (n == target) {
            return true;
        }
        if (depth > 16) {
            return false;
        }
        for (Node c : n.children) {
            if (contains(c, target, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    private static Node smallestPanelWithText(Node n, Node box, int depth) {
        if (depth > 16 || !contains(n, box, 0)) {
            return null;
        }
        for (Node c : n.children) {
            Node deeper = smallestPanelWithText(c, box, depth + 1);
            if (deeper != null) {
                return deeper;
            }
        }
        if (n.type == Type.PANEL && hasHintText(n, 0)) {
            return n;
        }
        return null;
    }

    private static boolean hasHintText(Node n, int depth) {
        if (depth > 16) {
            return false;
        }
        if (n.type == Type.LABEL && !n.text.isEmpty() && !isDontShowAgain(n.text)) {
            return true;
        }
        for (Node c : n.children) {
            if (hasHintText(c, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    private static void collectLabels(Node n, List<Node> out, int depth) {
        if (depth > 16) {
            return;
        }
        if (n.type == Type.LABEL) {
            out.add(n);
        }
        for (Node c : n.children) {
            collectLabels(c, out, depth + 1);
        }
    }

    /** Joins the hint lines into one spoken sentence, adding the "won't be shown again" note when ticked. */
    public static String format(List<String> lines, boolean dontShowAgain) {
        StringBuilder sb = new StringBuilder();
        if (lines != null) {
            for (String l : lines) {
                if (l == null || l.trim().isEmpty()) {
                    continue;
                }
                String t = l.trim().replaceAll("\\s+", " ");
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(t);
                char last = sb.charAt(sb.length() - 1);
                if (".!?:;".indexOf(last) < 0) {
                    sb.append('.');
                }
            }
        }
        if (sb.length() == 0) {
            return "";
        }
        if (dontShowAgain) {
            sb.append(' ').append(WONT_BE_SHOWN_AGAIN);
        }
        return sb.toString();
    }

    /** Remembers which popup was already read, so each popup is read only once. */
    public static final class Once {
        private Object lastPopup = null;

        /** Returns the text to read when this is a new popup, or null when there is nothing new to read. */
        public String update(Hint hint) {
            if (hint == null) {
                lastPopup = null;
                return null;
            }
            if (lastPopup != null && lastPopup == hint.popup) {
                return null;
            }
            lastPopup = hint.popup;
            String text = hint.spokenText();
            return text.isEmpty() ? null : text;
        }

        public void reset() {
            lastPopup = null;
        }
    }
}
