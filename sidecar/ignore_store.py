"""Persistent, human-readable list of dialog lines the player never wants spoken.

Stored as pretty-printed JSON (sidecar/config/ignored_lines.json by default) so players
can open it in any text editor to inspect, edit, or undo ignored lines.
"""

from __future__ import annotations

import json
import re
import threading
from datetime import datetime, timezone
from pathlib import Path
from typing import Dict, List

_WS = re.compile(r"\s+")
_QUOTE_MAP = str.maketrans(
    {"\u201c": '"', "\u201d": '"', "\u2018": "'", "\u2019": "'", "\u2013": "-", "\u2014": "-"}
)


def normalize_line(text: str) -> str:
    """Normalize a line for matching: curly quotes -> ascii, collapse whitespace, lowercase."""
    if text is None:
        return ""
    return _WS.sub(" ", text.translate(_QUOTE_MAP)).strip().lower()


class IgnoreStore:
    def __init__(self, path: Path | str) -> None:
        self.path = Path(path)
        self._lock = threading.Lock()
        self._entries: Dict[str, Dict[str, str]] = {}
        self._load()

    def _load(self) -> None:
        if not self.path.is_file():
            return
        try:
            data = json.loads(self.path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return
        for item in data.get("lines", []) if isinstance(data, dict) else []:
            text = item.get("text") if isinstance(item, dict) else item
            if isinstance(text, str) and normalize_line(text):
                added = item.get("added", "") if isinstance(item, dict) else ""
                self._entries[normalize_line(text)] = {"text": text.strip(), "added": str(added)}

    def _save(self) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        payload = {
            "_comment": "Lines the Voiceover mod will never speak. Edit or delete entries freely (the game re-reads this list when a save loads), or use the Ignore list button (v) in the mini player.",
            "lines": list(self._entries.values()),
        }
        tmp = self.path.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        tmp.replace(self.path)

    def list(self) -> List[Dict[str, str]]:
        with self._lock:
            return [dict(v) for v in self._entries.values()]

    def contains(self, text: str) -> bool:
        with self._lock:
            return normalize_line(text) in self._entries

    def add(self, text: str) -> bool:
        key = normalize_line(text)
        if not key:
            return False
        with self._lock:
            if key in self._entries:
                return False
            self._entries[key] = {
                "text": _WS.sub(" ", text).strip(),
                "added": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
            }
            self._save()
            return True

    def remove(self, text: str) -> bool:
        key = normalize_line(text)
        with self._lock:
            if key not in self._entries:
                return False
            del self._entries[key]
            self._save()
            return True

    def clear(self) -> int:
        with self._lock:
            n = len(self._entries)
            self._entries.clear()
            self._save()
            return n
