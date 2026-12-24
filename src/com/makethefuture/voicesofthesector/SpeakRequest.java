package com.makethefuture.voicesofthesector;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * TTS synthesis request sent to the local Qwen3-TTS 1.7B Voice Engine.
 */
public final class SpeakRequest {

    private final String text;
    private final String voiceId;
    private final String emotion;
    private final boolean narrator;
    private final SpeakerInfo speaker;
    private volatile long detectedAtNanos = System.nanoTime();
    private volatile boolean interfaceLine = false;
    /** Ship Radio Effect: this character line is heard over a ship hail or comm transmission. */
    private volatile boolean radioEffect = false;

    public SpeakRequest(String text, String voiceId, String emotion, boolean narrator, SpeakerInfo speaker) {
        this.text = text == null ? "" : text.trim();
        this.voiceId = voiceId == null ? VoiceProfileResolver.NARRATOR_VOICE_ID : voiceId;
        this.emotion = (emotion == null || emotion.trim().isEmpty()) ? "neutral" : emotion.trim().toLowerCase();
        this.narrator = narrator;
        this.speaker = speaker != null ? speaker : SpeakerInfo.NARRATOR;
    }

    /** When the dialog text behind this request was first noticed (for the timing log). */
    public long getDetectedAtNanos() { return detectedAtNanos; }

    /** Restarts the detection clock, e.g. when the player replays this line. */
    public void markDetected() { detectedAtNanos = System.nanoTime(); }

    /**
     * Marks this as a spoken menu hint (a choice being read, "You chose...", a switch being flipped) rather than
     * a line of the story, so it is not offered in the replay list.
     */
    public SpeakRequest asInterfaceLine() {
        interfaceLine = true;
        return this;
    }

    public boolean isInterfaceLine() { return interfaceLine; }

    /** Turns the Ship Radio Effect on or off for this line (each version keeps its own saved sound). */
    public SpeakRequest withRadioEffect(boolean on) {
        if (radioEffect != on) {
            radioEffect = on;
            cachedKey = null;
        }
        return this;
    }

    public boolean isRadioEffect() { return radioEffect; }

    public String getText() { return text; }
    public String getVoiceId() { return voiceId; }
    public String getEmotion() { return emotion; }
    public boolean isNarrator() { return narrator; }
    public SpeakerInfo getSpeaker() { return speaker; }

    public String getDisplaySpeakerName() {
        return narrator ? "Narrator" : speaker.getName();
    }

    private volatile String cachedKey;

    public String cacheKey() {
        String k = cachedKey;
        if (k == null) {
            k = computeCacheKey();
            cachedKey = k;
        }
        return k;
    }

    private String computeCacheKey() {
        String raw = voiceId + "|" + emotion + "|" + text + (radioEffect ? "|radio" : "");
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b & 0xFF));
            }
            return hex.toString();
        } catch (Exception e) {
            return Integer.toHexString(raw.hashCode());
        }
    }

    public String toJson() {
        StringBuilder sb = new StringBuilder(256);
        sb.append('{');
        appendField(sb, "text", text);
        sb.append(',');
        appendField(sb, "voice_id", voiceId);
        sb.append(',');
        appendField(sb, "emotion", emotion);
        sb.append(',');
        appendField(sb, "person_id", speaker.getPersonId());
        sb.append(',');
        appendField(sb, "speaker_name", getDisplaySpeakerName());
        sb.append(',');
        appendField(sb, "faction", speaker.getFactionId());
        sb.append(',');
        appendField(sb, "archetype", speaker.getVoiceArchetype());
        sb.append(',');
        appendField(sb, "gender", speaker.getGender());
        sb.append(',');
        sb.append("\"is_ai_core\":").append(speaker.isAiCore());
        sb.append(',');
        appendField(sb, "ai_core_id", speaker.getAiCoreId());
        sb.append(',');
        sb.append("\"is_narrator\":").append(narrator);
        if (radioEffect) {
            sb.append(",\"radio_effect\":true");
        }
        sb.append('}');
        return sb.toString();
    }

    private static void appendField(StringBuilder sb, String key, String value) {
        sb.append('"').append(key).append("\":\"").append(escapeJson(value)).append('"');
    }

    public static String escapeJson(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }
}
