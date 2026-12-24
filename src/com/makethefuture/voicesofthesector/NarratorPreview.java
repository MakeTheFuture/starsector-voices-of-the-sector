package com.makethefuture.voicesofthesector;

/**
 * The short sample played when the player picks a different Narrator Voice in the settings.
 * Works anywhere, including the main menu, because it only needs the playback engine.
 *
 * A voice only counts as "heard" once its sample was really handed to the player (see {@link #markStarted}).
 * If that sample then fails (for example the Voice Engine was not running yet), the same voice can be previewed again.
 */
final class NarratorPreview {

    static final String LINE = "Your fleet drops out of hyperspace at the edge of the Persean Sector.";

    private String lastVoiceId;

    NarratorPreview(String currentVoiceId) {
        this.lastVoiceId = currentVoiceId;
    }

    static SpeakRequest requestFor(String voiceId) {
        return new SpeakRequest(LINE, voiceId, "neutral", true, SpeakerInfo.NARRATOR);
    }

    /** The sample to play for this voice, or null when it is the voice whose sample was already played. Changes nothing. */
    synchronized SpeakRequest sampleFor(String chosenVoiceId) {
        if (chosenVoiceId == null || chosenVoiceId.equals(lastVoiceId)) {
            return null;
        }
        return requestFor(chosenVoiceId);
    }

    /** The sample for this voice was handed to the player: do not play it again unless the player picks another voice. */
    synchronized void markStarted(String voiceId) {
        lastVoiceId = voiceId;
    }

    /** The last line the player could not speak. If it was a voice sample, that voice may be previewed again. */
    synchronized void noteFailure(SpeakRequest failed) {
        if (failed != null && LINE.equals(failed.getText()) && failed.getVoiceId() != null
                && failed.getVoiceId().equals(lastVoiceId)) {
            lastVoiceId = null;
        }
    }
}
