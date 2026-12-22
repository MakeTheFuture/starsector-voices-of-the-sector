"""Lore-grounded Starsector voice catalog and deterministic voice resolver."""

from __future__ import annotations

import hashlib
import json
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List, Optional


@dataclass(frozen=True)
class VoiceProfile:
    voice_id: str
    display_name: str
    gender: str
    faction: str
    archetype: str
    instruct: str
    ref_text: str


class VoiceCatalog:
    """Loads config/voices.json and resolves speakers deterministically."""

    def __init__(
        self,
        profiles: Dict[str, VoiceProfile],
        named_npcs: Dict[str, str],
        pools: Dict[str, List[str]],
        default_narrator: str = "narrator_default",
    ) -> None:
        self.profiles = profiles
        self.named_npcs = {k.lower(): v for k, v in named_npcs.items()}
        self.pools = {k.lower(): list(v) for k, v in pools.items()}
        self.default_narrator = default_narrator

    @classmethod
    def from_json_file(cls, path: Path | str) -> "VoiceCatalog":
        raw = json.loads(Path(path).read_text(encoding="utf-8"))
        profiles: Dict[str, VoiceProfile] = {}
        for vid, entry in raw.get("profiles", {}).items():
            profiles[vid] = VoiceProfile(
                voice_id=vid,
                display_name=entry.get("display_name", vid),
                gender=entry.get("gender", "neutral"),
                faction=entry.get("faction", "neutral"),
                archetype=entry.get("archetype", "spacer"),
                instruct=entry.get("instruct", ""),
                ref_text=entry.get("ref_text", ""),
            )
        return cls(
            profiles=profiles,
            named_npcs=raw.get("named_npcs", {}),
            pools=raw.get("pools", {}),
            default_narrator=raw.get("default_narrator", "narrator_default"),
        )

    def get(self, voice_id: str) -> Optional[VoiceProfile]:
        return self.profiles.get(voice_id)

    def resolve(
        self,
        *,
        requested_voice_id: Optional[str] = None,
        person_id: Optional[str] = None,
        faction: Optional[str] = None,
        archetype: Optional[str] = None,
        gender: Optional[str] = None,
        is_ai_core: bool = False,
        ai_core_id: Optional[str] = None,
        is_narrator: bool = False,
    ) -> VoiceProfile:
        if is_narrator:
            # Players pick their Narrator voice in the mod settings; honour it when it is a real Narrator profile.
            if requested_voice_id:
                chosen = self.profiles.get(requested_voice_id)
                if chosen is not None and chosen.archetype == "narrator":
                    return chosen
            return self.profiles[self.default_narrator]

        if requested_voice_id and requested_voice_id in self.profiles:
            return self.profiles[requested_voice_id]

        if person_id:
            pid = person_id.strip().lower()
            if pid in self.named_npcs and self.named_npcs[pid] in self.profiles:
                return self.profiles[self.named_npcs[pid]]

        if is_ai_core:
            core = (ai_core_id or "").strip().lower()
            if "omega" in core and "ai_omega" in self.profiles:
                return self.profiles["ai_omega"]
            if "beta" in core and "ai_beta" in self.profiles:
                return self.profiles["ai_beta"]
            if "gamma" in core and "ai_gamma" in self.profiles:
                return self.profiles["ai_gamma"]
            if "ai_alpha" in self.profiles:
                return self.profiles["ai_alpha"]

        fac = _normalize_faction(faction)
        arch = (archetype or "default").strip().lower() or "default"
        gen = _normalize_gender(gender)

        candidates = (
            f"{fac}:{arch}:{gen}",
            f"{fac}:default:{gen}",
            f"default:{arch}:{gen}",
            f"default:default:{gen}",
            "default:default:male",
        )
        for key in candidates:
            pool = self.pools.get(key)
            if pool:
                seed = (person_id or f"{fac}:{arch}:{gen}").encode("utf-8")
                idx = int(hashlib.sha256(seed).hexdigest()[:8], 16) % len(pool)
                chosen = pool[idx]
                if chosen in self.profiles:
                    return self.profiles[chosen]

        return self.profiles[self.default_narrator]


def _normalize_faction(faction: Optional[str]) -> str:
    if not faction:
        return "independent"
    f = faction.strip().lower()
    if f in ("persean_league", "persean"):
        return "persean"
    if f in ("remnants", "remnant"):
        return "remnant"
    return f


def _normalize_gender(gender: Optional[str]) -> str:
    if not gender:
        return "male"
    g = gender.strip().lower()
    if g.startswith("f"):
        return "female"
    return "male"
