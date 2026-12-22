# Voices of the Sector v0.4.0: Technical Notes

This document is for modders and developers who want to know how Voices of the Sector works under the hood. Players only need the [README](../README.md).

## Architecture Overview

```mermaid
flowchart TD
    subgraph GAME["Inside Starsector (Java Mod)"]
        D["Dialog or Popup Opens<br/>Text Panel, Comm Directory, Confirm Prompt, or Tutorial Hint"] --> V["Vision Impaired Mode (F7)<br/>Speaker Announcement, Choice Readback, Mouse-Over & Hint Popups"]
        D --> S["Split Narration vs. Quoted Speech<br/>Filter Clicked Options & Status Lines"]
        V --> R
        S --> R["Voice Resolver<br/>Character ID, Faction, Role & Gender"]
        R --> P["Floating Voice Player & Audio Cache<br/>Play, Pause, Seek, Speed, Replay History, Ignore, Quiet for This Dialog"]
        L["LunaLib Settings<br/>Narrator Previews, Voice Quality, Ship Radio Effect, Music Ducking, Accessibility"] -.-> P
    end

    P -- "HTTP (127.0.0.1:18421)<br/>Text + Voice + Emotion + Radio Flag" --> Q

    subgraph ENGINE["Local Voice Engine (Python + CUDA)"]
        Q["Single-Worker Cancellable Queue<br/>Live /health Status & First-Time Voice Progress"] --> N["Text & Lore Normalizer<br/>Pronunciation Dictionary"]
        N --> C{"Disk Audio Cache<br/>(500 MB limit, pronunciation fingerprint)"}
        C -- "Hit (Instant)" --> A["Stream WAV / PCM Audio"]
        C -- "Miss" --> B["Voice Reference Lookup<br/>bundled_voice_refs, then saved voice_refs"]
        B -- "Found" --> M["Qwen3-TTS Base<br/>1.7B (Quality) or 0.6B (Fast / Low VRAM)"]
        B -- "Not found" --> VD["Qwen3-TTS 1.7B VoiceDesign<br/>Loaded only when needed"]
        VD --> M
        M --> FX{"Ship Radio Effect?"}
        FX -- "Yes" --> RF["Radio Filter<br/>Voice band + warmth + faint hiss"]
        FX -- "No" --> C
        RF --> C
        M --> A
        RF --> A
    end

    A -- "Streamed PCM / WAV" --> P
```

## Java Mod Components

- **Dialog & Foreground Popup Watcher (`DialogWatcherScript`, `ForegroundPopup`, `DialogTextSplitter`, `DialogLineFilter`):** Watches Starsector's `InteractionDialogAPI` text panel and foreground child popups (Comm Directory and Confirmation prompts). Splits narration from quoted character speech and filters out echoed clicked options and system status lines.
- **Vision Impaired Mode (`AccessibilityReader`, `HoverHitTest`, `HintPopupReader`):** Toggled with `F7` (rebindable in LunaLib) with spoken and on-screen confirmation. Five independent Accessibility switches in LunaLib. Dimmed background choices are suppressed while a foreground popup is open. `HintPopupReader` finds tutorial / hint popups (panels with a "Don't show this again" tick box) from a plain copy of what is on screen, reads the hint, and appends "This hint won't be shown again in the future." when the box is ticked.
- **Floating Voice Player & Playback Engine (`VoiceoverMiniPlayer`, `VoicePlaybackEngine`, `ReplayHistory`):** Play/Pause/Retry, Stop, ±5s seek, Replay with a 10-line history dropdown, Skip, Speed (0.25x to 2.00x), Ignore dropdown (with **Quiet for This Dialog** at the top), Mute, and first-time voice creation progress. "Quiet for This Dialog" stops playback and speaks nothing new until the next conversation.
- **Music Ducking (`MusicDucking`):** While a voice is actually being heard, the game is asked every frame to lower its music (to 30% of normal). The game restores the music by itself on any frame it is not asked.
- **Ship Radio Effect Gate (`RadioEffectGate`):** Requests the radio sound only when the setting is on, Vision Impaired Mode is off, the line is spoken by a character (never the Narrator or interface lines), and the conversation is a ship hail or comm transmission. Talking to a fleet counts as comms. In a station or colony, the game's own choices tell the two apart ("Cut the comm link" means a comm transmission; choices leading back to the bar mean face to face). The decision is kept until the conversation ends.
- **Voice Quality Sync (`VoiceQualitySync`):** Sends the chosen Voice Quality (`"1.7b"` or `"0.6b"`) to `POST /settings` once the Voice Engine answers, and again whenever the choice changes. It runs on its own thread so the game never waits.
- **LunaLib Integration (`VoiceoverConfig`, `LunaVoicePicker`, `MenuPreviewPlugin`, `NarratorLivePreview`):** Live settings reload and instant click-to-preview narrator voices. LunaLib is optional; without it the mod uses its built-in defaults.

### ScriptClassLoader Compliance

Starsector compiles mod scripts with its `ScriptClassLoader`, which blocks some Java classes. `tools/build.sh` checks both the source and the compiled bytecode for `java.lang.reflect`, `java.io.File*`, `java.io.ByteArrayOutputStream` and `java.nio.file`, and fails the build if any appear. All UI reading uses public interfaces (`UIPanelAPI`, `LabelAPI`, `ButtonAPI`, `PositionAPI`), and saved data (ignored lines) is kept by the Voice Engine rather than written by the Java mod.

## Voice Engine HTTP API

The Voice Engine is a local FastAPI server on `127.0.0.1:18421` (loopback only).

| Method & path | Purpose |
| :--- | :--- |
| `GET /health` | `status`, `version`, `ready`, `busy`, `queue_depth`, `design_in_progress`, `design_voice_name`, `last_error`, `model_size`, engine info, and `cache` stats (`entries`, `total_bytes`, `hits`, `misses`, `max_cache_mb`, `pronunciations_fingerprint`). |
| `GET /settings` | Current `model_size` and `max_cache_mb`. |
| `POST /settings` | Body `{"model_size": "1.7b"\|"0.6b", "max_cache_mb": 500}` (both optional). Returns 400 for an unknown `model_size`. Changing the size unloads the Base model and clears its prompt cache. |
| `GET /v1/voices` | Voice catalog: default narrator, named NPCs, and every profile's display name, gender, faction and archetype. |
| `POST /v1/speak` | Returns a complete `audio/wav` clip. |
| `POST /v1/speak/stream` | Returns raw 16-bit signed little-endian mono 24 kHz PCM while it is being generated (`X-Sample-Rate` header). |
| `GET / POST / DELETE /v1/ignore` | List, add and remove ignored lines. |

**Speak request body** (`SpeakPayload`): `text` (1–4000 chars), and optional `voice_id`, `emotion` (default `neutral`), `person_id`, `speaker_name`, `faction`, `archetype`, `gender`, `is_ai_core`, `ai_core_id`, `is_narrator`, `replace_others` (cancels every other waiting or running line first) and `radio_effect`.

**Response headers:** `X-Voiceover-Cache` (`HIT`, `MISS` or `SILENT`), `X-Voiceover-Voice-Id`, `X-Voiceover-Backend` (includes the model size, e.g. `qwen3-tts-1.7b`), `X-Voiceover-Busy`, `X-Voiceover-Queue-Depth`, and when a voice still has to be created, `X-Voiceover-New-Voice: 1` with `X-Voiceover-Voice-Name`. Lines with nothing to say (such as `* * *` scene breaks) return a short silent clip marked `SILENT`. A cancelled line returns HTTP 499.

Jobs run one at a time on a single-worker cancellable queue (`job_queue.py`). Dropping a stream connection cancels its job straight away.

## Voice References and Lazy VoiceDesign Loading

Each voice profile in `sidecar/config/voices.json` has a VoiceDesign prompt and a reference sentence. A voice needs a short reference clip before the Base model can speak in it.

Lookup order for a voice's reference clip:

1. `sidecar/bundled_voice_refs/<voice_id>.wav` (shipped with the mod), with `<voice_id>.txt` giving the exact words spoken in it.
2. `sidecar/audio_cache/voice_refs/<voice_id>.wav` (created earlier on the player's PC).
3. Otherwise the clip is created with `Qwen3-TTS-12Hz-1.7B-VoiceDesign` and saved to `voice_refs`.

At startup (`preload`), VoiceDesign is loaded only if a warm-up voice (the Narrator) has no reference clip. With bundled references in place, startup loads only the Base model, which roughly halves video memory use and removes the VoiceDesign download. A voice without any reference still loads VoiceDesign on first use. The bundled folder can be moved with `VOTS_BUNDLED_REFS_DIR`. Developer helper: `sidecar/scripts/generate_bundled_refs.py` (not shipped in the release zip).

**Model sizes:** Quality uses `Qwen/Qwen3-TTS-12Hz-1.7B-Base`; Fast / Low VRAM uses `Qwen/Qwen3-TTS-12Hz-0.6B-Base`. The default is `1.7b` and can be preset with `VOTS_MODEL_SIZE`. `faster-qwen3-tts` is used when installed (fast mode with live streaming); otherwise the standard `qwen-tts` path is used.

## Audio Cache

- Saved clips live in `sidecar/audio_cache/clips/<key>.wav`.
- The key is a SHA-256 of `backend|voice_id|emotion|spoken_text|pron:<fingerprint>`, plus `|radio` when the Ship Radio Effect was applied. The backend name includes the model size, so Quality and Fast clips never mix.
- **Pronunciation fingerprint:** the first 12 hex characters of the SHA-256 of `sidecar/config/pronunciations.json`. Editing that file changes every key, so old clips are no longer found and lines are made again with the new pronunciations. The old files stay until the size limit removes them.
- **500 MB limit (LRU):** after each save, if the clips folder is over the limit, the clips with the oldest last-used time are deleted until it fits. Reading a clip updates its last-used time. Only `.wav` files inside the clips folder are removed; `voice_refs` is never touched. The limit can be changed with `VOTS_MAX_CACHE_MB` or `POST /settings`.
- Clips are written to a `.tmp` file and renamed, so a half-written clip is never read.
- `reset_voice_engine.bat` option 1 deletes `audio_cache\clips`; option 2 deletes the Voice Engine's Python setup folder.

## Ship Radio Effect Pipeline

Implemented in `sidecar/radio_fx.py` (SciPy / NumPy), applied by the Voice Engine when `radio_effect` is true:

1. 4th-order Butterworth band-pass filter, about 300 Hz to 3400 Hz (the classic telephone / radio voice band). Filter state carries across streamed chunks so there are no clicks between them.
2. Mild soft-clipping warmth (`tanh` drive 1.6).
3. Very faint comms hiss (level 0.004 relative to full scale).
4. Loudness matching to the original chunk, smoothed across streamed chunks, with peak limiting at 0.99.
5. For whole clips, a 10 ms fade in and out.

If the effect fails or SciPy is missing, the normal line is played. Radio and non-radio versions of the same line are cached separately.

## Environment Variables

| Variable | Default | Meaning |
| :--- | :--- | :--- |
| `VOTS_MODEL_SIZE` | `1.7b` | Starting Voice Quality (`1.7b` or `0.6b`). The in-game setting overrides it. |
| `VOTS_MAX_CACHE_MB` | `500` | Audio Cache size limit. |
| `VOTS_BUNDLED_REFS_DIR` | `sidecar/bundled_voice_refs` | Folder of ready-made voice references. |
| `VOICEOVER_PRELOAD` | `1` | Load models at startup (`0` loads on first use). |

## Building and Testing from Source

```bash
# ScriptClassLoader check, compile (Java 17), bytecode check, Java tests, release zip
./tools/build.sh 0.4.0

# Voice Engine tests
cd sidecar && .venv/bin/pytest -v tests
```

The build needs JDK 17 and a Starsector install. Set `JDK_HOME` to your JDK 17 folder and `STARSECTOR_DIR` to your Starsector folder if they are not found automatically (a JDK 17 on `PATH` or in a `tools/jdk17` folder next to the repo, and a `starsector-linux/starsector` folder next to the repo).

## Licenses

Voices of the Sector is MIT licensed. See [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) for the licenses of Qwen3-TTS, faster-qwen3-tts, PyTorch, SciPy and LunaLib.
