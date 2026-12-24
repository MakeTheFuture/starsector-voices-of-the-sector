package com.makethefuture.voicesofthesector;

import lunalib.lunaSettings.LunaSettings;
import lunalib.lunaSettings.LunaSettingsListener;

/**
 * Tells the mod when the player presses Save All in LunaLib's settings (works from the main menu too).
 * Only loaded when LunaLib is installed; the mod plugin guards the registration.
 */
public final class VoiceoverLunaListener implements LunaSettingsListener {

    @Override
    public void settingsChanged(String modID) {
        if (VoiceoverConfig.MOD_ID.equals(modID)) {
            VoiceoverModPlugin.onSettingsSaved();
        }
    }

    static void register() {
        if (!LunaSettings.hasSettingsListenerOfClass(VoiceoverLunaListener.class)) {
            LunaSettings.addSettingsListener(new VoiceoverLunaListener());
        }
    }
}
