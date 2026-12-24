package com.makethefuture.voicesofthesector;

import java.util.List;
import java.util.Locale;

/**
 * Ship Radio Effect: decides whether a spoken line should get the subtle cockpit-radio sound.
 *
 * The sound is used only when the player left Ship Radio Effect on, Vision Impaired Mode is off (every word must
 * stay as clear as possible there), the line is spoken by a character (never the Narrator), and the conversation
 * is a ship hail or a comm transmission rather than a face-to-face talk (for example in a bar).
 */
public final class RadioEffectGate {

    private RadioEffectGate() { }

    /**
     * @param settingOn        the Ship Radio Effect setting
     * @param visionImpaired   Vision Impaired Mode is on
     * @param narrator         the line is read by the Narrator
     * @param interfaceLine    the line is a spoken menu hint (choices, "You chose...", ...)
     * @param remoteTransmission the conversation is a ship hail or comm transmission
     */
    public static boolean shouldApply(boolean settingOn, boolean visionImpaired, boolean narrator,
                                      boolean interfaceLine, boolean remoteTransmission) {
        return settingOn && !visionImpaired && !narrator && !interfaceLine && remoteTransmission;
    }

    /** Where the current conversation stands: unknown yet, over a comm link, or face to face. */
    public enum Link { UNKNOWN, REMOTE, IN_PERSON }

    /**
     * Follows one conversation and remembers whether it is a ship hail / comm transmission or a face-to-face talk.
     *
     * - Talking to a fleet (a ship hail, or a fleet answering your hail) is always over the comms.
     * - In a station or colony, the game's own choices tell the two apart: "Cut the comm link" (and similar)
     *   means a comm transmission, while choices that lead back to the bar mean a face-to-face talk.
     * - Once decided, the answer is kept until the conversation ends, so later screens keep the same sound.
     */
    public static final class ConversationLink {
        private Link link = Link.UNKNOWN;

        public void reset() {
            link = Link.UNKNOWN;
        }

        public Link getLink() {
            return link;
        }

        /** Updates with what is on screen now and returns true when the conversation is a ship hail / comm transmission. */
        public boolean update(boolean targetIsFleet, List<String> optionTexts) {
            if (targetIsFleet) {
                link = Link.REMOTE;
                return true;
            }
            Link seen = classifyOptions(optionTexts);
            if (seen == Link.IN_PERSON) {
                link = Link.IN_PERSON; // a face-to-face talk stays face to face
            } else if (seen == Link.REMOTE && link != Link.IN_PERSON) {
                link = Link.REMOTE;
            }
            return link == Link.REMOTE;
        }

        /** Looks at the choices on screen for signs of a comm link or of a bar / face-to-face talk. */
        public static Link classifyOptions(List<String> optionTexts) {
            if (optionTexts == null) {
                return Link.UNKNOWN;
            }
            boolean remote = false;
            for (String raw : optionTexts) {
                if (raw == null) {
                    continue;
                }
                String t = raw.toLowerCase(Locale.ROOT);
                if (isBarChoice(t)) {
                    return Link.IN_PERSON;
                }
                if (t.contains("comm link") || t.contains("commlink") || t.contains("comms link")
                        || t.contains("cut the comm") || t.contains("end the comm") || t.contains("close the comm")) {
                    remote = true;
                }
            }
            return remote ? Link.REMOTE : Link.UNKNOWN;
        }

        private static boolean isBarChoice(String t) {
            if (!t.contains("bar")) {
                return false;
            }
            return t.contains("return to the bar") || t.contains("back to the bar") || t.contains("go back to the bar")
                    || t.contains("leave the bar") || t.contains("return to bar") || t.contains("back to bar");
        }
    }
}
