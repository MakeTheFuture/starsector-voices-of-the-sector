"""Local disk cache for synthesized WAV audio clips."""

from __future__ import annotations

import hashlib
import logging
import os
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Optional

logger = logging.getLogger("starsector_voiceover")

DEFAULT_MAX_CACHE_MB = 500
NO_PRONUNCIATIONS = "none"


@dataclass(frozen=True)
class CacheStats:
    entries: int
    total_bytes: int
    hits: int
    misses: int


def pronunciations_fingerprint(path: Path | str) -> str:
    """Short SHA-256 fingerprint of the pronunciation list, so edited pronunciations make new saved clips."""
    try:
        data = Path(path).read_bytes()
    except OSError:
        return NO_PRONUNCIATIONS
    return hashlib.sha256(data).hexdigest()[:12]


class DiskAudioCache:
    """Deterministic SHA-256 disk cache keyed by voice, emotion, text, backend, effects and pronunciations.

    Keeps the saved clips under a size limit (default 500 MB) by removing the clips that were
    played longest ago. Only files inside the clips folder are ever removed.
    """

    def __init__(
        self,
        cache_dir: Path | str,
        *,
        max_cache_mb: float = DEFAULT_MAX_CACHE_MB,
        pronunciations_fingerprint: str = NO_PRONUNCIATIONS,
    ) -> None:
        self.cache_dir = Path(cache_dir)
        self.cache_dir.mkdir(parents=True, exist_ok=True)
        self.hits = 0
        self.misses = 0
        self.max_cache_mb = float(max_cache_mb)
        self.pronunciations_fingerprint = pronunciations_fingerprint
        self.evicted = 0

    def make_key(
        self,
        voice_id: str,
        emotion: str,
        spoken_text: str,
        backend_name: str,
        *,
        radio_effect: bool = False,
    ) -> str:
        payload = f"{backend_name}|{voice_id}|{emotion.strip().lower()}|{spoken_text.strip()}"
        payload += f"|pron:{self.pronunciations_fingerprint}"
        if radio_effect:
            payload += "|radio"
        return hashlib.sha256(payload.encode("utf-8")).hexdigest()

    def _path_for(self, key: str) -> Path:
        return self.cache_dir / f"{key}.wav"

    def get(self, key: str) -> Optional[bytes]:
        path = self._path_for(key)
        if path.is_file():
            self.hits += 1
            data = path.read_bytes()
            try:
                os.utime(path, None)  # remember that this clip was used recently
            except OSError:
                pass
            return data
        self.misses += 1
        return None

    def put(self, key: str, wav_bytes: bytes) -> Path:
        path = self._path_for(key)
        tmp = path.with_suffix(".wav.tmp")
        tmp.parent.mkdir(parents=True, exist_ok=True)
        tmp.write_bytes(wav_bytes)
        tmp.replace(path)
        self.enforce_limit(keep=path)
        return path

    @property
    def max_bytes(self) -> int:
        return int(self.max_cache_mb * 1024 * 1024)

    def set_max_cache_mb(self, max_cache_mb: float) -> int:
        self.max_cache_mb = float(max_cache_mb)
        return self.enforce_limit()

    def enforce_limit(self, keep: Optional[Path] = None) -> int:
        """Removes the least recently used saved clips until the clips folder fits the size limit."""
        limit = self.max_bytes
        if limit <= 0 or not self.cache_dir.is_dir():
            return 0
        entries = []
        total = 0
        for f in self.cache_dir.glob("*.wav"):
            try:
                st = f.stat()
            except OSError:
                continue
            if not f.is_file():
                continue
            entries.append((st.st_mtime, f, st.st_size))
            total += st.st_size
        if total <= limit:
            return 0
        entries.sort(key=lambda e: e[0])  # oldest use first
        removed = 0
        for _mtime, f, size in entries:
            if total <= limit:
                break
            if keep is not None and f == keep:
                continue
            try:
                f.unlink()
            except OSError:
                continue
            total -= size
            removed += 1
        if removed:
            self.evicted += removed
            logger.info("Removed %d older saved voice clip(s) to keep the saved audio under %d MB", removed, int(self.max_cache_mb))
        return removed

    def stats(self) -> CacheStats:
        files = list(self.cache_dir.glob("*.wav")) if self.cache_dir.is_dir() else []
        total_bytes = sum(f.stat().st_size for f in files if f.is_file())
        return CacheStats(
            entries=len(files),
            total_bytes=total_bytes,
            hits=self.hits,
            misses=self.misses,
        )
