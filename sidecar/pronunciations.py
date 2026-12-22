"""Spoken-text preparation for Starsector dialog: lore pronunciations and credit amounts.

Rewrites are applied ONLY to the text sent to the TTS engine; on-screen
Starsector dialog text and subtitles are never touched.
"""

from __future__ import annotations

import json
import re
from decimal import ROUND_HALF_UP, Decimal
from pathlib import Path
from typing import Iterable, Tuple, Union


class PronunciationLexicon:
    """Whole-word, case-insensitive phonetic lexicon for TTS preprocessing."""

    def __init__(self, rules: Iterable[Union[Tuple[str, str], Tuple[str, str, bool]]] | None = None) -> None:
        self._rules: list[Tuple[str, str, re.Pattern[str], bool]] = []
        if rules:
            # Sort longest source term first so multi-word names like
            # "Baikal Daud" or "Tri-Tachyon" match before shorter substrings.
            sorted_rules = sorted(rules, key=lambda pair: len(pair[0]), reverse=True)
            for rule in sorted_rules:
                src, dst = rule[0], rule[1]
                case_sensitive = bool(rule[2]) if len(rule) > 2 else False
                src_clean = src.strip()
                if not src_clean:
                    continue
                # Use non-word boundaries so hyphenated terms like "Tri-Tachyon"
                # and possessives like "Hegemony's" match cleanly without
                # corrupting unrelated words.
                pattern = re.compile(
                    r"(?<![A-Za-z0-9])" + re.escape(src_clean) + r"(?![A-Za-z0-9])",
                    0 if case_sensitive else re.IGNORECASE,
                )
                self._rules.append((src_clean, dst, pattern, case_sensitive))

    @classmethod
    def from_json_file(cls, path: Path | str) -> "PronunciationLexicon":
        data = json.loads(Path(path).read_text(encoding="utf-8"))
        entries = data.get("replacements", [])
        rules = [
            (item["from"], item["to"], bool(item.get("case_sensitive", False)))
            for item in entries
            if "from" in item and "to" in item
        ]
        return cls(rules)

    @property
    def rule_count(self) -> int:
        return len(self._rules)

    def apply(self, text: str) -> str:
        if not text:
            return text
        out = strip_scene_breaks(text)
        if not out.strip():
            return ""  # a scene break on its own is silence
        out = normalize_credits(out)
        if not self._rules:
            return out
        for _src, dst, pattern, case_sensitive in self._rules:
            if case_sensitive:
                out = pattern.sub(lambda m, replacement=dst: replacement, out)
            else:
                out = pattern.sub(lambda m, replacement=dst: _match_case(m.group(0), replacement), out)
        return out


# ---------------------------------------------------------------------------
# Scene breaks: "* * *" or "***" between scenes is never spoken
# ---------------------------------------------------------------------------

# Three or more asterisks, optionally separated by spaces, standing on their own
# (not glued to a word, so multiplication like "5*3*2" is left alone).
_SCENE_BREAK_RE = re.compile(r"(?<![\w*])\*(?:[ \t]*\*){2,}(?![\w*])")


def strip_scene_breaks(text: str) -> str:
    """Remove scene-break markers such as "* * *" or "***" so they are never read aloud."""
    if not text or "*" not in text:
        return text
    out = _SCENE_BREAK_RE.sub(" ", text)
    if "\n" in out:
        lines = [line.strip() for line in out.splitlines()]
        return "\n".join(line for line in lines if line).strip()
    return re.sub(r"[ \t]{2,}", " ", out).strip()


def _match_case(source: str, replacement: str) -> str:
    """Preserve ALL CAPS or Title Case softly when appropriate."""
    if source.isupper() and len(source) > 1:
        return replacement.upper()
    if source[:1].isupper() and replacement[:1].islower():
        return replacement[0].upper() + replacement[1:]
    return replacement


# ---------------------------------------------------------------------------
# Credit amounts: say "1 million credits", not "one million forty-eight thousand ..."
# ---------------------------------------------------------------------------

_AMOUNT = r"\d{1,3}(?:,\d{3})+|\d+"
# "1,048,494¢", "75,000 ¢", "2,500 credits" (a number with no decimal point or magnitude word after it)
_CREDITS_RE = re.compile(
    r"(?<![\d,.])(" + _AMOUNT + r")(?!\.\d)\s*(?:¢|credits?\b)",
    re.IGNORECASE,
)


def _round_half_up(value: Decimal, places: str) -> Decimal:
    return value.quantize(Decimal(places), rounding=ROUND_HALF_UP)


def _fmt_decimal(value: Decimal) -> str:
    text = format(value, "f")
    if "." in text:
        text = text.rstrip("0").rstrip(".")
    return text


def speak_credits(amount: int) -> str:
    """Short spoken form of a credit amount.

    - under 10,000: exact ("2,500 credits")
    - 10,000 to 999,999: nearest thousand ("143 thousand credits")
    - 1,000,000 and up: one decimal place in millions, dropping ".0" ("1.1 million credits")
    """
    if amount < 0:
        return "-" + speak_credits(-amount)
    if amount < 10_000:
        return f"{amount:,} credit" if amount == 1 else f"{amount:,} credits"
    if amount < 1_000_000:
        thousands = _round_half_up(Decimal(amount) / Decimal(1000), "1")
        if thousands < 1000:
            return f"{int(thousands)} thousand credits"
        amount = 1_000_000  # 999,500+ rounds up to a full million
    if amount < 1_000_000_000:
        millions = _round_half_up(Decimal(amount) / Decimal(1_000_000), "0.1")
        if millions < 1000:
            return f"{_fmt_decimal(millions)} million credits"
        amount = 1_000_000_000
    billions = _round_half_up(Decimal(amount) / Decimal(1_000_000_000), "0.1")
    return f"{_fmt_decimal(billions)} billion credits"


def normalize_credits(text: str) -> str:
    """Rewrite credit amounts for speech and replace any stray cent sign with the word credits."""
    if not text or ("¢" not in text and "credit" not in text.lower()):
        return text

    def _sub(match: re.Match[str]) -> str:
        return speak_credits(int(match.group(1).replace(",", "")))

    out = _CREDITS_RE.sub(_sub, text)
    if "¢" in out:
        out = re.sub(r"\s*¢(?=\w)", " credits ", out)
        out = re.sub(r"\s*¢", " credits", out)
    return out
