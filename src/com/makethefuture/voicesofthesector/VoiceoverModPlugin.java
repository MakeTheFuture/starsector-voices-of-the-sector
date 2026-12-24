package com.makethefuture.voicesofthesector;

import org.apache.log4j.Logger;

import com.fs.starfarer.api.BaseModPlugin;
import com.fs.starfarer.api.Global;

/**
 * Entry point for the Voices of the Sector mod (v0.4.1).
 * Connects Starsector dialogs to the local Voice Engine.
 */
public final class VoiceoverModPlugin extends BaseModPlugin {

    private static final Logger log = Logger.getLogger(VoiceoverModPlugin.class);

    private static final VoiceoverConfig CONFIG = new VoiceoverConfig();
    private static VoicePlaybackEngine engine;
    private static NarratorPreview narratorPreview;
    private static final NarratorLivePreview LIVE_PREVIEW = new NarratorLivePreview();
    private static final LunaVoicePicker VOICE_PICKER = new LunaVoicePicker();
    private static long lastPreviewPollNanos = 0L;

    @Override
    public void onApplicationLoad() {
        CONFIG.reloadFromLuna();
        ensureEngine();
        narratorPreview = new NarratorPreview(CONFIG.getNarratorVoiceId());
        engine.getIgnoreList().syncFromRemoteAsync();
        registerSettingsListener();
        log.info("VoicesOfTheSector v0.4.1 loaded (voiceEngine=" + CONFIG.getSidecarUrl() + ")");
    }

    @Override
    public void onGameLoad(boolean newGame) {
        CONFIG.reloadFromLuna();
        ensureEngine();
        if (Global.getSector() != null) {
            engine.getIgnoreList().attachPersistentData(Global.getSector().getPersistentData());
            engine.getIgnoreList().syncFromRemoteAsync();
            if (!Global.getSector().hasTransientScript(DialogWatcherScript.class)) {
                DialogWatcherScript watcher = new DialogWatcherScript(CONFIG, engine);
                Global.getSector().addTransientScript(watcher);
                Global.getSector().addTransientListener(watcher);
                log.info("VoicesOfTheSector: registered DialogWatcherScript");
            }
        }
    }

    /** Listens for "Save All" in LunaLib's settings, only when LunaLib is installed and enabled. */
    private static void registerSettingsListener() {
        try {
            if (Global.getSettings().getModManager().isModEnabled("lunalib")) {
                VoiceoverLunaListener.register();
            }
        } catch (Throwable t) {
            log.info("VoicesOfTheSector: settings listener not registered (" + t + ")");
        }
    }

    /**
     * The player pressed Save All. When the Narrator Voice changed, plays a short sample in the new voice,
     * even from the main menu where no campaign is running.
     */
    static void onSettingsSaved() {
        try {
            CONFIG.reloadFromLuna();
            previewNarratorVoice(CONFIG.getNarratorVoiceId());
        } catch (Throwable t) {
            log.warn("VoicesOfTheSector: could not play the voice sample", t);
        }
    }

    /**
     * Called many times a second (from the campaign script and from the main menu plugin). Plays the sample the
     * instant the player clicks a different Narrator Voice on LunaLib's settings page, without waiting for Save All.
     * Cheap when the settings page is closed, and silent if LunaLib ever changes.
     */
    public static void pollNarratorPreview(float seconds) {
        try {
            long now = System.nanoTime();
            if (engine == null || now - lastPreviewPollNanos < 80_000_000L) {
                return;
            }
            lastPreviewPollNanos = now;
            String picked = LIVE_PREVIEW.poll(VOICE_PICKER);
            if (picked != null) {
                previewNarratorVoice(VoiceoverConfig.narratorVoiceIdFor(picked));
            }
        } catch (Throwable t) {
            // a settings page problem must never reach the game
        }
    }

    /** Plays the short sample of a Narrator Voice right now (interrupting anything playing), once per newly chosen voice. */
    private static synchronized void previewNarratorVoice(String voiceId) {
        ensureEngine();
        if (narratorPreview == null) {
            narratorPreview = new NarratorPreview(CONFIG.getNarratorVoiceId());
        }
        narratorPreview.noteFailure(engine.getLastFailedRequest()); // a sample that never played can be tried again
        SpeakRequest sample = narratorPreview.sampleFor(voiceId);
        if (sample != null) {
            engine.speakImmediate(java.util.Collections.singletonList(sample));
            narratorPreview.markStarted(voiceId); // only now does this voice count as heard
        }
    }

    private static synchronized void ensureEngine() {
        if (engine == null) {
            engine = new VoicePlaybackEngine(CONFIG);
        }
    }

    public static VoiceoverConfig getConfig() {
        return CONFIG;
    }

    public static VoicePlaybackEngine getEngine() {
        ensureEngine();
        return engine;
    }
}
