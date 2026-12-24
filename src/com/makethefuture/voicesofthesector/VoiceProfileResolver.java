package com.makethefuture.voicesofthesector;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Deterministic lore-grounded Starsector voice resolver.
 *
 * Mirrors sidecar/config/voices.json so the Java mod and local Qwen3-TTS 1.7B
 * Voice Engine agree on exact voice profile IDs:
 *   1. Narrator -> "narrator_default"
 *   2. Pinned named story NPCs (keyed by People.* ID) -> "npc_<id>"
 *   3. AI cores -> "ai_alpha" / "ai_beta" / "ai_gamma" / "ai_omega"
 *   4. Generic NPCs -> deterministic SHA-256(personId) % pool.length within
 *      (faction, archetype, gender) with graceful fallback chain.
 */
public final class VoiceProfileResolver {

    public static final String NARRATOR_VOICE_ID = "narrator_default";

    private static final Map<String, String> NAMED_NPCS;
    private static final Map<String, String[]> POOLS;

    static {
        Map<String, String> npcs = new HashMap<>();
        npcs.put("daud", "npc_daud");
        npcs.put("baird", "npc_baird");
        npcs.put("sebestyen", "npc_sebestyen");
        npcs.put("cotton", "npc_cotton");
        npcs.put("kanta", "npc_kanta");
        npcs.put("arroyo", "npc_arroyo");
        npcs.put("reynard_hannan", "npc_reynard_hannan");
        npcs.put("gargoyle", "npc_gargoyle");
        npcs.put("coureuse", "npc_coureuse");
        npcs.put("elek", "npc_elek");
        npcs.put("andrada", "npc_andrada");
        npcs.put("macario", "npc_macario");
        npcs.put("hyder", "npc_hyder");
        npcs.put("ibrahim", "npc_ibrahim");
        npcs.put("siyavong", "npc_siyavong");
        npcs.put("sun", "npc_sun");
        npcs.put("horus_yaribay", "npc_horus_yaribay");
        npcs.put("neriene_rao", "npc_neriene_rao");
        npcs.put("jaspis", "npc_jaspis");
        npcs.put("clone_loke", "npc_clone_loke");
        npcs.put("robed_man", "npc_robed_man");
        NAMED_NPCS = Collections.unmodifiableMap(npcs);

        Map<String, String[]> pools = new HashMap<>();
        pools.put("hegemony:soldier:male", new String[]{"hegemony_soldier_m1", "hegemony_soldier_m2"});
        pools.put("hegemony:soldier:female", new String[]{"hegemony_soldier_f1"});
        pools.put("hegemony:official:male", new String[]{"hegemony_official_m1", "hegemony_soldier_m1"});
        pools.put("hegemony:official:female", new String[]{"hegemony_official_f1", "hegemony_soldier_f1"});
        pools.put("hegemony:default:male", new String[]{"hegemony_soldier_m1", "hegemony_soldier_m2", "hegemony_official_m1"});
        pools.put("hegemony:default:female", new String[]{"hegemony_soldier_f1", "hegemony_official_f1"});

        pools.put("tritachyon:business:male", new String[]{"tritachyon_exec_m1", "tritachyon_exec_m2"});
        pools.put("tritachyon:business:female", new String[]{"tritachyon_exec_f1"});
        pools.put("tritachyon:scientist:female", new String[]{"tritachyon_scientist_f1", "tritachyon_exec_f1"});
        pools.put("tritachyon:default:male", new String[]{"tritachyon_exec_m1", "tritachyon_exec_m2"});
        pools.put("tritachyon:default:female", new String[]{"tritachyon_exec_f1", "tritachyon_scientist_f1"});

        pools.put("persean:aristo:male", new String[]{"persean_aristo_m1"});
        pools.put("persean:aristo:female", new String[]{"persean_aristo_f1"});
        pools.put("persean:soldier:male", new String[]{"persean_soldier_m1", "persean_aristo_m1"});
        pools.put("persean:default:male", new String[]{"persean_aristo_m1", "persean_soldier_m1"});
        pools.put("persean:default:female", new String[]{"persean_aristo_f1"});

        pools.put("sindrian_diktat:default:male", new String[]{"diktat_soldier_m1"});
        pools.put("sindrian_diktat:default:female", new String[]{"diktat_soldier_f1"});
        pools.put("lions_guard:default:male", new String[]{"diktat_soldier_m1"});
        pools.put("lions_guard:default:female", new String[]{"diktat_soldier_f1"});

        pools.put("luddic_church:default:male", new String[]{"luddic_church_m1"});
        pools.put("luddic_church:default:female", new String[]{"luddic_church_f1"});
        pools.put("knights_of_ludd:default:male", new String[]{"luddic_church_m1"});
        pools.put("knights_of_ludd:default:female", new String[]{"luddic_church_f1"});

        pools.put("luddic_path:default:male", new String[]{"luddic_path_m1"});
        pools.put("luddic_path:default:female", new String[]{"luddic_path_f1"});

        pools.put("pirates:default:male", new String[]{"pirate_villain_m1", "pirate_villain_m2"});
        pools.put("pirates:default:female", new String[]{"pirate_villain_f1"});

        pools.put("independent:scientist:male", new String[]{"independent_scientist_m1"});
        pools.put("independent:scientist:female", new String[]{"independent_scientist_f1"});
        pools.put("independent:default:male", new String[]{"independent_spacer_m1", "independent_spacer_m2"});
        pools.put("independent:default:female", new String[]{"independent_spacer_f1", "independent_spacer_f2"});

        pools.put("default:pather:male", new String[]{"luddic_path_m1"});
        pools.put("default:pather:female", new String[]{"luddic_path_f1"});
        pools.put("default:faithful:male", new String[]{"luddic_church_m1"});
        pools.put("default:faithful:female", new String[]{"luddic_church_f1"});
        pools.put("default:villain:male", new String[]{"pirate_villain_m1", "pirate_villain_m2"});
        pools.put("default:villain:female", new String[]{"pirate_villain_f1"});
        pools.put("default:aristo:male", new String[]{"persean_aristo_m1"});
        pools.put("default:aristo:female", new String[]{"persean_aristo_f1"});
        pools.put("default:business:male", new String[]{"tritachyon_exec_m1", "independent_spacer_m2"});
        pools.put("default:business:female", new String[]{"tritachyon_exec_f1", "independent_spacer_f2"});
        pools.put("default:scientist:male", new String[]{"independent_scientist_m1"});
        pools.put("default:scientist:female", new String[]{"independent_scientist_f1", "tritachyon_scientist_f1"});
        pools.put("default:soldier:male", new String[]{"hegemony_soldier_m1", "persean_soldier_m1"});
        pools.put("default:soldier:female", new String[]{"hegemony_soldier_f1", "diktat_soldier_f1"});
        pools.put("default:official:male", new String[]{"hegemony_official_m1"});
        pools.put("default:official:female", new String[]{"hegemony_official_f1"});
        pools.put("default:default:male", new String[]{"independent_spacer_m1", "independent_spacer_m2"});
        pools.put("default:default:female", new String[]{"independent_spacer_f1", "independent_spacer_f2"});
        POOLS = Collections.unmodifiableMap(pools);
    }

    private VoiceProfileResolver() {
    }

    public static String resolve(SpeakerInfo speaker, boolean isNarrator) {
        return resolve(speaker, isNarrator, NARRATOR_VOICE_ID);
    }

    /** Like {@link #resolve(SpeakerInfo, boolean)} but uses the Narrator voice the player picked in the settings. */
    public static String resolve(SpeakerInfo speaker, boolean isNarrator, String narratorVoiceId) {
        String narrator = (narratorVoiceId == null || narratorVoiceId.trim().isEmpty()) ? NARRATOR_VOICE_ID : narratorVoiceId;
        if (isNarrator || speaker == null) {
            return narrator;
        }

        String pid = speaker.getPersonId().toLowerCase();
        if (!pid.isEmpty() && NAMED_NPCS.containsKey(pid)) {
            return NAMED_NPCS.get(pid);
        }

        if (speaker.isAiCore()) {
            String core = speaker.getAiCoreId().toLowerCase();
            if (core.contains("omega")) return "ai_omega";
            if (core.contains("beta")) return "ai_beta";
            if (core.contains("gamma")) return "ai_gamma";
            return "ai_alpha";
        }

        String fac = normalizeFaction(speaker.getFactionId());
        String arch = speaker.getVoiceArchetype().isEmpty() ? "default" : speaker.getVoiceArchetype().toLowerCase();
        String gen = normalizeGender(speaker.getGender());

        String[] keys = new String[]{
                fac + ":" + arch + ":" + gen,
                fac + ":default:" + gen,
                "default:" + arch + ":" + gen,
                "default:default:" + gen,
                "default:default:male"
        };

        for (String key : keys) {
            String[] pool = POOLS.get(key);
            if (pool != null && pool.length > 0) {
                String seed = pid.isEmpty() ? (fac + ":" + arch + ":" + gen) : pid;
                int idx = deterministicIndex(seed, pool.length);
                return pool[idx];
            }
        }
        return narrator;
    }

    static int deterministicIndex(String seed, int poolSize) {
        if (poolSize <= 1) {
            return 0;
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(seed.getBytes(StandardCharsets.UTF_8));
            long unsigned32 = ((digest[0] & 0xFFL) << 24)
                    | ((digest[1] & 0xFFL) << 16)
                    | ((digest[2] & 0xFFL) << 8)
                    | (digest[3] & 0xFFL);
            return (int) (unsigned32 % poolSize);
        } catch (Exception e) {
            return Math.floorMod(seed.hashCode(), poolSize);
        }
    }

    private static String normalizeFaction(String faction) {
        if (faction == null || faction.trim().isEmpty()) {
            return "independent";
        }
        String f = faction.trim().toLowerCase();
        if ("persean_league".equals(f)) return "persean";
        if ("remnants".equals(f)) return "remnant";
        return f;
    }

    private static String normalizeGender(String gender) {
        if (gender != null && gender.trim().toLowerCase().startsWith("f")) {
            return "female";
        }
        return "male";
    }
}
