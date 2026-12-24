package com.makethefuture.voicesofthesector;

import java.awt.Color;
import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.List;

import org.apache.log4j.Logger;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import com.fs.starfarer.api.EveryFrameScript;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.BaseCampaignEventListener;
import com.fs.starfarer.api.campaign.CampaignFleetAPI;
import com.fs.starfarer.api.campaign.CampaignUIAPI;
import com.fs.starfarer.api.campaign.InteractionDialogAPI;
import com.fs.starfarer.api.campaign.OptionPanelAPI;
import com.fs.starfarer.api.campaign.SectorEntityToken;
import com.fs.starfarer.api.campaign.TextPanelAPI;
import com.fs.starfarer.api.characters.ImportantPeopleAPI.PersonDataAPI;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.campaign.CommDirectoryEntryAPI;
import com.fs.starfarer.api.campaign.VisualPanelAPI;
import com.fs.starfarer.api.impl.campaign.intel.bar.PortsideBarEvent;
import com.fs.starfarer.api.impl.campaign.intel.bar.events.BarEventManager;
import com.fs.starfarer.api.impl.campaign.intel.bar.events.BaseBarEventWithPerson;
import com.fs.starfarer.api.impl.campaign.missions.hub.HubMission;
import com.fs.starfarer.api.impl.campaign.missions.hub.HubMissionBarEventWrapper;
import com.fs.starfarer.api.ui.ButtonAPI;
import com.fs.starfarer.api.ui.LabelAPI;
import com.fs.starfarer.api.ui.PositionAPI;
import com.fs.starfarer.api.ui.UIComponentAPI;
import com.fs.starfarer.api.ui.UIPanelAPI;
import com.fs.starfarer.api.util.Misc;

/**
 * Watches active Starsector InteractionDialogAPI sessions, extracts new paragraphs
 * from TextPanelAPI using ScriptClassLoader-safe MethodHandles, resolves the active
 * speaker's lore voice profile, splits narration vs. quoted speech, and manages the
 * top-anchored Spoken-style VoiceoverMiniPlayer.
 */
public final class DialogWatcherScript extends BaseCampaignEventListener implements EveryFrameScript {

    private static final Logger log = Logger.getLogger(DialogWatcherScript.class);

    private final VoiceoverConfig config;
    private final VoicePlaybackEngine engine;

    private final DialogLineFilter.OptionMemory optionMemory = new DialogLineFilter.OptionMemory();
    private InteractionDialogAPI lastDialog = null;
    private int seenParagraphCount = 0;
    private VoiceoverMiniPlayer miniPlayer = null;
    private float configRefreshTimer = 0f;

    // Vision Impaired Mode
    private final AccessibilityReader.ChoiceAnnouncer choiceAnnouncer = new AccessibilityReader.ChoiceAnnouncer();
    private final AccessibilityReader.HoverTracker hoverTracker = new AccessibilityReader.HoverTracker();
    private final AccessibilityReader.HoverDetector hoverDetector = new AccessibilityReader.HoverDetector();
    private final AccessibilityReader.KeyEdge toggleKeyEdge = new AccessibilityReader.KeyEdge();
    private List<AccessibilityReader.Option> currentChoices = new ArrayList<>();
    private int hoveredChoice = -1;
    private String choicesSignature = "";
    private final AccessibilityReader.SpeakerAnnouncer speakerAnnouncer = new AccessibilityReader.SpeakerAnnouncer();
    private boolean newTextThisFrame = false;
    private boolean newScreenThisFrame = false;
    private boolean miniPlayerForAccessibility = false;
    private long lastAccessibilityNanos = 0L;
    private int lastMouseX = Integer.MIN_VALUE;
    private int lastMouseY = Integer.MIN_VALUE;
    private final ForegroundPopup.Gate popupGate = new ForegroundPopup.Gate();
    private String pendingNotice = null;

    // v0.4.0: Ship Radio Effect, hint popup reading and Voice Quality
    private final RadioEffectGate.ConversationLink conversationLink = new RadioEffectGate.ConversationLink();
    private final HintPopupReader.Once hintOnce = new HintPopupReader.Once();
    private final VoiceQualitySync voiceQualitySync = new VoiceQualitySync();

    public DialogWatcherScript(VoiceoverConfig config, VoicePlaybackEngine engine) {
        super(false);
        this.config = config;
        this.engine = engine;
    }

    @Override
    public void reportShownInteractionDialog(InteractionDialogAPI dialog) {
        if (dialog != lastDialog) {
            lastDialog = dialog;
            seenParagraphCount = 0;
            optionMemory.clear();
        }
    }

    @Override
    public boolean isDone() {
        return false;
    }

    @Override
    public boolean runWhilePaused() {
        return true;
    }

    @Override
    public void advance(float amount) {
        configRefreshTimer += amount;
        if (configRefreshTimer >= 1.0f) {
            configRefreshTimer = 0f;
            config.reloadFromLuna();
        }

        if (!config.isEnabled()) {
            if (miniPlayer != null && miniPlayer.isMounted()) {
                miniPlayer.detach();
            }
            return;
        }

        if (Global.getSector() == null || Global.getSector().getCampaignUI() == null) {
            return;
        }

        pollQuickToggleKey();
        VoiceoverModPlugin.pollNarratorPreview(amount);
        voiceQualitySync.poll(config.getSidecarUrl(), config.getModelSize()); // tell the Voice Engine the chosen Voice Quality

        CampaignUIAPI ui = Global.getSector().getCampaignUI();
        InteractionDialogAPI dialog = ui.getCurrentInteractionDialog();

        lowerMusicWhileSpeaking(ui);

        if (dialog == null) {
            if (lastDialog != null) {
                onDialogClosed();
            }
            pendingNotice = null;
            hideMiniPlayer();
            // Tutorial / hint popups appear on the campaign screen, outside any conversation.
            if (config.isAccessibilityMode()) {
                pollHintPopups();
            } else {
                hintOnce.reset();
            }
            return;
        }
        hintOnce.reset();

        if (dialog != lastDialog) {
            if (lastDialog != null) {
                engine.stopAndClear(); // one dialog replaced another: drop the old one's speech
            }
            lastDialog = dialog;
            seenParagraphCount = 0;
            optionMemory.clear();
            popupGate.reset();
            engine.endDialogQuiet(); // a new conversation is spoken normally again
            conversationLink.reset();
        }

        if (config.wantsDialogAnnouncement()) {
            announceDialogOpened(dialog);
        } else {
            speakerAnnouncer.reset();
        }

        if (config.isShowMiniPlayer()) {
            ensureMiniPlayer();
            if (dialog instanceof UIPanelAPI dialogPanel) {
                miniPlayer.attachTo(dialogPanel, 8f);
            } else if (Global.getSettings().getScreenPanel() != null) {
                miniPlayer.attachTo(Global.getSettings().getScreenPanel(), 8f);
            }
        } else if (miniPlayer != null && miniPlayer.isMounted()) {
            miniPlayer.detach();
        }

        if (pendingNotice != null) {
            if (miniPlayer != null && miniPlayer.isMounted()) {
                miniPlayer.showNotice(pendingNotice, VoiceoverMiniPlayer.NOTICE_SECONDS);
            }
            pendingNotice = null;
        }

        newTextThisFrame = false;
        newScreenThisFrame = false;
        pollNewParagraphs(dialog);

        boolean confirming = isConfirming(dialog);
        ForegroundPopup.Popup popup = null;
        if (config.isAccessibilityMode() || (confirming && config.isAutoPlay())) {
            popup = findForegroundPopup(dialog, confirming);
        }
        if (config.isAccessibilityMode()) {
            pollAccessibility(dialog, popup);
        } else {
            if (!choicesSignature.isEmpty()) {
                resetAccessibilityState();
            }
            pollConfirmationOnly(popup);
        }
    }

    /** The dialog just closed: stop talking and take the mini player off the screen on this very frame. */
    private void onDialogClosed() {
        lastDialog = null;
        speakerAnnouncer.reset();
        resetAccessibilityState();
        popupGate.reset();
        seenParagraphCount = 0;
        optionMemory.clear();
        engine.stopAndClear();
        engine.endDialogQuiet();
        conversationLink.reset();
        hideMiniPlayer();
    }

    private void hideMiniPlayer() {
        if (miniPlayer != null && miniPlayer.isMounted()) {
            miniPlayer.detach();
        }
    }

    private void ensureMiniPlayer() {
        boolean wantChoicesButton = config.wantsChoicesButton();
        if (miniPlayer != null && miniPlayerForAccessibility != wantChoicesButton) {
            miniPlayer.detach(); // the Choices button appears or disappears: build the player again
            miniPlayer = null;
        }
        if (miniPlayer == null) {
            miniPlayerForAccessibility = wantChoicesButton;
            miniPlayer = new VoiceoverMiniPlayer(engine, wantChoicesButton ? this::readChoicesNow : null);
        }
    }

    private void pollNewParagraphs(InteractionDialogAPI dialog) {
        TextPanelAPI textPanel = dialog.getTextPanel();
        if (textPanel == null) {
            return;
        }

        // Remember which option buttons are on screen so a clicked option echoed into the text is never read aloud.
        List<String> optionTexts = extractOptionTexts(dialog);
        boolean screenReplaced = optionMemory.update(optionTexts);
        boolean remoteTransmission = conversationLink.update(
                dialog.getInteractionTarget() instanceof CampaignFleetAPI, optionTexts);

        List<String> paragraphs = extractParagraphTexts(textPanel);
        boolean textCleared = paragraphs.size() < seenParagraphCount;
        if (textCleared) {
            // TextPanel was cleared for a new dialog page
            seenParagraphCount = 0;
        }
        if (paragraphs.size() <= seenParagraphCount) {
            if (textCleared) {
                engine.stopAndClear();
                newScreenThisFrame = true;
            }
            return;
        }
        newTextThisFrame = true;

        PersonAPI activePerson = resolveActivePerson(dialog);
        SpeakerInfo speaker = SpeakerInfo.fromPersonAPI(activePerson);
        boolean hasSpeaker = speaker != null;

        List<String> newParagraphs = new ArrayList<>(paragraphs.subList(seenParagraphCount, paragraphs.size()));
        DialogLineFilter.Plan plan = DialogLineFilter.plan(
                newParagraphs, optionMemory, config.isSkipSystemStatusLines(), screenReplaced, textCleared);
        seenParagraphCount = paragraphs.size();

        if (config.isDebugLogging()) {
            for (String s : plan.skippedChoices) {
                log.info("VoicesOfTheSector: skipped clicked option: " + s);
            }
            for (String s : plan.skippedStatus) {
                log.info("VoicesOfTheSector: skipped status line: " + s);
            }
        }

        if (plan.flushOldSpeech) {
            engine.stopAndClear(); // jump straight to the new screen's text
            newScreenThisFrame = true;
        }

        if (config.wantsChosenOptionConfirmed() && !plan.skippedChoices.isEmpty()) {
            String confirm = AccessibilityReader.formatConfirm(plan.skippedChoices.get(plan.skippedChoices.size() - 1));
            if (!confirm.isEmpty()) {
                engine.enqueue(narratorRequest(confirm));
            }
        }

        List<SpeakRequest> batch = new ArrayList<>();
        for (String para : plan.speak) {
            addSpeakRequests(batch, para, speaker, hasSpeaker, remoteTransmission);
        }
        if (config.isAutoPlay() && !batch.isEmpty()) {
            engine.enqueueAll(batch);
        }
    }

    private void addSpeakRequests(List<SpeakRequest> batch, String para, SpeakerInfo speaker, boolean hasSpeaker,
                                  boolean remoteTransmission) {
        List<DialogTextSplitter.TextSegment> segments =
                DialogTextSplitter.split(para, config.isSplitNarrator(), hasSpeaker);
        for (DialogTextSplitter.TextSegment seg : segments) {
            boolean isNarrator = (seg.getType() == DialogTextSplitter.SegmentType.NARRATION) || !hasSpeaker;
            if (engine.getIgnoreList().isIgnored(seg.getText())) {
                if (config.isDebugLogging()) {
                    log.info("VoicesOfTheSector: skipped ignored line: " + seg.getText());
                }
                continue;
            }
            String voiceId = VoiceProfileResolver.resolve(speaker, isNarrator, config.getNarratorVoiceId());
            SpeakRequest req = new SpeakRequest(
                    seg.getText(),
                    voiceId,
                    "neutral",
                    isNarrator,
                    isNarrator ? SpeakerInfo.NARRATOR : speaker
            );
            req.withRadioEffect(RadioEffectGate.shouldApply(config.isShipRadioEffect(), config.isAccessibilityMode(),
                    isNarrator, false, remoteTransmission));
            batch.add(req);
            if (config.isDebugLogging()) {
                log.info("VoicesOfTheSector: queued [" + voiceId + "] " + seg.getText());
            }
        }
    }

    // ------------------------------------------------------------------ v0.4.0: music and hint popups

    /** Lower Music While Speaking: asked every frame while a voice is heard; the game brings the music back by itself. */
    private void lowerMusicWhileSpeaking(CampaignUIAPI ui) {
        try {
            if (MusicDucking.shouldLowerMusic(config.isLowerMusicWhileSpeaking(), config.isEnabled(),
                    engine.isAudiblyPlaying(), false, false)) {
                ui.suppressMusic(MusicDucking.DUCKED_MUSIC_LEVEL);
            }
        } catch (Throwable ignored) {
            // never let a music problem reach the game
        }
    }

    /** Vision Impaired Mode: reads a tutorial / hint popup on the campaign screen aloud, once per popup. */
    private void pollHintPopups() {
        try {
            UIPanelAPI screen = Global.getSettings().getScreenPanel();
            if (screen == null) {
                return;
            }
            int[] budget = {1500};
            HintPopupReader.Node root = toHintNode(screen, 0, budget);
            String text = hintOnce.update(HintPopupReader.find(root));
            if (text != null && !text.isEmpty()) {
                engine.speakImmediate(java.util.Collections.singletonList(narratorRequest(text)));
            }
        } catch (Throwable ignored) {
            // a popup we cannot read is simply not read
        }
    }

    /** Copies a screen control (and what it holds) into the plain description the hint reader understands. */
    private static HintPopupReader.Node toHintNode(UIComponentAPI comp, int depth, int[] budget) {
        budget[0]--;
        PositionAPI pos = comp.getPosition();
        float y = pos != null ? pos.getY() : 0f;
        HintPopupReader.Node node;
        if (comp instanceof ButtonAPI b) {
            // The game draws tick boxes as buttons; the "Don't show this again" text tells them apart.
            HintPopupReader.Type type = HintPopupReader.isDontShowAgain(b.getText())
                    ? HintPopupReader.Type.CHECKBOX : HintPopupReader.Type.BUTTON;
            node = new HintPopupReader.Node(type, b.getText(), b.isChecked(), comp, y);
        } else if (comp instanceof LabelAPI l) {
            node = new HintPopupReader.Node(HintPopupReader.Type.LABEL, l.getText(), false, comp, y);
        } else {
            node = new HintPopupReader.Node(HintPopupReader.Type.PANEL, "", false, comp, y);
        }
        if (comp instanceof UIPanelAPI panel && depth < 12 && budget[0] > 0) {
            List<UIComponentAPI> children = panel.getChildrenCopy2();
            if (children != null) {
                for (UIComponentAPI c : children) {
                    if (c != null && budget[0] > 0) {
                        node.children.add(toHintNode(c, depth + 1, budget));
                    }
                }
            }
        }
        return node;
    }

    // ------------------------------------------------------------------ Vision Impaired Mode

    private SpeakRequest narratorRequest(String text) {
        String voiceId = VoiceProfileResolver.resolve(null, true, config.getNarratorVoiceId());
        return new SpeakRequest(text, voiceId, "neutral", true, SpeakerInfo.NARRATOR).asInterfaceLine();
    }

    /**
     * The quick toggle key (F7 by default) switches Vision Impaired Mode on or off from anywhere in the campaign
     * and says so aloud. It fires once per key press, never repeatedly while the key is held.
     */
    private void pollQuickToggleKey() {
        int key = config.getAccessibilityToggleKey();
        if (key <= 0) {
            toggleKeyEdge.update(false);
            return;
        }
        if (toggleKeyEdge.update(Keyboard.isKeyDown(key))) {
            boolean on = config.toggleAccessibilityMode();
            engine.speakImmediate(java.util.Collections.singletonList(
                    narratorRequest(AccessibilityReader.formatModeToggle(on))));
            // Also show it, for anyone who cannot hear it (sound muted or paused): a message on the campaign
            // screen and, while a conversation is open, a few seconds on the floating player's status line.
            Color color = on ? Misc.getPositiveHighlightColor() : Misc.getNegativeHighlightColor();
            Global.getSector().getCampaignUI().addMessage(AccessibilityReader.formatModeToggleMessage(on), color);
            pendingNotice = AccessibilityReader.formatModeToggle(on);
        }
    }

    private void resetAccessibilityState() {
        choiceAnnouncer.markNewScreen();
        hoverTracker.reset();
        hoverDetector.reset();
        currentChoices = new ArrayList<>();
        hoveredChoice = -1;
        choicesSignature = "";
        lastAccessibilityNanos = 0L;
    }

    /**
     * Says who the player is talking to when a dialog opens, and again whenever a different character comes on
     * the line during that dialog (opening a comm link, picking someone in the Comm Directory).
     * A character is announced as "<Faction> <Role> <Name>"; with nobody on the line, the place is named instead.
     */
    private void announceDialogOpened(InteractionDialogAPI dialog) {
        PersonAPI person = resolveAnnouncedPerson(dialog);
        if (!speakerAnnouncer.update(dialog, personKey(person))) {
            return;
        }
        String text;
        if (person != null) {
            String name = person.getNameString();
            if ((name == null || name.trim().isEmpty()) && person.getName() != null) {
                name = person.getName().getFullName();
            }
            String faction = person.getFaction() != null ? person.getFaction().getDisplayName() : null;
            text = AccessibilityReader.formatPersonAnnouncement(faction, person.getPost(), person.getRank(), name);
        } else {
            String place = "";
            if (dialog.getInteractionTarget() != null && dialog.getInteractionTarget().getName() != null) {
                place = dialog.getInteractionTarget().getName();
            }
            text = AccessibilityReader.formatDialogOpened(place);
        }
        if (!text.isEmpty()) {
            engine.enqueue(narratorRequest(text));
        }
    }

    /**
     * The character on the line right now: the dialog's active person, or a fleet's commander (shown on screen
     * when you meet a fleet). A station or planet with nobody on the line has no character.
     */
    private static PersonAPI resolveAnnouncedPerson(InteractionDialogAPI dialog) {
        PersonAPI displayed = findDisplayedPerson(dialog);
        if (displayed != null) {
            return displayed;
        }
        SectorEntityToken target = dialog.getInteractionTarget();
        if (target == null) {
            return null;
        }
        if (target.getActivePerson() != null) {
            return target.getActivePerson();
        }
        if (target instanceof CampaignFleetAPI fleet && fleet.getCommander() != null) {
            return fleet.getCommander();
        }
        return null;
    }

    private static String personKey(PersonAPI person) {
        if (person == null) {
            return null;
        }
        String id = person.getId();
        if (id != null && !id.trim().isEmpty()) {
            return "id:" + id.trim();
        }
        String name = person.getNameString();
        return "name:" + (name == null ? "" : name.trim());
    }

    /** The game says a confirmation window ("are you sure?") is waiting for an answer. */
    private static boolean isConfirming(InteractionDialogAPI dialog) {
        OptionPanelAPI options = dialog.getOptionPanel();
        return options != null && options.getOptionDataBeingConfirmed() != null;
    }

    /** Without Vision Impaired Mode: a confirmation's warning is still read aloud when voiced dialog is on. */
    private void pollConfirmationOnly(ForegroundPopup.Popup popup) {
        ForegroundPopup.Change change = popupGate.update(popup, "");
        if ((change == ForegroundPopup.Change.OPENED || change == ForegroundPopup.Change.CHANGED)
                && popup != null && popup.kind == ForegroundPopup.Kind.CONFIRMATION) {
            String text = ForegroundPopup.announcement(popup, false);
            if (!text.isEmpty()) {
                engine.speakImmediate(java.util.Collections.singletonList(narratorRequest(text)));
            }
        }
    }

    /**
     * The window in front of the conversation, if any. The game adds Comm Directory and confirmation windows as
     * extra child panels of the conversation panel (after the text and the choice buttons), so every child that is
     * not the text, the choices, the visual panel or our own player is a candidate.
     */
    private ForegroundPopup.Popup findForegroundPopup(InteractionDialogAPI dialog, boolean confirming) {
        if (!(dialog instanceof UIPanelAPI dialogPanel)) {
            return null;
        }
        List<UIComponentAPI> kids = dialogPanel.getChildrenCopy2();
        if (kids == null || kids.isEmpty()) {
            return null;
        }
        List<Object> mine = new ArrayList<>();
        mine.add(dialog.getOptionPanel());
        mine.add(dialog.getTextPanel());
        if (dialog.getVisualPanel() != null && dialog.getVisualPanel() != dialog) {
            mine.add(dialog.getVisualPanel());
        }
        if (miniPlayer != null) {
            mine.addAll(miniPlayer.getMountedPanels());
        }
        List<ForegroundPopup.UiNode> candidates = new ArrayList<>();
        int[] budget = {600};
        for (UIComponentAPI kid : kids) {
            if (kid == null || kid == dialog || containsAny(kid, mine, 0)) {
                continue;
            }
            candidates.add(toNode(kid, 0, budget));
        }
        return ForegroundPopup.find(candidates, confirming);
    }

    private static boolean containsAny(UIComponentAPI comp, List<Object> targets, int depth) {
        for (Object t : targets) {
            if (t != null && t == comp) {
                return true;
            }
        }
        if (depth > 8 || !(comp instanceof UIPanelAPI panel)) {
            return false;
        }
        List<UIComponentAPI> children = panel.getChildrenCopy2();
        if (children != null) {
            for (UIComponentAPI c : children) {
                if (c != null && containsAny(c, targets, depth + 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static HoverHitTest.Rect rectOf(UIComponentAPI comp) {
        PositionAPI pos = comp.getPosition();
        return pos == null ? new HoverHitTest.Rect(0f, 0f, 0f, 0f)
                : new HoverHitTest.Rect(pos.getX(), pos.getY(), pos.getWidth(), pos.getHeight());
    }

    /** Copies a game control (and what it holds) into the plain description the popup reader understands. */
    private static ForegroundPopup.UiNode toNode(UIComponentAPI comp, int depth, int[] budget) {
        budget[0]--;
        if (comp instanceof ButtonAPI b) {
            return new ForegroundPopup.UiNode(ForegroundPopup.UiNode.Type.BUTTON, b.getText(), b.isEnabled(),
                    b.isHighlighted(), rectOf(comp));
        }
        if (comp instanceof LabelAPI l) {
            return ForegroundPopup.UiNode.label(l.getText(), rectOf(comp));
        }
        ForegroundPopup.UiNode node = ForegroundPopup.UiNode.panel(rectOf(comp));
        if (comp instanceof UIPanelAPI panel && depth < 10 && budget[0] > 0) {
            List<UIComponentAPI> children = panel.getChildrenCopy2();
            if (children != null) {
                for (UIComponentAPI c : children) {
                    if (c != null && budget[0] > 0) {
                        node.children.add(toNode(c, depth + 1, budget));
                    }
                }
            }
        }
        return node;
    }

    /**
     * A window is open in front of the conversation: read it instead of the dimmed choices behind it, and
     * read what is under the mouse in that window.
     */
    private void pollPopup(ForegroundPopup.Popup popup, ForegroundPopup.Change change, float seconds) {
        if (change == ForegroundPopup.Change.OPENED || change == ForegroundPopup.Change.CHANGED) {
            hoverTracker.reset();
            hoverDetector.reset();
            boolean speak;
            boolean withChoices = config.wantsChoicesReadAutomatically();
            if (popup.kind == ForegroundPopup.Kind.COMM_DIRECTORY) {
                speak = withChoices;
            } else if (popup.kind == ForegroundPopup.Kind.CONFIRMATION) {
                speak = true; // the warning is read whenever voiced dialog or Vision Impaired Mode is on
            } else {
                speak = false;
            }
            if (speak) {
                String text = ForegroundPopup.announcement(popup, withChoices);
                if (!text.isEmpty()) {
                    engine.speakImmediate(java.util.Collections.singletonList(narratorRequest(text)));
                }
            }
        }

        int mx = Mouse.getX();
        int my = Mouse.getY();
        boolean mouseMoved = mx != lastMouseX || my != lastMouseY;
        lastMouseX = mx;
        lastMouseY = my;

        int mouseHit = HoverHitTest.firstHit(popup.rects(), mx, my, Global.getSettings().getScreenScaleMult());
        int hovered = hoverDetector.update(mouseHit, popup.highlightedIndex());
        if (config.wantsChoiceUnderMouseRead()) {
            int speakIndex = hoverTracker.update(hovered, mouseMoved || hoverDetector.isKeyboardDriven(), seconds);
            List<String> lines = popup.hoverLines();
            if (speakIndex >= 0 && speakIndex < lines.size() && !lines.get(speakIndex).isEmpty()) {
                engine.speakImmediate(java.util.Collections.singletonList(narratorRequest(lines.get(speakIndex))));
            }
        }
    }

    private void pollAccessibility(InteractionDialogAPI dialog, ForegroundPopup.Popup popup) {
        long now = System.nanoTime();
        float seconds = lastAccessibilityNanos == 0L ? 0f : Math.min(0.25f, (now - lastAccessibilityNanos) / 1_000_000_000f);
        lastAccessibilityNanos = now;

        List<AccessibilityReader.Option> choices = new ArrayList<>();
        List<HoverHitTest.Rect> rects = new ArrayList<>();
        int highlighted = readChoiceButtons(dialog, choices, rects);
        String sig = AccessibilityReader.signature(choices);

        // A window in front of the conversation (Comm Directory, confirmation): it is the only thing read, and the
        // dimmed choices behind it are left alone until it closes.
        ForegroundPopup.Change popupChange = popupGate.update(popup, choicesSignature);
        if (popup != null) {
            pollPopup(popup, popupChange, seconds);
            return;
        }
        if (popupChange == ForegroundPopup.Change.CLOSED) {
            hoverTracker.reset();   // the mouse must move again before anything is read
            hoverDetector.reset();
            // When the choices behind it are the same as before, nothing is read again: the choice reader still
            // remembers what it had already said (or is still waiting to say) from before the window opened.
        }

        boolean changed = !sig.equals(choicesSignature);
        if (changed) {
            choicesSignature = sig;
            hoverTracker.reset();
            hoverDetector.reset();
        }
        currentChoices = choices;

        if (newScreenThisFrame) {
            choiceAnnouncer.markNewScreen();
        }

        int mx = Mouse.getX();
        int my = Mouse.getY();
        boolean mouseMoved = mx != lastMouseX || my != lastMouseY;
        lastMouseX = mx;
        lastMouseY = my;

        // Which choice is the player on? First the mouse cursor against each button's rectangle (the game's own
        // "highlighted" flag only follows the keyboard), then the keyboard highlight as the second signal.
        int mouseHit = HoverHitTest.firstHit(rects, mx, my, Global.getSettings().getScreenScaleMult());
        int hovered = hoverDetector.update(mouseHit, highlighted);
        hoveredChoice = hovered;

        if (config.wantsChoiceUnderMouseRead()) {
            int speakIndex = hoverTracker.update(hovered, mouseMoved || hoverDetector.isKeyboardDriven(), seconds);
            if (speakIndex >= 0) {
                String line = AccessibilityReader.formatHover(choices, speakIndex);
                if (!line.isEmpty()) {
                    // Hovering interrupts whatever is playing right now and speaks the new choice straight away.
                    choiceAnnouncer.markAnnounced(sig);
                    engine.speakImmediate(java.util.Collections.singletonList(narratorRequest(line)));
                    return;
                }
            }
        }

        if (config.wantsChoicesReadAutomatically()) {
            if (choiceAnnouncer.update(sig, newTextThisFrame, seconds)) {
                String all = AccessibilityReader.formatChoices(choices);
                if (!all.isEmpty()) {
                    engine.enqueue(narratorRequest(all));
                }
            }
        } else {
            choiceAnnouncer.markAnnounced(sig);
        }
    }

    /** The "Choices" button: stops what is playing and reads every choice again. */
    void readChoicesNow() {
        if (!config.wantsChoicesButton() || Global.getSector() == null || Global.getSector().getCampaignUI() == null) {
            return;
        }
        InteractionDialogAPI dialog = Global.getSector().getCampaignUI().getCurrentInteractionDialog();
        if (dialog == null) {
            return;
        }
        ForegroundPopup.Popup popup = findForegroundPopup(dialog, isConfirming(dialog));
        if (popup != null) {
            // A window is open in front: read its people or buttons, not the dimmed choices behind it.
            String text = ForegroundPopup.announcement(popup, true);
            if (!text.isEmpty()) {
                engine.speakImmediate(java.util.Collections.singletonList(narratorRequest(text)));
            }
            return;
        }
        List<AccessibilityReader.Option> choices = new ArrayList<>();
        readChoiceButtons(dialog, choices, null);
        String text = AccessibilityReader.formatChoices(choices);
        if (text.isEmpty()) {
            text = "There are no choices right now.";
        }
        choiceAnnouncer.markAnnounced(AccessibilityReader.signature(choices));
        engine.speakImmediate(java.util.Collections.singletonList(narratorRequest(text)));
    }

    /**
     * Collects the dialog's choice buttons (top to bottom) from the option panel's public ButtonAPI children.
     * OptionPanelAPI itself has no getters, but the buttons it draws implement ButtonAPI, which reports the
     * button text, whether it can be used and whether the mouse is on it (isHighlighted).
     *
     * @param rects when not null, receives each choice's on-screen rectangle (same order as out)
     * @return the index of the choice the game has highlighted (keyboard selection), or -1
     */
    private static int readChoiceButtons(InteractionDialogAPI dialog, List<AccessibilityReader.Option> out,
                                         List<HoverHitTest.Rect> rects) {
        List<ButtonAPI> buttons = new ArrayList<>();
        OptionPanelAPI options = dialog.getOptionPanel();
        if (options instanceof UIPanelAPI panel) {
            collectButtons(panel.getChildrenCopy2(), buttons, 0);
        }
        buttons.sort((a, b) -> {
            float ya = a.getPosition() != null ? a.getPosition().getY() : 0f;
            float yb = b.getPosition() != null ? b.getPosition().getY() : 0f;
            int byY = Float.compare(yb, ya); // higher on screen first
            if (byY != 0) {
                return byY;
            }
            float xa = a.getPosition() != null ? a.getPosition().getX() : 0f;
            float xb = b.getPosition() != null ? b.getPosition().getX() : 0f;
            return Float.compare(xa, xb);
        });
        int hovered = -1;
        for (ButtonAPI b : buttons) {
            String text = b.getText();
            if (text == null || text.trim().isEmpty()) {
                continue;
            }
            if (b.isHighlighted() && hovered < 0) {
                hovered = out.size();
            }
            out.add(new AccessibilityReader.Option(text, b.isEnabled()));
            if (rects != null) {
                PositionAPI pos = b.getPosition();
                rects.add(pos == null
                        ? new HoverHitTest.Rect(0f, 0f, 0f, 0f)
                        : new HoverHitTest.Rect(pos.getX(), pos.getY(), pos.getWidth(), pos.getHeight()));
            }
        }
        return hovered;
    }

    private static void collectButtons(List<UIComponentAPI> children, List<ButtonAPI> out, int depth) {
        if (children == null || depth > 4) {
            return;
        }
        for (UIComponentAPI comp : children) {
            if (comp instanceof ButtonAPI button) {
                out.add(button);
            } else if (comp instanceof UIPanelAPI sub) {
                collectButtons(sub.getChildrenCopy2(), out, depth + 1);
            }
        }
    }

    /** Text of the option buttons currently shown under the dialog. */
    private static List<String> extractOptionTexts(InteractionDialogAPI dialog) {
        List<String> out = new ArrayList<>();
        OptionPanelAPI options = dialog.getOptionPanel();
        if (options instanceof UIPanelAPI panel) {
            List<UIComponentAPI> children = panel.getChildrenCopy2();
            if (children != null) {
                collectTextsRecursive(children, out, 0);
            }
        }
        return out;
    }

    /**
     * Finds the exact PersonAPI currently displayed in the dialog's VisualPanel (handles bar events,
     * hub-mission bar givers, comm directory contacts, story NPCs, fleet commanders, and station admins).
     */
    private static PersonAPI findDisplayedPerson(InteractionDialogAPI dialog) {
        if (dialog == null) {
            return null;
        }
        VisualPanelAPI vp = dialog.getVisualPanel();
        if (vp == null) {
            return null;
        }
        SectorEntityToken target = dialog.getInteractionTarget();
        if (target != null && target.getActivePerson() != null && vp.isShowingPersonInfo(target.getActivePerson())) {
            return target.getActivePerson();
        }
        try {
            BarEventManager bem = BarEventManager.getInstance();
            if (bem != null && bem.getActive() != null) {
                for (PortsideBarEvent ev : bem.getActive().getItems()) {
                    PersonAPI p = null;
                    if (ev instanceof BaseBarEventWithPerson bwp) {
                        p = bwp.getPerson();
                    } else if (ev instanceof HubMissionBarEventWrapper wrap) {
                        HubMission m = wrap.getMission();
                        if (m != null) {
                            p = m.getPerson();
                        }
                    }
                    if (p != null && vp.isShowingPersonInfo(p)) {
                        return p;
                    }
                }
            }
        } catch (Throwable ignored) { }
        try {
            if (target != null && target.getMarket() != null && target.getMarket().getCommDirectory() != null) {
                for (CommDirectoryEntryAPI entry : target.getMarket().getCommDirectory().getEntriesCopy()) {
                    if (entry != null && entry.getEntryData() instanceof PersonAPI p && vp.isShowingPersonInfo(p)) {
                        return p;
                    }
                }
            }
        } catch (Throwable ignored) { }
        try {
            if (Global.getSector() != null && Global.getSector().getImportantPeople() != null) {
                for (PersonDataAPI pd : Global.getSector().getImportantPeople().getPeopleCopy()) {
                    PersonAPI p = pd == null ? null : pd.getPerson();
                    if (p != null && vp.isShowingPersonInfo(p)) {
                        return p;
                    }
                }
            }
        } catch (Throwable ignored) { }
        if (target instanceof CampaignFleetAPI fleet && fleet.getCommander() != null
                && vp.isShowingPersonInfo(fleet.getCommander())) {
            return fleet.getCommander();
        }
        if (target != null && target.getMarket() != null && target.getMarket().getAdmin() != null
                && vp.isShowingPersonInfo(target.getMarket().getAdmin())) {
            return target.getMarket().getAdmin();
        }
        return null;
    }

    private static PersonAPI resolveActivePerson(InteractionDialogAPI dialog) {
        PersonAPI displayed = findDisplayedPerson(dialog);
        if (displayed != null) {
            return displayed;
        }
        SectorEntityToken target = dialog.getInteractionTarget();
        if (target == null) {
            return null;
        }
        if (target.getActivePerson() != null) {
            return target.getActivePerson();
        }
        if (target instanceof CampaignFleetAPI fleet && fleet.getCommander() != null) {
            return fleet.getCommander();
        }
        return null;
    }

    /**
     * Extracts paragraph strings from Starsector's TextPanelAPI using reflection-free MethodHandles.
     */
    static List<String> extractParagraphTexts(TextPanelAPI textPanel) {
        List<String> out = new ArrayList<>();
        if (!(textPanel instanceof UIPanelAPI panel)) {
            return out;
        }
        List<UIComponentAPI> children = panel.getChildrenCopy2();
        if (children == null || children.isEmpty()) {
            return out;
        }
        collectTextsRecursive(children, out, 0);
        return out;
    }

    private static void collectTextsRecursive(List<UIComponentAPI> children, List<String> out, int depth) {
        if (depth > 4 || children == null) {
            return;
        }
        for (UIComponentAPI comp : children) {
            if (comp == null) {
                continue;
            }
            MethodHandle getText = SafeInvoke.virtual(comp.getClass(), "getText", String.class);
            if (getText != null) {
                Object val = SafeInvoke.call(getText, comp);
                if (val instanceof String s && !s.trim().isEmpty()) {
                    out.add(s.trim());
                    continue;
                }
            }
            if (comp instanceof UIPanelAPI subPanel) {
                collectTextsRecursive(subPanel.getChildrenCopy2(), out, depth + 1);
            }
        }
    }
}
