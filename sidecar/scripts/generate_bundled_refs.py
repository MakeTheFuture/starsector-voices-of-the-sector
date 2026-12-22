r"""Developer helper: creates the ready-made voice samples in sidecar/bundled_voice_refs/.

Run this once on the development PC (Windows, NVIDIA RTX 4090) from the sidecar folder:

    .venv\Scripts\python.exe scripts\generate_bundled_refs.py

It uses the voice-creation model (Qwen3-TTS 1.7B VoiceDesign) to make one short sample for each
of the 5 Narrator voices and the core faction voices in config/voices.json, and saves each one as
<voice_id>.wav plus <voice_id>.txt (the exact words spoken in the sample).

The sample sentences are neutral and original: they are not lines from Starsector.
Existing pairs are kept unless --force is given. Use --all to also make the named story characters.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

SIDECAR_DIR = Path(__file__).resolve().parents[1]
if str(SIDECAR_DIR) not in sys.path:
    sys.path.insert(0, str(SIDECAR_DIR))

NARRATORS = [
    "narrator_default",
    "narrator_female_calm",
    "narrator_gritty_veteran",
    "narrator_ship_ai",
    "narrator_noir_spacer",
]

CORE_FACTION_VOICES = [
    "hegemony_soldier_m1",
    "hegemony_soldier_m2",
    "hegemony_soldier_f1",
    "hegemony_official_m1",
    "hegemony_official_f1",
    "tritachyon_exec_m1",
    "tritachyon_exec_m2",
    "tritachyon_exec_f1",
    "tritachyon_scientist_f1",
    "persean_aristo_m1",
    "persean_aristo_f1",
    "persean_soldier_m1",
    "diktat_soldier_m1",
    "diktat_soldier_f1",
    "luddic_church_m1",
    "luddic_church_f1",
    "luddic_path_m1",
    "luddic_path_f1",
    "pirate_villain_m1",
    "pirate_villain_m2",
    "pirate_villain_f1",
    "independent_spacer_m1",
    "independent_spacer_m2",
    "independent_spacer_f1",
    "independent_spacer_f2",
    "independent_scientist_m1",
    "independent_scientist_f1",
    "ai_alpha",
    "ai_beta",
    "ai_gamma",
    "ai_omega",
]

# Neutral, original sentences (about 8 seconds spoken). Not taken from Starsector.
REFERENCE_SENTENCES = [
    "The morning train arrived right on time, and the platform slowly filled with travellers carrying bags and coffee.",
    "Please leave the parcel by the front door, and remember to lock the garden gate before you head home tonight.",
    "We spent the afternoon walking along the river, stopping now and then to watch the boats drift past the old bridge.",
    "The recipe is simple enough: warm the pan, add a little oil, and stir gently until everything turns golden brown.",
    "Every winter the library stays open late, and students gather by the tall windows to read and talk in quiet voices.",
    "I checked the weather forecast twice this morning, and it looks like the rain will finally clear by the weekend.",
]


def sentence_for(voice_id: str, index: int) -> str:
    return REFERENCE_SENTENCES[index % len(REFERENCE_SENTENCES)]


def main() -> int:
    parser = argparse.ArgumentParser(description="Create ready-made voice samples for Voices of the Sector.")
    parser.add_argument("--out", default=str(SIDECAR_DIR / "bundled_voice_refs"), help="output folder")
    parser.add_argument("--voices", default=str(SIDECAR_DIR / "config" / "voices.json"), help="voices.json path")
    parser.add_argument("--all", action="store_true", help="also create the named story characters")
    parser.add_argument("--only", nargs="*", default=None, help="only these voice ids")
    parser.add_argument("--force", action="store_true", help="recreate samples that already exist")
    parser.add_argument("--device", default="cuda:0")
    args = parser.parse_args()

    profiles = json.loads(Path(args.voices).read_text(encoding="utf-8")).get("profiles", {})
    if args.only:
        wanted = list(args.only)
    elif args.all:
        wanted = list(profiles.keys())
    else:
        wanted = NARRATORS + CORE_FACTION_VOICES
    missing = [v for v in wanted if v not in profiles]
    if missing:
        print(f"Unknown voice ids in voices.json: {missing}")
        return 1

    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)

    import numpy as np
    import soundfile as sf
    import torch  # noqa: F401
    from qwen_tts import Qwen3TTSModel

    from backends.qwen_backend import QwenTTSBackend

    print(f"Loading {QwenTTSBackend.VOICE_DESIGN_MODEL} on {args.device} ...")
    design = Qwen3TTSModel.from_pretrained(QwenTTSBackend.VOICE_DESIGN_MODEL, device_map=args.device, dtype=torch.bfloat16)

    made = 0
    for index, voice_id in enumerate(wanted):
        wav_path = out / f"{voice_id}.wav"
        txt_path = out / f"{voice_id}.txt"
        if wav_path.is_file() and txt_path.is_file() and not args.force:
            print(f"  kept   {voice_id}")
            continue
        sentence = sentence_for(voice_id, index)
        print(f"  making {voice_id} ...", flush=True)
        wavs, sr = design.generate_voice_design(
            text=sentence,
            language="English",
            instruct=profiles[voice_id].get("instruct", ""),
        )
        samples = np.asarray(wavs[0], dtype=np.float32)
        sf.write(str(wav_path), samples, int(sr), subtype="PCM_16")
        txt_path.write_text(sentence + "\n", encoding="utf-8")
        made += 1
        print(f"  saved  {wav_path.name} + {txt_path.name} ({len(samples) / float(sr):.1f} s)")

    print(f"Done. {made} new voice sample(s) in {out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
