package com.makethefuture.voicesofthesector;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Vision Impaired Mode: understands the windows that open on top of a conversation (the Comm Directory, "are you
 * sure?" confirmations and other pick-and-confirm windows). Pure Java (no game classes) so it is fully unit-testable.
 *
 * How the game builds them (checked in the game's own code): the conversation screen is itself a UI panel. When a
 * window opens, the game adds it as one more child of that panel, after the text and the choice buttons. The
 * Comm Directory is one such child (header "Comm Directory - Jangala", one card per person, a Dismiss button); a
 * confirmation is another (a warning text plus its two buttons, such as Yes and Never mind).
 *
 * The game-facing code copies the on-screen controls into {@link UiNode}s; everything below works on those.
 */
final class ForegroundPopup {

    private static final Pattern COMM_HEADER = Pattern.compile("^\\s*Comm\\s+Directory\\s*(?:[-\\u2013\\u2014:]\\s*(.*))?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SCORE_NOISE = Pattern.compile("\\(\\s*-?\\d+\\s*/\\s*-?\\d+\\s*\\)");
    private static final Pattern CONTACT_SUFFIX = Pattern.compile("\\s*,\\s*Contact\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    /** Sub-headings of the Comm Directory window that are not people. */
    private static final String[] COMM_SUBHEADINGS = {
        "organizational & aggregate listings", "personnel listings", "no available listings"
    };
    /** Relationship words shown next to the progress bar on a person's card. */
    private static final String[] RELATION_WORDS = {
        "VENGEFUL", "HOSTILE", "INHOSPITABLE", "SUSPICIOUS", "NEUTRAL", "FAVORABLE", "WELCOMING", "FRIENDLY", "COOPERATIVE"
    };
    /** Button words that mark a window as a pick-and-confirm window that sits in front of the conversation. */
    private static final String[] MODAL_BUTTON_WORDS = {
        "dismiss", "cancel", "confirm", "close", "back", "ok", "accept", "never mind", "yes", "no", "done", "select"
    };

    private ForegroundPopup() {
    }

    enum Kind { COMM_DIRECTORY, CONFIRMATION, OTHER }

    /** One thing on screen, copied from the game's UI. */
    static final class UiNode {
        enum Type { PANEL, LABEL, BUTTON }

        final Type type;
        final String text;
        final boolean enabled;
        final boolean highlighted;
        final HoverHitTest.Rect rect;
        final List<UiNode> children = new ArrayList<>();

        UiNode(Type type, String text, boolean enabled, boolean highlighted, HoverHitTest.Rect rect) {
            this.type = type;
            this.text = text == null ? "" : text;
            this.enabled = enabled;
            this.highlighted = highlighted;
            this.rect = rect == null ? new HoverHitTest.Rect(0f, 0f, 0f, 0f) : rect;
        }

        static UiNode panel(HoverHitTest.Rect rect, UiNode... kids) {
            UiNode n = new UiNode(Type.PANEL, "", true, false, rect);
            for (UiNode k : kids) {
                n.children.add(k);
            }
            return n;
        }

        static UiNode label(String text, HoverHitTest.Rect rect) {
            return new UiNode(Type.LABEL, text, true, false, rect);
        }

        static UiNode button(String text, boolean enabled, HoverHitTest.Rect rect) {
            return new UiNode(Type.BUTTON, text, enabled, false, rect);
        }

        static UiNode highlightedButton(String text, HoverHitTest.Rect rect) {
            return new UiNode(Type.BUTTON, text, true, true, rect);
        }
    }

    /** One place the player can point at: a person's card or a button. */
    static final class Item {
        final String spoken;
        final HoverHitTest.Rect rect;
        final boolean enabled;
        final boolean highlighted;
        final boolean isButton;

        Item(String spoken, HoverHitTest.Rect rect, boolean enabled, boolean highlighted, boolean isButton) {
            this.spoken = spoken;
            this.rect = rect;
            this.enabled = enabled;
            this.highlighted = highlighted;
            this.isButton = isButton;
        }
    }

    /** A window in front of the conversation, as the player would hear it. */
    static final class Popup {
        final Kind kind;
        /** Comm Directory: the place name ("Jangala"). Otherwise empty. */
        final String location;
        /** Confirmation and other windows: the warning text, cleaned for speaking. */
        final String message;
        final List<Item> items;

        Popup(Kind kind, String location, String message, List<Item> items) {
            this.kind = kind;
            this.location = location;
            this.message = message;
            this.items = items;
        }

        /** Identifies this window and what it shows, so a change (or a different window) is noticed. */
        String signature() {
            StringBuilder sb = new StringBuilder();
            sb.append(kind).append('#').append(location).append('#').append(message).append('#');
            for (Item i : items) {
                sb.append(i.spoken).append(i.enabled ? '+' : '-').append('|');
            }
            return sb.toString();
        }

        /** The on-screen areas, in the same order as {@link #hoverLines()}. */
        List<HoverHitTest.Rect> rects() {
            List<HoverHitTest.Rect> out = new ArrayList<>();
            for (Item i : items) {
                out.add(i.rect);
            }
            return out;
        }

        /** What is spoken when the mouse rests on each item. */
        List<String> hoverLines() {
            List<String> out = new ArrayList<>();
            for (Item i : items) {
                out.add(i.enabled ? i.spoken : i.spoken + ", unavailable");
            }
            return out;
        }

        /** The item the game has highlighted (keyboard selection), or -1. */
        int highlightedIndex() {
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).highlighted) {
                    return i;
                }
            }
            return -1;
        }

        /** True when the player gets to choose something in this window (so the choices are worth reading). */
        boolean hasChoices() {
            return !items.isEmpty();
        }
    }

    // ------------------------------------------------------------------ finding the window

    /**
     * Picks the window in front of the conversation out of the extra panels the game has added to it.
     *
     * @param candidates         the conversation panel's children after the text, choices and our own player were removed
     *                           (bottom to top, so the last one is in front)
     * @param optionBeingConfirmed the game reports a confirmation is waiting for an answer
     * @return the window, or null when nothing is open in front of the conversation
     */
    static Popup find(List<UiNode> candidates, boolean optionBeingConfirmed) {
        if (candidates == null) {
            return null;
        }
        for (int i = candidates.size() - 1; i >= 0; i--) {
            Popup p = describe(candidates.get(i), optionBeingConfirmed);
            if (p != null) {
                return p;
            }
        }
        return null;
    }

    /** Reads one candidate panel; null when it is not a window the player must answer. */
    static Popup describe(UiNode root, boolean optionBeingConfirmed) {
        if (root == null) {
            return null;
        }
        List<UiNode> labels = new ArrayList<>();
        List<UiNode> buttons = new ArrayList<>();
        collect(root, labels, buttons, 0);

        for (UiNode l : labels) {
            Matcher m = COMM_HEADER.matcher(oneLine(l.text));
            if (m.matches()) {
                String where = m.group(1) == null ? "" : m.group(1).trim();
                return commDirectory(root, where, buttons);
            }
        }
        if (buttons.isEmpty() || labels.isEmpty()) {
            return null;
        }
        boolean modal = optionBeingConfirmed;
        if (!modal) {
            for (UiNode b : buttons) {
                String t = AccessibilityReader.cleanOptionText(b.text).toLowerCase();
                for (String w : MODAL_BUTTON_WORDS) {
                    if (t.equals(w)) {
                        modal = true;
                    }
                }
            }
        }
        if (!modal) {
            return null;
        }
        return generic(optionBeingConfirmed ? Kind.CONFIRMATION : Kind.OTHER, labels, buttons);
    }

    private static void collect(UiNode node, List<UiNode> labels, List<UiNode> buttons, int depth) {
        if (node == null || depth > 12) {
            return;
        }
        for (UiNode c : node.children) {
            if (c.type == UiNode.Type.LABEL) {
                if (!oneLine(c.text).isEmpty()) {
                    labels.add(c);
                }
            } else if (c.type == UiNode.Type.BUTTON) {
                if (!AccessibilityReader.cleanOptionText(c.text).isEmpty()) {
                    buttons.add(c);
                }
            } else {
                collect(c, labels, buttons, depth + 1);
            }
        }
    }

    private static Popup generic(Kind kind, List<UiNode> labels, List<UiNode> buttons) {
        List<UiNode> ordered = topToBottom(labels);
        StringBuilder msg = new StringBuilder();
        List<String> seen = new ArrayList<>();
        for (UiNode l : ordered) {
            String t = oneLine(l.text);
            if (t.isEmpty() || seen.contains(t)) {
                continue;
            }
            seen.add(t);
            if (msg.length() > 0) {
                msg.append(' ');
            }
            msg.append(endSentence(t));
        }
        List<Item> items = new ArrayList<>();
        for (UiNode b : buttonsInReadingOrder(buttons)) {
            items.add(new Item(AccessibilityReader.cleanOptionText(b.text), b.rect, b.enabled, b.highlighted, true));
        }
        return new Popup(kind, "", msg.toString(), items);
    }

    // ------------------------------------------------------------------ Comm Directory

    private static Popup commDirectory(UiNode root, String location, List<UiNode> buttons) {
        List<UiNode> cards = new ArrayList<>();
        findCards(root, cards, 0);
        List<Item> items = new ArrayList<>();
        for (UiNode card : cards) {
            Item item = cardItem(card);
            if (item != null) {
                items.add(item);
            }
        }
        for (UiNode b : buttonsInReadingOrder(buttons)) {
            items.add(new Item(AccessibilityReader.cleanOptionText(b.text), b.rect, b.enabled, b.highlighted, true));
        }
        return new Popup(Kind.COMM_DIRECTORY, location, "", items);
    }

    /** Bottom-up: a card is the innermost panel that holds at least a name and a post as its own labels. */
    private static boolean findCards(UiNode node, List<UiNode> out, int depth) {
        if (node == null || depth > 12) {
            return false;
        }
        boolean foundBelow = false;
        for (UiNode c : node.children) {
            if (c.type == UiNode.Type.PANEL) {
                foundBelow |= findCards(c, out, depth + 1);
            }
        }
        if (foundBelow || node.type != UiNode.Type.PANEL || depth == 0) {
            return foundBelow;
        }
        if (cardLabels(node).size() >= 2 && !hasButton(node)) {
            out.add(node);
            return true;
        }
        return false;
    }

    private static boolean hasButton(UiNode node) {
        for (UiNode c : node.children) {
            if (c.type == UiNode.Type.BUTTON) {
                return true;
            }
        }
        return false;
    }

    /** The card's own text lines (name, post, faction), without headers and progress-bar text, top to bottom. */
    static List<UiNode> cardLabels(UiNode card) {
        List<UiNode> labels = new ArrayList<>();
        for (UiNode c : card.children) {
            if (c.type != UiNode.Type.LABEL) {
                continue;
            }
            String t = oneLine(c.text);
            if (t.isEmpty() || isNoise(t) || COMM_HEADER.matcher(t).matches()) {
                continue;
            }
            labels.add(c);
        }
        return topToBottom(labels);
    }

    private static boolean isNoise(String t) {
        String lower = t.toLowerCase();
        for (String s : COMM_SUBHEADINGS) {
            if (lower.equals(s)) {
                return true;
            }
        }
        if (SCORE_NOISE.matcher(t).find()) {
            return true; // "FAVORABLE (10/100)"
        }
        String upper = t.toUpperCase();
        for (String w : RELATION_WORDS) {
            if (upper.equals(w)) {
                return true;
            }
        }
        return false;
    }

    private static Item cardItem(UiNode card) {
        List<UiNode> labels = cardLabels(card);
        if (labels.size() < 2) {
            return null;
        }
        String name = oneLine(labels.get(0).text);
        String post = formatPost(labels.get(1).text);
        return new Item(formatPerson(post, name), card.rect, true, false, false);
    }

    /** The post as it is spoken: no ", Contact" tag. */
    static String formatPost(String raw) {
        String s = CONTACT_SUFFIX.matcher(oneLine(raw)).replaceFirst("");
        return s.trim();
    }

    /** "Station Commander, Hesperus Charm": the post first, then the name. */
    static String formatPerson(String post, String name) {
        String p = oneLine(post);
        String n = oneLine(name);
        if (p.isEmpty()) {
            return n;
        }
        if (n.isEmpty()) {
            return p;
        }
        return p + ", " + n;
    }

    // ------------------------------------------------------------------ what is spoken

    /**
     * Spoken when a window opens.
     *
     * @param includeChoices also read the people or buttons the player can pick
     */
    static String announcement(Popup p, boolean includeChoices) {
        if (p == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        if (p.kind == Kind.COMM_DIRECTORY) {
            sb.append(p.location.isEmpty() ? "Comm Directory." : "Comm Directory, " + p.location + ".");
            if (includeChoices) {
                int people = 0;
                for (Item i : p.items) {
                    if (!i.isButton) {
                        sb.append(' ').append(endSentence(i.spoken));
                        people++;
                    }
                }
                if (people == 0) {
                    sb.append(" No one is listed.");
                }
                for (Item i : p.items) {
                    if (i.isButton) {
                        sb.append(' ').append(endSentence(i.spoken));
                    }
                }
            }
            return sb.toString();
        }
        sb.append(p.message);
        if (includeChoices && !p.items.isEmpty()) {
            sb.append(sb.length() == 0 ? "" : " ").append("Your choices.");
            for (Item i : p.items) {
                sb.append(' ').append(endSentence(i.enabled ? i.spoken : i.spoken + ", unavailable"));
            }
        }
        return sb.toString().trim();
    }

    // ------------------------------------------------------------------ helpers

    private static List<UiNode> buttonsInReadingOrder(List<UiNode> buttons) {
        return topToBottom(buttons);
    }

    /** Top of the screen first (a larger y is higher), then left to right; unplaced items keep their order. */
    static List<UiNode> topToBottom(List<UiNode> nodes) {
        List<UiNode> out = new ArrayList<>(nodes);
        boolean placed = true;
        for (UiNode n : out) {
            if (n.rect.height <= 0f && n.rect.width <= 0f && n.rect.y == 0f) {
                placed = false;
            }
        }
        if (placed) {
            out.sort((a, b) -> {
                int byY = Float.compare(b.rect.y + b.rect.height, a.rect.y + a.rect.height);
                return byY != 0 ? byY : Float.compare(a.rect.x, b.rect.x);
            });
        }
        return out;
    }

    private static String oneLine(String s) {
        return s == null ? "" : WHITESPACE.matcher(s).replaceAll(" ").trim();
    }

    private static String endSentence(String s) {
        String t = oneLine(s);
        if (t.isEmpty()) {
            return t;
        }
        char last = t.charAt(t.length() - 1);
        return (last == '.' || last == '!' || last == '?') ? t : t + ".";
    }

    // ------------------------------------------------------------------ state

    /** What changed since the last frame. */
    enum Change { NONE, OPENED, CHANGED, CLOSED }

    /**
     * Tracks the window in front of the conversation from frame to frame: when it opens, changes or closes, and
     * whether the choices behind it are still the ones the player already heard before it opened.
     */
    static final class Gate {
        private String signature = null;
        private String choicesBefore = "";

        boolean isOpen() {
            return signature != null;
        }

        /**
         * @param popup         the window in front now, or null
         * @param choicesNow    signature of the conversation's own choices right now
         */
        Change update(Popup popup, String choicesNow) {
            String now = popup == null ? null : popup.signature();
            if (now == null && signature == null) {
                return Change.NONE;
            }
            if (now != null && signature == null) {
                signature = now;
                choicesBefore = choicesNow == null ? "" : choicesNow;
                return Change.OPENED;
            }
            if (now == null) {
                signature = null;
                return Change.CLOSED;
            }
            if (!now.equals(signature)) {
                signature = now;
                return Change.CHANGED;
            }
            return Change.NONE;
        }

        /** After the window closed: true when the conversation behind it is exactly as it was (nothing new to read). */
        boolean choicesUnchanged(String choicesNow) {
            return (choicesNow == null ? "" : choicesNow).equals(choicesBefore);
        }

        void reset() {
            signature = null;
            choicesBefore = "";
        }
    }
}
