package com.makethefuture.voicesofthesector;

/**
 * Notices the moment the player clicks a different Narrator Voice in LunaLib's settings page, so its sample can
 * play right away (before Save All is pressed). Pure Java: the page is read through a small {@link Source}.
 */
final class NarratorLivePreview {

    /** Reads the Narrator Voice currently selected on the open settings page. */
    interface Source {
        /** The selected voice name (for example "Gritty Veteran"), or null when the settings page is not open. */
        String selectedVoice();
    }

    private String lastSeen = null;

    /**
     * Call often. Returns the voice the player has just clicked, or null when nothing new was picked.
     * The voice already selected when the page opens is never spoken: only a change is.
     */
    synchronized String poll(Source source) {
        String selected = source == null ? null : source.selectedVoice();
        if (selected == null) {
            lastSeen = null; // the page is closed: start fresh next time it opens
            return null;
        }
        if (lastSeen == null) {
            lastSeen = selected; // the page just opened showing the saved voice
            return null;
        }
        if (!selected.equals(lastSeen)) {
            lastSeen = selected;
            return selected;
        }
        return null;
    }
}
