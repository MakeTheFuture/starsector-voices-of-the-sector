package com.makethefuture.voicesofthesector;

import com.fs.starfarer.api.characters.FullName;
import com.fs.starfarer.api.characters.PersonAPI;

/**
 * Immutable snapshot of an active Starsector PersonAPI for thread-safe voice resolution.
 */
public final class SpeakerInfo {

    public static final SpeakerInfo NARRATOR = new SpeakerInfo(
            "narrator", "Narrator", "neutral", "narrator", "male", "", "", false, "", ""
    );

    private final String personId;
    private final String name;
    private final String factionId;
    private final String voiceArchetype;
    private final String gender;
    private final String rank;
    private final String post;
    private final boolean aiCore;
    private final String aiCoreId;
    private final String portraitSprite;

    public SpeakerInfo(
            String personId,
            String name,
            String factionId,
            String voiceArchetype,
            String gender,
            String rank,
            String post,
            boolean aiCore,
            String aiCoreId,
            String portraitSprite
    ) {
        this.personId = safe(personId);
        this.name = safe(name);
        this.factionId = safe(factionId);
        this.voiceArchetype = safe(voiceArchetype);
        this.gender = safe(gender);
        this.rank = safe(rank);
        this.post = safe(post);
        this.aiCore = aiCore;
        this.aiCoreId = safe(aiCoreId);
        this.portraitSprite = safe(portraitSprite);
    }

    public static SpeakerInfo fromPersonAPI(PersonAPI person) {
        if (person == null) {
            return null;
        }
        String id = safe(person.getId());
        String displayName = safe(person.getNameString());
        if (displayName.isEmpty() && person.getName() != null) {
            displayName = safe(person.getName().getFullName());
        }
        String faction = (person.getFaction() != null) ? safe(person.getFaction().getId()) : "independent";
        String voice = safe(person.getVoice());
        String genderStr = "male";
        if (person.getGender() == FullName.Gender.FEMALE) {
            genderStr = "female";
        } else if (person.getGender() == FullName.Gender.ANY) {
            genderStr = "neutral";
        }
        return new SpeakerInfo(
                id,
                displayName.isEmpty() ? "Unknown Speaker" : displayName,
                faction.isEmpty() ? "independent" : faction,
                voice,
                genderStr,
                safe(person.getRank()),
                safe(person.getPost()),
                person.isAICore(),
                safe(person.getAICoreId()),
                safe(person.getPortraitSprite())
        );
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    public String getPersonId() { return personId; }
    public String getName() { return name; }
    public String getFactionId() { return factionId; }
    public String getVoiceArchetype() { return voiceArchetype; }
    public String getGender() { return gender; }
    public String getRank() { return rank; }
    public String getPost() { return post; }
    public boolean isAiCore() { return aiCore; }
    public String getAiCoreId() { return aiCoreId; }
    public String getPortraitSprite() { return portraitSprite; }
}
