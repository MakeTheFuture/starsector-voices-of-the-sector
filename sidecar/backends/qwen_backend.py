"""Qwen3-TTS 1.7B expressive GPU backend (CUDA-graph accelerated).

Architecture:
1. VoiceDesign (Qwen/Qwen3-TTS-12Hz-1.7B-VoiceDesign) generates a single ~8s
   reference WAV clip per lore VoiceProfile on first use and locks it to disk
   under <ref_dir>/<voice_id>.wav.
2. Base (Qwen/Qwen3-TTS-12Hz-1.7B-Base) clones that locked reference clip at
   runtime so every character sounds identical across an entire campaign.
   When `faster-qwen3-tts` is installed, the Base model runs through CUDA graphs
   (about 8x faster) and can stream audio while it is still being generated.
   Without it, the stock `qwen-tts` library is used (slower, same voices).

Requires a mid-range NVIDIA CUDA GPU with 6-8 GB+ VRAM.
"""

from __future__ import annotations

import dataclasses
import logging
import os
import threading
import time
from contextlib import contextmanager
from pathlib import Path
from typing import Any, Dict, Iterator, Optional

import console_quiet
from backends.base import (
    STREAM_SAMPLE_RATE,
    JobCancelled,
    SynthesisResult,
    SynthesisStream,
    TTSBackend,
    pcm16_to_wav,
)
from voice_catalog import VoiceProfile

logger = logging.getLogger("starsector_voiceover")

STREAM_CHUNK_STEPS = 8  # ~0.67 s of audio per streamed chunk

# Creating a brand-new voice must never hang forever.
DESIGN_MAX_NEW_TOKENS = 600  # about 48 s of audio: far longer than any reference clip, but it ends
DESIGN_TIMEOUT_SECONDS = 150.0
DESIGN_RETRY_PAUSE_SECONDS = 45.0  # after a failure, wait this long before trying the same voice again
# Spoken lines: roughly 3 tokens per character is a generous cap (about 12.5 tokens are one second of speech)
LINE_TOKENS_PER_CHAR = 3
LINE_TOKENS_MIN = 160
LINE_TOKENS_MAX = 2048


MODEL_SIZES = {
    "1.7b": "Qwen/Qwen3-TTS-12Hz-1.7B-Base",
    "0.6b": "Qwen/Qwen3-TTS-12Hz-0.6B-Base",
}
DEFAULT_MODEL_SIZE = "1.7b"


def normalize_model_size(value: Optional[str]) -> Optional[str]:
    """Accepts "1.7b" / "0.6b" (any letter case, optional "B" spelling); returns None when unknown."""
    if value is None:
        return None
    v = str(value).strip().lower().replace(" ", "")
    aliases = {
        "1.7b": "1.7b", "1.7": "1.7b", "quality": "1.7b",
        "0.6b": "0.6b", "0.6": "0.6b", "fast": "0.6b", "low-vram": "0.6b", "low_vram": "0.6b",
    }
    return aliases.get(v)


class VoiceCreationError(RuntimeError):
    """A new voice could not be created (too slow, or it failed)."""


def max_tokens_for_line(text: str) -> int:
    """Upper limit on generated audio for one line, so a runaway generation always ends."""
    return max(LINE_TOKENS_MIN, min(LINE_TOKENS_MAX, len(text) * LINE_TOKENS_PER_CHAR + 100))

_compat_patched = False


def apply_transformers_compat_shim() -> bool:
    """transformers 5.x compatibility shim required by faster-qwen3-tts.

    Must run before `faster_qwen3_tts` is imported. Safe to call repeatedly; returns
    False when transformers (or StaticLayer) is not available, e.g. in unit tests.
    """
    global _compat_patched
    if _compat_patched:
        return True
    try:
        from transformers.cache_utils import StaticLayer  # type: ignore
    except Exception:  # noqa: BLE001
        return False

    import inspect

    _orig_lazy = StaticLayer.lazy_initialization
    params = list(inspect.signature(_orig_lazy).parameters.values())
    # Only wrap if transformers' StaticLayer.lazy_initialization takes (self, key_states)
    # without value_states; transformers 5.15+ already expects (self, key_states, value_states).
    if len(params) <= 2 and not any(
        p.kind in (inspect.Parameter.VAR_POSITIONAL, inspect.Parameter.VAR_KEYWORD)
        for p in params
    ):
        def _compat_lazy(self, key_states, *args, **kwargs):  # noqa: ANN001
            return _orig_lazy(self, key_states)

        StaticLayer.lazy_initialization = _compat_lazy
    _compat_patched = True
    return True


def _float_chunk_to_pcm16_bytes(samples: Any) -> bytes:
    import numpy as np  # type: ignore

    arr = np.asarray(samples, dtype=np.float32).reshape(-1)
    arr = np.clip(arr, -1.0, 1.0)
    return (arr * 32767.0).astype(np.int16).tobytes()


class QwenTTSBackend(TTSBackend):
    """First-class Qwen3-TTS 1.7B expressive voice backend."""

    VOICE_DESIGN_MODEL = "Qwen/Qwen3-TTS-12Hz-1.7B-VoiceDesign"
    CLONE_BASE_MODEL = "Qwen/Qwen3-TTS-12Hz-1.7B-Base"

    def __init__(
        self,
        ref_dir: Path | str,
        device: str = "cuda:0",
        dtype: str = "bfloat16",
        lazy_load: bool = True,
        bundled_ref_dir: Optional[Path | str] = None,
        model_size: Optional[str] = None,
    ) -> None:
        self.ref_dir = Path(ref_dir)
        self.ref_dir.mkdir(parents=True, exist_ok=True)
        # Ready-made voice references shipped with the mod (checked before the player's saved ones).
        self.bundled_ref_dir = Path(bundled_ref_dir) if bundled_ref_dir else None
        self.model_size = normalize_model_size(model_size or os.environ.get("VOTS_MODEL_SIZE")) or DEFAULT_MODEL_SIZE
        self.device = device
        self.dtype = dtype
        self._lock = threading.Lock()
        self.design_timeout_seconds = DESIGN_TIMEOUT_SECONDS
        self.design_max_new_tokens = DESIGN_MAX_NEW_TOKENS
        self._design_retry_after: Dict[str, float] = {}
        self._design_model: Any = None
        self._base_model: Any = None
        self._using_faster = False
        self._prompt_cache: Dict[str, Any] = {}
        self.warmup_profiles = []
        if not lazy_load:
            self._ensure_base_model()

    @property
    def name(self) -> str:
        # The model size is part of the name, so saved clips from Quality and Fast never mix.
        return f"qwen3-tts-{self.model_size}"

    @property
    def clone_base_model(self) -> str:
        return MODEL_SIZES[self.model_size]

    def set_model_size(self, model_size: str) -> bool:
        """Switches between Quality (1.7B) and Fast / Low-VRAM (0.6B). Returns True when it changed."""
        size = normalize_model_size(model_size)
        if size is None:
            raise ValueError(f"Unknown voice quality: {model_size}")
        with self._lock:
            if size == self.model_size:
                return False
            self._base_model = None
            self._prompt_cache.clear()
            self.model_size = size
        try:
            import torch  # type: ignore

            if torch.cuda.is_available():
                torch.cuda.empty_cache()
        except Exception:  # noqa: BLE001
            pass
        logger.info("Voice quality changed to %s (%s)", size, self.clone_base_model)
        return True

    def find_reference(self, profile: VoiceProfile) -> Optional[tuple[Path, str]]:
        """Ready reference clip for a voice: bundled first, then the player's saved one. None if not made yet."""
        if self.bundled_ref_dir is not None:
            bundled = self.bundled_ref_dir / f"{profile.voice_id}.wav"
            if bundled.is_file():
                text = profile.ref_text
                txt = bundled.with_suffix(".txt")
                if txt.is_file():
                    try:
                        spoken = txt.read_text(encoding="utf-8").strip()
                        if spoken:
                            text = spoken
                    except OSError:
                        pass
                return bundled, text
        saved = self.ref_dir / f"{profile.voice_id}.wav"
        if saved.is_file():
            return saved, profile.ref_text
        return None

    def needs_voice_creation(self, profile: VoiceProfile) -> bool:
        return self.find_reference(profile) is None

    def _with_reference_text(self, profile: VoiceProfile, ref_text: str) -> VoiceProfile:
        if ref_text == profile.ref_text:
            return profile
        return dataclasses.replace(profile, ref_text=ref_text)

    @contextmanager
    def _gpu(self, cancel_event: Optional[threading.Event] = None) -> Iterator[None]:
        """Takes the graphics card for one step. Waiting is interrupted by cancel_event; always released."""
        while not self._lock.acquire(timeout=0.2):
            if cancel_event is not None and cancel_event.is_set():
                raise JobCancelled()
        try:
            yield
        finally:
            self._lock.release()

    def health_info(self) -> Dict[str, object]:
        cuda_available = False
        gpu_name: Optional[str] = None
        vram_gb: Optional[float] = None
        try:
            import torch  # type: ignore

            cuda_available = bool(torch.cuda.is_available())
            if cuda_available:
                gpu_name = torch.cuda.get_device_name(0)
                props = torch.cuda.get_device_properties(0)
                vram_gb = round(props.total_memory / (1024 ** 3), 2)
        except Exception:
            pass

        return {
            "backend": self.name,
            "device": self.device,
            "cuda_available": cuda_available,
            "gpu_name": gpu_name,
            "vram_gb": vram_gb,
            "design_model_loaded": self._design_model is not None,
            "base_model_loaded": self._base_model is not None,
            "model_size": self.model_size,
            "base_model": self.clone_base_model,
            "fast_mode": self._using_faster,
            "locked_reference_clips": len(list(self.ref_dir.glob("*.wav"))),
        }

    def describe_target(self) -> str:
        """e.g. "NVIDIA GeForce RTX 4090 (Fast Mode)" for the friendly start-up message."""
        gpu = "your graphics card"
        try:
            import torch  # type: ignore

            if torch.cuda.is_available():
                gpu = torch.cuda.get_device_name(0)
        except Exception:  # noqa: BLE001
            pass
        try:
            import importlib.util

            fast = importlib.util.find_spec("faster_qwen3_tts") is not None
        except Exception:  # noqa: BLE001
            fast = False
        return f"{gpu} ({'Fast Mode' if fast else 'Standard Mode'})"

    def preload(self) -> str:
        """Load the voice model, lock the Narrator voice, and warm up the GPU now.

        The voice-creation model (VoiceDesign) is only loaded when the Narrator's reference clip
        is missing, so with ready-made bundled voices the start-up loads just one model.

        The warm-up call captures the CUDA graphs here at startup so the player's very first
        dialog does not pay that cost.
        """
        with self._gpu():
            warm = list(self.warmup_profiles or [])
            if any(self.find_reference(p) is None for p in warm):
                self._ensure_design_model()
            self._ensure_base_model()
            for profile in list(self.warmup_profiles or []):
                try:
                    ref_path = self._ensure_reference_clip(profile)
                    self._warmup(profile, ref_path)
                except Exception:  # noqa: BLE001
                    logger.exception("Warm-up for voice %s failed (will retry on first use)", profile.voice_id)
        gpu = "unknown GPU"
        try:
            import torch  # type: ignore

            if torch.cuda.is_available():
                gpu = torch.cuda.get_device_name(0)
        except Exception:
            pass
        mode = "fast mode" if self._using_faster else "standard mode"
        return f"models preloaded on {gpu} ({mode})"

    def _warmup(self, profile: VoiceProfile, ref_path: Path) -> None:
        """Run a one-word generation so CUDA graphs are captured before the first real line."""
        base = self._ensure_base_model()
        found = self.find_reference(profile)
        if found is not None:
            profile = self._with_reference_text(profile, found[1])
        if self._using_faster:
            for _chunk in base.generate_voice_clone_streaming(
                text="Ready.",
                language="English",
                ref_audio=str(ref_path),
                ref_text=profile.ref_text,
                chunk_size=STREAM_CHUNK_STEPS,
                xvec_only=False,
            ):
                pass
            base.generate_voice_clone(
                text="Ready.",
                language="English",
                ref_audio=str(ref_path),
                ref_text=profile.ref_text,
                xvec_only=False,
            )
        else:
            prompt = self._clone_prompt(base, profile, ref_path)
            base.generate_voice_clone(text="Ready.", language="English", voice_clone_prompt=prompt)

    def _torch_dtype(self) -> Any:
        import torch  # type: ignore

        return torch.bfloat16 if self.dtype == "bfloat16" else torch.float16

    def _ensure_design_model(self) -> Any:
        if self._design_model is None:
            logger.info("Loading the voice-creation model for a voice that has no ready-made reference yet")
            with console_quiet.quiet_audio_tool_check():
                from qwen_tts import Qwen3TTSModel  # type: ignore

            self._design_model = Qwen3TTSModel.from_pretrained(
                self.VOICE_DESIGN_MODEL,
                device_map=self.device,
                dtype=self._torch_dtype(),
            )
        return self._design_model

    def _ensure_base_model(self) -> Any:
        if self._base_model is not None:
            return self._base_model

        faster_cls = None
        try:
            apply_transformers_compat_shim()
            with console_quiet.quiet_audio_tool_check():
                from faster_qwen3_tts import FasterQwen3TTS  # type: ignore

            faster_cls = FasterQwen3TTS
        except Exception:  # noqa: BLE001
            logger.info("faster-qwen3-tts is not installed; using the standard (slower) voice model path")

        if faster_cls is not None:
            self._base_model = faster_cls.from_pretrained(
                self.clone_base_model,
                device=self.device,
                dtype=self._torch_dtype(),
            )
            self._using_faster = True
        else:
            with console_quiet.quiet_audio_tool_check():
                from qwen_tts import Qwen3TTSModel  # type: ignore

            self._base_model = Qwen3TTSModel.from_pretrained(
                self.clone_base_model,
                device_map=self.device,
                dtype=self._torch_dtype(),
            )
            self._using_faster = False
        return self._base_model

    def _ensure_reference_clip(self, profile: VoiceProfile) -> Path:
        """Returns the reference clip for a voice (bundled, saved, or newly created with a time limit)."""
        found = self.find_reference(profile)
        if found is not None:
            return found[0]
        ref_path = self.ref_dir / f"{profile.voice_id}.wav"

        retry_after = self._design_retry_after.get(profile.voice_id, 0.0)
        if time.monotonic() < retry_after:
            raise VoiceCreationError(
                f"The voice for {profile.display_name} could not be created a moment ago. Try again shortly."
            )

        state = self.engine_state
        state.begin_design(profile.display_name)
        try:
            design = self._ensure_design_model()
            wavs, sr = self._run_with_time_limit(
                lambda: design.generate_voice_design(
                    text=profile.ref_text,
                    language="English",
                    instruct=profile.instruct,
                    max_new_tokens=self.design_max_new_tokens,
                ),
                self.design_timeout_seconds,
                f"Creating the voice for {profile.display_name}",
            )
            self._save_reference_clip(ref_path, wavs[0], sr)
            self._design_retry_after.pop(profile.voice_id, None)
            logger.info("Created the voice for %s (%s)", profile.display_name, profile.voice_id)
        except Exception as exc:  # noqa: BLE001
            self._design_retry_after[profile.voice_id] = time.monotonic() + DESIGN_RETRY_PAUSE_SECONDS
            state.set_error(str(exc) or exc.__class__.__name__)
            raise
        finally:
            state.end_design()
        return ref_path

    @staticmethod
    def _run_with_time_limit(fn: Any, seconds: float, what: str) -> Any:
        """Runs fn and gives up waiting after the time limit (the voice engine then moves on instead of hanging)."""
        box: Dict[str, Any] = {}

        def _target() -> None:
            try:
                box["value"] = fn()
            except BaseException as exc:  # noqa: BLE001
                box["error"] = exc

        worker = threading.Thread(target=_target, name="voiceover-design", daemon=True)
        worker.start()
        worker.join(seconds)
        if worker.is_alive():
            raise VoiceCreationError(f"{what} took longer than {int(seconds)} seconds, so it was stopped.")
        if "error" in box:
            raise box["error"]
        return box["value"]

    @staticmethod
    def _save_reference_clip(ref_path: Path, samples: Any, sample_rate: int) -> None:
        import soundfile as sf  # type: ignore

        ref_path.parent.mkdir(parents=True, exist_ok=True)
        sf.write(str(ref_path), samples, sample_rate, subtype="PCM_16")

    def _clone_prompt(self, base: Any, profile: VoiceProfile, ref_path: Path) -> Any:
        key = f"{profile.voice_id}|{ref_path}"
        if key not in self._prompt_cache:
            self._prompt_cache[key] = base.create_voice_clone_prompt(
                ref_audio=str(ref_path),
                ref_text=profile.ref_text,
            )
        return self._prompt_cache[key]

    def synthesize(
        self,
        *,
        text: str,
        profile: VoiceProfile,
        emotion: str = "neutral",
        cancel_event: Optional[threading.Event] = None,
    ) -> SynthesisResult:
        if cancel_event is not None and cancel_event.is_set():
            raise JobCancelled()
        with self._gpu(cancel_event):
            ref_path = self._ensure_reference_clip(profile)
            found = self.find_reference(profile)
            if found is not None:
                profile = self._with_reference_text(profile, found[1])
            if cancel_event is not None and cancel_event.is_set():
                raise JobCancelled()  # the new voice is saved for next time; do not spend more graphics time
            base = self._ensure_base_model()
            cap = max_tokens_for_line(text)

            if self._using_faster:
                wavs, sr = base.generate_voice_clone(
                    text=text,
                    language="English",
                    ref_audio=str(ref_path),
                    ref_text=profile.ref_text,
                    xvec_only=False,
                    max_new_tokens=cap,
                )
            else:
                prompt = self._clone_prompt(base, profile, ref_path)
                wavs, sr = base.generate_voice_clone(
                    text=text,
                    language="English",
                    voice_clone_prompt=prompt,
                    max_new_tokens=cap,
                )
            wav_bytes, duration = _float_audio_to_pcm16_wav(wavs[0], int(sr))
            return SynthesisResult(
                wav_bytes=wav_bytes,
                sample_rate=int(sr),
                duration_seconds=duration,
            )

    def synthesize_stream(
        self,
        *,
        text: str,
        profile: VoiceProfile,
        emotion: str = "neutral",
        cancel_event: Optional[threading.Event] = None,
    ) -> SynthesisStream:
        """Stream PCM16 mono 24 kHz chunks as the GPU generates them (fast mode only)."""
        if self._base_model is None:
            with self._gpu(cancel_event):
                self._ensure_base_model()
        if not self._using_faster:
            return super().synthesize_stream(text=text, profile=profile, emotion=emotion, cancel_event=cancel_event)

        def _cancelled() -> bool:
            return cancel_event is not None and cancel_event.is_set()

        def _chunks() -> Iterator[bytes]:
            voice = profile
            if _cancelled():
                return
            try:
                with self._gpu(cancel_event):
                    ref_path = self._ensure_reference_clip(voice)
                    found = self.find_reference(voice)
                    if found is not None:
                        voice = self._with_reference_text(voice, found[1])
                    if _cancelled():
                        return  # a new voice was just saved for next time; nothing else to do
                    base = self._ensure_base_model()
                    audio = base.generate_voice_clone_streaming(
                        text=text,
                        language="English",
                        ref_audio=str(ref_path),
                        ref_text=voice.ref_text,
                        chunk_size=STREAM_CHUNK_STEPS,
                        xvec_only=False,
                        max_new_tokens=max_tokens_for_line(text),
                    )
                    try:
                        for audio_chunk, sr, _timing in audio:
                            if _cancelled():
                                return  # stop between chunks: the graphics card is freed straight away
                            if int(sr) != STREAM_SAMPLE_RATE:
                                logger.warning("Unexpected sample rate %s (expected %s)", sr, STREAM_SAMPLE_RATE)
                            yield _float_chunk_to_pcm16_bytes(audio_chunk)
                    finally:
                        closer = getattr(audio, "close", None)
                        if closer is not None:
                            closer()
            except JobCancelled:
                return

        return SynthesisStream(_chunks(), STREAM_SAMPLE_RATE)


def _float_audio_to_pcm16_wav(samples: Any, sample_rate: int) -> tuple[bytes, float]:
    pcm = _float_chunk_to_pcm16_bytes(samples)
    duration = (len(pcm) / 2.0) / float(sample_rate) if sample_rate > 0 else 0.0
    return pcm16_to_wav(pcm, sample_rate), duration
