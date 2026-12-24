package com.makethefuture.voicesofthesector;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CustomUIPanelPlugin;
import com.fs.starfarer.api.input.InputEventAPI;
import com.fs.starfarer.api.ui.Alignment;
import com.fs.starfarer.api.ui.ButtonAPI;
import com.fs.starfarer.api.ui.CustomPanelAPI;
import com.fs.starfarer.api.ui.Fonts;
import com.fs.starfarer.api.ui.LabelAPI;
import com.fs.starfarer.api.ui.PositionAPI;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.ui.UIPanelAPI;
import com.fs.starfarer.api.util.Misc;

/**
 * Mouse-first, Spoken-style compact media-player bar for Starsector Voiceover.
 *
 * - Anchored along the top edge of the active InteractionDialogAPI (floats top-center if playback continues).
 * - Controls: Play/Pause, Stop, -5s, +5s, Replay, Skip, Speed dropdown (0.25x - 2.00x), Choices (Vision Impaired Mode only), Ignore/Unignore,
 *   ignored-lines list (v), Mute, speaker + live status, clickable scrub bar, m:ss / m:ss timecode.
 *
 * Click handling: Starsector does NOT reliably call CustomUIPanelPlugin.buttonPressed() for buttons inside a
 * standalone CustomPanelAPI, so every control is activated through THREE redundant paths that are de-duplicated
 * (never double-fire): (1) direct mouse hit-testing in processInput(), (2) polling ButtonAPI.isChecked() in
 * advance() and immediately resetting it, and (3) buttonPressed() as a fallback.
 *
 * All mouse events inside the bar and inside any open dropdown/popover are consumed so nothing leaks to the game UI.
 * Bonus hotkeys: Alt+P, Alt+S, Alt+R, Alt+N, Alt+M, Alt+I (ignore), Alt+Left/Right.
 */
public final class VoiceoverMiniPlayer implements CustomUIPanelPlugin {

    public static final float BAR_WIDTH = 824f;
    /** Wider bar that has room for the Choices button (Vision Impaired Mode). */
    public static final float BAR_WIDTH_WITH_CHOICES = 892f;
    public static final float BAR_HEIGHT = 60f;
    private static final float SCRUB_X_PAD = 12f;
    private static final float SCRUB_Y_FROM_BOTTOM = 7f;
    private static final float SCRUB_HEIGHT = 8f;

    static final float TIME_LABEL_WIDTH = 96f;
    private static final float ROW1_Y = 5f;
    private static final float ROW2_Y = 30f;
    private static final float BTN_H = 22f;
    private static final float BTN_GAP = 4f;
    private static final float BTN_START_X = 238f;
    // Button widths (interface units; the game scales them together with the screen, so the bar fits at 100%/125%/150%).
    private static final float W_PLAY = 54f, W_STOP = 44f, W_BACK = 36f, W_FWD = 38f, W_REPLAY = 54f, W_DROP = 20f,
            W_CHOICES = 62f, W_SKIP = 42f, W_SPEED = 62f, W_IGNORE = 66f, W_MUTE = 54f;
    /** Space kept free at the right end of the bar. */
    static final float BAR_RIGHT_MARGIN = 24f;

    private static final float POP_ROW_H = 22f;
    private static final float POP_PAD = 4f;
    private static final int LIST_MAX_ROWS = 7;
    /** Ignored-lines rows are taller than the speed rows so a line of text and its [x] button never crowd each other. */
    private static final float LIST_ROW_H = 28f;
    private static final float LIST_POP_WIDTH = 440f;
    /** "Quiet for This Dialog" is the first row of the Ignore list dropdown. */
    static final String QUIET_DIALOG_LABEL = "Quiet for This Dialog";
    private static final float QUIET_ROW_H = 26f;
    /** Space kept free at the end of every ignored line so it can never wrap onto a second line. */
    private static final float LIST_TEXT_SAFETY = 8f;
    private static final long DEDUPE_NANOS = 250_000_000L;

    private static final String POP_SPEED = "SPEED";
    private static final String POP_LIST = "LIST";
    private static final String POP_HISTORY = "HISTORY";
    private static final float HISTORY_POP_WIDTH = 440f;
    private static final float HISTORY_ROW_H = 24f;
    private static final int HISTORY_SNIPPET_CHARS = 40;
    static final float NOTICE_SECONDS = 2.5f;

    private static final Color BG_FILL = new Color(11, 18, 28, 236);
    private static final Color POP_FILL = new Color(8, 14, 22, 248);
    private static final Color BORDER_COLOR = new Color(75, 196, 238, 200);
    private static final Color TRACK_BG = new Color(34, 48, 66, 230);
    private static final Color TRACK_FILL = new Color(75, 196, 238, 245);
    private static final Color TRACK_KNOB = new Color(220, 245, 255, 255);
    private static final Color ACTIVE_ROW_BG = new Color(36, 110, 140, 255);

    private enum Src { INPUT, POLL, CALLBACK }

    private static final class Ctl {
        final String id;
        final ButtonAPI btn;
        final float x, y, w, h; // layout offsets from the owning panel's top-left (fallback hit rect)

        Ctl(String id, ButtonAPI btn, float x, float y, float w, float h) {
            this.id = id;
            this.btn = btn;
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }
    }

    private final VoicePlaybackEngine engine;
    private final Runnable choicesAction;
    private final float barWidth;
    private final CustomPanelAPI panel;

    private PositionAPI position;
    private UIPanelAPI mountedParent;
    private float mountedLeft = 0f;
    private float mountedTop = 0f;

    private LabelAPI speakerLabel;
    private LabelAPI statusLabel;
    private LabelAPI timeLabel;

    private final List<Ctl> barControls = new ArrayList<>();
    private ButtonAPI btnPlayPause;
    private ButtonAPI btnSpeed;
    private ButtonAPI btnIgnore;
    private ButtonAPI btnMute;
    private float speedBtnX, ignoreBtnX, listBtnX, replayBtnX;
    private String historySignature = "";
    private String noticeText = null;
    private float noticeLeft = 0f;

    private boolean scrubbing = false;
    private String lastPlayLabel = "";
    private String lastSpeedLabel = "";
    private String lastMuteLabel = "";
    private String lastIgnoreLabel = "";
    private boolean lastIgnoreEnabled = true;

    // click de-duplication
    private String lastFireId = "";
    private Src lastFireSrc = Src.INPUT;
    private long lastFireNs = 0L;

    // dropdown / popover state
    private String wantedPopover = null;   // what the user asked for (applied in advance())
    private String mountedPopover = null;  // what is currently mounted
    private boolean popoverDirty = false;
    private int popoverVersion = -1;
    private int listScroll = 0;
    private CustomPanelAPI popPanel;
    private PositionAPI popPosition;
    private float popW, popH;
    private final List<Ctl> popControls = new ArrayList<>();
    private final List<String> popEntryTexts = new ArrayList<>();

    public VoiceoverMiniPlayer(VoicePlaybackEngine engine) {
        this(engine, null);
    }

    /** @param choicesAction when not null, a "Choices" button is added that runs it (Vision Impaired Mode) */
    public VoiceoverMiniPlayer(VoicePlaybackEngine engine, Runnable choicesAction) {
        this.engine = engine;
        this.choicesAction = choicesAction;
        this.barWidth = choicesAction != null ? BAR_WIDTH_WITH_CHOICES : BAR_WIDTH;
        this.panel = Global.getSettings().createCustom(barWidth, BAR_HEIGHT, this);
        buildControls();
    }

    // ------------------------------------------------------------------ layout

    private void buildControls() {
        TooltipMakerAPI holder = panel.createUIElement(barWidth, BAR_HEIGHT, false);
        panel.addUIElement(holder).inTL(0f, 0f);

        holder.setParaFont(Fonts.DEFAULT_SMALL);

        // Left: speaker (row 1) and status (row 2). Right: timecode (row 2) in a tight right-aligned box.
        speakerLabel = holder.addPara("Voiceover", Misc.getHighlightColor(), 0f);
        speakerLabel.autoSizeToWidth(BTN_START_X - 24f);
        speakerLabel.getPosition().inTL(12f, ROW1_Y + 3f);

        statusLabel = holder.addPara("Idle", Misc.getGrayColor(), 0f);
        statusLabel.autoSizeToWidth(barWidth - TIME_LABEL_WIDTH - 12f - 12f - 16f);
        statusLabel.getPosition().inTL(12f, ROW2_Y);

        timeLabel = holder.addPara("0:00 / 0:00", Misc.getGrayColor(), 0f);
        timeLabel.setAlignment(Alignment.RMID);
        timeLabel.autoSizeToWidth(TIME_LABEL_WIDTH);
        timeLabel.getPosition().setSize(TIME_LABEL_WIDTH, 16f);
        timeLabel.getPosition().inTR(12f, ROW2_Y);

        Color base = Misc.getButtonTextColor();
        Color bg = Misc.getDarkPlayerColor();
        float x = BTN_START_X;

        btnPlayPause = addBarButton(holder, "Play", "PLAY_PAUSE", base, bg, x, 54f);
        x += 54f + BTN_GAP;
        addBarButton(holder, "Stop", "STOP", base, bg, x, 44f);
        x += 44f + BTN_GAP;
        addBarButton(holder, "-5s", "BACK_5", base, bg, x, 36f);
        x += 36f + BTN_GAP;
        addBarButton(holder, "+5s", "FWD_5", base, bg, x, 38f);
        x += 38f + BTN_GAP;
        replayBtnX = x;
        addBarButton(holder, "Replay", "REPLAY", base, bg, x, W_REPLAY);
        x += W_REPLAY + BTN_GAP;
        addBarButton(holder, "v", "REPLAY_LIST", base, bg, x, W_DROP);
        x += W_DROP + BTN_GAP;
        if (choicesAction != null) {
            addBarButton(holder, "Choices", "CHOICES", base, bg, x, W_CHOICES);
            x += W_CHOICES + BTN_GAP;
        }
        addBarButton(holder, "Skip", "SKIP", base, bg, x, 42f);
        x += 42f + BTN_GAP;
        speedBtnX = x;
        btnSpeed = addBarButton(holder, "1.00x v", "SPEED", base, bg, x, 62f);
        x += 62f + BTN_GAP;
        ignoreBtnX = x;
        btnIgnore = addBarButton(holder, "Ignore", "IGNORE", base, bg, x, 66f);
        x += 66f + BTN_GAP;
        listBtnX = x;
        addBarButton(holder, "v", "IGNORE_LIST", base, bg, x, W_DROP);
        x += W_DROP + BTN_GAP;
        btnMute = addBarButton(holder, "Mute", "MUTE", base, bg, x, 54f);
    }

    private ButtonAPI addBarButton(TooltipMakerAPI holder, String text, String id, Color base, Color bg, float x, float w) {
        ButtonAPI b = holder.addButton(text, id, base, bg, w, BTN_H, 0f);
        b.getPosition().inTL(x, ROW1_Y);
        barControls.add(new Ctl(id, b, x, ROW1_Y, w, BTN_H));
        return b;
    }

    // ------------------------------------------------------------------ mounting

    public void attachTo(UIPanelAPI parent, float topOffset) {
        if (parent == null) {
            return;
        }
        if (mountedParent == parent) {
            return;
        }
        detach();
        mountedParent = parent;
        float parentW = parent.getPosition() != null ? parent.getPosition().getWidth() : Global.getSettings().getScreenWidth();
        float x = Math.max(8f, (parentW - barWidth) * 0.5f);
        mountedLeft = x;
        mountedTop = topOffset;
        parent.addComponent(panel).inTL(x, topOffset);
        parent.bringComponentToTop(panel);
    }

    public void detach() {
        wantedPopover = null;
        unmountPopover();
        if (mountedParent != null) {
            try {
                mountedParent.removeComponent(panel);
            } catch (Throwable ignored) {
            }
            mountedParent = null;
        }
    }

    public boolean isMounted() {
        return mountedParent != null;
    }

    /** Shows a short message on the status line for a moment (for example when Vision Impaired Mode is switched). */
    public void showNotice(String text, float seconds) {
        noticeText = text;
        noticeLeft = text == null ? 0f : Math.max(0f, seconds);
    }

    /** The panels this player has put on screen (the bar and an open dropdown), so other code can tell them apart. */
    public List<Object> getMountedPanels() {
        List<Object> out = new ArrayList<>();
        out.add(panel);
        if (popPanel != null) {
            out.add(popPanel);
        }
        return out;
    }

    /** Where the last button ends plus a small margin: the width the bar needs. Used to size the bar and to test it. */
    static float requiredWidth(boolean withChoices) {
        float[] widths = {W_PLAY, W_STOP, W_BACK, W_FWD, W_REPLAY, W_DROP, W_SKIP, W_SPEED, W_IGNORE, W_DROP, W_MUTE};
        float x = BTN_START_X;
        int count = 0;
        for (float w : widths) {
            x += w;
            count++;
        }
        if (withChoices) {
            x += W_CHOICES;
            count++;
        }
        x += BTN_GAP * (count - 1);
        return x + BAR_RIGHT_MARGIN;
    }

    private static String historySignatureOf(List<SpeakRequest> lines) {
        StringBuilder sb = new StringBuilder();
        for (SpeakRequest r : lines) {
            sb.append(r.cacheKey()).append('|');
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ popovers (speed dropdown / ignored list)

    private void unmountPopover() {
        if (popPanel != null && mountedParent != null) {
            try {
                mountedParent.removeComponent(popPanel);
            } catch (Throwable ignored) {
            }
        }
        popPanel = null;
        popPosition = null;
        popControls.clear();
        popEntryTexts.clear();
        mountedPopover = null;
    }

    private void mountPopover(String kind) {
        if (mountedParent == null || kind == null) {
            return;
        }
        Color base = Misc.getButtonTextColor();
        Color bg = Misc.getDarkPlayerColor();
        PopPlugin plugin = new PopPlugin();
        float px;
        float py = mountedTop + ROW1_Y + BTN_H + 2f;

        if (POP_SPEED.equals(kind)) {
            popW = 66f;
            popH = POP_PAD * 2 + POP_ROW_H * VoicePlaybackEngine.SPEED_STEPS.length;
            px = mountedLeft + speedBtnX;
            popPanel = Global.getSettings().createCustom(popW, popH, plugin);
            TooltipMakerAPI tt = popPanel.createUIElement(popW, popH, false);
            popPanel.addUIElement(tt).inTL(0f, 0f);
            tt.setParaFont(Fonts.DEFAULT_SMALL);
            for (int i = 0; i < VoicePlaybackEngine.SPEED_STEPS.length; i++) {
                boolean active = i == engine.getSpeedIndex();
                float ry = POP_PAD + i * POP_ROW_H;
                ButtonAPI b = tt.addButton(String.format("%.2fx", VoicePlaybackEngine.SPEED_STEPS[i]), "SPD_" + i,
                        base, active ? ACTIVE_ROW_BG : bg, popW - 8f, POP_ROW_H - 2f, 0f);
                b.getPosition().inTL(4f, ry);
                popControls.add(new Ctl("SPD_" + i, b, 4f, ry, popW - 8f, POP_ROW_H - 2f));
            }
        } else if (POP_HISTORY.equals(kind)) {
            List<SpeakRequest> recent = engine.getReplayHistory();
            int rows = Math.max(1, recent.size());
            float headerH = 26f;
            popW = HISTORY_POP_WIDTH;
            popH = POP_PAD * 2 + headerH + rows * HISTORY_ROW_H + 4f;
            px = Math.max(8f, mountedLeft + replayBtnX);
            popPanel = Global.getSettings().createCustom(popW, popH, plugin);
            TooltipMakerAPI tt = popPanel.createUIElement(popW, popH, false);
            popPanel.addUIElement(tt).inTL(0f, 0f);
            tt.setParaFont(Fonts.DEFAULT_SMALL);
            LabelAPI hl = tt.addPara(recent.isEmpty() ? "Replay a recent line (none yet)" : "Replay a recent line",
                    Misc.getHighlightColor(), 0f);
            hl.autoSizeToWidth(popW - 16f);
            hl.getPosition().inTL(8f, POP_PAD + 3f);
            if (recent.isEmpty()) {
                LabelAPI el = tt.addPara("Nothing has been spoken yet.", Misc.getGrayColor(), 0f);
                el.autoSizeToWidth(popW - 16f);
                el.getPosition().inTL(8f, POP_PAD + headerH + 4f);
            }
            for (int i = 0; i < recent.size(); i++) {
                float ry = POP_PAD + headerH + i * HISTORY_ROW_H;
                ButtonAPI b = tt.addButton(ReplayHistory.formatRow(recent.get(i), HISTORY_SNIPPET_CHARS), "HIST_" + i,
                        base, bg, popW - 8f, HISTORY_ROW_H - 2f, 0f);
                b.getPosition().inTL(4f, ry);
                popControls.add(new Ctl("HIST_" + i, b, 4f, ry, popW - 8f, HISTORY_ROW_H - 2f));
            }
            historySignature = historySignatureOf(recent);
        } else {
            List<String> all = engine.getIgnoreList().snapshot();
            // newest first
            List<String> shown = newestFirst(all);
            int maxScroll = Math.max(0, shown.size() - LIST_MAX_ROWS);
            listScroll = Math.max(0, Math.min(maxScroll, listScroll));
            int rows = Math.max(1, Math.min(LIST_MAX_ROWS, shown.size()));
            popW = LIST_POP_WIDTH;
            float headerH = 26f;
            float footerH = 34f;
            popH = POP_PAD * 2 + QUIET_ROW_H + 4f + headerH + rows * LIST_ROW_H + footerH;
            float quietTop = QUIET_ROW_H + 4f; // everything else sits below the Quiet row
            px = Math.max(8f, mountedLeft + listBtnX + 20f - popW);
            popPanel = Global.getSettings().createCustom(popW, popH, plugin);
            TooltipMakerAPI tt = popPanel.createUIElement(popW, popH, false);
            popPanel.addUIElement(tt).inTL(0f, 0f);
            tt.setParaFont(Fonts.DEFAULT_SMALL);

            String header = shown.isEmpty() ? "Ignored lines (none)"
                    : ("Ignored lines (" + shown.size() + ")" + (maxScroll > 0 ? "  - scroll for more" : ""));
            LabelAPI hl = tt.addPara(header, Misc.getHighlightColor(), 0f);
            hl.autoSizeToWidth(popW - 16f);
            hl.getPosition().inTL(8f, POP_PAD + quietTop + 3f);
            ButtonAPI quiet = tt.addButton(QUIET_DIALOG_LABEL, "QUIET_DIALOG", base,
                    engine.isQuietForDialog() ? ACTIVE_ROW_BG : bg, popW - 8f, QUIET_ROW_H - 2f, 0f);
            quiet.getPosition().inTL(4f, POP_PAD);
            popControls.add(new Ctl("QUIET_DIALOG", quiet, 4f, POP_PAD, popW - 8f, QUIET_ROW_H - 2f));

            if (shown.isEmpty()) {
                LabelAPI el = tt.addPara("Nothing ignored yet. Click Ignore to silence a repeated line.", Misc.getGrayColor(), 0f);
                el.autoSizeToWidth(popW - 16f);
                el.getPosition().inTL(8f, POP_PAD + quietTop + headerH + 4f);
            }
            for (int r = 0; r < rows && (listScroll + r) < shown.size(); r++) {
                String text = shown.get(listScroll + r);
                float ry = POP_PAD + quietTop + headerH + r * LIST_ROW_H;
                int entryIdx = popEntryTexts.size();
                popEntryTexts.add(text);
                // Width of the text area: the whole popover minus the side margins, the [x] button and a gap.
                float labelMaxW = popW - 16f - 26f - 10f;
                LabelAPI l = tt.addPara("...", base, 0f);
                l.autoSizeToWidth(labelMaxW);
                // Cut the line by real pixel width (not by letters) so it is always exactly one line.
                l.setText(TextFit.fit(text, labelMaxW - LIST_TEXT_SAFETY, l::computeTextWidth));
                l.getPosition().inTL(8f, ry + 6f);
                ButtonAPI rm = tt.addButton("[x]", "RM_" + entryIdx, base, bg, 26f, LIST_ROW_H - 6f, 0f);
                rm.getPosition().inTL(popW - 8f - 26f, ry + 1f);
                popControls.add(new Ctl("RM_" + entryIdx, rm, popW - 8f - 26f, ry + 1f, 26f, LIST_ROW_H - 6f));
            }
            float fy = popH - POP_PAD - footerH + 4f;
            ButtonAPI clear = tt.addButton("Clear All", "CLEAR_ALL", base, bg, 84f, 22f, 0f);
            clear.getPosition().inTL(popW - 8f - 84f, fy);
            popControls.add(new Ctl("CLEAR_ALL", clear, popW - 8f - 84f, fy, 84f, 22f));
            popoverVersion = engine.getIgnoreList().getVersion();
        }

        mountedParent.addComponent(popPanel).inTL(px, py);
        mountedParent.bringComponentToTop(popPanel);
        mountedPopover = kind;
    }

    private void togglePopover(String kind) {
        if (kind.equals(wantedPopover)) {
            wantedPopover = null;
        } else {
            wantedPopover = kind;
            listScroll = 0;
        }
    }

    private void closePopover() {
        wantedPopover = null;
    }

    private final class PopPlugin implements CustomUIPanelPlugin {
        @Override public void positionChanged(PositionAPI pos) { popPosition = pos; }

        @Override
        public void renderBelow(float alphaMult) {
            if (popPosition == null) return;
            float x = popPosition.getX(), y = popPosition.getY(), w = popPosition.getWidth(), h = popPosition.getHeight();
            drawQuad(x, y, w, h, POP_FILL, alphaMult);
            drawBorder(x, y, w, h, BORDER_COLOR, alphaMult);
        }

        @Override public void render(float alphaMult) { }
        @Override public void advance(float amount) { pollControls(popControls); }
        @Override public void processInput(List<InputEventAPI> events) { VoiceoverMiniPlayer.this.processInput(events); }
        @Override public void buttonPressed(Object buttonId) {
            if (buttonId != null) fire(String.valueOf(buttonId), Src.CALLBACK);
        }
    }

    // ------------------------------------------------------------------ click routing

    private void fire(String id, Src src) {
        long now = System.nanoTime();
        if (id.equals(lastFireId) && src != lastFireSrc && (now - lastFireNs) < DEDUPE_NANOS) {
            return; // same physical click already handled through another path
        }
        lastFireId = id;
        lastFireSrc = src;
        lastFireNs = now;
        perform(id);
    }

    void perform(String id) {
        switch (id) {
            case "PLAY_PAUSE" -> engine.togglePlayPause();
            case "STOP" -> engine.stop();
            case "BACK_5" -> engine.seekRelativeSeconds(-VoicePlaybackEngine.SEEK_STEP_SECONDS);
            case "FWD_5" -> engine.seekRelativeSeconds(VoicePlaybackEngine.SEEK_STEP_SECONDS);
            case "REPLAY" -> engine.replay();
            case "SKIP" -> engine.skip();
            case "CHOICES" -> {
                if (choicesAction != null) {
                    choicesAction.run();
                }
            }
            case "SPEED" -> togglePopover(POP_SPEED);
            case "IGNORE" -> {
                if (engine.isDisplayedLineIgnored()) {
                    engine.unignoreCurrentLine();
                } else {
                    engine.ignoreCurrentLine();
                }
            }
            case "IGNORE_LIST" -> togglePopover(POP_LIST);
            case "REPLAY_LIST" -> togglePopover(POP_HISTORY);
            case "MUTE" -> engine.toggleMute();
            case "QUIET_DIALOG" -> {
                engine.quietForThisDialog();
                closePopover();
            }
            case "CLEAR_ALL" -> {
                engine.clearIgnoredLines();
                popoverDirty = true;
            }
            default -> {
                if (id.startsWith("HIST_")) {
                    engine.replayHistoryItem(parseIndex(id, 5));
                    closePopover();
                } else if (id.startsWith("SPD_")) {
                    engine.setSpeedIndex(parseIndex(id, 4));
                    closePopover();
                } else if (id.startsWith("RM_")) {
                    int idx = parseIndex(id, 3);
                    if (idx >= 0 && idx < popEntryTexts.size()) {
                        engine.removeIgnoredLine(popEntryTexts.get(idx));
                        popoverDirty = true;
                    }
                }
            }
        }
    }

    private static int parseIndex(String id, int prefixLen) {
        try {
            return Integer.parseInt(id.substring(prefixLen));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Poll fallback: Starsector marks a clicked button as checked; fire once and reset immediately. */
    private void pollControls(List<Ctl> controls) {
        for (int i = 0; i < controls.size(); i++) {
            Ctl c = controls.get(i);
            if (c.btn != null && c.btn.isChecked()) {
                c.btn.setChecked(false);
                fire(c.id, Src.POLL);
            }
        }
    }

    @Override
    public void buttonPressed(Object buttonId) {
        if (buttonId == null) {
            return;
        }
        fire(String.valueOf(buttonId), Src.CALLBACK);
    }

    private static float[] rectOf(Ctl c, PositionAPI owner) {
        PositionAPI bp = c.btn != null ? c.btn.getPosition() : null;
        if (bp != null && bp.getWidth() > 1f && bp.getHeight() > 1f) {
            return new float[]{bp.getX(), bp.getY(), bp.getWidth(), bp.getHeight()};
        }
        // Fall back to layout math: owner top-left + inTL offsets
        return new float[]{owner.getX() + c.x, owner.getY() + owner.getHeight() - c.y - c.h, c.w, c.h};
    }

    private Ctl hit(List<Ctl> controls, PositionAPI owner, float mx, float my) {
        if (owner == null) {
            return null;
        }
        for (int i = 0; i < controls.size(); i++) {
            Ctl c = controls.get(i);
            if (c.btn != null && !c.btn.isEnabled()) {
                continue;
            }
            float[] r = rectOf(c, owner);
            if (mx >= r[0] && mx <= r[0] + r[2] && my >= r[1] && my <= r[1] + r[3]) {
                return c;
            }
        }
        return null;
    }

    private static boolean inside(PositionAPI p, float mx, float my) {
        return p != null && mx >= p.getX() && mx <= p.getX() + p.getWidth()
                && my >= p.getY() && my <= p.getY() + p.getHeight();
    }

    // ------------------------------------------------------------------ plugin callbacks

    @Override
    public void positionChanged(PositionAPI position) {
        this.position = position;
    }

    @Override
    public void renderBelow(float alphaMult) {
        if (position == null) {
            return;
        }
        float x = position.getX();
        float y = position.getY();
        float w = position.getWidth();
        float h = position.getHeight();

        // Solid dark backdrop + crisp Starsector cyan border
        drawQuad(x, y, w, h, BG_FILL, alphaMult);
        drawBorder(x, y, w, h, BORDER_COLOR, alphaMult);

        // Interactive progress / scrub bar along bottom of the mini player
        float sx = x + SCRUB_X_PAD;
        float sy = y + SCRUB_Y_FROM_BOTTOM;
        float sw = Math.max(40f, w - SCRUB_X_PAD * 2f);
        float frac = engine.getProgressFraction();

        drawQuad(sx, sy, sw, SCRUB_HEIGHT, TRACK_BG, alphaMult);
        if (engine.isWaitingForSound()) {
            // No sound yet: a block sweeps back and forth so the player can see something is still happening.
            float blockW = Math.max(30f, sw * WAIT_BLOCK_FRACTION);
            float blockX = sx + (sw - blockW) * sweepPosition(System.nanoTime() / 1_000_000_000.0);
            drawQuad(blockX, sy, blockW, SCRUB_HEIGHT, TRACK_FILL, alphaMult);
            return;
        }
        if (frac > 0.001f) {
            drawQuad(sx, sy, sw * frac, SCRUB_HEIGHT, TRACK_FILL, alphaMult);
        }
        float knobX = sx + sw * frac - 3f;
        drawQuad(knobX, sy - 2f, 6f, SCRUB_HEIGHT + 4f, TRACK_KNOB, alphaMult);
    }

    @Override
    public void render(float alphaMult) {
    }

    @Override
    public void advance(float amount) {
        // Apply deferred popover changes (never touch the component tree from inside processInput)
        boolean listChanged = POP_LIST.equals(mountedPopover) && popoverVersion != engine.getIgnoreList().getVersion();
        boolean historyChanged = POP_HISTORY.equals(mountedPopover)
                && !historySignature.equals(historySignatureOf(engine.getReplayHistory()));
        if (!Objects.equals(wantedPopover, mountedPopover) || popoverDirty || listChanged || historyChanged) {
            popoverDirty = false;
            unmountPopover();
            if (wantedPopover != null) {
                mountPopover(wantedPopover);
            }
        }

        pollControls(barControls);

        if (speakerLabel != null) {
            String speaker = truncate(engine.getCurrentSpeakerName(), 26);
            speakerLabel.setText(speaker);
        }
        if (statusLabel != null) {
            String qSuffix = engine.getQueueRemaining() > 0 ? (" (+" + engine.getQueueRemaining() + " queued)") : "";
            if (noticeLeft > 0f && noticeText != null) {
                noticeLeft -= Math.max(0f, amount);
            }
            if (noticeLeft > 0f && noticeText != null) {
                statusLabel.setText(noticeText);
            } else {
                noticeText = null;
                statusLabel.setText(engine.getStatusLabel() + qSuffix);
            }
            VoicePlaybackEngine.Status st = engine.getStatus();
            if (noticeText != null) {
                statusLabel.setColor(Misc.getHighlightColor());
            } else if (st == VoicePlaybackEngine.Status.OFFLINE || st == VoicePlaybackEngine.Status.TIMED_OUT) {
                statusLabel.setColor(Misc.getNegativeHighlightColor());
            } else if (st == VoicePlaybackEngine.Status.PLAYING) {
                statusLabel.setColor(Misc.getPositiveHighlightColor());
            } else {
                statusLabel.setColor(Misc.getGrayColor());
            }
        }
        if (timeLabel != null) {
            timeLabel.setText(formatTime(engine.getElapsedSeconds()) + " / " + formatTime(engine.getDurationSeconds()));
        }

        String playTxt = playButtonLabel(engine.getStatus());
        if (!playTxt.equals(lastPlayLabel) && btnPlayPause != null) {
            btnPlayPause.setText(playTxt);
            lastPlayLabel = playTxt;
        }
        String speedTxt = String.format("%.2fx v", engine.getSpeed());
        if (!speedTxt.equals(lastSpeedLabel) && btnSpeed != null) {
            btnSpeed.setText(speedTxt);
            lastSpeedLabel = speedTxt;
        }
        String muteTxt = engine.isMuted() ? "Unmute" : "Mute";
        if (!muteTxt.equals(lastMuteLabel) && btnMute != null) {
            btnMute.setText(muteTxt);
            lastMuteLabel = muteTxt;
        }
        if (btnIgnore != null) {
            String ignoreTxt = ignoreButtonLabel(engine);
            if (!ignoreTxt.equals(lastIgnoreLabel)) {
                btnIgnore.setText(ignoreTxt);
                lastIgnoreLabel = ignoreTxt;
            }
            boolean canIgnore = engine.getDisplayedRequest() != null;
            if (canIgnore != lastIgnoreEnabled) {
                btnIgnore.setEnabled(canIgnore);
                lastIgnoreEnabled = canIgnore;
            }
        }
    }

    /** How wide the moving block is, as a fraction of the bar, while a line is still being prepared. */
    static final float WAIT_BLOCK_FRACTION = 0.22f;
    /** Seconds the moving block takes to go from one end of the bar to the other and back. */
    static final double WAIT_SWEEP_SECONDS = 1.8;

    /** Where the moving block sits (0 = left end, 1 = right end) at a given time; it glides back and forth. */
    static float sweepPosition(double seconds) {
        double phase = (seconds % WAIT_SWEEP_SECONDS) / WAIT_SWEEP_SECONDS;
        if (phase < 0) {
            phase += 1.0;
        }
        double tri = phase < 0.5 ? phase * 2.0 : (1.0 - phase) * 2.0;
        return (float) tri;
    }

    /** The main button: Pause while playing, Retry while a line is still being prepared, otherwise Play. */
    static String playButtonLabel(VoicePlaybackEngine.Status status) {
        if (status == VoicePlaybackEngine.Status.PLAYING) {
            return "Pause";
        }
        if (status == VoicePlaybackEngine.Status.GENERATING) {
            return "Retry";
        }
        return "Play";
    }

    /** "Ignore" normally; "Unignore" while the displayed line is on the ignore list (one-click undo). */
    static String ignoreButtonLabel(VoicePlaybackEngine engine) {
        return engine.isDisplayedLineIgnored() ? "Unignore" : "Ignore";
    }

    @Override
    public void processInput(List<InputEventAPI> events) {
        if (position == null || events == null) {
            return;
        }
        float x = position.getX();
        float y = position.getY();
        float w = position.getWidth();
        float h = position.getHeight();

        float scrubLeft = x + SCRUB_X_PAD;
        float scrubRight = x + w - SCRUB_X_PAD;
        float scrubBottom = y + SCRUB_Y_FROM_BOTTOM - 4f;
        float scrubTop = y + SCRUB_Y_FROM_BOTTOM + SCRUB_HEIGHT + 6f;

        for (InputEventAPI event : events) {
            if (event.isConsumed()) {
                continue;
            }
            if (event.isMouseEvent()) {
                float mx = event.getX();
                float my = event.getY();
                boolean insideBar = mx >= x && mx <= (x + w) && my >= y && my <= (y + h);
                boolean insidePop = mountedPopover != null && inside(popPosition, mx, my);

                // 1) Open popover owns the mouse inside its bounds
                if (insidePop) {
                    if (event.isLMBDownEvent()) {
                        Ctl c = hit(popControls, popPosition, mx, my);
                        if (c != null) {
                            fire(c.id, Src.INPUT);
                        }
                    } else if (event.isMouseScrollEvent() && POP_LIST.equals(mountedPopover)) {
                        int dir = event.getEventValue() > 0 ? -1 : 1;
                        int newScroll = Math.max(0, listScroll + dir);
                        if (newScroll != listScroll) {
                            listScroll = newScroll;
                            popoverDirty = true;
                        }
                    }
                    event.consume();
                    continue;
                }

                // 2) Click outside the open popover closes it (the click itself still reaches the bar button below)
                if (mountedPopover != null && (event.isLMBDownEvent() || event.isRMBDownEvent())) {
                    Ctl onBar = insideBar ? hit(barControls, position, mx, my) : null;
                    boolean isOwnToggle = onBar != null
                            && ((POP_SPEED.equals(mountedPopover) && "SPEED".equals(onBar.id))
                            || (POP_LIST.equals(mountedPopover) && "IGNORE_LIST".equals(onBar.id))
                            || (POP_HISTORY.equals(mountedPopover) && "REPLAY_LIST".equals(onBar.id)));
                    if (!isOwnToggle) {
                        closePopover();
                    }
                }

                // 3) Bar buttons (mouse-click hit testing)
                if (insideBar && event.isLMBDownEvent()) {
                    Ctl c = hit(barControls, position, mx, my);
                    if (c != null) {
                        fire(c.id, Src.INPUT);
                        event.consume();
                        continue;
                    }
                }
                if (insideBar && event.isRMBDownEvent()) {
                    Ctl c = hit(barControls, position, mx, my);
                    if (c != null && ("IGNORE".equals(c.id) || "IGNORE_LIST".equals(c.id))) {
                        fire("IGNORE_LIST", Src.INPUT);
                    }
                    event.consume();
                    continue;
                }

                // 4) Scrub bar
                if (event.isLMBDownEvent() && mx >= scrubLeft && mx <= scrubRight && my >= scrubBottom && my <= scrubTop) {
                    scrubbing = true;
                    engine.seekToFraction((mx - scrubLeft) / Math.max(1f, scrubRight - scrubLeft));
                    event.consume();
                    continue;
                }
                if (event.isLMBUpEvent() && scrubbing) {
                    scrubbing = false;
                    engine.seekToFraction((mx - scrubLeft) / Math.max(1f, scrubRight - scrubLeft));
                    event.consume();
                    continue;
                }
                if (event.isMouseMoveEvent() && scrubbing) {
                    engine.seekToFraction((mx - scrubLeft) / Math.max(1f, scrubRight - scrubLeft));
                    event.consume();
                    continue;
                }

                // Consume every other mouse event inside the bar so nothing leaks to the UI behind it
                if (insideBar) {
                    event.consume();
                }
            } else if (event.isKeyDownEvent()) {
                int key = event.getEventValue();
                if (key == Keyboard.KEY_ESCAPE && (mountedPopover != null || wantedPopover != null)) {
                    closePopover();
                    event.consume();
                } else if (event.isAltDown()) {
                    if (key == Keyboard.KEY_P) {
                        engine.togglePlayPause();
                        event.consume();
                    } else if (key == Keyboard.KEY_S) {
                        engine.stop();
                        event.consume();
                    } else if (key == Keyboard.KEY_R) {
                        engine.replay();
                        event.consume();
                    } else if (key == Keyboard.KEY_N) {
                        engine.skip();
                        event.consume();
                    } else if (key == Keyboard.KEY_M) {
                        engine.toggleMute();
                        event.consume();
                    } else if (key == Keyboard.KEY_I) {
                        perform("IGNORE");
                        event.consume();
                    } else if (key == Keyboard.KEY_C && choicesAction != null) {
                        perform("CHOICES");
                        event.consume();
                    } else if (key == Keyboard.KEY_LEFT) {
                        engine.seekRelativeSeconds(-VoicePlaybackEngine.SEEK_STEP_SECONDS);
                        event.consume();
                    } else if (key == Keyboard.KEY_RIGHT) {
                        engine.seekRelativeSeconds(VoicePlaybackEngine.SEEK_STEP_SECONDS);
                        event.consume();
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ drawing helpers

    private static void drawQuad(float x, float y, float w, float h, Color c, float alphaMult) {
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glColor4f(c.getRed() / 255f, c.getGreen() / 255f, c.getBlue() / 255f, (c.getAlpha() / 255f) * alphaMult);
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(x, y);
        GL11.glVertex2f(x + w, y);
        GL11.glVertex2f(x + w, y + h);
        GL11.glVertex2f(x, y + h);
        GL11.glEnd();
    }

    private static void drawBorder(float x, float y, float w, float h, Color c, float alphaMult) {
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glLineWidth(1.5f);
        GL11.glColor4f(c.getRed() / 255f, c.getGreen() / 255f, c.getBlue() / 255f, (c.getAlpha() / 255f) * alphaMult);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        GL11.glVertex2f(x, y);
        GL11.glVertex2f(x + w, y);
        GL11.glVertex2f(x + w, y + h);
        GL11.glVertex2f(x, y + h);
        GL11.glEnd();
    }

    public static String formatTime(double seconds) {
        int total = Math.max(0, (int) Math.floor(seconds));
        int mins = total / 60;
        int secs = total % 60;
        return mins + ":" + (secs < 10 ? "0" : "") + secs;
    }

    /** The ignored lines in the order the popover shows them: the line ignored most recently comes first. */
    static List<String> newestFirst(List<String> oldestFirst) {
        List<String> out = new ArrayList<>();
        if (oldestFirst != null) {
            for (int i = oldestFirst.size() - 1; i >= 0; i--) {
                out.add(oldestFirst.get(i));
            }
        }
        return out;
    }

    static String truncate(String s, int maxLen) {
        if (s == null) return "";
        return s.length() <= maxLen ? s : (s.substring(0, maxLen - 1) + "...");
    }
}
