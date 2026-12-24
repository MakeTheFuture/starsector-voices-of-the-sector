"""FastAPI local Voice Engine for the Voices of the Sector mod."""

from __future__ import annotations

import logging
import logging.handlers
import os
import sys
import threading
import time
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Optional

import console_quiet

_startup_done = threading.Event()


def _start_startup_heartbeat() -> None:
    """Prints a brief reassurance every 15s while heavy first-run imports or model loading run."""
    if "pytest" in sys.modules:
        return
    t0 = time.monotonic()

    def _beat() -> None:
        while not _startup_done.wait(15.0):
            elapsed = int(time.monotonic() - t0)
            print(f"[Voices of the Sector] Still working... ({elapsed}s elapsed)", flush=True)

    threading.Thread(target=_beat, name="vots-startup-heartbeat", daemon=True).start()


if "pytest" not in sys.modules:
    console_quiet.install()  # hide harmless third-party start-up notes (real errors still show)
    _start_startup_heartbeat()

from fastapi import FastAPI, HTTPException, Query, Request, Response
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field

from backends.base import STREAM_SAMPLE_RATE, JobCancelled, TTSBackend, call_synthesize, pcm16_to_wav, wav_to_pcm16
from backends.qwen_backend import DEFAULT_MODEL_SIZE, QwenTTSBackend, normalize_model_size
from cache import DEFAULT_MAX_CACHE_MB, DiskAudioCache, pronunciations_fingerprint
from ignore_store import IgnoreStore
from job_queue import Job, JobQueue
from pronunciations import PronunciationLexicon
from radio_fx import RadioEffect, apply_radio_effect_wav
from voice_catalog import VoiceCatalog


SIDECAR_DIR = Path(__file__).resolve().parent
CONFIG_DIR = SIDECAR_DIR / "config"
VERSION = "0.4.1"
CONSOLE_TAG = "[Voices of the Sector]"

logger = logging.getLogger("starsector_voiceover")
STREAM_SLICE_BYTES = 32768
# A short quiet moment returned for lines that have nothing to say (scene breaks such as "* * *").
SILENT_PCM = bytes(int(STREAM_SAMPLE_RATE * 0.15) * 2)


def console_say(message: str) -> None:
    """Prints one friendly status line for the player in the Voice Engine window."""
    print(f"{CONSOLE_TAG} {message}", flush=True)


def _setup_logging() -> None:
    """The window shows only warnings and errors; the full details go to logs/voice_engine.log."""
    root = logging.getLogger()
    if root.handlers:
        return
    root.setLevel(logging.INFO)
    console = logging.StreamHandler()
    console.setLevel(logging.WARNING)
    console.setFormatter(logging.Formatter(f"%(asctime)s {CONSOLE_TAG} %(message)s"))
    root.addHandler(console)
    if "pytest" in sys.modules:
        return
    try:
        log_dir = Path(os.environ.get("STARSECTOR_VO_LOG_DIR", str(SIDECAR_DIR / "logs")))
        log_dir.mkdir(parents=True, exist_ok=True)
        details = logging.handlers.RotatingFileHandler(
            log_dir / "voice_engine.log", maxBytes=2_000_000, backupCount=2, encoding="utf-8"
        )
        details.setLevel(logging.INFO)
        details.setFormatter(logging.Formatter(f"%(asctime)s {CONSOLE_TAG} %(message)s"))
        root.addHandler(details)
    except OSError:
        pass  # no log file is fine; the window still works


_setup_logging()


def _env_flag(name: str, default: bool) -> bool:
    raw = os.environ.get(name)
    if raw is None:
        return default
    return raw.strip().lower() not in ("0", "false", "no", "off", "")


class IgnorePayload(BaseModel):
    text: str = Field(..., min_length=1, max_length=4000)


class SpeakPayload(BaseModel):
    text: str = Field(..., min_length=1, max_length=4000)
    voice_id: Optional[str] = None
    emotion: str = "neutral"
    person_id: Optional[str] = None
    speaker_name: Optional[str] = None
    faction: Optional[str] = None
    archetype: Optional[str] = None
    gender: Optional[str] = None
    is_ai_core: bool = False
    ai_core_id: Optional[str] = None
    is_narrator: bool = False
    # When true, every other line still waiting or being made is cancelled first (this line replaces them).
    replace_others: bool = False
    # When true, the line sounds like it comes over a ship comm channel (Ship Radio Effect).
    radio_effect: bool = False


class SettingsPayload(BaseModel):
    # "1.7b" (Quality, default) or "0.6b" (Fast / Low-VRAM).
    model_size: Optional[str] = None
    # Size limit for saved voice clips, in MB (default 500).
    max_cache_mb: Optional[float] = Field(default=None, ge=1, le=100000)


def _accepts_cancel(fn) -> bool:
    import inspect

    try:
        return "cancel_event" in inspect.signature(fn).parameters
    except (TypeError, ValueError):
        return False


def _ascii_header(value: str) -> str:
    """HTTP header values must be plain text: keep letters and digits, replace anything else with '?'."""
    return value.encode("ascii", "replace").decode("ascii").replace("\r", " ").replace("\n", " ")[:120]


def create_app(
    *,
    backend: Optional[TTSBackend] = None,
    cache_dir: Optional[Path | str] = None,
    pronunciations_path: Optional[Path | str] = None,
    voices_path: Optional[Path | str] = None,
    ignore_path: Optional[Path | str] = None,
    preload: Optional[bool] = None,
    bundled_ref_dir: Optional[Path | str] = None,
    model_size: Optional[str] = None,
    max_cache_mb: Optional[float] = None,
) -> FastAPI:
    """Build the app.

    preload: preload the TTS models at startup. Default: VOICEOVER_PRELOAD env var (default on),
    but always skipped when a custom/mock backend is injected (unit tests).
    """
    mock_injected = backend is not None
    if preload is None:
        preload = _env_flag("VOICEOVER_PRELOAD", True) and not mock_injected

    @asynccontextmanager
    async def lifespan(_app: FastAPI):
        if preload:
            console_say("Starting Voice Engine...")
        if preload and hasattr(_app.state.backend, "preload"):
            def _run() -> None:
                try:
                    target = _app.state.backend.describe_target()
                    console_say(f"Loading voices onto {target}...")
                    msg = _app.state.backend.preload()
                    _app.state.ready = True
                    _startup_done.set()
                    logger.info("Voice Engine ready (%s)", msg)
                    console_say(
                        "Voice Engine READY! You can launch Starsector now. Close this window anytime to stop."
                    )
                except Exception:  # noqa: BLE001
                    _startup_done.set()
                    logger.exception("The voices could not be loaded yet; they will load when the first line is spoken")
                    console_say("The voices could not be loaded yet. They will load when the first line is spoken.")

            threading.Thread(target=_run, name="voiceover-preload", daemon=True).start()
        else:
            _app.state.ready = True
            _startup_done.set()
        yield
        _app.state.jobs.shutdown()

    app = FastAPI(title="Voices of the Sector Voice Engine", version=VERSION, lifespan=lifespan)
    app.state.ready = False

    resolved_cache_dir = Path(
        cache_dir or os.environ.get("STARSECTOR_VO_CACHE_DIR", str(SIDECAR_DIR / "audio_cache"))
    )
    ref_dir = resolved_cache_dir / "voice_refs"
    bundled_refs = Path(
        bundled_ref_dir
        or os.environ.get("VOTS_BUNDLED_REFS_DIR")
        or (SIDECAR_DIR / "bundled_voice_refs")
    )

    pron_path = Path(pronunciations_path or (CONFIG_DIR / "pronunciations.json"))
    lexicon = PronunciationLexicon.from_json_file(pron_path)
    catalog = VoiceCatalog.from_json_file(voices_path or (CONFIG_DIR / "voices.json"))

    if max_cache_mb is None:
        try:
            max_cache_mb = float(os.environ.get("VOTS_MAX_CACHE_MB", DEFAULT_MAX_CACHE_MB))
        except ValueError:
            max_cache_mb = DEFAULT_MAX_CACHE_MB
        if max_cache_mb < 1:
            max_cache_mb = DEFAULT_MAX_CACHE_MB
    audio_cache = DiskAudioCache(
        resolved_cache_dir / "clips",
        max_cache_mb=max_cache_mb,
        pronunciations_fingerprint=pronunciations_fingerprint(pron_path),
    )
    chosen_size = normalize_model_size(model_size or os.environ.get("VOTS_MODEL_SIZE")) or DEFAULT_MODEL_SIZE
    active_backend = backend or QwenTTSBackend(
        ref_dir=ref_dir,
        device=os.environ.get("STARSECTOR_VO_DEVICE", "cuda:0"),
        dtype=os.environ.get("STARSECTOR_VO_DTYPE", "bfloat16"),
        bundled_ref_dir=bundled_refs,
        model_size=chosen_size,
    )
    if hasattr(active_backend, "bundled_ref_dir") and getattr(active_backend, "bundled_ref_dir") is None:
        active_backend.bundled_ref_dir = bundled_refs

    ignore_store = IgnoreStore(
        ignore_path
        or os.environ.get("VOICEOVER_IGNORE_FILE")
        or (CONFIG_DIR / "ignored_lines.json")
    )

    app.state.ignore_store = ignore_store
    narrator_profile = catalog.profiles.get(catalog.default_narrator)
    if narrator_profile is not None:
        active_backend.warmup_profiles = [narrator_profile]
    app.state.lexicon = lexicon
    app.state.catalog = catalog
    app.state.cache = audio_cache
    app.state.backend = active_backend
    app.state.model_size = getattr(active_backend, "model_size", chosen_size)
    jobs = JobQueue(state=active_backend.engine_state)
    app.state.jobs = jobs

    def _live_status() -> dict[str, object]:
        """What the Voice Engine is doing right now (shown in /health and in the stream response headers)."""
        snap = jobs.snapshot()
        snap.update(active_backend.engine_state.snapshot())
        return snap

    @app.get("/health")
    def health() -> dict[str, object]:
        stats = audio_cache.stats()
        live = _live_status()
        return {
            "status": "ok",
            "version": VERSION,
            "ready": bool(app.state.ready),
            "busy": bool(live["busy"]),
            "queue_depth": int(live["queue_depth"]),  # type: ignore[arg-type]
            "design_in_progress": bool(live["design_in_progress"]),
            "design_voice_name": live["design_voice_name"],
            "design_seconds": live["design_seconds"],
            "last_error": live["last_error"],
            "ignored_lines": len(ignore_store.list()),
            "model_size": app.state.model_size,
            "engine": active_backend.health_info(),
            "lexicon_rules": lexicon.rule_count,
            "voice_profiles": len(catalog.profiles),
            "cache": {
                "entries": stats.entries,
                "total_bytes": stats.total_bytes,
                "hits": stats.hits,
                "misses": stats.misses,
                "max_cache_mb": audio_cache.max_cache_mb,
                "pronunciations_fingerprint": audio_cache.pronunciations_fingerprint,
            },
        }

    def _settings_view() -> dict[str, object]:
        return {
            "model_size": app.state.model_size,
            "max_cache_mb": audio_cache.max_cache_mb,
        }

    @app.get("/settings")
    def get_settings() -> dict[str, object]:
        return _settings_view()

    @app.post("/settings")
    def update_settings(payload: SettingsPayload) -> dict[str, object]:
        """Changes the voice quality (model_size: "1.7b" or "0.6b") and/or the saved audio size limit."""
        if payload.model_size is not None:
            size = normalize_model_size(payload.model_size)
            if size is None:
                raise HTTPException(status_code=400, detail="model_size must be '1.7b' or '0.6b'")
            setter = getattr(active_backend, "set_model_size", None)
            if setter is not None:
                setter(size)
            app.state.model_size = size
            logger.info("Voice quality set to %s", size)
        if payload.max_cache_mb is not None:
            audio_cache.set_max_cache_mb(payload.max_cache_mb)
        return _settings_view()

    @app.get("/v1/voices")
    def list_voices() -> dict[str, object]:
        return {
            "default_narrator": catalog.default_narrator,
            "named_npcs": catalog.named_npcs,
            "profiles": {
                vid: {
                    "display_name": p.display_name,
                    "gender": p.gender,
                    "faction": p.faction,
                    "archetype": p.archetype,
                }
                for vid, p in catalog.profiles.items()
            },
        }

    def _resolve(payload: SpeakPayload):
        cleaned = payload.text.strip()
        if not cleaned:
            raise HTTPException(status_code=400, detail="Text must not be empty")

        profile = catalog.resolve(
            requested_voice_id=payload.voice_id,
            person_id=payload.person_id,
            faction=payload.faction,
            archetype=payload.archetype,
            gender=payload.gender,
            is_ai_core=payload.is_ai_core,
            ai_core_id=payload.ai_core_id,
            is_narrator=payload.is_narrator,
        )
        spoken_text = lexicon.apply(cleaned)
        silent = not spoken_text.strip()  # e.g. a "* * *" scene break: nothing to say
        cache_key = audio_cache.make_key(
            profile.voice_id,
            payload.emotion,
            spoken_text,
            active_backend.name,
            radio_effect=payload.radio_effect,
        )
        return cleaned, profile, spoken_text, cache_key, silent

    def _log_timing(
        profile_id: str,
        chars: int,
        cache: str,
        first_chunk_ms: float,
        total_ms: float,
        audio_s: float,
        endpoint: str,
    ) -> None:
        logger.info(
            "speak endpoint=%s voice_id=%s chars=%d cache=%s t_first_chunk_ms=%.0f t_total_ms=%.0f audio_s=%.2f",
            endpoint,
            profile_id,
            chars,
            cache,
            first_chunk_ms,
            total_ms,
            audio_s,
        )

    def _status_headers(profile) -> dict[str, str]:
        """Sent with every spoken line: tells the game when a brand-new voice has to be created first."""
        live = _live_status()
        headers = {
            "X-Voiceover-Busy": "1" if live["busy"] else "0",
            "X-Voiceover-Queue-Depth": str(live["queue_depth"]),
        }
        if active_backend.needs_voice_creation(profile):
            headers["X-Voiceover-New-Voice"] = "1"
            headers["X-Voiceover-Voice-Name"] = _ascii_header(profile.display_name)
        return headers

    def _prepare_job(job: Job, payload: SpeakPayload) -> Job:
        if payload.replace_others:
            jobs.cancel_all(except_job=job)
        return job

    @app.post("/v1/speak")
    async def speak(payload: SpeakPayload, request: Request) -> Response:
        t0 = time.perf_counter()
        cleaned, profile, spoken_text, cache_key, silent = _resolve(payload)
        if silent:
            return Response(
                content=pcm16_to_wav(SILENT_PCM, STREAM_SAMPLE_RATE),
                media_type="audio/wav",
                headers={"X-Voiceover-Cache": "SILENT", "X-Voiceover-Voice-Id": profile.voice_id},
            )

        cached = audio_cache.get(cache_key)
        if cached is not None:
            ms = (time.perf_counter() - t0) * 1000.0
            _log_timing(profile.voice_id, len(cleaned), "HIT", ms, ms, 0.0, "speak")
            return Response(
                content=cached,
                media_type="audio/wav",
                headers={
                    "X-Voiceover-Cache": "HIT",
                    "X-Voiceover-Voice-Id": profile.voice_id,
                    "X-Voiceover-Backend": active_backend.name,
                },
            )

        new_voice_headers = _status_headers(profile)
        job = jobs.submit_call(
            lambda j: call_synthesize(active_backend, spoken_text, profile, payload.emotion, j.cancel_event),
            label=cleaned[:40],
            voice_name=profile.display_name,
        )
        _prepare_job(job, payload)
        try:
            result = await job.wait(is_disconnected=request.is_disconnected)
        except JobCancelled:
            raise HTTPException(status_code=499, detail="Cancelled: the line was no longer needed")
        except Exception as exc:  # noqa: BLE001
            logger.warning("Could not speak a line: %s", exc)
            raise HTTPException(status_code=503, detail="The Voice Engine could not make this line")
        wav_bytes = result.wav_bytes
        if payload.radio_effect:
            try:
                wav_bytes = apply_radio_effect_wav(wav_bytes)
            except Exception:  # noqa: BLE001
                logger.exception("The Ship Radio Effect could not be applied; playing the normal line")
        audio_cache.put(cache_key, wav_bytes)
        ms = (time.perf_counter() - t0) * 1000.0
        _log_timing(profile.voice_id, len(cleaned), "MISS", ms, ms, result.duration_seconds, "speak")

        return Response(
            content=wav_bytes,
            media_type="audio/wav",
            headers={
                "X-Voiceover-Cache": "MISS",
                "X-Voiceover-Voice-Id": profile.voice_id,
                "X-Voiceover-Backend": active_backend.name,
                **new_voice_headers,
            },
        )

    @app.post("/v1/speak/stream")
    async def speak_stream(payload: SpeakPayload, request: Request) -> StreamingResponse:
        """Raw 16-bit signed little-endian mono 24 kHz PCM, sent while it is still being generated."""
        t0 = time.perf_counter()
        cleaned, profile, spoken_text, cache_key, silent = _resolve(payload)
        chars = len(cleaned)
        base_headers = {
            "X-Sample-Rate": str(STREAM_SAMPLE_RATE),
            "X-Voiceover-Voice-Id": profile.voice_id,
            "X-Voiceover-Backend": active_backend.name,
        }

        if silent:
            return StreamingResponse(
                iter([SILENT_PCM]),
                media_type="application/octet-stream",
                headers={
                    "X-Sample-Rate": str(STREAM_SAMPLE_RATE),
                    "X-Voiceover-Voice-Id": profile.voice_id,
                    "X-Voiceover-Backend": active_backend.name,
                    "X-Voiceover-Cache": "SILENT",
                },
            )

        cached = audio_cache.get(cache_key)
        if cached is not None:
            pcm, _sr = wav_to_pcm16(cached)

            def _cached_slices():
                for i in range(0, len(pcm), STREAM_SLICE_BYTES):
                    yield pcm[i : i + STREAM_SLICE_BYTES]
                ms = (time.perf_counter() - t0) * 1000.0
                _log_timing(profile.voice_id, chars, "HIT", ms, ms, (len(pcm) / 2.0) / STREAM_SAMPLE_RATE, "stream")

            return StreamingResponse(
                _cached_slices(),
                media_type="application/octet-stream",
                headers={**base_headers, "X-Voiceover-Cache": "HIT"},
            )

        status_headers = _status_headers(profile)

        def _make_chunks(job: Job):
            stream = active_backend.synthesize_stream(
                text=spoken_text,
                profile=profile,
                emotion=payload.emotion,
                **({"cancel_event": job.cancel_event} if _accepts_cancel(active_backend.synthesize_stream) else {}),
            )
            radio = None
            if payload.radio_effect:
                try:
                    radio = RadioEffect(STREAM_SAMPLE_RATE)
                except Exception:  # noqa: BLE001
                    logger.exception("The Ship Radio Effect is unavailable; playing the normal line")
            heard: list[bytes] = []
            for chunk in stream:
                if radio is not None:
                    try:
                        chunk = radio.process(chunk)
                    except Exception:  # noqa: BLE001
                        logger.exception("The Ship Radio Effect could not be applied; playing the normal line")
                        radio = None
                heard.append(chunk)
                yield chunk
            # Finished normally (not cancelled): keep the complete line for instant replay next time.
            if stream.duration_seconds > 0 and not job.cancelled:
                if payload.radio_effect:
                    audio_cache.put(cache_key, pcm16_to_wav(b"".join(heard), STREAM_SAMPLE_RATE))
                else:
                    audio_cache.put(cache_key, stream.wav_bytes())
                _log_timing(
                    profile.voice_id,
                    chars,
                    "MISS",
                    stream.first_chunk_ms or 0.0,
                    stream.total_ms or 0.0,
                    stream.duration_seconds,
                    "stream",
                )

        job = jobs.submit_stream(_make_chunks, label=cleaned[:40], voice_name=profile.display_name)
        _prepare_job(job, payload)

        async def _body():
            try:
                async for chunk in job.aiter(is_disconnected=request.is_disconnected):
                    yield chunk
            finally:
                job.cancel()  # a dropped connection frees the Voice Engine straight away

        return StreamingResponse(
            _body(),
            media_type="application/octet-stream",
            headers={**base_headers, "X-Voiceover-Cache": "MISS", **status_headers},
        )

    @app.get("/v1/ignore")
    def list_ignored() -> dict[str, object]:
        lines = ignore_store.list()
        return {"count": len(lines), "lines": lines}

    @app.post("/v1/ignore")
    def add_ignored(payload: IgnorePayload) -> dict[str, object]:
        added = ignore_store.add(payload.text)
        return {"added": added, "count": len(ignore_store.list())}

    @app.delete("/v1/ignore")
    def delete_ignored(text: Optional[str] = Query(default=None)) -> dict[str, object]:
        """DELETE /v1/ignore?text=<line> removes one line; DELETE /v1/ignore (no text) clears them all."""
        if text is not None:
            removed = ignore_store.remove(text)
            return {"removed": 1 if removed else 0, "count": len(ignore_store.list())}
        removed_n = ignore_store.clear()
        return {"removed": removed_n, "count": 0}

    return app


app = create_app()


if __name__ == "__main__":
    import uvicorn

    host = os.environ.get("STARSECTOR_VO_HOST", "127.0.0.1")
    port = int(os.environ.get("STARSECTOR_VO_PORT", "18421"))
    uvicorn.run(app, host=host, port=port)
