"""Keeps the Voice Engine window clean for players.

Some of the libraries the voices are built on print harmless start-up notes (a missing audio tool
we never use, a missing speed-up add-on, deprecation notes and so on). This module drops exactly
those known notes and lets everything else through untouched: real warnings, errors and
tracebacks are never hidden.
"""

from __future__ import annotations

import contextlib
import os
import re
import shutil
import sys
import warnings
from typing import Iterator, Optional, TextIO

# Known harmless third-party start-up notes. Matched anywhere in a piece of console output.
NOISE_PATTERNS = [
    re.compile(r"SoX could not be found", re.IGNORECASE),
    re.compile(r"flash-attn is not installed", re.IGNORECASE),
    # the raw message the operating system prints when the unused audio tool is not installed
    re.compile(r"'sox' is not recognized as an internal or external command", re.IGNORECASE),
    re.compile(r"\bsox: (command )?not found", re.IGNORECASE),
    re.compile(r"operable program or batch file", re.IGNORECASE),
    re.compile(r"`?torch_dtype`? is deprecated", re.IGNORECASE),
    re.compile(r"unauthenticated requests to the HF Hub", re.IGNORECASE),
    re.compile(r"Could not infer sample rate from base model", re.IGNORECASE),
    re.compile(
        r"\b(speaker_encoder_config|talker_config|code_predictor_config|encoder_config|decoder_config)\b"
        r"\s+is None",
        re.IGNORECASE,
    ),
]

# Same notes as Python warnings (message regexes for warnings.filterwarnings).
WARNING_MESSAGE_REGEXES = [
    r".*SoX could not be found.*",
    r".*flash-attn is not installed.*",
    r".*torch_dtype.*is deprecated.*",
    r".*(speaker_encoder_config|talker_config|code_predictor_config|encoder_config|decoder_config) is None.*",
]


def is_noise(text: str) -> bool:
    """True when the text is one of the known harmless start-up notes."""
    if not text:
        return False
    return any(p.search(text) for p in NOISE_PATTERNS)


class NoiseFilterStream:
    """Wraps a text stream and drops writes that are known harmless start-up notes."""

    def __init__(self, inner: TextIO) -> None:
        self._inner = inner
        self._swallow_newline = False
        self.dropped = 0

    def write(self, text: str) -> int:
        if not isinstance(text, str):
            return self._inner.write(text)
        if self._swallow_newline:
            self._swallow_newline = False
            if text in ("\n", "\r\n"):
                return len(text)
        if is_noise(text):
            self.dropped += 1
            # print() writes the text and its line ending separately: drop the empty line it leaves behind
            self._swallow_newline = not text.endswith("\n")
            return len(text)
        return self._inner.write(text)

    def flush(self) -> None:
        self._inner.flush()

    def __getattr__(self, name: str):
        return getattr(self._inner, name)


_installed = False


def install() -> bool:
    """Quiet the known harmless notes. Safe to call more than once; returns True the first time."""
    global _installed
    if _installed:
        return False
    _installed = True

    os.environ.setdefault("TRANSFORMERS_NO_ADVISORY_WARNINGS", "1")
    os.environ.setdefault("HF_HUB_DISABLE_SYMLINKS_WARNING", "1")
    os.environ.setdefault("HF_HUB_VERBOSITY", "error")
    for regex in WARNING_MESSAGE_REGEXES:
        warnings.filterwarnings("ignore", message=regex)

    for name in ("stdout", "stderr"):
        stream: Optional[TextIO] = getattr(sys, name, None)
        if stream is not None and not isinstance(stream, NoiseFilterStream):
            setattr(sys, name, NoiseFilterStream(stream))
    return True


@contextlib.contextmanager
def quiet_audio_tool_check() -> Iterator[None]:
    """Hides the Windows console message about a missing audio tool while the voice libraries load.

    One of the libraries runs the command "sox -h" the moment it loads, just to see whether the optional SoX
    audio tool is installed. When it is missing, the operating system itself prints
    "'sox' is not recognized as an internal or external command" straight onto the console, where no Python
    filter can reach it. We never use SoX, so while the libraries load we run that one check with its error
    output discarded. Nothing else is changed: any other command, and every real error, behaves as before.
    """
    if shutil.which("sox") is not None:
        yield  # SoX is installed: the check prints nothing, so there is nothing to hide
        return

    original = os.popen
    discard = " 2>nul" if os.name == "nt" else " 2>/dev/null"

    def _popen(cmd, mode="r", buffering=-1):  # noqa: ANN001
        if isinstance(cmd, str) and re.match(r"\s*sox(\s|$)", cmd, re.IGNORECASE):
            cmd = cmd + discard
        return original(cmd, mode, buffering)

    os.popen = _popen  # type: ignore[assignment]
    try:
        yield
    finally:
        os.popen = original  # type: ignore[assignment]
