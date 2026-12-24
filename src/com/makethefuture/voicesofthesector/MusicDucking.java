package com.makethefuture.voicesofthesector;

/**
 * Lower Music While Speaking: decides, every frame, whether Starsector's music should be gently lowered.
 * The game lets the music come back by itself on any frame this is not asked for, so the caller asks on every
 * frame while a voice is actually being heard.
 */
public final class MusicDucking {

    /** How loud the music may be while a voice speaks (1 = unchanged). */
    public static final float DUCKED_MUSIC_LEVEL = 0.9f;

    private MusicDucking() { }

    /**
     * @param settingOn     Lower Music While Speaking is on
     * @param voicesEnabled spoken dialog is on
     * @param playing       a voice is playing right now
     * @param paused        playback is paused
     * @param muted         the voices are muted
     */
    public static boolean shouldLowerMusic(boolean settingOn, boolean voicesEnabled, boolean playing,
                                           boolean paused, boolean muted) {
        return settingOn && voicesEnabled && playing && !paused && !muted;
    }
}
