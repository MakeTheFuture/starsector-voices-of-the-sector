"""Abstract backend contract for expressive local TTS engines."""

from __future__ import annotations

import io
import threading
import time
import wave
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Dict, Iterable, Iterator, List, Optional

from voice_catalog import VoiceProfile

STREAM_SAMPLE_RATE = 24000


class JobCancelled(Exception):
    """Raised inside a voice job when the player no longer needs it (new line, closed dialog, dropped connection)."""


class EngineState:
    """Live, thread-safe status of the Voice Engine (shown in /health so the game can tell the player what is happening)."""

    def __init__(self) -> None:
        self._guard = threading.Lock()
        self._design_in_progress = False
        self._design_voice_name: Optional[str] = None
        self._design_started = 0.0
        self._last_error: Optional[str] = None

    def begin_design(self, voice_name: str) -> None:
        with self._guard:
            self._design_in_progress = True
            self._design_voice_name = voice_name
            self._design_started = time.monotonic()

    def end_design(self) -> None:
        with self._guard:
            self._design_in_progress = False
            self._design_voice_name = None
            self._design_started = 0.0

    def set_error(self, message: str) -> None:
        with self._guard:
            self._last_error = message

    def clear_error(self) -> None:
        with self._guard:
            self._last_error = None

    def snapshot(self) -> Dict[str, object]:
        with self._guard:
            return {
                "design_in_progress": self._design_in_progress,
                "design_voice_name": self._design_voice_name,
                "design_seconds": round(time.monotonic() - self._design_started, 1) if self._design_in_progress else 0.0,
                "last_error": self._last_error,
            }


@dataclass(frozen=True)
class SynthesisResult:
    wav_bytes: bytes
    sample_rate: int
    duration_seconds: float


def pcm16_to_wav(pcm: bytes, sample_rate: int = STREAM_SAMPLE_RATE) -> bytes:
    """Wrap raw 16-bit signed little-endian mono PCM into a WAV container."""
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        wf.writeframes(pcm)
    return buf.getvalue()


def wav_to_pcm16(wav_bytes: bytes) -> tuple[bytes, int]:
    """Return (raw mono PCM16 bytes, sample_rate) from a WAV container."""
    with wave.open(io.BytesIO(wav_bytes), "rb") as wf:
        return wf.readframes(wf.getnframes()), wf.getframerate()


class SynthesisStream:
    """Iterator of raw PCM16 mono chunks that also collects the finished line.

    Iterate it to receive audio as it is generated. When iteration ends,
    ``wav_bytes()`` returns the complete WAV (ready for the disk cache) and the
    timing fields are filled in.
    """

    def __init__(self, chunks: Iterable[bytes], sample_rate: int = STREAM_SAMPLE_RATE) -> None:
        self._chunks = chunks
        self.sample_rate = sample_rate
        self._parts: List[bytes] = []
        self.finished = False
        self.first_chunk_ms: Optional[float] = None
        self.total_ms: Optional[float] = None
        self._t0 = 0.0

    def __iter__(self) -> Iterator[bytes]:
        self._t0 = time.perf_counter()
        source = iter(self._chunks)
        try:
            for chunk in source:
                if not chunk:
                    continue
                if self.first_chunk_ms is None:
                    self.first_chunk_ms = (time.perf_counter() - self._t0) * 1000.0
                self._parts.append(chunk)
                yield chunk
            self.total_ms = (time.perf_counter() - self._t0) * 1000.0
            self.finished = True
        finally:
            # Stopped early (line cancelled)? Close the audio source right away so the graphics card is freed.
            closer = getattr(source, "close", None)
            if closer is not None:
                closer()

    @property
    def pcm_bytes(self) -> bytes:
        return b"".join(self._parts)

    @property
    def duration_seconds(self) -> float:
        total = sum(len(p) for p in self._parts)
        return (total / 2.0) / float(self.sample_rate) if self.sample_rate > 0 else 0.0

    def wav_bytes(self) -> bytes:
        return pcm16_to_wav(self.pcm_bytes, self.sample_rate)


class TTSBackend(ABC):
    """Modular interface implemented by Qwen3-TTS 1.7B and any future expressive engine."""

    #: Voices to prepare at startup (set by the server; e.g. the default Narrator).
    warmup_profiles: List[VoiceProfile] = []

    @property
    def engine_state(self) -> EngineState:
        """Live status (creating a new voice, last problem). Created on first use so simple backends need no setup."""
        state = self.__dict__.get("_engine_state")
        if state is None:
            state = EngineState()
            self.__dict__["_engine_state"] = state
        return state

    def needs_voice_creation(self, profile: VoiceProfile) -> bool:
        """True when this voice has never been used before and must be created first (takes a few extra seconds)."""
        return False

    @property
    @abstractmethod
    def name(self) -> str:
        """Stable identifier included in cache keys and /health."""

    @abstractmethod
    def health_info(self) -> Dict[str, object]:
        """Return device, VRAM, loaded model status, and readiness metadata."""

    def preload(self) -> str:
        """Optional: load models eagerly at startup. Default is a no-op."""
        return "no preload needed"

    def describe_target(self) -> str:
        """Player-friendly text for the start-up message, e.g. "NVIDIA GeForce RTX 4090 (Fast Mode)"."""
        return "your computer"

    @abstractmethod
    def synthesize(
        self,
        *,
        text: str,
        profile: VoiceProfile,
        emotion: str = "neutral",
        cancel_event: Optional[threading.Event] = None,
    ) -> SynthesisResult:
        """Synthesize WAV audio bytes for the given text and locked voice profile.

        cancel_event is set when the player no longer needs the line; long steps should stop early.
        """

    def synthesize_stream(
        self,
        *,
        text: str,
        profile: VoiceProfile,
        emotion: str = "neutral",
        cancel_event: Optional[threading.Event] = None,
    ) -> SynthesisStream:
        """Stream PCM16 mono audio as it is generated.

        Default: generate the whole line, then hand it out in ~0.5 s slices. Backends
        that can really stream (see QwenTTSBackend) override this.
        """

        def _slices() -> Iterator[bytes]:
            result = call_synthesize(self, text, profile, emotion, cancel_event)
            pcm, _sr = wav_to_pcm16(result.wav_bytes)
            step = (STREAM_SAMPLE_RATE // 2) * 2
            for i in range(0, len(pcm), step):
                yield pcm[i : i + step]

        return SynthesisStream(_slices(), STREAM_SAMPLE_RATE)


def call_synthesize(backend: "TTSBackend", text: str, profile: VoiceProfile, emotion: str, cancel_event):
    """Calls backend.synthesize, passing cancel_event only to backends that accept it."""
    import inspect

    try:
        accepts = "cancel_event" in inspect.signature(backend.synthesize).parameters
    except (TypeError, ValueError):
        accepts = False
    if accepts:
        return backend.synthesize(text=text, profile=profile, emotion=emotion, cancel_event=cancel_event)
    return backend.synthesize(text=text, profile=profile, emotion=emotion)
