package com.makethefuture.voicesofthesector;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.util.List;

/**
 * Reads which Narrator Voice is selected on LunaLib's open settings page.
 *
 * LunaLib has no "a choice was clicked" event, so the page's own list of option widgets is looked at (through
 * MethodHandles, never java.lang.reflect). Everything here fails quietly: if LunaLib is missing or changes, the
 * lookup just returns null and the sample still plays when Save All is pressed.
 */
final class LunaVoicePicker implements NarratorLivePreview.Source {

    static final String NARRATOR_FIELD_ID = "narratorVoice";

    private static final String PANEL_CLASS = "lunalib.backend.ui.settings.LunaSettingsUISettingsPanel";
    private static final String COMPANION_CLASS = PANEL_CLASS + "$Companion";
    private static final String RADIO_CLASS = "lunalib.backend.ui.components.LunaUIRadioButton";

    private boolean resolved = false;
    private boolean available = false;
    private Class<?> radioClass;
    private MethodHandle companionGetter;
    private MethodHandle addedElements;
    private MethodHandle getGroup;
    private MethodHandle getValue;
    private MethodHandle getKey;

    @Override
    public synchronized String selectedVoice() {
        try {
            if (!resolved) {
                resolve();
            }
            if (!available) {
                return null;
            }
            Object companion = SafeInvoke.call(companionGetter);
            if (companion == null) {
                return null;
            }
            Object list = SafeInvoke.call(addedElements, companion);
            if (!(list instanceof List<?> elements) || elements.isEmpty()) {
                return null;
            }
            for (Object element : new java.util.ArrayList<Object>(elements)) {
                if (element == null || !radioClass.isInstance(element)) {
                    continue;
                }
                if (!NARRATOR_FIELD_ID.equals(SafeInvoke.call(getGroup, element))) {
                    continue;
                }
                if (!belongsToThisMod(SafeInvoke.call(getKey, element))) {
                    continue;
                }
                Object value = SafeInvoke.call(getValue, element);
                return value instanceof String s && !s.trim().isEmpty() ? s.trim() : null;
            }
        } catch (Throwable t) {
            // never let a settings-page change break the game
        }
        return null;
    }

    private static boolean belongsToThisMod(Object settingsData) {
        if (settingsData == null) {
            return false;
        }
        MethodHandle modId = SafeInvoke.virtual(settingsData.getClass(), "getModID", String.class);
        return VoiceoverConfig.MOD_ID.equals(SafeInvoke.call(modId, settingsData));
    }

    private void resolve() {
        resolved = true;
        Class<?> panel = SafeInvoke.classOrNull(PANEL_CLASS);
        Class<?> companion = SafeInvoke.classOrNull(COMPANION_CLASS);
        radioClass = SafeInvoke.classOrNull(RADIO_CLASS);
        if (panel == null || companion == null || radioClass == null) {
            return;
        }
        companionGetter = SafeInvoke.staticGetter(panel, "Companion", companion);
        addedElements = SafeInvoke.virtual(companion, "getAddedElements", List.class);
        getGroup = SafeInvoke.virtual(radioClass, "getGroup", String.class);
        getValue = SafeInvoke.virtual(radioClass, "getValue", String.class);
        getKey = SafeInvoke.virtual(radioClass, "getKey", Object.class);
        available = companionGetter != null && addedElements != null && getGroup != null && getValue != null && getKey != null;
    }

    static boolean handlesAvailableForTests() {
        LunaVoicePicker p = new LunaVoicePicker();
        p.resolve();
        return p.available;
    }
}
