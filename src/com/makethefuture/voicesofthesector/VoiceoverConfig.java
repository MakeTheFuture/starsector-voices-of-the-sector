package com.makethefuture.voicesofthesector;

import java.lang.invoke.MethodHandle;

/**
 * Runtime configuration for Voices of the Sector, with optional LunaLib integration
 * via SafeInvoke (no hard dependency on LunaLib).
 */
public final class VoiceoverConfig {

    public static final String MOD_ID = "voices_of_the_sector";

    /** Narrator voice choices shown in the settings (same order as LunaSettings.csv) and the voices they use. */
    public static final String[] NARRATOR_VOICE_NAMES = {
            "Sector Narrator", "Calm Female", "Gritty Veteran", "Ship AI", "Noir Spacer"
    };
    public static final String[] NARRATOR_VOICE_IDS = {
            "narrator_default", "narrator_female_calm", "narrator_gritty_veteran", "narrator_ship_ai", "narrator_noir_spacer"
    };
    public static final String DEFAULT_NARRATOR_VOICE = "Sector Narrator";
    /** Voice Quality choices shown in the settings (same order as LunaSettings.csv) and the Voice Engine names. */
    public static final String[] VOICE_QUALITY_NAMES = {"Quality (1.7B)", "Fast / Low VRAM (0.6B)"};
    public static final String[] VOICE_QUALITY_SIZES = {"1.7b", "0.6b"};
    public static final String DEFAULT_VOICE_QUALITY = "Quality (1.7B)";
    public static final String DEFAULT_SIDECAR_URL = "http://127.0.0.1:18421";
    /** F7 (LWJGL Keyboard.KEY_F7): unused by the base game and by LunaLib (which uses F3 and F4). */
    public static final int DEFAULT_ACCESSIBILITY_TOGGLE_KEY = 65;

    private volatile boolean enabled = true;
    private volatile boolean autoPlay = true;
    private volatile boolean splitNarrator = true;
    private volatile boolean showMiniPlayer = true;
    private volatile float volume = 0.85f;
    private volatile String sidecarUrl = DEFAULT_SIDECAR_URL;
    private volatile boolean debugLogging = false;
    private volatile boolean skipSystemStatusLines = true;
    private volatile String narratorVoice = DEFAULT_NARRATOR_VOICE;
    private volatile boolean accessibilityMode = false;
    private volatile boolean accessibilityReadOptionsAuto = true;
    private volatile boolean accessibilityReadHover = true;
    private volatile boolean accessibilityConfirmClick = true;
    private volatile boolean accessibilityAnnounceDialog = true;
    private volatile boolean accessibilityChoicesButton = true;
    private volatile int accessibilityToggleKey = DEFAULT_ACCESSIBILITY_TOGGLE_KEY;
    /** Set by the quick toggle key; wins over the saved setting until the player changes the setting itself. */
    private volatile Boolean accessibilityOverride = null;
    private volatile Boolean lunaAccessibilityLast = null;
    private volatile Boolean lunaAccessibilityAtToggle = null;
    private volatile String voiceQuality = DEFAULT_VOICE_QUALITY;
    private volatile boolean shipRadioEffect = true;
    private volatile boolean lowerMusicWhileSpeaking = true;

    private static volatile MethodHandle lunaGetBoolean;
    private static volatile MethodHandle lunaGetDouble;
    private static volatile MethodHandle lunaGetString;
    private static volatile MethodHandle lunaGetInt;
    private static volatile boolean lunaChecked = false;

    public void reloadFromLuna() {
        ensureLunaHandles();
        if (lunaGetBoolean != null) {
            Boolean bEnabled = asBoolean(SafeInvoke.call(lunaGetBoolean, MOD_ID, "enabled"));
            if (bEnabled != null) enabled = bEnabled;

            Boolean bAuto = asBoolean(SafeInvoke.call(lunaGetBoolean, MOD_ID, "autoPlay"));
            if (bAuto != null) autoPlay = bAuto;

            Boolean bSplit = asBoolean(SafeInvoke.call(lunaGetBoolean, MOD_ID, "splitNarrator"));
            if (bSplit != null) splitNarrator = bSplit;

            Boolean bMini = asBoolean(SafeInvoke.call(lunaGetBoolean, MOD_ID, "showMiniPlayer"));
            if (bMini != null) showMiniPlayer = bMini;

            Boolean bSkip = asBoolean(SafeInvoke.call(lunaGetBoolean, MOD_ID, "skipSystemStatusLines"));
            if (bSkip != null) skipSystemStatusLines = bSkip;

            Boolean bRadio = asBoolean(SafeInvoke.call(lunaGetBoolean, MOD_ID, "shipRadioEffect"));
            if (bRadio != null) shipRadioEffect = bRadio;

            Boolean bLower = asBoolean(SafeInvoke.call(lunaGetBoolean, MOD_ID, "lowerMusicWhileSpeaking"));
            if (bLower != null) lowerMusicWhileSpeaking = bLower;

            Boolean bDebug = asBoolean(SafeInvoke.call(lunaGetBoolean, MOD_ID, "debugLogging"));
            if (bDebug != null) debugLogging = bDebug;

            Boolean bAccess = asBoolean(SafeInvoke.call(lunaGetBoolean, MOD_ID, "accessibilityMode"));
            if (bAccess != null) {
                if (accessibilityOverride != null && !bAccess.equals(lunaAccessibilityAtToggle)) {
                    accessibilityOverride = null; // the setting itself changed since the quick toggle: it wins again
                }
                lunaAccessibilityLast = bAccess;
                accessibilityMode = accessibilityOverride != null ? accessibilityOverride : bAccess;
            }

            Boolean bAuto2 = asBoolean(SafeInvoke.call(lunaGetBoolean, MOD_ID, "accessibilityReadOptionsAuto"));
            if (bAuto2 != null) accessibilityReadOptionsAuto = bAuto2;

            Boolean bHover = asBoolean(SafeInvoke.call(lunaGetBoolean, MOD_ID, "accessibilityReadHover"));
            if (bHover != null) accessibilityReadHover = bHover;

            Boolean bConfirm = asBoolean(SafeInvoke.call(lunaGetBoolean, MOD_ID, "accessibilityConfirmClick"));
            if (bConfirm != null) accessibilityConfirmClick = bConfirm;

            Boolean bAnnounce = asBoolean(SafeInvoke.call(lunaGetBoolean, MOD_ID, "accessibilityAnnounceDialog"));
            if (bAnnounce != null) accessibilityAnnounceDialog = bAnnounce;

            Boolean bButton = asBoolean(SafeInvoke.call(lunaGetBoolean, MOD_ID, "accessibilityChoicesButton"));
            if (bButton != null) accessibilityChoicesButton = bButton;
        }
        if (lunaGetInt != null) {
            Object rawKey = SafeInvoke.call(lunaGetInt, MOD_ID, "accessibilityToggleKey");
            if (rawKey instanceof Number n && n.intValue() >= 0) {
                accessibilityToggleKey = n.intValue();
            }
        }
        if (lunaGetDouble != null) {
            Double dVol = asDouble(SafeInvoke.call(lunaGetDouble, MOD_ID, "volume"));
            if (dVol != null) {
                volume = clamp01(dVol.floatValue());
            }
        }
        if (lunaGetString != null) {
            Object rawUrl = SafeInvoke.call(lunaGetString, MOD_ID, "voiceEngineUrl");
            if (rawUrl instanceof String s && !s.trim().isEmpty()) {
                sidecarUrl = normalizeUrl(s);
            }
            Object rawVoice = SafeInvoke.call(lunaGetString, MOD_ID, "narratorVoice");
            if (rawVoice instanceof String s && !s.trim().isEmpty()) {
                narratorVoice = s.trim();
            }
            Object rawQuality = SafeInvoke.call(lunaGetString, MOD_ID, "voiceQuality");
            if (rawQuality instanceof String s && !s.trim().isEmpty()) {
                voiceQuality = s.trim();
            }
        }
    }

    private static void ensureLunaHandles() {
        if (lunaChecked) {
            return;
        }
        lunaChecked = true;
        Class<?> lunaCls = SafeInvoke.classOrNull("lunalib.lunaSettings.LunaSettings");
        if (lunaCls != null) {
            lunaGetBoolean = SafeInvoke.staticStringString(lunaCls, "getBoolean", Boolean.class, boolean.class);
            lunaGetDouble = SafeInvoke.staticStringString(lunaCls, "getDouble", Double.class, double.class);
            lunaGetString = SafeInvoke.staticStringString(lunaCls, "getString", String.class);
            lunaGetInt = SafeInvoke.staticStringString(lunaCls, "getInt", Integer.class, int.class);
        }
    }

    private static Boolean asBoolean(Object obj) {
        return obj instanceof Boolean b ? b : null;
    }

    private static Double asDouble(Object obj) {
        return obj instanceof Number n ? n.doubleValue() : null;
    }

    public static float clamp01(float v) {
        if (Float.isNaN(v)) return 0.85f;
        return Math.max(0.0f, Math.min(1.0f, v));
    }

    public static String normalizeUrl(String url) {
        String trimmed = url == null ? DEFAULT_SIDECAR_URL : url.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed.isEmpty() ? DEFAULT_SIDECAR_URL : trimmed;
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public boolean isAutoPlay() { return autoPlay; }
    public void setAutoPlay(boolean autoPlay) { this.autoPlay = autoPlay; }

    public boolean isSplitNarrator() { return splitNarrator; }
    public void setSplitNarrator(boolean splitNarrator) { this.splitNarrator = splitNarrator; }

    public boolean isShowMiniPlayer() { return showMiniPlayer; }
    public void setShowMiniPlayer(boolean showMiniPlayer) { this.showMiniPlayer = showMiniPlayer; }

    public float getVolume() { return volume; }
    public void setVolume(float volume) { this.volume = clamp01(volume); }

    public String getSidecarUrl() { return sidecarUrl; }
    public void setSidecarUrl(String sidecarUrl) { this.sidecarUrl = normalizeUrl(sidecarUrl); }

    public boolean isSkipSystemStatusLines() { return skipSystemStatusLines; }
    public void setSkipSystemStatusLines(boolean skip) { this.skipSystemStatusLines = skip; }

    public String getNarratorVoice() { return narratorVoice; }
    public void setNarratorVoice(String name) {
        this.narratorVoice = (name == null || name.trim().isEmpty()) ? DEFAULT_NARRATOR_VOICE : name.trim();
    }

    /** The Voice Engine voice id for the Narrator voice the player picked in the settings. */
    public String getNarratorVoiceId() {
        return narratorVoiceIdFor(narratorVoice);
    }

    /** Maps a settings name ("Gritty Veteran") or a voice id to a Narrator voice id; unknown values use the default Narrator. */
    public static String narratorVoiceIdFor(String nameOrId) {
        if (nameOrId != null) {
            String wanted = nameOrId.trim();
            for (int i = 0; i < NARRATOR_VOICE_NAMES.length; i++) {
                if (NARRATOR_VOICE_NAMES[i].equalsIgnoreCase(wanted) || NARRATOR_VOICE_IDS[i].equalsIgnoreCase(wanted)) {
                    return NARRATOR_VOICE_IDS[i];
                }
            }
        }
        return NARRATOR_VOICE_IDS[0];
    }

    /** Vision Impaired Mode: reads dialog choices aloud. Off unless the player turns it on. */
    public boolean isAccessibilityMode() { return accessibilityMode; }
    public void setAccessibilityMode(boolean on) { this.accessibilityMode = on; }

    /** The key that switches Vision Impaired Mode on and off during the campaign (0 = no key). Default F7. */
    public int getAccessibilityToggleKey() { return accessibilityToggleKey; }
    public void setAccessibilityToggleKey(int key) { this.accessibilityToggleKey = Math.max(0, key); }

    /**
     * Quick toggle: flips Vision Impaired Mode right now and, when LunaLib is installed, saves the new value
     * so it also shows in the settings page. Returns the new state.
     */
    public synchronized boolean toggleAccessibilityMode() {
        boolean next = !accessibilityMode;
        accessibilityOverride = next;
        lunaAccessibilityAtToggle = lunaAccessibilityLast;
        accessibilityMode = next;
        saveAccessibilityToLuna(next);
        return next;
    }

    /** Writes the Vision Impaired Mode value into LunaLib's saved settings. Fails quietly if LunaLib is missing or changes. */
    private static void saveAccessibilityToLuna(boolean on) {
        try {
            Class<?> loader = SafeInvoke.classOrNull("lunalib.backend.ui.settings.LunaSettingsLoader");
            if (loader == null) {
                return;
            }
            Object all = SafeInvoke.call(SafeInvoke.statik(loader, "getSettings", java.util.Map.class));
            if (!(all instanceof java.util.Map<?, ?> map)) {
                return;
            }
            Object data = map.get(MOD_ID);
            if (data == null) {
                return;
            }
            MethodHandle put = SafeInvoke.virtual(data.getClass(), "put", org.json.JSONObject.class, String.class, boolean.class);
            MethodHandle save = SafeInvoke.virtual(data.getClass(), "save", void.class);
            if (put != null && save != null) {
                SafeInvoke.call(put, data, "accessibilityMode", on);
                SafeInvoke.call(save, data);
            }
        } catch (Throwable t) {
            // the toggle still works for this session
        }
    }

    public boolean isAccessibilityReadOptionsAuto() { return accessibilityReadOptionsAuto; }
    public void setAccessibilityReadOptionsAuto(boolean on) { this.accessibilityReadOptionsAuto = on; }

    public boolean isAccessibilityReadHover() { return accessibilityReadHover; }
    public void setAccessibilityReadHover(boolean on) { this.accessibilityReadHover = on; }

    public boolean isAccessibilityConfirmClick() { return accessibilityConfirmClick; }
    public void setAccessibilityConfirmClick(boolean on) { this.accessibilityConfirmClick = on; }

    public boolean isAccessibilityAnnounceDialog() { return accessibilityAnnounceDialog; }
    public void setAccessibilityAnnounceDialog(boolean on) { this.accessibilityAnnounceDialog = on; }

    public boolean isAccessibilityChoicesButton() { return accessibilityChoicesButton; }
    public void setAccessibilityChoicesButton(boolean on) { this.accessibilityChoicesButton = on; }

    // Each part of Vision Impaired Mode only runs when the main switch (or the quick switch key) is on
    // AND the player's own setting for that part is on.
    public boolean wantsDialogAnnouncement() { return accessibilityMode && accessibilityAnnounceDialog; }
    public boolean wantsChoicesReadAutomatically() { return accessibilityMode && accessibilityReadOptionsAuto; }
    public boolean wantsChoiceUnderMouseRead() { return accessibilityMode && accessibilityReadHover; }
    public boolean wantsChosenOptionConfirmed() { return accessibilityMode && accessibilityConfirmClick; }
    public boolean wantsChoicesButton() { return accessibilityMode && accessibilityChoicesButton; }

    public String getVoiceQuality() { return voiceQuality; }
    public void setVoiceQuality(String name) {
        this.voiceQuality = (name == null || name.trim().isEmpty()) ? DEFAULT_VOICE_QUALITY : name.trim();
    }

    /** The Voice Engine's name for the chosen Voice Quality: "1.7b" (Quality) or "0.6b" (Fast / Low VRAM). */
    public String getModelSize() { return modelSizeFor(voiceQuality); }

    /** Maps a settings name ("Fast / Low VRAM (0.6B)") or a Voice Engine name to "1.7b" or "0.6b"; unknown values use Quality. */
    public static String modelSizeFor(String nameOrSize) {
        if (nameOrSize != null) {
            String wanted = nameOrSize.trim();
            for (int i = 0; i < VOICE_QUALITY_NAMES.length; i++) {
                if (VOICE_QUALITY_NAMES[i].equalsIgnoreCase(wanted) || VOICE_QUALITY_SIZES[i].equalsIgnoreCase(wanted)) {
                    return VOICE_QUALITY_SIZES[i];
                }
            }
            String lower = wanted.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("0.6") || lower.contains("fast") || lower.contains("low vram")) {
                return "0.6b";
            }
        }
        return "1.7b";
    }

    /** Ship Radio Effect: a subtle cockpit-radio sound on ship hails and comm transmissions. On by default. */
    public boolean isShipRadioEffect() { return shipRadioEffect; }
    public void setShipRadioEffect(boolean on) { this.shipRadioEffect = on; }

    /** Lower Music While Speaking: Starsector's music is gently lowered while a voice speaks. On by default. */
    public boolean isLowerMusicWhileSpeaking() { return lowerMusicWhileSpeaking; }
    public void setLowerMusicWhileSpeaking(boolean on) { this.lowerMusicWhileSpeaking = on; }

    public boolean isDebugLogging() { return debugLogging; }
    public void setDebugLogging(boolean debugLogging) { this.debugLogging = debugLogging; }
}
