package com.makethefuture.voicesofthesector;

import java.util.List;

import com.fs.starfarer.api.combat.BaseEveryFrameCombatPlugin;
import com.fs.starfarer.api.input.InputEventAPI;

/**
 * Lets the Narrator Voice sample play the moment a voice is clicked in LunaLib's settings while the player is on the
 * main menu (no campaign is running there, so the campaign script cannot do it). The game runs this tiny plugin on
 * the main menu screen and in battles; it only looks at the settings page and does nothing the rest of the time.
 */
public final class MenuPreviewPlugin extends BaseEveryFrameCombatPlugin {

    @Override
    public void advance(float amount, List<InputEventAPI> events) {
        VoiceoverModPlugin.pollNarratorPreview(amount);
    }
}
