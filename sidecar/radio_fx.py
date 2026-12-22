"""Optional Ship Radio Effect: makes a spoken line sound like it comes over a ship comm channel.

A light voice-band filter (about 300 to 3400 Hz), a touch of soft-clipping warmth and a very faint
comms hiss. The loudness is matched to the original line so turning the effect on does not change volume.
"""

from __future__ import annotations

import io
import wave
from typing import Optional

import numpy as np

LOW_CUT_HZ = 300.0
HIGH_CUT_HZ = 3400.0
FILTER_ORDER = 4
WARMTH_DRIVE = 1.6
HISS_LEVEL = 0.004  # relative to full scale: very faint
EDGE_FADE_SECONDS = 0.01


def _to_float(pcm: bytes) -> "np.ndarray":
    return np.frombuffer(pcm, dtype="<i2").astype(np.float32) / 32768.0


def _to_pcm(samples: "np.ndarray") -> bytes:
    clipped = np.clip(samples, -1.0, 1.0)
    return (clipped * 32767.0).astype("<i2").tobytes()


def _rms(x: "np.ndarray") -> float:
    return float(np.sqrt(np.mean(np.square(x)))) if x.size else 0.0


class RadioEffect:
    """Stateful processor: feed it PCM16 chunks in order (streaming) or a whole line at once."""

    def __init__(self, sample_rate: int = 24000, seed: Optional[int] = None) -> None:
        from scipy.signal import butter

        self.sample_rate = int(sample_rate)
        nyquist = self.sample_rate / 2.0
        high = min(HIGH_CUT_HZ, nyquist * 0.95)
        self._sos = butter(FILTER_ORDER, [LOW_CUT_HZ / nyquist, high / nyquist], btype="bandpass", output="sos")
        self._zi = None
        self._rng = np.random.default_rng(seed)
        self._gain: Optional[float] = None

    def process(self, pcm: bytes) -> bytes:
        from scipy.signal import sosfilt, sosfilt_zi

        x = _to_float(pcm)
        if x.size == 0:
            return pcm
        if self._zi is None:
            self._zi = sosfilt_zi(self._sos) * x[0]
        y, self._zi = sosfilt(self._sos, x, zi=self._zi)

        # mild soft-clipping warmth
        y = np.tanh(WARMTH_DRIVE * y) / np.tanh(WARMTH_DRIVE)

        # very faint comms hiss
        y = y + self._rng.standard_normal(y.size).astype(np.float32) * HISS_LEVEL

        # loudness matching (smoothed across streamed chunks so the level never jumps)
        in_rms = _rms(x)
        out_rms = _rms(y)
        if in_rms > 1e-4 and out_rms > 1e-6:
            target = in_rms / out_rms
            self._gain = target if self._gain is None else 0.5 * self._gain + 0.5 * target
        if self._gain is not None:
            y = y * self._gain

        peak = float(np.max(np.abs(y))) if y.size else 0.0
        if peak > 0.99:
            y = y * (0.99 / peak)
        return _to_pcm(y)


def apply_radio_effect_pcm(pcm: bytes, sample_rate: int = 24000, seed: Optional[int] = 0) -> bytes:
    out = RadioEffect(sample_rate, seed=seed).process(pcm)
    # tiny fade in/out so the filtered line never starts or ends with a click
    arr = np.frombuffer(out, dtype="<i2").astype(np.float32)
    fade = min(int(EDGE_FADE_SECONDS * sample_rate), arr.size // 2)
    if fade > 1:
        ramp = np.linspace(0.0, 1.0, fade, dtype=np.float32)
        arr[:fade] *= ramp
        arr[-fade:] *= ramp[::-1]
        out = arr.astype("<i2").tobytes()
    return out


def apply_radio_effect_wav(wav_bytes: bytes, seed: Optional[int] = 0) -> bytes:
    """Applies the Ship Radio Effect to a whole WAV clip and returns a WAV clip."""
    with wave.open(io.BytesIO(wav_bytes), "rb") as wf:
        channels = wf.getnchannels()
        width = wf.getsampwidth()
        rate = wf.getframerate()
        pcm = wf.readframes(wf.getnframes())
    if channels != 1 or width != 2:
        return wav_bytes  # unexpected format: leave the line unchanged
    processed = apply_radio_effect_pcm(pcm, rate, seed=seed)
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(rate)
        wf.writeframes(processed)
    return buf.getvalue()
